package com.nviime.walls

import android.content.Context
import android.graphics.Color
import android.media.MediaPlayer
import android.service.wallpaper.WallpaperService
import android.view.SurfaceHolder
import java.io.File

/**
 * Live wallpaper engine: loops the video the user picked in the app
 * (path stored in prefs "live_video_path" by MainActivity.applyLive).
 * Muted, center-crop via MediaPlayer video scaling, pauses when the
 * wallpaper is not visible.
 */
class LiveWallpaperService : WallpaperService() {

    override fun onCreateEngine(): Engine = LiveEngine()

    inner class LiveEngine : Engine() {
        private var player: MediaPlayer? = null
        private var visible = false
        private var surfaceReady = false

        override fun onSurfaceCreated(holder: SurfaceHolder) {
            super.onSurfaceCreated(holder)
            surfaceReady = true
            startPlayer(holder)
        }

        override fun onSurfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
            super.onSurfaceChanged(holder, format, width, height)
            if (player == null) startPlayer(holder)
        }

        override fun onSurfaceDestroyed(holder: SurfaceHolder) {
            surfaceReady = false
            stopPlayer()
            super.onSurfaceDestroyed(holder)
        }

        override fun onVisibilityChanged(isVisible: Boolean) {
            visible = isVisible
            try {
                if (isVisible) {
                    if (player == null && surfaceReady) startPlayer(surfaceHolder)
                    else player?.start()
                } else {
                    player?.pause()
                }
            } catch (e: Exception) {
                // Player may be mid-release; next visibility change retries.
            }
        }

        override fun onDestroy() {
            stopPlayer()
            super.onDestroy()
        }

        private fun videoFile(): File? {
            val path = getSharedPreferences("nviime_walls_ui", Context.MODE_PRIVATE)
                .getString("live_video_path", null)
            val f = path?.let { File(it) }
            return if (f != null && f.isFile && f.length() > 0) f else null
        }

        private fun startPlayer(holder: SurfaceHolder) {
            stopPlayer()
            val file = videoFile()
            if (file == null) {
                // No video chosen yet: paint the app teal so preview is clean.
                try {
                    val canvas = holder.lockCanvas()
                    if (canvas != null) {
                        canvas.drawColor(0xFF0A3532.toInt())
                        holder.unlockCanvasAndPost(canvas)
                    }
                } catch (e: Exception) {
                    // Surface may already be gone.
                }
                return
            }
            try {
                player = MediaPlayer().apply {
                    setSurface(holder.surface)
                    setDataSource(file.absolutePath)
                    isLooping = true
                    setVolume(0f, 0f)
                    // Center-crop fill: scale video to cover the screen.
                    setVideoScalingMode(MediaPlayer.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING)
                    setOnPreparedListener { mp ->
                        try {
                            if (visible || isPreview) mp.start()
                        } catch (e: Exception) {
                            // Ignore start races.
                        }
                    }
                    setOnErrorListener { _, _, _ -> true }
                    prepareAsync()
                }
            } catch (e: Exception) {
                stopPlayer()
            }
        }

        private fun stopPlayer() {
            try {
                player?.stop()
            } catch (e: Exception) {
                // Already stopped/released.
            }
            try {
                player?.release()
            } catch (e: Exception) {
                // Ignore.
            }
            player = null
        }
    }
}
