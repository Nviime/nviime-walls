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
        val type: String = "image"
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
                        type = o.optString("type", "image")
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

    fun mimeFor(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "png" -> "image/png"
        "webp" -> "image/webp"
        "gif" -> "image/gif"
        "mp4" -> "video/mp4"
        "webm" -> "video/webm"
        else -> "image/jpeg"
    }
}
