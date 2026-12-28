package com.nviime.walls

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.view.View

/** Icon kinds for the app's single drawn icon set. */
enum class IconKind {
    HOME, GRID, HEART, PLUS, SEARCH, REFRESH, BACK, SHARE, TRASH, DOWNLOAD, CHEVRON_RIGHT,
    IMAGE, LAYERS, LAYERS_OUTLINE, TOGGLES, SPARKLE, COMPASS, PERSON, INFO, SEND,
    GITHUB, TELEGRAM, YOUTUBE, TIKTOK, EYE
}

/**
 * Clean rounded line icon, drawn with Canvas paths on a 24-unit grid so every
 * icon shares stroke weight, caps/joins and optical size. [filled] fills the
 * heart, or one square of the grid, for selected/favorited states.
 */
class IconView(
    context: Context,
    private val kind: IconKind,
    color: Int,
    filled: Boolean = false,
    private val strokeUnits: Float = 2.0f
) : View(context) {

    var iconColor: Int = color
        set(value) {
            field = value
            invalidate()
        }

    var filled: Boolean = filled
        set(value) {
            field = value
            invalidate()
        }

    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val fallback = (24 * resources.displayMetrics.density).toInt()
        setMeasuredDimension(
            resolveSize(fallback, widthMeasureSpec),
            resolveSize(fallback, heightMeasureSpec)
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val size = minOf(width, height).toFloat()
        if (size <= 0f) return
        val s = size / 24f
        canvas.save()
        canvas.translate((width - size) / 2f, (height - size) / 2f)
        canvas.scale(s, s)
        strokePaint.color = iconColor
        strokePaint.strokeWidth = strokeUnits
        fillPaint.color = iconColor
        when (kind) {
            IconKind.HOME -> drawHome(canvas)
            IconKind.GRID -> drawGrid(canvas)
            IconKind.HEART -> drawHeart(canvas)
            IconKind.PLUS -> {
                canvas.drawLine(12f, 5.5f, 12f, 18.5f, strokePaint)
                canvas.drawLine(5.5f, 12f, 18.5f, 12f, strokePaint)
            }
            IconKind.SEARCH -> {
                canvas.drawCircle(10.8f, 10.8f, 6.3f, strokePaint)
                canvas.drawLine(15.6f, 15.6f, 20.2f, 20.2f, strokePaint)
            }
            IconKind.REFRESH -> {
                canvas.drawArc(RectF(4.2f, 4.2f, 19.8f, 19.8f), 28f, 292f, false, strokePaint)
                val arrow = Path().apply {
                    moveTo(20.4f, 3.6f)
                    lineTo(20.4f, 8.8f)
                    lineTo(15.2f, 8.8f)
                }
                canvas.drawPath(arrow, strokePaint)
            }
            IconKind.BACK -> {
                canvas.drawLine(19.5f, 12f, 5.2f, 12f, strokePaint)
                val head = Path().apply {
                    moveTo(11f, 5.8f)
                    lineTo(4.8f, 12f)
                    lineTo(11f, 18.2f)
                }
                canvas.drawPath(head, strokePaint)
            }
            IconKind.SHARE -> {
                val box = Path().apply {
                    moveTo(4.8f, 12.5f)
                    lineTo(4.8f, 18.6f)
                    quadTo(4.8f, 20f, 6.2f, 20f)
                    lineTo(17.8f, 20f)
                    quadTo(19.2f, 20f, 19.2f, 18.6f)
                    lineTo(19.2f, 12.5f)
                }
                canvas.drawPath(box, strokePaint)
                canvas.drawLine(12f, 15.2f, 12f, 4.6f, strokePaint)
                val head = Path().apply {
                    moveTo(7.6f, 8.8f)
                    lineTo(12f, 4.4f)
                    lineTo(16.4f, 8.8f)
                }
                canvas.drawPath(head, strokePaint)
            }
            IconKind.TRASH -> {
                canvas.drawLine(4.6f, 6.6f, 19.4f, 6.6f, strokePaint)
                val body = Path().apply {
                    moveTo(6.6f, 6.6f)
                    lineTo(7.5f, 18.7f)
                    quadTo(7.6f, 20f, 8.9f, 20f)
                    lineTo(15.1f, 20f)
                    quadTo(16.4f, 20f, 16.5f, 18.7f)
                    lineTo(17.4f, 6.6f)
                }
                canvas.drawPath(body, strokePaint)
                val handle = Path().apply {
                    moveTo(9.6f, 6.6f)
                    lineTo(9.6f, 5f)
                    quadTo(9.6f, 3.9f, 10.7f, 3.9f)
                    lineTo(13.3f, 3.9f)
                    quadTo(14.4f, 3.9f, 14.4f, 5f)
                    lineTo(14.4f, 6.6f)
                }
                canvas.drawPath(handle, strokePaint)
                canvas.drawLine(10.1f, 10.2f, 10.4f, 16.4f, strokePaint)
                canvas.drawLine(13.9f, 10.2f, 13.6f, 16.4f, strokePaint)
            }
            IconKind.DOWNLOAD -> {
                canvas.drawLine(12f, 4.2f, 12f, 14.8f, strokePaint)
                val head = Path().apply {
                    moveTo(7.2f, 10.2f)
                    lineTo(12f, 15f)
                    lineTo(16.8f, 10.2f)
                }
                canvas.drawPath(head, strokePaint)
                val tray = Path().apply {
                    moveTo(4.6f, 16.2f)
                    lineTo(4.6f, 18.6f)
                    quadTo(4.6f, 20f, 6f, 20f)
                    lineTo(18f, 20f)
                    quadTo(19.4f, 20f, 19.4f, 18.6f)
                    lineTo(19.4f, 16.2f)
                }
                canvas.drawPath(tray, strokePaint)
            }
            IconKind.SPARKLE -> drawSparkle(canvas)
            IconKind.COMPASS -> {
                canvas.drawCircle(12f, 12f, 8.6f, strokePaint)
                // Outline leaf needle, diagonal like the photo.
                val needle = Path().apply {
                    moveTo(16.1f, 7.9f)
                    lineTo(13.3f, 13.3f)
                    lineTo(7.9f, 16.1f)
                    lineTo(10.7f, 10.7f)
                    close()
                }
                canvas.drawPath(needle, strokePaint)
                canvas.drawCircle(12f, 12f, 0.9f, fillPaint)
            }
            IconKind.PERSON -> {
                canvas.drawCircle(12f, 8.2f, 3.7f, strokePaint)
                val shoulders = Path().apply {
                    moveTo(4.8f, 20.2f)
                    cubicTo(5.6f, 16.4f, 8.6f, 14.6f, 12f, 14.6f)
                    cubicTo(15.4f, 14.6f, 18.4f, 16.4f, 19.2f, 20.2f)
                }
                canvas.drawPath(shoulders, strokePaint)
            }
            IconKind.INFO -> {
                canvas.drawCircle(12f, 12f, 8.6f, strokePaint)
                canvas.drawCircle(12f, 8f, 1.25f, fillPaint)
                canvas.drawLine(12f, 11.2f, 12f, 16.4f, strokePaint)
            }
            IconKind.SEND -> {
                val plane = Path().apply {
                    moveTo(20.4f, 3.6f)
                    lineTo(10.8f, 13.2f)
                    moveTo(20.4f, 3.6f)
                    lineTo(14.2f, 20.4f)
                    lineTo(10.8f, 13.2f)
                    lineTo(3.6f, 10.2f)
                    close()
                }
                canvas.drawPath(plane, strokePaint)
            }
            IconKind.IMAGE -> drawImage(canvas)
            IconKind.LAYERS -> drawLayers(canvas)
            IconKind.LAYERS_OUTLINE -> drawLayersOutline(canvas)
            IconKind.TOGGLES -> drawToggles(canvas)
            IconKind.GITHUB -> drawGithub(canvas)
            IconKind.TELEGRAM -> drawTelegram(canvas)
            IconKind.YOUTUBE -> drawYoutube(canvas)
            IconKind.TIKTOK -> drawTiktok(canvas)
            IconKind.EYE -> {
                // Almond eye outline + iris, same rounded stroke style.
                val eye = Path().apply {
                    moveTo(2.8f, 12f)
                    cubicTo(5.6f, 6.8f, 8.6f, 4.9f, 12f, 4.9f)
                    cubicTo(15.4f, 4.9f, 18.4f, 6.8f, 21.2f, 12f)
                    cubicTo(18.4f, 17.2f, 15.4f, 19.1f, 12f, 19.1f)
                    cubicTo(8.6f, 19.1f, 5.6f, 17.2f, 2.8f, 12f)
                    close()
                }
                canvas.drawPath(eye, strokePaint)
                canvas.drawCircle(12f, 12f, 3.4f, strokePaint)
                canvas.drawCircle(12f, 12f, 1.1f, fillPaint)
            }
            IconKind.CHEVRON_RIGHT -> {
                val chevron = Path().apply {
                    moveTo(9.2f, 5.4f)
                    lineTo(15.8f, 12f)
                    lineTo(9.2f, 18.6f)
                }
                canvas.drawPath(chevron, strokePaint)
            }
        }
        canvas.restore()
    }

    /** GitHub mark, simplified to the set's line style: round head,
     *  two cat ears, eyes, and the little tail curl at the bottom. */
    private fun drawGithub(canvas: Canvas) {
        val head = Path().apply {
            moveTo(6.2f, 5.4f)
            lineTo(5.4f, 9.2f)
            cubicTo(4.5f, 10.6f, 4.2f, 12.2f, 4.6f, 13.8f)
            cubicTo(5.1f, 16.2f, 7.2f, 17.8f, 9.6f, 18.4f)
            lineTo(9.6f, 20.2f)
            cubicTo(9.6f, 20.8f, 10.2f, 21f, 10.7f, 20.6f)
            cubicTo(11.4f, 20f, 12.6f, 20f, 13.3f, 20.6f)
            cubicTo(13.8f, 21f, 14.4f, 20.8f, 14.4f, 20.2f)
            lineTo(14.4f, 18.4f)
            cubicTo(16.8f, 17.8f, 18.9f, 16.2f, 19.4f, 13.8f)
            cubicTo(19.8f, 12.2f, 19.5f, 10.6f, 18.6f, 9.2f)
            lineTo(17.8f, 5.4f)
            cubicTo(15.9f, 6f, 14.2f, 6.8f, 12f, 6.8f)
            cubicTo(9.8f, 6.8f, 8.1f, 6f, 6.2f, 5.4f)
            close()
        }
        canvas.drawPath(head, strokePaint)
        canvas.drawCircle(9.3f, 12.6f, 1.05f, fillPaint)
        canvas.drawCircle(14.7f, 12.6f, 1.05f, fillPaint)
        val smile = Path().apply {
            arcTo(RectF(9.8f, 13.4f, 14.2f, 17f), 30f, 120f)
        }
        canvas.drawPath(smile, strokePaint)
    }

    /** Telegram: paper plane inside a circle. */
    private fun drawTelegram(canvas: Canvas) {
        canvas.drawCircle(12f, 12f, 8.6f, strokePaint)
        val plane = Path().apply {
            moveTo(17.4f, 7f)
            lineTo(7.2f, 11f)
            lineTo(10.4f, 12.4f)
            lineTo(11.6f, 16.4f)
            lineTo(13.8f, 13.8f)
            lineTo(16.2f, 15.6f)
            close()
        }
        canvas.drawPath(plane, fillPaint)
    }

    /** YouTube: rounded screen with a filled play triangle. */
    private fun drawYoutube(canvas: Canvas) {
        canvas.drawRoundRect(RectF(3.4f, 6.2f, 20.6f, 17.8f), 4.2f, 4.2f, strokePaint)
        val play = Path().apply {
            moveTo(10.2f, 9.4f)
            lineTo(15.6f, 12f)
            lineTo(10.2f, 14.6f)
            close()
        }
        canvas.drawPath(play, fillPaint)
    }

    /** TikTok: musical note with the flag curling at the top. */
    private fun drawTiktok(canvas: Canvas) {
        val stem = Path().apply {
            moveTo(15.2f, 4.2f)
            lineTo(15.2f, 15.6f)
            cubicTo(15.2f, 18f, 13.4f, 19.8f, 11f, 19.8f)
            cubicTo(8.6f, 19.8f, 6.8f, 18f, 6.8f, 15.8f)
            cubicTo(6.8f, 13.4f, 8.8f, 11.8f, 11.2f, 12f)
        }
        canvas.drawPath(stem, strokePaint)
        val flag = Path().apply {
            moveTo(15.2f, 4.2f)
            cubicTo(15.8f, 6.6f, 17.4f, 8.2f, 19.8f, 8.6f)
        }
        canvas.drawPath(flag, strokePaint)
    }

    private fun drawSparkle(canvas: Canvas) {
        fun star(cx: Float, cy: Float, r: Float): Path = Path().apply {
            moveTo(cx, cy - r)
            quadTo(cx + r * 0.16f, cy - r * 0.16f, cx + r, cy)
            quadTo(cx + r * 0.16f, cy + r * 0.16f, cx, cy + r)
            quadTo(cx - r * 0.16f, cy + r * 0.16f, cx - r, cy)
            quadTo(cx - r * 0.16f, cy - r * 0.16f, cx, cy - r)
            close()
        }
        canvas.drawPath(star(10.8f, 12.2f, 7.4f), strokePaint)
        canvas.drawPath(star(18.4f, 5.4f, 2.6f), fillPaint)
    }

    private fun drawHome(canvas: Canvas) {
        // Exactly the circled reference icon (v1.13): one rounded
        // house/pentagon outline — soft rounded point at top, rounded
        // shoulders sloping to vertical-ish sides, rounded bottom
        // corners, small smile arc inside near the bottom. No door,
        // no chimney, no eaves notch, no base line.
        val house = Path().apply {
            moveTo(12f, 3.7f)
            // Right shoulder: rounded apex sloping down to the side.
            cubicTo(13.6f, 4.9f, 17.2f, 8.0f, 19.3f, 10.1f)
            quadTo(19.8f, 10.7f, 19.8f, 11.6f)
            lineTo(19.8f, 17.9f)
            quadTo(19.8f, 20.1f, 17.6f, 20.1f)
            lineTo(6.4f, 20.1f)
            quadTo(4.2f, 20.1f, 4.2f, 17.9f)
            lineTo(4.2f, 11.6f)
            quadTo(4.2f, 10.7f, 4.7f, 10.1f)
            cubicTo(6.8f, 8.0f, 10.4f, 4.9f, 12f, 3.7f)
            close()
        }
        canvas.drawPath(house, strokePaint)
        val smile = Path().apply {
            arcTo(RectF(9.5f, 13.7f, 14.5f, 18.5f), 28f, 124f)
        }
        canvas.drawPath(smile, strokePaint)
    }

    private fun drawGrid(canvas: Canvas) {
        val cells = listOf(
            RectF(4.5f, 4.5f, 10.7f, 10.7f),
            RectF(13.3f, 4.5f, 19.5f, 10.7f),
            RectF(4.5f, 13.3f, 10.7f, 19.5f),
            RectF(13.3f, 13.3f, 19.5f, 19.5f)
        )
        cells.forEach { rect ->
            if (filled) {
                canvas.drawRoundRect(rect, 1.9f, 1.9f, fillPaint)
            } else {
                canvas.drawRoundRect(rect, 1.9f, 1.9f, strokePaint)
            }
        }
    }

    private val clearPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
    }
    private val clearStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
    }

    /** Filled gallery icon: rounded square, mountain + sun cut out. */
    private fun drawImage(canvas: Canvas) {
        val layer = canvas.saveLayer(0f, 0f, 24f, 24f, null)
        canvas.drawRoundRect(RectF(3.6f, 3.6f, 20.4f, 20.4f), 4.6f, 4.6f, fillPaint)
        val mountain = Path().apply {
            moveTo(3.6f, 19.2f)
            lineTo(9.2f, 12.4f)
            lineTo(12.6f, 15.9f)
            lineTo(15.2f, 13.4f)
            lineTo(20.4f, 18.6f)
            lineTo(20.4f, 20.4f)
            lineTo(3.6f, 20.4f)
            close()
        }
        canvas.drawPath(mountain, clearPaint)
        canvas.drawCircle(16.6f, 8.2f, 1.7f, clearPaint)
        canvas.restoreToCount(layer)
    }

    /** Filled layers icon: stacked rounded squares, diagonal stripes cut out of the front one. */
    private fun drawLayers(canvas: Canvas) {
        // Back square, offset down-left.
        canvas.drawRoundRect(RectF(3.4f, 8.6f, 15.4f, 20.6f), 3.2f, 3.2f, fillPaint)
        val layer = canvas.saveLayer(0f, 0f, 24f, 24f, null)
        canvas.drawRoundRect(RectF(8.6f, 3.4f, 20.6f, 15.4f), 3.2f, 3.2f, fillPaint)
        clearStroke.strokeWidth = 1.9f
        var x = 6.5f
        while (x < 21f) {
            canvas.drawLine(x, 16.5f, x + 7.5f, 2.5f, clearStroke)
            x += 4.4f
        }
        canvas.restoreToCount(layer)
    }

    /** Outline stacked-layers glyph for the Apply Wallpaper pill: top
     *  diamond plus two layer chevrons under it, all stroked. */
    private fun drawLayersOutline(canvas: Canvas) {
        val diamond = Path().apply {
            moveTo(12f, 3.6f)
            lineTo(20.4f, 8.3f)
            lineTo(12f, 13f)
            lineTo(3.6f, 8.3f)
            close()
        }
        canvas.drawPath(diamond, strokePaint)
        val layer1 = Path().apply {
            moveTo(4.4f, 12.5f)
            lineTo(12f, 16.8f)
            lineTo(19.6f, 12.5f)
        }
        canvas.drawPath(layer1, strokePaint)
        val layer2 = Path().apply {
            moveTo(4.4f, 16.3f)
            lineTo(12f, 20.6f)
            lineTo(19.6f, 16.3f)
        }
        canvas.drawPath(layer2, strokePaint)
    }

    /** Toggles icon: two pill switches stacked, dots on opposite sides. */
    private fun drawToggles(canvas: Canvas) {
        // Top switch: outline pill, filled dot right.
        strokePaint.strokeWidth = 1.9f
        canvas.drawRoundRect(RectF(3.8f, 4.6f, 20.2f, 10.6f), 3f, 3f, strokePaint)
        canvas.drawCircle(17.2f, 7.6f, 1.9f, fillPaint)
        // Bottom switch: filled pill, dot cut out left.
        val layer = canvas.saveLayer(0f, 0f, 24f, 24f, null)
        canvas.drawRoundRect(RectF(3.8f, 13.4f, 20.2f, 19.4f), 3f, 3f, fillPaint)
        canvas.drawCircle(6.8f, 16.4f, 1.9f, clearPaint)
        canvas.restoreToCount(layer)
    }

    private fun drawHeart(canvas: Canvas) {
        val heart = Path().apply {
            moveTo(12f, 20.1f)
            cubicTo(6.1f, 16.4f, 3.9f, 13.2f, 3.9f, 9.9f)
            cubicTo(3.9f, 7.2f, 5.9f, 5.2f, 8.3f, 5.2f)
            cubicTo(9.9f, 5.2f, 11.2f, 6.1f, 12f, 7.3f)
            cubicTo(12.8f, 6.1f, 14.1f, 5.2f, 15.7f, 5.2f)
            cubicTo(18.1f, 5.2f, 20.1f, 7.2f, 20.1f, 9.9f)
            cubicTo(20.1f, 13.2f, 17.9f, 16.4f, 12f, 20.1f)
            close()
        }
        if (filled) {
            canvas.drawPath(heart, fillPaint)
        } else {
            canvas.drawPath(heart, strokePaint)
        }
    }
}
