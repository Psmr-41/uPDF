package com.example.tippdf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GhostSlideProjectionTest {

    @Test
    fun strokeProjection_normalizesCoordinatesAndStrokeWidthToCardSpace() {
        val card = GhostSlideCard(
            id = 10L,
            slideNumber = 1,
            xNorm = 0.04f,
            yNorm = 0.20f,
            widthNorm = 0.92f,
            aspectRatio = GHOST_SLIDE_ASPECT_16_9
        )
        val expectedH = 0.92f / (16f / 9f)
        val stroke = InkStroke(
            id = 101L,
            tool = StrokeToolType.PEN,
            colorArgb = 0xFF151518.toInt(),
            widthNorm = 0.0046f,
            points = listOf(
                NormPoint(card.xNorm + card.widthNorm * 0.25f, card.yNorm + expectedH * 0.50f, 0.7f),
                NormPoint(card.xNorm + card.widthNorm * 0.75f, card.yNorm + expectedH * 0.75f, 0.9f)
            )
        )
        val content = InfiniteNotebookContent(
            strokes = listOf(stroke),
            slideCards = listOf(card)
        )

        val extracted = GhostSlideProjection.extractForCard(card, content)
        assertEquals(1, extracted.strokes.size)

        val projected = extracted.strokes.first()
        assertEquals(0.0046f / 0.92f, projected.widthNorm, 1e-5f)
        assertEquals(0.25f, projected.points[0].x, 1e-4f)
        assertEquals(0.50f, projected.points[0].y, 1e-4f)
        assertEquals(0.7f, projected.points[0].pressure, 1e-5f)
        assertEquals(0.75f, projected.points[1].x, 1e-4f)
        assertEquals(0.75f, projected.points[1].y, 1e-4f)
    }

    @Test
    fun textAndImageProjection_scalesByCardWidthAndHeight() {
        val card = GhostSlideCard(
            id = 20L,
            slideNumber = 3,
            xNorm = 0.04f,
            yNorm = 0.50f,
            widthNorm = 0.92f,
            aspectRatio = GHOST_SLIDE_ASPECT_16_9
        )
        val ch = card.heightNorm

        val text = TextNoteItem(
            id = 201L,
            xNorm = card.xNorm + card.widthNorm * 0.10f,
            yNorm = card.yNorm + ch * 0.20f,
            widthNorm = card.widthNorm * 0.40f,
            text = "Kardiyak debi = SV x HR",
            fontSizeNorm = card.widthNorm * 0.03f
        )
        val image = ImageNoteItem(
            id = 202L,
            xNorm = card.xNorm + card.widthNorm * 0.50f,
            yNorm = card.yNorm + ch * 0.10f,
            widthNorm = card.widthNorm * 0.30f,
            heightNorm = ch * 0.40f,
            filePath = "/tmp/sample.jpg"
        )
        val content = InfiniteNotebookContent(
            textNotes = listOf(text),
            imageNotes = listOf(image),
            slideCards = listOf(card)
        )

        val extracted = GhostSlideProjection.extractForCard(card, content)
        assertEquals(1, extracted.textNotes.size)
        assertEquals(1, extracted.imageNotes.size)

        val pt = extracted.textNotes.first()
        assertEquals(0.10f, pt.xNorm, 1e-4f)
        assertEquals(0.20f, pt.yNorm, 1e-4f)
        assertEquals(0.40f, pt.widthNorm, 1e-4f)
        assertEquals(0.03f, pt.fontSizeNorm, 1e-4f)

        val pi = extracted.imageNotes.first()
        assertEquals(0.50f, pi.xNorm, 1e-4f)
        assertEquals(0.10f, pi.yNorm, 1e-4f)
        assertEquals(0.30f, pi.widthNorm, 1e-4f)
        assertEquals(0.40f, pi.heightNorm, 1e-4f)
    }

    @Test
    fun outsideAnnotations_areExcludedFromCardProjectionAndMembers() {
        val card = GhostSlideCard(
            id = 30L,
            slideNumber = 1,
            xNorm = 0.04f,
            yNorm = 0.20f,
            widthNorm = 0.92f,
            aspectRatio = GHOST_SLIDE_ASPECT_16_9
        )
        val outsideStroke = InkStroke(
            id = 301L,
            tool = StrokeToolType.PEN,
            colorArgb = 0xFF000000.toInt(),
            widthNorm = 0.004f,
            points = listOf(
                NormPoint(0.20f, card.bottomNorm + 0.15f),
                NormPoint(0.60f, card.bottomNorm + 0.18f)
            )
        )
        val outsideText = TextNoteItem(
            id = 302L,
            xNorm = 0.10f,
            yNorm = card.bottomNorm + 0.25f,
            widthNorm = 0.30f,
            text = "Serbest not"
        )
        val outsideImage = ImageNoteItem(
            id = 303L,
            xNorm = 0.10f,
            yNorm = card.bottomNorm + 0.40f,
            widthNorm = 0.30f,
            heightNorm = 0.20f,
            filePath = "/tmp/out.png"
        )
        val content = InfiniteNotebookContent(
            strokes = listOf(outsideStroke),
            textNotes = listOf(outsideText),
            imageNotes = listOf(outsideImage),
            slideCards = listOf(card)
        )

        val members = GhostSlideProjection.findMemberIds(card, content)
        assertEquals(0, members.totalCount)
        assertTrue(GhostSlideProjection.extractForCard(card, content).isEmpty)
    }

    @Test
    fun multipleCards_assignsAnnotationsToOwningCardOnly() {
        val card1 = GhostSlideCard(id = 1L, slideNumber = 1, yNorm = 0.12f)
        val card2 = GhostSlideCard(id = 2L, slideNumber = 5, yNorm = card1.bottomNorm + 0.20f)

        val s1 = InkStroke(
            id = 11L,
            tool = StrokeToolType.PEN,
            colorArgb = 0xFF000000.toInt(),
            widthNorm = 0.004f,
            points = listOf(NormPoint(0.50f, card1.yNorm + card1.heightNorm * 0.5f))
        )
        val s2 = InkStroke(
            id = 12L,
            tool = StrokeToolType.HIGHLIGHTER,
            colorArgb = 0xFFFFFF00.toInt(),
            widthNorm = 0.02f,
            points = listOf(NormPoint(0.50f, card2.yNorm + card2.heightNorm * 0.5f))
        )
        val content = InfiniteNotebookContent(
            strokes = listOf(s1, s2),
            slideCards = listOf(card2, card1)
        )

        val m1 = GhostSlideProjection.findMemberIds(card1, content)
        val m2 = GhostSlideProjection.findMemberIds(card2, content)
        assertEquals(setOf(11L), m1.strokeIds)
        assertEquals(setOf(12L), m2.strokeIds)

        val allSorted = GhostSlideProjection.extractAllSorted(content)
        assertEquals(listOf(1, 5), allSorted.map { it.card.slideNumber })
        assertEquals(listOf(11L), allSorted[0].strokes.map { it.id })
        assertEquals(listOf(12L), allSorted[1].strokes.map { it.id })
    }

    @Test
    fun sortedDeterministic_ordersBySlideNumberThenYNormThenId() {
        val c1 = GhostSlideCard(id = 50L, slideNumber = 5, yNorm = 1.20f)
        val c2 = GhostSlideCard(id = 40L, slideNumber = 5, yNorm = 1.20f)
        val c3 = GhostSlideCard(id = 60L, slideNumber = 5, yNorm = 0.40f)
        val c4 = GhostSlideCard(id = 70L, slideNumber = 2, yNorm = 2.50f)
        val c5 = GhostSlideCard(id = 80L, slideNumber = 12, yNorm = 0.10f)

        val ordered = listOf(c1, c2, c3, c4, c5).sortedDeterministic()
        assertEquals(listOf(70L, 60L, 40L, 50L, 80L), ordered.map { it.id })
    }

    @Test
    fun computeNextSlideCardSpawn_incrementsMaxNumberAndClearsFreeContentBelowLastCard() {
        // 1. Boş defter -> #1
        val emptySpec = computeNextSlideCardSpawn(InfiniteNotebookContent(), scrollYNorm = 0f)
        assertEquals(1, emptySpec.slideNumber)
        assertEquals(GHOST_SLIDE_ASPECT_16_9, emptySpec.aspectRatio, 1e-5f)

        // 2. Numara atlamalı kartlar (#1, #7) + son kartın altında serbest çizim ve görsel
        val c1 = GhostSlideCard(id = 1L, slideNumber = 1, yNorm = 0.15f)
        val c7 = GhostSlideCard(id = 2L, slideNumber = 7, yNorm = 0.90f)
        val freeStrokeBelow = InkStroke(
            id = 901L,
            tool = StrokeToolType.PEN,
            colorArgb = 0xFF000000.toInt(),
            widthNorm = 0.004f,
            points = listOf(
                NormPoint(0.20f, c7.bottomNorm + 0.35f),
                NormPoint(0.70f, c7.bottomNorm + 0.45f)
            )
        )
        val freeImageBelow = ImageNoteItem(
            id = 902L,
            xNorm = 0.10f,
            yNorm = c7.bottomNorm + 0.50f,
            widthNorm = 0.30f,
            heightNorm = 0.25f,
            filePath = "/tmp/free.png"
        )
        val content = InfiniteNotebookContent(
            strokes = listOf(freeStrokeBelow),
            imageNotes = listOf(freeImageBelow),
            slideCards = listOf(c1, c7)
        )

        val nextSpec = computeNextSlideCardSpawn(content, scrollYNorm = 0f)
        assertEquals(8, nextSpec.slideNumber)

        val nextCard = GhostSlideCard(
            id = 3L,
            slideNumber = nextSpec.slideNumber,
            xNorm = nextSpec.xNorm,
            yNorm = nextSpec.yNorm,
            widthNorm = nextSpec.widthNorm,
            aspectRatio = nextSpec.aspectRatio
        )
        val freeBottom = freeImageBelow.yNorm + freeImageBelow.heightNorm
        assertTrue(
            "Yeni kartın üst başlığı (${nextCard.headerTopNorm}) serbest içeriğin altının ($freeBottom) altında olmalı",
            nextCard.headerTopNorm > freeBottom
        )
    }

    @Test
    fun aspectRatioPresetsAndClampPoints_behaveAsExpected() {
        val card43 = GhostSlideCard(
            id = 99L,
            slideNumber = 4,
            xNorm = 0.04f,
            yNorm = 0.10f,
            widthNorm = 0.92f,
            aspectRatio = GHOST_SLIDE_ASPECT_4_3
        )
        assertEquals(0.92f / (4f / 3f), card43.heightNorm, 1e-5f)

        val edgeStroke = InkStroke(
            id = 500L,
            tool = StrokeToolType.PEN,
            colorArgb = 0xFF000000.toInt(),
            widthNorm = 0.004f,
            points = listOf(
                NormPoint(card43.xNorm - 0.01f, card43.yNorm + 0.10f),
                NormPoint(card43.xNorm + 0.20f, card43.yNorm + 0.15f),
                NormPoint(card43.xNorm + 0.35f, card43.yNorm + 0.20f)
            )
        )
        val content = InfiniteNotebookContent(strokes = listOf(edgeStroke), slideCards = listOf(card43))

        val unclamped = GhostSlideProjection.extractForCard(card43, content, clampPoints = false)
        assertFalse(unclamped.strokes.first().points.first().x >= 0f)

        val clamped = GhostSlideProjection.extractForCard(card43, content, clampPoints = true)
        assertEquals(0f, clamped.strokes.first().points.first().x, 1e-5f)
    }
}
