package com.nviime.walls

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

/**
 * Online gallery client for the deployed Cloudflare backend
 * (Worker + KV image storage + D1 metadata).
 *  - fetchFeed():    GET  $BASE_URL/api/wallpapers
 *                    -> JSON array of {id,title,url,width,height,size,created,category}
 *  - uploadOnline(): POST $BASE_URL/api/upload
 *                    (multipart: "file", "title", "width", "height", "category";
 *                     header X-Upload-Token approves instantly)
 * Both must be called off the UI thread.
 */
object Backend {
    const val BASE_URL = "https://nviime-walls.nviime.workers.dev"
    const val OWNER_TOKEN = "YOUR_OWNER_TOKEN"

    val isConfigured: Boolean get() = BASE_URL.isNotEmpty()

    data class RemoteWallpaper(
        val id: String,
        val title: String,
        val url: String,
        val width: Int,
        val height: Int,
        val size: Long,
        val created: Long,
        val category: String = "Other",
        val type: String = "image",
        val views: Long = 0,
        val downloads: Long = 0
    )

    fun fetchFeed(): List<RemoteWallpaper> {
        check(isConfigured) { "Backend not configured" }
        val conn = (URL("$BASE_URL/api/wallpapers").openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 15000
            readTimeout = 30000
            setRequestProperty("Accept", "application/json")
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) throw IllegalStateException("Feed request failed: HTTP $code")
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val arr = JSONArray(body)
            val out = ArrayList<RemoteWallpaper>(arr.length())
            for (i in 0 until arr.length()) {
                val o: JSONObject = arr.getJSONObject(i)
                out.add(
                    RemoteWallpaper(
                        id = o.optString("id"),
                        title = o.optString("title", "Untitled"),
                        url = o.optString("url"),
                        width = o.optInt("width"),
                        height = o.optInt("height"),
                        size = o.optLong("size"),
                        created = o.optLong("created"),
                        category = o.optString("category", "Other").ifBlank { "Other" },
                        type = o.optString("type", "image"),
                        views = o.optLong("views"),
                        downloads = o.optLong("downloads")
                    )
                )
            }
            return out
        } finally {
            conn.disconnect()
        }
    }

    /** Uploads the original file bytes untouched. Returns the server JSON response. */
    fun uploadOnline(
        file: File, title: String, width: Int, height: Int, category: String = "Other"
    ): JSONObject {
        check(isConfigured) { "Backend not configured" }
        val boundary = "----NviimeWalls" + System.currentTimeMillis()
        val conn = (URL("$BASE_URL/api/upload").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 15000
            readTimeout = 120000
            setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            setRequestProperty("X-Upload-Token", OWNER_TOKEN)
        }
        try {
            conn.outputStream.use { out ->
                val writer = OutputStreamWriter(out, Charsets.UTF_8)
                writer.write("--$boundary\r\n")
                writer.write("Content-Disposition: form-data; name=\"title\"\r\n\r\n")
                writer.write(title)
                writer.write("\r\n")
                writer.write("--$boundary\r\n")
                writer.write("Content-Disposition: form-data; name=\"width\"\r\n\r\n")
                writer.write(width.toString())
                writer.write("\r\n")
                writer.write("--$boundary\r\n")
                writer.write("Content-Disposition: form-data; name=\"height\"\r\n\r\n")
                writer.write(height.toString())
                writer.write("\r\n")
                writer.write("--$boundary\r\n")
                writer.write("Content-Disposition: form-data; name=\"category\"\r\n\r\n")
                writer.write(category)
                writer.write("\r\n")
                writer.write("--$boundary\r\n")
                writer.write(
                    "Content-Disposition: form-data; name=\"file\"; filename=\"${file.name}\"\r\n"
                )
                writer.write("Content-Type: ${mimeFor(file.name)}\r\n\r\n")
                writer.flush()
                file.inputStream().use { it.copyTo(out) }
                out.flush()
                writer.write("\r\n--$boundary--\r\n")
                writer.flush()
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() } ?: ""
            if (code !in 200..299) throw IllegalStateException("Upload failed: HTTP $code $body")
            return if (body.isBlank()) JSONObject() else JSONObject(body)
        } finally {
            conn.disconnect()
        }
    }

    data class AppVersion(
        val versionCode: Int,
        val versionName: String,
        val publicVersion: String,
        val apkUrl: String,
        val notes: String
    )

    /** Latest published release from GET /api/version. Call off the UI thread. */
    fun fetchVersion(): AppVersion {
        check(isConfigured) { "Backend not configured" }
        val conn = (URL("$BASE_URL/api/version").openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10000
            readTimeout = 15000
            setRequestProperty("Accept", "application/json")
            // Never serve a stale cached version check.
            useCaches = false
            setRequestProperty("Cache-Control", "no-cache")
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) throw IllegalStateException("Version request failed: HTTP $code")
            val o = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
            return AppVersion(
                versionCode = o.optInt("versionCode"),
                versionName = o.optString("versionName"),
                publicVersion = o.optString("publicVersion"),
                apkUrl = o.optString("apkUrl"),
                notes = o.optString("notes")
            )
        } finally {
            conn.disconnect()
        }
    }

    /** POST /api/request {category,description,style}. Call off UI thread. */
    fun sendRequest(category: String, description: String, style: String): JSONObject {
        check(isConfigured) { "Backend not configured" }
        val conn = (URL("$BASE_URL/api/request").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"; doOutput = true
            connectTimeout = 15000; readTimeout = 30000
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Accept", "application/json")
        }
        try {
            val payload = JSONObject().put("category", category)
                .put("description", description).put("style", style).toString()
            conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() } ?: ""
            if (code !in 200..299) throw IllegalStateException("Request failed: HTTP $code $body")
            return if (body.isBlank()) JSONObject() else JSONObject(body)
        } finally { conn.disconnect() }
    }

    data class WallpaperRequest(
        val id: String, val category: String, val description: String,
        val style: String, val created: Long, val status: String
    )

    /** GET /api/requests (owner-only). Call off UI thread. */
    fun fetchRequests(): List<WallpaperRequest> {
        check(isConfigured) { "Backend not configured" }
        val conn = (URL("$BASE_URL/api/requests").openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 15000; readTimeout = 30000
            setRequestProperty("Accept", "application/json")
            setRequestProperty("X-Upload-Token", OWNER_TOKEN)
            useCaches = false
            setRequestProperty("Cache-Control", "no-cache")
        }
        try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() } ?: ""
            if (code !in 200..299) throw IllegalStateException("Requests failed: HTTP $code")
            val arr = JSONArray(body)
            val out = ArrayList<WallpaperRequest>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                out.add(WallpaperRequest(
                    id = o.optString("id"),
                    category = o.optString("category", "Other").ifBlank { "Other" },
                    description = o.optString("description"),
                    style = o.optString("style"),
                    created = o.optLong("created"),
                    status = o.optString("status", "new").ifBlank { "new" }
                ))
            }
            return out
        } finally { conn.disconnect() }
    }

    /** POST /api/stats {id,kind} -> {id,views,downloads}. Call off UI thread. */
    fun recordStat(id: String, kind: String): JSONObject {
        check(isConfigured) { "Backend not configured" }
        val conn = (URL("$BASE_URL/api/stats").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"; doOutput = true
            connectTimeout = 10000; readTimeout = 15000
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Accept", "application/json")
        }
        try {
            val payload = JSONObject().put("id", id).put("kind", kind).toString()
            conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() } ?: ""
            if (code !in 200..299) throw IllegalStateException("Stats failed: HTTP $code")
            return if (body.isBlank()) JSONObject() else JSONObject(body)
        } finally { conn.disconnect() }
    }

    /** POST /api/app-ping {installId,versionName,versionCode}.
     *  Anonymous random UUID + app version only. Call off UI thread. */
    fun pingApp(installId: String, versionName: String, versionCode: Long) {
        check(isConfigured) { "Backend not configured" }
        val conn = (URL("$BASE_URL/api/app-ping").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"; doOutput = true
            connectTimeout = 10000; readTimeout = 15000
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Accept", "application/json")
        }
        try {
            val payload = JSONObject().put("installId", installId)
                .put("versionName", versionName).put("versionCode", versionCode).toString()
            conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            if (code !in 200..299) throw IllegalStateException("App ping failed: HTTP $code")
        } finally { conn.disconnect() }
    }

    data class AppVersionStat(
        val label: String, val count: Long, val percent: Int
    )

    data class AppStats(
        val total: Long, val active24h: Long, val active7d: Long,
        val active30d: Long, val versions: List<AppVersionStat>
    )

    /** GET /api/app-stats (owner-only). Call off UI thread. */
    fun fetchAppStats(): AppStats {
        check(isConfigured) { "Backend not configured" }
        val conn = (URL("$BASE_URL/api/app-stats").openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 15000; readTimeout = 30000
            setRequestProperty("Accept", "application/json")
            setRequestProperty("X-Upload-Token", OWNER_TOKEN)
            useCaches = false
            setRequestProperty("Cache-Control", "no-cache")
        }
        try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() } ?: ""
            if (code !in 200..299) throw IllegalStateException("App stats failed: HTTP $code")
            val o = JSONObject(body)
            val arr = o.optJSONArray("versions") ?: JSONArray()
            val versions = ArrayList<AppVersionStat>(arr.length())
            for (i in 0 until arr.length()) {
                val v = arr.getJSONObject(i)
                versions.add(AppVersionStat(
                    label = v.optString("label", "Older versions"),
                    count = v.optLong("count"),
                    percent = v.optInt("percent")
                ))
            }
            return AppStats(
                total = o.optLong("total"),
                active24h = o.optLong("active24h"),
                active7d = o.optLong("active7d"),
                active30d = o.optLong("active30d"),
                versions = versions
            )
        } finally { conn.disconnect() }
    }

    fun mimeFor(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "apk" -> "application/vnd.android.package-archive"
        "png" -> "image/png"
        "webp" -> "image/webp"
        "gif" -> "image/gif"
        "mp4" -> "video/mp4"
        "webm" -> "video/webm"
        else -> "image/jpeg"
    }
}
