//! Client Navidrome / OpenSubsonic (API 1.16.1). Appels bloquants.
use crate::{best_match, CoreError, MusicLibrary, LibraryStore, TrackRef};
use serde_json::Value;
use std::time::{Duration, SystemTime, UNIX_EPOCH};

#[derive(uniffi::Object)]
pub struct NavidromeClient {
    base: String,
    api_key: Option<String>,
    user: String,
    password: String,
    agent: ureq::Agent,
}

fn net(e: impl std::fmt::Display) -> CoreError {
    // Jamais l'URL : elle contient les identifiants.
    CoreError::Network(e.to_string())
}

fn failure(json: &Value) -> Option<CoreError> {
    let r = &json["subsonic-response"];
    (r["status"] != "ok").then(|| {
        CoreError::Network(format!(
            "erreur {} : {}",
            r["error"]["code"],
            r["error"]["message"].as_str().unwrap_or("réponse inattendue")
        ))
    })
}

impl NavidromeClient {
    fn get(&self, endpoint: &str, extra: &[(&str, &str)]) -> Result<ureq::http::Response<ureq::Body>, CoreError> {
        let mut req = self.agent.get(format!("{}/rest/{endpoint}", self.base));
        req = req.query("v", "1.16.1").query("c", "sillon").query("f", "json");
        if let Some(k) = &self.api_key {
            // Avec une clé : ni u, ni p, ni t, ni s (sinon erreur 43).
            req = req.query("apiKey", k);
        } else {
            let salt = format!("{:x}", SystemTime::now().duration_since(UNIX_EPOCH).map_or(0, |d| d.as_nanos()));
            let token = format!("{:x}", md5::compute(format!("{}{salt}", self.password)));
            req = req.query("u", &self.user).query("s", &salt).query("t", &token);
        }
        for (k, v) in extra {
            req = req.query(*k, *v);
        }
        req.call().map_err(|e| match e {
            ureq::Error::StatusCode(c) => net(format!("HTTP {c}")),
            _ => net("serveur injoignable"),
        })
    }

    fn json(&self, endpoint: &str, extra: &[(&str, &str)]) -> Result<Value, CoreError> {
        let text = self.get(endpoint, extra)?.body_mut().read_to_string().map_err(net)?;
        let json: Value = serde_json::from_str(&text).map_err(net)?;
        match failure(&json) {
            Some(e) => Err(e),
            None => Ok(json),
        }
    }

    /// search3 puis score titre + artiste, durée à ±3 s.
    fn search_match(&self, wanted: &TrackRef) -> Result<Option<String>, CoreError> {
        let json = self.json("search3", &[("query", &wanted.title), ("songCount", "30"), ("albumCount", "0"), ("artistCount", "0")])?;
        let text = |v: &Value| v.as_str().unwrap_or_default().to_string();
        let songs: Vec<TrackRef> = json["subsonic-response"]["searchResult3"]["song"]
            .as_array()
            .into_iter()
            .flatten()
            .map(|s| TrackRef {
                id: text(&s["id"]),
                title: text(&s["title"]),
                artist: text(&s["artist"]),
                album: text(&s["album"]),
                duration_ms: s["duration"].as_u64().map(|d| d * 1000),
                isrc: None,
            })
            .filter(|c| match (wanted.duration_ms, c.duration_ms) {
                (Some(a), Some(b)) => a.abs_diff(b) <= 3000,
                _ => true,
            })
            .collect();
        Ok(best_match(wanted, &songs).map(|s| s.id.clone()))
    }
}

#[uniffi::export]
impl NavidromeClient {
    /// La clé d'API, si elle est renseignée, l'emporte sur le mot de passe.
    #[uniffi::constructor]
    pub fn new(base_url: String, api_key: String, user: String, password: String) -> Self {
        // Chiffrement TLS par `ring` : aws-lc se compile mal depuis Windows.
        let _ = rustls::crypto::ring::default_provider().install_default();
        let config = ureq::Agent::config_builder()
            .timeout_connect(Some(Duration::from_secs(10)))
            .timeout_recv_response(Some(Duration::from_secs(20)))
            .timeout_recv_body(Some(Duration::from_secs(120)))
            .build();
        let api_key = Some(api_key.trim().to_string()).filter(|k| !k.is_empty());
        let base = base_url.trim().trim_end_matches('/').to_string();
        NavidromeClient { base, api_key, user, password, agent: config.into() }
    }

    pub fn ping(&self) -> Result<(), CoreError> {
        self.json("ping", &[]).map(drop)
    }

    /// song_id d'une piste importée, depuis le cache ou par recherche.
    pub fn resolve(&self, library: &MusicLibrary, track: TrackRef) -> Result<Option<String>, CoreError> {
        if let Some(id) = library.cached(&self.base, &track)? {
            return Ok(Some(id));
        }
        let found = self.search_match(&track)?;
        if let Some(id) = &found {
            library.cache(&self.base, &track, id)?;
        }
        Ok(found)
    }

    /// stream : enregistre le fichier original dans `path`, à lire avec Player.
    pub fn download(&self, song_id: String, path: String) -> Result<(), CoreError> {
        let mut response = self.get("stream", &[("id", &song_id), ("format", "raw")])?;
        let kind = response.body().mime_type().unwrap_or_default().to_string();
        if kind.contains("json") || kind.contains("xml") {
            let text = response.body_mut().read_to_string().map_err(net)?;
            return Err(serde_json::from_str(&text).ok().and_then(|j| failure(&j)).unwrap_or_else(|| net("flux refusé")));
        }
        let part = format!("{path}.part");
        let io = |e: std::io::Error| CoreError::Storage(e.to_string());
        let mut file = std::fs::File::create(&part).map_err(io)?;
        std::io::copy(&mut response.body_mut().as_reader(), &mut file).map_err(io)?;
        std::fs::rename(&part, &path).map_err(io)
    }
}
