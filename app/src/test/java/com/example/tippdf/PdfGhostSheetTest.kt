package com.example.tippdf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.io.path.createTempDirectory

class PdfGhostSheetTest {

    @Test
    fun storageFileName_usesDeterministicSha256Hex() {
        // Bilinen SHA-256 test vektörü ("abc")
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            PdfGhostSheetStore.sha256Hex("abc")
        )

        val uriA = "content://com.android.providers.downloads.documents/document/101"
        val uriB = "content://com.android.providers.downloads.documents/document/102"

        val fileA1 = PdfGhostSheetStore.storageFileName(uriA)
        val fileA2 = PdfGhostSheetStore.storageFileName(uriA)
        val fileB = PdfGhostSheetStore.storageFileName(uriB)

        assertEquals(fileA1, fileA2)
        assertNotEquals(fileA1, fileB)
        assertTrue(fileA1.startsWith("ghost_"))
        assertTrue(fileA1.endsWith(".json"))
        // "ghost_" (6) + 64 hex + ".json" (5) = 75
        assertEquals(75, fileA1.length)
        val hexPart = fileA1.removePrefix("ghost_").removeSuffix(".json")
        assertTrue(hexPart.all { it in '0'..'9' || it in 'a'..'f' })
    }

    @Test
    fun jsonSerializationAndFileRoundTrip_preservesContentAndSettings() {
        val tempDir = createTempDirectory("ghost_sheet_test").toFile()
        try {
            val file = File(tempDir, PdfGhostSheetStore.storageFileName("file:///test/anatomy.pdf"))

            val fountainStroke = InkStroke(
                id = 1001L,
                tool = StrokeToolType.PEN,
                penStyle = PenStyle.FOUNTAIN,
                colorArgb = 0xFF1565C0.toInt(),
                widthNorm = 0.0065f,
                points = listOf(
                    NormPoint(0.12f, 0.24f, 0.42f),
                    NormPoint(0.48f, 0.62f, 0.88f)
                )
            )
            val highlighterStroke = InkStroke(
                id = 1002L,
                tool = StrokeToolType.HIGHLIGHTER,
                colorArgb = 0xFFFFEB3B.toInt(),
                widthNorm = 0.025f,
                points = listOf(NormPoint(0.20f, 0.30f), NormPoint(0.70f, 0.30f))
            )
            val textNote = TextNoteItem(
                id = 2001L,
                xNorm = 0.15f,
                yNorm = 0.40f,
                widthNorm = 0.46f,
                text = "Brakiyal pleksus dalları:\n\"C5-T1\" \\ önemli not",
                fontId = CustomFontStore.FONT_SERIF,
                fontSizeNorm = 0.031f,
                colorArgb = 0xFFFFFFFF.toInt(),
                bgColorArgb = 0xCC1E2430.toInt(),
                bold = true,
                italic = true,
                underline = true,
                alignment = TextAlignOption.CENTER,
                rotationDeg = 12.5f
            )
            val imageNote = ImageNoteItem(
                id = 3001L,
                xNorm = 0.52f,
                yNorm = 0.12f,
                widthNorm = 0.34f,
                heightNorm = 0.26f,
                rotationDeg = -8.0f,
                filePath = "/tmp/sample_overlay.png",
                cropLeft = 0.05f,
                cropTop = 0.10f,
                cropRight = 0.90f,
                cropBottom = 0.85f,
                opacity = 0.72f
            )
            val customSettings = GhostSheetSettings(
                template = NotebookTemplate.GRID,
                paperTheme = NotebookPaperTheme.DARK,
                showPdfReference = false,
                referenceOpacity = 0.42f
            )

            val doc = DocumentGhostSheets(
                sheetsByPage = mapOf(
                    2 to PageGhostSheet(
                        strokes = listOf(fountainStroke, highlighterStroke),
                        textNotes = listOf(textNote),
                        imageNotes = listOf(imageNote),
                        settings = customSettings
                    ),
                    // Boş sayfa kayda alınmamalı
                    5 to PageGhostSheet(settings = customSettings)
                )
            )

            PdfGhostSheetStore.saveToFile(file, doc)
            assertTrue(file.exists())

            val loaded = PdfGhostSheetStore.loadFromFile(file, verifyImageFilesExist = false)
            assertEquals(listOf(2), loaded.populatedPageIndicesSorted())
            assertFalse(loaded.hasContent(5))
            assertTrue(loaded.hasContent(2))

            val sheet = loaded.sheetsByPage.getValue(2)
            assertEquals(2, sheet.strokes.size)
            assertEquals(PenStyle.FOUNTAIN, sheet.strokes[0].penStyle)
            assertEquals(0.42f, sheet.strokes[0].points[0].pressure, 0.02f)
            assertEquals(0.88f, sheet.strokes[0].points[1].pressure, 0.02f)
            assertEquals(StrokeToolType.HIGHLIGHTER, sheet.strokes[1].tool)

            val loadedText = sheet.textNotes.single()
            assertEquals(textNote.text, loadedText.text)
            assertEquals(textNote.fontId, loadedText.fontId)
            assertEquals(textNote.bold, loadedText.bold)
            assertEquals(textNote.italic, loadedText.italic)
            assertEquals(textNote.underline, loadedText.underline)
            assertEquals(TextAlignOption.CENTER, loadedText.alignment)
            assertEquals(12.5f, loadedText.rotationDeg, 0.01f)

            val loadedImg = sheet.imageNotes.single()
            assertEquals(imageNote.filePath, loadedImg.filePath)
            assertEquals(0.05f, loadedImg.cropLeft, 1e-4f)
            assertEquals(0.85f, loadedImg.cropBottom, 1e-4f)
            assertEquals(0.72f, loadedImg.opacity, 1e-4f)
            assertEquals(-8.0f, loadedImg.rotationDeg, 0.01f)

            assertEquals(NotebookTemplate.GRID, sheet.settings.template)
            assertEquals(NotebookPaperTheme.DARK, sheet.settings.paperTheme)
            assertFalse(sheet.settings.showPdfReference)
            assertEquals(0.42f, sheet.settings.referenceOpacity, 1e-4f)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun saveToFile_deletesExistingFileWhenDocumentHasNoPopulatedSheets() {
        val tempDir = createTempDirectory("ghost_sheet_cleanup_test").toFile()
        try {
            val file = File(tempDir, PdfGhostSheetStore.storageFileName("file:///test/cleanup.pdf"))
            val nonEmpty = DocumentGhostSheets(
                sheetsByPage = mapOf(
                    0 to PageGhostSheet(
                        textNotes = listOf(TextNoteItem(id = 1L, xNorm = 0.2f, yNorm = 0.2f, text = "Geçici not"))
                    )
                )
            )
            PdfGhostSheetStore.saveToFile(file, nonEmpty)
            assertTrue(file.exists())

            PdfGhostSheetStore.saveToFile(file, DocumentGhostSheets())
            assertFalse(file.exists())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun stateUndoRedoAndHasSheetContent_tracksChangesAndCapsHistoryAt150() {
        var persistCount = 0
        val state = PdfGhostSheetState(onPersist = { persistCount++ })

        // Yalnızca ayar değiştirmek boş sayfayı dolu saymamalı ve diske yazmamalı
        state.updateSettings(
            pageIndex = 1,
            newSettings = GhostSheetSettings(
                template = NotebookTemplate.LINED,
                paperTheme = NotebookPaperTheme.CREAM,
                showPdfReference = true,
                referenceOpacity = 0.30f
            )
        )
        assertFalse(state.hasSheetContent(1))
        assertFalse(state.hasAnySheetContent())
        assertEquals(0, persistCount)

        val stroke1 = InkStroke(
            id = 10L,
            tool = StrokeToolType.PEN,
            colorArgb = 0xFF000000.toInt(),
            widthNorm = 0.005f,
            points = listOf(NormPoint(0.2f, 0.2f), NormPoint(0.4f, 0.2f))
        )
        val note1 = TextNoteItem(id = 20L, xNorm = 0.1f, yNorm = 0.5f, text = "İlk metin")
        val note1Updated = note1.copy(text = "Güncel metin")
        val img1 = ImageNoteItem(id = 30L, xNorm = 0.5f, yNorm = 0.5f, widthNorm = 0.2f, heightNorm = 0.2f, filePath = "/x.png")

        state.addStroke(1, stroke1)
        state.addTextNote(1, note1)
        state.updateTextNote(1, note1Updated)
        state.addImageNote(1, img1)

        assertTrue(state.hasSheetContent(1))
        assertTrue(state.hasAnySheetContent())
        assertEquals(1, state.pageStrokes(1).size)
        assertEquals("Güncel metin", state.pageTextNotes(1).single().text)
        assertEquals(1, state.pageImageNotes(1).size)

        // Silgi oturumu
        state.eraseAt(
            pageIndex = 1,
            normPos = NormPoint(0.3f, 0.2f),
            pageAspectRatio = 1f,
            eraserMode = EraserMode.STROKE,
            eraserRadiusNorm = 0.05f,
            sessionId = 777L
        )
        assertTrue(state.pageStrokes(1).isEmpty())

        // Geri al -> çizgi geri gelir
        state.undo()
        assertEquals(1, state.pageStrokes(1).size)

        // Sayfayı temizle -> boşalır; geri al -> hepsi geri gelir
        state.clearPage(1)
        assertFalse(state.hasSheetContent(1))
        assertFalse(state.hasAnySheetContent())
        assertTrue(state.snapshot().sheetsByPage.isEmpty())

        state.undo()
        assertTrue(state.hasSheetContent(1))
        assertEquals(1, state.pageStrokes(1).size)
        assertEquals("Güncel metin", state.pageTextNotes(1).single().text)
        assertEquals(1, state.pageImageNotes(1).size)

        // İleri al -> tekrar temizlenir
        state.redo()
        assertFalse(state.hasSheetContent(1))

        // 150 adımlı undo sınırı kontrolü
        val cappedState = PdfGhostSheetState()
        repeat(165) { i ->
            cappedState.addStroke(
                0,
                InkStroke(
                    id = 5000L + i,
                    tool = StrokeToolType.PEN,
                    colorArgb = 0xFF000000.toInt(),
                    widthNorm = 0.004f,
                    points = listOf(NormPoint(0.1f, 0.1f), NormPoint(0.2f, 0.2f))
                )
            )
        }
        var undoSteps = 0
        while (cappedState.canUndo) {
            cappedState.undo()
            undoSteps++
        }
        assertEquals(150, undoSteps)
        assertEquals(15, cappedState.pageStrokes(0).size)
    }
}
