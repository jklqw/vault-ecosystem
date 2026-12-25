package ir.jklqw.vaultsync.modules.gallery

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import ir.jklqw.vaultsync.core.crypto.ZeroKnowledgeCrypto
import ir.jklqw.vaultsync.core.model.GalleryQualityPreset
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class ProcessedGalleryMedia(
    val bytesToEncrypt: ByteArray,
    val outputMimeType: String,
    val originalSizeBytes: Long,
    val contentSha256: String,
    val thumbnailBase64: String?,
    val exifStripped: Boolean
)

/**
 * Pure Android media processor (zero native/external dependencies, inspired by Fossify Gallery):
 * - Applies user-selected `GalleryQualityPreset` (`ORIGINAL`, `HIGH`, `BALANCED`, `DATA_SAVER`)
 * - Strips EXIF/GPS camera metadata when re-encoding JPEGs (`stripExif = true`)
 * - Generates a compact 240px encrypted thumbnail for instant offline browsing
 * - Preserves raw bytes untouched for videos or `ORIGINAL` quality (handled via 1 MB chunking)
 */
class GalleryMediaProcessor(private val context: Context) {

    fun processMedia(
        uri: Uri,
        mimeType: String,
        originalSizeBytes: Long,
        quality: GalleryQualityPreset,
        stripExif: Boolean
    ): ProcessedGalleryMedia? {
        val isImage = mimeType.startsWith("image/", ignoreCase = true)
        val isAnimatedGif = mimeType.equals("image/gif", ignoreCase = true)

        // Videos, animated GIFs, or ORIGINAL without EXIF stripping keep exact raw bytes
        if (!isImage || isAnimatedGif || (quality == GalleryQualityPreset.ORIGINAL && !stripExif)) {
            val raw = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: return null
            val sha = ZeroKnowledgeCrypto.toHex(ZeroKnowledgeCrypto.sha256(raw))
            val thumb = if (isImage) generateThumbnailBase64FromBytes(raw) else null
            return ProcessedGalleryMedia(
                bytesToEncrypt = raw,
                outputMimeType = mimeType,
                originalSizeBytes = if (originalSizeBytes > 0) originalSizeBytes else raw.size.toLong(),
                contentSha256 = sha,
                thumbnailBase64 = thumb,
                exifStripped = false
            )
        }

        // Decode bounds first to avoid OOM on 48MP/200MP smartphone photos
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, boundsOpts)
        }
        val srcW = boundsOpts.outWidth
        val srcH = boundsOpts.outHeight
        if (srcW <= 0 || srcH <= 0) {
            val fallback = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return null
            return ProcessedGalleryMedia(
                bytesToEncrypt = fallback,
                outputMimeType = mimeType,
                originalSizeBytes = fallback.size.toLong(),
                contentSha256 = ZeroKnowledgeCrypto.toHex(ZeroKnowledgeCrypto.sha256(fallback)),
                thumbnailBase64 = null,
                exifStripped = false
            )
        }

        val maxDim = quality.maxDimensionPx
        val sampleSize = if (maxDim > 0) computeInSampleSize(srcW, srcH, maxDim) else 1
        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }

        val decoded = context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, decodeOpts)
        } ?: return null

        val scaled = if (maxDim > 0 && max(decoded.width, decoded.height) > maxDim) {
            val ratio = maxDim.toFloat() / max(decoded.width, decoded.height).toFloat()
            val targetW = max(1, (decoded.width * ratio).roundToInt())
            val targetH = max(1, (decoded.height * ratio).roundToInt())
            Bitmap.createScaledBitmap(decoded, targetW, targetH, true).also {
                if (it !== decoded) decoded.recycle()
            }
        } else {
            decoded
        }

        val thumbB64 = generateThumbnailBase64FromBitmap(scaled)

        // Re-encoding through Bitmap.compress naturally strips all EXIF/GPS/camera tags
        val baos = ByteArrayOutputStream()
        val format = if (mimeType.equals("image/png", ignoreCase = true) && quality == GalleryQualityPreset.ORIGINAL) {
            Bitmap.CompressFormat.PNG
        } else {
            Bitmap.CompressFormat.JPEG
        }
        val outMime = if (format == Bitmap.CompressFormat.PNG) "image/png" else "image/jpeg"
        scaled.compress(format, quality.jpegQuality.coerceIn(40, 100), baos)
        scaled.recycle()

        val finalBytes = baos.toByteArray()
        val sha = ZeroKnowledgeCrypto.toHex(ZeroKnowledgeCrypto.sha256(finalBytes))
        return ProcessedGalleryMedia(
            bytesToEncrypt = finalBytes,
            outputMimeType = outMime,
            originalSizeBytes = if (originalSizeBytes > 0) originalSizeBytes else finalBytes.size.toLong(),
            contentSha256 = sha,
            thumbnailBase64 = thumbB64,
            exifStripped = true
        )
    }

    private fun generateThumbnailBase64FromBytes(bytes: ByteArray): String? {
        return try {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
            val sample = computeInSampleSize(opts.outWidth, opts.outHeight, 240)
            val bmp = BitmapFactory.decodeByteArray(
                bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample }
            ) ?: return null
            val res = generateThumbnailBase64FromBitmap(bmp)
            bmp.recycle()
            res
        } catch (_: Exception) {
            null
        }
    }

    private fun generateThumbnailBase64FromBitmap(src: Bitmap): String? {
        return try {
            val maxThumb = 240
            val ratio = min(1f, maxThumb.toFloat() / max(1, max(src.width, src.height)).toFloat())
            val w = max(1, (src.width * ratio).roundToInt())
            val h = max(1, (src.height * ratio).roundToInt())
            val thumb = Bitmap.createScaledBitmap(src, w, h, true)
            val out = ByteArrayOutputStream()
            thumb.compress(Bitmap.CompressFormat.JPEG, 68, out)
            if (thumb !== src) thumb.recycle()
            ZeroKnowledgeCrypto.toBase64(out.toByteArray())
        } catch (_: Exception) {
            null
        }
    }

    private fun computeInSampleSize(width: Int, height: Int, maxDim: Int): Int {
        var inSample = 1
        var longest = max(width, height)
        while (longest / 2 >= maxDim) {
            inSample *= 2
            longest /= 2
        }
        return inSample
    }
}
