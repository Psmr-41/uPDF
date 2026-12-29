package com.example.tippdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Color as AndroidColor
import android.graphics.DashPathEffect
import android.graphics.Paint as AndroidPaint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

// =========================================================================
// 1. Hayalet Slayt Kartı Veri Modeli ve Sabitler
// =========================================================================

internal const val GHOST_SLIDE_DEFAULT_X_NORM = 0.04f
internal const val GHOST_SLIDE_DEFAULT_WIDTH_NORM = 0.92f
internal const val GHOST_SLIDE_ASPECT_16_9 = 16f / 9f
internal const val GHOST_SLIDE_ASPECT_4_3 = 4f / 3f
internal const val GHOST_SLIDE_MIN_ASPECT = 0.5f
internal const val GHOST_SLIDE_MAX_ASPECT = 3.0f
internal const val GHOST_SLIDE_MIN_OPACITY = 0.05f
internal const val GHOST_SLIDE_MAX_OPACITY = 0.80f
internal const val GHOST_SLIDE_DEFAULT_OPACITY = 0.22f
internal const val GHOST_SLIDE_HEADER_RESERVE_NORM = 0.068f
internal const val GHOST_SLIDE_VERTICAL_GAP_NORM = 0.065f

data class GhostSlideCard(
    val id: Long,
    val slideNumber: Int,
    val xNorm: Float = GHOST_SLIDE_DEFAULT_X_NORM,
    val yNorm: Float,
    val widthNorm: Float = GHOST_SLIDE_DEFAULT_WIDTH_NORM,
    val aspectRatio: Float = GHOST_SLIDE_ASPECT_16_9,
    val label: String = "",
    val referenceImagePath: String? = null,
    val referenceOpacity: Float = GHOST_SLIDE_DEFAULT_OPACITY,
    val referenceVisible: Boolean = true,
    val referenceLocked: Boolean = true
) {
    val safeAspectRatio: Float
        get() = aspectRatio.coerceIn(GHOST_SLIDE_MIN_ASPECT, GHOST_SLIDE_MAX_ASPECT)

    val safeOpacity: Float
        get() = referenceOpacity.coerceIn(GHOST_SLIDE_MIN_OPACITY, GHOST_SLIDE_MAX_OPACITY)

    val heightNorm: Float
        get() = widthNorm / safeAspectRatio

    val rightNorm: Float
        get() = xNorm + widthNorm

    val bottomNorm: Float
        get() = yNorm + heightNorm

    val headerTopNorm: Float
        get() = (yNorm - GHOST_SLIDE_HEADER_RESERVE_NORM).coerceAtLeast(0f)
}

internal fun List<GhostSlideCard>.sortedDeterministic(): List<GhostSlideCard> =
    sortedWith(compareBy<GhostSlideCard>({ it.slideNumber }, { it.yNorm }, { it.id }))

internal data class SlideCardSpawnSpec(
    val slideNumber: Int,
    val xNorm: Float,
    val yNorm: Float,
    val widthNorm: Float,
    val aspectRatio: Float
)

/**
 * Yeni slayt kartının numarasını ve güvenli dikey konumunu hesaplar.
 * Son kartın ve altındaki serbest çizim/metin/görsel içeriklerin alt sınırını dikkate alarak
 * mevcut içeriklerin üzerine binmeden yerleştirir.
 */
internal fun computeNextSlideCardSpawn(
    content: InfiniteNotebookContent,
    scrollYNorm: Float,
    measureTextHeightNorm: (TextNoteItem) -> Float = { estimateTextNoteHeightNormFallback(it) }
): SlideCardSpawnSpec {
    val nextNumber = (content.slideCards.maxOfOrNull { it.slideNumber } ?: 0) + 1
    var maxContentBottom = 0f

    content.strokes.forEach { s ->
        if (s.points.isNotEmpty()) {
            var maxY = 0f
            s.points.forEach { pt -> if (pt.y > maxY) maxY = pt.y }
            val pad = max(s.widthNorm * 0.6f, 0.008f)
            if (maxY + pad > maxContentBottom) maxContentBottom = maxY + pad
        }
    }
    content.textNotes.forEach { note ->
        val h = measureTextHeightNorm(note).coerceAtLeast(0.04f)
        val b = note.yNorm + h + 0.01f
        if (b > maxContentBottom) maxContentBottom = b
    }
    content.imageNotes.forEach { img ->
        val b = img.yNorm + img.heightNorm + 0.01f
        if (b > maxContentBottom) maxContentBottom = b
    }

    val lastCardBottom = content.slideCards.maxOfOrNull { it.bottomNorm } ?: 0f
    val minSafeTop = GHOST_SLIDE_HEADER_RESERVE_NORM + 0.04f
    val viewportTop = scrollYNorm.coerceAtLeast(0f) + minSafeTop

    val targetY = when {
        content.slideCards.isNotEmpty() -> {
            val anchorBottom = max(lastCardBottom, maxContentBottom)
            max(anchorBottom + GHOST_SLIDE_VERTICAL_GAP_NORM + GHOST_SLIDE_HEADER_RESERVE_NORM, minSafeTop)
        }
        maxContentBottom > 0.001f -> {
            max(maxContentBottom + GHOST_SLIDE_VERTICAL_GAP_NORM + GHOST_SLIDE_HEADER_RESERVE_NORM, viewportTop)
        }
        else -> viewportTop
    }

    return SlideCardSpawnSpec(
        slideNumber = nextNumber,
        xNorm = GHOST_SLIDE_DEFAULT_X_NORM,
        yNorm = targetY,
        widthNorm = GHOST_SLIDE_DEFAULT_WIDTH_NORM,
        aspectRatio = GHOST_SLIDE_ASPECT_16_9
    )
}

