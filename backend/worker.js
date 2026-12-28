// Nviime Walls — online gallery backend (Cloudflare Worker)
// Storage: KV namespace binding "WALLS" for image files (R2 needs dashboard
// enablement + payment method; KV free tier holds 1 GB, values up to 25 MB),
// D1 database binding "DB"
// for metadata. Secrets: OWNER_TOKEN (uploads with this token are approved
// immediately; uploads without it are held as "pending" for moderation).
//
// API:
//   GET  /api/wallpapers        -> JSON array, newest approved first (max 100)
//   POST /api/upload            -> multipart form: file (image), title (text)
//                                  optional header X-Upload-Token: OWNER_TOKEN
//   GET  /img/<id>              -> the image bytes (long cache)
//   POST /api/moderate          -> JSON {id, action:"approve"|"reject"}
//                                  requires X-Upload-Token: OWNER_TOKEN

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

    // --- Feed -------------------------------------------------------------
    if (path === "/api/wallpapers" && request.method === "GET") {
      const { results } = await env.DB.prepare(
        "SELECT id, title, category, width, height, size, created, r2_key FROM wallpapers " +
          "WHERE status = 'approved' ORDER BY created DESC LIMIT 100"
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
      const CATEGORIES = ["Live","Blossom","Anime","Cars","Birds","Cartoons","Cute","Nature","Space","Architecture","City","Abstract","Other"];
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
