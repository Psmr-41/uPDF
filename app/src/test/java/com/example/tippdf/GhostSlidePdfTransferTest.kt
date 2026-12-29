package com.example.tippdf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicLong

class GhostSlidePdfTransferTest {

    @Test
    fun preserveAspectCenter_letterbox_scalesStrokeTextAndImageByFitWAndFitH() {
        val cardAspect = GHOST_SLIDE_ASPECT_16_9
        val targetAspect = 595f / 842f // Dikey A4

        val transform = GhostSlidePdfTransferEngine.computeAspectFitTransform(
            cardAspectRatio = cardAspect,
            targetPageAspectRatio = targetAspect,
            fitMode = SlideAspectFitMode.PRESERVE_ASPECT_CENTER
        )
        val expectedFitH = targetAspect / cardAspect
        val expectedOffsetY = (1f - expectedFitH) * 0.5f

        assertEquals(1f, transform.fitW, 1e-5f)
        assertEquals(expectedFitH, transform.fitH, 1e-5f)
        assertEquals(0f, transform.offsetX, 1e-5f)
        assertEquals(expectedOffsetY, transform.offsetY, 1e-5f)

        val card = GhostSlideCard(id = 1L, slideNumber = 1, yNorm = 0.1f, aspectRatio = cardAspect)
        val extracted = ExtractedSlideAnnotations(
            card = card,
            strokes = listOf(
                InkStroke(
                    id = 100L,
                    tool = StrokeToolType.PEN,
                    colorArgb = 0xFF000000.toInt(),
                    widthNorm = 0.008f,
                    points = listOf(NormPoint(0.25f, 0.20f, 0.6f), NormPoint(0.75f, 0.80f, 0.8f))
                )
            ),
            textNotes = listOf(
                TextNoteItem(
                    id = 200L,
                    xNorm = 0.10f,
                    yNorm = 0.30f,
                    widthNorm = 0.40f,
                    text = "Aort kapağı",
                    fontSizeNorm = 0.030f
                )
            ),
            imageNotes = listOf(
                ImageNoteItem(
                    id = 300L,
                    xNorm = 0.50f,
                    yNorm = 0.20f,
                    widthNorm = 0.30f,
                    heightNorm = 0.50f,
                    filePath = "/orig/heart.png"
                )
            )
        )

        val idGen = AtomicLong(1000L)
        val adapted = GhostSlidePdfTransferEngine.adaptExtractedToTargetPage(
            extracted = extracted,
            targetPageAspectRatio = targetAspect,
            fitMode = SlideAspectFitMode.PRESERVE_ASPECT_CENTER,
            idGenerator = { idGen.incrementAndGet() },
            imagePathMapper = { "/copied/heart.png" }
        )

        val stroke = adapted.strokes.single()
        assertNotEquals(100L, stroke.id)
        assertEquals(0.008f * transform.fitW, stroke.widthNorm, 1e-5f)
        assertEquals(0.25f, stroke.points[0].x, 1e-5f)
        assertEquals(expectedOffsetY + 0.20f * expectedFitH, stroke.points[0].y, 1e-5f)
        assertEquals(0.75f, stroke.points[1].x, 1e-5f)
        assertEquals(expectedOffsetY + 0.80f * expectedFitH, stroke.points[1].y, 1e-5f)

        val text = adapted.textNotes.single()
        assertNotEquals(200L, text.id)
        assertEquals(0.10f, text.xNorm, 1e-5f)
        assertEquals(expectedOffsetY + 0.30f * expectedFitH, text.yNorm, 1e-5f)
        assertEquals(0.40f * transform.fitW, text.widthNorm, 1e-5f)
        assertEquals(0.030f * transform.fitW, text.fontSizeNorm, 1e-5f)

        val image = adapted.imageNotes.single()
        assertNotEquals(300L, image.id)
        assertEquals("/copied/heart.png", image.filePath)
        assertEquals(0.50f, image.xNorm, 1e-5f)
        assertEquals(expectedOffsetY + 0.20f * expectedFitH, image.yNorm, 1e-5f)
        assertEquals(0.30f * transform.fitW, image.widthNorm, 1e-5f)
        assertEquals(0.50f * expectedFitH, image.heightNorm, 1e-5f)
    }

