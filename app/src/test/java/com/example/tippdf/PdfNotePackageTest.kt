package com.example.tippdf

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.io.path.createTempDirectory

class PdfNotePackageTest {

    private fun sampleStroke(id: Long, x: Float, y: Float, color: Int = 0xFF1E88E5.toInt()): InkStroke =
        InkStroke(
            id = id,
            tool = StrokeToolType.PEN,
            penStyle = PenStyle.FOUNTAIN,
            colorArgb = color,
            widthNorm = 0.005f,
            points = listOf(
                NormPoint(x, y, 0.4f),
                NormPoint(x + 0.1f, y + 0.08f, 0.75f)
            )
        )

    private fun sampleText(id: Long, text: String, x: Float = 0.2f, y: Float = 0.3f): TextNoteItem =
        TextNoteItem(
            id = id,
            xNorm = x,
            yNorm = y,
            widthNorm = 0.38f,
            text = text,
            bold = true
        )

    private fun sampleImage(id: Long, filePath: String, x: Float = 0.15f, y: Float = 0.2f): ImageNoteItem =
        ImageNoteItem(
            id = id,
            xNorm = x,
            yNorm = y,
            widthNorm = 0.32f,
            heightNorm = 0.24f,
            rotationDeg = 12f,
            filePath = filePath,
            cropLeft = 0.05f,
            cropTop = 0.05f,
            cropRight = 0.95f,
            cropBottom = 0.95f,
            opacity = 0.9f
        )

    private fun sampleTape(id: Long, x: Float = 0.25f, y: Float = 0.45f): StudyTapeItem =
        StudyTapeItem(
            id = id,
            xNorm = x,
            yNorm = y,
            widthNorm = 0.28f,
            heightNorm = 0.06f,
            colorArgb = OverlayPalettes.tapeColors[0],
            rotationDeg = 4f,
            opacity = 0.85f
        )

    @Test
    fun roundTrip_exportsAllFourLayersWithDeduplicatedImages_andImportsToDifferentUri() {
        val srcFilesDir = createTempDirectory("pkg_src_files_").toFile()
        val dstFilesDir = createTempDirectory("pkg_dst_files_").toFile()
        val workDir = createTempDirectory("pkg_work_").toFile()
        try {
            val srcUri = "content://com.android.providers.downloads.documents/document/101"
            val dstUri = "content://com.android.providers.downloads.documents/document/999"

            // Aynı içeriğe sahip iki görsel dosyası (tekilleştirme doğrulaması) + 1 farklı görsel
            val srcImagesDir = File(srcFilesDir, OverlayImageGarbageCollector.OVERLAY_IMAGES_DIR_NAME).apply { mkdirs() }
            val imgBytesA = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 1, 2, 3, 4, 5, 6, 7, 8)
            val imgBytesB = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 9, 10, 11, 12)
            val imgA1 = File(srcImagesDir, "orig_a1.png").apply { writeBytes(imgBytesA) }
            val imgA2Duplicate = File(srcImagesDir, "orig_a2_dup.png").apply { writeBytes(imgBytesA) }
            val imgB = File(srcImagesDir, "orig_b.jpg").apply { writeBytes(imgBytesB) }

            val fakePdf = File(workDir, "kardiyoloji.pdf").apply {
                writeBytes("%PDF-1.4\n%fake-kardiyoloji-content\n".toByteArray(Charsets.UTF_8))
            }

            // 4 katmanı kaynak dizine kaydet
            val srcAnnotations = DocumentAnnotations(
                strokesByPage = mapOf(0 to listOf(sampleStroke(11L, 0.1f, 0.2f))),
                textNotesByPage = mapOf(1 to listOf(sampleText(22L, "Mitral kapak notu"))),
                imageNotesByPage = mapOf(
                    0 to listOf(sampleImage(33L, imgA1.absolutePath)),
                    2 to listOf(sampleImage(34L, imgB.absolutePath))
                ),
                studyTapesByPage = mapOf(1 to listOf(sampleTape(44L)))
            )
            AnnotationStore.saveToDir(File(srcFilesDir, AnnotationStore.STORAGE_DIR_NAME), srcUri, srcAnnotations)

