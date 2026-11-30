package com.dreamcam.app

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.nio.ByteBuffer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import kotlin.random.Random

enum class DreamMood(
    val label: String,
    val warmR: Float,
    val warmG: Float,
    val coolB: Float,
    val glowAlpha: Int,
    val fadeLift: Float,
    val grainStrength: Int,
    val leakChance: Float,
    val previewTint: Long
) {
    GOLDEN_HAZE(
        label = "Golden Haze",
        warmR = 1.07f, warmG = 1.02f, coolB = 0.79f,
        glowAlpha = 80, fadeLift = 12f, grainStrength = 16, leakChance = 0.50f,
        previewTint = 0x22FFD54F
    ),
    CREAM_DREAM(
        label = "Cream Dream",
        warmR = 1.04f, warmG = 1.02f, coolB = 0.87f,
        glowAlpha = 100, fadeLift = 18f, grainStrength = 11, leakChance = 0.35f,
        previewTint = 0x24FFE8A3
    ),
    AMBER_DUSK(
        label = "Amber Dusk",
        warmR = 1.10f, warmG = 0.99f, coolB = 0.73f,
        glowAlpha = 70, fadeLift = 10f, grainStrength = 22, leakChance = 0.65f,
        previewTint = 0x26FFA726
    ),
    SUNLIT_GOLD(
        label = "Sunlit Gold",
        warmR = 1.08f, warmG = 1.03f, coolB = 0.75f,
        glowAlpha = 60, fadeLift = 8f, grainStrength = 13, leakChance = 0.40f,
        previewTint = 0x20FFCA28
    )
}

data class SceneReading(
    val brightness: Float,
    val contrast: Float,
    val motionDelta: Float,
    val suggestedMood: DreamMood,
    val thought: String,
    val isSteadyAndLit: Boolean
)

object DreamEngine {

    fun analyzeLuma(
        yBuffer: ByteBuffer,
        prevSample: IntArray?
    ): Pair<SceneReading, IntArray> {
        val totalBytes = yBuffer.remaining()
        val sampleCount = 256
        val sample = IntArray(sampleCount)

        if (totalBytes <= 0) {
            return Pair(
                SceneReading(128f, 30f, 0f, DreamMood.GOLDEN_HAZE, "Reading light...", false),
                sample
            )
        }

        val step = max(1, totalBytes / sampleCount)
        var sum = 0.0
        var sumSq = 0.0
        var diffSum = 0.0

        for (i in 0 until sampleCount) {
            val idx = min(i * step, totalBytes - 1)
            val luma = yBuffer.get(idx).toInt() and 0xFF
            sample[i] = luma
            sum += luma
            sumSq += luma * luma
            if (prevSample != null && prevSample.size == sampleCount) {
                diffSum += abs(luma - prevSample[i])
            }
        }

        val mean = (sum / sampleCount).toFloat()
        val variance = max(0.0, (sumSq / sampleCount) - (mean * mean))
        val contrast = sqrt(variance).toFloat()
        val motion = if (prevSample != null) (diffSum / sampleCount).toFloat() else 25f

        val (mood, thought) = when {
            mean < 72f -> DreamMood.AMBER_DUSK to "Moody light • Amber grain"
            mean > 172f -> DreamMood.CREAM_DREAM to "Bright sun • Soft pastel haze"
            contrast > 54f -> DreamMood.SUNLIT_GOLD to "Crisp light • Nostalgic gold"
            else -> DreamMood.GOLDEN_HAZE to "Balanced • Dreamy yellow glow"
        }

        val steadyAndLit = motion < 7.5f && mean in 38f..230f
        return Pair(
            SceneReading(mean, contrast, motion, mood, thought, steadyAndLit),
            sample
        )
    }

    fun processDreamPhoto(
        source: Bitmap,
        rotationDegrees: Int,
        isFrontCamera: Boolean,
        mood: DreamMood,
        addDateStamp: Boolean
    ): Bitmap {
        val oriented = orientAndScale(source, rotationDegrees, isFrontCamera, maxDimension = 2200)
        val w = oriented.width
        val h = oriented.height

        val output = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)

