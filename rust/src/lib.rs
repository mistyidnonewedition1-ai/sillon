mod engine;
mod eq;
mod store;
mod subsonic;
#[cfg(test)]
mod subsonic_tests;
mod import;
mod matching;
mod source;

pub use engine::{CpalEngine, PlaybackState, PlayerEngine};
pub use eq::set_eq_band;
pub use store::{MusicLibrary, LibraryStore};
pub use subsonic::NavidromeClient;
pub use import::{CsvJsonImporter, Playlist, PlaylistImporter};
pub use matching::{best_match, TrackRef};
pub use source::{AudioSource, FdSource, LocalFileSource};

uniffi::setup_scaffolding!();

#[derive(Debug, thiserror::Error, uniffi::Error)]
#[uniffi(flat_error)]
pub enum CoreError {
    #[error("import: {0}")]
    Import(String),
    #[error("audio: {0}")]
    Audio(String),
    #[error("réseau : {0}")]
    Network(String),
    #[error("stockage : {0}")]
    Storage(String),
}

#[uniffi::export]
pub fn import_playlists(content: String) -> Result<Vec<Playlist>, CoreError> {
    CsvJsonImporter.import(&content)
}

/// Pour chaque titre voulu : l'id du fichier local correspondant, ou null.
#[uniffi::export]
pub fn match_playlist(wanted: Vec<TrackRef>, library: Vec<TrackRef>) -> Vec<Option<String>> {
    wanted.iter().map(|w| best_match(w, &library).map(|t| t.id.clone())).collect()
}

#[derive(uniffi::Object)]
pub struct Player(CpalEngine);

#[uniffi::export]
impl Player {
    #[uniffi::constructor]
    #[allow(clippy::new_without_default)]
    pub fn new() -> Self {
        Player(CpalEngine::default())
    }
    /// Prend possession du descripteur (Kotlin doit utiliser detachFd()).
    pub fn load_fd(&self, fd: i32, extension: String) -> Result<(), CoreError> {
        let src = FdSource::from_raw(fd)?;
        self.0.load(src.open("")?, &extension)
    }
    pub fn play(&self) { self.0.play() }
    pub fn pause(&self) { self.0.pause() }
    pub fn stop(&self) { self.0.stop() }
    pub fn state(&self) -> PlaybackState { self.0.state() }
    pub fn position_ms(&self) -> u64 { self.0.position_ms() }
}

/// cpal (AAudio) a besoin du contexte Android, que JNA ne fournit pas.
#[cfg(target_os = "android")]
#[no_mangle]
pub extern "system" fn Java_app_localtune_NativeInit_init(
    env: jni::JNIEnv,
    _this: jni::objects::JObject,
    context: jni::objects::JObject,
) {
    static ONCE: std::sync::Once = std::sync::Once::new();
    ONCE.call_once(|| {
        let (Ok(vm), Ok(global)) = (env.get_java_vm(), env.new_global_ref(context)) else { return };
        // SAFETY: pointeurs valides ; la référence globale est volontairement jamais libérée.
        unsafe {
            ndk_context::initialize_android_context(
                vm.get_java_vm_pointer().cast(),
                global.as_obj().as_raw().cast(),
            );
        }
        std::mem::forget(global);
    });
}
