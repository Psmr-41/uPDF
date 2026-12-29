package com.example.tippdf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.io.path.createTempDirectory

class OverlayImageGarbageCollectorTest {

    private val nowMs = 1_750_000_000_000L
    private val oldTimeMs = nowMs - 60L * 60L * 1000L // 1 saat once
    private val recentTimeMs = nowMs - 60L * 1000L    // 1 dakika once (< 10 dk esigi)

    private fun createDummyImage(imagesDir: File, name: String, modifiedMs: Long): File {
        imagesDir.mkdirs()
        return File(imagesDir, name).apply {
            writeBytes(byteArrayOf(1, 2, 3, 4))
            setLastModified(modifiedMs)
        }
    }

    @Test
    fun collect_preservesAllActiveSourcesAndDeletesOnlyOldOrphans() {
        val filesDir = createTempDirectory("gc_full_sources_test").toFile()
        try {
            val imagesDir = File(filesDir, OverlayImageGarbageCollector.OVERLAY_IMAGES_DIR_NAME)
            val annotationsDir = File(filesDir, OverlayImageGarbageCollector.ANNOTATIONS_DIR_NAME).apply { mkdirs() }
            val notebooksDir = File(filesDir, OverlayImageGarbageCollector.NOTEBOOKS_DIR_NAME).apply { mkdirs() }
            val ghostDir = File(filesDir, OverlayImageGarbageCollector.GHOST_SHEETS_DIR_NAME).apply { mkdirs() }

            val imgShaAnn = createDummyImage(imagesDir, "img_ann_sha.png", oldTimeMs)
            val imgLegacyAnn = createDummyImage(imagesDir, "img_ann_legacy.jpg", oldTimeMs)
            val imgNbNote = createDummyImage(imagesDir, "img_nb_note.png", oldTimeMs)
            val imgNbSlideRef = createDummyImage(imagesDir, "img_nb_slide_ref.jpg", oldTimeMs)
            val imgGhostSheet = createDummyImage(imagesDir, "img_ghost_sheet.png", oldTimeMs)
            val imgAltPathPrefix = createDummyImage(imagesDir, "img_alt_prefix.png", oldTimeMs)
            val imgOldOrphan = createDummyImage(imagesDir, "img_old_orphan.jpg", oldTimeMs)
            val imgRecentOrphan = createDummyImage(imagesDir, "img_recent_orphan.png", recentTimeMs)
            val imgFutureOrphan = createDummyImage(imagesDir, "img_future_orphan.png", nowMs + 60_000L)

            // 1a. pdf_annotations SHA-256 dosyasi
            val shaUri = "file:///ders/kardiyoloji.pdf"
            AnnotationStore.saveToDir(
                dir = annotationsDir,
                uriString = shaUri,
                snapshot = DocumentAnnotations(
                    imageNotesByPage = mapOf(
                        0 to listOf(
                            ImageNoteItem(id = 1L, xNorm = 0.1f, yNorm = 0.1f, widthNorm = 0.2f, heightNorm = 0.2f, filePath = imgShaAnn.absolutePath),
                            // Farkli Android symlink prefix'ini (/data/data/... vs /data/user/0/...) simule eder
                            ImageNoteItem(id = 2L, xNorm = 0.2f, yNorm = 0.2f, widthNorm = 0.2f, heightNorm = 0.2f, filePath = "/data/data/com.example.tippdf/files/pdf_overlay_images/${imgAltPathPrefix.name}")
                        )
                    )
                )
            )

            // 1b. pdf_annotations legacy hashCode dosyasi
            val legacyUri = "file:///ders/eski_noroloji.pdf"
            File(annotationsDir, AnnotationStore.legacyStorageFileName(legacyUri)).writeText(
                AnnotationStore.serializeToJsonString(
                    DocumentAnnotations(
                        imageNotesByPage = mapOf(
                            3 to listOf(
                                ImageNoteItem(id = 3L, xNorm = 0.1f, yNorm = 0.1f, widthNorm = 0.2f, heightNorm = 0.2f, filePath = imgLegacyAnn.absolutePath)
                            )
                        )
                    )
                ),
                Charsets.UTF_8
            )

            // 2a. infinite_notebooks/index.json (dizi JSON; notebook semasi beklenmemeli)
            File(notebooksDir, "index.json").writeText(
                """[{"id":"100_123","title":"Anatomi Defteri","template":"LINED","theme":"WHITE","updatedMs":1700000000000}]""",
                Charsets.UTF_8
            )

            // 2b. infinite_notebooks/nb_*.json (hem images[].fp hem slideCards[].refFp)
            File(notebooksDir, "nb_100_123.json").writeText(
                SimpleJsonCodec.encode(
                    mapOf(
                        "v" to 3,
                        "strokes" to emptyList<Any>(),
                        "texts" to emptyList<Any>(),
                        "images" to listOf(
                            mapOf("id" to 10L, "fp" to imgNbNote.absolutePath)
                        ),
                        "slideCards" to listOf(
                            mapOf("id" to 20L, "sn" to 1, "refFp" to imgNbSlideRef.absolutePath)
                        )
                    )
                ),
                Charsets.UTF_8
            )

            // 3. pdf_ghost_sheets/ghost_*.json (sheets.<p>.images[].fp)
            val ghostFile = File(ghostDir, PdfGhostSheetStore.storageFileName("file:///ders/farmakoloji.pdf"))
            PdfGhostSheetStore.saveToFile(
                ghostFile,
                DocumentGhostSheets(
                    sheetsByPage = mapOf(
                        2 to PageGhostSheet(
                            imageNotes = listOf(
                                ImageNoteItem(id = 30L, xNorm = 0.1f, yNorm = 0.1f, widthNorm = 0.3f, heightNorm = 0.2f, filePath = imgGhostSheet.absolutePath)
                            )
                        )
                    )
                )
            )

            val result = OverlayImageGarbageCollector.collect(
                filesDir = filesDir,
                minAgeMs = OverlayImageGarbageCollector.DEFAULT_MIN_AGE_MS,
                nowMs = nowMs
            )

            assertTrue(result.executed)
            assertNull(result.abortedReason)
            assertEquals(9, result.scannedImageCount)
            assertEquals(1, result.deletedCount)
            assertEquals(2, result.skippedRecentCount)

            // Aktif referansli tum gorseller korunmali
            assertTrue(imgShaAnn.exists())
            assertTrue(imgLegacyAnn.exists())
            assertTrue(imgNbNote.exists())
            assertTrue(imgNbSlideRef.exists())
            assertTrue(imgGhostSheet.exists())
            assertTrue(imgAltPathPrefix.exists())

            // Yas esigini gecmemis veya saat geri alinmis yetimler korunmali
            assertTrue(imgRecentOrphan.exists())
            assertTrue(imgFutureOrphan.exists())

            // Yalnızca yas esigini gecmis gercek yetim silinmeli
            assertFalse(imgOldOrphan.exists())
        } finally {
            filesDir.deleteRecursively()
        }
    }

