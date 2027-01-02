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
import android.graphics.BlurMaskFilter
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
import android.provider.Settings
import android.text.Editable
import android.text.TextUtils
import android.os.Handler
import android.os.Looper
import android.text.TextWatcher
import android.util.LruCache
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
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.math.max

/**
 * v1.63 preview v15: clean rim only on wide surfaces — no arc,
 * no sheen line across panels/cards/dock ("Bunch of lines").
 * No light/dark shadows, no halo, no bold border (his correction:
 * "I dont want shadow around my icons"). Used by panels/cards/
 * fields/badges/dock pill.
 */
private fun drawNeumorphicEdge(
    canvas: Canvas, rect: RectF, radius: Float, density: Float
) {
    if (rect.width() <= 0f || rect.height() <= 0f) return
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    paint.color = 0xFF7D8189.toInt(); paint.alpha = 160
    paint.strokeWidth = density * 1f
    val bi = paint.strokeWidth / 2f + density * 0.4f
    canvas.drawRoundRect(
        RectF(rect.left + bi, rect.top + bi, rect.right - bi, rect.bottom - bi),
        max(radius - bi, 0f), max(radius - bi, 0f), paint
    )
    // v1.64 v16: NO arc/line anywhere — wide surfaces and icon
    // circles/pills alike get a clean rim only ("I don't want
    // lines on my circles").
}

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
        val isLive: Boolean = false,
        val views: Long = 0,
        val downloads: Long = 0
    ) {
        val key: String get() = seedAsset ?: remoteUrl ?: (file?.absolutePath ?: title)
        /** Stable id for favorites: online id / local filename / seed asset name. */
        val favId: String get() = remoteId ?: file?.name ?: seedAsset ?: title
        val isSeed: Boolean get() = seedAsset != null
        val isRemote: Boolean get() = remoteUrl != null
        val isAmoled: Boolean get() = category == "AMOLED"
        val badge: String
            get() = when {
                // v1.67 v20: real 8K only (3456x7680-class files);
                // existing 1728x3840 walls stay 4K, no fake badges.
                max(width, height) >= 7000 -> "8K"
                max(width, height) >= 3840 -> "4K"
                max(width, height) >= 1920 -> "HD"
                else -> "SD"
            }
    }


    companion object {
        private const val BG = 0xFF1C1D1F.toInt() // v1.62: dark background like his photo
        private const val PLUM = 0xFF5E1629.toInt()
        private const val CARD = 0xFF26282B.toInt()
        private const val GLASS = 0xCC222426.toInt()
        private const val ACCENT = 0xFF84223C.toInt()
        private const val ACCENT_LIGHT = 0xFFE8EAEC.toInt()
        private const val HEART_PINK = 0xFFE5497A.toInt()
        private const val HEART_RED = 0xFFFF2E3E.toInt()
        private const val CYAN = 0xFFE8EAEC.toInt()
        private const val INK = 0xFF1C1D1F.toInt()
        private const val TEXT = 0xFFFFFFFF.toInt()
        private const val MUTED = 0xFFB9BDC4.toInt() // grey, readable on dark bg + charcoal
        private const val GREEN = 0xFF4ADE80.toInt()
        private const val REQ_PICK = 1001
        private val SEARCH_TOKEN = Any()
        private val SEEDS = listOf(
            "christmas-eve.jpg" to "Christmas Eve",
            "christmas-day.jpg" to "Christmas Day",
            "winter-blossom.jpg" to "Winter Blossom",
            "new-year.jpg" to "New Year"
        )
        val CATEGORIES = listOf(
            "Live", "AMOLED", "Depth", "Blossom", "Anime", "Shonen", "Cars", "Birds", "Cartoons", "Cute",
            "Nature", "Space", "Architecture", "City", "Abstract", "Other"
        )
        // Staggered card aspect ratios (height / width) for the masonry feel.
        private val RATIOS = floatArrayOf(1.5f, 1.12f, 1.68f, 1.28f, 1.42f, 1.05f, 1.6f, 1.22f)
    }

    // v1.48 perf: bounded LRU (was unbounded map holding every decoded
    // thumb forever -> OOM/GC thrash with 185 wallpapers).
    private val thumbCache = object : LruCache<String, Bitmap>(48 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int =
            max(1, value.byteCount / 1024)
    }
    // v1.48 perf: bounded download/decode pool (was one raw Thread per
    // card -> 185 concurrent full-size downloads + decodes = ANR).
    private val thumbExecutor = Executors.newFixedThreadPool(4)
    private data class ThumbRequest(
        val item: WallpaperItem, val imageView: ImageView,
        val maxDim: Int, val key: String, val blurView: View?
    )
    private val pendingThumbs = ArrayList<ThumbRequest>()
    private val inFlightThumbs = ConcurrentHashMap<String, MutableList<ThumbRequest>>()
    private val uiHandler = Handler(Looper.getMainLooper())
    private var lastThumbCheckMs = 0L
    private var lastDockBlurMs = 0L
    private var feedSignature = ""
    // Chunked masonry state (v1.48): append as the user scrolls.
    private var masonryPending: List<WallpaperItem> = emptyList()
    private var masonryIndex = 0
    private var masonryLeft: LinearLayout? = null
    private var masonryRight: LinearLayout? = null
    private var masonryColW = 0
    private var masonryLeftH = 0
    private var masonryRightH = 0
    // Deferred home sections (v1.48): inflate near viewport only.
    private val deferredSections = ArrayList<Pair<View, () -> Unit>>()
    // v1.53 crash fix: building a deferred section calls
    // checkPendingThumbs(force=true), which re-enters
    // checkDeferredSections(). Without a guard the inner call
    // modified deferredSections while the outer iterator was
    // live -> ConcurrentModificationException (Sections dock tap
    // smooth-scrolls down, several placeholders become ready at
    // once, app crashed to launcher in his 2026-12-30 video).
    private var checkingDeferredSections = false
    private val downloadLocks = ConcurrentHashMap<String, Any>()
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
    /** v1.68 v21 quality filter: null, HD, 4K, 8K Ultra HD. AMOLED is a section only (no duplicate chip). */
    private var qualityFilter: String? = null
    private val favorites = HashSet<String>()

    // Live gallery skeleton refs (null/stale while previewing).
    private var statusText: TextView? = null
    private var statusDot: View? = null
    private var statusProgress: ProgressBar? = null
    private var chipsRow: LinearLayout? = null
    private var qualityRow: LinearLayout? = null
    private var tabsRow: LinearLayout? = null
    private var searchRowRef: View? = null
    private var searchField: EditText? = null
    private var latestCountText: TextView? = null
    private var gridBox: LinearLayout? = null
    private var navHomeBox: FrameLayout? = null
    private var navSectionsBox: FrameLayout? = null
    private var navLiveBox: FrameLayout? = null
    private var navFavBox: FrameLayout? = null
    private var navSettingsBox: FrameLayout? = null
    private var navDock: FrameLayout? = null
    private var requestFab: View? = null
    private data class NavItem(val box: FrameLayout, val icon: IconView, val text: TextView)
    private var navItems: List<NavItem> = emptyList()
    private var navCirclePx = 0
    private var navReservePx = 0
    private var navExpandedPx = 0
    private var navSelectedIndex = -1
    private var navAnimator: ValueAnimator? = null
    // v1.52 dock shrink on scroll (preview approved): scrolling down
    // shrinks dock to selected circle bottom-left + hides Request;
    // scrolling up / top / tapping collapsed circle expands it.
    private var navRow: LinearLayout? = null
    private var dockFullW = 0
    private var dockFullH = 0
    private var dockPadPx = 0
    private var dockGapPx = 0
    private var dockCollapsed = false
    private var dockCollapseF = 0f
    private var dockCollapseAnimator: ValueAnimator? = null
    private var lastScrollY = 0
    private var scrollAccum = 0
    private var userTouchScrollUntil = 0L
    private var navPill: FrameLayout? = null
    private var navIndex = -1
    private var pillAnimator: ValueAnimator? = null
    private var settingsOpen = false
    /** Owner-only Requests view inside Settings (v1.51). */
    private var requestsOpen = false
    private var wallpaperRequests: List<Backend.WallpaperRequest>? = null
    private var requestsLoading = false
    private var requestsError: String? = null
    /** Owner-only App stats view inside Settings (v1.74). */
    private var appStatsOpen = false
    private var appStats: Backend.AppStats? = null
    private var appStatsLoading = false
    private var appStatsError: String? = null
    /** In-app updates: auto-check once per session, never nag twice. */
    private var updateCheckedThisSession = false
    private var updateDialogShowing = false
    private var updateDownloading = false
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

    private fun qualityMatches(item: WallpaperItem): Boolean = when (qualityFilter) {
        null -> true
        "8K Ultra HD" -> item.badge == "8K"
        "4K" -> item.badge == "4K" || item.badge == "8K"
        "HD" -> item.badge != "SD"
        else -> true
    }

    /** Items for grid pages (search results, a category section, favorites). */
    private fun gridItems(): List<WallpaperItem> {
        var list = displayItems().filter { qualityMatches(it) }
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
        val wasSettings = settingsOpen
        homeTab = "All"
        settingsOpen = false
        requestsOpen = false
        appStatsOpen = false
        dockBrowse = category != null && category != "Favorites"
        selectedCategory = category
        if (wasSettings) {
            // Settings has no home header; rebuild to restore it.
            buildGallery()
            scrollRef?.post { scrollRef?.smoothScrollTo(0, 0) }
            return
        }
        renderChips()
        updateNavSelection()
        renderContent()
        scrollRef?.post { scrollRef?.smoothScrollTo(0, 0) }
    }

    private fun goHome(scrollToSections: Boolean) {
        val wasSearching = searchQuery.isNotBlank()
        val wasSettings = settingsOpen
        searchQuery = ""
        homeTab = "All"
        settingsOpen = false
        requestsOpen = false
        appStatsOpen = false
        dockBrowse = scrollToSections
        selectedCategory = null
        if (wasSearching || wasSettings) {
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
        pingAppStats()
        refresh()
        // After content exists; hardened so it can never crash launch.
        applyEdgeToEdge(immersive = false)
        // In-app update alert: quiet check shortly after launch.
        try {
            window?.decorView?.postDelayed({ checkForUpdates(manual = false) }, 1500)
        } catch (t: Throwable) {
        }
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
        thumbExecutor.shutdown()
        super.onDestroy()
    }

    override fun onBackPressed() {
        if (fullPreview) {
            exitFullPreview?.invoke()
        } else if (previewing) {
            previewing = false
            buildGallery()
        } else if (appStatsOpen) {
            closeAppStats()
        } else if (requestsOpen) {
            closeRequests()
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
                        isLive = r.type == "video" || r.category.equals("Live", true),
                        views = r.views,
                        downloads = r.downloads
                    )
                }
                onlineOk = true
                val sig = feed.size.toString() + ":" +
                    (feed.firstOrNull()?.id ?: "") + ":" + (feed.lastOrNull()?.id ?: "")
                if (sig == feedSignature) {
                    onlineLoading = false
                    runOnUiThread { if (!previewing) updateStatus() }
                    return@Thread
                }
                feedSignature = sig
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

    /** True when a cached image file is complete (not a truncated download).
     *  A partial progressive JPEG still "decodes" but renders pink/green
     *  stripes below the received scans (Tokyo Crossing Neon, v1.33), so
     *  completeness is checked by exact size + end marker, never assumed. */
    private fun isCompleteImage(f: File, expectedSize: Long): Boolean {
        if (!f.isFile || f.length() == 0L) return false
        if (expectedSize > 0 && f.length() != expectedSize) return false
        return try {
            RandomAccessFile(f, "r").use { raf ->
                val head = ByteArray(12)
                raf.readFully(head)
                when {
                    // JPEG: must end with EOI marker FF D9
                    head[0] == 0xFF.toByte() && head[1] == 0xD8.toByte() -> {
                        raf.seek(f.length() - 2)
                        raf.read() == 0xFF && raf.read() == 0xD9
                    }
                    // PNG: must end with IEND chunk
                    head[0] == 0x89.toByte() && head[1] == 0x50.toByte() -> {
                        val tail = ByteArray(12)
                        raf.seek(f.length() - 12); raf.readFully(tail)
                        String(tail, 4, 4, Charsets.US_ASCII) == "IEND"
                    }
                    // WebP: RIFF chunk size must match file length
                    String(head, 0, 4, Charsets.US_ASCII) == "RIFF" -> {
                        val riffSize = (head[4].toInt() and 0xFF) or
                            ((head[5].toInt() and 0xFF) shl 8) or
                            ((head[6].toInt() and 0xFF) shl 16) or
                            ((head[7].toInt() and 0xFF) shl 24)
                        riffSize.toLong() + 8 == f.length()
                    }
                    else -> true // unknown format: size check above is the guard
                }
            }
        } catch (e: Exception) { false }
    }

    /** Downloads a remote wallpaper once into cache; returns the cached file.
     *  Per-item lock: home grid + section rows request the same wallpaper on
     *  parallel threads, and racing writers on one temp file truncated the
     *  largest download, which then stayed corrupt in cache forever. */
    private fun ensureRemoteFile(item: WallpaperItem): File {
        val dir = File(cacheDir, "online").apply { mkdirs() }
        val safeId = (item.remoteId ?: item.title).replace(Regex("[^A-Za-z0-9_-]"), "_")
        val dest = File(dir, "$safeId." + if (item.isLive) "mp4" else "img")
        val lock = downloadLocks.getOrPut(safeId) { Any() }
        synchronized(lock) {
            if (dest.isFile && dest.length() > 0) {
                val ok = if (item.isLive) (item.size <= 0 || dest.length() == item.size)
                         else isCompleteImage(dest, item.size)
                if (ok) return dest
                dest.delete() // corrupt/truncated cache: heal by re-downloading
            }
            var lastError: Exception? = null
            for (attempt in 1..2) {
                try {
                    downloadRemote(item, dir, safeId, dest)
                    return dest
                } catch (e: Exception) {
                    lastError = e
                }
            }
            throw lastError ?: IllegalStateException("Download failed")
        }
    }

    private fun downloadRemote(item: WallpaperItem, dir: File, safeId: String, dest: File) {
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
            val expected = conn.contentLengthLong
            val tmp = File(dir, "$safeId.${Thread.currentThread().id}.tmp")
            try {
                conn.inputStream.use { inp -> tmp.outputStream().use { inp.copyTo(it) } }
            } finally {
                conn.disconnect()
            }
            val complete = tmp.length() > 0 &&
                (expected <= 0 || tmp.length() == expected) &&
                (item.size <= 0 || tmp.length() == item.size) &&
                (item.isLive || isCompleteImage(tmp, item.size))
            if (!complete) {
                tmp.delete()
                throw IllegalStateException("Incomplete download")
            }
            if (!tmp.renameTo(dest)) {
                tmp.copyTo(dest, overwrite = true); tmp.delete()
            }
            return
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
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample // power of two, from bounds above
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inMutable = false
        }
        var bmp = openStream(item).use { BitmapFactory.decodeStream(it, null, opts) }
        // v1.48: power-of-two sampling overshoots (3840/4=960 for a
        // 600px thumb); scale to the exact cap and recycle the big one.
        if (bmp != null && max(bmp.width, bmp.height) > maxDim) {
            val scale = maxDim.toFloat() / max(bmp.width, bmp.height)
            val scaled = Bitmap.createScaledBitmap(
                bmp, (bmp.width * scale).toInt().coerceAtLeast(1),
                (bmp.height * scale).toInt().coerceAtLeast(1), true
            )
            if (scaled !== bmp) { bmp.recycle(); bmp = scaled }
        }
        if (bmp == null && item.isRemote) {
            // Undecodable cache: drop it so the next request re-downloads clean.
            try {
                val safeId = (item.remoteId ?: item.title).replace(Regex("[^A-Za-z0-9_-]"), "_")
                File(File(cacheDir, "online"), "$safeId.img").delete()
            } catch (e: Exception) {}
        }
        return bmp
    }

    /**
     * v1.48 perf rewrite. Before: every card (all ~185 on home, most
     * far off-screen) spawned its own Thread downloading the full
     * 2-4MB original and decoding it, and each completion invalidated
     * EVERY blur view. Now: thumbs load only when their card is within
     * one screen of the viewport, through a 4-thread pool, deduped by
     * key, into a bounded LRU; completion invalidates only its own
     * heart blur. Detail image passes immediate=true.
     */
    private fun loadThumb(
        item: WallpaperItem, imageView: ImageView, maxDim: Int,
        blurView: View? = null, immediate: Boolean = false
    ) {
        val key = item.key + "@" + maxDim
        imageView.tag = key
        thumbCache.get(key)?.let {
            imageView.setImageBitmap(it)
            return
        }
        imageView.setImageBitmap(null)
        val req = ThumbRequest(item, imageView, maxDim, key, blurView)
        if (immediate) startThumbLoad(req) else {
            synchronized(pendingThumbs) { pendingThumbs.add(req) }
            imageView.post { checkPendingThumbs(force = true) }
        }
    }

    private fun checkPendingThumbs(force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - lastThumbCheckMs < 80) return
        lastThumbCheckMs = now
        val dm = resources.displayMetrics
        val marginY = dm.heightPixels
        val marginX = dm.widthPixels
        val ready = ArrayList<ThumbRequest>()
        synchronized(pendingThumbs) {
            val it = pendingThumbs.iterator()
            while (it.hasNext()) {
                val req = it.next()
                val iv = req.imageView
                if (iv.tag != req.key) { it.remove(); continue }
                if (!iv.isAttachedToWindow) {
                    // Detached for good (screen rebuilt): parent chain
                    // no longer reaches the window. Not-yet-attached
                    // views still get their post() check later.
                    if (iv.parent == null) it.remove()
                    continue
                }
                if (iv.width == 0) continue
                val loc = IntArray(2)
                iv.getLocationOnScreen(loc)
                val nearY = loc[1] + iv.height > -marginY && loc[1] < dm.heightPixels + marginY
                val nearX = loc[0] + iv.width > -marginX && loc[0] < dm.widthPixels + marginX
                if (nearY && nearX) { ready.add(req); it.remove() }
            }
        }
        for (req in ready) startThumbLoad(req)
        checkDeferredSections()
        maybeAppendMasonry()
    }

    private fun startThumbLoad(req: ThumbRequest) {
        thumbCache.get(req.key)?.let { bmp ->
            if (req.imageView.tag == req.key) req.imageView.setImageBitmap(bmp)
            return
        }
        val waiters = inFlightThumbs.getOrPut(req.key) {
            java.util.Collections.synchronizedList(ArrayList<ThumbRequest>())
        }
        synchronized(waiters) {
            val first = waiters.isEmpty()
            waiters.add(req)
            if (!first) return
        }
        thumbExecutor.execute {
            val bmp = try { decodeSampled(req.item, req.maxDim) } catch (e: Exception) { null }
            if (bmp != null) thumbCache.put(req.key, bmp)
            val done = inFlightThumbs.remove(req.key)
            if (bmp != null && done != null) {
                runOnUiThread {
                    synchronized(done) {
                        for (w in done) {
                            if (w.imageView.tag == w.key && w.imageView.isAttachedToWindow) {
                                w.imageView.setImageBitmap(bmp)
                                w.blurView?.invalidate()
                            }
                        }
                    }
                }
            }
        }
    }

    private fun checkDeferredSections() {
        // Reentrancy guard (v1.53): build() below calls
        // checkPendingThumbs(force=true) -> checkDeferredSections().
        // The outer loop re-scans after each build, so nested calls
        // can safely no-op instead of mutating the list mid-iteration.
        if (checkingDeferredSections) return
        checkingDeferredSections = true
        try {
            val dm = resources.displayMetrics
            while (true) {
                // Snapshot scan: never build (which mutates state)
                // while an iterator over deferredSections is live.
                var nextBuild: (() -> Unit)? = null
                val it = deferredSections.iterator()
                while (it.hasNext()) {
                    val (placeholder, build) = it.next()
                    if (!placeholder.isAttachedToWindow) {
                        if (placeholder.parent == null) it.remove()
                        continue
                    }
                    val loc = IntArray(2)
                    placeholder.getLocationOnScreen(loc)
                    if (loc[1] < dm.heightPixels * 2) {
                        it.remove()
                        nextBuild = build
                        break
                    }
                }
                val build = nextBuild ?: break
                build()
            }
        } finally {
            checkingDeferredSections = false
        }
    }

    private fun formatSize(bytes: Long): String = when {
        bytes >= 1024 * 1024 -> String.format(Locale.US, "%.1f MB", bytes / 1048576.0)
        bytes >= 1024 -> String.format(Locale.US, "%.0f KB", bytes / 1024.0)
        else -> "$bytes B"
    }

    private fun metaLine(item: WallpaperItem): String =
        "${item.width} × ${item.height} · ${formatSize(item.size)}"

    // ---------- UI helpers ----------

    /** v1.61 v13: every rounded() surface (badges, DEV, N-new,
     *  category pill, HD & 4K, description field, card faces)
     *  carries the neumorphic edge — light top-left, dark
     *  bottom-right, tight border — inside its bounds. */
    private class NeumorphicRoundedDrawable(
        private val density: Float,
        private val fillColor: Int,
        private val radiusDp: Int,
        private val strokeColor: Int?
    ) : Drawable() {
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL; color = fillColor
        }
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = density
            if (strokeColor != null) color = strokeColor
        }
        override fun draw(canvas: Canvas) {
            val b = bounds
            if (b.width() <= 0 || b.height() <= 0) return
            val rect = RectF(b.left.toFloat(), b.top.toFloat(), b.right.toFloat(), b.bottom.toFloat())
            val r = minOf(radiusDp * density, rect.height() / 2f)
            canvas.drawRoundRect(rect, r, r, fillPaint)
            drawNeumorphicEdge(canvas, rect, r, density)
            if (strokeColor != null) {
                val i = strokePaint.strokeWidth / 2f
                canvas.drawRoundRect(
                    RectF(rect.left + i, rect.top + i, rect.right - i, rect.bottom - i),
                    max(r - i, 0f), max(r - i, 0f), strokePaint
                )
            }
        }
        override fun getOutline(outline: Outline) {
            outline.setRoundRect(bounds, radiusDp * density)
        }
        override fun setAlpha(alpha: Int) { fillPaint.alpha = alpha; invalidateSelf() }
        override fun setColorFilter(cf: android.graphics.ColorFilter?) {
            fillPaint.colorFilter = cf; invalidateSelf()
        }
        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    private fun rounded(color: Int, radiusDp: Int, strokeColor: Int? = null): Drawable =
        NeumorphicRoundedDrawable(resources.displayMetrics.density, color, radiusDp, strokeColor)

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

    /** v1.55 buttons exactly like Nviime's circled photo: matte
     *  charcoal radial-gradient face (lighter upper-centre, darker
     *  edge), thin medium-grey rim. Soft shadow comes from view
     *  elevation. Pink variant keeps his #84223C. Not the icons —
     *  the circle/button itself. radiusDp: -1 circle, -2 stadium. */
    private class CharcoalDrawable(
        private val density: Float,
        private val radiusDp: Int,
        private val pink: Boolean = false,
        private val rimColor: Int = if (pink) 0xFF9A7E88.toInt() else 0xFF7D8189.toInt(),
        /** v1.57 bold shadow v9: bold dark border/halo around the
         *  FULL circle on all sides, like his photo. v1.56 drew it
         *  with setShadowLayer inside a box exactly the circle's
         *  size, so it was clipped at the circle's edge and he
         *  could not see it. Now the halo is drawn INSIDE reserved
         *  space: bounds = face + 15% of face diameter on every
         *  side, call sites enlarge the box so the face keeps its
         *  size. Two passes like preview v9: black alpha 245
         *  expanded 7.5% blurred 7.5%, then alpha 230 expanded
         *  4.5% blurred 4.5% (of face diameter), zero offset. */
        private val halo: Boolean = false,
        /** Darker face for the dock pill behind the circles, so
         *  the circles + their shadow read against it (preview v6). */
        private val darker: Boolean = false,
        /** White face (slide thumb) with the same bold halo. */
        private val white: Boolean = false,
        /** v1.61 v13: neumorphic edge inside the face (dock pill —
         *  no reserved space around it, face keeps full bounds). */
        private val edgeShadow: Boolean = false,
        /** v1.68 v21: true-black face + pink rim (AMOLED section chip), same reserve/size as other chips. */
        private val black: Boolean = false
    ) : Drawable() {
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
        private val edgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = rimColor
            strokeWidth = 1f * density
        }
        private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
        private var cachedBounds: Rect? = null
        private var cachedShader: Shader? = null
        private var cachedRimShader: LinearGradient? = null
        private var cachedRimPressedShader: LinearGradient? = null
        /** v1.73 preview v28 (his CSS, approved): pressed =
         *  inset shadows, the circle/pill sinks in while tapped
         *  (CSS :active). State comes from the host view; nested
         *  circles use duplicateParentState. */
        private var pressedState = false
        override fun isStateful(): Boolean = true
        override fun onStateChange(state: IntArray): Boolean {
            val p = state.contains(android.R.attr.state_pressed)
            if (p != pressedState) {
                pressedState = p
                invalidateSelf()
                return true
            }
            return false
        }
        private fun radius(b: Rect): Float = when (radiusDp) {
            -1 -> minOf(b.width(), b.height()) / 2f
            -2 -> b.height() / 2f
            else -> minOf(radiusDp * density, b.height() / 2f)
        }
        /** Face rect: bounds inset by the halo reserve (15% of
         *  face diameter) when halo is on, else the full bounds. */
        private fun faceRect(b: Rect): RectF {
            if (!halo) return RectF(
                b.left.toFloat(), b.top.toFloat(), b.right.toFloat(), b.bottom.toFloat()
            )
            val faceDia = minOf(b.width(), b.height()) / 1.3f
            val reserve = faceDia * 0.15f
            return RectF(
                b.left + reserve, b.top + reserve,
                b.right - reserve, b.bottom - reserve
            )
        }
        override fun draw(canvas: Canvas) {
            val b = bounds
            if (b.width() <= 0 || b.height() <= 0) return
            val rect = faceRect(b)
            val faceDia = minOf(rect.width(), rect.height())
            val r = when (radiusDp) {
                -1 -> faceDia / 2f
                -2 -> rect.height() / 2f
                else -> minOf(radiusDp * density, rect.height() / 2f)
            }
            // v1.73 preview v28 (his CSS recipe, approved on a
            // real screen; replaces v1.70 v24 softer light both
            // sides): neumorphic AROUND every icon circle/pill —
            // soft LIGHT top-left, DARK shadow bottom-right
            // (CSS: -8px -8px 16px light, 8px 8px 16px dark),
            // inside the existing 15%-of-face reserve so nothing
            // clips and faces keep exact size/place. Pressed
            // (:active) drops the outer pair and sinks in with
            // inset shadows instead (drawn after the face).
            // Preview v28 colours: light 74,79,90, dark 3,3,5,
            // pink light 172,78,106. No bold border/halo ring.
            val lightCol = if (pink) 0xFFC46E8A.toInt() else 0xFF585C66.toInt() // v1.78 v34: light halo clearly visible
            val darkCol = 0xFF030305.toInt()
            if (halo && !pressedState && faceDia > 0f) {
                val offset = faceDia * 0.075f
                val blur = max(faceDia * 0.11f, 1f)
                // Wide soft pass, then a tighter pass for definition.
                for (pass in 0..1) {
                    val o = if (pass == 0) offset else offset * 0.5f
                    val bl = if (pass == 0) blur else blur * 0.45f
                    shadowPaint.style = Paint.Style.FILL
                    shadowPaint.maskFilter =
                        BlurMaskFilter(bl, BlurMaskFilter.Blur.NORMAL)
                    // Bottom-right: dark shadow.
                    shadowPaint.color = darkCol
                    shadowPaint.alpha = if (pass == 0) 235 else 180
                    canvas.drawRoundRect(
                        RectF(rect.left + o, rect.top + o, rect.right + o, rect.bottom + o),
                        r, r, shadowPaint
                    )
                    // Top-left: soft light.
                    shadowPaint.color = lightCol
                    shadowPaint.alpha = if (pass == 0) 175 else 120
                    canvas.drawRoundRect(
                        RectF(rect.left - o, rect.top - o, rect.right - o, rect.bottom - o),
                        r, r, shadowPaint
                    )
                }
                shadowPaint.maskFilter = null
            }
            if (cachedBounds != b) {
                cachedBounds = Rect(b)
                // v1.78 v34 face sampled from his circled search
                // button: lighter top (54,57,64) to darker
                // bottom (32,33,38), pink 158,52,82 -> #84223C.
                cachedShader = LinearGradient(
                    rect.left, rect.top, rect.right, rect.bottom,
                    when {
                        white -> intArrayOf(0xFFFFFFFF.toInt(), 0xFFF2F2F2.toInt(), 0xFFD9D9D9.toInt())
                        black -> intArrayOf(0xFF050505.toInt(), 0xFF000000.toInt(), 0xFF000000.toInt())
                        pink -> intArrayOf(0xFF9E3452.toInt(), 0xFF84223C.toInt(), 0xFF84223C.toInt())
                        darker -> intArrayOf(0xFF2B2D32.toInt(), 0xFF1E1F23.toInt(), 0xFF141518.toInt())
                        else -> intArrayOf(0xFF363940.toInt(), 0xFF2A2B30.toInt(), 0xFF202126.toInt())
                    },
                    floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP
                )
                // Edge bevel only at the rim: v1.73 v28 light
                // top-left fading to dark bottom-right, matching
                // the outer pair; pressed flips it (dark
                // top-left, light bottom-right) like the inset
                // shadows. Nothing inside the rim at rest — no
                // lines/arcs inside any circle.
                val rimCols = when {
                    white -> intArrayOf(0xFFFFFFFF.toInt(), 0xFFC9CCD0.toInt(), 0xFF9AA0A6.toInt())
                    black -> intArrayOf(0xFFA04A64.toInt(), 0xFF6B2A3F.toInt(), 0xFF2A1219.toInt())
                    pink -> intArrayOf(0xFFC46E8A.toInt(), 0xFFB25A76.toInt(), 0xFF9A4A64.toInt())
                    else -> intArrayOf(0xFF767A83.toInt(), 0xFF686B72.toInt(), 0xFF585B62.toInt())
                }
                cachedRimShader = LinearGradient(
                    rect.left, rect.top, rect.right, rect.bottom,
                    rimCols, floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP
                )
                cachedRimPressedShader = LinearGradient(
                    rect.left, rect.top, rect.right, rect.bottom,
                    intArrayOf(rimCols[2], rimCols[1], rimCols[0]),
                    floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP
                )
            }
            fillPaint.shader = cachedShader
            canvas.drawRoundRect(rect, r, r, fillPaint)
            if (pressedState && faceDia > 0f) {
                // v1.73 v28 pressed inset (CSS :active inset
                // 4px 4px 8px dark, inset -4px -4px 8px light):
                // blurred stroke outlines shifted inside the
                // clipped face — dark band inside top-left,
                // light band inside bottom-right. The circle/
                // pill reads pushed into the surface.
                canvas.save()
                val clip = Path().apply { addRoundRect(rect, r, r, Path.Direction.CW) }
                canvas.clipPath(clip)
                val o = faceDia * 0.045f
                shadowPaint.style = Paint.Style.STROKE
                shadowPaint.strokeWidth = faceDia * 0.18f
                shadowPaint.maskFilter = BlurMaskFilter(
                    max(faceDia * 0.07f, 1f), BlurMaskFilter.Blur.NORMAL
                )
                shadowPaint.color = darkCol
                shadowPaint.alpha = 235
                canvas.drawRoundRect(
                    RectF(rect.left + o, rect.top + o, rect.right + o, rect.bottom + o),
                    r, r, shadowPaint
                )
                shadowPaint.color = lightCol
                shadowPaint.alpha = 200
                canvas.drawRoundRect(
                    RectF(rect.left - o, rect.top - o, rect.right - o, rect.bottom - o),
                    r, r, shadowPaint
                )
                shadowPaint.maskFilter = null
                shadowPaint.style = Paint.Style.FILL
                canvas.restore()
            }
            edgePaint.shader = if (pressedState) cachedRimPressedShader else cachedRimShader
            val inset = edgePaint.strokeWidth / 2f
            canvas.drawRoundRect(
                RectF(rect.left + inset, rect.top + inset, rect.right - inset, rect.bottom - inset),
                max(r - inset, 0f), max(r - inset, 0f), edgePaint
            )
            // v1.64 v16 kept: NO lines/arcs inside any circle or
            // pill ("I don't want lines on my circles"). The
            // neumorphic effect is around the face only; inside
            // the rim is just the icon/text itself.
        }
        override fun getOutline(outline: Outline) {
            val f = faceRect(bounds)
            val fr = Rect(
                f.left.toInt(), f.top.toInt(), f.right.toInt(), f.bottom.toInt()
            )
            if (radiusDp == -1) outline.setOval(fr)
            else outline.setRoundRect(fr, minOf(fr.width(), fr.height()) / 2f)
        }
        override fun setAlpha(alpha: Int) { fillPaint.alpha = alpha; invalidateSelf() }
        override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) {
            fillPaint.colorFilter = colorFilter; invalidateSelf()
        }
        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.OPAQUE
    }

    /** v1.58: bold halo on EVERY charcoal button/icon (his
     *  correction — v1.57 only had it on top + dock). Call sites
     *  enlarge the box / padding by the 15%-of-face reserve and
     *  pull margins back, so faces keep their exact size/place
     *  and the halo draws in the reserved space, unclipped.
     *  Halo views need a software layer (BlurMaskFilter). */
    private fun charcoalButton(
        radiusDp: Int = -2, pink: Boolean = false, halo: Boolean = true,
        white: Boolean = false, edgeShadow: Boolean = false, black: Boolean = false
    ): Drawable = CharcoalDrawable(
        resources.displayMetrics.density, radiusDp, pink, halo = halo,
        white = white, edgeShadow = edgeShadow, black = black,
        rimColor = if (white) 0xFFB8BCC0.toInt()
            else if (pink) 0xFF9A7E88.toInt() else 0xFF7D8189.toInt()
    )

    /** Top-right Search/Settings circle with the v9 bold halo.
     *  Box is 62dp for a 48dp face (7dp reserve each side);
     *  call-site negative margins keep the layout footprint 48dp. */
    private fun boldHaloCircle(): Drawable = charcoalButton(-1, halo = true)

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
        private val circleSheen: Boolean = false,
        private val blurRadiusDp: Float = BLUR_RADIUS_DP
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
        // v1.48: cached per-bounds objects (draw() allocated a Path +
        // gradients every frame for every glass surface).
        private var cachedBounds: Rect? = null
        private var cachedPath: Path? = null
        private var cachedFillShader: LinearGradient? = null
        private var cachedFallbackShader: LinearGradient? = null
        private var cachedCircleSheen: RadialGradient? = null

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
            val pad = (blurRadiusDp * density).toInt()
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
            val blurPx = blurRadiusDp * density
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
            // v1.53: dock tabs shrink to width 0 while collapsing;
            // never build gradients/paths for empty bounds.
            if (b.width() <= 0 || b.height() <= 0) return
            val r = radius(b)
            val rect = RectF(
                b.left.toFloat(), b.top.toFloat(), b.right.toFloat(), b.bottom.toFloat()
            )
            val blurred = drawBlurredBackdrop(canvas, b, r)
            if (cachedBounds != b) {
                cachedBounds = Rect(b)
                cachedPath = Path().apply { addRoundRect(rect, r, r, Path.Direction.CW) }
                cachedFillShader = gradientFor(colors, b)
                cachedFallbackShader = gradientFor(fallbackColors, b)
                cachedCircleSheen = null
            }
            // Translucent tint over blurred backdrop; near-opaque frosted
            // fallback when blur is unavailable (API < 31 / capture fail).
            fillPaint.shader = if (blurred || backdrop == null) cachedFillShader else cachedFallbackShader
            val clip = cachedPath!!
            canvas.save()
            canvas.clipPath(clip)
            canvas.drawRect(rect, fillPaint)
            // No sheen band on circles (radiusDp -1): it read as an
            // inner faceted ring inside dock/heart/detail circles.
            // Dock discs instead get a soft radial top highlight
            // (v1.26) so the filled glass has volume without a ring.
            // v1.63 v15: no sheen band on wide glass surfaces —
            // clean rim only, no line/band across panels/cards.
            if (radiusDp == -1 && circleSheen) {
                if (cachedCircleSheen == null) {
                    cachedCircleSheen = RadialGradient(
                        rect.centerX() - b.width() * 0.16f,
                        rect.top + b.height() * 0.20f,
                        max(b.width() * 0.62f, 1f),
                        intArrayOf(0x4DFFFFFF, 0x14FFFFFF, 0x00FFFFFF),
                        floatArrayOf(0f, 0.55f, 1f),
                        Shader.TileMode.CLAMP
                    )
                }
                circleSheenPaint.shader = cachedCircleSheen
                canvas.drawRect(rect, circleSheenPaint)
            }
            canvas.restore()
            val inset = edgePaint.strokeWidth / 2f
            canvas.drawRoundRect(
                RectF(rect.left + inset, rect.top + inset, rect.right - inset, rect.bottom - inset),
                max(r - inset, 0f), max(r - inset, 0f), edgePaint
            )
            // v1.61 v13: neumorphic edge on EVERY liquid-glass
            // surface (Latest panel, detail card, Settings hero/
            // Developer/grouped cards, Requests cards, search
            // field, request/update/progress dialog cards) —
            // v1.60 left these flat ("not on all icons").
            drawNeumorphicEdge(canvas, rect, r, density)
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
            includeFontPadding = false
            if (bold) setTypeface(typeface, Typeface.BOLD)
        }

    private fun pillButton(text: String, filled: Boolean, onClick: () -> Unit): Button =
        Button(this).apply {
            this.text = text
            isAllCaps = false
            textSize = 14f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.WHITE)
            background = charcoalButton(-2, pink = filled)
            // +6dp padding = halo reserve; face size unchanged.
            setPadding(dp(22), dp(16), dp(22), dp(16))
            minHeight = 0; minimumHeight = 0
            stateListAnimator = null
            elevation = 0f
            setLayerType(View.LAYER_TYPE_SOFTWARE, null)
            setOnClickListener { onClick() }
        }

    /** Pill button with a drawn icon beside its label (Share/Delete/Import). */
    private fun iconPillButton(kind: IconKind, text: String, filled: Boolean, onClick: () -> Unit): View =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = charcoalButton(-2, pink = filled)
            setPadding(dp(22), dp(16), dp(22), dp(16))
            setLayerType(View.LAYER_TYPE_SOFTWARE, null)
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
    ): Drawable = charcoalButton(-1)

    private fun glassCircleButton(
        kind: IconKind, sizeDp: Int, description: String,
        backdropImage: ImageView? = null, onClick: () -> Unit
    ): View = FrameLayout(this).apply {
        background = frostedGlassCircle(
            backdropRoot = backdropImage?.let { img -> { img } },
            backdrop = backdropImage?.let { img -> { c: Canvas -> img.draw(c) } }
        )
        elevation = 0f
        setLayerType(View.LAYER_TYPE_SOFTWARE, null)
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

    private fun badgePill(text: String, filled: Boolean = true, black: Boolean = false): TextView =
        label(text, 11f, Color.WHITE, bold = true).apply {
            // v1.61 v13: badges neumorphic too (Featured/LIVE/4K).
            background = if (black) rounded(Color.BLACK, 999, ACCENT)
                else charcoalButton(-2, pink = filled)
            elevation = 0f
            setLayerType(View.LAYER_TYPE_SOFTWARE, null)
            setPadding(dp(13), dp(8), dp(13), dp(8))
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
            setLayerType(View.LAYER_TYPE_SOFTWARE, null)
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
        heart.layoutParams = FrameLayout.LayoutParams(dp((sizeDp * 1.3f).toInt()), dp((sizeDp * 1.3f).toInt()))
        registerBlurView(heart)
        return heart
    }

    private fun toast(msg: String) {
        runOnUiThread { Toast.makeText(this, msg, Toast.LENGTH_LONG).show() }
    }

    // ---------- in-app updates (v1.32) ----------

    private fun installedVersionCode(): Long = try {
        val info = packageManager.getPackageInfo(packageName, 0)
        if (Build.VERSION.SDK_INT >= 28) info.longVersionCode
        else @Suppress("DEPRECATION") info.versionCode.toLong()
    } catch (e: Exception) {
        0L
    }

    private fun installedVersionName(): String = try {
        packageManager.getPackageInfo(packageName, 0).versionName ?: "1.36"
    } catch (e: Exception) {
        "1.32"
    }

    /** Anonymous install/active ping (v1.74): random UUID kept in
     *  app-private prefs + app version only. No ANDROID_ID, name,
     *  location, or personal data. Once per process launch, off the
     *  UI thread, failures silent so startup is never blocked. */
    private fun pingAppStats() {
        try {
            val prefs = getSharedPreferences("nviime_walls_stats", Context.MODE_PRIVATE)
            var installId = prefs.getString("install_id", null)
            if (installId.isNullOrBlank()) {
                installId = UUID.randomUUID().toString()
                prefs.edit().putString("install_id", installId).apply()
            }
            val id = installId
            val name = installedVersionName()
            val code = installedVersionCode()
            Thread {
                try { Backend.pingApp(id, name, code) } catch (e: Exception) {}
            }.start()
        } catch (e: Exception) {
            // Stats are best-effort; never block startup.
        }
    }

    /**
     * Fetches /api/version; if a newer build is published, shows the
     * liquid-glass update dialog. Auto-checks run once per session and
     * fail silently offline; manual checks (Settings) always report back.
     */
    private fun checkForUpdates(manual: Boolean) {
        if (updateDialogShowing || updateDownloading) return
        if (!manual && updateCheckedThisSession) return
        updateCheckedThisSession = true
        if (manual) toast("Checking for updates…")
        Thread {
            try {
                val latest = Backend.fetchVersion()
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    when {
                        latest.versionCode > installedVersionCode() &&
                            latest.apkUrl.isNotBlank() -> showUpdateDialog(latest)
                        manual -> toast(
                            "You're up to date · Nviime Walls v${installedVersionName()}"
                        )
                    }
                }
            } catch (e: Exception) {
                // Offline / backend unreachable: silent unless user asked.
                if (manual) toast("Couldn't check for updates — try again later")
            }
        }.start()
    }

    private fun showUpdateDialog(latest: Backend.AppVersion) {
        if (updateDialogShowing || isFinishing || isDestroyed) return
        updateDialogShowing = true
        val shown = latest.publicVersion.ifBlank { "v${latest.versionName}" }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = LiquidGlassDrawable(
                resources.displayMetrics.density, 28,
                intArrayOf(0xE62A2C2F.toInt(), 0xE01E2022.toInt(), 0xE017181A.toInt()),
                0x73FFFFFF.toInt(), sheenAlpha = 0x33
            )
            setPadding(dp(24), dp(26), dp(24), dp(20))
        }
        // Emblem with a gentle bounce/pulse while the dialog is up.
        val emblem = emblemView(76)
        card.addView(emblem, LinearLayout.LayoutParams(dp(76), dp(76)))
        card.addView(label("Update available", 22f, Color.WHITE, bold = true).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(14), 0, 0)
        })
        card.addView(label("Nviime Walls $shown is ready", 15f, CYAN, bold = true).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(6), 0, 0)
        })
        if (latest.notes.isNotBlank()) {
            card.addView(label(latest.notes, 14.5f, MUTED).apply {
                gravity = Gravity.CENTER
                setPadding(0, dp(10), 0, 0)
            })
        }
        card.addView(
            label("You have v${installedVersionName()}", 13f, MUTED).apply {
                gravity = Gravity.CENTER
                setPadding(0, dp(10), 0, 0)
            }
        )
        // Shimmer sweep overlay, clipped to the glass card's corners.
        val shimmer = View(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(0x00FFFFFF, 0x2EFFFFFF, 0x00FFFFFF)
            )
            isClickable = false
            isFocusable = false
        }
        val root = FrameLayout(this).apply {
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, dp(28).toFloat())
                }
            }
            addView(card, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ))
            addView(shimmer, FrameLayout.LayoutParams(
                dp(130), ViewGroup.LayoutParams.MATCH_PARENT
            ))
        }
        val dialog = AlertDialog.Builder(this).setView(root).create()
        val buttons = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            clipChildren = false; clipToPadding = false
            setPadding(0, dp(14), 0, 0)
        }
        buttons.addView(pillButton("Later", filled = false) {
            dialog.dismiss()
        }, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { marginEnd = dp(0); topMargin = dp(-6); bottomMargin = dp(-6) })
        val updateBtn = pillButton("Update", filled = true) {
            dialog.dismiss()
            downloadAndInstallUpdate(latest)
        }
        buttons.addView(updateBtn)
        card.addView(buttons)

        var animating = true
        dialog.setOnDismissListener {
            animating = false
            updateDialogShowing = false
            root.animate().cancel()
            emblem.animate().cancel()
            updateBtn.animate().cancel()
            shimmer.animate().cancel()
        }
        try {
            dialog.show()
            dialog.window?.setBackgroundDrawable(
                android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
            )
            // Entrance: slide up + fade + scale in, smooth decelerate.
            root.alpha = 0f
            root.translationY = dp(56).toFloat()
            root.scaleX = 0.92f
            root.scaleY = 0.92f
            root.animate()
                .alpha(1f).translationY(0f).scaleX(1f).scaleY(1f)
                .setDuration(420)
                .setInterpolator(DecelerateInterpolator(1.6f))
                .start()
            // Emblem gentle bounce/pulse loop.
            fun emblemPulse(up: Boolean) {
                if (!animating) return
                emblem.animate()
                    .translationY(if (up) -dp(7).toFloat() else 0f)
                    .scaleX(if (up) 1.05f else 1f)
                    .scaleY(if (up) 1.05f else 1f)
                    .setDuration(750)
                    .setInterpolator(android.view.animation.AccelerateDecelerateInterpolator())
                    .withEndAction { emblemPulse(!up) }
                    .start()
            }
            emblemPulse(true)
            // Update button subtle pulse loop.
            fun buttonPulse(big: Boolean) {
                if (!animating) return
                updateBtn.animate()
                    .scaleX(if (big) 1.045f else 1f)
                    .scaleY(if (big) 1.045f else 1f)
                    .setDuration(800)
                    .setInterpolator(android.view.animation.AccelerateDecelerateInterpolator())
                    .withEndAction { buttonPulse(!big) }
                    .start()
            }
            buttonPulse(true)
            // Sparkle/shimmer sweep across the glass, repeating with a pause.
            root.post {
                fun sweep() {
                    if (!animating || root.width == 0) return
                    shimmer.translationX = -dp(150).toFloat()
                    shimmer.alpha = 1f
                    shimmer.animate()
                        .translationX(root.width.toFloat())
                        .setDuration(1400)
                        .setStartDelay(500)
                        .setInterpolator(DecelerateInterpolator(1.2f))
                        .withEndAction {
                            if (animating) root.postDelayed({ sweep() }, 1600)
                        }
                        .start()
                }
                sweep()
            }
        } catch (e: Exception) {
            animating = false
            updateDialogShowing = false
        }
    }

    /** Downloads the release APK from the backend proxy
     *  (/api/update.apk; redirects still followed for safety) with a
     *  progress dialog, retries once on failure, then hands it to the
     *  system installer. Failure toast carries the real reason. */
    private fun downloadAndInstallUpdate(latest: Backend.AppVersion) {
        if (updateDownloading) return
        updateDownloading = true
        val progress = ProgressBar(
            this, null, android.R.attr.progressBarStyleHorizontal
        ).apply {
            max = 100
            isIndeterminate = true
        }
        val status = label("Downloading update…", 14.5f, MUTED)
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = LiquidGlassDrawable(
                resources.displayMetrics.density, 28,
                intArrayOf(0xE62A2C2F.toInt(), 0xE01E2022.toInt(), 0xE017181A.toInt()),
                0x73FFFFFF.toInt(), sheenAlpha = 0x33
            )
            setPadding(dp(24), dp(24), dp(24), dp(20))
            addView(label("Updating Nviime Walls", 20f, Color.WHITE, bold = true))
            addView(status.apply { setPadding(0, dp(8), 0, dp(14)) })
            addView(progress, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ))
        }
        val dialog = AlertDialog.Builder(this).setView(card)
            .setCancelable(false).create()
        try {
            dialog.show()
            dialog.window?.setBackgroundDrawable(
                android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
            )
        } catch (e: Exception) {
            // Progress dialog is cosmetic; download still proceeds.
        }
        Thread {
            val dir = File(cacheDir, "updates").apply { mkdirs() }
            val name = "NviimeWalls-${latest.publicVersion.ifBlank { "update" }}.apk"
                .replace(Regex("[^A-Za-z0-9._-]"), "_")
            val dest = File(dir, name)

            fun downloadOnce() {
                var expectedBytes = -1L
                var current = latest.apkUrl
                var redirects = 0
                while (true) {
                    val conn = (URL(current).openConnection() as HttpURLConnection).apply {
                        instanceFollowRedirects = false
                        connectTimeout = 15000
                        readTimeout = 120000
                        setRequestProperty("User-Agent", "NviimeWalls/${installedVersionName()} (Android)")
                    }
                    val code = conn.responseCode
                    if (code in 300..399) {
                        val location = conn.getHeaderField("Location")
                        conn.disconnect()
                        if (location.isNullOrBlank() || ++redirects > 8) {
                            throw IllegalStateException("Download redirect failed")
                        }
                        current = URL(URL(current), location).toString()
                        continue
                    }
                    if (code !in 200..299) {
                        conn.disconnect()
                        throw IllegalStateException("Download failed: HTTP $code")
                    }
                    val total = conn.contentLengthLong
                    expectedBytes = total
                    conn.inputStream.use { input ->
                        dest.outputStream().use { out ->
                            val buf = ByteArray(64 * 1024)
                            var done = 0L
                            var lastPct = -1
                            while (true) {
                                val n = input.read(buf)
                                if (n < 0) break
                                out.write(buf, 0, n)
                                done += n
                                if (total > 0) {
                                    val pct = (done * 100 / total).toInt()
                                    if (pct != lastPct) {
                                        lastPct = pct
                                        runOnUiThread {
                                            progress.isIndeterminate = false
                                            progress.progress = pct
                                            status.text = "Downloading update… $pct%"
                                        }
                                    }
                                }
                            }
                        }
                    }
                    conn.disconnect()
                    break
                }
                if (!dest.isFile || dest.length() == 0L) {
                    throw IllegalStateException("Downloaded file is empty")
                }
                if (expectedBytes > 0 && dest.length() != expectedBytes) {
                    throw IllegalStateException(
                        "Download incomplete (${dest.length()}/$expectedBytes bytes)"
                    )
                }
                // APKs are ZIPs: refuse anything that isn't (e.g. an
                // HTML/JSON error page saved as .apk).
                val magic = ByteArray(2)
                val magicLen = dest.inputStream().use { it.read(magic) }
                if (magicLen < 2 || magic[0] != 'P'.code.toByte() ||
                    magic[1] != 'K'.code.toByte()
                ) {
                    throw IllegalStateException("Downloaded file is not an APK")
                }
            }

            var lastError: Exception? = null
            for (attempt in 1..2) {
                try {
                    if (attempt > 1) {
                        runOnUiThread {
                            progress.isIndeterminate = true
                            status.text = "Retrying download…"
                        }
                        Thread.sleep(1200)
                    }
                    downloadOnce()
                    lastError = null
                    break
                } catch (e: Exception) {
                    lastError = e
                }
            }
            val error = lastError
            runOnUiThread {
                try { dialog.dismiss() } catch (e: Exception) {}
                updateDownloading = false
                if (error == null) {
                    installUpdateApk(dest)
                } else {
                    val reason = (error.message ?: error.javaClass.simpleName)
                        .take(90)
                    toast("Update download failed: $reason")
                }
            }
        }.start()
    }

    private fun installUpdateApk(apk: File) {
        // Android 8+: per-app "install unknown apps" grant. If missing,
        // send the user to that settings screen; the downloaded APK stays
        // in cache and tapping Update again after granting installs it.
        if (Build.VERSION.SDK_INT >= 26 && !packageManager.canRequestPackageInstalls()) {
            toast("Allow Nviime Walls to install updates, then tap Update again")
            try {
                startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:$packageName")
                    )
                )
            } catch (e: Exception) {
                try {
                    startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES))
                } catch (e2: Exception) {
                    toast("Open Settings → Apps → Nviime Walls → Install unknown apps")
                }
            }
            return
        }
        try {
            val uri = Uri.parse(
                "content://com.nviime.walls.files/updates/${Uri.encode(apk.name)}"
            )
            startActivity(Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            })
        } catch (e: Exception) {
            toast("Couldn't open the installer — download it from GitHub instead")
            openUrl("https://github.com/Nviime/nviime-walls/releases")
        }
    }

    // ---------- gallery ----------

    private fun buildGallery() {
        applyEdgeToEdge(immersive = false)
        stopPreviewPlayer()
        blurViews.clear()
        val screen = FrameLayout(this).apply {
            background = gradient(
                GradientDrawable.Orientation.TOP_BOTTOM,
                // v1.62 v14: dark background like his 1-wave photo
                // (#1C1D1F family); pink #84223C accents only.
                intArrayOf(0xFF232428.toInt(), 0xFF1C1D1F.toInt(), 0xFF141517.toInt())
            )
        }
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        // Settings (v1.46, Nviime circled the whole home header with
        // an X): no logo/name, headline, online line, tabs, search or
        // category chips there — Settings gets its own top row with
        // back + title at the left and the emblem at the right.
        if (!settingsOpen) {
        content.addView(buildHeader())

        // Reference tab row: All / Trending / Popular + circular search.
        val tabBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            // v1.66 v19: top padding trimmed — tab boxes now
            // carry their full shadow reserve (no negative
            // margins), so faces sit where they did.
            setPadding(dp(14), dp(12), dp(14), 0)
            clipChildren = false; clipToPadding = false
        }
        tabsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false; clipToPadding = false
        }
        tabBar.addView(tabsRow, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        // Search lives top-right in header (v1.49); no duplicate here.
        content.addView(tabBar)
        renderTabs()

        // Collapsible search field (toggled by the circular search button).
        val searchRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false; clipToPadding = false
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
            background = liquidGlass(25)
            setPadding(dp(58), dp(12), dp(18), dp(12))
            setText(searchQuery)
            setSelection(text.length)
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {
                    searchQuery = s?.toString() ?: ""
                    if (searchQuery.isNotBlank()) { settingsOpen = false; requestsOpen = false }
                    updateNavSelection()
                    // v1.48: debounce — was a full grid rebuild per keystroke.
                    uiHandler.removeCallbacksAndMessages(SEARCH_TOKEN)
                    uiHandler.postDelayed({ renderContent() }, SEARCH_TOKEN, 250)
                }
                override fun afterTextChanged(s: Editable?) {}
            })
        }
        searchField = search
        val searchWrap = FrameLayout(this)
        searchWrap.addView(search, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))
        // v1.61 v13: search icon in its own neumorphic circle.
        val searchIconCircle = FrameLayout(this).apply {
            background = charcoalButton(-1)
            elevation = 0f
            setLayerType(View.LAYER_TYPE_SOFTWARE, null)
            addView(
                IconView(this@MainActivity, IconKind.SEARCH, Color.WHITE),
                FrameLayout.LayoutParams(dp(17), dp(17), Gravity.CENTER)
            )
        }
        searchWrap.addView(
            searchIconCircle,
            FrameLayout.LayoutParams(dp(44), dp(44), Gravity.CENTER_VERTICAL or Gravity.START).apply {
                marginStart = dp(3)
            }
        )
        searchRow.addView(searchWrap, LinearLayout.LayoutParams(0, dp(50), 1f))
        content.addView(searchRow)

        // v1.68 v21: Quality filter row — HD / 4K / 8K Ultra HD
        // only, stretched to fill the row with real gaps.
        // AMOLED lives in the section chips below (one AMOLED).
        qualityRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(15), dp(5), dp(15), 0)
            clipChildren = false; clipToPadding = false
        }
        content.addView(qualityRow, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        renderQuality()

        // Category chips (sections stay reachable).
        val chipsScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            // v1.66 v19: side padding trimmed by the chip
            // reserve so the first chip face aligns at 20dp;
            // top padding leaves a clear row gap under the
            // tabs with both shadows fully drawn.
            setPadding(dp(15), dp(5), dp(15), 0)
            clipToPadding = false
            clipChildren = false
        }
        chipsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            clipChildren = false; clipToPadding = false
        }
        chipsScroll.addView(chipsRow)
        content.addView(chipsScroll)
        renderChips()
        } else {
            tabsRow = null
            chipsRow = null
            qualityRow = null
            searchRowRef = null
            searchField = null
            statusText = null
            statusDot = null
            statusProgress = null
        }

        gridBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false; clipToPadding = false
            setPadding(0, dp(8), 0, dp(150))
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
        lastScrollY = 0; scrollAccum = 0
        scroll.setOnTouchListener { _, ev ->
            // Only user scrolls shrink the dock (not programmatic
            // smoothScrollTo from tab taps); fling grace after lift.
            if (ev.actionMasked == android.view.MotionEvent.ACTION_MOVE ||
                ev.actionMasked == android.view.MotionEvent.ACTION_UP ||
                ev.actionMasked == android.view.MotionEvent.ACTION_CANCEL
            ) userTouchScrollUntil = System.currentTimeMillis() + 700
            false
        }
        scroll.setOnScrollChangeListener { _, _, scrollY, _, _ ->
            // v1.48: dock backdrop re-capture throttled (was every
            // scroll frame); lazy thumb/section/masonry checks here.
            val now = System.currentTimeMillis()
            if (now - lastDockBlurMs >= 40) {
                lastDockBlurMs = now
                navDock?.invalidate()
                requestFab?.invalidate()
            }
            val dy = scrollY - lastScrollY
            lastScrollY = scrollY
            if (scrollY <= dp(24)) {
                scrollAccum = 0
                if (dockCollapsed) setDockCollapsed(false)
            } else if (now <= userTouchScrollUntil && dy != 0) {
                if ((dy > 0) != (scrollAccum > 0)) scrollAccum = 0
                scrollAccum += dy
                if (!dockCollapsed && scrollAccum > dp(56)) {
                    scrollAccum = 0; setDockCollapsed(true)
                } else if (dockCollapsed && scrollAccum < -dp(36)) {
                    scrollAccum = 0; setDockCollapsed(false)
                }
            }
            checkPendingThumbs()
        }
        screen.addView(scroll, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))
        screen.addView(buildBottomNav(), FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM
        ))
        if (!settingsOpen) {
            // v1.50: moved well left per his red lines (was edge-
            // clipped at 18dp inset) — 42dp from the right edge,
            // whole pill + text fully on screen.
            // Box 68dp for a 52dp face (halo reserve).
            // v1.66 preview v19 (his words: "move request button
            // up not on top of the dock"): bottom margin raised
            // 88 -> 112dp so the face clears the dock top with a
            // clear visible gap.
            screen.addView(buildRequestFab(scroll), FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(68),
                Gravity.BOTTOM or Gravity.END
            ).apply {
                marginEnd = dp(34); rightMargin = dp(34)
                bottomMargin = dp(112)
            })
        } else {
            requestFab = null
        }
        setContentView(screen)
        updateStatus()
        updateNavSelection()
        renderContent()
    }


    /** Floating Request pill: v1.50 100% liquid glass — real
     *  backdrop blur of the scrolling cards behind it (API 31+
     *  RenderEffect, same mechanism as detail glass), translucent
     *  pink #84223C tint 55/48/42%, bright 65%-white rim, top
     *  sheen; near-opaque pink frosted fallback below API 31.
     *  Sits above the dock, inset well left of the screen edge. */
    private fun buildRequestFab(scroll: ScrollView): View =
        label("+  Request", 16f, Color.WHITE, bold = true).apply {
            gravity = Gravity.CENTER
            background = charcoalButton(-2, pink = true)
            setPadding(dp(30), dp(12), dp(30), dp(12))
            elevation = 0f
            setLayerType(View.LAYER_TYPE_SOFTWARE, null)
            isClickable = true; isFocusable = true
            contentDescription = "Request a wallpaper"
            setOnClickListener { showRequestDialog() }
            requestFab = this
            registerBlurView(this)
        }

    private fun showRequestDialog() {
        if (isFinishing || isDestroyed) return
        var selectedCategory = "Anime"
        var selectedStyle = ""
        val pink = 0xFFF2A7C3.toInt()
        // v1.50: dialog 100% liquid glass, rounded corners —
        // translucent teal tint + bright rim + sheen over the
        // window's real blur-behind (API 31+), frosted fallback.
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = LiquidGlassDrawable(
                resources.displayMetrics.density, 28,
                intArrayOf(0xB326282B.toInt(), 0xA61E2022.toInt(), 0x9917181A.toInt()),
                0x8CFFFFFF.toInt(), sheenAlpha = 0x33, edgeWidthDp = 1.25f,
                fallbackColors = intArrayOf(
                    0xFF26282B.toInt(), 0xFF1E2022.toInt(), 0xFF17181A.toInt()
                )
            )
            setPadding(dp(22), dp(22), dp(22), dp(22))
            clipChildren = false; clipToPadding = false
        }
        clipRounded(card, 28)
        val scroll = ScrollView(this).apply {
            addView(card)
            background = null
        }
        clipRounded(scroll, 28)
        card.addView(label("Request a Wallpaper", 24f, Color.WHITE, bold = true))
        card.addView(label("Tell us what you'd like to see.", 14.5f, MUTED).apply {
            setPadding(0, dp(6), 0, dp(16))
        })
        fun chipRow(options: List<String>, initial: String, onPick: (String) -> Unit): View {
            val chips = ArrayList<TextView>()
            fun paint() {
                for (c in chips) {
                    val sel = c.text.toString() == initial || (c.tag == true)
                    // tag holds selection; initial handled below
                }
            }
            val outer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            var row: LinearLayout? = null
            options.forEachIndexed { i, opt ->
                if (i % 4 == 0) {
                    row = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        if (i > 0) setPadding(0, dp(8), 0, 0)
                    }
                    outer.addView(row)
                }
                val chip = label(opt, 13.5f, Color.WHITE, bold = true).apply {
                    gravity = Gravity.CENTER
                    setPadding(dp(18), dp(13), dp(18), dp(13))
                    setLayerType(View.LAYER_TYPE_SOFTWARE, null)
                    isClickable = true; isFocusable = true
                    tag = (opt == initial)
                }
                chips.add(chip)
                fun repaint() {
                    for (c in chips) {
                        val sel = c.tag == true
                        c.background = charcoalButton(-2, pink = sel)
                        c.elevation = 0f
                    }
                }
                chip.setOnClickListener {
                    val was = chip.tag == true
                    for (c in chips) c.tag = false
                    chip.tag = if (initial.isEmpty()) !was else true
                    repaint()
                    onPick(if (chip.tag == true) opt else "")
                }
                repaint()
                row!!.addView(chip, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    // Halo reserve pulled back: face gaps/edges as before.
                    marginStart = if (i % 4 != 0) dp(-2) else dp(-5)
                    topMargin = dp(-5); bottomMargin = dp(-5)
                })
            }
            return outer
        }
        card.addView(label("Category", 15f, pink, bold = true).apply { setPadding(0, 0, 0, dp(8)) })
        card.addView(chipRow(listOf("Anime","Cars","Nature","Blossom","Cute","Space","Live","AMOLED","Depth","Other"),
            selectedCategory) { if (it.isNotEmpty()) selectedCategory = it })
        card.addView(label("Describe it", 15f, pink, bold = true).apply {
            setPadding(0, dp(18), 0, dp(8))
        })
        val desc = EditText(this).apply {
            hint = "Ronin under a pink moon, cherry blossoms, dark…"
            setHintTextColor(MUTED); setTextColor(TEXT); textSize = 15.5f
            gravity = Gravity.TOP or Gravity.START
            minLines = 3; maxLines = 5
            background = charcoalButton(20)
            elevation = 0f
            setLayerType(View.LAYER_TYPE_SOFTWARE, null)
            setPadding(dp(21), dp(19), dp(21), dp(19))
        }
        card.addView(desc, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        card.addView(label("Style (optional)", 15f, pink, bold = true).apply {
            setPadding(0, dp(18), 0, dp(8))
        })
        card.addView(chipRow(listOf("Dark","Pink moon","Sunrise"), "") { selectedStyle = it })
        // v1.50: Send smaller, pink #84223C liquid glass.
        val send = label("Send Request", 15f, Color.WHITE, bold = true).apply {
            gravity = Gravity.CENTER
            background = charcoalButton(-2, pink = true)
            elevation = 0f
            setLayerType(View.LAYER_TYPE_SOFTWARE, null)
            setPadding(dp(32), dp(16), dp(32), dp(16))
            isClickable = true; isFocusable = true
        }
        card.addView(send, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(12); bottomMargin = dp(-6); gravity = Gravity.CENTER_HORIZONTAL })
        card.addView(label("Saved for Nviime to review ✓\nNo account needed", 13f, MUTED).apply {
            gravity = Gravity.CENTER; setPadding(0, dp(12), 0, 0)
        })
        val dialog = AlertDialog.Builder(this).setView(scroll).create()
        send.setOnClickListener {
            val text = desc.text.toString().trim()
            if (text.length < 3) { toast("Describe it a little more"); return@setOnClickListener }
            send.isEnabled = false; send.text = "Sending…"
            Thread {
                try {
                    Backend.sendRequest(selectedCategory, text.take(500), selectedStyle)
                    runOnUiThread {
                        dialog.dismiss()
                        toast("Request saved for Nviime to review ✓")
                    }
                } catch (e: Exception) {
                    runOnUiThread {
                        send.isEnabled = true; send.text = "Send Request"
                        toast("Couldn't send — check connection and try again")
                    }
                }
            }.start()
        }
        dialog.show()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        // Real blur behind the rounded liquid-glass card (API 31+).
        try {
            if (android.os.Build.VERSION.SDK_INT >= 31) {
                dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                dialog.window?.attributes = dialog.window?.attributes?.apply {
                    blurBehindRadius = dp(28)
                }
            }
        } catch (t: Throwable) {}
        dialog.window?.setLayout(
            (resources.displayMetrics.widthPixels * 0.94f).toInt(),
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
    }

    /** Reference top: logo + name, big headline + pill. (Sparkle removed v1.49.) */
    private fun buildHeader(): View {
        val inner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(48), dp(20), 0)
            clipChildren = false; clipToPadding = false
        }
        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false; clipToPadding = false
        }
        val logo = ImageView(this).apply {
            logoEmblemBitmap()?.let { setImageBitmap(it) } ?: setBackgroundColor(ACCENT)
            scaleType = ImageView.ScaleType.CENTER_CROP
            clipRounded(this, 22)
        }
        // Bigger header logo mark (v1.16, Nviime: "Make my app icon
        // logo bigger"), matching the enlarged launcher monogram.
        topRow.addView(logo, LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginEnd = dp(12) })
        topRow.addView(label("Nviime Walls", 21f, Color.WHITE, bold = true),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        // v1.49: circled top-right sparkle (no function) replaced
        // with a working Search button toggling the search field.
        // v1.56: Search first, Settings to its right at the far
        // top-right corner (preview v6).
        val searchBtn = iconCircleButton(
            IconKind.SEARCH, 62, boldHaloCircle(), "Search wallpapers", insetFrac = 0.339f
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
        // v1.57: no elevation (downward-only) — the bold halo is
        // equal on all sides. Negative margins: 62dp box, 48dp face,
        // same footprint/gap as v1.56.
        searchBtn.setLayerType(View.LAYER_TYPE_SOFTWARE, null)
        topRow.addView(searchBtn, LinearLayout.LayoutParams(dp(62), dp(62)).apply {
            marginStart = dp(-7); marginEnd = dp(-4)
            topMargin = dp(-7); bottomMargin = dp(-7)
        })
        // v1.55: Settings moved out of the dock to top-right
        // (his star icon, charcoal circle); v1.56 right of Search.
        val settingsBtn = iconCircleButton(
            IconKind.STAR, 62, boldHaloCircle(), "Settings", insetFrac = 0.306f
        ) { openSettings() }
        settingsBtn.setLayerType(View.LAYER_TYPE_SOFTWARE, null)
        topRow.addView(settingsBtn, LinearLayout.LayoutParams(dp(62), dp(62)).apply {
            marginEnd = dp(-7); topMargin = dp(-7); bottomMargin = dp(-7)
        })
        inner.addView(topRow)

        inner.addView(label("Wallpapers for", 40f, Color.WHITE, bold = true).apply {
            setPadding(0, dp(22), 0, 0)
        })
        val line2 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        line2.addView(label("Your Mood", 40f, Color.WHITE, bold = true))
        line2.addView(label("HD · 4K · 8K", 12.5f, INK, bold = true).apply {
            background = rounded(CYAN, 14)
            setPadding(dp(14), dp(8), dp(14), dp(8))
        }, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { marginStart = dp(12) })
        inner.addView(line2)

        // Small online status line (keeps feed state visible).
        val pill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, 0)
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
                setTextColor(Color.WHITE)
                background = charcoalButton(-2, pink = selected)
                elevation = 0f
                setLayerType(View.LAYER_TYPE_SOFTWARE, null)
                setPadding(dp(8), 0, dp(8), 0)
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    val wasSearching = searchQuery.isNotBlank()
                    searchQuery = ""
                    settingsOpen = false
                    requestsOpen = false
                    appStatsOpen = false
                    selectedCategory = null
                    dockBrowse = tab != "All"
                    homeTab = tab
                    if (wasSearching) buildGallery() else {
                        renderTabs(); renderChips(); updateNavSelection(); renderContent()
                    }
                    scrollRef?.post { scrollRef?.smoothScrollTo(0, 0) }
                }
            }
            // v1.66 preview v19 (his circled screenshot): no
            // negative margins — they pulled the pills together
            // so each pill's neumorphic shadow overlapped the
            // neighbouring pill and clipped unevenly. Box 53dp
            // for a ~41dp face; the 6dp reserve on each side is
            // now real gap, so the shadow is perfect all around
            // every pill and nothing touches.
            row.addView(chip, LinearLayout.LayoutParams(
                0, dp(53), weights[tab] ?: 1f
            ).apply {
                marginEnd = if (tab == "Popular") 0 else dp(2)
            })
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

    private fun renderQuality() {
        val row = qualityRow ?: return
        row.removeAllViews()
        for (labelText in listOf("HD", "4K", "8K Ultra HD")) {
            val selected = qualityFilter == labelText
            val chip = TextView(this).apply {
                text = labelText
                textSize = 14f
                setTypeface(typeface, Typeface.BOLD)
                gravity = Gravity.CENTER
                setTextColor(Color.WHITE)
                background = charcoalButton(-2, pink = selected)
                elevation = 0f
                setLayerType(View.LAYER_TYPE_SOFTWARE, null)
                includeFontPadding = false
                setPadding(dp(22), 0, dp(22), 0)
                isClickable = true; isFocusable = true
                contentDescription = "Quality $labelText"
                setOnClickListener {
                    qualityFilter = if (selected) null else labelText
                    settingsOpen = false; requestsOpen = false
                    renderQuality(); renderTabs(); renderChips()
                    updateNavSelection(); renderContent()
                    scrollRef?.post { scrollRef?.smoothScrollTo(0, 0) }
                }
            }
            // v1.68 v21: three pills fill the row (8K wider),
            // real gaps so neumorphic shadows never overlap.
            row.addView(chip, LinearLayout.LayoutParams(
                0, dp(44), if (labelText == "8K Ultra HD") 1.6f else 1f
            ).apply { marginEnd = if (labelText == "8K Ultra HD") 0 else dp(2) })
        }
    }

    private fun renderChips() {
        renderQuality()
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
                setTextColor(Color.WHITE)
                // v1.68 v21: the one AMOLED — section chip,
                // true-black with pink rim when unselected.
                background = charcoalButton(-2, pink = selected,
                    black = labelText == "AMOLED" && !selected)
                elevation = 0f
                setLayerType(View.LAYER_TYPE_SOFTWARE, null)
                includeFontPadding = false
                setPadding(dp(22), 0, dp(22), 0)
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    val wasSearching = searchQuery.isNotBlank()
                    searchQuery = ""
                    if (wasSearching) buildGallery()
                    openCategory(labelText)
                }
            }
            // v1.66 preview v19: same fix as the tabs — no
            // negative margins. Box 44dp for a ~34dp face; the
            // 5dp reserve on each side is real gap now, so the
            // neumorphic shadow around every chip is full and
            // unclipped, text reads whole.
            row.addView(chip, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(44)
            ).apply {
                marginEnd = dp(2)
            })
        }
    }

    private fun renderContent() {
        val box = gridBox ?: return
        if (previewing) return
        synchronized(pendingThumbs) { pendingThumbs.clear() }
        deferredSections.clear()
        masonryPending = emptyList(); masonryIndex = 0
        masonryLeft = null; masonryRight = null
        box.removeAllViews()
        when {
            appStatsOpen -> buildAppStats(box)
            requestsOpen -> buildRequests(box)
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
                buildMasonry(box, displayItems().filter { qualityMatches(it) }.sortedByDescending { it.added },
                    "No wallpapers yet.")
            }
            homeTab == "Popular" -> {
                box.addView(pageHeader("Popular", "Your favorites and featured first") { goHome(false) })
                val allItems = displayItems().filter { qualityMatches(it) }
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
            setPadding(dp(20), dp(12), dp(20), dp(14))
        }
        val back = iconCircleButton(
            IconKind.BACK, 42, tealGlassCircle(), "Back to sections"
        ) { onBack() }
        back.setLayerType(View.LAYER_TYPE_SOFTWARE, null)
        row.clipChildren = false; row.clipToPadding = false
        row.addView(back, LinearLayout.LayoutParams(dp(55), dp(55)).apply {
            marginStart = dp(-6); topMargin = dp(-6); bottomMargin = dp(-7)
        })
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(label(title, 26f, Color.WHITE, bold = true))
        texts.addView(label(subtitle, 13.5f, MUTED))
        row.addView(texts, LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
        ).apply { marginStart = dp(8) })
        return row
    }

    private fun buildSectionsHome(box: LinearLayout) {
        val all = displayItems().filter { qualityMatches(it) }
        if (all.isEmpty()) {
            box.addView(label(
                if (qualityFilter != null) "No $qualityFilter wallpapers yet — new ones are coming."
                else "No wallpapers yet — upload your first one.", 15f, MUTED).apply {
                gravity = Gravity.CENTER
                setPadding(dp(20), dp(48), dp(20), dp(48))
            })
            return
        }
        // Reference "Latest Collections": header + live count, newest 2-col grid.
        val latestHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(22), dp(20), dp(12))
        }
        latestHeader.addView(label("Latest Collections", 20f, Color.WHITE, bold = true),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        latestCountText = label("${all.size} items", 13.5f, MUTED)
        latestHeader.addView(latestCountText)
        box.addView(latestHeader)
        val latest = all.sortedByDescending { it.added }.take(10)
        // Big rounded liquid-glass container wrapping the grid (photo).
        val panelWrap = FrameLayout(this).apply {
            clipChildren = false; clipToPadding = false
            setPadding(dp(20), 0, dp(20), 0)
        }
        // Radius 42 = card radius 28 + 14 inset (concentric corners);
        // no elevation — its shadow showed as a stray dark band/line
        // beyond the bottom corners (circled 2026-12-28).
        val panel = FrameLayout(this).apply {
            background = liquidGlassPanel(42)
            clipRounded(this, 42)
            elevation = 0f
        }
        val panelContent = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false; clipToPadding = false
            setPadding(dp(14), dp(14), dp(14), dp(14))
        }
        panelContent.addView(buildUniformGrid(latest))
        panel.addView(panelContent, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        panelWrap.addView(panel, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        box.addView(panelWrap)

        // v1.48 perf: first two sections build eagerly; the rest are
        // placeholders (same height, so scroll position is stable)
        // inflated when within two screens of the viewport. Before,
        // home built ~185 cards / ~2000 views in one ScrollView and
        // every card started a full-size download immediately.
        // Rows cap at 16 cards; "See all" opens the full section.
        fun sectionViews(category: String, list: List<WallpaperItem>): List<View> {
            val header = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(20), dp(24), dp(20), dp(12))
                isClickable = true
                isFocusable = true
                setOnClickListener { openCategory(category) }
            }
            val titles = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            titles.addView(label(category, 22f, Color.WHITE, bold = true))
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
            seeAll.addView(label("See all", 14f, ACCENT_LIGHT, bold = true))
            // v1.61 v13: chevron in its own neumorphic circle.
            val seeAllChevron = FrameLayout(this).apply {
                // v1.73 v28: sink with the header row when tapped.
                isDuplicateParentStateEnabled = true
                background = charcoalButton(-1)
                elevation = 0f
                setLayerType(View.LAYER_TYPE_SOFTWARE, null)
                addView(
                    IconView(this@MainActivity, IconKind.CHEVRON_RIGHT, Color.WHITE, strokeUnits = 2.3f),
                    FrameLayout.LayoutParams(dp(14), dp(14), Gravity.CENTER)
                )
            }
            seeAll.clipChildren = false; seeAll.clipToPadding = false
            seeAll.addView(
                seeAllChevron,
                LinearLayout.LayoutParams(dp(34), dp(34)).apply {
                    marginStart = dp(2); topMargin = dp(-4); bottomMargin = dp(-4)
                    marginEnd = dp(-4)
                }
            )
            header.addView(seeAll)

            val rowScroll = HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                clipToPadding = false
                clipChildren = false
                setPadding(dp(20), 0, dp(20), 0)
                setOnScrollChangeListener { _, _, _, _, _ -> checkPendingThumbs() }
            }
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                clipChildren = false; clipToPadding = false
            }
            for (item in list.take(16)) {
                row.addView(
                    buildCard(item, dp(150), dp(260)),
                    LinearLayout.LayoutParams(dp(150), dp(260)).apply { marginEnd = dp(12) }
                )
            }
            rowScroll.addView(row)
            return listOf(header, rowScroll)
        }

        var sectionIndex = 0
        for (category in CATEGORIES) {
            val list = all.filter { it.category == category }
            if (list.isEmpty()) continue
            if (sectionIndex < 2) {
                val views = sectionViews(category, list)
                if (sectionIndex == 0) sectionsAnchor = views[0]
                for (v in views) box.addView(v)
            } else {
                val placeholder = FrameLayout(this)
                box.addView(placeholder, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(338)
                ))
                deferredSections.add(placeholder to {
                    val parent = placeholder.parent as? ViewGroup
                    val idx = parent?.indexOfChild(placeholder) ?: -1
                    if (parent != null && idx >= 0) {
                        parent.removeViewAt(idx)
                        val container = LinearLayout(this).apply {
                            orientation = LinearLayout.VERTICAL
                        }
                        for (v in sectionViews(category, list)) container.addView(v)
                        parent.addView(container, idx, LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        ))
                        checkPendingThumbs(force = true)
                    }
                })
            }
            sectionIndex++
        }
        box.post { checkPendingThumbs(force = true) }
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
            setBackgroundColor(0xFF26282B.toInt())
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
        if (item.isAmoled) badges.addView(badgePill("AMOLED", black = true),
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
        card.addView(heart, FrameLayout.LayoutParams(dp(49), dp(49), Gravity.TOP or Gravity.END).apply {
            topMargin = dp(7); marginEnd = dp(7)
        })
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), 0, dp(18), dp(16))
        }
        texts.addView(label(item.title, 24f, Color.WHITE, bold = true).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        texts.addView(label(metaLine(item) + " · Tap to preview", 13.5f, 0xFFD8DBDE.toInt()))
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
        val holder = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false; clipToPadding = false
        }
        val screenW = resources.displayMetrics.widthPixels
        // Page padding 20x2 + panel padding 14x2 + 12 gap.
        val colW = (screenW - dp(40) - dp(28) - dp(12)) / 2
        val cardH = (colW * 1.42f).toInt()
        var i = 0
        while (i < list.size) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                clipChildren = false; clipToPadding = false
            }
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
            ).apply { bottomMargin = if (i + 2 < list.size) dp(12) else 0 })
            i += 2
        }
        return holder
    }

    /** v1.48 perf: masonry builds 24 cards at a time and appends
     *  more as the user scrolls (was: every card in the section /
     *  Trending / Popular / search built + downloaded up front). */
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
            clipChildren = false; clipToPadding = false
            setPadding(dp(20), dp(2), dp(20), 0)
        }
        val screenW = resources.displayMetrics.widthPixels
        val colW = (screenW - dp(40) - dp(12)) / 2
        val columns = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            clipChildren = false; clipToPadding = false
        }
        val left = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false; clipToPadding = false
        }
        val right = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false; clipToPadding = false
        }
        columns.addView(left, LinearLayout.LayoutParams(colW, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            marginEnd = dp(12)
        })
        columns.addView(right, LinearLayout.LayoutParams(colW, ViewGroup.LayoutParams.WRAP_CONTENT))
        holder.addView(columns)
        box.addView(holder)

        masonryPending = list
        masonryIndex = 0
        masonryLeft = left
        masonryRight = right
        masonryColW = colW
        masonryLeftH = 0
        masonryRightH = 0
        appendMasonryChunk()
        box.post { checkPendingThumbs(force = true) }
    }

    private fun appendMasonryChunk() {
        val left = masonryLeft ?: return
        val right = masonryRight ?: return
        val colW = masonryColW
        val end = minOf(masonryIndex + 24, masonryPending.size)
        while (masonryIndex < end) {
            val index = masonryIndex
            val item = masonryPending[index]
            val ratio = RATIOS[(index + (item.favId.hashCode() and 3)) % RATIOS.size]
            val cardH = (colW * ratio).toInt()
            val card = buildCard(item, colW, cardH)
            val lp = LinearLayout.LayoutParams(colW, cardH).apply { bottomMargin = dp(12) }
            if (masonryLeftH <= masonryRightH) {
                left.addView(card, lp)
                masonryLeftH += cardH + dp(12)
            } else {
                right.addView(card, lp)
                masonryRightH += cardH + dp(12)
            }
            masonryIndex++
        }
    }

    private fun maybeAppendMasonry() {
        if (masonryIndex >= masonryPending.size || masonryLeft == null) return
        val scroll = scrollRef ?: return
        val content = if (scroll.childCount > 0) scroll.getChildAt(0) else return
        val remaining = content.height - (scroll.scrollY + scroll.height)
        if (remaining < scroll.height * 2) {
            appendMasonryChunk()
            checkPendingThumbs(force = true)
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
            setBackgroundColor(0xFF26282B.toInt())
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
            setPadding(dp(14), 0, dp(14), dp(14))
        }
        texts.addView(label(item.title, 15.5f, Color.WHITE, bold = true).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        val tagRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, 0)
        }
        tagRow.addView(label(item.badge.lowercase(Locale.US), 10.5f, Color.WHITE, bold = true).apply {
            background = charcoalButton(-2, pink = item.badge == "8K")
            elevation = 0f
            setLayerType(View.LAYER_TYPE_SOFTWARE, null)
            setPadding(dp(11), dp(7), dp(11), dp(7))
        })
        if (item.isAmoled) tagRow.addView(label("AMOLED", 10.5f, Color.WHITE, bold = true).apply {
            background = rounded(Color.BLACK, 999, ACCENT)
            elevation = 0f
            setLayerType(View.LAYER_TYPE_SOFTWARE, null)
            setPadding(dp(11), dp(7), dp(11), dp(7))
        }, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { marginStart = dp(6) })
        tagRow.addView(label(item.category.lowercase(Locale.US), 12f, 0xFFA8ADB3.toInt()).apply {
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
            ).apply { topMargin = dp(12); marginStart = dp(12) })
        }
        // Heart top-right in a dark glass circle (photo).
        val heart = heartButton(item, 42, image) { renderContent() }
        card.addView(heart, FrameLayout.LayoutParams(dp(55), dp(55), Gravity.TOP or Gravity.END).apply {
            topMargin = dp(8); marginEnd = dp(8)
        })

        loadThumb(item, image, 600, blurView = heart)
        return card
    }

    /** Liquid glass over the teal gradient (chips, search field,
     *  category chips, settings rows): translucent teal tint 40/35/30%
     *  alpha + thin 45%-white rim, exactly the photo's chips. Behind
     *  them is only the background gradient, and blur of a gradient is
     *  the gradient, so no backdrop capture is needed. */
    private fun liquidGlass(radiusDp: Int): Drawable = LiquidGlassDrawable(
        resources.displayMetrics.density, radiusDp,
        // v1.61: dark charcoal glass over the pink #84223C
        // background (pale grey tint washed out on pink).
        intArrayOf(0xB326282B.toInt(), 0xA61E2022.toInt(), 0x9917181A.toInt()),
        0x73FFFFFF.toInt(),
        fallbackColors = intArrayOf(
            0xFF26282B.toInt(), 0xFF1E2022.toInt(), 0xFF17181A.toInt()
        )
    )

    /** Grid container panel: translucent tint 30/25/20% + 40%-white rim
     *  over the gradient, cards crisp inside (photo). */
    private fun liquidGlassPanel(radiusDp: Int): Drawable = LiquidGlassDrawable(
        resources.displayMetrics.density, radiusDp,
        intArrayOf(0x9926282B.toInt(), 0x8C1E2022.toInt(), 0x8017181A.toInt()),
        0x40FFFFFF.toInt(),
        fallbackColors = intArrayOf(
            0xFF26282B.toInt(), 0xFF1E2022.toInt(), 0xFF17181A.toInt()
        )
    )

    /** Liquid-glass circle over gradient (search, header sparkle, page
     *  back, settings icon wraps): same translucent tint as chips. */
    private fun tealGlassCircle(): Drawable = charcoalButton(-1)

    /** Dark liquid-glass circle (card hearts, unselected dock buttons):
     *  dark tint 35/30/25% over a REAL blurred backdrop when one is
     *  given (card image for hearts); dock circles sit on the dock
     *  pill's already-blurred glass. Fallback = v1.13 frosted fill. */
    private fun darkGlassCircle(
        backdropRoot: (() -> View?)? = null,
        backdrop: ((Canvas) -> Unit)? = null
    ): Drawable = charcoalButton(-1)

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

    /** Dock pill glass (v1.39): UNIFORM dark teal glass, strong
     *  tint, NO backdrop blur — backdrop variance made the dock
     *  pale/washed on one side and dark on the other (circled
     *  2026-12-28). Same dark teal everywhere, soft rim + sheen. */
    private fun dockGlass(): Drawable = CharcoalDrawable(
        resources.displayMetrics.density, -2, darker = true,
        rimColor = 0xFF565B63.toInt(),
        // v1.61 v13: dock pill itself neumorphic (was flat +
        // downward elevation fighting the circles' shadows).
        edgeShadow = true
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
            elevation = 0f // v1.61: no downward-only shadow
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

    /** Selected dock tab (v1.35, Nviime's photo top dock): EXPANDED
     *  lighter liquid-glass pill, white icon + label. */
    private fun dockSelectedGlass(): Drawable = CharcoalDrawable(
        resources.displayMetrics.density, -2, rimColor = 0xFF9BA0A8.toInt(),
        halo = true
    )

    /** Unselected dock tab: icon inside its own charcoal circle
     *  as before (v1.56, his correction — v1.55 left icons bare
     *  on the pill), matte gradient + grey rim + strong shadow
     *  around the full circle. Stadium radius so it morphs
     *  cleanly into the selected pill during animation. */
    private fun dockUnselectedGlass(): Drawable = CharcoalDrawable(
        resources.displayMetrics.density, -2, halo = true
    )

    /** Dock v1.35 exactly like Nviime's top photo: wide frosted
     *  liquid-glass stadium pill (backdrop blur), selected tab an
     *  expanded lighter-glass pill with icon + label, unselected
     *  perfect circles icon-only, separated gaps, everything fully
     *  inside at every position. Switching animates widths.
     *  Geometry by construction: dock width fixed for the screen;
     *  expanded = dock - 2*pad - 4*gap - 4*circle, so the row
     *  always sums exactly to the dock inner width — containment
     *  holds at left edge, right edge and mid-animation (widths
     *  interpolate, total constant). */
    private fun buildBottomNav(): View {
        val wrap = FrameLayout(this).apply {
            setPadding(0, 0, 0, dp(18))
            clipChildren = false
            clipToPadding = false
            setOnApplyWindowInsetsListener { v, insets ->
                try {
                    @Suppress("DEPRECATION")
                    val bottom = dp(18) + insets.systemWindowInsetBottom
                    if (v.paddingBottom != bottom) v.setPadding(0, 0, 0, bottom)
                } catch (t: Throwable) {}
                insets
            }
        }
        val density = resources.displayMetrics.density
        val screenDp = resources.displayMetrics.widthPixels / density
        // v1.38: 16dp screen margins, smaller circles/height, equal
        // 8dp pad + gaps (v1.35 dock read too tall/full, circled).
        // v1.39: dock sized to content, not screen — expanded pill
        // snug around icon+label (was remainder of full-width dock,
        // ~132dp with empty space, circles clustered right).
        // v1.41: sixth tab (Live, Nviime's dotted-ring icon, preview
        // approved 2026-12-29) — circles/gaps slightly smaller so
        // 5 circles + expanded pill still fit with screen margins.
        // v1.55: 5 tabs (Settings moved top-right); slightly larger
        // circles/pill so the dock still spans like preview v3.
        // Face geometry as v1.56; v1.57 boxes are face + halo
        // reserve (15% of face diameter each side) so the bold
        // shadow draws inside the box instead of being clipped.
        // Box pad/gap shrink by the reserve, so dock width and
        // face positions are unchanged; dock is 8dp taller so
        // the halo clears the pill edge top/bottom (preview v9).
        val facePadDp = when { screenDp < 340f -> 7f; screenDp < 390f -> 8f; else -> 8f }
        val faceGapDp = when { screenDp < 340f -> 6f; screenDp < 390f -> 7f; else -> 8f }
        val circleDp = when { screenDp < 340f -> 40f; screenDp < 390f -> 46f; else -> 50f }
        val expandedDp = when { screenDp < 340f -> 100f; screenDp < 390f -> 112f; else -> 120f }
        val reserveDp = circleDp * 0.15f
        val padDp = facePadDp - reserveDp
        val gapDp = faceGapDp - 2 * reserveDp
        val circleBoxDp = circleDp + 2 * reserveDp
        val expandedBoxDp = expandedDp + 2 * reserveDp
        val dockWDp = 2 * padDp + 4 * gapDp + 4 * circleBoxDp + expandedBoxDp
        val dockHDp = circleDp + 20f
        navCirclePx = (circleBoxDp * density).toInt()
        navExpandedPx = (expandedBoxDp * density).toInt()
        navReservePx = (reserveDp * density).toInt()
        val dockW = (dockWDp * density).toInt()
        val dockH = (dockHDp * density).toInt()
        val pad = (padDp * density).toInt()
        val gap = (gapDp * density).toInt()
        val circleD = navCirclePx

        val dock = FrameLayout(this).apply {
            background = dockGlass()
            elevation = 0f // v1.61: neumorphic pair instead
            // v1.56: unclipped so each circle's full-perimeter
            // shadow can spill into the gaps around it.
            clipChildren = false
            clipToPadding = false
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(v: View, outline: Outline) {
                    outline.setRoundRect(0, 0, v.width, v.height, v.height / 2f)
                }
            }
        }
        navDock = dock
        navRow = null
        dockFullW = dockW; dockFullH = dockH
        dockPadPx = pad; dockGapPx = gap
        dockCollapsed = false; dockCollapseF = 0f
        dockCollapseAnimator?.cancel(); dockCollapseAnimator = null
        dock.isClickable = true
        dock.setOnClickListener { if (dockCollapsed) setDockCollapsed(false) }
        registerBlurView(dock)

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(pad, 0, pad, 0)
            clipChildren = false
            clipToPadding = false
        }
        navRow = row
        dock.addView(row, FrameLayout.LayoutParams(dockW, dockH))

        fun navItem(kind: IconKind, desc: String, onClick: () -> Unit): NavItem {
            val box = FrameLayout(this).apply {
                background = dockUnselectedGlass()
                // BlurMaskFilter halo needs a software layer.
                setLayerType(View.LAYER_TYPE_SOFTWARE, null)
                elevation = 0f
                isClickable = true
                isFocusable = true
                contentDescription = desc
                clipChildren = false
                clipToPadding = false
                setOnClickListener {
                    if (dockCollapsed) setDockCollapsed(false) else onClick()
                }
            }
            val icon = IconView(this, kind, Color.WHITE, strokeUnits = 1.8f)
            box.addView(icon, FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER_VERTICAL))
            val text = label(desc, 13.5f, Color.WHITE, bold = true).apply {
                alpha = 0f
                maxLines = 1
                includeFontPadding = false
            }
            box.addView(text, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER_VERTICAL
            ))
            return NavItem(box, icon, text)
        }

        val home = navItem(IconKind.HOME, "Home") { goHome(scrollToSections = false) }
        navHomeBox = home.box
        val sections = navItem(IconKind.COMPASS, "Sections") { goHome(scrollToSections = true) }
        navSectionsBox = sections.box
        val live = navItem(IconKind.LIVE, "Live") {
            val wasSearching = searchQuery.isNotBlank()
            searchQuery = ""
            if (wasSearching) buildGallery()
            openCategory("Live")
        }
        navLiveBox = live.box
        val upload = navItem(IconKind.CROWN, "Upload") { pickImage() }
        val fav = navItem(IconKind.HEART_ECG, "Favorites") {
            val wasSearching = searchQuery.isNotBlank()
            searchQuery = ""
            if (wasSearching) buildGallery()
            openCategory("Favorites")
        }
        navFavBox = fav.box
        navSettingsBox = null

        navItems = listOf(home, sections, live, upload, fav)
        navItems.forEachIndexed { i, item ->
            row.addView(item.box, LinearLayout.LayoutParams(circleD, circleD).apply {
                if (i > 0) marginStart = gap
            })
            layoutNavItem(item, circleD)
        }
        navSelectedIndex = -1

        wrap.addView(dock, FrameLayout.LayoutParams(
            dockW, dockH, Gravity.BOTTOM or Gravity.START
        ).apply {
            leftMargin = max((resources.displayMetrics.widthPixels - dockW) / 2, 0)
        })
        return wrap
    }

    /** v1.52: animate dock between full pill (f=0) and selected-
     *  only circle at bottom-left (f=1); Request pill fades/slides
     *  away with it (his pick: Request hides too). */
    private fun setDockCollapsed(collapsed: Boolean) {
        if (navDock == null || navItems.isEmpty()) { dockCollapsed = collapsed; return }
        if (collapsed == dockCollapsed && dockCollapseAnimator == null) return
        // v1.53: collapse owns tab widths while it runs.
        navAnimator?.cancel(); navAnimator = null
        dockCollapsed = collapsed
        val from = dockCollapseF
        val to = if (collapsed) 1f else 0f
        dockCollapseAnimator?.cancel()
        if (from == to) { applyDockCollapse(to); return }
        dockCollapseAnimator = ValueAnimator.ofFloat(from, to).apply {
            duration = 300
            interpolator = DecelerateInterpolator(1.6f)
            addUpdateListener { applyDockCollapse(it.animatedValue as Float) }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(a: android.animation.Animator) {
                    dockCollapseAnimator = null
                }
            })
            start()
        }
    }

    private fun applyDockCollapse(f: Float) {
        dockCollapseF = f
        val dock = navDock ?: return
        val selected = if (navSelectedIndex in navItems.indices) navSelectedIndex
            else currentNavIndex()
        fun lerp(a: Int, b: Int) = (a + (b - a) * f).toInt()
        val collapsedW = navCirclePx + 2 * dockPadPx
        val dockW = lerp(dockFullW, collapsedW)
        val centerMargin = max((resources.displayMetrics.widthPixels - dockFullW) / 2, 0)
        (dock.layoutParams as? FrameLayout.LayoutParams)?.let { lp ->
            lp.width = dockW
            lp.leftMargin = lerp(centerMargin, dp(18))
            dock.layoutParams = lp
        }
        (navRow?.layoutParams as? FrameLayout.LayoutParams)?.let { lp ->
            lp.width = dockW
            navRow?.layoutParams = lp
        }
        navItems.forEachIndexed { i, item ->
            val lp = item.box.layoutParams as LinearLayout.LayoutParams
            if (i == selected) {
                lp.width = lerp(navExpandedPx, navCirclePx)
                lp.marginStart = if (i > 0) lerp(dockGapPx, 0) else 0
                item.box.alpha = 1f
                item.box.isClickable = true
                item.box.visibility = View.VISIBLE
            } else {
                lp.width = lerp(navCirclePx, 0)
                lp.marginStart = if (i > 0) lerp(dockGapPx, 0) else 0
                item.box.alpha = 1f - f
                item.box.isClickable = f < 0.5f
                item.box.visibility = if (f >= 0.99f) View.GONE else View.VISIBLE
            }
            item.box.layoutParams = lp
            layoutNavItem(item, max(lp.width, 0))
        }
        requestFab?.let { fab ->
            fab.alpha = 1f - f
            fab.translationY = dp(28) * f
            fab.visibility = if (f >= 0.99f) View.GONE else View.VISIBLE
            fab.isClickable = f < 0.5f
        }
        dock.invalidate()
    }

    /** Position icon/label inside a tab of the given width: icon
     *  centered when collapsed (circle), slides left + label fades
     *  in as it expands to the selected pill. */
    private fun layoutNavItem(item: NavItem, widthPx: Int) {
        val iconSize = dp(24)
        val range = max(navExpandedPx - navCirclePx, 1)
        val f = ((widthPx - navCirclePx).toFloat() / range).coerceIn(0f, 1f)
        val collapsedX = (navCirclePx - iconSize) / 2
        val expandedX = navReservePx + dp(14)
        val iconX = (collapsedX + (expandedX - collapsedX) * f).toInt()
        (item.icon.layoutParams as FrameLayout.LayoutParams).leftMargin = iconX
        (item.text.layoutParams as FrameLayout.LayoutParams).leftMargin = iconX + iconSize + dp(6)
        item.text.alpha = f
        item.box.requestLayout()
    }

    private fun applyNavWidths(widths: IntArray, selected: Int) {
        navItems.forEachIndexed { i, item ->
            val lp = item.box.layoutParams as LinearLayout.LayoutParams
            lp.width = widths[i]
            item.box.layoutParams = lp
            val selGlass = i == selected || widths[i] > navCirclePx + dp(4)
            if (item.box.tag != selGlass) {
                item.box.tag = selGlass
                item.box.background = if (selGlass) dockSelectedGlass() else dockUnselectedGlass()
            }
            item.icon.iconColor = Color.WHITE
            layoutNavItem(item, widths[i])
        }
    }

    /** Slot index: 0 home, 1 sections, 2 live, 3 upload (action,
     *  never selected), 4 favorites. Settings lives top-right
     *  (v1.55), so Settings/Requests keep Home selected in dock. */
    private fun currentNavIndex(): Int = when {
        settingsOpen || requestsOpen || appStatsOpen -> 0
        selectedCategory == "Favorites" -> 4
        selectedCategory == "Live" -> 2
        searchQuery.isNotBlank() || selectedCategory != null || dockBrowse -> 1
        else -> 0
    }

    private fun updateNavSelection() {
        val index = currentNavIndex()
        if (navItems.isNotEmpty() && index != navSelectedIndex) {
            // v1.53: tab change while collapsed/collapsing — snap the
            // dock fully open first so the collapse animator and the
            // tab-width animator never fight over the same widths.
            if (dockCollapsed || dockCollapseF > 0f) {
                dockCollapseAnimator?.cancel()
                dockCollapseAnimator = null
                dockCollapsed = false
                applyDockCollapse(0f)
            }
            val from = IntArray(navItems.size) { navItems[it].box.layoutParams.width }
            val to = IntArray(navItems.size) {
                if (it == index) navExpandedPx else navCirclePx
            }
            navSelectedIndex = index
            navAnimator?.cancel()
            if (from.all { it == navCirclePx }) {
                // First paint: set instantly, no animation.
                applyNavWidths(to, index)
            } else {
                navAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = 340
                    interpolator = DecelerateInterpolator(1.6f)
                    addUpdateListener { anim ->
                        val t = anim.animatedValue as Float
                        val widths = IntArray(navItems.size) {
                            (from[it] + (to[it] - from[it]) * t).toInt()
                        }
                        applyNavWidths(widths, index)
                    }
                    start()
                }
            }
        }
        renderTabs()
    }

    // ---------- settings ----------

    private fun openSettings() {
        searchQuery = ""
        settingsOpen = true
        requestsOpen = false
        appStatsOpen = false
        // Rebuild so the home header/tabs/chips are gone in Settings.
        buildGallery()
        scrollRef?.post { scrollRef?.smoothScrollTo(0, 0) }
    }

    private fun settingRow(
        kind: IconKind?, title: String, subtitle: String, onClick: (() -> Unit)?,
        grouped: Boolean = false
    ): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            // Grouped rows (v1.47) sit inside one liquid-glass card,
            // so they carry no card background of their own and no
            // divider lines between them. Icons unchanged.
            if (!grouped) background = liquidGlass(22)
            if (grouped) setPadding(dp(18), dp(12), dp(18), dp(12))
            else setPadding(dp(18), dp(16), dp(18), dp(16))
            if (onClick != null) {
                isClickable = true
                isFocusable = true
                setOnClickListener { onClick() }
            }
        }
        if (kind != null) {
            val iconWrap = FrameLayout(this).apply {
                // v1.73 v28: sink with the settings row when tapped.
                isDuplicateParentStateEnabled = true
                background = tealGlassCircle()
                setLayerType(View.LAYER_TYPE_SOFTWARE, null)
                addView(
                    IconView(this@MainActivity, kind, ACCENT_LIGHT),
                    FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER)
                )
            }
            row.clipChildren = false; row.clipToPadding = false
            row.addView(iconWrap, LinearLayout.LayoutParams(dp(57), dp(57)).apply {
                marginStart = dp(-7); marginEnd = dp(7)
                topMargin = dp(-7); bottomMargin = dp(-6)
            })
        }
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(label(title, 16.5f, Color.WHITE, bold = true))
        texts.addView(label(subtitle, 13.5f, MUTED).apply { setPadding(0, dp(2), 0, 0) })
        row.addView(texts, LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
        ))
        if (onClick != null) {
            // v1.61 v13: chevron in its own neumorphic circle.
            val chevronCircle = FrameLayout(this).apply {
                // v1.73 v28: sink with the settings row when tapped.
                isDuplicateParentStateEnabled = true
                background = charcoalButton(-1)
                elevation = 0f
                setLayerType(View.LAYER_TYPE_SOFTWARE, null)
                addView(
                    IconView(this@MainActivity, IconKind.CHEVRON_RIGHT, Color.WHITE),
                    FrameLayout.LayoutParams(dp(15), dp(15), Gravity.CENTER)
                )
            }
            row.clipChildren = false; row.clipToPadding = false
            row.addView(
                chevronCircle,
                LinearLayout.LayoutParams(dp(36), dp(36)).apply {
                    marginStart = dp(6); marginEnd = dp(-5)
                    topMargin = dp(-4); bottomMargin = dp(-4)
                }
            )
        }
        return row
    }

    /** One liquid-glass card holding a section's rows stacked inside
     *  (v1.47, preview v2 approved "Exactly"): same liquid glass as
     *  the rows had, no divider lines, icons unchanged. */
    private fun settingGroup(rows: List<View>): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = liquidGlass(24)
            setPadding(0, dp(6), 0, dp(6))
            clipChildren = false; clipToPadding = false
        }
        for (row in rows) {
            card.addView(row, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ))
        }
        return card
    }

    private var logoBitmap: Bitmap? = null

    /** Just the logo emblem itself (v1.33, Nviime: "Where I circle I
     *  need just my logo not the app icon") — circular-cropped asset,
     *  no square app-icon background/corners. Launcher icon unchanged. */
    private fun logoEmblemBitmap(): Bitmap? {
        logoBitmap?.let { return it }
        return try {
            assets.open("logo-emblem.png").use { BitmapFactory.decodeStream(it) }
                ?.also { logoBitmap = it }
        } catch (e: Exception) { null }
    }

    /** Emblem logo view (just the logo), circle-clipped, for Settings. */
    private fun emblemView(sizeDp: Int): ImageView = ImageView(this).apply {
        logoEmblemBitmap()?.let { setImageBitmap(it) } ?: setBackgroundColor(ACCENT)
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

    /** Settings top row (v1.46): back arrow + Settings/Nviime Walls
     *  at the top-left where the home logo was, emblem logo at the
     *  top-right where the sparkle/refresh circle was. */
    private fun settingsHeader(
        title: String = "Settings", subtitle: String = "Nviime Walls",
        onBack: () -> Unit = { goHome(false) }
    ): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(40), dp(20), dp(14))
        }
        val back = iconCircleButton(
            IconKind.BACK, 42, tealGlassCircle(), "Back"
        ) { onBack() }
        back.setLayerType(View.LAYER_TYPE_SOFTWARE, null)
        row.clipChildren = false; row.clipToPadding = false
        row.addView(back, LinearLayout.LayoutParams(dp(55), dp(55)).apply {
            marginStart = dp(-6); topMargin = dp(-6); bottomMargin = dp(-7)
        })
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(label(title, 26f, Color.WHITE, bold = true))
        texts.addView(label(subtitle, 13.5f, MUTED))
        row.addView(texts, LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
        ).apply { marginStart = dp(8) })
        row.addView(emblemView(48), LinearLayout.LayoutParams(dp(48), dp(48)))
        return row
    }

    private fun buildSettings(box: LinearLayout) {
        box.addView(settingsHeader())
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false; clipToPadding = false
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
        hero.addView(label("Version ${installedVersionName()}", 14f, CYAN, bold = true).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, 0)
        })
        hero.addView(label("HD · 4K · 8K · AMOLED wallpapers", 13.5f, MUTED).apply {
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

        // Owner-only wallpaper requests (v1.51, preview approved).
        col.addView(settingsSectionLabel("OWNER"))
        addRow(settingGroup(listOf(
            settingRow(IconKind.SEND, "Wallpaper requests",
                "Owner only · see what people asked for", {
                    openRequests()
                }, grouped = true),
            settingRow(IconKind.EYE, "App stats",
                "Owner only · installs and active devices", {
                    openAppStats()
                }, grouped = true)
        )), bottomDp = 6)

        // Social / dev links: one grouped card (v1.47), renamed
        // CONNECT -> SOCIAL, no divider lines, icons unchanged.
        col.addView(settingsSectionLabel("SOCIAL"))
        addRow(settingGroup(listOf(
            settingRow(IconKind.GITHUB, "GitHub", "github.com/Nviime/nviime-walls", {
                openUrl("https://github.com/Nviime/nviime-walls")
            }, grouped = true),
            settingRow(IconKind.TELEGRAM, "Telegram", "@Nviime", {
                openUrl("https://t.me/Nviime")
            }, grouped = true),
            settingRow(IconKind.YOUTUBE, "YouTube", "@nviime", {
                openUrl("https://www.youtube.com/@nviime")
            }, grouped = true),
            settingRow(IconKind.TIKTOK, "TikTok", "@nviime", {
                openUrl("https://www.tiktok.com/@nviime")
            }, grouped = true),
            settingRow(IconKind.INSTAGRAM, "Instagram", "@nviimi", {
                openUrl("https://www.instagram.com/nviimi")
            }, grouped = true),
            settingRow(IconKind.X, "X", "@zplit", {
                openUrl("https://x.com/zplit")
            }, grouped = true)
        )), bottomDp = 6)

        // Gallery settings (existing functions, kept): one grouped card.
        col.addView(settingsSectionLabel("GALLERY"))
        addRow(settingGroup(listOf(
            settingRow(IconKind.IMAGE, "Online gallery", statusLine, null, grouped = true),
            settingRow(IconKind.REFRESH, "Refresh gallery", "Fetch the latest wallpapers", {
                toast("Refreshing gallery…")
                fetchOnline()
            }, grouped = true),
            settingRow(IconKind.DOWNLOAD, "Import from link", "Add a wallpaper from a direct image URL", {
                importFromLinkDialog()
            }, grouped = true)
        )), bottomDp = 6)

        col.addView(settingsSectionLabel("ABOUT"))
        addRow(settingGroup(listOf(
            settingRow(
                IconKind.DOWNLOAD, "Check for updates",
                "Current version v${installedVersionName()} · tap to check",
                { checkForUpdates(manual = true) }, grouped = true
            ),
            settingRow(
                IconKind.GRID, "About",
                "Nviime Walls v${installedVersionName()} · HD, 4K, 8K & AMOLED wallpapers, shared online",
                null, grouped = true
            )
        )))
        box.addView(col)
    }

    // ---------- owner requests (v1.51) ----------

    private fun openRequests() {
        requestsOpen = true
        renderContent()
        scrollRef?.post { scrollRef?.smoothScrollTo(0, 0) }
        fetchRequests()
    }

    private fun closeRequests() {
        requestsOpen = false
        appStatsOpen = false
        renderContent()
        scrollRef?.post { scrollRef?.smoothScrollTo(0, 0) }
    }

    private fun fetchRequests() {
        if (requestsLoading) return
        requestsLoading = true
        requestsError = null
        if (requestsOpen) renderContent()
        Thread {
            try {
                val list = Backend.fetchRequests()
                runOnUiThread {
                    wallpaperRequests = list
                    requestsLoading = false
                    requestsError = null
                    if (requestsOpen && !previewing) renderContent()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    requestsLoading = false
                    requestsError = e.message ?: "Couldn't load requests"
                    if (requestsOpen && !previewing) renderContent()
                }
            }
        }.start()
    }

    /** Requests view exactly like the approved preview: back +
     *  Requests/Settings · Owner only + emblem, summary glass card
     *  with pink "N new" pill, LATEST REQUESTS, then one liquid-
     *  glass card per request (pink category pill, date top-right,
     *  description, style). Dock stays Settings-selected. */
    private fun buildRequests(box: LinearLayout) {
        box.addView(settingsHeader("Requests", "Settings · Owner only") {
            closeRequests()
        })
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false; clipToPadding = false
            setPadding(dp(20), dp(4), dp(20), 0)
        }
        fun addCard(card: View, bottomDp: Int = 14) {
            col.addView(card, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(bottomDp) })
        }
        val list = wallpaperRequests
        val newCount = list?.count { it.status.equals("new", ignoreCase = true) } ?: 0

        val summary = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = liquidGlassPanel(24)
            setPadding(dp(20), dp(18), dp(20), dp(18))
            isClickable = true; isFocusable = true
            contentDescription = "Refresh wallpaper requests"
            setOnClickListener { fetchRequests() }
        }
        val summaryTexts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        summaryTexts.addView(label("Wallpaper requests", 21f, Color.WHITE, bold = true))
        summaryTexts.addView(label(
            "New requests from the floating\n+ Request button in the app",
            14f, MUTED
        ).apply { setPadding(0, dp(5), 0, 0); setLineSpacing(0f, 1.15f) })
        summary.addView(summaryTexts, LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
        ).apply { marginEnd = dp(12) })
        summary.addView(label(
            when {
                requestsLoading && list == null -> "…"
                requestsError != null && list == null -> "Retry"
                else -> "$newCount new"
            }, 15f, Color.WHITE, bold = true
        ).apply {
            background = rounded(ACCENT, 20, 0x66FFFFFF.toInt())
            setPadding(dp(16), dp(9), dp(16), dp(9))
        })
        addCard(summary, bottomDp = 6)

        col.addView(label("LATEST REQUESTS", 13f, ACCENT_LIGHT, bold = true).apply {
            letterSpacing = 0.14f
            setPadding(dp(4), dp(14), 0, dp(12))
        })

        fun stateCard(title: String, subtitle: String, retry: Boolean = false): View =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = liquidGlass(24)
                setPadding(dp(20), dp(18), dp(20), dp(18))
                if (retry) {
                    isClickable = true; isFocusable = true
                    setOnClickListener { fetchRequests() }
                }
                addView(label(title, 16.5f, Color.WHITE, bold = true))
                addView(label(subtitle, 14f, MUTED).apply {
                    setPadding(0, dp(5), 0, 0); setLineSpacing(0f, 1.15f)
                })
            }

        when {
            requestsLoading && list == null ->
                addCard(stateCard("Loading requests…",
                    "Fetching the latest wallpaper requests."))
            requestsError != null && list == null ->
                addCard(stateCard("Couldn't load requests",
                    "Check your connection and tap here to try again.",
                    retry = true))
            list.isNullOrEmpty() ->
                addCard(stateCard("No requests yet",
                    "When someone taps + Request in the app, it will show here."))
            else -> {
                val fmt = SimpleDateFormat("MMM d, yyyy · h:mm a", Locale.US)
                for (req in list) {
                    val card = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        background = liquidGlass(24)
                        setPadding(dp(18), dp(16), dp(18), dp(16))
                    }
                    val top = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                    }
                    top.addView(label(req.category, 14f, Color.WHITE, bold = true).apply {
                        background = rounded(ACCENT, 18, 0x66FFFFFF.toInt())
                        setPadding(dp(14), dp(7), dp(14), dp(7))
                    })
                    top.addView(View(this), LinearLayout.LayoutParams(
                        0, 1, 1f
                    ))
                    top.addView(label(
                        if (req.created > 0) fmt.format(Date(req.created)) else "",
                        13f, MUTED
                    ))
                    card.addView(top)
                    card.addView(label(req.description, 16.5f, Color.WHITE).apply {
                        setPadding(0, dp(12), 0, 0)
                        setLineSpacing(0f, 1.18f)
                    })
                    val styleLine = when {
                        req.style.isNotBlank() &&
                            !req.status.equals("new", ignoreCase = true) ->
                            "Style: ${req.style} · ${req.status}"
                        req.style.isNotBlank() -> "Style: ${req.style}"
                        !req.status.equals("new", ignoreCase = true) -> req.status
                        else -> ""
                    }
                    if (styleLine.isNotBlank()) {
                        card.addView(label(styleLine, 14f, ACCENT_LIGHT).apply {
                            setPadding(0, dp(12), 0, 0)
                        })
                    }
                    addCard(card)
                }
            }
        }
        box.addView(col)
    }

    // ---------- owner app stats (v1.74, preview v29 approved) ----------

    private fun openAppStats() {
        appStatsOpen = true
        renderContent()
        scrollRef?.post { scrollRef?.smoothScrollTo(0, 0) }
        fetchAppStats()
    }

    private fun closeAppStats() {
        appStatsOpen = false
        renderContent()
        scrollRef?.post { scrollRef?.smoothScrollTo(0, 0) }
    }

    private fun fetchAppStats() {
        if (appStatsLoading) return
        appStatsLoading = true
        appStatsError = null
        if (appStatsOpen) renderContent()
        Thread {
            try {
                val stats = Backend.fetchAppStats()
                runOnUiThread {
                    appStats = stats
                    appStatsLoading = false
                    appStatsError = null
                    if (appStatsOpen && !previewing) renderContent()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    appStatsLoading = false
                    appStatsError = e.message ?: "Couldn't load app stats"
                    if (appStatsOpen && !previewing) renderContent()
                }
            }
        }.start()
    }

    /** App stats exactly like preview v29: back + App stats/
     *  Settings · Owner only + emblem, TOTAL INSTALLS hero with
     *  pink LIVE pill, ACTIVE DEVICES 24h/7d/30d boxes, APP
     *  VERSIONS pink bars, Private by design card, bottom pill.
     *  Same neumorphic cards/pills as v1.73, no divider lines,
     *  no lines inside circles/pills. Tap hero to refresh. */
    private fun buildAppStats(box: LinearLayout) {
        box.addView(settingsHeader("App stats", "Settings · Owner only") {
            closeAppStats()
        })
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false; clipToPadding = false
            setPadding(dp(20), dp(4), dp(20), 0)
        }
        fun addCard(card: View, bottomDp: Int = 14) {
            col.addView(card, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(bottomDp) })
        }
        val stats = appStats
        fun num(v: Long?): String = when {
            v != null -> v.toString()
            appStatsLoading -> "…"
            else -> "—"
        }

        // Hero: total installs + LIVE pill.
        val hero = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = liquidGlassPanel(28)
            setPadding(dp(20), dp(18), dp(20), dp(18))
            isClickable = true; isFocusable = true
            contentDescription = "Refresh app stats"
            setOnClickListener { fetchAppStats() }
        }
        val heroTop = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        heroTop.addView(label("TOTAL INSTALLS", 13f, MUTED, bold = true).apply {
            letterSpacing = 0.12f
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        heroTop.addView(label(
            if (appStatsLoading && stats == null) "…" else "LIVE",
            13f, Color.WHITE, bold = true
        ).apply {
            background = rounded(ACCENT, 20)
            setPadding(dp(18), dp(8), dp(18), dp(8))
        })
        hero.addView(heroTop)
        hero.addView(label(num(stats?.total), 44f, Color.WHITE, bold = true).apply {
            setPadding(0, dp(8), 0, 0)
        })
        hero.addView(label(
            when {
                appStatsError != null && stats == null ->
                    "Couldn't load stats — tap here to try again"
                appStatsLoading && stats == null -> "Counting installs…"
                else -> "Phones that opened Nviime Walls"
            }, 14f, MUTED
        ).apply { setPadding(0, dp(6), 0, 0) })
        addCard(hero, bottomDp = 6)

        // Active devices: 24 hours / 7 days / 30 days.
        col.addView(label("ACTIVE DEVICES", 13f, MUTED, bold = true).apply {
            letterSpacing = 0.14f
            setPadding(dp(4), dp(14), 0, dp(12))
        })
        val activeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            clipChildren = false; clipToPadding = false
        }
        val actives = listOf(
            num(stats?.active24h) to "24 hours",
            num(stats?.active7d) to "7 days",
            num(stats?.active30d) to "30 days"
        )
        actives.forEachIndexed { i, (value, name) ->
            val cell = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                background = liquidGlass(24)
                setPadding(dp(8), dp(18), dp(8), dp(18))
                addView(label(value, 28f, Color.WHITE, bold = true).apply {
                    gravity = Gravity.CENTER
                })
                addView(label(name, 13.5f, MUTED).apply {
                    gravity = Gravity.CENTER
                    setPadding(0, dp(6), 0, 0)
                })
            }
            activeRow.addView(cell, LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
            ).apply {
                if (i > 0) marginStart = dp(10)
            })
        }
        addCard(activeRow, bottomDp = 6)

        // App versions with pink bars.
        col.addView(label("APP VERSIONS", 13f, MUTED, bold = true).apply {
            letterSpacing = 0.14f
            setPadding(dp(4), dp(14), 0, dp(12))
        })
        val versionsCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = liquidGlass(24)
            setPadding(dp(18), dp(16), dp(18), dp(16))
            if (appStatsError != null && stats == null) {
                isClickable = true; isFocusable = true
                setOnClickListener { fetchAppStats() }
            }
        }
        when {
            appStatsLoading && stats == null ->
                versionsCard.addView(label("Loading versions…", 15f, MUTED))
            appStatsError != null && stats == null ->
                versionsCard.addView(label(
                    "Couldn't load versions — tap here to try again", 15f, MUTED
                ))
            stats == null || stats.versions.isEmpty() -> {
                versionsCard.addView(label("No installs counted yet", 16.5f,
                    Color.WHITE, bold = true))
                versionsCard.addView(label(
                    "Counting starts when phones open v${installedVersionName()}.",
                    14f, MUTED
                ).apply { setPadding(0, dp(5), 0, 0) })
            }
            else -> {
                stats.versions.forEachIndexed { i, v ->
                    val row = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        if (i > 0) setPadding(0, dp(16), 0, 0)
                    }
                    row.addView(label(v.label, 15.5f, Color.WHITE,
                        bold = i == 0), LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                    ))
                    row.addView(label("${v.percent}%", 15.5f, MUTED, bold = true))
                    versionsCard.addView(row)
                    val track = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        background = rounded(0xFF17181A.toInt(), 4)
                    }
                    val fill = View(this).apply { background = rounded(ACCENT, 4) }
                    track.addView(fill, LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.MATCH_PARENT,
                        v.percent.coerceIn(0, 100).toFloat()
                    ))
                    track.addView(View(this), LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.MATCH_PARENT,
                        (100 - v.percent.coerceIn(0, 100)).toFloat()
                    ))
                    versionsCard.addView(track, LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, dp(8)
                    ).apply { topMargin = dp(8) })
                }
            }
        }
        addCard(versionsCard)

        // Private by design.
        val privacy = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = liquidGlassPanel(24)
            setPadding(dp(20), dp(18), dp(20), dp(18))
            addView(label("Private by design", 18f, Color.WHITE, bold = true))
            addView(label("Anonymous random ID only.", 14.5f, MUTED).apply {
                setPadding(0, dp(8), 0, 0)
            })
            addView(label("No name. No location. No personal data.", 14.5f, MUTED).apply {
                setPadding(0, dp(4), 0, 0)
            })
        }
        addCard(privacy)

        // Bottom pill, like the preview.
        val bottomPill = label("Settings  ›  OWNER  ›  App stats", 14.5f,
            Color.WHITE, bold = true).apply {
            gravity = Gravity.CENTER
            background = charcoalButton(-2)
            setPadding(dp(22), dp(16), dp(22), dp(16))
            setLayerType(View.LAYER_TYPE_SOFTWARE, null)
        }
        addCard(bottomPill)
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
        loadThumb(item, image, 1600, immediate = true)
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
            clipChildren = false; clipToPadding = false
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
        topBar.addView(back, LinearLayout.LayoutParams(dp(62), dp(62)).apply {
            marginStart = dp(-7); topMargin = dp(-7); bottomMargin = dp(-7)
        })
        topBar.addView(View(this), LinearLayout.LayoutParams(0, dp(1), 1f))
        val infoBtn = glassCircleButton(IconKind.INFO, 48, "Wallpaper info", image) {
            showInfoDialog(item)
        }
        topBar.addView(infoBtn, LinearLayout.LayoutParams(dp(62), dp(62)).apply {
            marginEnd = dp(-4); topMargin = dp(-7); bottomMargin = dp(-7)
        })
        val shareBtn = glassCircleButton(IconKind.SEND, 48, "Share wallpaper", image) {
            share(item)
        }
        topBar.addView(shareBtn, LinearLayout.LayoutParams(dp(62), dp(62)).apply {
            marginEnd = dp(-7); topMargin = dp(-7); bottomMargin = dp(-7)
        })
        frame.addView(topBar, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP
        ))

        // Bottom glass card with margin from edges (reference).
        val cardWrap = FrameLayout(this).apply {
            clipChildren = false; clipToPadding = false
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
                intArrayOf(0x7326282B.toInt(), 0x661E2022.toInt(), 0x5917181A.toInt()),
                0x66FFFFFF.toInt(), sheenAlpha = 0x33,
                backdropRoot = { image },
                backdrop = { c: Canvas -> image.draw(c) },
                fallbackColors = intArrayOf(
                    0xFF2E3035.toInt(), 0xFC232527.toInt(), 0xFA1C1D1F.toInt()
                )
            )
            // v1.61: no clipToOutline — it cut halos at the card
            // edge; the glass drawable clips its own backdrop.
            clipChildren = false; clipToPadding = false
            setPadding(dp(24), dp(24), dp(24), dp(22))
            elevation = 0f // v1.61: neumorphic pair instead
        }
        registerBlurView(card)
        // v1.54 detail stats + slide-to-apply (preview v2 approved):
        // title only (no "anime • 4K" line, no badge), Views /
        // Downloads / Featured-in boxes, tag pills, Preview / Save /
        // Share row, slide track. Everything stays inside the card.
        card.addView(label(item.title, 27f, Color.WHITE, bold = true).apply {
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        })

        fun formatCount(n: Long): String =
            String.format(Locale.US, "%,d", n)

        val viewsValue = label(formatCount(item.views), 21f, Color.WHITE, bold = true)
        val downloadsValue = label(formatCount(item.downloads), 21f, Color.WHITE, bold = true)
        fun statBox(value: TextView, caption: String): View =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                background = charcoalButton(18)
                elevation = 0f
                setLayerType(View.LAYER_TYPE_SOFTWARE, null)
                value.gravity = Gravity.CENTER
                value.maxLines = 1
                value.ellipsize = TextUtils.TruncateAt.END
                addView(value)
                addView(label(caption, 13f, MUTED).apply {
                    gravity = Gravity.CENTER
                    setPadding(0, dp(4), 0, 0)
                    maxLines = 1
                })
            }
        val statsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            clipChildren = false; clipToPadding = false
        }
        // Box 91dp tall for a 70dp face; margins pulled back so
        // faces/gaps/card height stay exactly as v1.57.
        statsRow.addView(
            statBox(viewsValue, "Views"),
            LinearLayout.LayoutParams(0, dp(91), 1f).apply {
                marginStart = dp(-11); marginEnd = dp(-11)
                topMargin = dp(-10); bottomMargin = dp(-11)
            }
        )
        statsRow.addView(
            statBox(downloadsValue, "Downloads"),
            LinearLayout.LayoutParams(0, dp(91), 1f).apply {
                marginEnd = dp(-11); topMargin = dp(-10); bottomMargin = dp(-11)
            }
        )
        statsRow.addView(
            statBox(
                label(item.category, 21f, Color.WHITE, bold = true),
                "Featured in"
            ),
            LinearLayout.LayoutParams(0, dp(91), 1f).apply {
                marginEnd = dp(-11); topMargin = dp(-10); bottomMargin = dp(-11)
            }
        )
        card.addView(statsRow, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(16) })

        // Real counting: view +1 when detail opens (remote items only;
        // local/seed items show 0). Label refreshes with server count.
        if (item.remoteId != null) {
            val rid = item.remoteId
            Thread {
                try {
                    val o = Backend.recordStat(rid, "view")
                    runOnUiThread {
                        viewsValue.text = formatCount(o.optLong("views", item.views))
                        downloadsValue.text = formatCount(o.optLong("downloads", item.downloads))
                    }
                } catch (e: Exception) { /* stats are best-effort */ }
            }.start()
        }
        fun recordDownload() {
            val rid = item.remoteId ?: return
            Thread {
                try {
                    val o = Backend.recordStat(rid, "download")
                    runOnUiThread {
                        downloadsValue.text = formatCount(o.optLong("downloads", item.downloads))
                    }
                } catch (e: Exception) { /* best-effort */ }
            }.start()
        }

        // Tag pills from title words (tappable -> search that word).
        // Horizontal scroll inside the card so tags never run off edge.
        val stopWords = setOf("on", "the", "of", "and", "my", "in", "a", "to", "with")
        val tags = item.title.split(Regex("[^A-Za-z0-9]+"))
            .filter { it.length > 2 && it.lowercase(Locale.US) !in stopWords }
            .distinctBy { it.lowercase(Locale.US) }
            .take(5)
        if (tags.isNotEmpty()) {
            val tagRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                clipChildren = false; clipToPadding = false
            }
            for (tag in tags) {
                tagRow.addView(label(tag, 14f, Color.WHITE, bold = true).apply {
                    background = charcoalButton(-2)
                    elevation = 0f
                    setLayerType(View.LAYER_TYPE_SOFTWARE, null)
                    setPadding(dp(21), dp(14), dp(21), dp(14))
                    maxLines = 1
                    isClickable = true
                    isFocusable = true
                    contentDescription = "Search $tag"
                    setOnClickListener {
                        searchQuery = tag
                        searchVisible = true
                        settingsOpen = false
                        requestsOpen = false
                    appStatsOpen = false
                        selectedCategory = null
                        previewing = false
                        fullPreview = false
                        exitFullPreview = null
                        buildGallery()
                    }
                }, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    marginEnd = dp(-2); topMargin = dp(-5); bottomMargin = dp(-5)
                    if (tag == tags.first()) marginStart = dp(-5)
                })
            }
            val tagScroll = HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                clipToPadding = false; clipChildren = false
                addView(tagRow)
            }
            card.addView(tagScroll, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(14) })
        }

        // v1.69 v22: Quality selector only (AMOLED toggle removed
        // at Nviime's request; AMOLED walls stay true black as
        // uploaded). Choice applies to Save and slide-to-apply.
        var selectedQuality = if (item.badge == "8K") "8K Ultra HD" else "4K"
        if (!item.isLive) {
            card.addView(label("Quality — choose before Save / Apply", 14f, MUTED, bold = true).apply {
                setPadding(0, dp(16), 0, dp(8))
            })
            val qualityPills = ArrayList<TextView>()
            val qRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                clipChildren = false; clipToPadding = false
            }
            fun paintQuality() {
                for (pill in qualityPills) {
                    pill.background = charcoalButton(-2, pink = pill.text.toString() == selectedQuality)
                }
            }
            for (q in listOf("HD", "4K", "8K Ultra HD")) {
                val pill = label(q, 14.5f, Color.WHITE, bold = true).apply {
                    gravity = Gravity.CENTER
                    includeFontPadding = false
                    maxLines = 1
                    elevation = 0f
                    setLayerType(View.LAYER_TYPE_SOFTWARE, null)
                    isClickable = true; isFocusable = true
                    contentDescription = "Quality $q"
                    setOnClickListener { selectedQuality = q; paintQuality() }
                }
                qualityPills.add(pill)
                qRow.addView(pill, LinearLayout.LayoutParams(
                    0, dp(56), if (q == "8K Ultra HD") 1.5f else 1f
                ).apply {
                    marginStart = if (q == "HD") dp(-6) else dp(-3)
                    marginEnd = if (q == "8K Ultra HD") dp(-6) else dp(-3)
                    topMargin = dp(-6); bottomMargin = dp(-6)
                })
            }
            paintQuality()
            card.addView(qRow)
        }

        // Preview / Save / Share row (preview v2). Save exports the
        // original to the gallery (download +1); Share shares the link.
        var enterFullPreview: () -> Unit = {}
        fun actionPill(text: String, onClick: () -> Unit): View =
            LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                background = charcoalButton(-2)
                elevation = 0f
                setLayerType(View.LAYER_TYPE_SOFTWARE, null)
                isClickable = true
                isFocusable = true
                contentDescription = text
                addView(label(text, 16f, Color.WHITE, bold = true).apply {
                    includeFontPadding = false
                    maxLines = 1
                })
                setOnClickListener { onClick() }
                registerBlurView(this)
            }
        val actionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            clipChildren = false; clipToPadding = false
        }
        // Box 62dp tall for a 48dp face; margins pulled back.
        actionRow.addView(
            actionPill("Preview") { enterFullPreview() },
            LinearLayout.LayoutParams(0, dp(62), 1.35f).apply {
                marginStart = dp(-7); marginEnd = dp(-4)
                topMargin = dp(-7); bottomMargin = dp(-7)
            }
        )
        actionRow.addView(
            actionPill("Save") { recordDownload(); exportWallpaper(item, selectedQuality) },
            LinearLayout.LayoutParams(0, dp(62), 1f).apply {
                marginEnd = dp(-4); topMargin = dp(-7); bottomMargin = dp(-7)
            }
        )
        actionRow.addView(
            actionPill("Share") { share(item) },
            LinearLayout.LayoutParams(0, dp(62), 1f).apply {
                marginEnd = dp(-7); topMargin = dp(-7); bottomMargin = dp(-7)
            }
        )
        card.addView(actionRow, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(14) })

        // Slide to apply: drag the white pill right to the pink check.
        // Release early springs back; reaching the check (or a tap, for
        // accessibility) opens the Home / Lock / Both picker as before.
        // v1.64 v16: ONE proper pill track (halo=false, face fills
        // the full bounds). v1.63's halo-reserve inset shrank the
        // track face and the oversized separate white/pink ovals
        // left a grey rectangle exposed in the middle ("slider
        // still broken"). Thumb + check now sit INSIDE the pill.
        val slideTrack = FrameLayout(this).apply {
            visibility = View.VISIBLE
            background = charcoalButton(-2, halo = false)
        }
        val chevrons = label("›  ›  ›", 22f, MUTED, bold = true).apply {
            gravity = Gravity.CENTER
            includeFontPadding = false
        }
        slideTrack.addView(chevrons, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.CENTER
        ))
        val checkPill = FrameLayout(this).apply {
            // Pink check CIRCLE inside the right end of the track.
            background = charcoalButton(-1, pink = true, halo = false)
            elevation = 0f
            addView(label("✓", 22f, Color.WHITE, bold = true).apply {
                gravity = Gravity.CENTER
                includeFontPadding = false
            }, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            ))
        }
        slideTrack.addView(checkPill, FrameLayout.LayoutParams(
            dp(48), dp(48), Gravity.END or Gravity.CENTER_VERTICAL
        ).apply { marginEnd = dp(8) })
        val slideThumb = FrameLayout(this).apply {
            background = charcoalButton(-2, white = true, halo = false)
            elevation = 0f
            contentDescription = "Slide to apply wallpaper"
            isFocusable = true
            addView(
                IconView(this@MainActivity, IconKind.GRID, INK, strokeUnits = 2.0f),
                FrameLayout.LayoutParams(dp(26), dp(26), Gravity.CENTER)
            )
        }
        slideTrack.addView(slideThumb, FrameLayout.LayoutParams(
            dp(112), dp(48), Gravity.START or Gravity.CENTER_VERTICAL
        ).apply { marginStart = dp(8) })
        var slideTriggered = false
        var downX = 0f
        var startTx = 0f
        slideThumb.setOnTouchListener { v, event ->
            val maxTx = (slideTrack.width - v.width - dp(16)).coerceAtLeast(0).toFloat()
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    // v1.73 v28: thumb sinks in while sliding
                    // (touch listener bypasses pressed state).
                    v.isPressed = true
                    v.animate().cancel()
                    downX = event.rawX
                    startTx = v.translationX
                    slideTriggered = false
                    v.parent?.requestDisallowInterceptTouchEvent(true)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    v.translationX = (startTx + event.rawX - downX)
                        .coerceIn(0f, maxTx)
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.isPressed = false
                    val moved = kotlin.math.abs(event.rawX - downX)
                    val reached = maxTx > 0 && v.translationX >= maxTx * 0.82f
                    v.animate().translationX(0f).setDuration(220)
                        .setInterpolator(DecelerateInterpolator()).start()
                    if (!slideTriggered && (reached || moved < dp(10))) {
                        slideTriggered = true
                        v.performClick()
                        applyDialog(item, selectedQuality)
                    }
                    true
                }
                else -> false
            }
        }
        slideThumb.setOnClickListener { /* handled in touch; a11y click below */ }
        // One 64dp pill track, fully inside the card.
        card.addView(slideTrack, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(64)
        ).apply { topMargin = dp(14) })
        card.addView(label("Slide to apply", 13f, MUTED).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(8), 0, 0)
        })

        cardWrap.addView(card, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        frame.addView(cardWrap, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM
        ))

        // ---- Full-screen preview: wallpaper only, zero UI ----
        // Hint pill, shown briefly on entry then faded out.
        val hint = label("Tap to exit preview", 14f, Color.WHITE, bold = true).apply {
            background = charcoalButton(-2)
            elevation = 0f
            setLayerType(View.LAYER_TYPE_SOFTWARE, null)
            setPadding(dp(21), dp(14), dp(21), dp(14))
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

    /** Download +1 (apply/save) for online items; best-effort. */
    private fun recordDownloadStat(item: WallpaperItem) {
        val rid = item.remoteId ?: return
        Thread {
            try { Backend.recordStat(rid, "download") } catch (e: Exception) {}
        }.start()
    }

    /**
     * v1.61 v13: custom neumorphic dialog replacing the system
     * AlertDialog buttons/items (apply picker, info Close/Delete,
     * delete confirm, upload title/section, import) — charcoal
     * liquid-glass card with neumorphic edge, item rows and
     * Cancel/Apply as neumorphic pills, pink #84223C primary.
     */
    private fun showNeumorphicDialog(
        title: String,
        message: String? = null,
        content: View? = null,
        items: List<String> = emptyList(),
        onItem: ((Int) -> Unit)? = null,
        buttons: List<Triple<String, Boolean, () -> Unit>> = emptyList()
    ) {
        if (isFinishing || isDestroyed) return
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = liquidGlassPanel(28)
            clipChildren = false; clipToPadding = false
            setPadding(dp(22), dp(22), dp(22), dp(18))
        }
        card.addView(label(title, 21f, Color.WHITE, bold = true))
        if (!message.isNullOrBlank()) {
            card.addView(label(message, 14.5f, MUTED).apply {
                setPadding(0, dp(8), 0, 0)
                setLineSpacing(0f, 1.2f)
            })
        }
        if (content != null) {
            card.addView(content, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(14) })
        }
        val dialog = AlertDialog.Builder(this).setView(card).create()
        if (items.isNotEmpty()) {
            val list = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                clipChildren = false; clipToPadding = false
                setPadding(0, dp(10), 0, 0)
            }
            items.forEachIndexed { index, text ->
                list.addView(label(text, 15.5f, Color.WHITE, bold = true).apply {
                    gravity = Gravity.CENTER
                    background = charcoalButton(-2)
                    elevation = 0f
                    setLayerType(View.LAYER_TYPE_SOFTWARE, null)
                    setPadding(dp(20), dp(16), dp(20), dp(16))
                    isClickable = true; isFocusable = true
                    setOnClickListener {
                        dialog.dismiss()
                        onItem?.invoke(index)
                    }
                }, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    marginStart = dp(-6); marginEnd = dp(-6)
                    topMargin = dp(-4); bottomMargin = dp(-4)
                })
            }
            val scroll = ScrollView(this).apply {
                isVerticalScrollBarEnabled = false
                clipChildren = false; clipToPadding = false
                addView(list)
            }
            card.addView(scroll, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ))
        }
        if (buttons.isNotEmpty()) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                clipChildren = false; clipToPadding = false
                setPadding(0, dp(14), 0, 0)
            }
            for ((text, primary, action) in buttons) {
                row.addView(pillButton(text, filled = primary) {
                    dialog.dismiss()
                    action()
                }, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    marginStart = dp(-4); marginEnd = dp(-4)
                    topMargin = dp(-6); bottomMargin = dp(-6)
                })
            }
            card.addView(row)
        }
        try {
            dialog.show()
            dialog.window?.setBackgroundDrawable(
                android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
            )
            dialog.window?.setLayout(
                resources.displayMetrics.widthPixels - dp(36),
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        } catch (e: Exception) {
            // Dialog is cosmetic; never crash the flow for it.
        }
    }

    private fun styledDialogInput(hintText: String): EditText =
        EditText(this).apply {
            hint = hintText
            setHintTextColor(MUTED)
            setTextColor(TEXT)
            textSize = 15.5f
            background = charcoalButton(20)
            elevation = 0f
            setLayerType(View.LAYER_TYPE_SOFTWARE, null)
            setPadding(dp(21), dp(19), dp(21), dp(19))
        }

    private fun applyDialog(item: WallpaperItem, quality: String = "4K") {
        if (item.isLive) {
            applyLive(item)
            return
        }
        showNeumorphicDialog(
            title = "Apply Wallpaper",
            items = listOf("Set Home", "Set Lock", "Set Both"),
            onItem = { which ->
                when (which) {
                    0 -> setWallpaper(item, WallpaperManager.FLAG_SYSTEM, "Home screen", quality)
                    1 -> setWallpaper(item, WallpaperManager.FLAG_LOCK, "Lock screen", quality)
                    else -> setWallpaper(
                        item,
                        WallpaperManager.FLAG_SYSTEM or WallpaperManager.FLAG_LOCK,
                        "Home + lock screens", quality
                    )
                }
            },
            buttons = listOf(Triple("Cancel", false) {})
        )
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
                    recordDownloadStat(item)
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
        lines.append("Quality: ${if (item.badge == "8K") "8K Ultra HD" else item.badge}")
        if (item.isAmoled) lines.append("\nAMOLED: true black #000000")
        if (item.isLive) lines.append("\nType: Live wallpaper")
        if (item.isRemote) lines.append("\nSource: Online gallery")
        val infoButtons = ArrayList<Triple<String, Boolean, () -> Unit>>()
        if (!item.isSeed && !item.isRemote) {
            infoButtons.add(Triple("Delete", false) { confirmDelete(item) })
        }
        infoButtons.add(Triple("Close", true) {})
        showNeumorphicDialog(
            title = item.title,
            message = lines.toString(),
            buttons = infoButtons
        )
    }

    private fun qualityMaxDim(quality: String): Int = when (quality) {
        "HD" -> 1920
        "8K Ultra HD" -> 7680
        else -> 3840
    }

    /** v1.69: scale to the chosen quality's long edge (8K =
     *  7680, e.g. 3456x7680 portrait). Android may resize when
     *  applying; the saved file stays at the chosen size. */
    private fun transformBitmap(src: Bitmap, quality: String): Bitmap {
        val target = qualityMaxDim(quality)
        val longest = max(src.width, src.height)
        if (longest == target) return src
        val scale = target.toFloat() / longest
        return Bitmap.createScaledBitmap(
            src,
            (src.width * scale).toInt().coerceAtLeast(1),
            (src.height * scale).toInt().coerceAtLeast(1), true
        )
    }

    /** Export: save the original image into the device gallery (Pictures/Nviime Walls). */
    private fun exportWallpaper(
        item: WallpaperItem, quality: String = "4K"
    ) {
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
                // v1.69: chosen quality re-encodes at max quality;
                // untouched 4K original keeps its exact bytes.
                val needsTransform = quality != "4K" || item.badge == "8K"
                val bytes = if (needsTransform) {
                    val decoded = decodeSampled(item, qualityMaxDim(quality))
                        ?: throw IllegalStateException("Could not decode image")
                    val outBmp = transformBitmap(decoded, quality)
                    val baos = java.io.ByteArrayOutputStream()
                    outBmp.compress(Bitmap.CompressFormat.JPEG, 97, baos)
                    if (outBmp !== decoded) outBmp.recycle()
                    decoded.recycle()
                    baos.toByteArray()
                } else openStream(item).use { it.readBytes() }
                val ext = when {
                    bytes.size > 3 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() -> "jpg"
                    bytes.size > 4 && bytes[1] == 'P'.code.toByte() -> "png"
                    else -> "jpg"
                }
                val mime = if (ext == "png") "image/png" else "image/jpeg"
                val suffix = if (quality == "8K Ultra HD") "_8K" else ""
                val name = item.title.replace(Regex("[^A-Za-z0-9_-]"), "_") + suffix + "." + ext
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

    /**
     * v1.77 apply fix: previously the full 3840/7680-tall bitmap was
     * handed to WallpaperManager with a crop Rect and the return
     * value ignored, so OxygenOS could silently reject it while the
     * app toasted "wallpaper set". Now: pre-crop to screen aspect,
     * scale to the wallpaper desired dimensions (never send a
     * 3840/7680 bitmap; the quality choice still governs the
     * Save/Export file), suggest those dimensions, and only toast
     * success when the wallpaper id actually changes. Escalates
     * setBitmap -> setStream -> legacy setBitmap, then falls back
     * to the system wallpaper setter with an honest message.
     */
    private fun setWallpaper(
        item: WallpaperItem, flags: Int, labelText: String,
        quality: String = "4K"
    ) {
        toast("Setting wallpaper…")
        Thread {
            var decoded: Bitmap? = null
            var prepared: Bitmap? = null
            try {
                val wm = WallpaperManager.getInstance(this)
                val dm = resources.displayMetrics
                var targetW = wm.desiredMinimumWidth
                var targetH = wm.desiredMinimumHeight
                if (targetW <= 0 || targetH <= 0) {
                    targetW = dm.widthPixels
                    targetH = dm.heightPixels
                }
                // Safety cap so an oversized desired size can never
                // recreate the silent-reject bug.
                val longestTarget = max(targetW, targetH)
                if (longestTarget > 3200) {
                    val cap = 3200f / longestTarget
                    targetW = (targetW * cap).toInt().coerceAtLeast(1)
                    targetH = (targetH * cap).toInt().coerceAtLeast(1)
                }
                // Speed (v1.77): decode sampled directly to the
                // desired size only — never decode/upscale to
                // 3840/7680 for apply (that was the slowness: full
                // 1728x3840/3456x7680 decode + upscale + huge
                // WallpaperManager transfer). The quality choice
                // still governs the Save/Export file, not apply.
                val decodeDim = max(targetW, targetH)
                decoded = decodeSampled(item, decodeDim)
                    ?: throw IllegalStateException("Could not decode image")
                prepared = prepareWallpaperBitmap(
                    decoded, dm.widthPixels, dm.heightPixels, targetW, targetH
                )
                try {
                    wm.suggestDesiredDimensions(prepared.width, prepared.height)
                } catch (e: Exception) {
                    // Advisory only; setting still proceeds.
                }
                if (applyWallpaperVerified(wm, prepared, flags)) {
                    recordDownloadStat(item)
                    toast("$labelText wallpaper set")
                } else if (openSystemWallpaperSetter(prepared)) {
                    toast("Couldn't set it directly — pick it in the system wallpaper screen")
                } else {
                    toast("Could not set wallpaper on this phone")
                }
            } catch (e: Exception) {
                val bmp = prepared
                if (bmp != null && openSystemWallpaperSetter(bmp)) {
                    toast("Couldn't set it directly — pick it in the system wallpaper screen")
                } else {
                    toast("Could not set wallpaper: ${e.message}")
                }
            } finally {
                // WallpaperManager copies the bitmap before returning,
                // so recycling after the calls is safe.
                try { prepared?.recycle() } catch (e: Exception) {}
                if (decoded !== prepared) {
                    try { decoded?.recycle() } catch (e: Exception) {}
                }
            }
        }.start()
    }

    /** Center-crop to exact screen aspect, then high-quality scale
     *  to fit inside the desired dimensions, ARGB_8888. */
    private fun prepareWallpaperBitmap(
        src: Bitmap, screenW: Int, screenH: Int, targetW: Int, targetH: Int
    ): Bitmap {
        val targetAspect = screenW.toFloat() / screenH.toFloat()
        val srcAspect = src.width.toFloat() / src.height.toFloat()
        val cropW: Int
        val cropH: Int
        if (srcAspect > targetAspect) {
            cropH = src.height
            cropW = (src.height * targetAspect).toInt().coerceIn(1, src.width)
        } else {
            cropW = src.width
            cropH = (src.width / targetAspect).toInt().coerceIn(1, src.height)
        }
        val x = (src.width - cropW) / 2
        val y = (src.height - cropH) / 2
        var bmp = Bitmap.createBitmap(src, x, y, cropW, cropH)
        val scale = minOf(
            targetW.toFloat() / bmp.width,
            targetH.toFloat() / bmp.height
        )
        if (scale != 1f) {
            val scaled = Bitmap.createScaledBitmap(
                bmp,
                (bmp.width * scale).toInt().coerceAtLeast(1),
                (bmp.height * scale).toInt().coerceAtLeast(1),
                true
            )
            if (scaled !== bmp) {
                bmp.recycle()
                bmp = scaled
            }
        }
        if (bmp.config != Bitmap.Config.ARGB_8888) {
            val converted = bmp.copy(Bitmap.Config.ARGB_8888, false)
            if (converted != null && converted !== bmp) {
                bmp.recycle()
                bmp = converted
            }
        }
        return bmp
    }

    private fun wallpaperId(wm: WallpaperManager, flag: Int): Int = try {
        wm.getWallpaperId(flag)
    } catch (e: Exception) {
        -1
    }

    /** True only when every required flag's wallpaper id changed to
     *  a new positive id after the set call. */
    private fun idsChanged(
        wm: WallpaperManager, required: List<Int>, before: Map<Int, Int>
    ): Boolean = required.all { flag ->
        val after = wallpaperId(wm, flag)
        after > 0 && after != before[flag]
    }

    private fun trySetBitmap(
        wm: WallpaperManager, bmp: Bitmap, flagSet: Int, required: List<Int>
    ): Boolean {
        val before = required.associateWith { wallpaperId(wm, it) }
        val result = try {
            wm.setBitmap(bmp, null, true, flagSet)
        } catch (e: Exception) {
            0
        }
        if (idsChanged(wm, required, before)) return true
        // Return value alone is not proof on OxygenOS (the v1.76
        // bug), so a nonzero result with an unchanged id escalates
        // to the next method instead of claiming success.
        return result != 0 && required.all { wallpaperId(wm, it) <= 0 }
    }

    private fun trySetStream(
        wm: WallpaperManager, bmp: Bitmap, flagSet: Int, required: List<Int>
    ): Boolean {
        val before = required.associateWith { wallpaperId(wm, it) }
        val bytes = java.io.ByteArrayOutputStream().use { out ->
            bmp.compress(Bitmap.CompressFormat.JPEG, 97, out)
            out.toByteArray()
        }
        val result = try {
            java.io.ByteArrayInputStream(bytes).use { input ->
                wm.setStream(input, null, true, flagSet)
            }
        } catch (e: Exception) {
            0
        }
        if (idsChanged(wm, required, before)) return true
        return result != 0 && required.all { wallpaperId(wm, it) <= 0 }
    }

    /** Escalating verified apply. Both: combined first, then each
     *  flag separately. Home also gets the legacy plain setBitmap. */
    private fun applyWallpaperVerified(
        wm: WallpaperManager, bmp: Bitmap, flags: Int
    ): Boolean {
        val system = WallpaperManager.FLAG_SYSTEM
        val lock = WallpaperManager.FLAG_LOCK
        val required = when (flags) {
            system -> listOf(system)
            lock -> listOf(lock)
            else -> listOf(system, lock)
        }
        // (a) setBitmap, combined for Both.
        if (trySetBitmap(wm, bmp, flags, required)) return true
        if (required.size > 1) {
            // Combined failed: set each separately, verify each.
            val okByFlag = HashMap<Int, Boolean>()
            for (flag in required) {
                okByFlag[flag] =
                    trySetBitmap(wm, bmp, flag, listOf(flag)) ||
                    trySetStream(wm, bmp, flag, listOf(flag))
            }
            if (okByFlag.values.all { it }) return true
            // Lock verified but home not: legacy call for home.
            if (okByFlag[lock] == true && okByFlag[system] != true) {
                return tryLegacySetBitmap(wm, bmp)
            }
            return false
        }
        // (b) setStream.
        if (trySetStream(wm, bmp, flags, required)) return true
        // (c) legacy plain setBitmap, home only.
        if (flags == system) return tryLegacySetBitmap(wm, bmp)
        return false
    }

    private fun tryLegacySetBitmap(wm: WallpaperManager, bmp: Bitmap): Boolean {
        val before = wallpaperId(wm, WallpaperManager.FLAG_SYSTEM)
        return try {
            @Suppress("DEPRECATION")
            wm.setBitmap(bmp)
            val after = wallpaperId(wm, WallpaperManager.FLAG_SYSTEM)
            (after > 0 && after != before) || after <= 0
        } catch (e: Exception) {
            false
        }
    }

    /** Last resort: hand the prepared image to the system wallpaper
     *  setter via the existing ShareProvider cache URI. */
    private fun openSystemWallpaperSetter(bmp: Bitmap): Boolean {
        return try {
            val dir = File(cacheDir, "share").apply { mkdirs() }
            val dest = File(dir, "apply-wallpaper.jpg")
            dest.outputStream().use { out ->
                bmp.compress(Bitmap.CompressFormat.JPEG, 97, out)
            }
            val uri = Uri.parse(
                "content://com.nviime.walls.files/cache/apply-wallpaper.jpg"
            )
            val intent = Intent(Intent.ACTION_ATTACH_DATA).apply {
                setDataAndType(uri, "image/jpeg")
                putExtra("mimeType", "image/jpeg")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                clipData = ClipData.newUri(contentResolver, "Wallpaper", uri)
            }
            val opened = java.util.concurrent.atomic.AtomicBoolean(false)
            val done = java.util.concurrent.CountDownLatch(1)
            runOnUiThread {
                try {
                    startActivity(intent)
                    opened.set(true)
                } catch (e: Exception) {
                    opened.set(false)
                } finally {
                    done.countDown()
                }
            }
            // runOnUiThread posts async from this worker thread.
            done.await(2, java.util.concurrent.TimeUnit.SECONDS)
            opened.get()
        } catch (e: Exception) {
            false
        }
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
        showNeumorphicDialog(
            title = "Delete wallpaper?",
            message = "\"${item.title}\" will be removed from this phone.",
            buttons = listOf(
                Triple("Cancel", false) {},
                Triple("Delete", true) {
                    Thread {
                        try {
                            item.file?.delete()
                            items = items.filter { it.key != item.key }
                            if (favorites.remove(item.favId)) saveFavorites()
                            saveMetadata()
                            thumbCache.snapshot().keys.filter { it.startsWith(item.key) }.forEach { thumbCache.remove(it) }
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
            )
        )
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
        val input = styledDialogInput("Title").apply {
            setText(suggestedTitle)
            setSelection(text.length)
        }
        showNeumorphicDialog(
            title = "Upload wallpaper",
            message = "Original HD/4K/8K file is kept untouched and shared online.",
            content = input,
            buttons = listOf(
                Triple("Cancel", false) {},
                Triple("Next", true) {
                    val title = input.text.toString().trim().ifEmpty { suggestedTitle }
                    showNeumorphicDialog(
                        title = "Choose a section",
                        items = CATEGORIES,
                        onItem = { which ->
                            saveUpload(uri, displayName, title, CATEGORIES[which])
                        },
                        buttons = listOf(Triple("Cancel", false) {})
                    )
                }
            )
        )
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
        val input = styledDialogInput("https://example.com/wallpaper.jpg").apply {
            inputType = android.text.InputType.TYPE_TEXT_VARIATION_URI
        }
        showNeumorphicDialog(
            title = "Import from link",
            message = "Paste a direct image link. The original file is downloaded untouched.",
            content = input,
            buttons = listOf(
                Triple("Cancel", false) {},
                Triple("Import", true) {
                    val url = input.text.toString().trim()
                    if (url.isEmpty()) {
                        toast("Paste an image link first")
                    } else {
                        downloadFromLink(url)
                    }
                }
            )
        )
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