    @Test
    fun preserveAspectCenter_pillarbox_scalesWidthAndFontByFitWAndHeightByFitH() {
        val cardAspect = GHOST_SLIDE_ASPECT_4_3 // 4:3
        val targetAspect = GHOST_SLIDE_ASPECT_16_9 // 16:9

        val transform = GhostSlidePdfTransferEngine.computeAspectFitTransform(
            cardAspectRatio = cardAspect,
            targetPageAspectRatio = targetAspect,
            fitMode = SlideAspectFitMode.PRESERVE_ASPECT_CENTER
        )
        // (4/3) / (16/9) = 0.75
        assertEquals(0.75f, transform.fitW, 1e-5f)
        assertEquals(1f, transform.fitH, 1e-5f)
        assertEquals(0.125f, transform.offsetX, 1e-5f)
        assertEquals(0f, transform.offsetY, 1e-5f)

        val card = GhostSlideCard(id = 2L, slideNumber = 1, yNorm = 0.1f, aspectRatio = cardAspect)
        val extracted = ExtractedSlideAnnotations(
            card = card,
            strokes = listOf(
                InkStroke(
                    id = 11L,
                    tool = StrokeToolType.HIGHLIGHTER,
                    colorArgb = 0xFFFFEB3B.toInt(),
                    widthNorm = 0.020f,
                    points = listOf(NormPoint(0.0f, 0.5f), NormPoint(1.0f, 0.5f))
                )
            ),
            textNotes = listOf(
                TextNoteItem(
                    id = 12L,
                    xNorm = 0.20f,
                    yNorm = 0.40f,
                    widthNorm = 0.50f,
                    text = "Pillarbox metin",
                    fontSizeNorm = 0.032f
                )
            ),
            imageNotes = listOf(
                ImageNoteItem(
                    id = 13L,
                    xNorm = 0.10f,
                    yNorm = 0.15f,
                    widthNorm = 0.40f,
                    heightNorm = 0.35f,
                    filePath = "/orig/ekg.jpg"
                )
            )
        )

        val adapted = GhostSlidePdfTransferEngine.adaptExtractedToTargetPage(
            extracted = extracted,
            targetPageAspectRatio = targetAspect,
            fitMode = SlideAspectFitMode.PRESERVE_ASPECT_CENTER
        )

        val s = adapted.strokes.single()
        assertEquals(0.020f * 0.75f, s.widthNorm, 1e-5f)
        assertEquals(0.125f, s.points[0].x, 1e-5f)
        assertEquals(0.5f, s.points[0].y, 1e-5f)
        assertEquals(0.875f, s.points[1].x, 1e-5f)
        assertEquals(0.5f, s.points[1].y, 1e-5f)

        val t = adapted.textNotes.single()
        assertEquals(0.125f + 0.20f * 0.75f, t.xNorm, 1e-5f)
        assertEquals(0.40f, t.yNorm, 1e-5f)
        assertEquals(0.50f * 0.75f, t.widthNorm, 1e-5f)
        assertEquals(0.032f * 0.75f, t.fontSizeNorm, 1e-5f)

        val i = adapted.imageNotes.single()
        assertEquals(0.125f + 0.10f * 0.75f, i.xNorm, 1e-5f)
        assertEquals(0.15f, i.yNorm, 1e-5f)
        assertEquals(0.40f * 0.75f, i.widthNorm, 1e-5f)
        assertEquals(0.35f, i.heightNorm, 1e-5f)
    }

    @Test
    fun stretchToPage_preservesFullNormalizedSpace() {
        val card = GhostSlideCard(id = 3L, slideNumber = 1, yNorm = 0.1f, aspectRatio = GHOST_SLIDE_ASPECT_16_9)
        val extracted = ExtractedSlideAnnotations(
            card = card,
            strokes = listOf(
                InkStroke(
                    id = 31L,
                    tool = StrokeToolType.PEN,
                    colorArgb = 0xFF111111.toInt(),
                    widthNorm = 0.006f,
                    points = listOf(NormPoint(0.2f, 0.3f), NormPoint(0.8f, 0.7f))
                )
            ),
            textNotes = listOf(
                TextNoteItem(id = 32L, xNorm = 0.15f, yNorm = 0.25f, widthNorm = 0.35f, text = "Yay", fontSizeNorm = 0.025f)
            ),
            imageNotes = listOf(
                ImageNoteItem(id = 33L, xNorm = 0.4f, yNorm = 0.5f, widthNorm = 0.25f, heightNorm = 0.30f, filePath = "/a.png")
            )
        )

        val adapted = GhostSlidePdfTransferEngine.adaptExtractedToTargetPage(
            extracted = extracted,
            targetPageAspectRatio = 0.707f,
            fitMode = SlideAspectFitMode.STRETCH_TO_PAGE
        )

        assertEquals(0.006f, adapted.strokes.single().widthNorm, 1e-5f)
        assertEquals(0.2f, adapted.strokes.single().points[0].x, 1e-5f)
        assertEquals(0.3f, adapted.strokes.single().points[0].y, 1e-5f)
        assertEquals(0.35f, adapted.textNotes.single().widthNorm, 1e-5f)
        assertEquals(0.025f, adapted.textNotes.single().fontSizeNorm, 1e-5f)
        assertEquals(0.25f, adapted.imageNotes.single().widthNorm, 1e-5f)
        assertEquals(0.30f, adapted.imageNotes.single().heightNorm, 1e-5f)
    }

