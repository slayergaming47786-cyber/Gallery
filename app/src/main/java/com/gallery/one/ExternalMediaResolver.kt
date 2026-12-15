package com.gallery.one

import android.content.ContentUris
import android.content.Context
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.MediaStore
import android.provider.OpenableColumns
import java.io.File

object ExternalMediaResolver {

    data class Result(
        val items: List<MediaItem>,
        val startPos: Int,
        val needsReadPermission: Boolean
    )

    fun resolve(context: Context, uri: Uri, explicitMime: String?): Result {
        if (uri.scheme == "file") {
            val filePath = uri.path ?: ""
            if (filePath.isNotEmpty() && !File(filePath).canRead() && !PermissionHelper.hasAnyMediaAccess(context)) {
                return Result(emptyList(), 0, needsReadPermission = true)
            }
        }

        if (PermissionHelper.hasAnyMediaAccess(context)) {
            if (MediaRepository.cachedMedia.isEmpty()) {
                MediaRepository.loadAll(context)
            }
            val matchedIndex = findInLibrary(context, uri, MediaRepository.cachedMedia)
            if (matchedIndex >= 0) {
                return Result(MediaRepository.cachedMedia, matchedIndex, needsReadPermission = false)
            }
        }

        val item = buildSingleItem(context, uri, explicitMime)
        return Result(listOf(item), 0, needsReadPermission = false)
    }

    private fun findInLibrary(context: Context, uri: Uri, library: List<MediaItem>): Int {
        if (library.isEmpty()) return -1
        for (i in library.indices) {
            if (library[i].uri == uri) return i
        }
        if (uri.scheme == "content" && uri.authority == MEDIA_AUTHORITY) {
            val parsedId = try {
                ContentUris.parseId(uri)
            } catch (_: Exception) {
                -1L
            }
            if (parsedId > 0L) {
                for (i in library.indices) {
                    if (library[i].id == parsedId) return i
                }
            }
        }
        val path = resolveFilePath(context, uri)
        if (path.isNotEmpty()) {
            val canon = try {
                File(path).canonicalPath
            } catch (_: Exception) {
                path
            }
            for (i in library.indices) {
                val p = library[i].path
                if (p == path || p == canon) return i
            }
        }
        return -1
    }

    internal fun isVideoMimeOrPath(mime: String?, pathOrName: String): Boolean {
        if (!mime.isNullOrBlank()) {
            if (mime.startsWith("video/", ignoreCase = true)) return true
            if (mime.startsWith("image/", ignoreCase = true)) return false
        }
        val lower = pathOrName.lowercase()
        return lower.endsWith(".mp4") || lower.endsWith(".mkv") || lower.endsWith(".3gp") ||
            lower.endsWith(".webm") || lower.endsWith(".mov") || lower.endsWith(".avi") ||
            lower.endsWith(".m4v") || lower.endsWith(".ts")
    }

    private fun buildSingleItem(context: Context, uri: Uri, explicitMime: String?): MediaItem {
        val resolver = context.contentResolver
        var displayName = uri.lastPathSegment ?: "Media"
        var sizeBytes = 0L
        val filePath = if (uri.scheme == "file") uri.path ?: "" else resolveFilePath(context, uri)

        if (uri.scheme == "content") {
            try {
                val c = resolver.query(
                    uri,
                    arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                    null,
                    null,
                    null
                )
                if (c != null) {
                    try {
                        if (c.moveToFirst()) {
                            val idxN = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                            val idxS = c.getColumnIndex(OpenableColumns.SIZE)
                            if (idxN >= 0) c.getString(idxN)?.takeIf { it.isNotBlank() }?.let { displayName = it }
                            if (idxS >= 0) sizeBytes = c.getLong(idxS).coerceAtLeast(0L)
                        }
                    } finally {
                        c.close()
                    }
                }
            } catch (_: Exception) {
            }
        } else if (filePath.isNotEmpty()) {
            val f = File(filePath)
            displayName = f.name.ifEmpty { displayName }
            sizeBytes = f.length().coerceAtLeast(0L)
        }

        val resolvedMime = when {
            !explicitMime.isNullOrBlank() && explicitMime != "*/*" -> explicitMime
            uri.scheme == "content" -> resolver.getType(uri)
            else -> null
        }
        val isVideo = isVideoMimeOrPath(resolvedMime, "$filePath/$displayName")
        val mime = resolvedMime ?: if (isVideo) "video/*" else "image/*"

        var width = 0
        var height = 0
        var durationMs = 0L
        var dateTakenMs = if (filePath.isNotEmpty()) File(filePath).lastModified() else 0L

        if (isVideo) {
            val retriever = MediaMetadataRetriever()
            try {
                if (filePath.isNotEmpty() && File(filePath).canRead()) {
                    retriever.setDataSource(filePath)
                } else {
                    retriever.setDataSource(context, uri)
                }
                durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLongOrNull() ?: 0L
                width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                    ?.toIntOrNull() ?: 0
                height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                    ?.toIntOrNull() ?: 0
            } catch (_: Exception) {
            } finally {
                try {
                    retriever.release()
                } catch (_: Exception) {
                }
            }
        } else {
            try {
                val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                if (filePath.isNotEmpty() && File(filePath).canRead()) {
                    BitmapFactory.decodeFile(filePath, opts)
                } else {
                    resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
                }
                if (opts.outWidth > 0 && opts.outHeight > 0) {
                    width = opts.outWidth
                    height = opts.outHeight
                }
            } catch (_: Exception) {
            }
        }

        if (dateTakenMs <= 0L) dateTakenMs = System.currentTimeMillis()
        val canTrash = filePath.isNotEmpty() &&
            File(filePath).exists() &&
            File(filePath).parentFile?.canWrite() == true &&
            TrashManager.canUseDirectTrash(context)

        return MediaItem(
            id = -9999L,
            uri = uri,
            path = filePath,
            displayName = displayName,
            bucketId = "external",
            bucketName = "External",
            dateTakenMs = dateTakenMs,
            sizeBytes = sizeBytes,
            width = width,
            height = height,
            durationMs = durationMs,
            mimeType = mime,
            isVideo = isVideo,
            isExternalReadOnly = !canTrash
        )
    }

    @Suppress("DEPRECATION")
    private fun resolveFilePath(context: Context, uri: Uri): String {
        if (uri.scheme == "file") return uri.path ?: ""
        if (uri.scheme != "content") return ""
        return try {
            val c = context.contentResolver.query(
                uri,
                arrayOf(MediaStore.MediaColumns.DATA),
                null,
                null,
                null
            ) ?: return ""
            try {
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(MediaStore.MediaColumns.DATA)
                    if (idx >= 0) c.getString(idx) ?: "" else ""
                } else {
                    ""
                }
            } finally {
                c.close()
            }
        } catch (_: Exception) {
            ""
        }
    }

    private const val MEDIA_AUTHORITY = "media"
}
