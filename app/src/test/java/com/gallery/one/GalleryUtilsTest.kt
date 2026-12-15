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

    @Test
    fun calculateInSampleSize_capsTallLongScreenshotsUnderTextureLimit() {
        val sample = ThumbLoader.calculateInSampleSize(
            width = 1080,
            height = 10000,
            reqWidth = 1440,
            reqHeight = 1440,
            maxTextureSide = 3840
        )
        assertTrue(sample >= 4)
        assertTrue(10000 / sample <= 3840)

        val thumbSample = ThumbLoader.calculateInSampleSize(
            width = 4000,
            height = 3000,
            reqWidth = 360,
            reqHeight = 360,
            maxTextureSide = 3840
        )
        assertTrue(thumbSample >= 4)
    }

    @Test
    fun safeTrashFile_and_uniqueRestoreTarget_avoidCollisionsAndLengthLimit() {
        val root = File(System.getProperty("java.io.tmpdir"), "gallery_trash_${System.nanoTime()}")
        root.mkdirs()
        try {
            val longName = "a".repeat(220) + ".jpg"
            val trashFile = TrashManager.buildSafeTrashFile(root, 1797000000000L, 42L, longName)
            assertTrue(trashFile.name.length <= 120)
            assertTrue(trashFile.name.endsWith(".jpg"))

            val orig = File(root, "photo.jpg").apply { writeText("1") }
            val r1 = File(root, "photo_restored.jpg").apply { writeText("2") }
            assertTrue(orig.exists() && r1.exists())
            val nextTarget = TrashManager.uniqueRestoreTarget(orig.absolutePath)
            assertEquals("photo_restored_2.jpg", nextTarget.name)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun daysLeftFromExpiry_handlesSystemTrashExpiry() {
        val now = 1_700_000_000_000L
        val oneDayMs = 24L * 60L * 60L * 1000L
        assertEquals(30, DateGrouper.daysLeftFromExpiry(now + 30 * oneDayMs, now))
        assertEquals(1, DateGrouper.daysLeftFromExpiry(now + oneDayMs / 2, now))
        assertEquals(0, DateGrouper.daysLeftFromExpiry(now - 1000L, now))
    }

    @Test
    fun stableTrashRowId_isAlwaysNegativeDeterministicAndDistinct() {
        val id1 = TrashManager.stableTrashRowId("1797372013221_10_a.jpg", 1797372013221L)
        val id2 = TrashManager.stableTrashRowId("1797372013221_11_b.jpg", 1797372013221L)
        assertTrue(id1 < 0L)
        assertTrue(id2 < 0L)
        assertEquals(id1, TrashManager.stableTrashRowId("1797372013221_10_a.jpg", 1797372013221L))
        assertFalse(id1 == id2)
    }

    @Test
    fun isVideoMimeOrPath_classifiesCameraAndFileManagerInputs() {
        assertTrue(ExternalMediaResolver.isVideoMimeOrPath("video/mp4", "VID_01.mp4"))
        assertTrue(ExternalMediaResolver.isVideoMimeOrPath(null, "/sdcard/Movies/clip.mkv"))
        assertFalse(ExternalMediaResolver.isVideoMimeOrPath("image/jpeg", "IMG_01.jpg"))
        assertFalse(ExternalMediaResolver.isVideoMimeOrPath(null, "/sdcard/Pictures/1.png"))
    }
}