internal fun estimateTextNoteHeightNormFallback(note: TextNoteItem): Float {
    val lines = note.text.lines().sumOf { line ->
        val charsPerLine = ((note.widthNorm / note.fontSizeNorm.coerceAtLeast(0.012f)) * 1.65f)
            .roundToInt()
            .coerceAtLeast(6)
        ((line.length - 1).coerceAtLeast(0) / charsPerLine) + 1
    }.coerceAtLeast(1)
    return (lines * note.fontSizeNorm * 1.32f + 0.02f).coerceAtLeast(0.035f)
}

// =========================================================================
// 2. Aşama 2 Uyumlu Normalize Koordinat Projeksiyon Motoru
// =========================================================================

data class ExtractedSlideAnnotations(
    val card: GhostSlideCard,
    val strokes: List<InkStroke>,
    val textNotes: List<TextNoteItem>,
    val imageNotes: List<ImageNoteItem>
) {
    val isEmpty: Boolean
        get() = strokes.isEmpty() && textNotes.isEmpty() && imageNotes.isEmpty()
}

data class SlideCardMemberIds(
    val strokeIds: Set<Long>,
    val textNoteIds: Set<Long>,
    val imageNoteIds: Set<Long>
) {
    val totalCount: Int
        get() = strokeIds.size + textNoteIds.size + imageNoteIds.size
}

object GhostSlideProjection {
    private const val MEMBERSHIP_TOLERANCE = 0.004f

    private fun GhostSlideCard.containsPoint(x: Float, y: Float, tol: Float = MEMBERSHIP_TOLERANCE): Boolean =
        x >= xNorm - tol && x <= rightNorm + tol && y >= yNorm - tol && y <= bottomNorm + tol

    private fun pickOwnerCard(
        cards: List<GhostSlideCard>,
        cx: Float,
        cy: Float
    ): GhostSlideCard? {
        if (cards.isEmpty()) return null
        var best: GhostSlideCard? = null
        var bestDist = Float.MAX_VALUE
        for (c in cards) {
            if (c.containsPoint(cx, cy)) {
                val dx = cx - (c.xNorm + c.widthNorm * 0.5f)
                val dy = cy - (c.yNorm + c.heightNorm * 0.5f)
                val d = dx * dx + dy * dy
                if (d < bestDist) {
                    bestDist = d
                    best = c
                }
            }
        }
        return best
    }

    private fun strokeOwnerCard(
        cards: List<GhostSlideCard>,
        stroke: InkStroke
    ): GhostSlideCard? {
        if (stroke.points.isEmpty() || cards.isEmpty()) return null
        var minX = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        stroke.points.forEach { pt ->
            if (pt.x < minX) minX = pt.x
            if (pt.x > maxX) maxX = pt.x
            if (pt.y < minY) minY = pt.y
            if (pt.y > maxY) maxY = pt.y
        }
        val cx = (minX + maxX) * 0.5f
        val cy = (minY + maxY) * 0.5f
        pickOwnerCard(cards, cx, cy)?.let { return it }

        // Merkez sınırın hemen dışındaysa noktaların çoğunluğunu içeren kartı seç.
        var bestCard: GhostSlideCard? = null
        var bestCount = 0
        for (c in cards) {
            val insideCount = stroke.points.count { c.containsPoint(it.x, it.y) }
            if (insideCount * 2 >= stroke.points.size && insideCount > bestCount) {
                bestCount = insideCount
                bestCard = c
            }
        }
        return bestCard
    }

    /**
     * Bir kartın kapsadığı çizim, metin ve görsel ID'lerini bulur (ör. kartı içindekilerle silme).
     */
    fun findMemberIds(
        card: GhostSlideCard,
        content: InfiniteNotebookContent,
        measureTextHeightNorm: (TextNoteItem) -> Float = { estimateTextNoteHeightNormFallback(it) }
    ): SlideCardMemberIds {
        val allCards = if (content.slideCards.any { it.id == card.id }) content.slideCards else content.slideCards + card

        val strokeIds = HashSet<Long>()
        content.strokes.forEach { s ->
            if (strokeOwnerCard(allCards, s)?.id == card.id) {
                strokeIds.add(s.id)
            }
        }

        val textIds = HashSet<Long>()
        content.textNotes.forEach { note ->
            val h = measureTextHeightNorm(note).coerceAtLeast(0.025f)
            val cx = note.xNorm + note.widthNorm * 0.5f
            val cy = note.yNorm + h * 0.5f
            if (pickOwnerCard(allCards, cx, cy)?.id == card.id) {
                textIds.add(note.id)
            }
        }

        val imageIds = HashSet<Long>()
        content.imageNotes.forEach { img ->
            val cx = img.xNorm + img.widthNorm * 0.5f
            val cy = img.yNorm + img.heightNorm * 0.5f
            if (pickOwnerCard(allCards, cx, cy)?.id == card.id) {
                imageIds.add(img.id)
            }
        }

        return SlideCardMemberIds(strokeIds, textIds, imageIds)
    }

