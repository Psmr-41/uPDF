package com.example.tippdf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.math.max

class PageMarginTest {

    @Test
    fun storageFileName_usesDeterministicSha256Hex() {
        assertEquals(
            "margin_ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad.json",
            PageMarginStore.storageFileName("abc")
        )

        val uriA = "content://com.android.providers.downloads.documents/document/301"
        val uriB = "content://com.android.providers.downloads.documents/document/302"

        val fileA1 = PageMarginStore.storageFileName(uriA)
        val fileA2 = PageMarginStore.storageFileName(uriA)
        val fileB = PageMarginStore.storageFileName(uriB)

        assertEquals(fileA1, fileA2)
        assertNotEquals(fileA1, fileB)
        assertTrue(fileA1.startsWith("margin_"))
        assertTrue(fileA1.endsWith(".json"))
        // "margin_" (7) + 64 hex + ".json" (5) = 76
        assertEquals(76, fileA1.length)
        val hexPart = fileA1.removePrefix("margin_").removeSuffix(".json")
        assertTrue(hexPart.all { it in '0'..'9' || it in 'a'..'f' })
    }

    @Test
    fun pdfNormAndExpandedNorm_bijectiveRoundTripAcrossAllZones() {
        val margin = PageMarginConfig(left = 0.25f, right = 0.50f, top = 0.20f, bottom = 0.40f)
        // scaleX = 1.75, scaleY = 1.60
        assertEquals(1.75f, margin.scaleX, 1e-5f)
        assertEquals(1.60f, margin.scaleY, 1e-5f)

        // Orijinal PDF köşelerinin genişletilmiş tuvaldeki karşılığı
        val (u0, v0) = PageMarginTransform.pdfNormToExpandedNorm(0f, 0f, margin)
        assertEquals(0.25f / 1.75f, u0, 1e-5f)
        assertEquals(0.20f / 1.60f, v0, 1e-5f)

        val (u1, v1) = PageMarginTransform.pdfNormToExpandedNorm(1f, 1f, margin)
        assertEquals(1.25f / 1.75f, u1, 1e-5f)
        assertEquals(1.20f / 1.60f, v1, 1e-5f)

        // Sol, sağ, üst, alt kenar boşlukları ve PDF içi test noktaları
        val samples = listOf(
            -0.25f to -0.20f,
            -0.10f to 0.50f,
            0.0f to 0.0f,
            0.42f to 0.73f,
            1.0f to 1.0f,
            1.35f to 0.25f,
            0.60f to 1.38f,
            1.50f to 1.40f
        )
        for ((xPdf, yPdf) in samples) {
            val (uExp, vExp) = PageMarginTransform.pdfNormToExpandedNorm(xPdf, yPdf, margin)
            assertTrue("uExp aralıkta olmalı: $uExp", uExp in -1e-5f..1.00001f)
            assertTrue("vExp aralıkta olmalı: $vExp", vExp in -1e-5f..1.00001f)

            val (backX, backY) = PageMarginTransform.expandedNormToPdfNorm(uExp, vExp, margin)
            assertEquals(xPdf, backX, 1e-5f)
            assertEquals(yPdf, backY, 1e-5f)
        }
    }

    @Test
    fun pixelMapping_roundTripAndClampingPreservePdfAnchoredCoords() {
        val margin = PageMarginConfig(left = 0.2f, right = 0.4f, top = 0.1f, bottom = 0.3f)
        val metrics = PageMarginTransform.canvasMetrics(expW = 1600f, expH = 1400f, margin = margin)
        assertEquals(1000f, metrics.pdfW, 1e-3f)
        assertEquals(1000f, metrics.pdfH, 1e-3f)
        assertEquals(200f, metrics.pdfOriginX, 1e-3f)
        assertEquals(100f, metrics.pdfOriginY, 1e-3f)

        val (px, py) = PageMarginTransform.pdfNormToExpandedPx(1.25f, -0.05f, metrics)
        assertEquals(1450f, px, 1e-3f)
        assertEquals(50f, py, 1e-3f)

        val (nx, ny) = PageMarginTransform.expandedPxToPdfNorm(px, py, metrics, margin)
        assertEquals(1.25f, nx, 1e-5f)
        assertEquals(-0.05f, ny, 1e-5f)

        // Tuval dışı pikseller expanded sınırına kırpılır
        val (clampedMinX, clampedMinY) = PageMarginTransform.expandedPxToPdfNorm(-50f, -30f, metrics, margin)
        assertEquals(-0.2f, clampedMinX, 1e-5f)
        assertEquals(-0.1f, clampedMinY, 1e-5f)

        val (clampedMaxX, clampedMaxY) = PageMarginTransform.expandedPxToPdfNorm(2500f, 2500f, metrics, margin)
        assertEquals(1.4f, clampedMaxX, 1e-5f)
        assertEquals(1.3f, clampedMaxY, 1e-5f)
    }

