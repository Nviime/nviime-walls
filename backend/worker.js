// Nviime Walls — online gallery backend (Cloudflare Worker)
// Storage: KV namespace binding "WALLS" for image files (R2 needs dashboard
// enablement + payment method; KV free tier holds 1 GB, values up to 25 MB),
// D1 database binding "DB"
// for metadata. Secrets: OWNER_TOKEN (uploads with this token are approved
// immediately; uploads without it are held as "pending" for moderation).
//
// API:
//   GET  /api/version           -> latest app release (in-app update alerts)
//   GET  /api/update.apk        -> proxy-stream the latest release APK
//                                  (phones reach workers.dev reliably even
//                                  when GitHub's asset host fails on-device)
//   GET  /api/wallpapers        -> JSON array, newest approved first (max 100)
//   POST /api/upload            -> multipart form: file (image), title (text)
//                                  optional header X-Upload-Token: OWNER_TOKEN
//   GET  /img/<id>              -> the image bytes (long cache)
//   POST /api/request           -> JSON {category,description,style}
//   GET  /api/requests          -> owner-only list
//   POST /api/stats             -> JSON {id, kind:"view"|"download"}
//                                  increments + returns {id,views,downloads}
//   POST /api/app-ping          -> JSON {installId,versionName,versionCode}
//                                  anonymous install/active tracking only
//   GET  /api/app-stats         -> owner-only install/active/version totals
//   POST /api/moderate          -> JSON {id, action:"approve"|"reject"}
//                                  requires X-Upload-Token: OWNER_TOKEN

// Latest published app release — bump these fields on EVERY release,
// then redeploy the worker. Installed apps with a lower versionCode show
// an "Update available" dialog pointing at apkUrl. apkUrl is this
// worker's own /api/update.apk proxy (streamed from githubApkUrl
// server-side) so in-app updates don't depend on the phone reaching
// GitHub's release-asset host.
const LATEST = {
  versionCode: 75,
  versionName: "1.74",
  publicVersion: "v1.48",
  apkUrl: "https://nviime-walls.nviime.workers.dev/api/update.apk",
  githubApkUrl:
    "https://github.com/Nviime/nviime-walls/releases/download/v1.48/NviimeWalls-v1.48.apk",
  notes: "App stats: installs + active devices",
};

const MAX_BYTES = 25 * 1024 * 1024; // 25 MB — plenty for 4K JPEG/PNG/WebP
const ALLOWED = {
  "image/jpeg": "jpg",
  "image/png": "png",
  "image/webp": "webp",
  "video/mp4": "mp4",
  "video/webm": "webm",
};
const VIDEO_EXTS = ["mp4", "webm"];
function kindOf(key) {
  const ext = String(key || "").split(".").pop().toLowerCase();
  return VIDEO_EXTS.includes(ext) ? "video" : "image";
}

