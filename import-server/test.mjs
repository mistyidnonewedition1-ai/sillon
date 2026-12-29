import assert from "node:assert/strict";
import { test } from "node:test";
import handler, { playlistId } from "./api/import-playlist.js";

const ID = "37i9dQZF1DXcBWIGoYBM5M";
const call = async (req) => {
  const out = { headers: {} };
  const res = {
    setHeader: (k, v) => (out.headers[k] = v),
    status(s) { out.status = s; return this; },
    json(b) { out.body = b; },
  };
  await handler(req, res);
  return out;
};
const request = (url) => ({ method: "POST", headers: { authorization: "Bearer x" }, body: { url } });

test("validation d'URL", () => {
  assert.equal(playlistId(`https://open.spotify.com/intl-fr/playlist/${ID}?si=a`), ID);
  for (const bad of [`http://open.spotify.com/playlist/${ID}`, `https://open.spotify.com.evil.io/playlist/${ID}`,
    `https://open.spotify.com/album/${ID}`, "", null]) assert.equal(playlistId(bad), null);
});

test("import, pagination et doublons", async () => {
  const row = (name, ms) => ({ item: { type: "track", name, duration_ms: ms, artists: [{ name: "A" }] } });
  globalThis.fetch = async (url) => Response.json(
    url.includes("fields=name") ? { name: "P" }
      : url.includes("offset=0") ? { items: [row("Été", 200000), row("ete", 202000)], next: "n" }
      : { items: [row("Été", 210000), { item: null }], next: null });
  const out = await call(request(`https://open.spotify.com/playlist/${ID}`));
  assert.equal(out.status, 200);
  assert.equal(out.body.tracks.length, 2);
  assert.equal(out.body.duplicates_removed, 1);
});

test("erreurs", async () => {
  assert.equal((await call(request("nope"))).status, 400);
  globalThis.fetch = async () => new Response("", { status: 429, headers: { "retry-after": "30" } });
  const limited = await call(request(`https://open.spotify.com/playlist/${ID}`));
  assert.equal(limited.status, 429);
  assert.equal(limited.headers["Retry-After"], "30");
});
