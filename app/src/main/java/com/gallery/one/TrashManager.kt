package com.gallery.one

import android.content.Context
import android.content.IntentSender
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

object TrashManager {

    private const val TRASH_DIR_NAME = ".GalleryRecycleBin"
    private const val INDEX_FILE_NAME = "recycle_bin.tsv"

    data class TrashRecord(
        val trashId: String,
        val originalPath: String,
        val trashPath: String,
        val trashedAtMs: Long,
        val dateTakenMs: Long,
        val sizeBytes: Long,
        val width: Int,
        val height: Int,
        val durationMs: Long,
        val isVideo: Boolean,
        val mimeType: String,
        val displayName: String
    )

    private val lock = Any()

    fun isExpired(trashedAtMs: Long, nowMs: Long = System.currentTimeMillis()): Boolean {
        return (nowMs - trashedAtMs) >= DateGrouper.SEVEN_DAYS_MS
    }

    fun encodeRecord(r: TrashRecord): String {
        return listOf(
            cleanField(r.trashId),
            cleanField(r.originalPath),
            cleanField(r.trashPath),
            r.trashedAtMs.toString(),
            r.dateTakenMs.toString(),
            r.sizeBytes.toString(),
            r.width.toString(),
            r.height.toString(),
            r.durationMs.toString(),
            if (r.isVideo) "1" else "0",
            cleanField(r.mimeType),
            cleanField(r.displayName)
        ).joinToString("\t")
    }

