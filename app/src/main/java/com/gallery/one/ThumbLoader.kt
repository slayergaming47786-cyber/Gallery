package com.gallery.one

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.LruCache
import android.util.Size
import android.widget.ImageView
import androidx.annotation.RequiresApi
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.util.concurrent.Future
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

object ThumbLoader {

    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

    private val thumbExecutor: ThreadPoolExecutor by lazy {
        val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
        ThreadPoolExecutor(
            threads,
            threads,
            5L,
            TimeUnit.SECONDS,
            LinkedBlockingQueue()
        ).apply {
            allowCoreThreadTimeOut(true)
        }
    }

    private val fullExecutor: ThreadPoolExecutor by lazy {
        ThreadPoolExecutor(
            1,
            2,
            5L,
            TimeUnit.SECONDS,
            LinkedBlockingQueue()
        ).apply {
            allowCoreThreadTimeOut(true)
        }
    }

    private val thumbCache: LruCache<String, Bitmap> by lazy {
        val maxKb = (Runtime.getRuntime().maxMemory() / 1024L).toInt()
        val cacheKb = (maxKb / 10).coerceIn(2048, 12288) // 2 MB min up to 12 MB cap
        object : LruCache<String, Bitmap>(cacheKb) {
            override fun sizeOf(key: String, value: Bitmap): Int {
                val bytes = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
                    value.allocationByteCount
                } else {
                    value.byteCount
                }
                return (bytes / 1024).coerceAtLeast(1)
            }
        }
    }

    private class PendingJob(
        val key: String,
        val cancelled: AtomicBoolean = AtomicBoolean(false),
        var signal: Any? = null,
        var future: Future<*>? = null
    ) {
        fun cancel() {
            cancelled.set(true)
            future?.cancel(false)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN) {
                (signal as? CancellationSignal)?.cancel()
            }
        }
    }

    fun bindThumbnail(imageView: ImageView, item: MediaItem, targetSizePx: Int) {
        val key = item.uri.toString()
        val cached = thumbCache.get(key)
        cancelPending(imageView)

        if (cached != null && !cached.isRecycled) {
            imageView.setTag(R.id.iv_thumb, key)
            imageView.setImageBitmap(cached)
            return
        }

        imageView.setImageDrawable(null)
        val job = PendingJob(key)
        imageView.setTag(R.id.iv_thumb, job)

        val appContext = imageView.context.applicationContext
        val size = targetSizePx.coerceIn(96, 512)

        job.future = thumbExecutor.submit {
            if (job.cancelled.get()) return@submit
            val bmp = decodeThumb(appContext, item, size, job) ?: return@submit
            thumbCache.put(key, bmp)
            if (job.cancelled.get()) return@submit
            mainHandler.post {
                val currentTag = imageView.getTag(R.id.iv_thumb)
                if (!job.cancelled.get() && (currentTag === job || currentTag == key)) {
                    imageView.setTag(R.id.iv_thumb, key)
                    imageView.setImageBitmap(bmp)
                }
            }
        }
    }

    fun cancelPending(imageView: ImageView) {
        val tag = imageView.getTag(R.id.iv_thumb)
        if (tag is PendingJob) {
            tag.cancel()
        }
        imageView.setTag(R.id.iv_thumb, null)
    }

    fun loadFullImage(
        imageView: ImageView,
        item: MediaItem,
        maxDimPx: Int,
        onReady: (() -> Unit)? = null
    ) {
        val key = "full_${item.uri}"
        cancelPending(imageView)
        val job = PendingJob(key)
        imageView.setTag(R.id.iv_thumb, job)
        val appContext = imageView.context.applicationContext
        val safeMax = maxDimPx.coerceIn(720, 2560)

        job.future = fullExecutor.submit {
            if (job.cancelled.get()) return@submit
            val bmp = decodeHighRes(appContext, item, safeMax)
            if (job.cancelled.get()) {
                bmp?.recycle()
                return@submit
            }
            mainHandler.post {
                val currentTag = imageView.getTag(R.id.iv_thumb)
                if (!job.cancelled.get() && currentTag === job) {
                    if (bmp != null) {
                        imageView.setImageBitmap(bmp)
                    }
                    onReady?.invoke()
                } else {
                    bmp?.recycle()
                }
            }
        }
    }

    fun clearCache() {
        thumbCache.evictAll()
    }

    fun isInThumbCache(bitmap: Bitmap): Boolean {
        val snapshot = thumbCache.snapshot()
        return snapshot.values.any { it === bitmap }
    }

    private fun decodeThumb(
        context: Context,
        item: MediaItem,
        targetSize: Int,
        job: PendingJob
    ): Bitmap? {
        if (item.isTrashed && !item.isSystemTrashed && item.path.isNotEmpty()) {
            return if (item.isVideo) {
                decodeVideoFrame(context, item.path, null, targetSize)
            } else {
                decodeSampledFromPath(item.path, targetSize, targetSize, preferRgb565 = true)
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val loaded = Api29ThumbHelper.loadThumb(context, item.uri, targetSize, job)
            if (loaded != null) return loaded
            if (job.cancelled.get()) return null
        }

        return if (item.isVideo) {
            @Suppress("DEPRECATION")
            val thumb = MediaStore.Video.Thumbnails.getThumbnail(
                context.contentResolver,
                item.id,
                MediaStore.Video.Thumbnails.MINI_KIND,
                null
            )
            thumb ?: decodeVideoFrame(context, item.path, item.uri, targetSize)
        } else {
            @Suppress("DEPRECATION")
            val thumb = MediaStore.Images.Thumbnails.getThumbnail(
                context.contentResolver,
                item.id,
                MediaStore.Images.Thumbnails.MINI_KIND,
                null
            )
            thumb ?: decodeSampledFromUriOrPath(context, item, targetSize, targetSize, preferRgb565 = true)
        }
    }

    private fun decodeHighRes(context: Context, item: MediaItem, maxDim: Int): Bitmap? {
        if (item.isVideo) {
            return decodeVideoFrame(context, item.path, item.uri, maxDim)
        }
        return decodeSampledFromUriOrPath(context, item, maxDim, maxDim, preferRgb565 = false)
    }

    private fun decodeVideoFrame(
        context: Context,
        path: String,
        uri: Uri?,
        maxDim: Int
    ): Bitmap? {
        val retriever = MediaMetadataRetriever()
        return try {
            if (path.isNotEmpty() && File(path).exists()) {
                retriever.setDataSource(path)
            } else if (uri != null) {
                retriever.setDataSource(context, uri)
            } else {
                return null
            }
            val raw = retriever.getFrameAtTime(-1) ?: return null
            scaleDownIfNeeded(raw, maxDim)
        } catch (_: Exception) {
            null
        } finally {
            try {
                retriever.release()
            } catch (_: Exception) {
            }
        }
    }

    private fun decodeSampledFromUriOrPath(
        context: Context,
        item: MediaItem,
        reqWidth: Int,
        reqHeight: Int,
        preferRgb565: Boolean
    ): Bitmap? {
        if (item.path.isNotEmpty() && File(item.path).canRead()) {
            decodeSampledFromPath(item.path, reqWidth, reqHeight, preferRgb565)?.let { return it }
        }
        return decodeSampledFromUri(context, item.uri, reqWidth, reqHeight, preferRgb565)
    }

    private fun decodeSampledFromPath(
        path: String,
        reqWidth: Int,
        reqHeight: Int,
        preferRgb565: Boolean
    ): Bitmap? {
        return try {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, opts)
            if (opts.outWidth <= 0 || opts.outHeight <= 0) return null

            opts.inSampleSize = calculateInSampleSize(opts.outWidth, opts.outHeight, reqWidth, reqHeight)
            opts.inJustDecodeBounds = false
            val useRgb565 = preferRgb565 && opts.outMimeType == "image/jpeg"
            opts.inPreferredConfig = if (useRgb565) Bitmap.Config.RGB_565 else Bitmap.Config.ARGB_8888

            val raw = BitmapFactory.decodeFile(path, opts) ?: return null
            val orientation = try {
                ExifInterface(path).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            } catch (_: Exception) {
                ExifInterface.ORIENTATION_NORMAL
            }
            val rotated = applyExifOrientation(raw, orientation)
            scaleDownIfNeeded(rotated, MAX_BITMAP_SIDE_PX)
        } catch (_: OutOfMemoryError) {
            null
        } catch (_: Exception) {
            null
        }
    }

    private fun decodeSampledFromUri(
        context: Context,
        uri: Uri,
        reqWidth: Int,
        reqHeight: Int,
        preferRgb565: Boolean
    ): Bitmap? {
        return try {
            val resolver = context.contentResolver
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
            if (opts.outWidth <= 0 || opts.outHeight <= 0) return null

            opts.inSampleSize = calculateInSampleSize(opts.outWidth, opts.outHeight, reqWidth, reqHeight)
            opts.inJustDecodeBounds = false
            val useRgb565 = preferRgb565 && opts.outMimeType == "image/jpeg"
            opts.inPreferredConfig = if (useRgb565) Bitmap.Config.RGB_565 else Bitmap.Config.ARGB_8888

            val raw = resolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, opts)
            } ?: return null

            val orientation = try {
                resolver.openInputStream(uri)?.use {
                    ExifInterface(it).getAttributeInt(
                        ExifInterface.TAG_ORIENTATION,
                        ExifInterface.ORIENTATION_NORMAL
                    )
                } ?: ExifInterface.ORIENTATION_NORMAL
            } catch (_: Exception) {
                ExifInterface.ORIENTATION_NORMAL
            }
            val rotated = applyExifOrientation(raw, orientation)
            scaleDownIfNeeded(rotated, MAX_BITMAP_SIDE_PX)
        } catch (_: OutOfMemoryError) {
            null
        } catch (_: Exception) {
            null
        }
    }

    private const val MAX_BITMAP_SIDE_PX = 3840

    internal fun calculateInSampleSize(
        width: Int,
        height: Int,
        reqWidth: Int,
        reqHeight: Int,
        maxTextureSide: Int = MAX_BITMAP_SIDE_PX
    ): Int {
        var inSampleSize = 1
        while (width / inSampleSize > maxTextureSide || height / inSampleSize > maxTextureSide) {
            inSampleSize *= 2
        }
        if (height > reqHeight || width > reqWidth) {
            val halfHeight = height / 2
            val halfWidth = width / 2
            while (halfHeight / inSampleSize >= reqHeight && halfWidth / inSampleSize >= reqWidth) {
                inSampleSize *= 2
            }
        }
        return inSampleSize.coerceAtLeast(1)
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private object Api29ThumbHelper {
        fun loadThumb(context: Context, uri: Uri, targetSize: Int, job: PendingJob): Bitmap? {
            return try {
                val signal = CancellationSignal()
                job.signal = signal
                if (job.cancelled.get()) return null
                context.contentResolver.loadThumbnail(uri, Size(targetSize, targetSize), signal)
            } catch (_: Exception) {
                null
            }
        }
    }

    private fun applyExifOrientation(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.preScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.preScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(-90f)
                matrix.postScale(-1f, 1f)
            }
            else -> return bitmap
        }
        return try {
            val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
            if (rotated !== bitmap) {
                bitmap.recycle()
            }
            rotated
        } catch (_: OutOfMemoryError) {
            bitmap
        }
    }

    private fun scaleDownIfNeeded(bitmap: Bitmap, maxDim: Int): Bitmap {
        val w = bitmap.width
        val h = bitmap.height
        if (w <= maxDim && h <= maxDim) return bitmap
        val ratio = minOf(maxDim.toFloat() / w, maxDim.toFloat() / h)
        val nw = (w * ratio).toInt().coerceAtLeast(1)
        val nh = (h * ratio).toInt().coerceAtLeast(1)
        return try {
            val scaled = Bitmap.createScaledBitmap(bitmap, nw, nh, true)
            if (scaled !== bitmap) bitmap.recycle()
            scaled
        } catch (_: OutOfMemoryError) {
            bitmap
        }
    }
}