    @Test
    fun buildMappingSummary_handlesOffsetOverridesOutOfBoundsAndDuplicateTargets() {
        val c1 = GhostSlideCard(id = 1L, slideNumber = 1, yNorm = 0.1f)
        val c2 = GhostSlideCard(id = 2L, slideNumber = 2, yNorm = 0.8f)
        val c3 = GhostSlideCard(id = 3L, slideNumber = 2, yNorm = 1.5f)
        val c4 = GhostSlideCard(id = 4L, slideNumber = 9, yNorm = 2.2f)
        val c5 = GhostSlideCard(id = 5L, slideNumber = 10, yNorm = 2.9f)

        val extracted = listOf(c1, c2, c3, c4, c5).map {
            ExtractedSlideAnnotations(it, emptyList(), emptyList(), emptyList())
        }

        val summary = GhostSlidePdfTransferEngine.buildMappingSummary(
            extractedCards = extracted,
            pdfPageCount = 10,
            globalOffset = 2, // 1->3, 2->4, 2->4, 9->11(OOB), 10->12(OOB)
            manualOverrides = mapOf(1L to 4), // c1 de 4'e alınsın -> 4. sayfada 3 kart çakışır
            excludedCardIds = setOf(5L) // c5 hariç tutulsun
        )

        assertEquals(4, summary.includedCount)
        assertEquals(3, summary.validIncludedCount)
        assertEquals(1, summary.outOfBoundsIncludedCount)
        assertEquals(setOf(4), summary.duplicateTargetPages)

        val m1 = summary.mappings.first { it.cardId == 1L }
        assertEquals(4, m1.targetPageOneBased)
        assertTrue(m1.hasManualOverride)
        assertFalse(m1.isOutOfBounds)
        assertTrue(m1.hasDuplicateTarget)

        val m2 = summary.mappings.first { it.cardId == 2L }
        assertEquals(4, m2.targetPageOneBased)
        assertTrue(m2.hasDuplicateTarget)

        val m4 = summary.mappings.first { it.cardId == 4L }
        assertEquals(11, m4.targetPageOneBased)
        assertTrue(m4.isOutOfBounds)
        assertFalse(m4.hasDuplicateTarget)

        val m5 = summary.mappings.first { it.cardId == 5L }
        assertFalse(m5.included)
        assertTrue(m5.isOutOfBounds)
    }

