package com.gallery.one

import android.net.Uri

data class MediaItem(
    val id: Long,
    val uri: Uri,
    val path: String,
    val displayName: String,
    val bucketId: String,
    val bucketName: String,
    val dateTakenMs: Long,
    val sizeBytes: Long,
    val width: Int,
    val height: Int,
    val durationMs: Long,
    val mimeType: String,
    val isVideo: Boolean,
    val isTrashed: Boolean = false,
    val trashedAtMs: Long = 0L,
    val originalPath: String = "",
    val trashId: String = "",
    val isSystemTrashed: Boolean = false,
    val expiresAtMs: Long = 0L,
    val isExternalReadOnly: Boolean = false
)

data class AlbumItem(
    val bucketId: String,
    val name: String,
    val count: Int,
    val coverItem: MediaItem
)

sealed class TimelineEntry {
    data class DateHeader(
        val dayKey: Long,
        val title: String,
        val count: Int
    ) : TimelineEntry()

    data class MediaTile(
        val item: MediaItem,
        val indexInMediaList: Int
    ) : TimelineEntry()
}
