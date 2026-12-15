package com.gallery.one

import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

object MediaRepository {

    const val BUCKET_RECYCLE_BIN = "__recycle_bin__"

    private val repoLock = Any()
    private val activeMainInstances = AtomicInteger(0)

    @Volatile
    var cachedMedia: List<MediaItem> = emptyList()
        private set

    @Volatile
    var cachedAlbums: List<AlbumItem> = emptyList()
        private set

    @Volatile
    var cachedBin: List<MediaItem> = emptyList()
        private set

    fun retainUiSession() {
        activeMainInstances.incrementAndGet()
    }

    fun releaseUiSessionAndCheckClear(): Boolean {
        val remaining = activeMainInstances.decrementAndGet().coerceAtLeast(0)
        return remaining == 0
    }

    fun clearMemoryCache() {
        synchronized(repoLock) {
            cachedMedia = emptyList()
            cachedAlbums = emptyList()
            cachedBin = emptyList()
        }
    }

    fun getMediaForBucket(bucketId: String?): List<MediaItem> {
        return when (bucketId) {
            null -> cachedMedia
            BUCKET_RECYCLE_BIN -> cachedBin
            else -> cachedMedia.filter { it.bucketId == bucketId }
        }
    }

    fun loadAll(context: Context): Triple<List<MediaItem>, List<AlbumItem>, List<MediaItem>> {
        synchronized(repoLock) {
            val media = if (PermissionHelper.hasAnyMediaAccess(context)) {
                queryActiveMedia(context)
            } else {
                emptyList()
            }
            val albums = buildAlbums(media)
            val bin = loadRecycleBinLocked(context)
            cachedMedia = media
            cachedAlbums = albums
            cachedBin = bin
            return Triple(media, albums, bin)
        }
    }

    fun loadRecycleBin(context: Context): List<MediaItem> {
        synchronized(repoLock) {
            val bin = loadRecycleBinLocked(context)
            cachedBin = bin
            return bin
        }
    }

