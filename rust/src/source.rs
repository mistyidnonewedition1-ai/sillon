use crate::CoreError;
use std::{fs::File, path::PathBuf};
use symphonia::core::io::MediaSource;

/// Toute origine audio (fichier, puis Subsonic…) fournit un flux d'octets.
pub trait AudioSource: Send + Sync {
    fn open(&self, id: &str) -> Result<Box<dyn MediaSource>, CoreError>;
}

fn io(e: std::io::Error) -> CoreError {
    CoreError::Audio(e.to_string())
}

pub struct LocalFileSource {
    pub root: PathBuf,
}

impl AudioSource for LocalFileSource {
    fn open(&self, id: &str) -> Result<Box<dyn MediaSource>, CoreError> {
        Ok(Box::new(File::open(self.root.join(id)).map_err(io)?))
    }
}

/// Fichier déjà ouvert par Android (ContentResolver), compatible scoped storage.
pub struct FdSource(File);

impl FdSource {
    pub fn from_raw(fd: i32) -> Result<Self, CoreError> {
        if fd < 0 {
            return Err(CoreError::Audio("descripteur invalide".into()));
        }
        // SAFETY: Kotlin a appelé detachFd(), nous sommes l'unique propriétaire.
        #[cfg(unix)] { use std::os::fd::FromRawFd; Ok(FdSource(unsafe { File::from_raw_fd(fd) })) } #[cfg(not(unix))] { Err(CoreError::Audio("Android uniquement".into())) }
    }
}

impl AudioSource for FdSource {
    fn open(&self, _id: &str) -> Result<Box<dyn MediaSource>, CoreError> {
        Ok(Box::new(self.0.try_clone().map_err(io)?))
    }
}
