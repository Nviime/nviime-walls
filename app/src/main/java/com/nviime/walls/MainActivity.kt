package com.nviime.walls

import android.animation.ValueAnimator
import android.app.Activity
import android.app.AlertDialog
import android.app.WallpaperManager
import android.content.ClipData
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.graphics.Outline
import android.graphics.Path
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.WindowInsets
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.webkit.MimeTypeMap
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max

class MainActivity : Activity() {

    data class WallpaperItem(
        val title: String,
        val seedAsset: String?,   // non-null for bundled seeds (cannot be deleted)
        val file: File?,          // non-null for uploads
        val width: Int,
        val height: Int,
        val size: Long,
        val added: Long,
        val remoteUrl: String? = null,
        val remoteId: String? = null,
        val category: String = "Other",
        val isLive: Boolean = false
    ) {
        val key: String get() = seedAsset ?: remoteUrl ?: (file?.absolutePath ?: title)
        /** Stable id for favorites: online id / local filename / seed asset name. */
        val favId: String get() = remoteId ?: file?.name ?: seedAsset ?: title
        val isSeed: Boolean get() = seedAsset != null
        val isRemote: Boolean get() = remoteUrl != null
        val badge: String
            get() = when {
                max(width, height) >= 3840 -> "4K"
                max(width, height) >= 1920 -> "HD"
                else -> "SD"
            }
    }


    companion object {
        private const val BG = 0xFF0A3532.toInt()
        private const val PLUM = 0xFF0E4540.toInt()
        private const val CARD = 0xFF10403B.toInt()
        private const val GLASS = 0xCC0E3A36.toInt()
        private const val ACCENT = 0xFF84223C.toInt()
        private const val ACCENT_LIGHT = 0xFF7FE7DC.toInt()
        private const val HEART_PINK = 0xFFE5497A.toInt()
        private const val HEART_RED = 0xFFFF2E3E.toInt()
        private const val CYAN = 0xFF19E3E0.toInt()
        private const val INK = 0xFF10302C.toInt()
        private const val TEXT = 0xFFF4FAF8.toInt()
        private const val MUTED = 0xFFA9CFC8.toInt()
        private const val GREEN = 0xFF4ADE80.toInt()
        private const val REQ_PICK = 1001
        private val SEEDS = listOf(
            "christmas-eve.jpg" to "Christmas Eve",
            "christmas-day.jpg" to "Christmas Day",
            "winter-blossom.jpg" to "Winter Blossom",
            "new-year.jpg" to "New Year"
        )
        val CATEGORIES = listOf(
            "Live", "Blossom", "Anime", "Cars", "Birds", "Cartoons", "Cute",
            "Nature", "Space", "Architecture", "City", "Abstract", "Other"
        )
        // Staggered card aspect ratios (height / width) for the masonry feel.
        private val RATIOS = floatArrayOf(1.5f, 1.12f, 1.68f, 1.28f, 1.42f, 1.05f, 1.6f, 1.22f)
    }

    private val thumbCache = ConcurrentHashMap<String, Bitmap>()
    private var items: List<WallpaperItem> = emptyList()
    private var onlineItems: List<WallpaperItem> = emptyList()
    private var onlineLoading = true
    private var onlineOk = false
    private var previewing = false
    /** True while the detail wallpaper is shown truly full screen (no UI). */
    private var fullPreview = false
    private var exitFullPreview: (() -> Unit)? = null

    private var searchQuery = ""
    /** Reference home tabs: "All", "Trending" (newest), "Popular" (favorites/featured). */
    private var homeTab = "All"
    private var searchVisible = false
    /** null = sections home, "Favorites", or one of CATEGORIES. */
    private var selectedCategory: String? = null
    private val favorites = HashSet<String>()

    // Live gallery skeleton refs (null/stale while previewing).
    private var statusText: TextView? = null
    private var statusDot: View? = null
    private var statusProgress: ProgressBar? = null
    private var chipsRow: LinearLayout? = null
    private var tabsRow: LinearLayout? = null
    private var searchRowRef: View? = null
    private var searchField: EditText? = null
    private var latestCountText: TextView? = null
    private var gridBox: LinearLayout? = null
    private var navHomeBox: FrameLayout? = null
    private var navSectionsBox: FrameLayout? = null
    private var navFavBox: FrameLayout? = null
    private var navSettingsBox: FrameLayout? = null
    private var navDock: FrameLayout? = null
    private var navPill: FrameLayout? = null
    private var navIndex = -1
    private var pillAnimator: ValueAnimator? = null
    private var settingsOpen = false
    /** True while browsing sections (image dock item stays selected on sections home). */
    private var dockBrowse = false
    private var scrollRef: ScrollView? = null
    private var screenRoot: View? = null
    /** Glass views whose blurred backdrop must refresh (scroll, thumb load). */
    private val blurViews = ArrayList<View>()
    private fun registerBlurView(v: View) { if (v !in blurViews) blurViews.add(v) }
    private fun invalidateBlurViews() {
        val it = blurViews.iterator()
        while (it.hasNext()) {
            val v = it.next()
            if (v.isAttachedToWindow) v.invalidate() else it.remove()
        }
    }
    private var sectionsAnchor: View? = null
    private var previewPlayer: MediaPlayer? = null
    private fun stopPreviewPlayer() {
        try { previewPlayer?.stop() } catch (e: Exception) {}
        try { previewPlayer?.release() } catch (e: Exception) {}
        previewPlayer = null
    }

    /** Local seeds/uploads first, then online items whose title is not already local. */
    private fun displayItems(): List<WallpaperItem> {
        val localTitles = items.map { it.title.lowercase(Locale.US) }.toSet()
        return items + onlineItems.filter { it.title.lowercase(Locale.US) !in localTitles }
    }

    private fun normalizeCategory(c: String?): String =
        CATEGORIES.firstOrNull { it.equals(c?.trim(), ignoreCase = true) } ?: "Other"

    /** Items for grid pages (search results, a category section, favorites). */
    private fun gridItems(): List<WallpaperItem> {
        var list = displayItems()
        val q = searchQuery.trim().lowercase(Locale.US)
        list = when {
            q.isNotEmpty() -> list.filter { it.title.lowercase(Locale.US).contains(q) }
            selectedCategory == "Favorites" -> list.filter { it.favId in favorites }
            selectedCategory != null -> list.filter { it.category == selectedCategory }
            else -> list
        }
        return list
    }

    private fun openCategory(category: String?) {
        homeTab = "All"
        settingsOpen = false
        dockBrowse = category != null && category != "Favorites"
        selectedCategory = category
        renderChips()
        updateNavSelection()
        renderContent()
        scrollRef?.post { scrollRef?.smoothScrollTo(0, 0) }
    }

    private fun goHome(scrollToSections: Boolean) {
        val wasSearching = searchQuery.isNotBlank()
        searchQuery = ""
        homeTab = "All"
        settingsOpen = false
        dockBrowse = scrollToSections
        selectedCategory = null
        if (wasSearching) {
            buildGallery()
        } else {
            renderChips()
            updateNavSelection()
            renderContent()
        }
        scrollRef?.post {
            val target = if (scrollToSections) {
                var y = 0
                var v: View? = sectionsAnchor
                while (v != null && v !is ScrollView) {
                    y += v.top
                    v = v.parent as? View
                }
                max(0, y - dp(12))
            } else 0
            scrollRef?.smoothScrollTo(0, target)
        }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    /**
     * True edge-to-edge (v1.29 fix): v1.28 only set the legacy
     * LAYOUT_FULLSCREEN flag, so on the OnePlus the window was
     * letterboxed below the camera cutout / status area and Preview
     * showed a black bar across the top. Now: decor does not fit
     * system windows, bars are transparent, and the layout extends
     * into the display cutout on the short edges, so the wallpaper
     * (static ImageView and live TextureView, both MATCH_PARENT
     * center-crop) fills the physical screen including behind the
     * status bar and camera. Immersive hides both bars (swipe
     * reveals them transiently); exiting restores transparent bars
     * over the wallpaper/detail.
     */
    private fun applyEdgeToEdge(immersive: Boolean) {
        // v1.30 crash hardening: v1.29 crashed on launch on the
        // OnePlus 15. Every window call below is isolated in its
        // own try/catch (Throwable, so even NoSuchMethodError /
        // linkage errors on OEM builds cannot take the app down),
        // with strict SDK guards and null checks. If any piece
        // fails, the app still opens normally; worst case the
        // preview keeps a bar instead of crashing.
        try {
            val w = window ?: return
            try { w.statusBarColor = Color.TRANSPARENT } catch (t: Throwable) {}
            try { w.navigationBarColor = Color.TRANSPARENT } catch (t: Throwable) {}
            if (Build.VERSION.SDK_INT >= 28) {
                try {
                    val attrs = w.attributes
                    if (attrs != null &&
                        attrs.layoutInDisplayCutoutMode !=
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                    ) {
                        attrs.layoutInDisplayCutoutMode =
                            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                        w.attributes = attrs
                    }
                } catch (t: Throwable) {}
            }
            if (Build.VERSION.SDK_INT >= 30) {
                try { w.setDecorFitsSystemWindows(false) } catch (t: Throwable) {}
                try {
                    val controller = w.insetsController
                    if (controller != null) {
                        try {
                            controller.systemBarsBehavior =
                                android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                        } catch (t: Throwable) {}
                        try {
                            val types = WindowInsets.Type.statusBars() or
                                WindowInsets.Type.navigationBars()
                            if (immersive) controller.hide(types) else controller.show(types)
                        } catch (t: Throwable) {}
                    }
                } catch (t: Throwable) {}
            }
            try {
                val decor = w.decorView
                if (decor != null) {
                    @Suppress("DEPRECATION")
                    decor.systemUiVisibility =
                        View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                        View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                        View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                        (if (immersive) {
                            View.SYSTEM_UI_FLAG_FULLSCREEN or
                            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        } else 0)
                }
            } catch (t: Throwable) {}
        } catch (t: Throwable) {
            // Never let edge-to-edge setup crash startup.
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // Re-hide bars if a swipe revealed them during full preview.
        try {
            if (hasFocus && fullPreview) applyEdgeToEdge(immersive = true)
        } catch (t: Throwable) {}
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        loadFavorites()
        refresh()
        // After content exists; hardened so it can never crash launch.
        applyEdgeToEdge(immersive = false)
    }

    @Deprecated("Deprecated in Java")
    override fun onPause() {
        super.onPause()
        try { previewPlayer?.pause() } catch (e: Exception) {}
    }

    override fun onResume() {
        super.onResume()
        if (previewing) try { previewPlayer?.start() } catch (e: Exception) {}
    }

    override fun onDestroy() {
        stopPreviewPlayer()
        super.onDestroy()
    }

    override fun onBackPressed() {
        if (fullPreview) {
            exitFullPreview?.invoke()
        } else if (previewing) {
            previewing = false
            buildGallery()
        } else if (settingsOpen || selectedCategory != null || searchQuery.isNotBlank()) {
            goHome(scrollToSections = false)
        } else {
            @Suppress("DEPRECATION")
            super.onBackPressed()
        }
    }

    // ---------- favorites ----------

    private fun loadFavorites() {
        try {
            val prefs = getSharedPreferences("nviime_walls_ui", Context.MODE_PRIVATE)
            favorites.clear()
            favorites.addAll(prefs.getStringSet("favorites", emptySet()) ?: emptySet())
        } catch (e: Exception) {
            // Favorites are additive; never block startup on them.
        }
    }

    private fun saveFavorites() {
        try {
            getSharedPreferences("nviime_walls_ui", Context.MODE_PRIVATE)
                .edit().putStringSet("favorites", HashSet(favorites)).apply()
        } catch (e: Exception) {
            // Non-fatal.
        }
    }

    private fun toggleFavorite(item: WallpaperItem) {
        if (item.favId in favorites) favorites.remove(item.favId) else favorites.add(item.favId)
        saveFavorites()
    }

    private fun isFavorite(item: WallpaperItem): Boolean = item.favId in favorites

    // ---------- data (storage format unchanged from v1.0) ----------

    private fun wallpapersDir(): File = File(filesDir, "wallpapers").apply { mkdirs() }
    private fun metadataFile(): File = File(filesDir, "metadata.json")

    private fun loadItems(): List<WallpaperItem> {
        val out = ArrayList<WallpaperItem>()
        for ((asset, title) in SEEDS) {
            try {
                val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                assets.open(asset).use { BitmapFactory.decodeStream(it, null, opts) }
                var size = 0L
                assets.open(asset).use { input ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        size += n
                    }
                }
                out.add(WallpaperItem(title, asset, null, opts.outWidth, opts.outHeight, size, 0L, category = "Blossom"))
            } catch (e: Exception) {
                // Skip a broken seed rather than crash.
            }
        }
        try {
            val mf = metadataFile()
            if (mf.isFile) {
                val arr = JSONArray(mf.readText())
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val f = File(wallpapersDir(), File(o.optString("filename")).name)
                    if (!f.isFile) continue
                    out.add(
                        WallpaperItem(
                            title = o.optString("title", "Untitled"),
                            seedAsset = null,
                            file = f,
                            width = o.optInt("width"),
                            height = o.optInt("height"),
                            size = o.optLong("size", f.length()),
                            added = o.optLong("added"),
                            category = normalizeCategory(o.optString("category", "Other")),
                            isLive = o.optBoolean("live", false)
                        )
                    )
                }
            }
        } catch (e: Exception) {
            // Corrupt metadata: show seeds only.
        }
        return out
    }

