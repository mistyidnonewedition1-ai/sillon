const API = "https://api.spotify.com/v1";
const MAX_PAGES = 60; // 3 000 titres

class HttpError extends Error {
  constructor(status, code, message, retryAfter) {
    super(message);
    Object.assign(this, { status, code, retryAfter });
  }
}

/** N'accepte que https://open.spotify.com/(intl-xx/)playlist/<id>. */
export function playlistId(input) {
  if (typeof input !== "string" || input.length > 300) return null;
  let url;
  try { url = new URL(input.trim()); } catch { return null; }
  if (url.protocol !== "https:" || url.port || url.username || url.password) return null;
  if (!["open.spotify.com", "spotify.com"].includes(url.hostname)) return null;
  return url.pathname.match(/^(?:\/intl-[a-z-]+)?\/playlist\/([A-Za-z0-9]{22})\/?$/i)?.[1] ?? null;
}

const norm = (s) => s.normalize("NFKD").replace(/\p{M}/gu, "").toLowerCase()
  .replace(/[^\p{L}\p{N}]+/gu, " ").trim();

/** Doublon : même titre et artiste, durées à 3 s près. */
export function dedupe(tracks) {
  const seen = new Map();
  return tracks.filter((t) => {
    const key = `${norm(t.title)}|${norm(t.artist)}`;
    const durations = seen.get(key) ?? [];
    if (durations.some((d) => Math.abs(d - t.duration_ms) <= 3000)) return false;
    seen.set(key, [...durations, t.duration_ms]);
    return true;
  });
}

function toTrack(row) {
  const t = row?.item ?? row?.track;
  if (!t?.name || (t.type && t.type !== "track")) return null;
  return {
    title: t.name,
    artist: (t.artists ?? []).map((a) => a.name).join(", "),
    album: t.album?.name ?? "",
    duration_ms: t.duration_ms ?? 0,
    cover_url: t.album?.images?.[0]?.url ?? null,
  };
}

async function spotify(path, token) {
  const res = await fetch(API + path, {
    headers: { Authorization: `Bearer ${token}` },
    signal: AbortSignal.timeout(10_000),
  });
  if (res.ok) return res.json();
  if (res.status === 401) throw new HttpError(401, "token_expired", "Session Spotify expirée");
  if (res.status === 403) throw new HttpError(403, "forbidden",
    "Spotify refuse : playlist ni à vous ni collaborative, ou compte non autorisé");
  if (res.status === 404) throw new HttpError(404, "not_found", "Playlist introuvable");
  if (res.status === 429) throw new HttpError(429, "rate_limited", "Trop de demandes",
    res.headers.get("retry-after"));
  throw new HttpError(502, "spotify_error", `Spotify a répondu ${res.status}`);
}

export default async function handler(req, res) {
  res.setHeader("Cache-Control", "no-store");
  try {
    if (req.method !== "POST") {
      res.setHeader("Allow", "POST");
      throw new HttpError(405, "method_not_allowed", "Utilisez POST");
    }
    let body = req.body;
    if (typeof body === "string") {
      try { body = JSON.parse(body); } catch { body = null; }
    }
    const id = playlistId(body?.url);
    if (!id) throw new HttpError(400, "invalid_url", "Lien de playlist Spotify invalide");
    const token = req.headers.authorization?.match(/^Bearer (\S+)$/)?.[1];
    if (!token) throw new HttpError(401, "missing_token", "Jeton Spotify manquant");

    const info = await spotify(`/playlists/${id}?fields=name`, token);
    const tracks = [];
    let offset = 0, more = true, pages = 0;
    while (more && pages++ < MAX_PAGES) {
      const page = await spotify(`/playlists/${id}/items?limit=50&offset=${offset}`, token);
      if (!Array.isArray(page.items)) throw new HttpError(403, "forbidden",
        "Spotify ne fournit pas les titres de cette playlist");
      tracks.push(...page.items.map(toTrack).filter(Boolean));
      offset += 50;
      more = Boolean(page.next);
    }
    const unique = dedupe(tracks);
    res.status(200).json({
      name: info.name, source_id: id, tracks: unique,
      duplicates_removed: tracks.length - unique.length, truncated: more,
    });
  } catch (e) {
    const known = e instanceof HttpError;
    if (!known) console.error(e?.name, e?.message);
    if (e.retryAfter) res.setHeader("Retry-After", e.retryAfter);
    res.status(known ? e.status : 502).json({
      error: known ? e.code : "upstream_unreachable",
      message: known ? e.message : "Spotify injoignable",
    });
  }
}
