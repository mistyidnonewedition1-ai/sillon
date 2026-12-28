use crate::{MusicLibrary, LibraryStore, NavidromeClient, Playlist, TrackRef};
use std::io::{Read, Write};
use std::net::TcpListener;

#[test]
fn cle_api_correspondance_cache_et_flux() {
    let server = TcpListener::bind("127.0.0.1:0").unwrap();
    let url = format!("http://{}", server.local_addr().unwrap());
    let thread = std::thread::spawn(move || {
        let song = |id, secs| format!(r#"{{"id":"{id}","title":"Titre","artist":"A","duration":{secs}}}"#);
        let found = format!(r#"{{"subsonic-response":{{"status":"ok","searchResult3":{{"song":[{},{}]}}}}}}"#, song("loin", 210), song("bon", 201));
        for (kind, body) in [("application/json", found), ("audio/mpeg", "octets".into())] {
            let (mut s, _) = server.accept().unwrap();
            let mut buf = [0; 4096];
            let n = s.read(&mut buf).unwrap();
            let request = String::from_utf8_lossy(&buf[..n]).to_string();
            assert!(request.contains("apiKey=nds_x") && request.contains("v=1.16.1"));
            assert!(!["&u=", "&t=", "&s="].iter().any(|p| request.contains(p)));
            write!(s, "HTTP/1.1 200 OK\r\nContent-Type: {kind}\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{body}", body.len()).unwrap();
        }
    });
    let library = MusicLibrary::open(":memory:".into()).unwrap();
    let track = TrackRef { title: "Titre".into(), artist: "A".into(), duration_ms: Some(200_000), ..Default::default() };
    library.save(&Playlist { name: "P".into(), tracks: vec![track.clone()] }).unwrap();
    assert_eq!(library.load().unwrap()[0].tracks.len(), 1);

    let client = NavidromeClient::new(url, "nds_x".into(), "ignoré".into(), "ignoré".into());
    assert_eq!(client.resolve(&library, track.clone()).unwrap().as_deref(), Some("bon"));
    assert_eq!(client.resolve(&library, track).unwrap().as_deref(), Some("bon")); // cache
    let path = std::env::temp_dir().join("sillon-test.mp3");
    client.download("bon".into(), path.to_string_lossy().into()).unwrap();
    assert_eq!(std::fs::read(path).unwrap(), b"octets");
    thread.join().unwrap();
}
