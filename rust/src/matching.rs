use strsim::jaro_winkler;
use unicode_normalization::{char::is_combining_mark, UnicodeNormalization};

#[derive(Debug, Clone, Default, uniffi::Record)]
pub struct TrackRef {
    pub id: String,
    pub title: String,
    pub artist: String,
    pub album: String,
    pub duration_ms: Option<u64>,
    pub isrc: Option<String>,
}

fn norm(s: &str) -> String {
    let flat: String = s.nfkd().filter(|c| !is_combining_mark(*c)).collect::<String>().to_lowercase();
    let spaced: String = flat.chars().map(|c| if c.is_alphanumeric() { c } else { ' ' }).collect();
    spaced.split_whitespace().collect::<Vec<_>>().join(" ")
}

/// Titre sans "(feat. …)", "[…]" ni "- Remastered 2011".
fn base_title(s: &str) -> String {
    let cut = s.find(" - ").into_iter().chain(s.find(" (")).chain(s.find(" [")).min();
    norm(&s[..cut.unwrap_or(s.len())])
}

/// Ces mentions désignent un enregistrement différent.
fn variants(s: &str) -> Vec<&'static str> {
    let n = norm(s);
    ["live", "remix", "acoustic", "instrumental", "karaoke", "demo"]
        .into_iter()
        .filter(|v| n.split(' ').any(|w| w == *v))
        .collect()
}

fn score(w: &TrackRef, c: &TrackRef) -> Option<f64> {
    if let (Some(a), Some(b)) = (&w.isrc, &c.isrc) {
        if a.eq_ignore_ascii_case(b) {
            return Some(2.0);
        }
    }
    if variants(&w.title) != variants(&c.title) {
        return None;
    }
    let title = jaro_winkler(&base_title(&w.title), &base_title(&c.title));
    // Plusieurs artistes : on compare chacun et on garde le meilleur.
    let split = |s: &str| s.split([',', ';', '&']).map(norm).filter(|a| !a.is_empty()).collect::<Vec<_>>();
    let candidates = split(&c.artist);
    let artist = split(&w.artist)
        .iter()
        .flat_map(|a| candidates.iter().map(move |b| jaro_winkler(a, b)))
        .fold(0.0, f64::max);
    if title < 0.90 || artist < 0.85 {
        return None;
    }
    let duration = match (w.duration_ms, c.duration_ms) {
        (Some(a), Some(b)) if a.abs_diff(b) > 5_000 => return None,
        (Some(a), Some(b)) => 1.0 - a.abs_diff(b) as f64 / 5_000.0,
        _ => 0.5,
    };
    Some(0.55 * title + 0.35 * artist + 0.10 * duration)
}

pub fn best_match<'a>(wanted: &TrackRef, library: &'a [TrackRef]) -> Option<&'a TrackRef> {
    library
        .iter()
        .filter_map(|c| score(wanted, c).map(|s| (s, c)))
        .max_by(|a, b| a.0.total_cmp(&b.0))
        .map(|(_, c)| c)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::{CsvJsonImporter, PlaylistImporter};

    #[test]
    fn importe_et_associe() {
        let csv = "Track Name,Artist Name(s),Duration (ms)\nDéjà Vu - Remastered,\"Beyoncé, Jay-Z\",240000\n";
        let wanted = CsvJsonImporter.import(csv).unwrap().remove(0).tracks.remove(0);
        let file = |id: &str, title: &str, ms| TrackRef {
            id: id.into(),
            title: title.into(),
            artist: "Beyonce".into(),
            duration_ms: Some(ms),
            ..Default::default()
        };
        let lib = [file("live", "Deja Vu (Live)", 240_000), file("ok", "Deja Vu", 241_000)];
        assert_eq!(best_match(&wanted, &lib).unwrap().id, "ok");
        assert!(best_match(&wanted, &[file("long", "Deja Vu", 300_000)]).is_none());
    }
}