            val srcGhostSheets = DocumentGhostSheets(
                sheetsByPage = mapOf(
                    0 to PageGhostSheet(
                        strokes = listOf(sampleStroke(55L, 0.3f, 0.3f)),
                        textNotes = listOf(sampleText(56L, "Hayalet özet")),
                        imageNotes = listOf(sampleImage(57L, imgA2Duplicate.absolutePath)),
                        settings = GhostSheetSettings(
                            template = NotebookTemplate.GRID,
                            paperTheme = NotebookPaperTheme.CREAM,
                            showPdfReference = true,
                            referenceOpacity = 0.25f
                        )
                    )
                )
            )
            PdfGhostSheetStore.saveToFile(
                File(File(srcFilesDir, PdfGhostSheetStore.STORAGE_DIR_NAME), PdfGhostSheetStore.storageFileName(srcUri)),
                srcGhostSheets
            )

            val srcBookmarks = DocumentBookmarks(
                mapOf(
                    0 to PageBookmark(0, "Sınavda çıkar", BookmarkColor.RED, 1700000001000L),
                    3 to PageBookmark(3, "EKG Tablosu", BookmarkColor.BLUE, 1700000002000L)
                )
            )
            PageBookmarkStore.saveToFile(
                File(File(srcFilesDir, PageBookmarkStore.STORAGE_DIR_NAME), PageBookmarkStore.storageFileName(srcUri)),
                srcBookmarks
            )

            val srcMargins = DocumentPageMargins(
                defaultMargin = PageMarginConfig(right = 0.45f, template = MarginPaperTemplate.LINED),
                pageOverrides = mapOf(
                    0 to PageMarginConfig.NONE,
                    2 to PageMarginConfig(bottom = 0.35f, template = MarginPaperTemplate.DOTTED, paperTone = MarginPaperTone.CREAM)
                )
            )
            PageMarginStore.saveToFile(
                File(File(srcFilesDir, PageMarginStore.STORAGE_DIR_NAME), PageMarginStore.storageFileName(srcUri)),
                srcMargins
            )

            // 1. Dışa aktar (not-only paket)
            val pkgFile = File(workDir, PdfNotePackageEngine.buildPackageFileName("Kardiyoloji Ders 1"))
            assertTrue(pkgFile.name.endsWith(NOTE_PACKAGE_EXTENSION))

            val manifest = PdfNotePackageEngine.exportFromFilesDir(
                filesDir = srcFilesDir,
                uriString = srcUri,
                outputFile = pkgFile,
                title = "Kardiyoloji Ders 1",
                pageCount = 10,
                sourcePdfFile = fakePdf,
                includeSourcePdf = false
            )

            assertEquals(NOTE_PACKAGE_FORMAT, manifest.format)
            assertEquals(10, manifest.pageCount)
            assertFalse(manifest.includesSourcePdf)
            assertEquals(2, manifest.summary.bundledImageCount) // imgA1 ve imgA2Duplicate tekilleştirildi!
            assertEquals(0, manifest.summary.missingImageCount)

            // 2. ZIP yapısını doğrudan doğrula (göreli yol + tekilleştirme)
            ZipFile(pkgFile).use { zip ->
                val names = zip.entries().asSequence().map { it.name }.toSet()
                assertTrue(PKG_ENTRY_MANIFEST in names)
                assertTrue(PKG_ENTRY_ANNOTATIONS in names)
                assertTrue(PKG_ENTRY_GHOST_SHEETS in names)
                assertTrue(PKG_ENTRY_BOOKMARKS in names)
                assertTrue(PKG_ENTRY_MARGINS in names)
                assertFalse(PKG_ENTRY_SOURCE_PDF in names)

                val imageEntries = names.filter { it.startsWith(PKG_IMAGES_PREFIX) }
                assertEquals(2, imageEntries.size)

                val annRaw = zip.getInputStream(zip.getEntry(PKG_ENTRY_ANNOTATIONS)).readBytes().toString(Charsets.UTF_8)
                val ghostRaw = zip.getInputStream(zip.getEntry(PKG_ENTRY_GHOST_SHEETS)).readBytes().toString(Charsets.UTF_8)
                assertFalse("Mutlak kaynak yolu JSON içinde kalmamalı", annRaw.contains(srcFilesDir.absolutePath))
                assertFalse("Mutlak kaynak yolu ghost JSON içinde kalmamalı", ghostRaw.contains(srcFilesDir.absolutePath))
                assertTrue(annRaw.contains("images/img_"))
                assertTrue(ghostRaw.contains("images/img_"))
            }