    /**
     * Belirtilen slayt kartına ait tüm çizim, metin ve görselleri kart-içi
     * [0..1] x [0..1] PDF sayfa koordinat uzayına dönüştürür.
     *
     * Dönüşüm sonucu doğrudan [AnnotationStore] / [DocumentAnnotations] ve
     * [drawAndroidStroke] / [drawAndroidTextNote] / [drawAndroidImageNote] ile uyumludur.
     */
    fun extractForCard(
        card: GhostSlideCard,
        content: InfiniteNotebookContent,
        clampPoints: Boolean = false,
        measureTextHeightNorm: (TextNoteItem) -> Float = { estimateTextNoteHeightNormFallback(it) }
    ): ExtractedSlideAnnotations {
        val members = findMemberIds(card, content, measureTextHeightNorm)
        val cw = card.widthNorm.coerceAtLeast(1e-4f)
        val ch = card.heightNorm.coerceAtLeast(1e-4f)

        val projectedStrokes = content.strokes
            .filter { it.id in members.strokeIds }
            .map { s ->
                s.copy(
                    widthNorm = s.widthNorm / cw,
                    points = s.points.map { pt ->
                        val nx = (pt.x - card.xNorm) / cw
                        val ny = (pt.y - card.yNorm) / ch
                        NormPoint(
                            x = if (clampPoints) nx.coerceIn(0f, 1f) else nx,
                            y = if (clampPoints) ny.coerceIn(0f, 1f) else ny,
                            pressure = pt.pressure
                        )
                    }
                )
            }

        val projectedTexts = content.textNotes
            .filter { it.id in members.textNoteIds }
            .map { n ->
                n.copy(
                    xNorm = (n.xNorm - card.xNorm) / cw,
                    yNorm = (n.yNorm - card.yNorm) / ch,
                    widthNorm = n.widthNorm / cw,
                    fontSizeNorm = n.fontSizeNorm / cw
                )
            }

        val projectedImages = content.imageNotes
            .filter { it.id in members.imageNoteIds }
            .map { img ->
                img.copy(
                    xNorm = (img.xNorm - card.xNorm) / cw,
                    yNorm = (img.yNorm - card.yNorm) / ch,
                    widthNorm = img.widthNorm / cw,
                    heightNorm = img.heightNorm / ch
                )
            }

        return ExtractedSlideAnnotations(
            card = card,
            strokes = projectedStrokes,
            textNotes = projectedTexts,
            imageNotes = projectedImages
        )
    }

    /**
     * Tüm slayt kartlarını deterministik `(slideNumber, yNorm, id)` sırasıyla çıkarır.
     */
    fun extractAllSorted(
        content: InfiniteNotebookContent,
        clampPoints: Boolean = false,
        measureTextHeightNorm: (TextNoteItem) -> Float = { estimateTextNoteHeightNormFallback(it) }
    ): List<ExtractedSlideAnnotations> =
        content.slideCards
            .sortedDeterministic()
            .map { card -> extractForCard(card, content, clampPoints, measureTextHeightNorm) }
}

// =========================================================================
// 3. JSON Kalıcılık Yardımcıları
// =========================================================================

internal object GhostSlideJson {
    fun toJsonArray(cards: List<GhostSlideCard>): JSONArray {
        val arr = JSONArray()
        cards.forEach { card ->
            arr.put(
                JSONObject().apply {
                    put("id", card.id)
                    put("sn", card.slideNumber.coerceAtLeast(1))
                    put("x", card.xNorm.toDouble())
                    put("y", card.yNorm.toDouble())
                    put("w", card.widthNorm.toDouble())
                    put("ar", card.safeAspectRatio.toDouble())
                    if (card.label.isNotBlank()) put("lbl", card.label)
                    if (!card.referenceImagePath.isNullOrBlank()) put("refFp", card.referenceImagePath)
                    put("refOp", card.safeOpacity.toDouble())
                    put("refVis", card.referenceVisible)
                    put("refLock", card.referenceLocked)
                }
            )
        }
        return arr
    }

    fun fromJsonArray(arr: JSONArray?): List<GhostSlideCard> {
        if (arr == null) return emptyList()
        val list = ArrayList<GhostSlideCard>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val rawRefPath = o.optString("refFp", "").takeIf { it.isNotBlank() }
            val validRefPath = rawRefPath?.takeIf { File(it).exists() }
            list.add(
                GhostSlideCard(
                    id = o.optLong("id", nextUniqueId()),
                    slideNumber = o.optInt("sn", i + 1).coerceAtLeast(1),
                    xNorm = o.optDouble("x", GHOST_SLIDE_DEFAULT_X_NORM.toDouble()).toFloat().coerceIn(0f, 0.5f),
                    yNorm = o.optDouble("y", 0.08).toFloat().coerceAtLeast(0f),
                    widthNorm = o.optDouble("w", GHOST_SLIDE_DEFAULT_WIDTH_NORM.toDouble()).toFloat().coerceIn(0.3f, 1f),
                    aspectRatio = o.optDouble("ar", GHOST_SLIDE_ASPECT_16_9.toDouble()).toFloat()
                        .coerceIn(GHOST_SLIDE_MIN_ASPECT, GHOST_SLIDE_MAX_ASPECT),
                    label = o.optString("lbl", ""),
                    referenceImagePath = validRefPath,
                    referenceOpacity = o.optDouble("refOp", GHOST_SLIDE_DEFAULT_OPACITY.toDouble()).toFloat()
                        .coerceIn(GHOST_SLIDE_MIN_OPACITY, GHOST_SLIDE_MAX_OPACITY),
                    referenceVisible = o.optBoolean("refVis", true),
                    referenceLocked = o.optBoolean("refLock", true)
                )
            )
        }
        return list
    }
}