    @Synchronized
    private fun saveMetadata() {
        try {
            val arr = JSONArray()
            for (item in items) {
                if (item.isSeed) continue
                arr.put(JSONObject().apply {
                    put("title", item.title)
                    put("filename", item.file!!.name)
                    put("width", item.width)
                    put("height", item.height)
                    put("size", item.size)
                    put("added", item.added)
                    put("category", item.category)
                    put("live", item.isLive)
                })
            }
            metadataFile().writeText(arr.toString())
        } catch (e: Exception) {
            toast("Could not save library: ${e.message}")
        }
    }

    private fun refresh() {
        Thread {
            val loaded = loadItems()
            runOnUiThread {
                items = loaded
                previewing = false
                buildGallery()
            }
            fetchOnline()
        }.start()
    }

    private fun fetchOnline() {
        if (!Backend.isConfigured) {
            onlineLoading = false
            onlineOk = false
            return
        }
        onlineLoading = true
        runOnUiThread { if (!previewing) updateStatus() }
        Thread {
            try {
                val feed = Backend.fetchFeed()
                onlineItems = feed.map { r ->
                    WallpaperItem(
                        title = r.title,
                        seedAsset = null,
                        file = null,
                        width = r.width,
                        height = r.height,
                        size = r.size,
                        added = r.created,
                        remoteUrl = r.url,
                        remoteId = r.id,
                        category = normalizeCategory(r.category),
                        isLive = r.type == "video" || r.category.equals("Live", true)
                    )
                }
                onlineOk = true
            } catch (e: Exception) {
                onlineOk = false
            }
            onlineLoading = false
            runOnUiThread {
                if (!previewing) {
                    updateStatus()
                    renderContent()
                }
            }
        }.start()
    }

    // ---------- image helpers ----------

    /** Downloads a remote wallpaper once into cache; returns the cached file. */
    private fun ensureRemoteFile(item: WallpaperItem): File {
        val dir = File(cacheDir, "online").apply { mkdirs() }
        val safeId = (item.remoteId ?: item.title).replace(Regex("[^A-Za-z0-9_-]"), "_")
        val dest = File(dir, "$safeId." + if (item.isLive) "mp4" else "img")
        if (dest.isFile && dest.length() > 0) return dest
        var current = item.remoteUrl ?: throw IllegalStateException("No online URL")
        var redirects = 0
        while (true) {
            val conn = (URL(current).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 15000
                readTimeout = 60000
                setRequestProperty("User-Agent", "NviimeWalls/1.2 (Android)")
            }
            val code = conn.responseCode
            if (code in 300..399) {
                val location = conn.getHeaderField("Location")
                    ?: throw IllegalStateException("Redirect without location")
                conn.disconnect()
                if (++redirects > 5) throw IllegalStateException("Too many redirects")
                current = URL(URL(current), location).toString()
                continue
            }
            if (code !in 200..299) {
                conn.disconnect()
                throw IllegalStateException("Download failed: HTTP $code")
            }
            val tmp = File(dir, "$safeId.tmp")
            conn.inputStream.use { inp -> tmp.outputStream().use { inp.copyTo(it) } }
            conn.disconnect()
            if (tmp.length() == 0L) {
                tmp.delete()
                throw IllegalStateException("Downloaded file was empty")
            }
            tmp.renameTo(dest)
            return dest
        }
    }

    private fun openStream(item: WallpaperItem): InputStream = when {
        item.seedAsset != null -> assets.open(item.seedAsset)
        item.isRemote -> FileInputStream(ensureRemoteFile(item))
        else -> FileInputStream(item.file!!)
    }

    private fun decodeSampled(item: WallpaperItem, maxDim: Int): Bitmap? {
        if (item.isLive) {
            val f = if (item.isRemote) ensureRemoteFile(item) else item.file ?: return null
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(f.absolutePath)
                val frame = retriever.getFrameAtTime(500_000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                    ?: retriever.frameAtTime ?: return null
                val scale = maxDim.toFloat() / max(frame.width, frame.height)
                return if (scale < 1f) Bitmap.createScaledBitmap(
                    frame, (frame.width * scale).toInt().coerceAtLeast(1),
                    (frame.height * scale).toInt().coerceAtLeast(1), true
                ) else frame
            } finally {
                try { retriever.release() } catch (e: Exception) {}
            }
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        openStream(item).use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxDim) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        return openStream(item).use { BitmapFactory.decodeStream(it, null, opts) }
    }

    private fun loadThumb(item: WallpaperItem, imageView: ImageView, maxDim: Int) {
        val key = item.key + "@" + maxDim
        imageView.tag = key
        thumbCache[key]?.let {
            imageView.setImageBitmap(it)
            return
        }
        imageView.setImageBitmap(null)
        Thread {
            try {
                val bmp = decodeSampled(item, maxDim)
                if (bmp != null) {
                    thumbCache[key] = bmp
                    runOnUiThread {
                        if (imageView.tag == key) {
                            imageView.setImageBitmap(bmp)
                            invalidateBlurViews()
                        }
                    }
                }
            } catch (e: Exception) {
                // Leave placeholder colour.
            }
        }.start()
    }

    private fun formatSize(bytes: Long): String = when {
        bytes >= 1024 * 1024 -> String.format(Locale.US, "%.1f MB", bytes / 1048576.0)
        bytes >= 1024 -> String.format(Locale.US, "%.0f KB", bytes / 1024.0)
        else -> "$bytes B"
    }

    private fun metaLine(item: WallpaperItem): String =
        "${item.width} × ${item.height} · ${formatSize(item.size)}"

    // ---------- UI helpers ----------