            // 3. Farklı hedef dizine ve farklı URI'ye içe aktar
            val importRes = FileInputStream(pkgFile).use { fis ->
                PdfNotePackageEngine.importPackageToFilesDir(
                    zipInputStream = fis,
                    filesDir = dstFilesDir,
                    targetUriString = dstUri,
                    targetPageCount = 10,
                    mode = NotePackageImportMode.REPLACE
                )
            }

            assertEquals(0, importRes.skippedOutOfRangePages)
            assertEquals(0, importRes.missingImageRefs)
            assertEquals(2, importRes.copiedImagePaths.size)

            // 4. Hedef 4 store'dan diskten geri oku ve doğrula
            val loadedAnn = AnnotationStore.loadFromDir(
                File(dstFilesDir, AnnotationStore.STORAGE_DIR_NAME),
                dstUri,
                verifyImageFilesExist = true
            )
            assertEquals(1, loadedAnn.strokesByPage[0]?.size)
            assertEquals("Mitral kapak notu", loadedAnn.textNotesByPage[1]?.first()?.text)
            assertEquals(1, loadedAnn.imageNotesByPage[0]?.size)
            assertEquals(1, loadedAnn.imageNotesByPage[2]?.size)
            assertEquals(1, loadedAnn.studyTapesByPage[1]?.size)

            val loadedImg0File = File(loadedAnn.imageNotesByPage[0]!!.first().filePath)
            val loadedImg2File = File(loadedAnn.imageNotesByPage[2]!!.first().filePath)
            assertTrue(loadedImg0File.exists())
            assertTrue(loadedImg2File.exists())
            assertArrayEquals(imgBytesA, loadedImg0File.readBytes())
            assertArrayEquals(imgBytesB, loadedImg2File.readBytes())

            val loadedGhost = PdfGhostSheetStore.loadFromFile(
                File(File(dstFilesDir, PdfGhostSheetStore.STORAGE_DIR_NAME), PdfGhostSheetStore.storageFileName(dstUri)),
                verifyImageFilesExist = true
            )
            val sheet0 = loadedGhost.sheetsByPage[0]
            assertNotNull(sheet0)
            assertEquals("Hayalet özet", sheet0!!.textNotes.first().text)
            assertEquals(NotebookTemplate.GRID, sheet0.settings.template)
            assertEquals(NotebookPaperTheme.CREAM, sheet0.settings.paperTheme)
            assertArrayEquals(imgBytesA, File(sheet0.imageNotes.first().filePath).readBytes())

            val loadedBm = PageBookmarkStore.loadFromFile(
                File(File(dstFilesDir, PageBookmarkStore.STORAGE_DIR_NAME), PageBookmarkStore.storageFileName(dstUri))
            )
            assertEquals(2, loadedBm.count)
            assertEquals("Sınavda çıkar", loadedBm.get(0)?.label)
            assertEquals(BookmarkColor.BLUE, loadedBm.get(3)?.color)

            val loadedMargin = PageMarginStore.loadFromFile(
                File(File(dstFilesDir, PageMarginStore.STORAGE_DIR_NAME), PageMarginStore.storageFileName(dstUri))
            )
            assertEquals(0.45f, loadedMargin.defaultMargin.right, 1e-4f)
            assertFalse(loadedMargin.effectiveMarginForPage(0).hasExpansion)
            assertEquals(0.35f, loadedMargin.effectiveMarginForPage(2).bottom, 1e-4f)