        // 1. Warm yellowish vintage color grade + lifted matte blacks
        val contrast = 0.95f
        val translate = (-0.5f * contrast + 0.5f) * 255f
        val filmMatrix = ColorMatrix(
            floatArrayOf(
                mood.warmR * contrast, 0.02f, 0f, 0f, translate + mood.fadeLift,
                0.01f, mood.warmG * contrast, 0f, 0f, translate + mood.fadeLift * 0.85f,
                0f, 0.01f, mood.coolB * contrast, 0f, translate + mood.fadeLift * 0.30f,
                0f, 0f, 0f, 1f, 0f
            )
        )
        val gradePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            colorFilter = ColorMatrixColorFilter(filmMatrix)
        }
        canvas.drawBitmap(oriented, 0f, 0f, gradePaint)

        // 2. Dreamy halation / soft highlight glow (offline Pro-Mist effect)
        val glowW = max(16, w / 22)
        val glowH = max(16, h / 22)
        val tiny = Bitmap.createScaledBitmap(output, glowW, glowH, true)
        val glowHighlights = Bitmap.createBitmap(glowW, glowH, Bitmap.Config.ARGB_8888)
        val glowCanvas = Canvas(glowHighlights)
        val highlightMatrix = ColorMatrix(
            floatArrayOf(
                1.65f, 0f, 0f, 0f, -145f,
                0f, 1.55f, 0f, 0f, -145f,
                0f, 0f, 1.15f, 0f, -145f,
                0f, 0f, 0f, 1f, 0f
            )
        )
        glowCanvas.drawBitmap(
            tiny, 0f, 0f,
            Paint().apply { colorFilter = ColorMatrixColorFilter(highlightMatrix) }
        )
        val bloomPaint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
            alpha = mood.glowAlpha
            xfermode = PorterDuffXfermode(PorterDuff.Mode.SCREEN)
        }
        val destRect = android.graphics.Rect(0, 0, w, h)
        canvas.drawBitmap(glowHighlights, null, destRect, bloomPaint)
        tiny.recycle()
        glowHighlights.recycle()

        // 3. Organic film light leak ("own mind" subtle random touch)
        if (Random.nextFloat() < mood.leakChance) {
            val leftSide = Random.nextBoolean()
            val cx = if (leftSide) w * Random.nextFloat() * 0.15f else w * (0.85f + Random.nextFloat() * 0.15f)
            val cy = h * (0.15f + Random.nextFloat() * 0.70f)
            val radius = max(w, h) * (0.35f + Random.nextFloat() * 0.25f)
            val leakPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(
                    cx, cy, radius,
                    intArrayOf(
                        Color.argb(65, 255, 165, 60),
                        Color.argb(30, 255, 210, 95),
                        Color.TRANSPARENT
                    ),
                    floatArrayOf(0f, 0.45f, 1f),
                    Shader.TileMode.CLAMP
                )
                xfermode = PorterDuffXfermode(PorterDuff.Mode.SCREEN)
            }
            canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), leakPaint)
        }

        // 4. Gentle vintage vignette
        val vignettePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                w / 2f, h / 2f, max(w, h) * 0.72f,
                intArrayOf(Color.TRANSPARENT, Color.TRANSPARENT, Color.argb(95, 24, 16, 8)),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), vignettePaint)

        // 5. Fast tiled analog film grain
        val grainTile = createGrainTile(256, mood.grainStrength)
        val grainPaint = Paint().apply {
            shader = BitmapShader(grainTile, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
            alpha = 46
        }
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), grainPaint)
        grainTile.recycle()

        // 6. Optional retro amber date stamp
        if (addDateStamp) {
            val stamp = SimpleDateFormat("''yy MM dd", Locale.US).format(Date())
            val textSizePx = max(w, h) * 0.032f
            val stampPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(255, 174, 58)
                textSize = textSizePx
                typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                letterSpacing = 0.14f
                setShadowLayer(textSizePx * 0.28f, 0f, 0f, Color.argb(210, 255, 90, 20))
            }
            val textWidth = stampPaint.measureText(stamp)
            val marginX = w * 0.055f
            val marginY = h * 0.055f
            canvas.drawText(stamp, w - textWidth - marginX, h - marginY, stampPaint)
        }

        if (oriented !== source) {
            oriented.recycle()
        }
        return output
    }

    fun saveToGallery(context: Context, bitmap: Bitmap): Boolean {
        val filename = "DREAM_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())}.jpg"
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, filename)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/DreamCam")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
        }

        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return false
        return try {
            resolver.openOutputStream(uri)?.use { stream ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 94, stream)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            }
            true
        } catch (_: Exception) {
            resolver.delete(uri, null, null)
            false
        }
    }

    private fun orientAndScale(
        source: Bitmap,
        rotationDegrees: Int,
        mirror: Boolean,
        maxDimension: Int
    ): Bitmap {
        val matrix = Matrix()
        if (rotationDegrees != 0) {
            matrix.postRotate(rotationDegrees.toFloat())
        }
        if (mirror) {
            matrix.postScale(-1f, 1f)
        }
        val longest = max(source.width, source.height)
        if (longest > maxDimension) {
            val scale = maxDimension.toFloat() / longest.toFloat()
            matrix.postScale(scale, scale)
        }
        return Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
    }

    private fun createGrainTile(size: Int, strength: Int): Bitmap {
        val pixels = IntArray(size * size)
        val rng = Random(System.currentTimeMillis())
        for (i in pixels.indices) {
            val delta = rng.nextInt(-strength, strength + 1)
            val v = (128 + delta * 3).coerceIn(0, 255)
            pixels[i] = Color.argb(255, v, (v * 0.96f).toInt(), (v * 0.88f).toInt())
        }
        return Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888)
    }
}
