//! Playlists importées et cache « piste importée -> song_id ».
use crate::{CoreError, Playlist, TrackRef};
use rusqlite::{params, Connection, OptionalExtension};
use std::sync::Mutex;

pub trait LibraryStore: Send + Sync {
    fn save(&self, playlist: &Playlist) -> Result<(), CoreError>;
    fn load(&self) -> Result<Vec<Playlist>, CoreError>;
    fn cached(&self, server: &str, track: &TrackRef) -> Result<Option<String>, CoreError>;
    fn cache(&self, server: &str, track: &TrackRef, song_id: &str) -> Result<(), CoreError>;
}

fn db(e: rusqlite::Error) -> CoreError {
    CoreError::Storage(e.to_string())
}

fn key(t: &TrackRef) -> String {
    format!("{}\u{1f}{}\u{1f}{}", t.title.to_lowercase(), t.artist.to_lowercase(), t.duration_ms.unwrap_or(0) / 1000)
}

#[derive(uniffi::Object)]
pub struct MusicLibrary(Mutex<Connection>);

impl MusicLibrary {
    fn conn(&self) -> std::sync::MutexGuard<'_, Connection> {
        self.0.lock().unwrap_or_else(|e| e.into_inner())
    }
}

#[uniffi::export]
impl MusicLibrary {
    #[uniffi::constructor]
    pub fn open(path: String) -> Result<Self, CoreError> {
        let c = Connection::open(path).map_err(db)?;
        c.execute_batch(
            "CREATE TABLE IF NOT EXISTS track(playlist TEXT, pos INTEGER, title TEXT, artist TEXT,
                album TEXT, duration_ms INTEGER, PRIMARY KEY(playlist, pos));
             CREATE TABLE IF NOT EXISTS match(server TEXT, key TEXT, song_id TEXT, PRIMARY KEY(server, key));",
        )
        .map_err(db)?;
        Ok(MusicLibrary(Mutex::new(c)))
    }
    pub fn save_playlist(&self, playlist: Playlist) -> Result<(), CoreError> {
        self.save(&playlist)
    }
    pub fn playlists(&self) -> Result<Vec<Playlist>, CoreError> {
        self.load()
    }
}

impl LibraryStore for MusicLibrary {
    fn save(&self, p: &Playlist) -> Result<(), CoreError> {
        let mut c = self.conn();
        let tx = c.transaction().map_err(db)?;
        tx.execute("DELETE FROM track WHERE playlist=?1", [&p.name]).map_err(db)?;
        for (i, t) in p.tracks.iter().enumerate() {
            tx.execute(
                "INSERT INTO track VALUES(?1,?2,?3,?4,?5,?6)",
                params![p.name, i as i64, t.title, t.artist, t.album, t.duration_ms.map(|d| d as i64)],
            )
            .map_err(db)?;
        }
        tx.commit().map_err(db)
    }

    fn load(&self) -> Result<Vec<Playlist>, CoreError> {
        let c = self.conn();
        let mut q = c
            .prepare("SELECT playlist,pos,title,artist,album,duration_ms FROM track ORDER BY playlist,pos")
            .map_err(db)?;
        let rows = q
            .query_map([], |r| {
                let track = TrackRef {
                    id: r.get::<_, i64>(1)?.to_string(),
                    title: r.get(2)?,
                    artist: r.get(3)?,
                    album: r.get(4)?,
                    duration_ms: r.get::<_, Option<i64>>(5)?.map(|d| d as u64),
                    isrc: None,
                };
                Ok((r.get::<_, String>(0)?, track))
            })
            .map_err(db)?;
        let mut out: Vec<Playlist> = Vec::new();
        for row in rows {
            let (name, track) = row.map_err(db)?;
            match out.last_mut() {
                Some(p) if p.name == name => p.tracks.push(track),
                _ => out.push(Playlist { name, tracks: vec![track] }),
            }
        }
        Ok(out)
    }

    fn cached(&self, server: &str, t: &TrackRef) -> Result<Option<String>, CoreError> {
        self.conn()
            .query_row("SELECT song_id FROM match WHERE server=?1 AND key=?2", [server, &key(t)], |r| r.get(0))
            .optional()
            .map_err(db)
    }

    fn cache(&self, server: &str, t: &TrackRef, song_id: &str) -> Result<(), CoreError> {
        self.conn()
            .execute("INSERT OR REPLACE INTO match VALUES(?1,?2,?3)", [server, &key(t), song_id])
            .map(drop)
            .map_err(db)
    }
}