// =========================================================================
// 4. Android Canvas & Slayt Kartları PDF Dışa Aktarma Motoru
// =========================================================================

internal fun readImageAspectRatio(filePath: String?): Float? {
    if (filePath.isNullOrBlank()) return null
    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    runCatching { BitmapFactory.decodeFile(filePath, opts) }
    val w = opts.outWidth
    val h = opts.outHeight
    if (w <= 0 || h <= 0) return null
    return (w.toFloat() / h.toFloat()).coerceIn(GHOST_SLIDE_MIN_ASPECT, GHOST_SLIDE_MAX_ASPECT)
}

internal fun drawFitReferenceBitmap(
    canvas: AndroidCanvas,
    filePath: String,
    dstRect: RectF,
    opacity: Float,
    imgPaint: AndroidPaint
) {
    val bmp = runCatching { BitmapFactory.decodeFile(filePath) }.getOrNull() ?: return
    try {
        val bw = bmp.width.toFloat()
        val bh = bmp.height.toFloat()
        val rw = dstRect.width()
        val rh = dstRect.height()
        if (bw <= 0f || bh <= 0f || rw <= 0f || rh <= 0f) return

        val bmpAspect = bw / bh
        val rectAspect = rw / rh
        val drawW: Float
        val drawH: Float
        if (rectAspect > bmpAspect) {
            drawH = rh
            drawW = rh * bmpAspect
        } else {
            drawW = rw
            drawH = rw / bmpAspect
        }
        val left = dstRect.centerX() - drawW * 0.5f
        val top = dstRect.centerY() - drawH * 0.5f
        imgPaint.alpha = (opacity.coerceIn(GHOST_SLIDE_MIN_OPACITY, GHOST_SLIDE_MAX_OPACITY) * 255f).roundToInt()
        canvas.drawBitmap(bmp, null, RectF(left, top, left + drawW, top + drawH), imgPaint)
        imgPaint.alpha = 255
    } finally {
        bmp.recycle()
    }
}

/**
 * A4 akıllı sayfa dilimi render'ında slayt kartının çerçevesini, rozetini ve
 * görünür referans görselini tuval koordinatlarına çizer.
 */
internal fun drawAndroidSlideCardOnSheet(
    canvas: AndroidCanvas,
    card: GhostSlideCard,
    sheetW: Float,
    isDarkPaper: Boolean,
    imgPaint: AndroidPaint
) {
    val left = card.xNorm * sheetW
    val top = card.yNorm * sheetW
    val right = card.rightNorm * sheetW
    val bottom = card.bottomNorm * sheetW
    val rect = RectF(left, top, right, bottom)
    val radius = (sheetW * 0.008f).coerceIn(4f, 16f)

    val fillPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
        color = if (isDarkPaper) AndroidColor.argb(26, 255, 255, 255) else AndroidColor.argb(14, 30, 136, 229)
        style = AndroidPaint.Style.FILL
    }
    canvas.drawRoundRect(rect, radius, radius, fillPaint)

    if (card.referenceVisible && !card.referenceImagePath.isNullOrBlank()) {
        canvas.save()
        canvas.clipRect(rect)
        drawFitReferenceBitmap(canvas, card.referenceImagePath, rect, card.safeOpacity, imgPaint)
        canvas.restore()
    }

    val borderPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
        color = if (isDarkPaper) AndroidColor.argb(145, 128, 216, 255) else AndroidColor.argb(150, 21, 101, 192)
        strokeWidth = (sheetW * 0.0022f).coerceIn(1.2f, 3.5f)
        style = AndroidPaint.Style.STROKE
        pathEffect = DashPathEffect(floatArrayOf(sheetW * 0.012f, sheetW * 0.007f), 0f)
    }
    canvas.drawRoundRect(rect, radius, radius, borderPaint)

    // Kartın üstündeki küçük slayt etiketi
    val tagText = buildString {
        append("Slayt #")
        append(card.slideNumber)
        if (card.label.isNotBlank()) {
            append(" • ")
            append(card.label.take(36))
        }
    }
    val textPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
        color = if (isDarkPaper) AndroidColor.argb(210, 179, 229, 252) else AndroidColor.argb(215, 21, 101, 192)
        textSize = (sheetW * 0.020f).coerceIn(9f, 30f)
        isFakeBoldText = true
    }
    val baselineY = (top - sheetW * 0.012f).coerceAtLeast(textPaint.textSize)
    canvas.drawText(tagText, left + sheetW * 0.006f, baselineY, textPaint)
}

object GhostSlidePdfExporter {
    private const val PDF_SLIDE_BASE_W_PT = 960
    private const val PDF_SLIDE_RENDER_W_PX = 1920
    private const val REF_MEASURE_WIDTH_PX = 1488f

    fun renderSlideCardBitmap(
        context: Context,
        meta: InfiniteNotebookMeta,
        content: InfiniteNotebookContent,
        card: GhostSlideCard,
        layerOrder: List<ContentLayer>,
        widthPx: Int,
        includeReferenceImage: Boolean,
        includePaperTemplate: Boolean
    ): Bitmap {
        val aspect = card.safeAspectRatio
        val bmpW = widthPx.coerceAtLeast(160)
        val bmpH = (bmpW / aspect).roundToInt().coerceAtLeast(120)
        val w = bmpW.toFloat()
        val h = bmpH.toFloat()
        val isDarkPaper = meta.paperTheme == NotebookPaperTheme.DARK
        val imgPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG or AndroidPaint.FILTER_BITMAP_FLAG)

