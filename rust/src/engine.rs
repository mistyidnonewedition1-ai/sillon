use crate::CoreError;
use cpal::traits::{DeviceTrait, HostTrait, StreamTrait};
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering::SeqCst};
use std::sync::{Arc, Mutex};
use std::{thread, time::Duration};
use symphonia::core::codecs::{audio::AudioDecoderOptions, registry::CodecRegistry};
use symphonia::core::formats::{probe::Hint, FormatOptions, TrackType};
use symphonia::core::io::{MediaSource, MediaSourceStream};
use symphonia::core::meta::MetadataOptions;

#[derive(Debug, Clone, Copy, PartialEq, uniffi::Enum)]
pub enum PlaybackState {
    Idle,
    Playing,
    Paused,
    Finished,
    Error,
}

pub trait PlayerEngine: Send + Sync {
    fn load(&self, media: Box<dyn MediaSource>, extension: &str) -> Result<(), CoreError>;
    fn play(&self);
    fn pause(&self);
    fn stop(&self);
    fn state(&self) -> PlaybackState;
    fn position_ms(&self) -> u64;
}

#[derive(Default)]
struct Shared {
    stop: AtomicBool,
    paused: AtomicBool,
    failed: AtomicBool,
    finished: AtomicBool,
    frames: AtomicU64,
    rate: AtomicU64,
}

type Session = (Arc<Shared>, thread::JoinHandle<()>);

#[derive(Default)]
pub struct CpalEngine(Mutex<Option<Session>>);

impl CpalEngine {
    fn with<R>(&self, f: impl FnOnce(&Shared) -> R) -> Option<R> {
        self.0.lock().unwrap().as_ref().map(|(s, _)| f(s))
    }
}

impl PlayerEngine for CpalEngine {
    fn load(&self, media: Box<dyn MediaSource>, extension: &str) -> Result<(), CoreError> {
        self.stop();
        let shared = Arc::new(Shared::default());
        let (s, ext) = (shared.clone(), extension.to_string());
        // Le flux cpal vit entièrement dans ce thread.
        let handle = thread::spawn(move || match run(&s, media, &ext) {
            Ok(()) => s.finished.store(true, SeqCst),
            Err(e) => {
                eprintln!("lecture: {e}");
                s.failed.store(true, SeqCst);
            }
        });
        *self.0.lock().unwrap() = Some((shared, handle));
        Ok(())
    }
    fn play(&self) {
        self.with(|s| s.paused.store(false, SeqCst));
    }
    fn pause(&self) {
        self.with(|s| s.paused.store(true, SeqCst));
    }
    fn stop(&self) {
        let session = self.0.lock().unwrap().take();
        if let Some((s, handle)) = session {
            s.stop.store(true, SeqCst);
            let _ = handle.join();
        }
    }
    fn state(&self) -> PlaybackState {
        self.with(|s| {
            if s.failed.load(SeqCst) {
                PlaybackState::Error
            } else if s.finished.load(SeqCst) {
                PlaybackState::Finished
            } else if s.paused.load(SeqCst) {
                PlaybackState::Paused
            } else {
                PlaybackState::Playing
            }
        })
        .unwrap_or(PlaybackState::Idle)
    }
    fn position_ms(&self) -> u64 {
        self.with(|s| s.frames.load(SeqCst) * 1000 / s.rate.load(SeqCst).max(1)).unwrap_or(0)
    }
}

type AnyError = Box<dyn std::error::Error>;

