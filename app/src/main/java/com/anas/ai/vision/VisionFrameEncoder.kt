package com.anas.ai.vision

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import androidx.camera.core.ImageProxy
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * ক্যামেরা, গ্যালারি এবং স্ক্রিনশট থেকে প্রাপ্ত ছবিকে নিরাপদ রেজল্যুশনে
 * স্কেল-ডাউন ও JPEG কম্প্রেস করে Gemini Live-এর উপযোগী বাইট অ্যারেতে রূপান্তর করে।
 */
object VisionFrameEncoder {

    const val DEFAULT_LIVE_MAX_DIM = 768
    const val DEFAULT_STILL_MAX_DIM = 1024
    const val DEFAULT_JPEG_QUALITY = 70

    fun computeResizeDimensions(width: Int, height: Int, maxDim: Int): Pair<Int, Int> {
        if (width <= 0 || height <= 0 || maxDim <= 0) return width.coerceAtLeast(1) to height.coerceAtLeast(1)
        val longest = max(width, height)
        if (longest <= maxDim) return width to height
        val scale = maxDim.toFloat() / longest.toFloat()
        val outW = (width * scale).roundToInt().coerceAtLeast(1)
        val outH = (height * scale).roundToInt().coerceAtLeast(1)
        return outW to outH
    }

    fun encodeBitmapToJpeg(
        bitmap: Bitmap,
        maxDim: Int = DEFAULT_LIVE_MAX_DIM,
        quality: Int = DEFAULT_JPEG_QUALITY
    ): ByteArray {
        val (targetW, targetH) = computeResizeDimensions(bitmap.width, bitmap.height, maxDim)
        val scaled = if (targetW != bitmap.width || targetH != bitmap.height) {
            Bitmap.createScaledBitmap(bitmap, targetW, targetH, true)
        } else {
            bitmap
        }
        return try {
            ByteArrayOutputStream().use { baos ->
                scaled.compress(Bitmap.CompressFormat.JPEG, quality.coerceIn(30, 95), baos)
                baos.toByteArray()
            }
        } finally {
            if (scaled !== bitmap) scaled.recycle()
        }
    }

    fun imageProxyToJpeg(
        image: ImageProxy,
        maxDim: Int = DEFAULT_LIVE_MAX_DIM,
        quality: Int = DEFAULT_JPEG_QUALITY
    ): ByteArray? {
        return try {
            val rawBmp = image.toBitmap()
            val rot = image.imageInfo.rotationDegrees
            val oriented = if (rot != 0) {
                val matrix = Matrix().apply { postRotate(rot.toFloat()) }
                val rotated = Bitmap.createBitmap(rawBmp, 0, 0, rawBmp.width, rawBmp.height, matrix, true)
                if (rotated !== rawBmp) rawBmp.recycle()
                rotated
            } else {
                rawBmp
            }
            try {
                encodeBitmapToJpeg(oriented, maxDim = maxDim, quality = quality)
            } finally {
                oriented.recycle()
            }
        } catch (_: Throwable) {
            null
        } finally {
            image.close()
        }
    }

    fun loadAndEncodeUri(
        context: Context,
        uri: Uri,
        maxDim: Int = DEFAULT_STILL_MAX_DIM,
        quality: Int = 75
    ): Pair<Bitmap?, ByteArray?> {
        val bmp = decodeScaledBitmapFromUri(context, uri, maxDim) ?: return null to null
        val jpeg = encodeBitmapToJpeg(bmp, maxDim = maxDim, quality = quality)
        return bmp to jpeg
    }

    private fun decodeScaledBitmapFromUri(context: Context, uri: Uri, maxDim: Int): Bitmap? {
        val cr = context.contentResolver
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val source = ImageDecoder.createSource(cr, uri)
                ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    val (w, h) = computeResizeDimensions(info.size.width, info.size.height, maxDim)
                    decoder.setTargetSize(w, h)
                }
            } else {
                val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, boundsOpts) }
                var sample = 1
                while (max(boundsOpts.outWidth, boundsOpts.outHeight) / sample > maxDim * 2) {
                    sample *= 2
                }
                val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
                cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, decodeOpts) }
            }
        } catch (_: Throwable) {
            null
        }
    }
}