    @Test
    fun collect_skipsOrphanWithUnknownLastModifiedZero() {
        val filesDir = createTempDirectory("gc_zero_mtime_test").toFile()
        try {
            val imagesDir = File(filesDir, OverlayImageGarbageCollector.OVERLAY_IMAGES_DIR_NAME)
            val zeroTimeOrphan = createDummyImage(imagesDir, "img_zero_mtime.png", oldTimeMs)
            val setZeroOk = zeroTimeOrphan.setLastModified(0L)
            if (setZeroOk && zeroTimeOrphan.lastModified() == 0L) {
                val result = OverlayImageGarbageCollector.collect(
                    filesDir = filesDir,
                    minAgeMs = 0L,
                    nowMs = nowMs
                )
                assertTrue(result.executed)
                assertEquals(0, result.deletedCount)
                assertEquals(1, result.skippedUnknownAgeCount)
                assertTrue(zeroTimeOrphan.exists())
            }
        } finally {
            filesDir.deleteRecursively()
        }
    }

    @Test
    fun collect_abortsWithoutDeletingWhenAnnotationJsonIsCorrupted() {
        val filesDir = createTempDirectory("gc_corrupt_ann_test").toFile()
        try {
            val imagesDir = File(filesDir, OverlayImageGarbageCollector.OVERLAY_IMAGES_DIR_NAME)
            val annotationsDir = File(filesDir, OverlayImageGarbageCollector.ANNOTATIONS_DIR_NAME).apply { mkdirs() }

            val orphan = createDummyImage(imagesDir, "img_orphan.png", oldTimeMs)
            File(annotationsDir, "ink_corrupt.json").writeText("{not valid json", Charsets.UTF_8)

            val result = OverlayImageGarbageCollector.collect(filesDir = filesDir, minAgeMs = 0L, nowMs = nowMs)
            assertFalse(result.executed)
            assertNotNull(result.abortedReason)
            assertTrue(result.abortedReason!!.startsWith("corrupt_json:"))
            assertEquals(0, result.deletedCount)
            assertTrue("Bozuk JSON varken hicbir gorsel silinmemeli", orphan.exists())
        } finally {
            filesDir.deleteRecursively()
        }
    }