    @Test
    fun documentPageMargins_resolvesDefaultsOverridesAndSimplifiesRedundantEntries() {
        val docDefault = PageMarginConfig(
            right = 0.45f,
            template = MarginPaperTemplate.LINED,
            paperTone = MarginPaperTone.CREAM
        )
        val customPage2 = PageMarginConfig(
            bottom = 0.40f,
            template = MarginPaperTemplate.GRID,
            paperTone = MarginPaperTone.AUTO
        )
        val raw = DocumentPageMargins(
            defaultMargin = docDefault,
            pageOverrides = mapOf(
                0 to PageMarginConfig.NONE, // Kapak sayfasında kenar boşluğu kapalı
                2 to customPage2,
                5 to docDefault.copy() // Varsayılanla aynı: sadeleştirilmeli
            )
        )

        val normalized = raw.normalized()
        assertEquals(2, normalized.overridePageCount)
        assertFalse(normalized.hasPageOverride(5))
        assertTrue(normalized.hasPageOverride(0))
        assertTrue(normalized.hasPageOverride(2))

        assertFalse(normalized.effectiveMarginForPage(0).hasExpansion)
        assertEquals(0.45f, normalized.effectiveMarginForPage(1).right, 1e-5f)
        assertEquals(0.40f, normalized.effectiveMarginForPage(2).bottom, 1e-5f)
        assertEquals(MarginPaperTemplate.GRID, normalized.effectiveMarginForPage(2).template)
        // 5 sayfalık belgede sayfa 0 kapalı, sayfa 1..4 açık -> 4 genişletilmiş sayfa
        assertEquals(4, normalized.expandedPageCount(totalPages = 5))
    }

