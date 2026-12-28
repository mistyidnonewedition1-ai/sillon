use crate::{CoreError, TrackRef};
use serde_json::Value;

#[derive(Debug, Clone, uniffi::Record)]
pub struct Playlist {
    pub name: String,
    pub tracks: Vec<TrackRef>,
}

pub trait PlaylistImporter {
    fn import(&self, content: &str) -> Result<Vec<Playlist>, CoreError>;
}

/// CSV (type Exportify) ou JSON (tableau à plat, ou export officiel Spotify).
pub struct CsvJsonImporter;

const TITLE: &[&str] = &["track name", "trackname", "title", "name"];
const ARTIST: &[&str] = &["artist name(s)", "artist name", "artistname", "artist"];
const ALBUM: &[&str] = &["album name", "albumname", "album"];
const MS: &[&str] = &["track duration (ms)", "duration (ms)", "duration_ms"];
const ISRC: &[&str] = &["isrc"];

fn track(index: usize, get: impl Fn(&[&str]) -> Option<String>) -> Option<TrackRef> {
    Some(TrackRef {
        id: index.to_string(),
        title: get(TITLE)?,
        artist: get(ARTIST).unwrap_or_default(),
        album: get(ALBUM).unwrap_or_default(),
        duration_ms: get(MS).and_then(|d| d.parse().ok()),
        isrc: get(ISRC),
    })
}

fn from_json(i: usize, item: &Value) -> Option<TrackRef> {
    // L'export officiel imbrique le morceau sous "track".
    let obj = item.get("track").filter(|v| v.is_object()).unwrap_or(item).as_object()?;
    track(i, |keys| {
        obj.iter()
            .find(|(k, _)| keys.contains(&k.to_lowercase().as_str()))
            .and_then(|(_, v)| match v {
                Value::String(s) if !s.is_empty() => Some(s.clone()),
                Value::Number(n) => Some(n.to_string()),
                _ => None,
            })
    })
}

fn playlist(name: &str, items: &[Value]) -> Playlist {
    let tracks = items.iter().enumerate().filter_map(|(i, v)| from_json(i, v)).collect();
    Playlist { name: name.into(), tracks }
}

impl PlaylistImporter for CsvJsonImporter {
    fn import(&self, content: &str) -> Result<Vec<Playlist>, CoreError> {
        let err = |e: String| CoreError::Import(e);
        let content = content.trim_start_matches('\u{feff}').trim();
        let out = if content.starts_with(['{', '[']) {
            let json: Value = serde_json::from_str(content).map_err(|e| err(e.to_string()))?;
            if let Some(items) = json.as_array() {
                vec![playlist("Import", items)]
            } else {
                json["playlists"]
                    .as_array()
                    .ok_or_else(|| err("clé 'playlists' absente".into()))?
                    .iter()
                    .map(|p| {
                        let items = p["items"].as_array().or_else(|| p["tracks"].as_array());
                        playlist(
                            p["name"].as_str().unwrap_or("Sans nom"),
                            items.map(Vec::as_slice).unwrap_or_default(),
                        )
                    })
                    .collect()
            }
        } else {
            let mut reader = csv::Reader::from_reader(content.as_bytes());
            let headers: Vec<String> = reader
                .headers()
                .map_err(|e| err(e.to_string()))?
                .iter()
                .map(|h| h.trim().to_lowercase())
                .collect();
            let mut tracks = Vec::new();
            for (i, row) in reader.records().enumerate() {
                let row = row.map_err(|e| err(e.to_string()))?;
                tracks.extend(track(i, |keys| {
                    keys.iter()
                        .find_map(|k| headers.iter().position(|h| h == k))
                        .and_then(|p| row.get(p))
                        .filter(|s| !s.is_empty())
                        .map(str::to_string)
                }));
            }
            vec![Playlist { name: "Import CSV".into(), tracks }]
        };
        if out.iter().all(|p| p.tracks.is_empty()) {
            return Err(err("aucun titre reconnu".into()));
        }
        Ok(out)
    }
}