    fun decodeRecord(line: String): TrashRecord? {
        if (line.isBlank()) return null
        val parts = line.split('\t')
        if (parts.size < 12) return null
        return try {
            TrashRecord(
                trashId = parts[0],
                originalPath = parts[1],
                trashPath = parts[2],
                trashedAtMs = parts[3].toLong(),
                dateTakenMs = parts[4].toLong(),
                sizeBytes = parts[5].toLong(),
                width = parts[6].toInt(),
                height = parts[7].toInt(),
                durationMs = parts[8].toLong(),
                isVideo = parts[9] == "1",
                mimeType = parts[10],
                displayName = parts[11]
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun cleanField(value: String): String =
        value.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ')

    fun canUseDirectTrash(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            PermissionHelper.hasAllFilesAccess()
        } else {
            PermissionHelper.hasLegacyWritePermission(context)
        }
    }

    @Suppress("DEPRECATION")
    private fun getTrashDir(context: Context): File {
        val extRoot = Environment.getExternalStorageDirectory()
        val primaryDir = File(extRoot, TRASH_DIR_NAME)
        if (primaryDir.exists() || primaryDir.mkdirs()) {
            ensureNoMedia(primaryDir)
            return primaryDir
        }
        val fallback = context.getExternalFilesDir("RecycleBin") ?: File(context.filesDir, "RecycleBin")
        if (!fallback.exists()) fallback.mkdirs()
        ensureNoMedia(fallback)
        return fallback
    }

    private fun ensureNoMedia(dir: File) {
        val noMedia = File(dir, ".nomedia")
        if (!noMedia.exists()) {
            try {
                noMedia.createNewFile()
            } catch (_: Exception) {
            }
        }
    }

    private fun getIndexFile(context: Context): File =
        File(context.filesDir, INDEX_FILE_NAME)

    private fun loadRecords(context: Context): MutableList<TrashRecord> {
        val file = getIndexFile(context)
        if (!file.exists()) return ArrayList()
        return try {
            file.readLines(Charsets.UTF_8)
                .mapNotNull { decodeRecord(it) }
                .toMutableList()
        } catch (_: Exception) {
            ArrayList()
        }
    }

    private fun saveRecords(context: Context, records: List<TrashRecord>) {
        val file = getIndexFile(context)
        try {
            val content = records.joinToString("\n") { encodeRecord(it) }
            file.writeText(content, Charsets.UTF_8)
        } catch (_: Exception) {
        }
    }

    /**
     * Deletes Recycle Bin items older than 7 days. Called on app launch / bin open
     * so 0% background CPU/RAM is used when Gallery is closed.
     */
    fun purgeExpired(context: Context, nowMs: Long = System.currentTimeMillis()): Int {
        synchronized(lock) {
            val records = loadRecords(context)
            if (records.isEmpty()) return 0
            val kept = ArrayList<TrashRecord>(records.size)
            var removedCount = 0
            for (rec in records) {
                val trashFile = File(rec.trashPath)
                if (isExpired(rec.trashedAtMs, nowMs) || !trashFile.exists()) {
                    if (trashFile.exists()) {
                        trashFile.delete()
                    }
                    removedCount++
                } else {
                    kept.add(rec)
                }
            }
            if (removedCount > 0) {
                saveRecords(context, kept)
            }
            return removedCount
        }
    }

    fun listDirectTrashedItems(context: Context): List<MediaItem> {
        purgeExpired(context)
        synchronized(lock) {
            val records = loadRecords(context)
            val result = ArrayList<MediaItem>(records.size)
            for (rec in records.sortedByDescending { it.trashedAtMs }) {
                val f = File(rec.trashPath)
                if (!f.exists()) continue
                result.add(
                    MediaItem(
                        id = stableTrashRowId(rec.trashId, rec.trashedAtMs),
                        uri = Uri.fromFile(f),
                        path = f.absolutePath,
                        displayName = rec.displayName,
                        bucketId = "recycle_bin",
                        bucketName = "Recycle Bin",
                        dateTakenMs = rec.dateTakenMs,
                        sizeBytes = rec.sizeBytes,
                        width = rec.width,
                        height = rec.height,
                        durationMs = rec.durationMs,
                        mimeType = rec.mimeType,
                        isVideo = rec.isVideo,
                        isTrashed = true,
                        trashedAtMs = rec.trashedAtMs,
                        originalPath = rec.originalPath,
                        trashId = rec.trashId,
                        isSystemTrashed = false
                    )
                )
            }
            return result
        }
    }

    fun moveToDirectTrash(context: Context, items: List<MediaItem>): Int {
        if (items.isEmpty()) return 0
        val trashDir = getTrashDir(context)
        val now = System.currentTimeMillis()
        val movedOldPaths = ArrayList<String>()

        synchronized(lock) {
            val records = loadRecords(context)
            for (item in items) {
                if (item.path.isEmpty()) continue
                val src = File(item.path)
                if (!src.exists()) continue

                var dst = buildSafeTrashFile(trashDir, now, item.id, item.displayName)
                var suffix = 1
                while (dst.exists()) {
                    dst = buildSafeTrashFile(trashDir, now + suffix, item.id, item.displayName)
                    suffix++
                }
                val trashId = dst.name
                if (!moveFile(src, dst)) continue

                records.add(
                    TrashRecord(
                        trashId = trashId,
                        originalPath = src.absolutePath,
                        trashPath = dst.absolutePath,
                        trashedAtMs = now,
                        dateTakenMs = item.dateTakenMs,
                        sizeBytes = if (item.sizeBytes > 0L) item.sizeBytes else dst.length(),
                        width = item.width,
                        height = item.height,
                        durationMs = item.durationMs,
                        isVideo = item.isVideo,
                        mimeType = item.mimeType,
                        displayName = item.displayName
                    )
                )
                movedOldPaths.add(src.absolutePath)
            }
            if (movedOldPaths.isNotEmpty()) {
                saveRecords(context, records)
            }
        }

        if (movedOldPaths.isNotEmpty()) {
            MediaScannerConnection.scanFile(
                context.applicationContext,
                movedOldPaths.toTypedArray(),
                null,
                null
            )
        }
        return movedOldPaths.size
    }

    fun restoreFromDirectTrash(context: Context, items: List<MediaItem>): Int {
        if (items.isEmpty()) return 0
        val trashIds = items.map { it.trashId }.toHashSet()
        val restoredPaths = ArrayList<String>()
        val restoredMimes = ArrayList<String>()

        synchronized(lock) {
            val records = loadRecords(context)
            val remaining = ArrayList<TrashRecord>(records.size)
            for (rec in records) {
                if (!trashIds.contains(rec.trashId)) {
                    remaining.add(rec)
                    continue
                }
                val src = File(rec.trashPath)
                if (!src.exists()) continue

                val dst = uniqueRestoreTarget(rec.originalPath)
                dst.parentFile?.let { if (!it.exists()) it.mkdirs() }

                if (moveFile(src, dst)) {
                    restoredPaths.add(dst.absolutePath)
                    restoredMimes.add(rec.mimeType)
                } else {
                    remaining.add(rec)
                }
            }
            saveRecords(context, remaining)
        }

        if (restoredPaths.isNotEmpty()) {
            MediaScannerConnection.scanFile(
                context.applicationContext,
                restoredPaths.toTypedArray(),
                restoredMimes.toTypedArray(),
                null
            )
        }
        return restoredPaths.size
    }

    fun deletePermanentlyDirect(context: Context, items: List<MediaItem>): Int {
        if (items.isEmpty()) return 0
        val trashIds = items.map { it.trashId }.toHashSet()
        var deleted = 0

        synchronized(lock) {
            val records = loadRecords(context)
            val remaining = ArrayList<TrashRecord>(records.size)
            for (rec in records) {
                if (trashIds.contains(rec.trashId)) {
                    val f = File(rec.trashPath)
                    if (!f.exists() || f.delete()) {
                        deleted++
                    } else {
                        remaining.add(rec)
                    }
                } else {
                    remaining.add(rec)
                }
            }
            saveRecords(context, remaining)
        }
        return deleted
    }

    @RequiresApi(Build.VERSION_CODES.R)
    fun createSystemTrashIntent(
        context: Context,
        items: List<MediaItem>,
        trash: Boolean
    ): IntentSender? {
        val uris = items.filter { it.id > 0L }.map { it.uri }
        if (uris.isEmpty()) return null
        return MediaStore.createTrashRequest(context.contentResolver, uris, trash).intentSender
    }

    @RequiresApi(Build.VERSION_CODES.R)
    fun createSystemDeleteIntent(
        context: Context,
        items: List<MediaItem>
    ): IntentSender? {
        val uris = items.filter { it.id > 0L }.map { it.uri }
        if (uris.isEmpty()) return null
        return MediaStore.createDeleteRequest(context.contentResolver, uris).intentSender
    }

    internal fun stableTrashRowId(trashId: String, trashedAtMs: Long): Long {
        var h = 1125899906842597L xor trashedAtMs
        for (i in 0 until trashId.length) {
            h = 31L * h + trashId[i].code.toLong()
        }
        val mag = (h and 0x3FFFFFFFFFFFFFFFL) + 1L
        return -mag
    }

    internal fun buildSafeTrashFile(
        trashDir: File,
        nowMs: Long,
        itemId: Long,
        displayName: String
    ): File {
        val clean = displayName.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val base = File(clean)
        val ext = base.extension.take(10)
        val stem = base.nameWithoutExtension.take(40).ifEmpty { "media" }
        val shortName = if (ext.isNotEmpty()) "$stem.$ext" else stem
        return File(trashDir, "${nowMs}_${itemId}_$shortName")
    }

    internal fun uniqueRestoreTarget(originalPath: String): File {
        val primary = File(originalPath)
        if (!primary.exists()) return primary
        val parent = primary.parentFile
        val stem = primary.nameWithoutExtension
        val ext = primary.extension
        var counter = 1
        while (true) {
            val suffix = if (counter == 1) "_restored" else "_restored_$counter"
            val name = if (ext.isNotEmpty()) "$stem$suffix.$ext" else "$stem$suffix"
            val candidate = File(parent, name)
            if (!candidate.exists()) return candidate
            counter++
        }
    }

    internal fun moveFile(src: File, dst: File): Boolean {
        val mtime = src.lastModified()
        if (src.renameTo(dst)) return true
        return try {
            FileInputStream(src).use { input ->
                FileOutputStream(dst).use { output ->
                    val buf = ByteArray(32 * 1024)
                    while (true) {
                        val read = input.read(buf)
                        if (read == -1) break
                        output.write(buf, 0, read)
                    }
                    output.flush()
                }
            }
            if (dst.length() == src.length()) {
                if (!src.delete()) {
                    dst.delete()
                    return false
                }
                if (mtime > 0L) {
                    try {
                        dst.setLastModified(mtime)
                    } catch (_: Exception) {
                    }
                }
                true
            } else {
                dst.delete()
                false
            }
        } catch (_: Exception) {
            dst.delete()
            false
        }
    }
}
