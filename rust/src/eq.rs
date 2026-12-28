//! Égaliseur 5 bandes : filtres biquad en cloche appliqués à la sortie.
use std::sync::atomic::{AtomicU32, Ordering::Relaxed};

const FREQS: [f32; 5] = [60.0, 230.0, 910.0, 3000.0, 14000.0];
static GAINS: [AtomicU32; 5] = [const { AtomicU32::new(0) }; 5];

/// Gain d'une bande (0 à 4), limité à ±12 dB.
#[uniffi::export]
pub fn set_eq_band(band: u8, gain_db: f32) {
    if let Some(g) = GAINS.get(band as usize) {
        let db = if gain_db.is_finite() { gain_db.clamp(-12.0, 12.0) } else { 0.0 };
        g.store(db.to_bits(), Relaxed);
    }
}

#[derive(Default, Clone, Copy)]
struct Biquad {
    b: [f32; 3],
    a: [f32; 2],
    z: [[f32; 2]; 2], // état par canal
}

pub(crate) struct Equalizer {
    rate: f32,
    gains: [u32; 5],
    bands: [Biquad; 5],
}

impl Equalizer {
    pub fn new(rate: u32) -> Self {
        Equalizer { rate: rate as f32, gains: [0; 5], bands: [Biquad::default(); 5] }
    }

    /// Temps réel : sans allocation. À appeler une fois par tampon.
    pub fn update(&mut self) {
        for i in 0..5 {
            let bits = GAINS[i].load(Relaxed);
            if bits == self.gains[i] {
                continue;
            }
            self.gains[i] = bits;
            let amp = 10f32.powf(f32::from_bits(bits) / 40.0);
            let w = std::f32::consts::TAU * FREQS[i].min(self.rate * 0.45) / self.rate;
            let (alpha, cos) = (w.sin() / 2.0, w.cos()); // Q = 1
            let a0 = 1.0 + alpha / amp;
            self.bands[i].b = [(1.0 + alpha * amp) / a0, -2.0 * cos / a0, (1.0 - alpha * amp) / a0];
            self.bands[i].a = [-2.0 * cos / a0, (1.0 - alpha / amp) / a0];
        }
    }

    pub fn process(&mut self, frame: &mut [f32]) {
        for (ch, sample) in frame.iter_mut().take(2).enumerate() {
            let mut x = *sample;
            for (band, gain) in self.bands.iter_mut().zip(self.gains) {
                if f32::from_bits(gain) == 0.0 {
                    continue;
                }
                let z = &mut band.z[ch];
                let y = band.b[0] * x + z[0];
                z[0] = band.b[1] * x - band.a[0] * y + z[1];
                z[1] = band.b[2] * x - band.a[1] * y;
                x = y;
            }
            *sample = x.clamp(-1.0, 1.0);
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn amplifie_la_bande_visee() {
        set_eq_band(2, 12.0);
        let mut eq = Equalizer::new(48_000);
        eq.update();
        let peak = (0..48_000).fold(0.0f32, |max, n| {
            let mut s = [0.1 * (std::f32::consts::TAU * 910.0 * n as f32 / 48_000.0).sin(); 2];
            eq.process(&mut s);
            if n > 4_800 { max.max(s[0].abs()) } else { max }
        });
        set_eq_band(2, 0.0);
        assert!((peak - 0.398).abs() < 0.01, "{peak}");
    }
}