    @Test
    fun collect_abortsWithoutDeletingWhenNotebookIndexIsCorruptedOrDataIsEmpty() {
        val filesDir = createTempDirectory("gc_corrupt_nb_test").toFile()
        try {
            val imagesDir = File(filesDir, OverlayImageGarbageCollector.OVERLAY_IMAGES_DIR_NAME)
            val notebooksDir = File(filesDir, OverlayImageGarbageCollector.NOTEBOOKS_DIR_NAME).apply { mkdirs() }

            val orphan = createDummyImage(imagesDir, "img_orphan.png", oldTimeMs)

            // 1. Bozuk index.json -> iptal
            val indexFile = File(notebooksDir, "index.json")
            indexFile.writeText("[{\"id\":\"1\"", Charsets.UTF_8)
            val resIndex = OverlayImageGarbageCollector.collect(filesDir = filesDir, minAgeMs = 0L, nowMs = nowMs)
            assertFalse(resIndex.executed)
            assertTrue(orphan.exists())

            // 2. Gecerli index.json ama 0-byte nb_*.json -> iptal
            indexFile.writeText("[]", Charsets.UTF_8)
            File(notebooksDir, "nb_empty.json").writeText("", Charsets.UTF_8)
            val resEmpty = OverlayImageGarbageCollector.collect(filesDir = filesDir, minAgeMs = 0L, nowMs = nowMs)
            assertFalse(resEmpty.executed)
            assertTrue(resEmpty.abortedReason!!.startsWith("empty_json:"))
            assertTrue(orphan.exists())
        } finally {
            filesDir.deleteRecursively()
        }
    }

    @Test
    fun collect_abortsWithoutDeletingWhenActiveTmpFileExists() {
        val filesDir = createTempDirectory("gc_active_tmp_test").toFile()
        try {
            val imagesDir = File(filesDir, OverlayImageGarbageCollector.OVERLAY_IMAGES_DIR_NAME)
            val ghostDir = File(filesDir, OverlayImageGarbageCollector.GHOST_SHEETS_DIR_NAME).apply { mkdirs() }

            val orphan = createDummyImage(imagesDir, "img_orphan.png", oldTimeMs)
            File(ghostDir, "ghost_writing.json.tmp").writeText("{\"v\":1}", Charsets.UTF_8)

            val result = OverlayImageGarbageCollector.collect(filesDir = filesDir, minAgeMs = 0L, nowMs = nowMs)
            assertFalse(result.executed)
            assertTrue(result.abortedReason!!.startsWith("active_tmp_file:"))
            assertEquals(0, result.deletedCount)
            assertTrue("Aktif .tmp dosyasi varken hicbir gorsel silinmemeli", orphan.exists())
        } finally {
            filesDir.deleteRecursively()
        }
    }
}