    @Test
    fun buildMergedOverlayAnnotations_preservesExistingAndGeneratesNonCollidingIds() {
        val existingStroke = InkStroke(
            id = 500L,
            tool = StrokeToolType.PEN,
            colorArgb = 0xFF000000.toInt(),
            widthNorm = 0.004f,
            points = listOf(NormPoint(0.1f, 0.1f), NormPoint(0.2f, 0.2f))
        )
        val existingText = TextNoteItem(id = 501L, xNorm = 0.1f, yNorm = 0.1f, text = "Mevcut not")
        val existingImage = ImageNoteItem(id = 502L, xNorm = 0.1f, yNorm = 0.2f, widthNorm = 0.2f, heightNorm = 0.2f, filePath = "/existing.png")
        val existingTape = StudyTapeItem(id = 503L, xNorm = 0.3f, yNorm = 0.3f, widthNorm = 0.2f, heightNorm = 0.05f)
        val untouchedPageStroke = InkStroke(
            id = 504L,
            tool = StrokeToolType.PEN,
            colorArgb = 0xFF123456.toInt(),
            widthNorm = 0.005f,
            points = listOf(NormPoint(0.4f, 0.4f), NormPoint(0.5f, 0.5f))
        )

        val existing = DocumentAnnotations(
            strokesByPage = mapOf(1 to listOf(existingStroke), 4 to listOf(untouchedPageStroke)),
            textNotesByPage = mapOf(1 to listOf(existingText)),
            imageNotesByPage = mapOf(1 to listOf(existingImage)),
            studyTapesByPage = mapOf(1 to listOf(existingTape))
        )

        // İki kart aynı hedef sayfaya (Sayfa 2 -> 0-tabanlı indeks 1), bir kart sınır dışı (Sayfa 99)
        val cardA = GhostSlideCard(id = 10L, slideNumber = 2, yNorm = 0.1f, aspectRatio = GHOST_SLIDE_ASPECT_16_9)
        val cardB = GhostSlideCard(id = 11L, slideNumber = 2, yNorm = 0.9f, aspectRatio = GHOST_SLIDE_ASPECT_16_9)
        val cardOob = GhostSlideCard(id = 12L, slideNumber = 99, yNorm = 1.7f, aspectRatio = GHOST_SLIDE_ASPECT_16_9)

        val extA = ExtractedSlideAnnotations(
            card = cardA,
            strokes = listOf(existingStroke.copy(id = 500L)), // Kasıtlı olarak mevcut ID ile aynı
            textNotes = listOf(TextNoteItem(id = 501L, xNorm = 0.2f, yNorm = 0.3f, text = "Kart A")),
            imageNotes = listOf(ImageNoteItem(id = 502L, xNorm = 0.5f, yNorm = 0.5f, widthNorm = 0.2f, heightNorm = 0.2f, filePath = "/nb/imgA.jpg"))
        )
        val extB = ExtractedSlideAnnotations(
            card = cardB,
            strokes = listOf(existingStroke.copy(id = 500L)),
            textNotes = listOf(TextNoteItem(id = 501L, xNorm = 0.3f, yNorm = 0.6f, text = "Kart B")),
            imageNotes = emptyList()
        )
        val extOob = ExtractedSlideAnnotations(
            card = cardOob,
            strokes = listOf(existingStroke.copy(id = 999L)),
            textNotes = emptyList(),
            imageNotes = emptyList()
        )

        val extractedList = listOf(extA, extB, extOob)
        val mappingSummary = GhostSlidePdfTransferEngine.buildMappingSummary(
            extractedCards = extractedList,
            pdfPageCount = 6,
            globalOffset = 0
        )

        // Kasıtlı olarak önce çakışan ID'leri (500..504) döndüren bir jeneratör veriyoruz;
        // motor mevcut ID'leri atlayıp benzersiz ID atamalı.
        val collidingSeq = AtomicLong(499L)
        val copiedPaths = ArrayList<String>()

        val result = GhostSlidePdfTransferEngine.buildMergedOverlayAnnotations(
            existing = existing,
            extractedByCardId = extractedList.associateBy { it.card.id },
            mappings = mappingSummary.mappings,
            targetPageAspects = List(6) { GHOST_SLIDE_ASPECT_16_9 },
            fitMode = SlideAspectFitMode.PRESERVE_ASPECT_CENTER,
            idGenerator = { collidingSeq.incrementAndGet() },
            imagePathMapper = { p ->
                val copied = "${p}_copy"
                copiedPaths.add(copied)
                copied
            }
        )

        // Yalnızca geçerli 2 kart aktarılmış olmalı (OOB kart hariç)
        assertEquals(2, result.transferredCardCount)
        assertEquals(1, result.targetPageCount)
        assertEquals(1, result.firstTargetPageIndex)
        assertEquals(2, result.addedStrokeCount)
        assertEquals(2, result.addedTextCount)
        assertEquals(1, result.addedImageCount)
        assertEquals(listOf("/nb/imgA.jpg_copy"), copiedPaths)

        // Mevcut notlar ve çalışma bandı korunmalı, yeniler arkasına eklenmeli
        val page1Strokes = result.mergedDocument.strokesByPage[1].orEmpty()
        assertEquals(3, page1Strokes.size)
        assertEquals(500L, page1Strokes[0].id)

        val page1Texts = result.mergedDocument.textNotesByPage[1].orEmpty()
        assertEquals(3, page1Texts.size)
        assertEquals("Mevcut not", page1Texts[0].text)
        assertEquals("Kart A", page1Texts[1].text)
        assertEquals("Kart B", page1Texts[2].text)

        val page1Images = result.mergedDocument.imageNotesByPage[1].orEmpty()
        assertEquals(2, page1Images.size)
        assertEquals("/existing.png", page1Images[0].filePath)
        assertEquals("/nb/imgA.jpg_copy", page1Images[1].filePath)

        assertEquals(listOf(existingTape), result.mergedDocument.studyTapesByPage[1])
        assertEquals(listOf(untouchedPageStroke), result.mergedDocument.strokesByPage[4])

        // Tüm belge genelinde tek bir ID çakışması bile olmamalı
        val allIds = buildList {
            result.mergedDocument.strokesByPage.values.flatten().forEach { add(it.id) }
            result.mergedDocument.textNotesByPage.values.flatten().forEach { add(it.id) }
            result.mergedDocument.imageNotesByPage.values.flatten().forEach { add(it.id) }
            result.mergedDocument.studyTapesByPage.values.flatten().forEach { add(it.id) }
        }
        assertEquals(allIds.size, allIds.toSet().size)

        // importedDelta yalnızca yeni eklenen öğeleri içermeli
        assertEquals(2, result.importedDelta.strokesByPage[1]?.size)
        assertEquals(2, result.importedDelta.textNotesByPage[1]?.size)
        assertEquals(1, result.importedDelta.imageNotesByPage[1]?.size)
        assertTrue(result.importedDelta.strokesByPage[4].isNullOrEmpty())
    }
}