            // 5. Yetim görsel temizleyicisi içe aktarılan görselleri koruyor olmalı
            val gcResult = OverlayImageGarbageCollector.collect(
                filesDir = dstFilesDir,
                minAgeMs = 0L,
                nowMs = System.currentTimeMillis() + 60_000L
            )
            assertTrue(gcResult.executed)
            assertEquals(0, gcResult.deletedCount)
        } finally {
            srcFilesDir.deleteRecursively()
            dstFilesDir.deleteRecursively()
            workDir.deleteRecursively()
        }
    }

    @Test
    fun mergeAndReplaceModes_handleExistingDataIdsAndImagesCorrectly() {
        val srcFilesDir = createTempDirectory("pkg_merge_src_").toFile()
        val dstFilesDir = createTempDirectory("pkg_merge_dst_").toFile()
        val workDir = createTempDirectory("pkg_merge_work_").toFile()
        try {
            val srcUri = "file:///src.pdf"
            val dstUri = "file:///dst.pdf"

            // Kaynak pakette ID'ler kasıtlı olarak hedeftekilerle AYNI (100L, 200L, 300L, 400L)
            val srcImg = File(File(srcFilesDir, "pdf_overlay_images").apply { mkdirs() }, "shared_name.png").apply {
                writeBytes(byteArrayOf(10, 20, 30, 40))
            }
            val pkgFile = File(workDir, "incoming.updfpkg.zip")
            PdfNotePackageEngine.exportFromFilesDir(
                filesDir = srcFilesDir,
                uriString = srcUri,
                outputFile = pkgFile,
                title = "Gelen Notlar",
                pageCount = 6,
                annotationsOverride = DocumentAnnotations(
                    strokesByPage = mapOf(0 to listOf(sampleStroke(100L, 0.5f, 0.5f))),
                    textNotesByPage = mapOf(0 to listOf(sampleText(200L, "Paketten metin"))),
                    imageNotesByPage = mapOf(0 to listOf(sampleImage(300L, srcImg.absolutePath))),
                    studyTapesByPage = mapOf(0 to listOf(sampleTape(400L)))
                ),
                ghostSheetsOverride = DocumentGhostSheets(
                    mapOf(
                        0 to PageGhostSheet(
                            strokes = listOf(sampleStroke(500L, 0.6f, 0.6f)),
                            settings = GhostSheetSettings(template = NotebookTemplate.DOTTED)
                        ),
                        2 to PageGhostSheet(
                            textNotes = listOf(sampleText(501L, "Yeni sayfa yaprağı")),
                            settings = GhostSheetSettings(template = NotebookTemplate.LINED)
                        )
                    )
                ),
                bookmarksOverride = DocumentBookmarks(
                    mapOf(
                        0 to PageBookmark(0, "Paketteki etiket", BookmarkColor.GREEN),
                        3 to PageBookmark(3, "Yeni yer imi", BookmarkColor.PURPLE)
                    )
                ),
                marginsOverride = DocumentPageMargins(
                    defaultMargin = PageMarginConfig(bottom = 0.5f),
                    pageOverrides = mapOf(
                        1 to PageMarginConfig(left = 0.2f),
                        4 to PageMarginConfig(top = 0.3f)
                    )
                )
            )

            // Hedefte aynı isimde görsel + aynı ID'lerde mevcut veriler oluştur
            val dstImg = File(File(dstFilesDir, "pdf_overlay_images").apply { mkdirs() }, "shared_name.png").apply {
                writeBytes(byteArrayOf(99, 98, 97, 96))
            }
            val existingAnn = DocumentAnnotations(
                strokesByPage = mapOf(0 to listOf(sampleStroke(100L, 0.1f, 0.1f))),
                textNotesByPage = mapOf(0 to listOf(sampleText(200L, "Mevcut metin"))),
                imageNotesByPage = mapOf(0 to listOf(sampleImage(300L, dstImg.absolutePath))),
                studyTapesByPage = mapOf(0 to listOf(sampleTape(400L)))
            )
            AnnotationStore.saveToDir(File(dstFilesDir, AnnotationStore.STORAGE_DIR_NAME), dstUri, existingAnn)
            PdfGhostSheetStore.saveToFile(
                File(File(dstFilesDir, PdfGhostSheetStore.STORAGE_DIR_NAME), PdfGhostSheetStore.storageFileName(dstUri)),
                DocumentGhostSheets(
                    mapOf(
                        0 to PageGhostSheet(
                            strokes = listOf(sampleStroke(500L, 0.2f, 0.2f)),
                            settings = GhostSheetSettings(template = NotebookTemplate.GRID)
                        )
                    )
                )
            )
            PageBookmarkStore.saveToFile(
                File(File(dstFilesDir, PageBookmarkStore.STORAGE_DIR_NAME), PageBookmarkStore.storageFileName(dstUri)),
                DocumentBookmarks(mapOf(0 to PageBookmark(0, "Mevcut yer imi", BookmarkColor.RED)))
            )
            PageMarginStore.saveToFile(
                File(File(dstFilesDir, PageMarginStore.STORAGE_DIR_NAME), PageMarginStore.storageFileName(dstUri)),
                DocumentPageMargins(
                    defaultMargin = PageMarginConfig(right = 0.4f),
                    pageOverrides = mapOf(1 to PageMarginConfig(right = 0.8f))
                )
            )

            // 1. MERGE modu testi
            val merged = FileInputStream(pkgFile).use { fis ->
                PdfNotePackageEngine.importPackageToFilesDir(
                    zipInputStream = fis,
                    filesDir = dstFilesDir,
                    targetUriString = dstUri,
                    targetPageCount = 6,
                    mode = NotePackageImportMode.MERGE
                )
            }

            // Çizim/metin/görsel/bant birleşti ve ID'ler benzersiz
            val mergedStrokes = merged.finalAnnotations.strokesByPage[0]!!
            assertEquals(2, mergedStrokes.size)
            assertNotEquals(mergedStrokes[0].id, mergedStrokes[1].id)

            val mergedTexts = merged.finalAnnotations.textNotesByPage[0]!!
            assertEquals(2, mergedTexts.size)
            assertNotEquals(mergedTexts[0].id, mergedTexts[1].id)

            val mergedImages = merged.finalAnnotations.imageNotesByPage[0]!!
            assertEquals(2, mergedImages.size)
            assertNotEquals(mergedImages[0].id, mergedImages[1].id)
            assertNotEquals(mergedImages[0].filePath, mergedImages[1].filePath)
            // Mevcut görsel kesinlikle ezilmedi!
            assertArrayEquals(byteArrayOf(99, 98, 97, 96), dstImg.readBytes())
            assertArrayEquals(byteArrayOf(10, 20, 30, 40), File(mergedImages[1].filePath).readBytes())

            val mergedTapes = merged.finalAnnotations.studyTapesByPage[0]!!
            assertEquals(2, mergedTapes.size)
            assertNotEquals(mergedTapes[0].id, mergedTapes[1].id)

            // Hayalet yaprak sayfa 0 birleşti ve mevcut ayar (GRID) korundu; sayfa 2 yeni eklendi
            assertEquals(2, merged.finalGhostSheets.sheetsByPage[0]!!.strokes.size)
            assertEquals(NotebookTemplate.GRID, merged.finalGhostSheets.sheetsByPage[0]!!.settings.template)
            assertNotNull(merged.finalGhostSheets.sheetsByPage[2])

            // Yer imi sayfa 0 mevcut korundu, sayfa 3 yeni eklendi
            assertEquals("Mevcut yer imi", merged.finalBookmarks.get(0)?.label)
            assertEquals("Yeni yer imi", merged.finalBookmarks.get(3)?.label)

            // Kenar boşluğu varsayılan (right=0.4) ve sayfa 1 (right=0.8) korundu, sayfa 4 eklendi
            assertEquals(0.4f, merged.finalMargins.defaultMargin.right, 1e-4f)
            assertEquals(0.8f, merged.finalMargins.effectiveMarginForPage(1).right, 1e-4f)
            assertEquals(0.3f, merged.finalMargins.effectiveMarginForPage(4).top, 1e-4f)

            // 2. REPLACE modu testi
            val replaced = FileInputStream(pkgFile).use { fis ->
                PdfNotePackageEngine.importPackageToFilesDir(
                    zipInputStream = fis,
                    filesDir = dstFilesDir,
                    targetUriString = dstUri,
                    targetPageCount = 6,
                    mode = NotePackageImportMode.REPLACE
                )
            }

            assertEquals(1, replaced.finalAnnotations.strokesByPage[0]?.size)
            assertEquals("Paketten metin", replaced.finalAnnotations.textNotesByPage[0]?.first()?.text)
            assertEquals(1, replaced.finalGhostSheets.sheetsByPage[0]?.strokes?.size)
            assertEquals(NotebookTemplate.DOTTED, replaced.finalGhostSheets.sheetsByPage[0]?.settings?.template)
            assertEquals("Paketteki etiket", replaced.finalBookmarks.get(0)?.label)
            assertEquals(0.5f, replaced.finalMargins.defaultMargin.bottom, 1e-4f)
            assertEquals(0.2f, replaced.finalMargins.effectiveMarginForPage(1).left, 1e-4f)
        } finally {
            srcFilesDir.deleteRecursively()
            dstFilesDir.deleteRecursively()
            workDir.deleteRecursively()
        }
    }

    @Test
    fun compatibilityAndPageCountMismatch_reportsCorrectStatusAndSkipsOutOfRangePages() {
        val srcFilesDir = createTempDirectory("pkg_compat_src_").toFile()
        val dstFilesDir = createTempDirectory("pkg_compat_dst_").toFile()
        val workDir = createTempDirectory("pkg_compat_work_").toFile()
        try {
            val pdfBytes = "%PDF-1.7\nexact-pdf-bytes-12345\n".toByteArray(Charsets.UTF_8)
            val pdfFile = File(workDir, "slides.pdf").apply { writeBytes(pdfBytes) }
            val (pdfSha, _) = PdfNotePackageEngine.computeFileSha256(pdfFile)

            val pkgFile = File(workDir, "slides.updfpkg.zip")
            PdfNotePackageEngine.exportFromFilesDir(
                filesDir = srcFilesDir,
                uriString = "file:///slides.pdf",
                outputFile = pkgFile,
                title = "Slaytlar",
                pageCount = 10,
                sourcePdfFile = pdfFile,
                annotationsOverride = DocumentAnnotations(
                    strokesByPage = mapOf(
                        1 to listOf(sampleStroke(1L, 0.2f, 0.2f)),
                        7 to listOf(sampleStroke(2L, 0.3f, 0.3f))
                    )
                ),
                bookmarksOverride = DocumentBookmarks(
                    mapOf(
                        2 to PageBookmark(2, "İçeride"),
                        9 to PageBookmark(9, "Sınır dışı")
                    )
                )
            )

            // 1. Tam SHA-256 eşleşmesi
            val exactInspect = PdfNotePackageEngine.inspectPackageFile(
                packageFile = pkgFile,
                targetPageCount = 10,
                targetPdfSha256 = pdfSha
            )
            assertEquals(PackageCompatibilityStatus.EXACT_SHA256_MATCH, exactInspect.compatibility.status)
            assertEquals(0, exactInspect.compatibility.outOfRangePageCount)

            // 2. Aynı sayfa sayısı, farklı SHA-256
            val diffHashInspect = PdfNotePackageEngine.inspectPackageFile(
                packageFile = pkgFile,
                targetPageCount = 10,
                targetPdfSha256 = "0".repeat(64)
            )
            assertEquals(PackageCompatibilityStatus.PAGE_COUNT_MATCH_DIFFERENT_HASH, diffHashInspect.compatibility.status)

            // 3. Hedef PDF sadece 5 sayfa -> sayfa 7 ve 9 sınır dışı
            val mismatchInspect = PdfNotePackageEngine.inspectPackageFile(
                packageFile = pkgFile,
                targetPageCount = 5,
                targetPdfSha256 = "0".repeat(64)
            )
            assertEquals(PackageCompatibilityStatus.PAGE_COUNT_MISMATCH, mismatchInspect.compatibility.status)
            assertEquals(2, mismatchInspect.compatibility.outOfRangePageCount)

            // 4. 5 sayfalık hedefe içe aktarmada sınır dışı sayfalar atlanır
            val imported = FileInputStream(pkgFile).use { fis ->
                PdfNotePackageEngine.importPackageToFilesDir(
                    zipInputStream = fis,
                    filesDir = dstFilesDir,
                    targetUriString = "file:///short.pdf",
                    targetPageCount = 5,
                    mode = NotePackageImportMode.REPLACE
                )
            }
            assertEquals(2, imported.skippedOutOfRangePages)
            assertTrue(imported.finalAnnotations.strokesByPage.containsKey(1))
            assertFalse(imported.finalAnnotations.strokesByPage.containsKey(7))
            assertTrue(imported.finalBookmarks.isBookmarked(2))
            assertFalse(imported.finalBookmarks.isBookmarked(9))
        } finally {
            srcFilesDir.deleteRecursively()
            dstFilesDir.deleteRecursively()
            workDir.deleteRecursively()
        }
    }

    @Test
    fun standalonePackageWithSourcePdf_exportsAndImportsPdfWithAllLayersInOneStep() {
        val srcFilesDir = createTempDirectory("pkg_standalone_src_").toFile()
        val dstFilesDir = createTempDirectory("pkg_standalone_dst_").toFile()
        val workDir = createTempDirectory("pkg_standalone_work_").toFile()
        try {
            val pdfContent = "%PDF-1.4\n%standalone-full-backup-sample-body\n".toByteArray(Charsets.UTF_8)
            val srcPdf = File(workDir, "anatomi.pdf").apply { writeBytes(pdfContent) }
            val pkgFile = File(workDir, "anatomi_full.updfpkg.zip")

            val manifest = PdfNotePackageEngine.exportFromFilesDir(
                filesDir = srcFilesDir,
                uriString = "file:///anatomi.pdf",
                outputFile = pkgFile,
                title = "Anatomi Atlası",
                pageCount = 4,
                sourcePdfFile = srcPdf,
                includeSourcePdf = true,
                annotationsOverride = DocumentAnnotations(
                    textNotesByPage = mapOf(0 to listOf(sampleText(10L, "Plexus brachialis")))
                ),
                bookmarksOverride = DocumentBookmarks(mapOf(2 to PageBookmark(2, "Sinirler", BookmarkColor.TEAL)))
            )

            assertTrue(manifest.includesSourcePdf)
            assertEquals(PKG_ENTRY_SOURCE_PDF, manifest.sourcePdfEntry)

            val inspected = PdfNotePackageEngine.inspectPackageFile(pkgFile)
            assertTrue(inspected.hasSourcePdfEntry)
            assertEquals(pdfContent.size.toLong(), inspected.sourcePdfEntrySizeBytes)

            val imported = FileInputStream(pkgFile).use { fis ->
                PdfNotePackageEngine.importStandalonePackageToFilesDir(
                    zipInputStream = fis,
                    filesDir = dstFilesDir,
                    mode = NotePackageImportMode.REPLACE,
                    pageCountResolver = { 4 }
                )
            }

            val extractedPdf = imported.importedSourcePdfFile
            assertNotNull(extractedPdf)
            assertTrue(extractedPdf!!.exists())
            assertArrayEquals(pdfContent, extractedPdf.readBytes())
            assertTrue(imported.targetUriString.startsWith("file://"))

            // Notlar çıkarılan PDF'in URI anahtarıyla kaydedilmiş olmalı
            val loadedAnn = AnnotationStore.loadFromDir(
                File(dstFilesDir, AnnotationStore.STORAGE_DIR_NAME),
                imported.targetUriString,
                verifyImageFilesExist = false
            )
            assertEquals("Plexus brachialis", loadedAnn.textNotesByPage[0]?.first()?.text)

            val loadedBm = PageBookmarkStore.loadFromFile(
                File(File(dstFilesDir, PageBookmarkStore.STORAGE_DIR_NAME), PageBookmarkStore.storageFileName(imported.targetUriString))
            )
            assertEquals("Sinirler", loadedBm.get(2)?.label)
        } finally {
            srcFilesDir.deleteRecursively()
            dstFilesDir.deleteRecursively()
            workDir.deleteRecursively()
        }
    }

    @Test
    fun zipSlipAndSizeLimits_areRejectedFailClosedWithoutTouchingTargetDir() {
        val dstFilesDir = createTempDirectory("pkg_sec_dst_").toFile()
        try {
            val validManifest = PdfNotePackageEngine.serializeManifest(
                NotePackageManifest(documentTitle = "Malicious", pageCount = 1)
            ).toByteArray(Charsets.UTF_8)

            val maliciousPaths = listOf(
                "../evil.txt",
                "images/../../escape.png",
                "/etc/passwd",
                "images\\backslash.png",
                "unexpected/script.sh"
            )

            for (badPath in maliciousPaths) {
                val zipBytes = ByteArrayOutputStream().apply {
                    ZipOutputStream(this).use { zos ->
                        zos.putNextEntry(ZipEntry(PKG_ENTRY_MANIFEST))
                        zos.write(validManifest)
                        zos.closeEntry()
                        zos.putNextEntry(ZipEntry(badPath))
                        zos.write("malicious".toByteArray())
                        zos.closeEntry()
                    }
                }.toByteArray()

                try {
                    PdfNotePackageEngine.inspectPackageStream(ByteArrayInputStream(zipBytes))
                    fail("Kötü niyetli yol reddedilmeliydi (inspect): $badPath")
                } catch (_: IllegalArgumentException) {
                    // Beklenen güvenlik reddi
                }

                try {
                    PdfNotePackageEngine.importPackageToFilesDir(
                        zipInputStream = ByteArrayInputStream(zipBytes),
                        filesDir = dstFilesDir,
                        targetUriString = "file:///safe.pdf",
                        targetPageCount = 5,
                        mode = NotePackageImportMode.REPLACE
                    )
                    fail("Kötü niyetli yol reddedilmeliydi (import): $badPath")
                } catch (_: IllegalArgumentException) {
                    // Beklenen güvenlik reddi
                }
            }

            // Hedef dizine hiçbir şey yazılmamış olmalı
            assertTrue(dstFilesDir.listFiles().isNullOrEmpty())

            // Boyut sınırı (Zip Bomb koruması) testi
            val oversizedZip = ByteArrayOutputStream().apply {
                ZipOutputStream(this).use { zos ->
                    zos.putNextEntry(ZipEntry(PKG_ENTRY_MANIFEST))
                    zos.write(validManifest)
                    zos.closeEntry()
                    zos.putNextEntry(ZipEntry("images/big.png"))
                    zos.write(ByteArray(4096) { 0x41 })
                    zos.closeEntry()
                }
            }.toByteArray()

            try {
                PdfNotePackageEngine.importPackageToFilesDir(
                    zipInputStream = ByteArrayInputStream(oversizedZip),
                    filesDir = dstFilesDir,
                    targetUriString = "file:///safe.pdf",
                    targetPageCount = 5,
                    mode = NotePackageImportMode.REPLACE,
                    limits = NotePackageLimits(maxImageBytes = 512L, maxTotalUncompressedBytes = 1024L)
                )
                fail("Boyut limiti aşıldığında reddedilmeliydi")
            } catch (_: IllegalArgumentException) {
                // Beklenen boyut sınırı reddi
            }
            assertTrue(dstFilesDir.listFiles().isNullOrEmpty())
        } finally {
            dstFilesDir.deleteRecursively()
        }
    }
}