    private fun rounded(color: Int, radiusDp: Int, strokeColor: Int? = null): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp).toFloat()
            setColor(color)
            if (strokeColor != null) setStroke(dp(1), strokeColor)
        }

    private fun roundedTop(color: Int, radiusDp: Int): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            val r = dp(radiusDp).toFloat()
            cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
            setColor(color)
        }

    private fun gradient(
        orientation: GradientDrawable.Orientation,
        colors: IntArray,
        radiusDp: Int = 0
    ): GradientDrawable = GradientDrawable(orientation, colors).apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = dp(radiusDp).toFloat()
    }

    private fun circle(color: Int, strokeColor: Int? = null): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(color)
            if (strokeColor != null) setStroke(dp(1), strokeColor)
        }

    private fun clipRounded(view: View, radiusDp: Int) {
        view.clipToOutline = true
        view.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, outline: Outline) {
                outline.setRoundRect(0, 0, v.width, v.height, dp(radiusDp).toFloat())
            }
        }
    }

    /** Perfect stadium fill: corner radius is derived from the actual
     *  bounds height at draw time (radius = height / 2), so the ends are
     *  always semicircles whatever height layout gives the view. A fixed
     *  GradientDrawable radius larger than half the rendered height
     *  flattens/clips the top edge (the v1.8 Apply pill bug). */
    private class StadiumDrawable(private val fillColor: Int) : Drawable() {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = fillColor
            style = Paint.Style.FILL
        }

        override fun draw(canvas: Canvas) {
            val b = bounds
            val r = b.height() / 2f
            canvas.drawRoundRect(
                RectF(b.left.toFloat(), b.top.toFloat(), b.right.toFloat(), b.bottom.toFloat()),
                r, r, paint
            )
        }

        override fun getOutline(outline: Outline) {
            outline.setRoundRect(bounds, bounds.height() / 2f)
        }

        override fun setAlpha(alpha: Int) {
            paint.alpha = alpha
            invalidateSelf()
        }

        override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) {
            paint.colorFilter = colorFilter
            invalidateSelf()
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    /**
     * Liquid glass EXACTLY like Nviime's reference photo (v1.14):
     * translucent frosted surfaces where content behind is BLURRED and
     * dimmed — not sharp see-through (v1.10-v1.12) and not opaque solid
     * (v1.13). Mechanism (API 31+): the backdrop behind the surface is
     * recorded into a RenderNode (expanded by the blur radius so edges
     * sample real content), blurred with RenderEffect.createBlurEffect
     * (~28dp radius), clipped to the glass shape, then a translucent
     * tint (25-45% alpha), thin 1dp rim (35-50% white) and subtle top
     * sheen are drawn over it. Text/images behind become unrecognizable
     * color smears, like the photo.
     * Surfaces over the plain teal gradient (chips, panel, settings)
     * pass no backdrop: blur of a gradient is the gradient, so the
     * translucent tint over it is the same look.
     * Below API 31 (or if capture is unavailable) the v1.13 near-opaque
     * frosted fill is drawn instead — graceful fallback, minSdk stays 26.
     * radiusDp: -1 = oval/circle, -2 = stadium, else fixed corner dp.
     * backdropRoot: view whose coordinate space the backdrop lambda
     * draws in; backdrop: draws the content behind this surface.
     */
    private class LiquidGlassDrawable(
        private val density: Float,
        private val radiusDp: Int,
        private val colors: IntArray,
        edgeColor: Int,
        private val sheenAlpha: Int = 0x2E,
        private val backdropRoot: (() -> View?)? = null,
        private val backdrop: ((Canvas) -> Unit)? = null,
        private val fallbackColors: IntArray = colors,
        private val edgeWidthDp: Float = 1f,
        /** Soft radial top highlight on circles (dock discs, v1.26):
         *  reads as glass volume, not an inner ring. */
        private val circleSheen: Boolean = false
    ) : Drawable() {
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val circleSheenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
        private val edgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = edgeColor
            strokeWidth = edgeWidthDp * density
        }
        private var node: RenderNode? = null

        companion object {
            /** True while recording a backdrop: glass inside the captured
             *  content draws tint-only, so capture never recurses. */
            @Volatile var capturing = false
            const val BLUR_RADIUS_DP = 28f
        }

        private fun radius(b: Rect): Float = when (radiusDp) {
            -1 -> minOf(b.width(), b.height()) / 2f
            -2 -> b.height() / 2f
            else -> minOf(radiusDp * density, b.height() / 2f)
        }

        private fun gradientFor(colors: IntArray, b: Rect) = LinearGradient(
            b.left.toFloat(), b.top.toFloat(),
            b.right.toFloat(), b.bottom.toFloat(),
            colors, floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP
        )

        override fun onBoundsChange(bounds: Rect) {
            sheenPaint.shader = LinearGradient(
                0f, bounds.top.toFloat(), 0f, bounds.top + bounds.height() * 0.55f,
                intArrayOf((sheenAlpha shl 24) or 0xFFFFFF, 0x00FFFFFF),
                null, Shader.TileMode.CLAMP
            )
        }

        /** Records + blurs the backdrop; returns true if drawn. */
        private fun drawBlurredBackdrop(canvas: Canvas, b: Rect, r: Float): Boolean {
            if (android.os.Build.VERSION.SDK_INT < 31) return false
            if (capturing || !canvas.isHardwareAccelerated) return false
            val root = backdropRoot?.invoke() ?: return false
            val drawBackdrop = backdrop ?: return false
            val host = callback as? View ?: return false
            if (b.width() <= 0 || b.height() <= 0 || root.width <= 0) return false
            val hostLoc = IntArray(2); host.getLocationInWindow(hostLoc)
            val rootLoc = IntArray(2); root.getLocationInWindow(rootLoc)
            // Host position in backdrop-root coordinates (bounds offset
            // included: background bounds may not start at 0,0).
            val hx = (hostLoc[0] - rootLoc[0] + b.left).toFloat()
            val hy = (hostLoc[1] - rootLoc[1] + b.top).toFloat()
            val pad = (BLUR_RADIUS_DP * density).toInt()
            val w = b.width() + pad * 2
            val h = b.height() + pad * 2
            val n = node ?: RenderNode("liquidGlassBackdrop").also { node = it }
            n.setPosition(0, 0, w, h)
            capturing = true
            try {
                val rec = n.beginRecording(w, h)
                // Cull everything outside the expanded capture region so
                // recording the scrolling grid stays cheap.
                rec.clipRect(0, 0, w, h)
                rec.translate(pad - hx, pad - hy)
                drawBackdrop(rec)
                n.endRecording()
            } catch (e: Exception) {
                try { n.endRecording() } catch (_: Exception) {}
                return false
            } finally {
                capturing = false
            }
            val blurPx = BLUR_RADIUS_DP * density
            n.setRenderEffect(
                RenderEffect.createBlurEffect(blurPx, blurPx, Shader.TileMode.CLAMP)
            )
            val rect = RectF(
                b.left.toFloat(), b.top.toFloat(), b.right.toFloat(), b.bottom.toFloat()
            )
            canvas.save()
            canvas.clipPath(Path().apply { addRoundRect(rect, r, r, Path.Direction.CW) })
            canvas.translate(b.left - pad.toFloat(), b.top - pad.toFloat())
            canvas.drawRenderNode(n)
            canvas.restore()
            return true
        }

        override fun draw(canvas: Canvas) {
            val b = bounds
            val r = radius(b)
            val rect = RectF(
                b.left.toFloat(), b.top.toFloat(), b.right.toFloat(), b.bottom.toFloat()
            )
            val blurred = drawBlurredBackdrop(canvas, b, r)
            // Translucent tint over blurred backdrop; near-opaque frosted
            // fallback when blur is unavailable (API < 31 / capture fail).
            fillPaint.shader = gradientFor(if (blurred || backdrop == null) colors else fallbackColors, b)
            val clip = Path().apply { addRoundRect(rect, r, r, Path.Direction.CW) }
            canvas.save()
            canvas.clipPath(clip)
            canvas.drawRect(rect, fillPaint)
            // No sheen band on circles (radiusDp -1): it read as an
            // inner faceted ring inside dock/heart/detail circles.
            // Dock discs instead get a soft radial top highlight
            // (v1.26) so the filled glass has volume without a ring.
            if (radiusDp != -1) {
                canvas.drawRect(
                    rect.left, rect.top, rect.right, rect.top + b.height() * 0.55f, sheenPaint
                )
            } else if (circleSheen) {
                circleSheenPaint.shader = android.graphics.RadialGradient(
                    rect.centerX() - b.width() * 0.16f,
                    rect.top + b.height() * 0.20f,
                    b.width() * 0.62f,
                    intArrayOf(0x4DFFFFFF, 0x14FFFFFF, 0x00FFFFFF),
                    floatArrayOf(0f, 0.55f, 1f),
                    Shader.TileMode.CLAMP
                )
                canvas.drawRect(rect, circleSheenPaint)
            }
            canvas.restore()
            val inset = edgePaint.strokeWidth / 2f
            canvas.drawRoundRect(
                RectF(rect.left + inset, rect.top + inset, rect.right - inset, rect.bottom - inset),
                max(r - inset, 0f), max(r - inset, 0f), edgePaint
            )
        }

        override fun getOutline(outline: Outline) {
            if (radiusDp == -1) outline.setOval(bounds)
            else outline.setRoundRect(bounds, radius(bounds))
        }

        override fun setAlpha(alpha: Int) {
            fillPaint.alpha = alpha
            invalidateSelf()
        }

        override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) {
            fillPaint.colorFilter = colorFilter
            invalidateSelf()
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    private fun label(text: String, sizeSp: Float, color: Int, bold: Boolean = false): TextView =
        TextView(this).apply {
            this.text = text
            textSize = sizeSp
            setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
        }

    private fun pillButton(text: String, filled: Boolean, onClick: () -> Unit): Button =
        Button(this).apply {
            this.text = text
            isAllCaps = false
            textSize = 14f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.WHITE)
            background = if (filled) rounded(ACCENT, 24)
            else liquidGlass(24)
            setPadding(dp(16), dp(10), dp(16), dp(10))
            stateListAnimator = null
            elevation = 0f
            setOnClickListener { onClick() }
        }

    /** Pill button with a drawn icon beside its label (Share/Delete/Import). */
    private fun iconPillButton(kind: IconKind, text: String, filled: Boolean, onClick: () -> Unit): View =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = if (filled) rounded(ACCENT, 24)
            else liquidGlass(24)
            setPadding(dp(16), dp(10), dp(16), dp(10))
            isClickable = true
            isFocusable = true
            contentDescription = text
            addView(IconView(this@MainActivity, kind, Color.WHITE), LinearLayout.LayoutParams(dp(19), dp(19)).apply {
                marginEnd = dp(8)
            })
            addView(label(text, 14f, Color.WHITE, bold = true))
            setOnClickListener { onClick() }
        }

    /** Circular button holding one drawn icon (refresh/back). */
    private fun iconCircleButton(
        kind: IconKind, sizeDp: Int, bg: android.graphics.drawable.Drawable,
        description: String, insetFrac: Float = 0.27f, onClick: () -> Unit
    ): View = FrameLayout(this).apply {
        background = bg
        isClickable = true
        isFocusable = true
        contentDescription = description
        val inset = (sizeDp * insetFrac).toInt()
        addView(
            IconView(this@MainActivity, kind, Color.WHITE),
            FrameLayout.LayoutParams(dp(sizeDp - inset * 2), dp(sizeDp - inset * 2), Gravity.CENTER)
        )
        setOnClickListener { onClick() }
    }

    /** Milky liquid-glass circle (detail screen): milky tint 40/35/30%
     *  over the blurred photo behind it, 50%-white rim — the photo's
     *  frosted circles. Fallback = v1.13 milky frosted fill. */
    private fun frostedGlassCircle(
        backdropRoot: (() -> View?)? = null,
        backdrop: ((Canvas) -> Unit)? = null
    ): Drawable = LiquidGlassDrawable(
        resources.displayMetrics.density, -1,
        intArrayOf(0x66DCEBE5.toInt(), 0x59B9D2C9.toInt(), 0x4D8FB0A4.toInt()),
        0x80FFFFFF.toInt(), sheenAlpha = 0x40,
        backdropRoot = backdropRoot, backdrop = backdrop,
        fallbackColors = intArrayOf(0xFFDCEBE5.toInt(), 0xFBB9D2C9.toInt(), 0xFA47665E.toInt())
    )

    private fun glassCircleButton(
        kind: IconKind, sizeDp: Int, description: String,
        backdropImage: ImageView? = null, onClick: () -> Unit
    ): View = FrameLayout(this).apply {
        background = frostedGlassCircle(
            backdropRoot = backdropImage?.let { img -> { img } },
            backdrop = backdropImage?.let { img -> { c: Canvas -> img.draw(c) } }
        )
        elevation = 0f
        isClickable = true
        isFocusable = true
        contentDescription = description
        val iconDp = (sizeDp * 0.46f).toInt()
        addView(
            IconView(this@MainActivity, kind, Color.WHITE, strokeUnits = 2.1f),
            FrameLayout.LayoutParams(dp(iconDp), dp(iconDp), Gravity.CENTER)
        )
        registerBlurView(this)
        setOnClickListener { onClick() }
    }

    private fun badgePill(text: String, filled: Boolean = true): TextView =
        label(text, 11f, Color.WHITE, bold = true).apply {
            background = if (filled) rounded(ACCENT, 10) else rounded(0x99000000.toInt(), 10)
            setPadding(dp(8), dp(3), dp(8), dp(3))
        }

    private fun heartButton(
        item: WallpaperItem, sizeDp: Int, backdropImage: ImageView? = null,
        onToggled: () -> Unit
    ): View {
        val icon = IconView(this, IconKind.HEART, Color.WHITE, strokeUnits = 1.9f)
        val heart = FrameLayout(this).apply {
            background = darkGlassCircle(
                backdropRoot = backdropImage?.let { img -> { img } },
                backdrop = backdropImage?.let { img -> { c: Canvas -> img.draw(c) } }
            )
            elevation = 0f
            isClickable = true
            isFocusable = true
            contentDescription = "Favorite"
            val inset = (sizeDp * 0.26f).toInt()
            addView(icon, FrameLayout.LayoutParams(
                dp(sizeDp - inset * 2), dp(sizeDp - inset * 2), Gravity.CENTER
            ))
        }
        fun paint() {
            val fav = isFavorite(item)
            icon.filled = fav
            icon.iconColor = if (fav) HEART_RED else Color.WHITE
        }
        paint()
        heart.setOnClickListener {
            toggleFavorite(item)
            paint()
            onToggled()
        }
        heart.layoutParams = FrameLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
        registerBlurView(heart)
        return heart
    }

    private fun toast(msg: String) {
        runOnUiThread { Toast.makeText(this, msg, Toast.LENGTH_LONG).show() }
    }

    // ---------- gallery ----------

    private fun buildGallery() {
        applyEdgeToEdge(immersive = false)
        stopPreviewPlayer()
        blurViews.clear()
        val screen = FrameLayout(this).apply {
            background = gradient(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0xFF0B3D3A.toInt(), 0xFF0E4741.toInt(), 0xFF14524C.toInt())
            )
        }
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(buildHeader())

        // Reference tab row: All / Trending / Popular + circular search.
        val tabBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(22), dp(20), 0)
        }
        tabsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        tabBar.addView(tabsRow, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val searchBtn = iconCircleButton(
            IconKind.SEARCH, 56, tealGlassCircle(), "Search wallpapers", insetFrac = 0.32f
        ) {
            searchVisible = !searchVisible
            searchRowRef?.visibility = if (searchVisible) View.VISIBLE else View.GONE
            if (searchVisible) {
                searchField?.requestFocus()
                val imm = getSystemService(Context.INPUT_METHOD_SERVICE)
                    as android.view.inputmethod.InputMethodManager
                imm.showSoftInput(searchField, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
            }
        }
        tabBar.addView(searchBtn, LinearLayout.LayoutParams(dp(56), dp(56)))
        content.addView(tabBar)
        renderTabs()

        // Collapsible search field (toggled by the circular search button).
        val searchRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(14), dp(20), 0)
            visibility = if (searchVisible || searchQuery.isNotBlank()) View.VISIBLE else View.GONE
        }
        searchRowRef = searchRow
        val search = EditText(this).apply {
            hint = "Search wallpapers"
            setHintTextColor(MUTED)
            setTextColor(TEXT)
            textSize = 16f
            gravity = Gravity.CENTER_VERTICAL
            setSingleLine(true)
            background = liquidGlass(26)
            setPadding(dp(46), dp(12), dp(18), dp(12))
            setText(searchQuery)
            setSelection(text.length)
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {
                    searchQuery = s?.toString() ?: ""
                    if (searchQuery.isNotBlank()) settingsOpen = false
                    updateNavSelection()
                    renderContent()
                }
                override fun afterTextChanged(s: Editable?) {}
            })
        }
        searchField = search
        val searchWrap = FrameLayout(this)
        searchWrap.addView(search, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))
        searchWrap.addView(
            IconView(this, IconKind.SEARCH, MUTED),
            FrameLayout.LayoutParams(dp(21), dp(21), Gravity.CENTER_VERTICAL or Gravity.START).apply {
                marginStart = dp(16)
            }
        )
        searchRow.addView(searchWrap, LinearLayout.LayoutParams(0, dp(50), 1f))
        content.addView(searchRow)

        // Category chips (sections stay reachable).
        val chipsScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(dp(20), dp(14), dp(20), dp(6))
            clipToPadding = false
        }
        chipsRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        chipsScroll.addView(chipsRow)
        content.addView(chipsScroll)
        renderChips()

        gridBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(6), 0, dp(150))
        }
        content.addView(gridBox)

        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            addView(content)
        }
        scrollRef = scroll
        screenRoot = screen
        // Dock glass blurs the scrolling content behind it: refresh
        // its backdrop on every scroll frame.
        scroll.setOnScrollChangeListener { _, _, _, _, _ -> navDock?.invalidate() }
        screen.addView(scroll, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))
        screen.addView(buildBottomNav(), FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM
        ))
        setContentView(screen)
        updateStatus()
        updateNavSelection()
        renderContent()
    }

    /** Reference top: logo + name, circular sparkle/refresh, big headline + pill. */
    private fun buildHeader(): View {
        val inner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(52), dp(20), 0)
        }
        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val logo = ImageView(this).apply {
            try {
                setImageDrawable(packageManager.getApplicationIcon(packageName))
            } catch (e: Exception) {
                setBackgroundColor(ACCENT)
            }
            clipRounded(this, 22)
        }
        // Bigger header logo mark (v1.16, Nviime: "Make my app icon
        // logo bigger"), matching the enlarged launcher monogram.
        topRow.addView(logo, LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginEnd = dp(12) })
        topRow.addView(label("Nviime Walls", 21f, Color.WHITE, bold = true),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val refreshBtn = iconCircleButton(
            IconKind.SPARKLE, 52, tealGlassCircle(), "Refresh online gallery", insetFrac = 0.30f
        ) { fetchOnline() }
        topRow.addView(refreshBtn, LinearLayout.LayoutParams(dp(52), dp(52)))
        inner.addView(topRow)

        inner.addView(label("Wallpapers for", 42f, Color.WHITE, bold = true).apply {
            setPadding(0, dp(26), 0, 0)
        })
        val line2 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        line2.addView(label("Your Mood", 42f, Color.WHITE, bold = true))
        line2.addView(label("HD & 4K", 12.5f, INK, bold = true).apply {
            background = rounded(CYAN, 14)
            setPadding(dp(12), dp(6), dp(12), dp(6))
        }, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { marginStart = dp(12) })
        inner.addView(line2)

        // Small online status line (keeps feed state visible).
        val pill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(12), 0, 0)
        }
        statusProgress = ProgressBar(this).apply {
            isIndeterminate = true
            indeterminateTintList = ColorStateList.valueOf(CYAN)
        }
        pill.addView(statusProgress, LinearLayout.LayoutParams(dp(15), dp(15)).apply {
            marginEnd = dp(7)
        })
        statusDot = View(this).apply { background = circle(GREEN) }
        pill.addView(statusDot, LinearLayout.LayoutParams(dp(8), dp(8)).apply {
            marginEnd = dp(7)
        })
        statusText = label("Connecting…", 13f, MUTED, bold = true)
        pill.addView(statusText)
        inner.addView(pill)
        return inner
    }

    private fun renderTabs() {
        val row = tabsRow ?: return
        row.removeAllViews()
        // Tall ovals filling the row like the photo: All narrower,
        // Trending/Popular wider, search circle same height at the end.
        val weights = mapOf("All" to 0.82f, "Trending" to 1.32f, "Popular" to 1.32f)
        for (tab in listOf("All", "Trending", "Popular")) {
            val selected = homeTab == tab && selectedCategory == null &&
                searchQuery.isBlank() && !settingsOpen
            val chip = TextView(this).apply {
                text = tab
                textSize = 16.5f
                setTypeface(typeface, Typeface.BOLD)
                gravity = Gravity.CENTER
                includeFontPadding = false
                setTextColor(if (selected) INK else Color.WHITE)
                background = if (selected) rounded(Color.WHITE, 28)
                else liquidGlass(28)
                elevation = dp(3).toFloat()
                setPadding(dp(8), 0, dp(8), 0)
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    val wasSearching = searchQuery.isNotBlank()
                    searchQuery = ""
                    settingsOpen = false
                    selectedCategory = null
                    dockBrowse = tab != "All"
                    homeTab = tab
                    if (wasSearching) buildGallery() else {
                        renderTabs(); renderChips(); updateNavSelection(); renderContent()
                    }
                    scrollRef?.post { scrollRef?.smoothScrollTo(0, 0) }
                }
            }
            row.addView(chip, LinearLayout.LayoutParams(
                0, dp(56), weights[tab] ?: 1f
            ).apply { marginEnd = dp(10) })
        }
    }

    private fun updateStatus() {
        val text = statusText ?: return
        statusProgress?.visibility = if (onlineLoading) View.VISIBLE else View.GONE
        statusDot?.visibility = if (onlineLoading) View.GONE else View.VISIBLE
        statusDot?.background = circle(if (onlineOk) GREEN else CYAN)
        text.text = when {
            onlineLoading -> "Connecting to online gallery…"
            onlineOk -> "Online · ${onlineItems.size} wallpaper" +
                if (onlineItems.size == 1) "" else "s"
            else -> "Online gallery unreachable"
        }
    }

    private fun renderChips() {
        val row = chipsRow ?: return
        row.removeAllViews()
        val labels = CATEGORIES
        for (labelText in labels) {
            val selected = selectedCategory == labelText
            val chip = TextView(this).apply {
                text = labelText
                textSize = 14f
                setTypeface(typeface, Typeface.BOLD)
                gravity = Gravity.CENTER
                setTextColor(if (selected) INK else Color.WHITE)
                background = if (selected) rounded(Color.WHITE, 20)
                else liquidGlass(20)
                elevation = dp(3).toFloat()
                includeFontPadding = false
                setPadding(dp(18), 0, dp(18), 0)
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    val wasSearching = searchQuery.isNotBlank()
                    searchQuery = ""
                    if (wasSearching) buildGallery()
                    openCategory(labelText)
                }
            }
            row.addView(chip, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(40)
            ).apply { marginEnd = dp(9) })
        }
    }

    private fun renderContent() {
        val box = gridBox ?: return
        if (previewing) return
        box.removeAllViews()
        when {
            settingsOpen -> buildSettings(box)
            searchQuery.isNotBlank() -> {
                box.addView(pageHeader("Results", "\"${searchQuery.trim()}\"") { goHome(false) })
                buildMasonry(box, gridItems(),
                    "No wallpapers match \"${searchQuery.trim()}\".")
            }
            selectedCategory == "Favorites" -> {
                box.addView(pageHeader("Favorites", "Your saved wallpapers") { goHome(false) })
                buildMasonry(box, gridItems(),
                    "No favorites yet — tap the heart on any wallpaper.")
            }
            selectedCategory != null -> {
                val cat = selectedCategory!!
                val list = gridItems()
                box.addView(pageHeader(cat, "${list.size} wallpaper" +
                    if (list.size == 1) "" else "s") { goHome(true) })
                buildMasonry(box, list, "No $cat wallpapers yet — upload the first one.")
            }
            homeTab == "Trending" -> {
                box.addView(pageHeader("Trending", "Newest wallpapers first") { goHome(false) })
                buildMasonry(box, displayItems().sortedByDescending { it.added },
                    "No wallpapers yet.")
            }
            homeTab == "Popular" -> {
                box.addView(pageHeader("Popular", "Your favorites and featured first") { goHome(false) })
                val allItems = displayItems()
                val featuredItem = onlineItems.firstOrNull()
                val popular = allItems.sortedWith(
                    compareByDescending<WallpaperItem> { it.favId in favorites }
                        .thenByDescending { it.key == featuredItem?.key }
                        .thenByDescending { it.added }
                )
                buildMasonry(box, popular, "No wallpapers yet.")
            }
            else -> buildSectionsHome(box)
        }
        box.post { blurViews.removeAll { v -> !v.isAttachedToWindow } }
    }

    private fun pageHeader(title: String, subtitle: String, onBack: () -> Unit): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(10), dp(20), dp(14))
        }
        val back = iconCircleButton(
            IconKind.BACK, 42, tealGlassCircle(), "Back to sections"
        ) { onBack() }
        row.addView(back, LinearLayout.LayoutParams(dp(42), dp(42)))
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(label(title, 26f, Color.WHITE, bold = true))
        texts.addView(label(subtitle, 13.5f, MUTED))
        row.addView(texts, LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
        ).apply { marginStart = dp(14) })
        return row
    }

    private fun buildSectionsHome(box: LinearLayout) {
        val all = displayItems()
        if (all.isEmpty()) {
            box.addView(label("No wallpapers yet — upload your first one.", 15f, MUTED).apply {
                gravity = Gravity.CENTER
                setPadding(dp(20), dp(48), dp(20), dp(48))
            })
            return
        }
        // Reference "Latest Collections": header + live count, newest 2-col grid.
        val latestHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(24), dp(20), dp(14))
        }
        latestHeader.addView(label("Latest Collections", 20f, Color.WHITE),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        latestCountText = label("${all.size} items", 14f, MUTED)
        latestHeader.addView(latestCountText)
        box.addView(latestHeader)
        val latest = all.sortedByDescending { it.added }.take(10)
        // Big rounded liquid-glass container wrapping the grid (photo).
        val panelWrap = FrameLayout(this).apply { setPadding(dp(20), 0, dp(20), 0) }
        val panel = FrameLayout(this).apply {
            background = liquidGlassPanel(36)
            clipRounded(this, 36)
            elevation = dp(8).toFloat()
        }
        val panelContent = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(14), dp(14), dp(2))
        }
        panelContent.addView(buildUniformGrid(latest))
        panel.addView(panelContent, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        panelWrap.addView(panel, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        box.addView(panelWrap)

        var firstSection = true
        for (category in CATEGORIES) {
            val list = all.filter { it.category == category }
            if (list.isEmpty()) continue
            val header = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(20), dp(26), dp(20), dp(12))
                isClickable = true
                isFocusable = true
                setOnClickListener { openCategory(category) }
            }
            if (firstSection) {
                sectionsAnchor = header
                firstSection = false
            }
            val titles = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            titles.addView(label(category, 23f, Color.WHITE, bold = true))
            titles.addView(label(
                "${list.size} wallpaper" + if (list.size == 1) "" else "s", 13f, MUTED
            ))
            header.addView(titles, LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
            ))
            val seeAll = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            seeAll.addView(label("See all", 14.5f, ACCENT_LIGHT, bold = true))
            seeAll.addView(
                IconView(this, IconKind.CHEVRON_RIGHT, ACCENT_LIGHT, strokeUnits = 2.3f),
                LinearLayout.LayoutParams(dp(17), dp(17)).apply { marginStart = dp(1) }
            )
            header.addView(seeAll)
            box.addView(header)

            val rowScroll = HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                clipToPadding = false
                setPadding(dp(20), 0, dp(20), 0)
            }
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (item in list) {
                row.addView(
                    buildCard(item, dp(150), dp(260)),
                    LinearLayout.LayoutParams(dp(150), dp(260)).apply { marginEnd = dp(12) }
                )
            }
            rowScroll.addView(row)
            box.addView(rowScroll)
        }
    }

    private fun buildFeaturedCard(item: WallpaperItem): View {
        val wrap = FrameLayout(this).apply {
            setPadding(dp(20), dp(14), dp(20), 0)
        }
        val card = FrameLayout(this).apply {
            background = rounded(CARD, 26)
            clipRounded(this, 26)
            isClickable = true
            isFocusable = true
            setOnClickListener { buildPreview(item) }
        }
        val image = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            setBackgroundColor(0xFF24141F.toInt())
        }
        card.addView(image, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))
        val scrim = View(this).apply {
            background = gradient(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0x00000000, 0x40000000, 0xD9000000.toInt())
            )
        }
        card.addView(scrim, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(150), Gravity.BOTTOM
        ))
        val badges = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        badges.addView(badgePill("Featured"))
        badges.addView(badgePill(item.badge, filled = false),
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(6) })
        badges.addView(badgePill(item.category, filled = false),
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(6) })
        card.addView(badges, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.START
        ).apply { topMargin = dp(12); marginStart = dp(12) })
        val heart = heartButton(item, 38, image) { renderContent() }
        card.addView(heart, FrameLayout.LayoutParams(dp(38), dp(38), Gravity.TOP or Gravity.END).apply {
            topMargin = dp(10); marginEnd = dp(10)
        })
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), 0, dp(18), dp(16))
        }
        texts.addView(label(item.title, 24f, Color.WHITE, bold = true).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        texts.addView(label(metaLine(item) + " · Tap to preview", 13.5f, 0xFFE8CBD6.toInt()))
        card.addView(texts, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM
        ))
        wrap.addView(card, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(220)
        ))
        loadThumb(item, image, 900)
        return wrap
    }

    /** Reference 2-column grid: uniform portrait cards inside the
     *  glass container panel. */
    private fun buildUniformGrid(list: List<WallpaperItem>): View {
        val holder = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val screenW = resources.displayMetrics.widthPixels
        // Page padding 20x2 + panel padding 14x2 + 12 gap.
        val colW = (screenW - dp(40) - dp(28) - dp(12)) / 2
        val cardH = (colW * 1.42f).toInt()
        var i = 0
        while (i < list.size) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            row.addView(buildCard(list[i], colW, cardH),
                LinearLayout.LayoutParams(colW, cardH).apply { marginEnd = dp(12) })
            if (i + 1 < list.size) {
                row.addView(buildCard(list[i + 1], colW, cardH),
                    LinearLayout.LayoutParams(colW, cardH))
            } else {
                row.addView(View(this), LinearLayout.LayoutParams(colW, cardH))
            }
            holder.addView(row, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) })
            i += 2
        }
        return holder
    }

    private fun buildMasonry(box: LinearLayout, list: List<WallpaperItem>, emptyMsg: String) {
        if (list.isEmpty()) {
            box.addView(label(emptyMsg, 15f, MUTED).apply {
                gravity = Gravity.CENTER
                setPadding(dp(20), dp(48), dp(20), dp(48))
            })
            return
        }
        val holder = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(2), dp(20), 0)
        }
        val screenW = resources.displayMetrics.widthPixels
        val colW = (screenW - dp(40) - dp(12)) / 2
        val columns = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val left = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val right = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        columns.addView(left, LinearLayout.LayoutParams(colW, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            marginEnd = dp(12)
        })
        columns.addView(right, LinearLayout.LayoutParams(colW, ViewGroup.LayoutParams.WRAP_CONTENT))
        holder.addView(columns)
        box.addView(holder)

        var leftH = 0
        var rightH = 0
        list.forEachIndexed { index, item ->
            val ratio = RATIOS[(index + (item.favId.hashCode() and 3)) % RATIOS.size]
            val cardH = (colW * ratio).toInt()
            val card = buildCard(item, colW, cardH)
            val lp = LinearLayout.LayoutParams(colW, cardH).apply { bottomMargin = dp(12) }
            if (leftH <= rightH) {
                left.addView(card, lp)
                leftH += cardH + dp(12)
            } else {
                right.addView(card, lp)
                rightH += cardH + dp(12)
            }
        }
    }

    private fun buildCard(item: WallpaperItem, cardW: Int, cardH: Int): View {
        val card = FrameLayout(this).apply {
            background = rounded(CARD, 28)
            clipRounded(this, 28)
            isClickable = true
            isFocusable = true
            setOnClickListener { buildPreview(item) }
        }
        val image = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            setBackgroundColor(0xFF0E3A36.toInt())
        }
        card.addView(image, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))

        // Bottom scrim with title + meta overlaid on the image.
        val scrim = View(this).apply {
            background = gradient(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0x00000000, 0x59000000, 0xD9000000.toInt())
            )
        }
        card.addView(scrim, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, (cardH * 0.48f).toInt(), Gravity.BOTTOM
        ))
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), 0, dp(14), dp(13))
        }
        texts.addView(label(item.title, 15.5f, Color.WHITE, bold = true).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        val tagRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(5), 0, 0)
        }
        tagRow.addView(label(item.badge.lowercase(Locale.US), 10.5f, Color.WHITE, bold = true).apply {
            background = rounded(0xB3000000.toInt(), 6, 0x66FFFFFF)
            setPadding(dp(6), dp(2), dp(6), dp(2))
        })
        tagRow.addView(label(item.category.lowercase(Locale.US), 12f, 0xFFB9D6D0.toInt()).apply {
            setPadding(dp(7), 0, 0, 0)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        texts.addView(tagRow)
        card.addView(texts, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM
        ))

        if (item.isLive) {
            card.addView(badgePill("LIVE"), FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.START
            ).apply { topMargin = dp(10); marginStart = dp(10) })
        }
        // Heart top-right in a dark glass circle (photo).
        val heart = heartButton(item, 42, image) { renderContent() }
        card.addView(heart, FrameLayout.LayoutParams(dp(42), dp(42), Gravity.TOP or Gravity.END).apply {
            topMargin = dp(10); marginEnd = dp(10)
        })

        loadThumb(item, image, 600)
        return card
    }

    /** Liquid glass over the teal gradient (chips, search field,
     *  category chips, settings rows): translucent teal tint 40/35/30%
     *  alpha + thin 45%-white rim, exactly the photo's chips. Behind
     *  them is only the background gradient, and blur of a gradient is
     *  the gradient, so no backdrop capture is needed. */
    private fun liquidGlass(radiusDp: Int): Drawable = LiquidGlassDrawable(
        resources.displayMetrics.density, radiusDp,
        intArrayOf(0x669FD8CC.toInt(), 0x595E9C8E.toInt(), 0x4D3E7A6E.toInt()),
        0x73FFFFFF.toInt()
    )

    /** Grid container panel: translucent tint 30/25/20% + 40%-white rim
     *  over the gradient, cards crisp inside (photo). */
    private fun liquidGlassPanel(radiusDp: Int): Drawable = LiquidGlassDrawable(
        resources.displayMetrics.density, radiusDp,
        intArrayOf(0x4D8FC4B8.toInt(), 0x405E9C8E.toInt(), 0x334E8578.toInt()),
        0x66FFFFFF.toInt()
    )

    /** Liquid-glass circle over gradient (search, header sparkle, page
     *  back, settings icon wraps): same translucent tint as chips. */
    private fun tealGlassCircle(): Drawable = LiquidGlassDrawable(
        resources.displayMetrics.density, -1,
        intArrayOf(0x669FD8CC.toInt(), 0x595E9C8E.toInt(), 0x4D3E7A6E.toInt()),
        0x73FFFFFF.toInt()
    )

    /** Dark liquid-glass circle (card hearts, unselected dock buttons):
     *  dark tint 35/30/25% over a REAL blurred backdrop when one is
     *  given (card image for hearts); dock circles sit on the dock
     *  pill's already-blurred glass. Fallback = v1.13 frosted fill. */
    private fun darkGlassCircle(
        backdropRoot: (() -> View?)? = null,
        backdrop: ((Canvas) -> Unit)? = null
    ): Drawable = LiquidGlassDrawable(
        resources.displayMetrics.density, -1,
        intArrayOf(0x590A2422.toInt(), 0x4D0A2422.toInt(), 0x40081E1C.toInt()),
        0x66FFFFFF.toInt(),
        backdropRoot = backdropRoot, backdrop = backdrop,
        fallbackColors = intArrayOf(0xFF2A5A50.toInt(), 0xFC1D4740.toInt(), 0xFA122F2A.toInt())
    )

    /** Dock disc glass (v1.26): FILLED frosted dark-glass circle —
     *  strong dark fill (80/70/64% alpha) + bright rim + radial top
     *  highlight, so unselected dock buttons read as filled liquid-
     *  glass discs on the pill, not thin outline rings (Nviime
     *  circled the dock: "The dock needs to be fix"). The old
     *  darkGlassCircle tint (35/30/25%) over the dark pill was
     *  nearly invisible except for its rim. */
    private fun dockGlassCircle(): Drawable = LiquidGlassDrawable(
        resources.displayMetrics.density, -1,
        intArrayOf(0xCC0E3531.toInt(), 0xB30A2A27.toInt(), 0xA307201E.toInt()),
        0xA6FFFFFF.toInt(),
        edgeWidthDp = 1.25f, circleSheen = true
    )

    /** Dock pill glass: stadium, LIGHT frosted tint over the blurred
     *  scrolling content behind it (gradient + scroll view), bright
     *  rim + sheen — cards behind become color smears (photo).
     *  v1.26: the old dark tint read flat solid dark over the teal
     *  background; light frosted tint is what makes it read as
     *  liquid glass and lets the dark discs sit on it. */
    private fun dockGlass(): Drawable = LiquidGlassDrawable(
        resources.displayMetrics.density, -2,
        intArrayOf(0x59D9F2EC.toInt(), 0x4D9FD8CC.toInt(), 0x403E7A6E.toInt()),
        0x99FFFFFF.toInt(), sheenAlpha = 0x40, edgeWidthDp = 1.25f,
        backdropRoot = { screenRoot },
        backdrop = { c ->
            screenRoot?.let { root ->
                root.background?.let { bg ->
                    bg.setBounds(0, 0, root.width, root.height)
                    bg.draw(c)
                }
            }
            scrollRef?.draw(c)
        },
        // Fallback (no blur): frosted light-teal, still glassy —
        // never flat solid dark.
        fallbackColors = intArrayOf(0xE65E8F84.toInt(), 0xE64A7A70.toInt(), 0xE63A635B.toInt())
    )

    /** Pink liquid-glass material for the selected dock pill: translucent
     *  #84223C gradient, soft border, feathered highlight + inner glow. */
    private fun pinkGlassPill(): FrameLayout {
        val pill = FrameLayout(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(0xFFC13A5E.toInt(), 0xFC84223C.toInt(), 0xFA5E1629.toInt())
            ).apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(30).toFloat()
                setStroke(dp(1), 0x66FFFFFF)
            }
            clipRounded(this, 30)
            elevation = dp(8).toFloat()
            if (android.os.Build.VERSION.SDK_INT >= 28) {
                outlineAmbientShadowColor = ACCENT
                outlineSpotShadowColor = ACCENT
            }
        }
        // Feathered top highlight.
        val highlight = View(this).apply {
            background = gradient(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(0x00FFFFFF, 0x73FFFFFF, 0x00FFFFFF)
            )
        }
        pill.addView(highlight, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(1), Gravity.TOP
        ).apply { topMargin = dp(1); marginStart = dp(24); marginEnd = dp(24) })
        // Soft sheen across the top half.
        val sheen = View(this).apply {
            background = gradient(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0x40FFFFFF, 0x00FFFFFF)
            )
        }
        pill.addView(sheen, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(30), Gravity.TOP
        ))
        // Inner glow pooling at the bottom.
        val innerGlow = View(this).apply {
            background = gradient(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0x00E5497A, 0x59E5497A)
            )
        }
        pill.addView(innerGlow, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(26), Gravity.BOTTOM
        ))
        return pill
    }

    /** Dock: frosted liquid-glass pill holding five SEPARATED circles
     *  (60dp, 9dp clear gaps — v1.13, Nviime: "icons still one on top
     *  of the other"), all fully inside the pill. Selected tab white
     *  filled, all others (center sparkle upload included) dark
     *  glass circles with white outline icons. */
    private fun buildBottomNav(): View {
        val wrap = FrameLayout(this).apply {
            setPadding(0, 0, 0, dp(18))
            clipChildren = false
            clipToPadding = false
            // Edge-to-edge: keep the dock the same 18dp above the
            // navigation/gesture bar as before, not under it.
            setOnApplyWindowInsetsListener { v, insets ->
                try {
                    @Suppress("DEPRECATION")
                    val bottom = dp(18) + insets.systemWindowInsetBottom
                    if (v.paddingBottom != bottom) v.setPadding(0, 0, 0, bottom)
                } catch (t: Throwable) {}
                insets
            }
        }
        // Geometry by construction (v1.13): 60dp circles, 69dp step =
        // 9dp clear gap between neighbours, NO overlap. Row 336dp,
        // pill wraps it (+8dp each side = 352dp wide, 72dp tall).
        // On narrow screens circle+gap shrink together (gap stays
        // >= 6dp) so the pill keeps 12dp screen margins.
        val maxPillW = resources.displayMetrics.widthPixels - dp(24)
        var circleDp = 60
        var gapDp = 9
        while (circleDp * 5 + gapDp * 4 + 16 > maxPillW / resources.displayMetrics.density && circleDp > 48) {
            circleDp -= 2
            if (gapDp > 6) gapDp -= 1
        }
        val circleD = dp(circleDp)
        val step = dp(circleDp + gapDp)
        val rowW = circleD + step * 4
        val pillW = rowW + dp(16)
        val pillH = dp(circleDp + 12)
        val dock = FrameLayout(this).apply {
            background = dockGlass()
            elevation = dp(18).toFloat()
            clipChildren = false
            clipToPadding = false
            // Stadium outline so the elevation shadow matches the pill.
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(v: View, outline: Outline) {
                    outline.setRoundRect(0, 0, v.width, v.height, v.height / 2f)
                }
            }
        }
        navDock = dock
        registerBlurView(dock)

        fun navItem(kind: IconKind, desc: String, onClick: () -> Unit): FrameLayout {
            val circleBtn = FrameLayout(this).apply {
                background = dockGlassCircle()
                elevation = 0f
                isClickable = true
                isFocusable = true
                contentDescription = desc
                setOnClickListener { onClick() }
            }
            val icon = IconView(this, kind, Color.WHITE, strokeUnits = 1.8f)
            circleBtn.addView(icon, FrameLayout.LayoutParams(dp(27), dp(27), Gravity.CENTER))
            circleBtn.tag = Pair(circleBtn, icon)
            return circleBtn
        }

        val home = navItem(IconKind.HOME, "Home") { goHome(scrollToSections = false) }
        navHomeBox = home
        val sections = navItem(IconKind.COMPASS, "Sections") { goHome(scrollToSections = true) }
        navSectionsBox = sections
        val fav = navItem(IconKind.HEART, "Favorites") {
            val wasSearching = searchQuery.isNotBlank()
            searchQuery = ""
            if (wasSearching) buildGallery()
            openCategory("Favorites")
        }
        navFavBox = fav
        val settings = navItem(IconKind.PERSON, "Settings") { openSettings() }
        navSettingsBox = settings

        // Center sparkle upload: same dark liquid-glass circle and
        // white outline icon as the other dock icons (v1.16, Nviime:
        // "Remove the color on the icon I circle make it like the
        // rest of the icons" — no pastel gradient).
        val upload = navItem(IconKind.SPARKLE, "Upload wallpaper") { pickImage() }

        // Circles fully inside the pill: 8dp side padding, vertically
        // centered (6dp top/bottom), clear gaps between neighbours.
        val startX = dp(8)
        val y = (pillH - circleD) / 2
        fun place(view: View, index: Int) {
            dock.addView(view, FrameLayout.LayoutParams(circleD, circleD).apply {
                leftMargin = startX + step * index
                topMargin = y
            })
        }
        place(home, 0)
        place(sections, 1)
        place(upload, 2)
        place(fav, 3)
        place(settings, 4)

        wrap.addView(dock, FrameLayout.LayoutParams(
            pillW, pillH, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        ))
        return wrap
    }

    private fun paintNavItem(box: FrameLayout?, selected: Boolean) {
        @Suppress("UNCHECKED_CAST")
        val pair = box?.tag as? Pair<FrameLayout, IconView> ?: return
        pair.first.background = if (selected) circle(Color.WHITE, 0xCCFFFFFF.toInt())
        else dockGlassCircle()
        pair.second.iconColor = if (selected) INK else Color.WHITE
    }

    /** Slot index: 0 home, 1 compass, 3 heart, 4 person. */
    private fun currentNavIndex(): Int = when {
        settingsOpen -> 4
        selectedCategory == "Favorites" -> 3
        searchQuery.isNotBlank() || selectedCategory != null || dockBrowse -> 1
        else -> 0
    }

    private fun updateNavSelection() {
        val index = currentNavIndex()
        paintNavItem(navHomeBox, index == 0)
        paintNavItem(navSectionsBox, index == 1)
        paintNavItem(navFavBox, index == 3)
        paintNavItem(navSettingsBox, index == 4)
        renderTabs()
    }

    // ---------- settings ----------

    private fun openSettings() {
        val wasSearching = searchQuery.isNotBlank()
        searchQuery = ""
        settingsOpen = true
        if (wasSearching) {
            buildGallery()
        } else {
            renderChips()
            updateNavSelection()
            renderContent()
        }
        scrollRef?.post { scrollRef?.smoothScrollTo(0, 0) }
    }

    private fun settingRow(
        kind: IconKind?, title: String, subtitle: String, onClick: (() -> Unit)?
    ): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = liquidGlass(22)
            setPadding(dp(18), dp(16), dp(18), dp(16))
            if (onClick != null) {
                isClickable = true
                isFocusable = true
                setOnClickListener { onClick() }
            }
        }
        if (kind != null) {
            val iconWrap = FrameLayout(this).apply {
                background = tealGlassCircle()
                addView(
                    IconView(this@MainActivity, kind, ACCENT_LIGHT),
                    FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER)
                )
            }
            row.addView(iconWrap, LinearLayout.LayoutParams(dp(44), dp(44)).apply {
                marginEnd = dp(14)
            })
        }
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(label(title, 16.5f, Color.WHITE, bold = true))
        texts.addView(label(subtitle, 13.5f, MUTED).apply { setPadding(0, dp(2), 0, 0) })
        row.addView(texts, LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
        ))
        if (onClick != null) {
            row.addView(
                IconView(this, IconKind.CHEVRON_RIGHT, MUTED),
                LinearLayout.LayoutParams(dp(20), dp(20))
            )
        }
        return row
    }

    /** Emblem logo view (app icon), circle-clipped, for Settings. */
    private fun emblemView(sizeDp: Int): ImageView = ImageView(this).apply {
        try {
            setImageDrawable(packageManager.getApplicationIcon(packageName))
        } catch (e: Exception) {
            setBackgroundColor(ACCENT)
        }
        scaleType = ImageView.ScaleType.CENTER_CROP
        clipRounded(this, sizeDp / 2)
        contentDescription = "Nviime Walls logo"
    }

    private fun openUrl(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (e: Exception) {
            toast("Could not open link")
        }
    }

    private fun settingsSectionLabel(text: String): TextView =
        label(text, 12.5f, ACCENT_LIGHT, bold = true).apply {
            letterSpacing = 0.14f
            setPadding(dp(4), dp(10), 0, dp(10))
        }

    private fun buildSettings(box: LinearLayout) {
        box.addView(pageHeader("Settings", "Nviime Walls") { goHome(false) })
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(4), dp(20), 0)
        }
        val statusLine = when {
            onlineLoading -> "Connecting to online gallery…"
            onlineOk -> "Online · ${onlineItems.size} wallpaper" +
                if (onlineItems.size == 1) "" else "s"
            else -> "Online gallery unreachable"
        }
        fun addRow(row: View, bottomDp: Int = 12) {
            col.addView(row, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(bottomDp) })
        }

        // Hero: emblem logo + app name + version.
        val hero = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = liquidGlassPanel(28)
            setPadding(dp(20), dp(24), dp(20), dp(22))
        }
        hero.addView(emblemView(92), LinearLayout.LayoutParams(dp(92), dp(92)))
        hero.addView(label("Nviime Walls", 26f, Color.WHITE, bold = true).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(14), 0, 0)
        })
        hero.addView(label("Version 1.30", 14f, CYAN, bold = true).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, 0)
        })
        hero.addView(label("HD & 4K wallpapers · Live wallpapers", 13.5f, MUTED).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, 0)
        })
        addRow(hero, bottomDp = 6)

        // Developer card.
        col.addView(settingsSectionLabel("DEVELOPER"))
        val devCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = liquidGlass(24)
            setPadding(dp(18), dp(16), dp(18), dp(16))
        }
        devCard.addView(emblemView(64), LinearLayout.LayoutParams(dp(64), dp(64)).apply {
            marginEnd = dp(16)
        })
        val devTexts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        devTexts.addView(label("Nviime", 20f, Color.WHITE, bold = true))
        devTexts.addView(label("Developer", 14f, MUTED).apply { setPadding(0, dp(2), 0, 0) })
        devCard.addView(devTexts, LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
        ))
        devCard.addView(label("DEV", 11f, Color.WHITE, bold = true).apply {
            background = rounded(ACCENT, 12)
            setPadding(dp(10), dp(5), dp(10), dp(5))
        })
        addRow(devCard, bottomDp = 6)

        // Social / dev links.
        col.addView(settingsSectionLabel("CONNECT"))
        addRow(settingRow(IconKind.GITHUB, "GitHub", "github.com/Nviime/nviime-walls") {
            openUrl("https://github.com/Nviime/nviime-walls")
        })
        addRow(settingRow(IconKind.TELEGRAM, "Telegram", "@Nviime") {
            openUrl("https://t.me/Nviime")
        })
        addRow(settingRow(IconKind.YOUTUBE, "YouTube", "@clemsfrias") {
            openUrl("https://www.youtube.com/@clemsfrias")
        })
        addRow(settingRow(IconKind.TIKTOK, "TikTok", "@3nvime") {
            openUrl("https://www.tiktok.com/@3nvime")
        }, bottomDp = 6)

        // Gallery settings (existing functions, kept).
        col.addView(settingsSectionLabel("GALLERY"))
        addRow(settingRow(IconKind.IMAGE, "Online gallery", statusLine, null))
        addRow(settingRow(IconKind.REFRESH, "Refresh gallery", "Fetch the latest wallpapers") {
            toast("Refreshing gallery…")
            fetchOnline()
        })
        addRow(settingRow(IconKind.DOWNLOAD, "Import from link", "Add a wallpaper from a direct image URL") {
            importFromLinkDialog()
        }, bottomDp = 6)

        col.addView(settingsSectionLabel("ABOUT"))
        addRow(settingRow(IconKind.GRID, "About", "Nviime Walls v1.30 · HD & 4K wallpapers, shared online", null))
        box.addView(col)
    }

    // ---------- preview ----------

    /** Center-crop a live video TextureView to its full size. */
    private fun applyTextureCrop(texture: TextureView, vw: Int, vh: Int) {
        if (vw <= 0 || vh <= 0 || texture.width <= 0 || texture.height <= 0) return
        val scale = max(
            texture.width.toFloat() / vw,
            texture.height.toFloat() / vh
        )
        val m = Matrix()
        m.setScale(
            vw * scale / texture.width,
            vh * scale / texture.height,
            texture.width / 2f, texture.height / 2f
        )
        texture.setTransform(m)
    }

    /** Reference detail: full-bleed image, circular top buttons,
     *  bottom glass card with Save / Export / Apply Wallpaper. */
    private fun buildPreview(item: WallpaperItem) {
        applyEdgeToEdge(immersive = false)
        stopPreviewPlayer()
        previewing = true
        blurViews.clear()
        val frame = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        val image = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        frame.addView(image, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))
        loadThumb(item, image, 1600)
        if (item.isLive) {
            val texture = TextureView(this)
            frame.addView(texture, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
            ))
            texture.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                    Thread {
                        try {
                            val f = if (item.isRemote) ensureRemoteFile(item) else item.file
                                ?: throw IllegalStateException("No video file")
                            runOnUiThread {
                                if (!previewing) return@runOnUiThread
                                try {
                                    stopPreviewPlayer()
                                    previewPlayer = MediaPlayer().apply {
                                        setSurface(Surface(st))
                                        setDataSource(f.absolutePath)
                                        isLooping = true
                                        setVolume(0f, 0f)
                                        setOnVideoSizeChangedListener { _, vw, vh ->
                                            applyTextureCrop(texture, vw, vh)
                                        }
                                        setOnPreparedListener { it.start() }
                                        setOnErrorListener { _, _, _ -> true }
                                        prepareAsync()
                                    }
                                } catch (e: Exception) {
                                    toast("Could not play live wallpaper")
                                }
                            }
                        } catch (e: Exception) {
                            toast("Could not load live wallpaper: ${e.message}")
                        }
                    }.start()
                }
                override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {
                    // View can grow into the cutout/status area when
                    // bars hide; keep the video center-cropped to the
                    // full physical size, never letterboxed.
                    val vw = previewPlayer?.videoWidth ?: 0
                    val vh = previewPlayer?.videoHeight ?: 0
                    if (vw > 0 && vh > 0) applyTextureCrop(texture, vw, vh)
                }
                override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                    stopPreviewPlayer()
                    return true
                }
                override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
            }
        }

        val topScrim = View(this).apply {
            background = gradient(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0x99000000.toInt(), 0x00000000)
            )
        }
        frame.addView(topScrim, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(140), Gravity.TOP
        ))
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(46), dp(16), dp(10))
            // Wallpaper fills behind status/cutout; buttons stay
            // below whichever is taller (status bar or cutout).
            setOnApplyWindowInsetsListener { v, insets ->
                try {
                    @Suppress("DEPRECATION")
                    val top = max(dp(46), insets.systemWindowInsetTop + dp(10))
                    if (v.paddingTop != top) v.setPadding(dp(16), top, dp(16), dp(10))
                } catch (t: Throwable) {}
                insets
            }
        }
        val back = glassCircleButton(IconKind.BACK, 48, "Back", image) {
            fullPreview = false
            exitFullPreview = null
            previewing = false
            buildGallery()
        }
        topBar.addView(back, LinearLayout.LayoutParams(dp(48), dp(48)))
        topBar.addView(View(this), LinearLayout.LayoutParams(0, dp(1), 1f))
        val infoBtn = glassCircleButton(IconKind.INFO, 48, "Wallpaper info", image) {
            showInfoDialog(item)
        }
        topBar.addView(infoBtn, LinearLayout.LayoutParams(dp(48), dp(48)).apply {
            marginEnd = dp(10)
        })
        val shareBtn = glassCircleButton(IconKind.SEND, 48, "Share wallpaper", image) {
            share(item)
        }
        topBar.addView(shareBtn, LinearLayout.LayoutParams(dp(48), dp(48)))
        frame.addView(topBar, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP
        ))

        // Bottom glass card with margin from edges (reference).
        val cardWrap = FrameLayout(this).apply {
            setPadding(dp(16), 0, dp(16), dp(22))
            setOnApplyWindowInsetsListener { v, insets ->
                try {
                    @Suppress("DEPRECATION")
                    val bottom = dp(22) + insets.systemWindowInsetBottom
                    if (v.paddingBottom != bottom) {
                        v.setPadding(dp(16), 0, dp(16), bottom)
                    }
                } catch (t: Throwable) {}
                insets
            }
        }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            // Liquid-glass card (photo): dark teal tint 45/40/35% over
            // the blurred photo behind it, thin 40%-white rim.
            background = LiquidGlassDrawable(
                resources.displayMetrics.density, 28,
                intArrayOf(0x730E3833.toInt(), 0x660A2E2A.toInt(), 0x59082622.toInt()),
                0x66FFFFFF.toInt(), sheenAlpha = 0x33,
                backdropRoot = { image },
                backdrop = { c: Canvas -> image.draw(c) },
                fallbackColors = intArrayOf(
                    0xFF1E4F47.toInt(), 0xFC143B35.toInt(), 0xFA0D2C28.toInt()
                )
            )
            clipRounded(this, 28)
            setPadding(dp(24), dp(24), dp(24), dp(22))
            elevation = dp(16).toFloat()
        }
        registerBlurView(card)
        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
        }
        val titleTexts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titleTexts.addView(label(item.title, 30f, Color.WHITE, bold = true).apply {
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        })
        titleTexts.addView(label(item.category.lowercase(Locale.US), 15f, MUTED).apply {
            setPadding(0, dp(6), 0, 0)
        })
        // Title column is width-constrained with clear space before the
        // badge, so long titles wrap/ellipsize instead of running under it.
        titleRow.addView(titleTexts, LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
        ).apply { marginEnd = dp(14) })
        titleRow.addView(label(item.badge, 12f, Color.WHITE, bold = true).apply {
            background = rounded(0xCC0F2F2A.toInt(), 8, 0x99FFFFFF.toInt())
            setPadding(dp(8), dp(4), dp(8), dp(4))
        }, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(8) })
        card.addView(titleRow)

        // Preview pill: full-width liquid-glass row above the actions, so
        // Save / Export / Apply keep their exact layout. Opens the true
        // full-screen preview (no UI) before saving or applying.
        var enterFullPreview: () -> Unit = {}
        val previewBtn = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = LiquidGlassDrawable(
                resources.displayMetrics.density, 24,
                intArrayOf(0x4DFFFFFF, 0x33FFFFFF, 0x26FFFFFF),
                0x80FFFFFF.toInt(), sheenAlpha = 0x26,
                backdropRoot = { image },
                backdrop = { c: Canvas -> image.draw(c) },
                fallbackColors = intArrayOf(
                    0xFF2A6B60.toInt(), 0xFF1E554C.toInt(), 0xFF17453E.toInt()
                )
            )
            clipRounded(this, 24)
            isClickable = true
            isFocusable = true
            contentDescription = "Preview full screen"
            addView(
                IconView(this@MainActivity, IconKind.EYE, Color.WHITE, strokeUnits = 1.9f),
                LinearLayout.LayoutParams(dp(25), dp(25)).apply { marginEnd = dp(9) }
            )
            addView(label("Preview", 16f, Color.WHITE, bold = true).apply {
                includeFontPadding = false
                maxLines = 1
            })
            setOnClickListener { enterFullPreview() }
        }
        registerBlurView(previewBtn)
        card.addView(previewBtn, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(48)
        ).apply { topMargin = dp(18) })

        // Action row: Save (heart) / Export (download) / Apply Wallpaper pill.
        // Top-aligned: circles and the pill container share the same top
        // edge and 58dp height, so their centers sit on one axis. (v1.8
        // used CENTER_VERTICAL + a 25dp bottom margin on the pill to fake
        // alignment against the taller label columns; the pill ended up
        // shorter than its 56dp and riding high, and its fixed 28dp
        // corner radius exceeded half the rendered height, flattening
        // the top edge.)
        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
            clipChildren = false
            clipToPadding = false
            setPadding(0, dp(22), 0, 0)
        }
        fun circleAction(kind: IconKind, text: String, onClick: () -> Unit): View {
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                isClickable = true
                isFocusable = true
                contentDescription = text
                setOnClickListener { onClick() }
            }
            val btn = FrameLayout(this).apply {
                background = frostedGlassCircle(
                    backdropRoot = { image },
                    backdrop = { c: Canvas -> image.draw(c) }
                )
                registerBlurView(this)
                elevation = 0f
            }
            val icon = IconView(this, kind, Color.WHITE, strokeUnits = 1.9f)
            btn.addView(icon, FrameLayout.LayoutParams(dp(27), dp(27), Gravity.CENTER))
            col.addView(btn, LinearLayout.LayoutParams(dp(58), dp(58)))
            col.addView(label(text, 13f, Color.WHITE).apply {
                gravity = Gravity.CENTER
                setPadding(0, dp(7), 0, 0)
            })
            col.tag = icon
            return col
        }
        val saveAction = circleAction(IconKind.HEART, "Save") { }
        val saveIcon = saveAction.tag as IconView
        fun paintSave() {
            val fav = isFavorite(item)
            saveIcon.filled = fav
            saveIcon.iconColor = if (fav) HEART_RED else Color.WHITE
        }
        paintSave()
        saveAction.setOnClickListener {
            toggleFavorite(item)
            paintSave()
            toast(if (isFavorite(item)) "Saved to Favorites" else "Removed from Favorites")
        }
        actions.addView(saveAction, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { marginEnd = dp(16) })
        val exportAction = circleAction(IconKind.DOWNLOAD, "Export") { exportWallpaper(item) }
        actions.addView(exportAction, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { marginEnd = dp(16) })

        // Pill sits in a 58dp-tall container (same height/top as the
        // Save/Export circles) and is centered in it: pill center ==
        // circle center, labels live only under the circles.
        val applyWrap = FrameLayout(this).apply {
            clipChildren = false
            clipToPadding = false
        }
        val applyBtn = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            // Stadium radius comes from actual bounds height, never a
            // fixed dp value, so both ends are always semicircles.
            background = StadiumDrawable(Color.WHITE)
            elevation = dp(4).toFloat()
            setPadding(dp(18), 0, dp(18), 0)
            isClickable = true
            isFocusable = true
            contentDescription = "Apply Wallpaper"
            addView(
                IconView(
                    this@MainActivity, IconKind.LAYERS_OUTLINE,
                    INK, strokeUnits = 2.1f
                ),
                LinearLayout.LayoutParams(dp(23), dp(23)).apply { marginEnd = dp(9) }
            )
            addView(label("Apply Wallpaper", 17f, INK, bold = true).apply {
                includeFontPadding = false
                maxLines = 1
            })
            setOnClickListener { applyDialog(item) }
        }
        applyWrap.addView(applyBtn, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(56), Gravity.CENTER
        ))
        // 16dp gap after Export (its marginEnd), pill takes the rest.
        actions.addView(applyWrap, LinearLayout.LayoutParams(
            0, dp(58), 1f
        ))
        card.addView(actions)

        cardWrap.addView(card, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        frame.addView(cardWrap, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM
        ))

        // ---- Full-screen preview: wallpaper only, zero UI ----
        // Hint pill, shown briefly on entry then faded out.
        val hint = label("Tap to exit preview", 14f, Color.WHITE, bold = true).apply {
            background = rounded(0x99000000.toInt(), 20, 0x66FFFFFF.toInt())
            setPadding(dp(16), dp(9), dp(16), dp(9))
            visibility = View.GONE
            alpha = 0f
        }
        frame.addView(hint, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        ).apply { bottomMargin = dp(40) })

        // Pinch zoom / pan state (static images only; live keeps playing).
        var zoom = 1f
        fun clampPan() {
            val maxX = image.width * (zoom - 1f) / 2f
            val maxY = image.height * (zoom - 1f) / 2f
            image.translationX = image.translationX.coerceIn(-maxX, maxX)
            image.translationY = image.translationY.coerceIn(-maxY, maxY)
        }
        fun applyZoom() {
            image.scaleX = zoom
            image.scaleY = zoom
            if (zoom <= 1f) { image.translationX = 0f; image.translationY = 0f }
            clampPan()
        }
        fun resetZoom() { zoom = 1f; applyZoom() }

        fun exitPreview() {
            if (!fullPreview) return
            fullPreview = false
            resetZoom()
            hint.animate().cancel()
            hint.alpha = 0f
            hint.visibility = View.GONE
            topScrim.visibility = View.VISIBLE
            topBar.visibility = View.VISIBLE
            cardWrap.visibility = View.VISIBLE
            // Bars back, transparent over the wallpaper.
            applyEdgeToEdge(immersive = false)
            invalidateBlurViews()
        }
        exitFullPreview = { exitPreview() }
        enterFullPreview = {
            fullPreview = true
            resetZoom()
            topScrim.visibility = View.GONE
            topBar.visibility = View.GONE
            cardWrap.visibility = View.GONE
            // True immersive edge-to-edge incl. cutout area: no
            // black bar at the top, wallpaper fills the screen.
            applyEdgeToEdge(immersive = true)
            hint.visibility = View.VISIBLE
            hint.alpha = 1f
            hint.animate().cancel()
            hint.animate().alpha(0f).setStartDelay(1500).setDuration(600)
                .withEndAction { hint.visibility = View.GONE }.start()
        }

        val scaleDetector = ScaleGestureDetector(this,
            object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
                override fun onScale(detector: ScaleGestureDetector): Boolean {
                    if (item.isLive) return true
                    zoom = (zoom * detector.scaleFactor).coerceIn(1f, 4f)
                    applyZoom()
                    return true
                }
            })
        val gestureDetector = GestureDetector(this,
            object : GestureDetector.SimpleOnGestureListener() {
                override fun onDown(e: MotionEvent): Boolean = true
                override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                    exitPreview()
                    return true
                }
                override fun onDoubleTap(e: MotionEvent): Boolean {
                    if (!item.isLive) {
                        zoom = if (zoom > 1f) 1f else 2.5f
                        applyZoom()
                    }
                    return true
                }
                override fun onScroll(
                    e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float
                ): Boolean {
                    if (!item.isLive && zoom > 1f) {
                        image.translationX -= dx
                        image.translationY -= dy
                        clampPan()
                    }
                    return true
                }
            })
        frame.setOnTouchListener { _, event ->
            if (!fullPreview) return@setOnTouchListener false
            scaleDetector.onTouchEvent(event)
            gestureDetector.onTouchEvent(event)
            true
        }
        setContentView(frame)
    }

    private fun applyDialog(item: WallpaperItem) {
        if (item.isLive) {
            applyLive(item)
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Apply Wallpaper")
            .setItems(arrayOf("Set Home", "Set Lock", "Set Both")) { _, which ->
                when (which) {
                    0 -> setWallpaper(item, WallpaperManager.FLAG_SYSTEM, "Home screen")
                    1 -> setWallpaper(item, WallpaperManager.FLAG_LOCK, "Lock screen")
                    else -> setWallpaper(
                        item,
                        WallpaperManager.FLAG_SYSTEM or WallpaperManager.FLAG_LOCK,
                        "Home + lock screens"
                    )
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    /** Live apply: copy video into app storage, remember path for the
     *  WallpaperService, open the system live-wallpaper preview/apply. */
    private fun applyLive(item: WallpaperItem) {
        toast("Preparing live wallpaper…")
        Thread {
            try {
                val src = if (item.isRemote) ensureRemoteFile(item) else item.file
                    ?: throw IllegalStateException("No video file")
                val dir = File(filesDir, "live").apply { mkdirs() }
                val ext = src.extension.lowercase(Locale.US).ifEmpty { "mp4" }
                val dest = File(dir, "current.$ext")
                src.inputStream().use { inp -> dest.outputStream().use { inp.copyTo(it) } }
                getSharedPreferences("nviime_walls_ui", Context.MODE_PRIVATE)
                    .edit().putString("live_video_path", dest.absolutePath).apply()
                runOnUiThread {
                    val component = ComponentName(this, LiveWallpaperService::class.java)
                    val intent = Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER).apply {
                        putExtra(WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT, component)
                    }
                    try {
                        startActivity(intent)
                    } catch (e: Exception) {
                        try {
                            startActivity(Intent(WallpaperManager.ACTION_LIVE_WALLPAPER_CHOOSER))
                            toast("Pick Nviime Walls Live in the list")
                        } catch (e2: Exception) {
                            toast("Live wallpaper picker unavailable on this phone")
                        }
                    }
                }
            } catch (e: Exception) {
                toast("Could not prepare live wallpaper: ${e.message}")
            }
        }.start()
    }

    private fun showInfoDialog(item: WallpaperItem) {
        val lines = StringBuilder()
        lines.append("Section: ${item.category}\n")
        lines.append("Resolution: ${item.width} × ${item.height}\n")
        lines.append("Size: ${formatSize(item.size)}\n")
        lines.append("Quality: ${item.badge}")
        if (item.isLive) lines.append("\nType: Live wallpaper")
        if (item.isRemote) lines.append("\nSource: Online gallery")
        val builder = AlertDialog.Builder(this)
            .setTitle(item.title)
            .setMessage(lines.toString())
            .setPositiveButton("Close", null)
        if (!item.isSeed && !item.isRemote) {
            builder.setNegativeButton("Delete") { _, _ -> confirmDelete(item) }
        }
        builder.show()
    }

    /** Export: save the original image into the device gallery (Pictures/Nviime Walls). */
    private fun exportWallpaper(item: WallpaperItem) {
        if (android.os.Build.VERSION.SDK_INT < 29 &&
            checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(
                arrayOf(android.Manifest.permission.WRITE_EXTERNAL_STORAGE), 2001
            )
            toast("Allow storage, then tap Export again")
            return
        }
        toast("Exporting…")
        Thread {
            try {
                if (item.isLive) {
                    val src = if (item.isRemote) ensureRemoteFile(item) else item.file
                        ?: throw IllegalStateException("No video file")
                    val ext = src.extension.lowercase(Locale.US).ifEmpty { "mp4" }
                    val mime = Backend.mimeFor(src.name)
                    val name = item.title.replace(Regex("[^A-Za-z0-9_-]"), "_") + "." + ext
                    val values = android.content.ContentValues().apply {
                        put(android.provider.MediaStore.Video.Media.DISPLAY_NAME, name)
                        put(android.provider.MediaStore.Video.Media.MIME_TYPE, mime)
                        if (android.os.Build.VERSION.SDK_INT >= 29) {
                            put(
                                android.provider.MediaStore.Video.Media.RELATIVE_PATH,
                                android.os.Environment.DIRECTORY_PICTURES + "/Nviime Walls"
                            )
                            put(android.provider.MediaStore.Video.Media.IS_PENDING, 1)
                        }
                    }
                    val uri = contentResolver.insert(
                        android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values
                    ) ?: throw IllegalStateException("Could not create gallery entry")
                    contentResolver.openOutputStream(uri)?.use { out ->
                        src.inputStream().use { it.copyTo(out) }
                    } ?: throw IllegalStateException("Could not write video")
                    if (android.os.Build.VERSION.SDK_INT >= 29) {
                        values.clear()
                        values.put(android.provider.MediaStore.Video.Media.IS_PENDING, 0)
                        contentResolver.update(uri, values, null, null)
                    }
                    toast("Saved to gallery · Pictures/Nviime Walls")
                    return@Thread
                }
                val bytes = openStream(item).use { it.readBytes() }
                val ext = when {
                    bytes.size > 3 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() -> "jpg"
                    bytes.size > 4 && bytes[1] == 'P'.code.toByte() -> "png"
                    else -> "jpg"
                }
                val mime = if (ext == "png") "image/png" else "image/jpeg"
                val name = item.title.replace(Regex("[^A-Za-z0-9_-]"), "_") + "." + ext
                val resolver = contentResolver
                val values = android.content.ContentValues().apply {
                    put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, name)
                    put(android.provider.MediaStore.Images.Media.MIME_TYPE, mime)
                    if (android.os.Build.VERSION.SDK_INT >= 29) {
                        put(
                            android.provider.MediaStore.Images.Media.RELATIVE_PATH,
                            android.os.Environment.DIRECTORY_PICTURES + "/Nviime Walls"
                        )
                        put(android.provider.MediaStore.Images.Media.IS_PENDING, 1)
                    }
                }
                val uri = resolver.insert(
                    android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values
                ) ?: throw IllegalStateException("Could not create gallery entry")
                resolver.openOutputStream(uri)?.use { it.write(bytes) }
                    ?: throw IllegalStateException("Could not write image")
                if (android.os.Build.VERSION.SDK_INT >= 29) {
                    values.clear()
                    values.put(android.provider.MediaStore.Images.Media.IS_PENDING, 0)
                    resolver.update(uri, values, null, null)
                }
                toast("Saved to gallery · Pictures/Nviime Walls")
            } catch (e: Exception) {
                toast("Export failed: ${e.message}")
            }
        }.start()
    }

    private fun setWallpaper(item: WallpaperItem, flags: Int, labelText: String) {
        toast("Setting wallpaper…")
        Thread {
            try {
                val bmp = decodeSampled(item, 3200)
                    ?: throw IllegalStateException("Could not decode image")
                val dm = resources.displayMetrics
                val targetAspect = dm.widthPixels.toFloat() / dm.heightPixels.toFloat()
                val bmpAspect = bmp.width.toFloat() / bmp.height.toFloat()
                val crop: Rect = if (bmpAspect > targetAspect) {
                    val w = (bmp.height * targetAspect).toInt()
                    val x = (bmp.width - w) / 2
                    Rect(x, 0, x + w, bmp.height)
                } else {
                    val h = (bmp.width / targetAspect).toInt()
                    val y = (bmp.height - h) / 2
                    Rect(0, y, bmp.width, y + h)
                }
                WallpaperManager.getInstance(this).setBitmap(bmp, crop, true, flags)
                toast("$labelText wallpaper set")
            } catch (e: Exception) {
                toast("Could not set wallpaper: ${e.message}")
            }
        }.start()
    }

    private fun share(item: WallpaperItem) {
        if (item.isRemote) {
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, item.title)
                putExtra(Intent.EXTRA_TEXT, item.remoteUrl)
            }
            try {
                startActivity(Intent.createChooser(intent, "Share wallpaper link"))
            } catch (e: Exception) {
                toast("No app available to share with")
            }
            return
        }
        Thread {
            try {
                val uri: Uri
                val name: String
                if (item.seedAsset != null) {
                    val dir = File(cacheDir, "share").apply { mkdirs() }
                    val dest = File(dir, item.seedAsset)
                    assets.open(item.seedAsset).use { input ->
                        dest.outputStream().use { input.copyTo(it) }
                    }
                    name = dest.name
                    uri = Uri.parse("content://com.nviime.walls.files/cache/$name")
                } else {
                    name = item.file!!.name
                    uri = Uri.parse("content://com.nviime.walls.files/files/$name")
                }
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = Backend.mimeFor(name)
                    putExtra(Intent.EXTRA_STREAM, uri)
                    putExtra(Intent.EXTRA_TITLE, item.title)
                    clipData = ClipData.newUri(contentResolver, item.title, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                runOnUiThread {
                    try {
                        startActivity(Intent.createChooser(intent, "Share wallpaper"))
                    } catch (e: Exception) {
                        toast("No app available to share with")
                    }
                }
            } catch (e: Exception) {
                toast("Could not share: ${e.message}")
            }
        }.start()
    }

    private fun confirmDelete(item: WallpaperItem) {
        AlertDialog.Builder(this)
            .setTitle("Delete wallpaper?")
            .setMessage("\"${item.title}\" will be removed from this phone.")
            .setPositiveButton("Delete") { _, _ ->
                Thread {
                    try {
                        item.file?.delete()
                        items = items.filter { it.key != item.key }
                        if (favorites.remove(item.favId)) saveFavorites()
                        saveMetadata()
                        thumbCache.keys.removeAll { it.startsWith(item.key) }
                        toast("Deleted \"${item.title}\"")
                        runOnUiThread {
                            previewing = false
                            buildGallery()
                        }
                    } catch (e: Exception) {
                        toast("Could not delete: ${e.message}")
                    }
                }.start()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // ---------- upload ----------

    private fun pickImage() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/*", "video/mp4", "video/webm"))
            addCategory(Intent.CATEGORY_OPENABLE)
        }
        try {
            startActivityForResult(intent, REQ_PICK)
        } catch (e: Exception) {
            toast("No file picker available")
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_PICK || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        var displayName = "Wallpaper"
        try {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0 && !c.isNull(idx)) displayName = c.getString(idx)
                }
            }
        } catch (e: Exception) {
            // Keep fallback name.
        }
        val suggestedTitle = displayName.substringBeforeLast('.')
            .replace('_', ' ').replace('-', ' ').trim()
            .ifEmpty { "Wallpaper" }
        val input = EditText(this).apply {
            setText(suggestedTitle)
            setSelection(text.length)
            hint = "Title"
        }
        AlertDialog.Builder(this)
            .setTitle("Upload wallpaper")
            .setMessage("Original HD/4K file is kept untouched and shared online.")
            .setView(input)
            .setPositiveButton("Next") { _, _ ->
                val title = input.text.toString().trim().ifEmpty { suggestedTitle }
                AlertDialog.Builder(this)
                    .setTitle("Choose a section")
                    .setItems(CATEGORIES.toTypedArray()) { _, which ->
                        saveUpload(uri, displayName, title, CATEGORIES[which])
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun saveUpload(uri: Uri, displayName: String, title: String, category: String) {
        Thread {
            try {
                val mime = contentResolver.getType(uri)
                val ext = displayName.substringAfterLast('.', "")
                    .lowercase(Locale.US)
                    .takeIf { it.length in 2..5 }
                    ?: MimeTypeMap.getSingleton().getExtensionFromMimeType(mime ?: "")
                    ?: "jpg"
                val base = displayName.substringBeforeLast('.')
                    .replace(Regex("[^A-Za-z0-9_-]"), "_")
                    .ifEmpty { "wallpaper" }
                val dest = File(wallpapersDir(), "${System.currentTimeMillis()}_$base.$ext")
                // Copy original bytes untouched — no recompression.
                val input = contentResolver.openInputStream(uri)
                    ?: throw IllegalStateException("Could not open selected file")
                input.use { inp -> dest.outputStream().use { inp.copyTo(it) } }
                addUploadFile(dest, title, category)
            } catch (e: Exception) {
                toast("Upload failed: ${e.message}")
            }
        }.start()
    }

    /** Validates [file] (image or live video), then registers it as an upload. */
    private fun addUploadFile(file: File, title: String, category: String = "Other") {
        val ext = file.extension.lowercase(Locale.US)
        val isVideo = ext == "mp4" || ext == "webm"
        var vidW = 0
        var vidH = 0
        if (isVideo) {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(file.absolutePath)
                vidW = retriever.extractMetadata(
                    MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
                vidH = retriever.extractMetadata(
                    MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            } catch (e: Exception) {
                // Fall through to invalid check below.
            } finally {
                try { retriever.release() } catch (e: Exception) {}
            }
            if (vidW <= 0 || vidH <= 0) {
                file.delete()
                toast("That file is not a valid video")
                return
            }
        }
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        if (!isVideo) {
            FileInputStream(file).use { BitmapFactory.decodeStream(it, null, opts) }
            if (opts.outWidth <= 0 || opts.outHeight <= 0) {
                file.delete()
                toast("That file is not a valid image")
                return
            }
        }
        val item = WallpaperItem(
            title = title,
            seedAsset = null,
            file = file,
            width = if (isVideo) vidW else opts.outWidth,
            height = if (isVideo) vidH else opts.outHeight,
            size = file.length(),
            added = System.currentTimeMillis(),
            category = normalizeCategory(
                if (isVideo && category == "Other") "Live" else category
            ),
            isLive = isVideo
        )
        items = items + item
        saveMetadata()
        toast("Added \"${item.title}\" (${item.width} × ${item.height})")
        runOnUiThread {
            previewing = false
            buildGallery()
        }
        // Local save already succeeded; now share it online (approved instantly
        // with the owner token). Failure here never loses the local copy.
        if (Backend.isConfigured) {
            try {
                Backend.uploadOnline(file, title, item.width, item.height, item.category)
                toast("Uploaded online")
                fetchOnline()
            } catch (e: Exception) {
                toast("Saved on phone — online upload failed")
            }
        }
    }

    // ---------- import from link ----------

    private fun importFromLinkDialog() {
        val input = EditText(this).apply {
            hint = "https://example.com/wallpaper.jpg"
            inputType = android.text.InputType.TYPE_TEXT_VARIATION_URI
        }
        AlertDialog.Builder(this)
            .setTitle("Import from link")
            .setMessage("Paste a direct image link. The original file is downloaded untouched.")
            .setView(input)
            .setPositiveButton("Import") { _, _ ->
                val url = input.text.toString().trim()
                if (url.isEmpty()) {
                    toast("Paste an image link first")
                } else {
                    downloadFromLink(url)
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun downloadFromLink(urlText: String) {
        toast("Downloading…")
        Thread {
            var tmp: File? = null
            try {
                var current = if (urlText.startsWith("http://") || urlText.startsWith("https://")) {
                    urlText
                } else {
                    "https://$urlText"
                }
                var conn: HttpURLConnection? = null
                var redirects = 0
                while (true) {
                    conn = (URL(current).openConnection() as HttpURLConnection).apply {
                        instanceFollowRedirects = false
                        connectTimeout = 15000
                        readTimeout = 60000
                        setRequestProperty("User-Agent", "NviimeWalls/1.2 (Android)")
                    }
                    val code = conn.responseCode
                    if (code in 300..399) {
                        val location = conn.getHeaderField("Location")
                            ?: throw IllegalStateException("Redirect without location")
                        conn.disconnect()
                        if (++redirects > 5) throw IllegalStateException("Too many redirects")
                        current = URL(URL(current), location).toString()
                        continue
                    }
                    if (code !in 200..299) throw IllegalStateException("Download failed: HTTP $code")
                    break
                }
                val finalConn = conn ?: throw IllegalStateException("No connection")
                val pathName = URL(current).path.substringAfterLast('/').ifEmpty { "wallpaper.jpg" }
                val decodedName = try {
                    URLDecoder.decode(pathName, "UTF-8")
                } catch (e: Exception) {
                    pathName
                }
                val ext = decodedName.substringAfterLast('.', "")
                    .lowercase(Locale.US)
                    .takeIf { it.length in 2..5 }
                    ?: MimeTypeMap.getSingleton()
                        .getExtensionFromMimeType(finalConn.contentType ?: "")
                    ?: "jpg"
                val base = decodedName.substringBeforeLast('.')
                    .replace(Regex("[^A-Za-z0-9_-]"), "_")
                    .ifEmpty { "wallpaper" }
                val tmpFile = File(cacheDir, "import_${System.currentTimeMillis()}.$ext")
                tmp = tmpFile
                finalConn.inputStream.use { inp -> tmpFile.outputStream().use { inp.copyTo(it) } }
                finalConn.disconnect()
                if (tmpFile.length() == 0L) throw IllegalStateException("Downloaded file was empty")
                val dest = File(wallpapersDir(), "${System.currentTimeMillis()}_$base.$ext")
                tmpFile.copyTo(dest, overwrite = true)
                tmpFile.delete()
                tmp = null
                val title = decodedName.substringBeforeLast('.')
                    .replace('_', ' ').replace('-', ' ').trim()
                    .ifEmpty { "Imported wallpaper" }
                addUploadFile(dest, title)
            } catch (e: Exception) {
                tmp?.delete()
                toast("Import failed: ${e.message}")
            }
        }.start()
    }
}