    private fun loadRecycleBinLocked(context: Context): List<MediaItem> {
        val direct = TrashManager.listDirectTrashedItems(context)
        val sys = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            PermissionHelper.hasAnyMediaAccess(context)
        ) {
            querySystemTrashedMedia(context)
        } else {
            emptyList()
        }
        val merged = ArrayList<MediaItem>(direct.size + sys.size)
        merged.addAll(direct)
        merged.addAll(sys)
        merged.sortByDescending { if (it.trashedAtMs > 0L) it.trashedAtMs else it.dateTakenMs }
        return merged
    }

    @Suppress("DEPRECATION")
    private fun queryActiveMedia(context: Context): List<MediaItem> {
        val collection = MediaStore.Files.getContentUri("external")
        val cols = mutableListOf(
            MediaStore.Files.FileColumns._ID,
            MediaStore.Files.FileColumns.MEDIA_TYPE,
            MediaStore.MediaColumns.DATA,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.Images.ImageColumns.BUCKET_ID,
            MediaStore.Images.ImageColumns.BUCKET_DISPLAY_NAME,
            MediaStore.Images.ImageColumns.DATE_TAKEN,
            MediaStore.MediaColumns.DATE_MODIFIED,
            MediaStore.MediaColumns.SIZE,
            MediaStore.Video.VideoColumns.DURATION,
            MediaStore.MediaColumns.MIME_TYPE
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN) {
            cols.add(MediaStore.MediaColumns.WIDTH)
            cols.add(MediaStore.MediaColumns.HEIGHT)
        }
        val projection = cols.toTypedArray()

        val selection =
            "${MediaStore.Files.FileColumns.MEDIA_TYPE}=? OR ${MediaStore.Files.FileColumns.MEDIA_TYPE}=?"
        val selectionArgs = arrayOf(
            MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE.toString(),
            MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO.toString()
        )
        val sortOrder =
            "CASE WHEN ${MediaStore.Images.ImageColumns.DATE_TAKEN} > 0 " +
                "THEN ${MediaStore.Images.ImageColumns.DATE_TAKEN} " +
                "ELSE ${MediaStore.MediaColumns.DATE_MODIFIED} * 1000 END DESC"

        val items = ArrayList<MediaItem>(256)
        val cursor = try {
            context.contentResolver.query(
                collection,
                projection,
                selection,
                selectionArgs,
                sortOrder
            )
        } catch (_: Exception) {
            null
        } ?: return emptyList()

        try {
            readCursorRows(cursor, isSystemTrashed = false, out = items)
        } finally {
            cursor.close()
        }
        items.sortByDescending { it.dateTakenMs }
        return items
    }

    private fun querySystemTrashedMedia(context: Context): List<MediaItem> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return emptyList()
        val items = ArrayList<MediaItem>()
        val cursor = Api30QueryHelper.queryTrashed(context) ?: return emptyList()
        try {
            readCursorRows(cursor, isSystemTrashed = true, out = items)
        } finally {
            cursor.close()
        }
        return items
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private object Api30QueryHelper {
        @Suppress("DEPRECATION")
        fun queryTrashed(context: Context): Cursor? {
            val collection = MediaStore.Files.getContentUri("external")
            val projection = arrayOf(
                MediaStore.Files.FileColumns._ID,
                MediaStore.Files.FileColumns.MEDIA_TYPE,
                MediaStore.MediaColumns.DATA,
                MediaStore.MediaColumns.DISPLAY_NAME,
                MediaStore.Images.ImageColumns.BUCKET_ID,
                MediaStore.Images.ImageColumns.BUCKET_DISPLAY_NAME,
                MediaStore.Images.ImageColumns.DATE_TAKEN,
                MediaStore.MediaColumns.DATE_MODIFIED,
                MediaStore.MediaColumns.SIZE,
                MediaStore.MediaColumns.WIDTH,
                MediaStore.MediaColumns.HEIGHT,
                MediaStore.Video.VideoColumns.DURATION,
                MediaStore.MediaColumns.MIME_TYPE,
                MediaStore.MediaColumns.DATE_EXPIRES
            )
            val args = Bundle().apply {
                putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_ONLY)
                putString(
                    ContentResolver.QUERY_ARG_SQL_SELECTION,
                    "${MediaStore.Files.FileColumns.MEDIA_TYPE}=? OR ${MediaStore.Files.FileColumns.MEDIA_TYPE}=?"
                )
                putStringArray(
                    ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS,
                    arrayOf(
                        MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE.toString(),
                        MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO.toString()
                    )
                )
            }
            return try {
                context.contentResolver.query(collection, projection, args, null)
            } catch (_: Exception) {
                null
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun readCursorRows(
        c: Cursor,
        isSystemTrashed: Boolean,
        out: MutableList<MediaItem>
    ) {
        val idxId = c.getColumnIndex(MediaStore.Files.FileColumns._ID)
        val idxType = c.getColumnIndex(MediaStore.Files.FileColumns.MEDIA_TYPE)
        val idxData = c.getColumnIndex(MediaStore.MediaColumns.DATA)
        val idxName = c.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
        val idxBucketId = c.getColumnIndex(MediaStore.Images.ImageColumns.BUCKET_ID)
        val idxBucketName = c.getColumnIndex(MediaStore.Images.ImageColumns.BUCKET_DISPLAY_NAME)
        val idxDateTaken = c.getColumnIndex(MediaStore.Images.ImageColumns.DATE_TAKEN)
        val idxDateMod = c.getColumnIndex(MediaStore.MediaColumns.DATE_MODIFIED)
        val idxSize = c.getColumnIndex(MediaStore.MediaColumns.SIZE)
        val idxWidth = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN) {
            c.getColumnIndex(MediaStore.MediaColumns.WIDTH)
        } else {
            -1
        }
        val idxHeight = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN) {
            c.getColumnIndex(MediaStore.MediaColumns.HEIGHT)
        } else {
            -1
        }
        val idxDuration = c.getColumnIndex(MediaStore.Video.VideoColumns.DURATION)
        val idxMime = c.getColumnIndex(MediaStore.MediaColumns.MIME_TYPE)
        val idxExpires = if (isSystemTrashed && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            c.getColumnIndex(MediaStore.MediaColumns.DATE_EXPIRES)
        } else {
            -1
        }

        while (c.moveToNext()) {
            val id = if (idxId >= 0) c.getLong(idxId) else continue
            val mediaType = if (idxType >= 0) c.getInt(idxType) else continue
            val isVideo = mediaType == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO
            val baseUri = if (isVideo) {
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            } else {
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            }
            val uri: Uri = ContentUris.withAppendedId(baseUri, id)
            val path = if (idxData >= 0) c.getString(idxData) ?: "" else ""
            if (!isSystemTrashed && path.contains("/.GalleryRecycleBin/")) continue
            val size = if (idxSize >= 0) c.getLong(idxSize) else 0L
            if (!isSystemTrashed && size <= 0L) continue
            if (!isSystemTrashed && isFileConfirmedMissing(path)) continue

            val name = if (idxName >= 0) {
                c.getString(idxName) ?: File(path).name
            } else {
                File(path).name
            }
            val bucketId = if (idxBucketId >= 0) c.getString(idxBucketId) ?: "0" else "0"
            val bucketName = if (idxBucketName >= 0) {
                c.getString(idxBucketName) ?: "Storage"
            } else {
                "Storage"
            }
            val dateTaken = if (idxDateTaken >= 0) c.getLong(idxDateTaken) else 0L
            val dateModMs = if (idxDateMod >= 0) c.getLong(idxDateMod) * 1000L else 0L
            val effectiveDate = when {
                dateTaken > 0L -> dateTaken
                dateModMs > 0L -> dateModMs
                else -> System.currentTimeMillis()
            }
            val sizeVal = size
            val width = if (idxWidth >= 0) c.getInt(idxWidth) else 0
            val height = if (idxHeight >= 0) c.getInt(idxHeight) else 0
            val duration = if (idxDuration >= 0 && isVideo) c.getLong(idxDuration) else 0L
            val mime = if (idxMime >= 0) {
                c.getString(idxMime) ?: if (isVideo) "video/*" else "image/*"
            } else {
                if (isVideo) "video/*" else "image/*"
            }

            val expiresSec = if (idxExpires >= 0) c.getLong(idxExpires) else 0L
            val expiresAtMs = if (expiresSec > 0L) expiresSec * 1000L else 0L
            val trashedAtMs = if (isSystemTrashed) {
                if (expiresAtMs > 0L) {
                    (expiresAtMs - 30L * 24L * 60L * 60L * 1000L).coerceAtLeast(dateModMs)
                } else {
                    dateModMs
                }
            } else {
                0L
            }

            out.add(
                MediaItem(
                    id = id,
                    uri = uri,
                    path = path,
                    displayName = name,
                    bucketId = bucketId,
                    bucketName = bucketName,
                    dateTakenMs = effectiveDate,
                    sizeBytes = sizeVal,
                    width = width,
                    height = height,
                    durationMs = duration,
                    mimeType = mime,
                    isVideo = isVideo,
                    isTrashed = isSystemTrashed,
                    trashedAtMs = trashedAtMs,
                    isSystemTrashed = isSystemTrashed,
                    expiresAtMs = expiresAtMs
                )
            )
        }
    }

    internal fun isFileConfirmedMissing(
        path: String,
        assumeDirectFileAccess: Boolean =
            (Build.VERSION.SDK_INT > 0 && Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && PermissionHelper.hasAllFilesAccess())
    ): Boolean {
        if (path.isEmpty()) return false
        return try {
            val f = File(path)
            if (f.exists()) return false
            val parent = f.parentFile ?: return false
            if (parent.exists() && parent.canRead()) return true
            if (!parent.exists()) {
                var ancestor = parent.parentFile
                while (ancestor != null && !ancestor.exists()) {
                    ancestor = ancestor.parentFile
                }
                if (ancestor != null && ancestor.canRead()) return true
                if (assumeDirectFileAccess) return true
            }
            false
        } catch (_: Exception) {
            false
        }
    }

    internal fun buildAlbums(items: List<MediaItem>): List<AlbumItem> {
        if (items.isEmpty()) return emptyList()
        val map = LinkedHashMap<String, MutableList<MediaItem>>()
        for (item in items) {
            map.getOrPut(item.bucketId) { ArrayList() }.add(item)
        }
        val albums = ArrayList<AlbumItem>(map.size)
        for ((bucketId, list) in map) {
            val cover = list[0]
            albums.add(
                AlbumItem(
                    bucketId = bucketId,
                    name = cover.bucketName,
                    count = list.size,
                    coverItem = cover
                )
            )
        }
        albums.sortWith(
            compareByDescending<AlbumItem> { it.name.equals("Camera", ignoreCase = true) }
                .thenByDescending { it.name.equals("Screenshots", ignoreCase = true) }
                .thenByDescending { it.count }
        )
        return albums
    }
}