function json(data, status = 200) {
  return new Response(JSON.stringify(data), {
    status,
    headers: { "Content-Type": "application/json", "Access-Control-Allow-Origin": "*" },
  });
}

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    const path = url.pathname;

    if (request.method === "OPTIONS") {
      return new Response(null, {
        headers: {
          "Access-Control-Allow-Origin": "*",
          "Access-Control-Allow-Methods": "GET,POST,OPTIONS",
          "Access-Control-Allow-Headers": "Content-Type,X-Upload-Token",
        },
      });
    }

    // --- Latest app version (in-app update alerts) ------------------------
    if (path === "/api/version" && request.method === "GET") {
      return json(LATEST);
    }

    // --- Update APK proxy --------------------------------------------------
    // Stream the GitHub release APK through this worker. The phone already
    // reaches workers.dev for the feed/version check, so this avoids the
    // on-device failures seen downloading straight from GitHub's asset host.
    if (
      path === "/api/update.apk" &&
      (request.method === "GET" || request.method === "HEAD")
    ) {
      const upstream = await fetch(LATEST.githubApkUrl, {
        method: request.method,
        redirect: "follow",
        headers: { "User-Agent": "NviimeWalls-UpdateProxy" },
      }).catch(() => null);
      if (!upstream || !upstream.ok) {
        return json(
          { error: `upstream download failed: HTTP ${upstream?.status ?? "network"}` },
          502
        );
      }
      const headers = new Headers();
      headers.set("Content-Type", "application/vnd.android.package-archive");
      headers.set(
        "Content-Disposition",
        `attachment; filename="NviimeWalls-${LATEST.publicVersion}.apk"`
      );
      const len = upstream.headers.get("content-length");
      if (len) headers.set("Content-Length", len);
      headers.set("Cache-Control", "no-store");
      headers.set("Access-Control-Allow-Origin", "*");
      return new Response(request.method === "HEAD" ? null : upstream.body, {
        status: 200,
        headers,
      });
    }

    // --- Feed -------------------------------------------------------------
    if (path === "/api/wallpapers" && request.method === "GET") {
      await env.DB.prepare(
        "CREATE TABLE IF NOT EXISTS wallpaper_stats (id TEXT PRIMARY KEY, views INTEGER DEFAULT 0, downloads INTEGER DEFAULT 0)"
      ).run();
      const { results } = await env.DB.prepare(
        "SELECT w.id, w.title, w.category, w.width, w.height, w.size, w.created, w.r2_key, " +
          "COALESCE(s.views, 0) AS views, COALESCE(s.downloads, 0) AS downloads " +
          "FROM wallpapers w LEFT JOIN wallpaper_stats s ON s.id = w.id " +
          "WHERE w.status = 'approved' ORDER BY w.created DESC LIMIT 500"
      ).all();
      const base = `${url.protocol}//${url.host}`;
      return json(
        results.map((r) => { const { r2_key, ...rest } = r; return { ...rest, type: kindOf(r2_key), url: `${base}/img/${r.id}` }; })
      );
    }

    // --- Upload -----------------------------------------------------------
    if (path === "/api/upload" && request.method === "POST") {
      const form = await request.formData().catch(() => null);
      if (!form) return json({ error: "expected multipart form" }, 400);
      const file = form.get("file");
      const title = String(form.get("title") || "Untitled").slice(0, 80);
      if (!file || typeof file === "string") return json({ error: "no file" }, 400);
      const ext = ALLOWED[file.type];
      if (!ext) return json({ error: "only JPEG, PNG, WebP, MP4 or WebM" }, 415);
      if (file.size > MAX_BYTES) return json({ error: "file over 25 MB" }, 413);

      const id = crypto.randomUUID();
      const key = `${id}.${ext}`;
      await env.WALLS.put(key, await file.arrayBuffer(), {
        metadata: { contentType: file.type },
      });

      const isOwner =
        env.OWNER_TOKEN &&
        request.headers.get("X-Upload-Token") === env.OWNER_TOKEN;
      const CATEGORIES = ["Live","AMOLED","Blossom","Anime","Shonen","Cars","Birds","Cartoons","Cute","Nature","Space","Architecture","City","Abstract","Other"];
      const rawCat = String(form.get("category") || "Other");
      const category = CATEGORIES.includes(rawCat) ? rawCat : "Other";
      const width = parseInt(form.get("width") || "0", 10) || 0;
      const height = parseInt(form.get("height") || "0", 10) || 0;
      await env.DB.prepare(
        "INSERT INTO wallpapers (id, title, category, r2_key, width, height, size, status, created) " +
          "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)"
      )
        .bind(
          id,
          title,
          category,
          key,
          width,
          height,
          file.size,
          isOwner ? "approved" : "pending",
          Date.now()
        )
        .run();

      const base = `${url.protocol}//${url.host}`;
      return json({
        id,
        title,
        category,
        type: kindOf(key),
        url: `${base}/img/${id}`,
        status: isOwner ? "approved" : "pending",
      });
    }

    // --- Image ------------------------------------------------------------
    if (path.startsWith("/img/") && request.method === "GET") {
      const id = path.slice(5);
      const row = await env.DB.prepare(
        "SELECT r2_key FROM wallpapers WHERE id = ? AND status = 'approved'"
      )
        .bind(id)
        .first();
      if (!row) return json({ error: "not found" }, 404);
      const { value, metadata } = await env.WALLS.getWithMetadata(row.r2_key, {
        type: "arrayBuffer",
      });
      if (!value) return json({ error: "not found" }, 404);
      return new Response(value, {
        headers: {
          "Content-Type": metadata?.contentType || "image/jpeg",
          "Cache-Control": "public, max-age=31536000, immutable",
          "Access-Control-Allow-Origin": "*",
        },
      });
    }

    // --- Wallpaper requests (v1.49 floating Request button) --------------
    if (path === "/api/request" && request.method === "POST") {
      const body = await request.json().catch(() => null);
      if (!body) return json({ error: "expected JSON" }, 400);
      const CATEGORIES = ["Live","AMOLED","Blossom","Anime","Shonen","Cars","Birds","Cartoons","Cute","Nature","Space","Architecture","City","Abstract","Other"];
      const category = CATEGORIES.includes(String(body.category||"")) ? String(body.category) : "Other";
      const description = String(body.description || "").trim().slice(0, 500);
      const style = String(body.style || "").trim().slice(0, 40);
      if (description.length < 3) return json({ error: "describe it a little more" }, 400);
      await env.DB.prepare(
        "CREATE TABLE IF NOT EXISTS requests (id TEXT PRIMARY KEY, category TEXT, description TEXT, style TEXT, ip_hash TEXT, created INTEGER, status TEXT)"
      ).run();
      // Rate limit: max 10/hour per hashed IP (no raw IP stored).
      const ip = request.headers.get("cf-connecting-ip") || "unknown";
      const digest = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(ip));
      const ipHash = [...new Uint8Array(digest)].map(b=>b.toString(16).padStart(2,"0")).join("");
      const since = Date.now() - 3600_000;
      const recent = await env.DB.prepare(
        "SELECT COUNT(*) AS n FROM requests WHERE ip_hash = ? AND created > ?"
      ).bind(ipHash, since).first();
      if ((recent?.n || 0) >= 10) return json({ error: "too many requests, try later" }, 429);
      const id = crypto.randomUUID();
      await env.DB.prepare(
        "INSERT INTO requests (id, category, description, style, ip_hash, created, status) VALUES (?, ?, ?, ?, ?, ?, 'new')"
      ).bind(id, category, description, style, ipHash, Date.now()).run();
      return json({ ok: true, id, category });
    }
    if (path === "/api/requests" && request.method === "GET") {
      if (!env.OWNER_TOKEN || request.headers.get("X-Upload-Token") !== env.OWNER_TOKEN)
        return json({ error: "unauthorized" }, 401);
      await env.DB.prepare(
        "CREATE TABLE IF NOT EXISTS requests (id TEXT PRIMARY KEY, category TEXT, description TEXT, style TEXT, ip_hash TEXT, created INTEGER, status TEXT)"
      ).run();
      const { results } = await env.DB.prepare(
        "SELECT id, category, description, style, created, status FROM requests ORDER BY created DESC LIMIT 200"
      ).all();
      return json(results);
    }

    // --- Views / downloads (v1.54 detail stats) ---------------------------
    if (path === "/api/stats" && request.method === "POST") {
      const body = await request.json().catch(() => null);
      const id = String(body?.id || "");
      const kind = String(body?.kind || "");
      if (!id || id.length > 64 || !["view", "download"].includes(kind)) {
        return json({ error: "expected {id, kind:view|download}" }, 400);
      }
      const wall = await env.DB.prepare(
        "SELECT id FROM wallpapers WHERE id = ? AND status = 'approved'"
      ).bind(id).first();
      if (!wall) return json({ error: "not found" }, 404);
      await env.DB.prepare(
        "CREATE TABLE IF NOT EXISTS wallpaper_stats (id TEXT PRIMARY KEY, views INTEGER DEFAULT 0, downloads INTEGER DEFAULT 0)"
      ).run();
      const col = kind === "view" ? "views" : "downloads";
      await env.DB.prepare(
        `INSERT INTO wallpaper_stats (id, views, downloads) VALUES (?, ?, ?) ` +
          `ON CONFLICT(id) DO UPDATE SET ${col} = ${col} + 1`
      ).bind(id, kind === "view" ? 1 : 0, kind === "download" ? 1 : 0).run();
      const row = await env.DB.prepare(
        "SELECT views, downloads FROM wallpaper_stats WHERE id = ?"
      ).bind(id).first();
      return json({ id, views: row?.views || 0, downloads: row?.downloads || 0 });
    }

    // --- Anonymous install / active-device stats (v1.74) ----------------
    // Only a random app-generated UUID + app version are stored. No
    // ANDROID_ID, name, location, IP, or other personal data.
    if (path === "/api/app-ping" && request.method === "POST") {
      const body = await request.json().catch(() => null);
      const installId = String(body?.installId || "").toLowerCase();
      const versionName = String(body?.versionName || "");
      const versionCode = body?.versionCode;
      const uuidOk =
        /^[0-9a-f]{8}-[0-9a-f]{4}-[1-5][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/.test(installId);
      const versionOk = /^[0-9]+(\.[0-9]+){0,3}$/.test(versionName) && versionName.length <= 16;
      const codeOk = Number.isInteger(versionCode) && versionCode >= 1 && versionCode <= 100000;
      if (!uuidOk || !versionOk || !codeOk) {
        return json({ error: "expected {installId:uuid, versionName, versionCode}" }, 400);
      }
      const now = Date.now();
      await env.DB.prepare(
        "CREATE TABLE IF NOT EXISTS app_installs (" +
          "id TEXT PRIMARY KEY, first_seen INTEGER NOT NULL, last_seen INTEGER NOT NULL, " +
          "version_name TEXT NOT NULL, version_code INTEGER NOT NULL, opens INTEGER DEFAULT 1)"
      ).run();
      await env.DB.prepare(
        "INSERT INTO app_installs (id, first_seen, last_seen, version_name, version_code, opens) " +
          "VALUES (?, ?, ?, ?, ?, 1) " +
          "ON CONFLICT(id) DO UPDATE SET last_seen = excluded.last_seen, " +
          "version_name = excluded.version_name, version_code = excluded.version_code, " +
          "opens = opens + 1"
      ).bind(installId, now, now, versionName, versionCode).run();
      return json({ ok: true });
    }
    if (path === "/api/app-stats" && request.method === "GET") {
      if (!env.OWNER_TOKEN || request.headers.get("X-Upload-Token") !== env.OWNER_TOKEN)
        return json({ error: "unauthorized" }, 401);
      await env.DB.prepare(
        "CREATE TABLE IF NOT EXISTS app_installs (" +
          "id TEXT PRIMARY KEY, first_seen INTEGER NOT NULL, last_seen INTEGER NOT NULL, " +
          "version_name TEXT NOT NULL, version_code INTEGER NOT NULL, opens INTEGER DEFAULT 1)"
      ).run();
      const now = Date.now();
      const day = 24 * 3600_000;
      const totals = await env.DB.prepare(
        "SELECT COUNT(*) AS total, " +
          "SUM(CASE WHEN last_seen >= ? THEN 1 ELSE 0 END) AS active24h, " +
          "SUM(CASE WHEN last_seen >= ? THEN 1 ELSE 0 END) AS active7d, " +
          "SUM(CASE WHEN last_seen >= ? THEN 1 ELSE 0 END) AS active30d " +
          "FROM app_installs"
      ).bind(now - day, now - 7 * day, now - 30 * day).first();
      const { results } = await env.DB.prepare(
        "SELECT version_name, version_code, COUNT(*) AS n FROM app_installs " +
          "GROUP BY version_name, version_code ORDER BY version_code DESC, version_name DESC"
      ).all();
      const total = totals?.total || 0;
      const pct = (n) => total > 0 ? Math.round((n / total) * 100) : 0;
      const versions = [];
      results.slice(0, 2).forEach((r, i) => {
        versions.push({
          label: `v${r.version_name}` + (i === 0 && r.version_name === LATEST.versionName ? " · new" : ""),
          versionName: r.version_name,
          versionCode: r.version_code,
          count: r.n,
          percent: pct(r.n),
        });
      });
      const older = results.slice(2).reduce((sum, r) => sum + r.n, 0);
      if (older > 0) {
        versions.push({
          label: "Older versions", versionName: "", versionCode: 0,
          count: older, percent: pct(older),
        });
      }
      return json({
        total,
        active24h: totals?.active24h || 0,
        active7d: totals?.active7d || 0,
        active30d: totals?.active30d || 0,
        versions,
        generatedAt: now,
      });
    }

    // --- Moderation -------------------------------------------------------
    if (path === "/api/moderate" && request.method === "POST") {
      if (
        !env.OWNER_TOKEN ||
        request.headers.get("X-Upload-Token") !== env.OWNER_TOKEN
      ) {
        return json({ error: "unauthorized" }, 401);
      }
      const body = await request.json().catch(() => null);
      if (!body?.id || !["approve", "reject"].includes(body.action)) {
        return json({ error: "expected {id, action}" }, 400);
      }
      if (body.action === "approve") {
        await env.DB.prepare(
          "UPDATE wallpapers SET status = 'approved' WHERE id = ?"
        )
          .bind(body.id)
          .run();
      } else {
        const row = await env.DB.prepare(
          "SELECT r2_key FROM wallpapers WHERE id = ?"
        )
          .bind(body.id)
          .first();
        if (row) await env.WALLS.delete(row.r2_key);
        await env.DB.prepare("DELETE FROM wallpapers WHERE id = ?")
          .bind(body.id)
          .run();
      }
      return json({ ok: true });
    }

    return json({ error: "not found" }, 404);
  },
};
