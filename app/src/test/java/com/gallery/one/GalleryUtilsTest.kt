package com.gallery.one

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class GalleryUtilsTest {

    @Test
    fun formatDuration_formatsMinutesAndHours() {
        assertEquals("0:09", DateGrouper.formatDuration(9_000L))
        assertEquals("1:25", DateGrouper.formatDuration(85_000L))
        assertEquals("1:01:05", DateGrouper.formatDuration(3_665_000L))
    }

    @Test
    fun formatBytes_scalesCleanly() {
        assertEquals("512 B", DateGrouper.formatBytes(512L))
        assertEquals("2.0 KB", DateGrouper.formatBytes(2048L))
        assertEquals("1.50 MB", DateGrouper.formatBytes(1572864L))
    }

    @Test
    fun daysLeft_and_isExpired_respectSevenDayWindow() {
        val now = 1_700_000_000_000L
        val oneDayMs = 24L * 60L * 60L * 1000L

        assertEquals(7, DateGrouper.daysLeft(now, now))
        assertEquals(5, DateGrouper.daysLeft(now - 2 * oneDayMs, now))
        assertFalse(TrashManager.isExpired(now - 6 * oneDayMs, now))
        assertTrue(TrashManager.isExpired(now - 7 * oneDayMs, now))
        assertEquals(0, DateGrouper.daysLeft(now - 8 * oneDayMs, now))
    }

    @Test
    fun trashRecord_roundTrip_preservesFields() {
        val original = TrashManager.TrashRecord(
            trashId = "t_1",
            originalPath = "/sdcard/DCIM/Camera/IMG_001.jpg",
            trashPath = "/sdcard/.GalleryRecycleBin/t_1_IMG_001.jpg",
            trashedAtMs = 1700000000000L,
            dateTakenMs = 1699990000000L,
            sizeBytes = 245000L,
            width = 1920,
            height = 1080,
            durationMs = 0L,
            isVideo = false,
            mimeType = "image/jpeg",
            displayName = "IMG_001.jpg"
        )
        val encoded = TrashManager.encodeRecord(original)
        val decoded = TrashManager.decodeRecord(encoded)
        assertNotNull(decoded)
        assertEquals(original, decoded)
        assertNull(TrashManager.decodeRecord("corrupt_line"))
    }

    @Test
    fun isFileConfirmedMissing_detectsDeletedFileAndDeletedFolder() {
        val root = File(System.getProperty("java.io.tmpdir"), "gallery_test_${System.nanoTime()}")
        root.mkdirs()
        try {
            val albumDir = File(root, "AlbumA").apply { mkdirs() }
            val existing = File(albumDir, "photo.jpg").apply { writeText("ok") }
            assertFalse(MediaRepository.isFileConfirmedMissing(existing.absolutePath, false))

            existing.delete()
            assertTrue(MediaRepository.isFileConfirmedMissing(existing.absolutePath, false))

            albumDir.deleteRecursively()
            assertTrue(MediaRepository.isFileConfirmedMissing(existing.absolutePath, false))
        } finally {
            root.deleteRecursively()
        }
    }
}