fn run(s: &Arc<Shared>, media: Box<dyn MediaSource>, ext: &str) -> Result<(), AnyError> {
    let mut codecs = CodecRegistry::new();
    symphonia::default::register_enabled_codecs(&mut codecs);
    codecs.register_audio_decoder::<symphonia_adapter_libopus::OpusDecoder>();

    let mut hint = Hint::new();
    hint.with_extension(ext);
    let mss = MediaSourceStream::new(media, Default::default());
    let mut format = symphonia::default::get_probe().probe(
        &hint,
        mss,
        FormatOptions::default(),
        MetadataOptions::default(),
    )?;
    let track = format.default_track(TrackType::Audio).ok_or("aucune piste audio")?;
    let id = track.id;
    let params = track.codec_params.as_ref().and_then(|p| p.audio()).ok_or("codec inconnu")?;
    let mut decoder = codecs.make_audio_decoder(params, &AudioDecoderOptions::default())?;

    let mut output: Option<(cpal::Stream, rtrb::Producer<f32>)> = None;
    let mut pcm: Vec<f32> = Vec::new();
    let mut paused = false;

    while let Some(packet) = format.next_packet()? {
        if packet.track_id != id {
            continue;
        }
        let audio = decoder.decode(&packet)?;
        let rate = audio.spec().rate();
        let channels = audio.spec().channels().count().max(1);
        audio.copy_to_vec_interleaved(&mut pcm);

        if output.is_none() {
            s.rate.store(rate.into(), SeqCst);
            output = Some(open_output(s, rate)?);
        }
        let (stream, producer) = output.as_mut().ok_or("pas de sortie")?;

        // Sortie toujours stéréo : mono dupliqué, surplus de canaux ignoré.
        for frame in pcm.chunks_exact(channels) {
            let pair = [frame[0], frame[1.min(channels - 1)]];
            loop {
                if s.stop.load(SeqCst) {
                    return Ok(());
                }
                if s.failed.load(SeqCst) {
                    return Err("sortie audio perdue".into());
                }
                let want = s.paused.load(SeqCst);
                if want != paused {
                    if want { stream.pause()? } else { stream.play()? }
                    paused = want;
                }
                if !paused && producer.slots() >= 2 {
                    break;
                }
                thread::sleep(Duration::from_millis(10));
            }
            for sample in pair {
                let _ = producer.push(sample);
            }
        }
    }
    // Laisser le tampon se vider avant de fermer le flux.
    if let Some((_stream, producer)) = &output {
        while !s.stop.load(SeqCst) && !s.failed.load(SeqCst) && producer.slots() < producer.buffer().capacity() {
            thread::sleep(Duration::from_millis(20));
        }
        thread::sleep(Duration::from_millis(200));
    }
    Ok(())
}

fn open_output(s: &Arc<Shared>, rate: u32) -> Result<(cpal::Stream, rtrb::Producer<f32>), AnyError> {
    let device = cpal::default_host().default_output_device().ok_or("aucune sortie")?;
    let (producer, mut consumer) = rtrb::RingBuffer::<f32>::new(rate as usize); // 0,5 s
    let (played, errored) = (s.clone(), s.clone());
    let config = cpal::StreamConfig {
        channels: 2,
        sample_rate: rate,
        buffer_size: cpal::BufferSize::Default,
    };
    let mut eq = crate::eq::Equalizer::new(rate);
    let stream = device.build_output_stream(
        config,
        move |out: &mut [f32], _: &cpal::OutputCallbackInfo| {
            // Temps réel : ni verrou ni allocation.
            let mut frames = 0;
            eq.update();
            for frame in out.chunks_exact_mut(2) {
                if consumer.slots() >= 2 {
                    for x in frame.iter_mut() {
                        *x = consumer.pop().unwrap_or(0.0);
                    }
                    eq.process(frame);
                    frames += 1;
                } else {
                    frame.fill(0.0);
                }
            }
            played.frames.fetch_add(frames, SeqCst);
        },
        move |e: cpal::Error| {
            use cpal::ErrorKind::{DeviceNotAvailable, StreamInvalidated};
            if matches!(e.kind(), DeviceNotAvailable | StreamInvalidated) {
                errored.failed.store(true, SeqCst);
            }
        },
        None,
    )?;
    stream.play()?;
    Ok((stream, producer))
}