        val bmp = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
        val canvas = AndroidCanvas(bmp)
        canvas.drawColor(meta.paperTheme.bgArgb)

        if (includePaperTemplate) {
            InfiniteNotebookPdfExporter.drawPdfPaperPattern(canvas, w, h, meta.template, meta.paperTheme)
        }

        if (includeReferenceImage && card.referenceVisible && !card.referenceImagePath.isNullOrBlank()) {
            drawFitReferenceBitmap(
                canvas = canvas,
                filePath = card.referenceImagePath,
                dstRect = RectF(0f, 0f, w, h),
                opacity = card.safeOpacity,
                imgPaint = imgPaint
            )
        }

        val extracted = GhostSlideProjection.extractForCard(
            card = card,
            content = content,
            clampPoints = false
        ) { note ->
            measureAndroidTextNoteHeightPx(context, note, REF_MEASURE_WIDTH_PX) / REF_MEASURE_WIDTH_PX
        }

        canvas.save()
        canvas.clipRect(0f, 0f, w, h)
        layerOrder.forEach { layer ->
            when (layer) {
                ContentLayer.IMAGE -> {
                    extracted.imageNotes.forEach { img ->
                        drawAndroidImageNote(canvas, img, w, h, imgPaint)
                    }
                }
                ContentLayer.INK -> {
                    extracted.strokes.filter { it.tool == StrokeToolType.HIGHLIGHTER }
                        .forEach { drawAndroidStroke(canvas, it, w, h, isDarkPaper) }
                    extracted.strokes.filter { it.tool == StrokeToolType.PEN }
                        .forEach { drawAndroidStroke(canvas, it, w, h, isDarkPaper) }
                }
                ContentLayer.TEXT -> {
                    extracted.textNotes.forEach { note ->
                        drawAndroidTextNote(context, canvas, note, w, h)
                    }
                }
            }
        }
        canvas.restore()
        return bmp
    }

    suspend fun exportSlideCardsPdf(
        context: Context,
        meta: InfiniteNotebookMeta,
        content: InfiniteNotebookContent,
        layerOrder: List<ContentLayer>,
        includeReferenceImages: Boolean = false,
        includePaperTemplate: Boolean = true,
        onProgress: (done: Int, total: Int) -> Unit
    ): ToolResult = withContext(Dispatchers.IO) {
        val sortedCards = content.slideCards.sortedDeterministic()
        if (sortedCards.isEmpty()) {
            throw IllegalStateException("Dışa aktarılacak slayt kartı bulunamadı.")
        }

        val safeTitle = sanitizeFileName("${meta.title}_Slaytlar", defaultTimestampName("SlaytNotlari"))
        val fileName = "$safeTitle.pdf"
        val total = sortedCards.size
        val outDoc = PdfDocument()
        val imgPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG or AndroidPaint.FILTER_BITMAP_FLAG)

        try {
            sortedCards.forEachIndexed { idx, card ->
                onProgress(idx, total)
                val aspect = card.safeAspectRatio
                val ptW = PDF_SLIDE_BASE_W_PT
                val ptH = (ptW / aspect).roundToInt().coerceIn(320, 1440)
                val bmp = renderSlideCardBitmap(
                    context = context,
                    meta = meta,
                    content = content,
                    card = card,
                    layerOrder = layerOrder,
                    widthPx = PDF_SLIDE_RENDER_W_PX,
                    includeReferenceImage = includeReferenceImages,
                    includePaperTemplate = includePaperTemplate
                )
                try {
                    val pageInfo = PdfDocument.PageInfo.Builder(ptW, ptH, idx + 1).create()
                    val outPage = outDoc.startPage(pageInfo)
                    outPage.canvas.drawColor(meta.paperTheme.bgArgb)
                    imgPaint.alpha = 255
                    outPage.canvas.drawBitmap(bmp, null, RectF(0f, 0f, ptW.toFloat(), ptH.toFloat()), imgPaint)
                    outDoc.finishPage(outPage)
                } finally {
                    bmp.recycle()
                }
            }

            onProgress(total, total)
            val (outUri, pathLabel) = writeToDownloads(context, fileName, "application/pdf") { out ->
                outDoc.writeTo(out)
            }
            val refNote = if (includeReferenceImages) "referans görseller dahil" else "referans görseller hariç"
            ToolResult(
                uri = outUri,
                title = safeTitle,
                displayLocation = pathLabel,
                mimeType = "application/pdf",
                isPdf = true,
                summary = "$total slayt kartı numara sırasıyla ayrı PDF sayfaları olarak dışa aktarıldı ($refNote)."
            )
        } finally {
            outDoc.close()
        }
    }
}

// =========================================================================
// 5. Tuval İçi Slayt Kartı Arka Planı, Başlık Şeridi ve Düzenleme Diyaloğu
// =========================================================================

/**
 * Yalnızca sürüklemeden yapılan kısa dokunmayı (tap) algılar; çizim veya kaydırma
 * sırasında yanlışlıkla tetiklenmeyi önler ve sürükleme olaylarını tüketmez.
 */
