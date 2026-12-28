# Nviime Walls — online backend

The online gallery runs on Nviime's own free Cloudflare account:
a Worker (`worker.js`) + KV namespace for image/video files + D1 database
for metadata. (KV was chosen because R2 required dashboard enablement and a
payment method; KV free tier holds 1 GB with values up to 25 MB.)

## Why not an anonymous file host?
Tested 2026-12-26: catbox.moe unreachable from the build machine, jsonblob
403, 0x0.st uploads disabled, tmpfiles expires in ~1 hour, pixeldrain needs
an API key, gofile links expire and hotlink poorly. A gallery that loses
people's 4K uploads is worse than one honest connect step.

## Activation checklist (once Cloudflare is connected)
1. Create KV namespace `nviime-walls`.
2. Create D1 database `nviime-walls`, run:
   ```sql
   CREATE TABLE wallpapers (
     id TEXT PRIMARY KEY,
     title TEXT NOT NULL,
     r2_key TEXT NOT NULL,
     width INTEGER DEFAULT 0,
     height INTEGER DEFAULT 0,
     size INTEGER DEFAULT 0,
     status TEXT DEFAULT 'pending',
     created INTEGER NOT NULL
   );
   ```
3. Deploy `worker.js` with bindings WALLS (KV) and DB (D1),
   secret OWNER_TOKEN set to a long random value (kept out of this repo;
   see the main README about the app-side token placeholder).
4. Seed the four clean wallpapers through POST /api/upload with the owner token.
5. Set Backend.BASE_URL in the app to the Worker URL, bump version, rebuild,
   ship v1.1 — online feed + upload go live with no other app changes.

## Moderation model
Uploads with the owner token are approved instantly. Uploads without it are
stored as `pending` and never appear in the feed or at /img/<id> until
approved via POST /api/moderate. Before a public/Play Store release this
needs real user accounts, rate limiting, and a report/remove flow.