    @Test
    fun storeRoundTripAndEmptyCleanup_savesAtomicallyAndDeletesWhenCleared() {
        val tempDir = createTempDirectory("page_margin_store_test").toFile()
        try {
            val targetFile = File(tempDir, PageMarginStore.storageFileName("file:///test/anatomi.pdf"))

            val original = DocumentPageMargins(
                defaultMargin = PageMarginConfig(
                    right = 0.45f,
                    template = MarginPaperTemplate.DOTTED,
                    paperTone = MarginPaperTone.CREAM
                ),
                pageOverrides = mapOf(
                    0 to PageMarginConfig.NONE,
                    3 to PageMarginConfig(
                        left = 0.2f,
                        right = 0.35f,
                        top = 0.15f,
                        bottom = 0.25f,
                        template = MarginPaperTemplate.GRID,
                        paperTone = MarginPaperTone.AUTO
                    )
                )
            )

            PageMarginStore.saveToFile(targetFile, original)
            assertTrue(targetFile.exists())
            assertFalse(File(tempDir, "${targetFile.name}.tmp").exists())

            val loaded = PageMarginStore.loadFromFile(targetFile)
            assertEquals(original.defaultMargin.sanitized, loaded.defaultMargin)
            assertEquals(2, loaded.overridePageCount)
            assertEquals(PageMarginConfig.NONE, loaded.effectiveMarginForPage(0))
            assertEquals(0.35f, loaded.effectiveMarginForPage(3).right, 1e-5f)
            assertEquals(MarginPaperTemplate.GRID, loaded.effectiveMarginForPage(3).template)
            assertEquals(MarginPaperTone.CREAM, loaded.effectiveMarginForPage(1).paperTone)

            // Tüm kenar boşlukları sıfırlandığında dosya diskten silinmeli
            PageMarginStore.saveToFile(targetFile, DocumentPageMargins.EMPTY)
            assertFalse(targetFile.exists())
            assertFalse(File(tempDir, "${targetFile.name}.tmp").exists())
            assertTrue(PageMarginStore.loadFromFile(targetFile).isEmpty())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun storeLoadFromCorruptJson_failsSafelyToEmpty() {
        val tempDir = createTempDirectory("page_margin_corrupt_test").toFile()
        try {
            val file = File(tempDir, PageMarginStore.storageFileName("file:///test/corrupt.pdf"))
            file.writeText("{bozuk json", Charsets.UTF_8)
            val loaded = PageMarginStore.loadFromFile(file)
            assertTrue(loaded.isEmpty())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun computeExportGeometry_scalesCorrectlyAndRespectsMemoryCap() {
        // 1. Kenar boşluğu kapalıyken orijinal boyut korunur
        val plain = PageMarginTransform.computeExportGeometry(
            pdfWidthPt = 800,
            pdfHeightPt = 600,
            margin = PageMarginConfig.NONE
        )
        assertFalse(plain.hasExpansion)
        assertEquals(800, plain.expPtW)
        assertEquals(600, plain.expPtH)
        assertEquals(0f, plain.pdfOriginX, 1e-4f)
        assertEquals(0f, plain.pdfOriginY, 1e-4f)

        // 2. Sağ + alt kenar boşluğunda orantılı genişleme
        val rightBottom = PageMarginConfig(right = 0.50f, bottom = 0.25f)
        val expanded = PageMarginTransform.computeExportGeometry(
            pdfWidthPt = 800,
            pdfHeightPt = 600,
            margin = rightBottom
        )
        assertTrue(expanded.hasExpansion)
        assertEquals(1200, expanded.expPtW)
        assertEquals(750, expanded.expPtH)
        assertEquals(0f, expanded.pdfOriginX, 1e-4f)
        assertEquals(0f, expanded.pdfOriginY, 1e-4f)
        assertTrue(max(expanded.expBmpW, expanded.expBmpH) <= PageMarginTransform.DEFAULT_EXPORT_MAX_LONG_EDGE_PX)
        assertEquals(expanded.expBmpW / 1.5f, expanded.pdfBmpW.toFloat(), 1.5f)
        assertEquals(expanded.expBmpH / 1.25f, expanded.pdfBmpH.toFloat(), 1.5f)

        // 3. Çok büyük kenar boşluğunda (4 kenardan %100) tavan sınırı aşılmasın
        val hugeMargin = PageMarginConfig(left = 1f, right = 1f, top = 1f, bottom = 1f)
        val hugeGeom = PageMarginTransform.computeExportGeometry(
            pdfWidthPt = 1200,
            pdfHeightPt = 1600,
            margin = hugeMargin
        )
        assertTrue(hugeGeom.hasExpansion)
        assertEquals(3600, hugeGeom.expPtW)
        assertEquals(4800, hugeGeom.expPtH)
        assertTrue(hugeGeom.expBmpW <= PageMarginTransform.DEFAULT_EXPORT_MAX_LONG_EDGE_PX)
        assertTrue(hugeGeom.expBmpH <= PageMarginTransform.DEFAULT_EXPORT_MAX_LONG_EDGE_PX)
        assertEquals(hugeGeom.pdfBmpW.toFloat(), hugeGeom.pdfOriginX, 2f)
        assertEquals(hugeGeom.pdfBmpH.toFloat(), hugeGeom.pdfOriginY, 2f)
    }

    @Test
    fun hiddenMarginNotesDetectionAndVisibilityChecks_workWithoutMutatingCoords() {
        val marginStroke = InkStroke(
            id = 1L,
            tool = StrokeToolType.PEN,
            colorArgb = 0xFF000000.toInt(),
            widthNorm = 0.004f,
            points = listOf(NormPoint(1.10f, 0.30f), NormPoint(1.35f, 0.45f))
        )
        val annotations = DocumentAnnotations(
            strokesByPage = mapOf(0 to listOf(marginStroke))
        )
        assertTrue(PageMarginTransform.hasAnnotationsOutsideMargin(annotations, 0, PageMarginConfig.NONE))
        assertFalse(
            PageMarginTransform.hasAnnotationsOutsideMargin(
                annotations,
                0,
                PageMarginConfig(right = 0.45f)
            )
        )

        // Kapanan sağ kenar boşluğundaki kutu görünür tuval dışında kalır (dokunma yakalamaz)
        assertFalse(
            isRotatedBoxVisibleInCanvas(
                centerX = 1250f,
                centerY = 300f,
                width = 200f,
                height = 100f,
                rotationDeg = 0f,
                canvasW = 1000f,
                canvasH = 800f
            )
        )
        // Kenar boşluğu tekrar açıldığında aynı kutu görünür olur
        assertTrue(
            isRotatedBoxVisibleInCanvas(
                centerX = 1250f,
                centerY = 300f,
                width = 200f,
                height = 100f,
                rotationDeg = 0f,
                canvasW = 1450f,
                canvasH = 800f
            )
        )
    }

    @Test
    fun shapeRecognizerAndSnappedLine_preserveExpandedMarginCoordinates() {
        val margin = PageMarginConfig(left = 0.3f, right = 0.5f, top = 0.2f, bottom = 0.3f)
        val linePts = (0..12).map { i ->
            NormPoint(x = 1.08f + i * 0.03f, y = 0.40f + (if (i % 2 == 0) 0.001f else -0.001f))
        }
        val recognized = ShapeRecognizer.recognize(
            rawPoints = linePts,
            pageAspectRatio = 1.33f,
            allowClosedShapes = true,
            xBounds = margin.xPdfRange,
            yBounds = margin.yPdfRange
        )
        assertTrue(recognized != null && recognized.type == RecognizedShapeType.LINE)
        assertTrue(recognized!!.points.all { it.x > 1.05f && it.x <= 1.50f })

        val snapped = buildSnappedLinePoints(
            start = NormPoint(-0.25f, 0.20f),
            end = NormPoint(-0.05f, 0.205f),
            aspect = 1.33f,
            xBounds = margin.xPdfRange,
            yBounds = margin.yPdfRange
        )
        assertTrue(snapped.first().x < -0.20f)
        assertTrue(snapped.last().x < 0f)
    }
}