private fun Modifier.tapOnlyOnClick(
    key: Any,
    onTap: () -> Unit
): Modifier = this.pointerInput(key) {
    val slop = viewConfiguration.touchSlop
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val startPos = down.position
        var moved = false
        var upConsumed = false
        do {
            val ev = awaitPointerEvent()
            val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
            if ((ch.position - startPos).getDistance() > slop) {
                moved = true
                break
            }
            if (!ch.pressed) {
                upConsumed = ch.isConsumed
                if (!upConsumed) ch.consume()
                break
            }
        } while (ev.changes.any { it.id == down.id && it.pressed })

        if (!moved && !upConsumed) {
            onTap()
        }
    }
}

/**
 * Tüm çizim, metin ve görsel katmanlarının ALTINDA çizilen kilitli slayt kartı çerçevesi
 * ve düşük opaklıklı referans görseli. Hiçbir dokunma/kalem olayını tüketmez.
 */
@Composable
internal fun GhostSlideCardBackground(
    card: GhostSlideCard,
    sheetW: Float,
    scrollYPx: Float,
    isDarkPaper: Boolean
) {
    val density = LocalDensity.current
    val leftPx = card.xNorm * sheetW
    val topPx = card.yNorm * sheetW - scrollYPx
    val widthPx = card.widthNorm * sheetW
    val heightPx = card.heightNorm * sheetW

    var refBitmap by remember(card.referenceImagePath) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(card.referenceImagePath) {
        val path = card.referenceImagePath
        refBitmap = if (!path.isNullOrBlank()) {
            withContext(Dispatchers.IO) {
                runCatching { BitmapFactory.decodeFile(path) }.getOrNull()
            }
        } else null
    }

    val fillColor = if (isDarkPaper) {
        Color.White.copy(alpha = 0.045f)
    } else {
        Color(0xFF1565C0).copy(alpha = 0.035f)
    }
    val borderColor = if (isDarkPaper) {
        Color(0xFF80D8FF).copy(alpha = 0.45f)
    } else {
        Color(0xFF1565C0).copy(alpha = 0.42f)
    }

    Box(
        modifier = Modifier
            .offset { IntOffset(leftPx.roundToInt(), topPx.roundToInt()) }
            .size(with(density) { widthPx.toDp() }, with(density) { heightPx.toDp() })
            .clip(RoundedCornerShape(8.dp))
            .background(fillColor)
            .border(1.5.dp, borderColor, RoundedCornerShape(8.dp)),
        contentAlignment = Alignment.Center
    ) {
        val bmp = refBitmap
        if (card.referenceVisible && bmp != null) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .alpha(card.safeOpacity)
            )
        }
    }
}

/**
 * Kart çerçevesinin hemen üst boşluğunda yer alan ince, yalnızca dokunma (tap) ile açılan şerit.
 */
@Composable
internal fun GhostSlideCardHeader(
    card: GhostSlideCard,
    sheetW: Float,
    scrollYPx: Float,
    isDarkPaper: Boolean,
    onEditCard: () -> Unit,
    onPickReference: () -> Unit,
    onToggleReferenceVisible: () -> Unit
) {
    val density = LocalDensity.current
    val leftPx = card.xNorm * sheetW
    val widthPx = card.widthNorm * sheetW
    val barHeightDp = 26.dp
    val barHeightPx = with(density) { barHeightDp.toPx() }
    val gapPx = with(density) { 4.dp.toPx() }
    val topPx = (card.yNorm * sheetW - scrollYPx) - barHeightPx - gapPx

    val pillBg = if (isDarkPaper) Color(0xD9232736) else Color(0xE8E8F1FC)
    val pillBorder = if (isDarkPaper) Color(0xFF80D8FF).copy(alpha = 0.42f) else Color(0xFF1565C0).copy(alpha = 0.36f)
    val primaryText = if (isDarkPaper) Color(0xFFE3F2FD) else Color(0xFF0D47A1)
    val secondaryText = if (isDarkPaper) Color(0xFFB0BEC5) else Color(0xFF455A64)

    val latestOnEdit by rememberUpdatedState(onEditCard)
    val latestOnPickRef by rememberUpdatedState(onPickReference)
    val latestOnToggleVis by rememberUpdatedState(onToggleReferenceVisible)

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier
            .offset { IntOffset(leftPx.roundToInt(), topPx.roundToInt()) }
            .width(with(density) { widthPx.toDp() })
            .height(barHeightDp)
    ) {
        // Sol: Slayt numarası + opsiyonel başlık (dokununca kart düzenleyici açılır)
        Surface(
            color = pillBg,
            border = BorderStroke(1.dp, pillBorder),
            shape = RoundedCornerShape(7.dp),
            modifier = Modifier
                .weight(1f, fill = false)
                .height(barHeightDp)
                .tapOnlyOnClick(card.id to "edit") { latestOnEdit() }
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                modifier = Modifier.padding(horizontal = 8.dp)
            ) {
                Text(
                    text = "Slayt #${card.slideNumber}",
                    color = primaryText,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1
                )
                if (card.label.isNotBlank()) {
                    Text(
                        text = "• ${card.label}",
                        color = secondaryText,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (!card.referenceImagePath.isNullOrBlank()) {
                    val opPct = (card.safeOpacity * 100f).roundToInt()
                    Text(
                        text = if (card.referenceVisible) "· %$opPct" else "· gizli",
                        color = secondaryText,
                        fontSize = 10.sp,
                        maxLines = 1
                    )
                }
            }
        }

        Spacer(modifier = Modifier.width(6.dp))

        // Sağ: Referans görsel ekle/değiştir, gizle/göster ve ayar düğmeleri
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            if (!card.referenceImagePath.isNullOrBlank()) {
                Surface(
                    color = pillBg,
                    border = BorderStroke(1.dp, pillBorder),
                    shape = RoundedCornerShape(7.dp),
                    modifier = Modifier
                        .height(barHeightDp)
                        .tapOnlyOnClick(card.id to "vis") { latestOnToggleVis() }
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.padding(horizontal = 7.dp)
                    ) {
                        Text(
                            text = if (card.referenceVisible) "👁" else "🙈",
                            fontSize = 11.sp
                        )
                    }
                }
            }

            Surface(
                color = pillBg,
                border = BorderStroke(1.dp, pillBorder),
                shape = RoundedCornerShape(7.dp),
                modifier = Modifier
                    .height(barHeightDp)
                    .tapOnlyOnClick(card.id to "ref") { latestOnPickRef() }
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.padding(horizontal = 7.dp)
                ) {
                    Text(
                        text = if (card.referenceImagePath.isNullOrBlank()) "+ 📷" else "📷",
                        color = primaryText,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            Surface(
                color = pillBg,
                border = BorderStroke(1.dp, pillBorder),
                shape = RoundedCornerShape(7.dp),
                modifier = Modifier
                    .height(barHeightDp)
                    .tapOnlyOnClick(card.id to "cfg") { latestOnEdit() }
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.padding(horizontal = 7.dp)
                ) {
                    Text(
                        text = "⚙",
                        color = primaryText,
                        fontSize = 12.sp
                    )
                }
            }
        }
    }
}

@Composable
internal fun GhostSlideCardEditorDialog(
    card: GhostSlideCard,
    memberSummary: SlideCardMemberIds,
    onDismiss: () -> Unit,
    onSave: (GhostSlideCard) -> Unit,
    onPickReferenceImage: () -> Unit,
    onDeleteFrameOnly: () -> Unit,
    onDeleteWithContents: () -> Unit
) {
    var slideNumberInput by remember(card.id, card.slideNumber) { mutableStateOf(card.slideNumber.toString()) }
    var labelInput by remember(card.id, card.label) { mutableStateOf(card.label) }
    var aspectRatio by remember(card.id, card.aspectRatio) { mutableFloatStateOf(card.safeAspectRatio) }
    var referencePath by remember(card.id, card.referenceImagePath) { mutableStateOf(card.referenceImagePath) }
    var referenceOpacity by remember(card.id, card.referenceOpacity) { mutableFloatStateOf(card.safeOpacity) }
    var referenceVisible by remember(card.id, card.referenceVisible) { mutableStateOf(card.referenceVisible) }
    var showDeleteConfirm by remember(card.id) { mutableStateOf(false) }

    var previewBitmap by remember(referencePath) { mutableStateOf<Bitmap?>(null) }
    var refImageAspect by remember(referencePath) { mutableStateOf<Float?>(null) }

    LaunchedEffect(referencePath) {
        val path = referencePath
        if (!path.isNullOrBlank()) {
            val (bmp, aspect) = withContext(Dispatchers.IO) {
                val a = readImageAspectRatio(path)
                val b = runCatching { BitmapFactory.decodeFile(path) }.getOrNull()
                b to a
            }
            previewBitmap = bmp
            refImageAspect = aspect
        } else {
            previewBitmap = null
            refImageAspect = null
        }
    }

    val parsedSlideNum = slideNumberInput.toIntOrNull()
    val isSlideNumValid = parsedSlideNum != null && parsedSlideNum >= 1

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            color = Color(0xFF1A1B22),
            shape = RoundedCornerShape(22.dp),
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .widthIn(max = 520.dp)
                .heightIn(max = 760.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = "Slayt Kartı Ayarları",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                        Text(
                            text = "Numara serbestçe değiştirilebilir • Referans görsel kilitli kalır",
                            fontSize = 12.sp,
                            color = Color(0xFF9E9EA8)
                        )
                    }
                    TextButton(onClick = onDismiss) { Text("Kapat") }
                }

                // Slayt numarası (sayısal giriş) + kısa başlık
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    OutlinedTextField(
                        value = slideNumberInput,
                        onValueChange = { raw -> slideNumberInput = raw.filter { it.isDigit() }.take(4) },
                        singleLine = true,
                        isError = !isSlideNumValid,
                        label = { Text("Slayt No") },
                        prefix = { Text("#") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.width(126.dp)
                    )
                    OutlinedTextField(
                        value = labelInput,
                        onValueChange = { labelInput = it.take(64) },
                        singleLine = true,
                        label = { Text("Başlık (Opsiyonel)") },
                        placeholder = { Text("Örn. Kardiyak Döngü") },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f)
                    )
                }

                // Çerçeve En-Boy Oranı
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Çerçeve Oranı", fontSize = 13.sp, color = Color(0xFFB4B4BE))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val is169 = abs(aspectRatio - GHOST_SLIDE_ASPECT_16_9) < 0.02f
                        val is43 = abs(aspectRatio - GHOST_SLIDE_ASPECT_4_3) < 0.02f
                        val imgRatio = refImageAspect
                        val isImgRatio = imgRatio != null && !is169 && !is43 && abs(aspectRatio - imgRatio) < 0.02f

                        FilterChip(
                            selected = is169,
                            onClick = { aspectRatio = GHOST_SLIDE_ASPECT_16_9 },
                            label = { Text("16:9", fontSize = 12.sp) },
                            modifier = Modifier.weight(1f)
                        )
                        FilterChip(
                            selected = is43,
                            onClick = { aspectRatio = GHOST_SLIDE_ASPECT_4_3 },
                            label = { Text("4:3", fontSize = 12.sp) },
                            modifier = Modifier.weight(1f)
                        )
                        if (imgRatio != null) {
                            FilterChip(
                                selected = isImgRatio,
                                onClick = { aspectRatio = imgRatio },
                                label = { Text("Görsel Oranı", fontSize = 12.sp, maxLines = 1) },
                                modifier = Modifier.weight(1.3f)
                            )
                        }
                    }
                }

                HorizontalDivider(color = Color.White.copy(alpha = 0.08f))

                // Referans Görsel (kilitli, düşük opaklıklı)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Referans Görsel (Kilitli Alt Katman)", fontSize = 13.sp, color = Color(0xFFB4B4BE))

                    val bmp = previewBitmap
                    if (!referencePath.isNullOrBlank() && bmp != null) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(136.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color(0xFF111218))
                                .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(12.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            Image(
                                bitmap = bmp.asImageBitmap(),
                                contentDescription = "Referans görsel önizleme",
                                contentScale = ContentScale.Fit,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(6.dp)
                                    .alpha(if (referenceVisible) referenceOpacity else 0.08f)
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedButton(
                                onClick = onPickReferenceImage,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Görseli Değiştir", fontSize = 12.sp)
                            }
                            OutlinedButton(
                                onClick = { referencePath = null },
                                shape = RoundedCornerShape(10.dp),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFFE57373)),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Görseli Kaldır", fontSize = 12.sp)
                            }
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { referenceVisible = !referenceVisible },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Tuvalde Referansı Göster", color = Color(0xFFDADAE4), fontSize = 13.sp)
                            Switch(
                                checked = referenceVisible,
                                onCheckedChange = { referenceVisible = it }
                            )
                        }

                        Column {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("Referans Opaklığı", color = Color(0xFFB4B4BE), fontSize = 12.sp)
                                Text(
                                    text = "%${(referenceOpacity * 100f).roundToInt()}",
                                    color = Color(0xFF80D8FF),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            Slider(
                                value = referenceOpacity,
                                onValueChange = { referenceOpacity = it },
                                valueRange = GHOST_SLIDE_MIN_OPACITY..GHOST_SLIDE_MAX_OPACITY
                            )
                        }
                    } else {
                        OutlinedButton(
                            onClick = onPickReferenceImage,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(46.dp)
                        ) {
                            Text("📷 Referans Görsel Ekle (Slayt Fotoğrafı / Şema)")
                        }
                    }
                }

                HorizontalDivider(color = Color.White.copy(alpha = 0.08f))

                // Alt aksiyonlar: Kartı Sil + Kaydet
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(
                        onClick = { showDeleteConfirm = true },
                        colors = ButtonDefaults.textButtonColors(contentColor = Color(0xFFE57373))
                    ) {
                        Text("Kartı Sil")
                    }

                    Button(
                        enabled = isSlideNumValid,
                        onClick = {
                            val num = parsedSlideNum ?: return@Button
                            onSave(
                                card.copy(
                                    slideNumber = num.coerceAtLeast(1),
                                    label = labelInput.trim(),
                                    aspectRatio = aspectRatio.coerceIn(GHOST_SLIDE_MIN_ASPECT, GHOST_SLIDE_MAX_ASPECT),
                                    referenceImagePath = referencePath,
                                    referenceOpacity = referenceOpacity.coerceIn(GHOST_SLIDE_MIN_OPACITY, GHOST_SLIDE_MAX_OPACITY),
                                    referenceVisible = referenceVisible,
                                    referenceLocked = true
                                )
                            )
                        },
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text("Kaydet", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }

    if (showDeleteConfirm) {
        val insideInfo = if (memberSummary.totalCount > 0) {
            "Bu kartın içinde ${memberSummary.strokeIds.size} çizim, ${memberSummary.textNoteIds.size} metin ve ${memberSummary.imageNoteIds.size} görsel not bulunuyor."
        } else {
            "Bu kartın içinde herhangi bir not bulunmuyor."
        }
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            containerColor = Color(0xFF1C1D24),
            titleContentColor = Color.White,
            title = { Text("Slayt #${card.slideNumber} Kartını Sil", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(insideInfo, color = Color(0xFFD0D0DA), fontSize = 13.sp)
                    Text(
                        text = "Her iki işlem de Geri Al (Undo) ile geri alınabilir.",
                        color = Color(0xFF9E9EA8),
                        fontSize = 12.sp
                    )
                }
            },
            confirmButton = {
                Column(
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    horizontalAlignment = Alignment.End
                ) {
                    OutlinedButton(
                        onClick = {
                            showDeleteConfirm = false
                            onDeleteFrameOnly()
                        }
                    ) {
                        Text("Sadece çerçeveyi kaldır")
                    }
                    if (memberSummary.totalCount > 0) {
                        Button(
                            onClick = {
                                showDeleteConfirm = false
                                onDeleteWithContents()
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFD32F2F))
                        ) {
                            Text("İçindeki notlarla birlikte sil", color = Color.White)
                        }
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) { Text("İptal") }
            }
        )
    }
}
