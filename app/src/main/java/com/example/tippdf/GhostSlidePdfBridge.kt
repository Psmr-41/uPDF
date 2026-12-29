package com.example.tippdf

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Color as AndroidColor
import android.graphics.Paint as AndroidPaint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

// =========================================================================
// 1. Gerçek PDF ile Eşleştirme ve Aktarım Modelleri
// =========================================================================

enum class SlidePdfTransferMode(val label: String, val description: String) {
    OVERLAY_LAYER(
        label = "Katman Olarak Aktar",
        description = "Slayt notları hedef PDF sayfalarının üzerine mevcut notları ezmeden düzenlenebilir katman olarak eklenir."
    ),
    EMBED_AFTER_PAGE(
        label = "Ek Sayfa Olarak Göm",
        description = "Eşleşen her PDF sayfasının hemen arkasına slayt kartı ek sayfa olarak gömülüp yeni PDF üretilir."
    )
}

enum class SlideAspectFitMode(val label: String, val description: String) {
    PRESERVE_ASPECT_CENTER(
        label = "Oranı Koru ve Ortala",
        description = "Çizim ve şekillerin oranı bozulmadan hedef sayfaya ortalanarak sığdırılır."
    ),
    STRETCH_TO_PAGE(
        label = "Sayfaya Yay",
        description = "Notlar hedef PDF sayfasının tamamına esnetilerek yerleştirilir."
    )
}

data class AspectFitTransform(
    val fitW: Float,
    val fitH: Float,
    val offsetX: Float,
    val offsetY: Float
)

data class PdfTargetPageMetric(
    val widthPt: Int,
    val heightPt: Int
) {
    val aspectRatio: Float
        get() = if (heightPt > 0 && widthPt > 0) {
            (widthPt.toFloat() / heightPt.toFloat()).coerceIn(0.2f, 5.0f)
        } else {
            GHOST_SLIDE_ASPECT_16_9
        }
}

data class PdfTargetInfo(
    val uri: Uri,
    val title: String,
    val pageCount: Int,
    val pageMetrics: List<PdfTargetPageMetric>
) {
    fun aspectRatioAt(pageIndex: Int): Float =
        pageMetrics.getOrNull(pageIndex)?.aspectRatio
            ?: pageMetrics.firstOrNull()?.aspectRatio
            ?: GHOST_SLIDE_ASPECT_16_9
}

data class SlideCardPageMapping(
    val cardId: Long,
    val slideNumber: Int,
    val label: String,
    val cardAspectRatio: Float,
    val strokeCount: Int,
    val textCount: Int,
    val imageCount: Int,
    val targetPageOneBased: Int,
    val included: Boolean,
    val hasManualOverride: Boolean,
    val isOutOfBounds: Boolean,
    val hasDuplicateTarget: Boolean
) {
    val totalNotesCount: Int
        get() = strokeCount + textCount + imageCount

    val targetPageIndexZeroBased: Int
        get() = targetPageOneBased - 1
}

data class SlideMappingSummary(
    val mappings: List<SlideCardPageMapping>,
    val includedCount: Int,
    val validIncludedCount: Int,
    val outOfBoundsIncludedCount: Int,
    val duplicateTargetPages: Set<Int>
)

data class AdaptedPageAnnotations(
    val strokes: List<InkStroke>,
    val textNotes: List<TextNoteItem>,
    val imageNotes: List<ImageNoteItem>
) {
    val isEmpty: Boolean
        get() = strokes.isEmpty() && textNotes.isEmpty() && imageNotes.isEmpty()
}

data class LayerTransferSummary(
    val transferredCardCount: Int,
    val targetPageCount: Int,
    val addedStrokeCount: Int,
    val addedTextCount: Int,
    val addedImageCount: Int,
    val firstTargetPageIndex: Int,
    val importedDelta: DocumentAnnotations,
    val mergedDocument: DocumentAnnotations
)

data class NotebookSlideCandidate(
    val meta: InfiniteNotebookMeta,
    val slideCardCount: Int,
    val totalNoteCount: Int
)

// =========================================================================
// 2. Eşleştirme, Koordinat Uyarlama ve Aktarım Motoru
// =========================================================================

object GhostSlidePdfTransferEngine {
    private const val MIN_TARGET_ASPECT = 0.2f
    private const val MAX_TARGET_ASPECT = 5.0f
    private const val REF_MEASURE_WIDTH_PX = 1488f

    /**
     * Kartın [0..1] x [0..1] uzayından hedef PDF sayfasının [0..1] x [0..1] uzayına
     * geçerken kullanılacak efektif genişlik/yükseklik katsayılarını ve ortalama boşluklarını hesaplar.
     */
    fun computeAspectFitTransform(
        cardAspectRatio: Float,
        targetPageAspectRatio: Float,
        fitMode: SlideAspectFitMode
    ): AspectFitTransform {
        if (fitMode == SlideAspectFitMode.STRETCH_TO_PAGE) {
            return AspectFitTransform(fitW = 1f, fitH = 1f, offsetX = 0f, offsetY = 0f)
        }
        val safeCard = cardAspectRatio.coerceIn(GHOST_SLIDE_MIN_ASPECT, GHOST_SLIDE_MAX_ASPECT)
        val safeTarget = targetPageAspectRatio.coerceIn(MIN_TARGET_ASPECT, MAX_TARGET_ASPECT)

        return if (safeCard >= safeTarget) {
            // Kart hedef sayfadan daha yatay (letterbox: üst ve altta boşluk)
            val fitW = 1f
            val fitH = (safeTarget / safeCard).coerceIn(0.05f, 1f)
            AspectFitTransform(
                fitW = fitW,
                fitH = fitH,
                offsetX = 0f,
                offsetY = (1f - fitH) * 0.5f
            )
        } else {
            // Kart hedef sayfadan daha dar/dikey (pillarbox: solda ve sağda boşluk)
            val fitW = (safeCard / safeTarget).coerceIn(0.05f, 1f)
            val fitH = 1f
            AspectFitTransform(
                fitW = fitW,
                fitH = fitH,
                offsetX = (1f - fitW) * 0.5f,
                offsetY = 0f
            )
        }
    }

    /**
     * Kart listesini toplu kaydırma (offset), tekil sayfa düzenlemeleri ve dahil/hariç durumlarına göre
     * doğrular; sayfa sınırını aşanları ve aynı hedef sayfaya düşen çoklu kartları işaretler.
     */
    fun buildMappingSummary(
        extractedCards: List<ExtractedSlideAnnotations>,
        pdfPageCount: Int,
        globalOffset: Int,
        manualOverrides: Map<Long, Int> = emptyMap(),
        excludedCardIds: Set<Long> = emptySet()
    ): SlideMappingSummary {
        val rawTargets = extractedCards.map { extracted ->
            val card = extracted.card
            val hasManual = card.id in manualOverrides
            val targetPage = manualOverrides[card.id] ?: (card.slideNumber + globalOffset)
            val included = card.id !in excludedCardIds
            val outOfBounds = pdfPageCount <= 0 || targetPage !in 1..pdfPageCount
            Triple(extracted, targetPage, Triple(included, hasManual, outOfBounds))
        }

        val pageFreq = HashMap<Int, Int>()
        rawTargets.forEach { (_, targetPage, flags) ->
            val (included, _, outOfBounds) = flags
            if (included && !outOfBounds) {
                pageFreq[targetPage] = (pageFreq[targetPage] ?: 0) + 1
            }
        }
        val duplicatePages = pageFreq.filterValues { it > 1 }.keys

        val mappings = rawTargets.map { (extracted, targetPage, flags) ->
            val (included, hasManual, outOfBounds) = flags
            val card = extracted.card
            SlideCardPageMapping(
                cardId = card.id,
                slideNumber = card.slideNumber,
                label = card.label,
                cardAspectRatio = card.safeAspectRatio,
                strokeCount = extracted.strokes.size,
                textCount = extracted.textNotes.size,
                imageCount = extracted.imageNotes.size,
                targetPageOneBased = targetPage,
                included = included,
                hasManualOverride = hasManual,
                isOutOfBounds = outOfBounds,
                hasDuplicateTarget = included && !outOfBounds && targetPage in duplicatePages
            )
        }

        val includedCount = mappings.count { it.included }
        val validIncludedCount = mappings.count { it.included && !it.isOutOfBounds }
        val outOfBoundsIncludedCount = mappings.count { it.included && it.isOutOfBounds }

        return SlideMappingSummary(
            mappings = mappings,
            includedCount = includedCount,
            validIncludedCount = validIncludedCount,
            outOfBoundsIncludedCount = outOfBoundsIncludedCount,
            duplicateTargetPages = duplicatePages
        )
    }

    /**
     * Tek bir slayt kartından çıkarılan notları hedef PDF sayfasının en-boy oranına uyarlar,
     * tüm öğelere yeni benzersiz ID atar ve isteğe bağlı görsel dosya kopyalayıcıyı çalıştırır.
     */
    fun adaptExtractedToTargetPage(
        extracted: ExtractedSlideAnnotations,
        targetPageAspectRatio: Float,
        fitMode: SlideAspectFitMode,
        idGenerator: () -> Long = ::nextUniqueId,
        imagePathMapper: (String) -> String = { it }
    ): AdaptedPageAnnotations {
        val t = computeAspectFitTransform(
            cardAspectRatio = extracted.card.safeAspectRatio,
            targetPageAspectRatio = targetPageAspectRatio,
            fitMode = fitMode
        )

        val adaptedStrokes = extracted.strokes.map { s ->
            s.copy(
                id = idGenerator(),
                widthNorm = (s.widthNorm * t.fitW).coerceAtLeast(0.0004f),
                points = s.points.map { pt ->
                    NormPoint(
                        x = (t.offsetX + pt.x * t.fitW).coerceIn(0f, 1f),
                        y = (t.offsetY + pt.y * t.fitH).coerceIn(0f, 1f),
                        pressure = pt.pressure
                    )
                }
            )
        }

        val adaptedTexts = extracted.textNotes.map { n ->
            val newW = (n.widthNorm * t.fitW).coerceIn(0.04f, 0.98f)
            val newFs = (n.fontSizeNorm * t.fitW).coerceIn(0.006f, 0.15f)
            val newX = (t.offsetX + n.xNorm * t.fitW).coerceIn(0f, (1f - newW).coerceAtLeast(0f))
            val newY = (t.offsetY + n.yNorm * t.fitH).coerceIn(0f, 0.96f)
            n.copy(
                id = idGenerator(),
                xNorm = newX,
                yNorm = newY,
                widthNorm = newW,
                fontSizeNorm = newFs
            )
        }

        val adaptedImages = extracted.imageNotes.map { img ->
            val newW = (img.widthNorm * t.fitW).coerceIn(0.02f, 1f)
            val newH = (img.heightNorm * t.fitH).coerceIn(0.02f, 1f)
            val newX = (t.offsetX + img.xNorm * t.fitW).coerceIn(0f, (1f - newW).coerceAtLeast(0f))
            val newY = (t.offsetY + img.yNorm * t.fitH).coerceIn(0f, (1f - newH).coerceAtLeast(0f))
            img.copy(
                id = idGenerator(),
                xNorm = newX,
                yNorm = newY,
                widthNorm = newW,
                heightNorm = newH,
                filePath = imagePathMapper(img.filePath)
            )
        }

        return AdaptedPageAnnotations(
            strokes = adaptedStrokes,
            textNotes = adaptedTexts,
            imageNotes = adaptedImages
        )
    }

    /**
     * Eşleşen tüm slayt kartlarını mevcut [DocumentAnnotations] kayıtlarını ezmeden birleştirir.
     * Üretilen tüm yeni ID'lerin mevcut belge ID'leriyle ve kendi aralarında çakışmamasını garanti eder.
     */
    fun buildMergedOverlayAnnotations(
        existing: DocumentAnnotations,
        extractedByCardId: Map<Long, ExtractedSlideAnnotations>,
        mappings: List<SlideCardPageMapping>,
        targetPageAspects: List<Float>,
        fitMode: SlideAspectFitMode,
        idGenerator: () -> Long = ::nextUniqueId,
        imagePathMapper: (String) -> String = { it }
    ): LayerTransferSummary {
        val usedIds = HashSet<Long>()
        existing.strokesByPage.values.forEach { list -> list.forEach { usedIds.add(it.id) } }
        existing.textNotesByPage.values.forEach { list -> list.forEach { usedIds.add(it.id) } }
        existing.imageNotesByPage.values.forEach { list -> list.forEach { usedIds.add(it.id) } }
        existing.studyTapesByPage.values.forEach { list -> list.forEach { usedIds.add(it.id) } }

        fun allocateUniqueId(): Long {
            var candidate = idGenerator()
            var guard = 0
            while (!usedIds.add(candidate) && guard < 10_000) {
                candidate = idGenerator()
                guard++
            }
            if (guard >= 10_000) {
                var fallback = (usedIds.maxOrNull() ?: 0L) + 1L
                while (!usedIds.add(fallback)) fallback++
                candidate = fallback
            }
            return candidate
        }

        val addedStrokesByPage = LinkedHashMap<Int, MutableList<InkStroke>>()
        val addedTextsByPage = LinkedHashMap<Int, MutableList<TextNoteItem>>()
        val addedImagesByPage = LinkedHashMap<Int, MutableList<ImageNoteItem>>()

        var transferredCards = 0
        var addedStrokeCount = 0
        var addedTextCount = 0
        var addedImageCount = 0
        val touchedPages = LinkedHashSet<Int>()

        for (mapping in mappings) {
            if (!mapping.included || mapping.isOutOfBounds) continue
            val extracted = extractedByCardId[mapping.cardId] ?: continue
            val pageIdx = mapping.targetPageIndexZeroBased
            val targetAspect = targetPageAspects.getOrNull(pageIdx)
                ?: targetPageAspects.firstOrNull()
                ?: GHOST_SLIDE_ASPECT_16_9

            val adapted = adaptExtractedToTargetPage(
                extracted = extracted,
                targetPageAspectRatio = targetAspect,
                fitMode = fitMode,
                idGenerator = ::allocateUniqueId,
                imagePathMapper = imagePathMapper
            )

            transferredCards++
            touchedPages.add(pageIdx)

            if (adapted.strokes.isNotEmpty()) {
                addedStrokesByPage.getOrPut(pageIdx) { ArrayList() }.addAll(adapted.strokes)
                addedStrokeCount += adapted.strokes.size
            }
            if (adapted.textNotes.isNotEmpty()) {
                addedTextsByPage.getOrPut(pageIdx) { ArrayList() }.addAll(adapted.textNotes)
                addedTextCount += adapted.textNotes.size
            }
            if (adapted.imageNotes.isNotEmpty()) {
                addedImagesByPage.getOrPut(pageIdx) { ArrayList() }.addAll(adapted.imageNotes)
                addedImageCount += adapted.imageNotes.size
            }
        }

        val mergedStrokes = HashMap(existing.strokesByPage)
        addedStrokesByPage.forEach { (pIdx, added) ->
            mergedStrokes[pIdx] = existing.strokesByPage[pIdx].orEmpty() + added
        }

        val mergedTexts = HashMap(existing.textNotesByPage)
        addedTextsByPage.forEach { (pIdx, added) ->
            mergedTexts[pIdx] = existing.textNotesByPage[pIdx].orEmpty() + added
        }

        val mergedImages = HashMap(existing.imageNotesByPage)
        addedImagesByPage.forEach { (pIdx, added) ->
            mergedImages[pIdx] = existing.imageNotesByPage[pIdx].orEmpty() + added
        }

        val importedDelta = DocumentAnnotations(
            strokesByPage = addedStrokesByPage.mapValues { it.value.toList() },
            textNotesByPage = addedTextsByPage.mapValues { it.value.toList() },
            imageNotesByPage = addedImagesByPage.mapValues { it.value.toList() },
            studyTapesByPage = emptyMap()
        )
        val mergedDocument = DocumentAnnotations(
            strokesByPage = mergedStrokes,
            textNotesByPage = mergedTexts,
            imageNotesByPage = mergedImages,
            studyTapesByPage = HashMap(existing.studyTapesByPage)
        )

        return LayerTransferSummary(
            transferredCardCount = transferredCards,
            targetPageCount = touchedPages.size,
            addedStrokeCount = addedStrokeCount,
            addedTextCount = addedTextCount,
            addedImageCount = addedImageCount,
            firstTargetPageIndex = touchedPages.minOrNull() ?: 0,
            importedDelta = importedDelta,
            mergedDocument = mergedDocument
        )
    }

    /**
     * Hedef PDF'in sayfa sayısını ve her sayfanın nokta boyutlarını (en-boy oranı için) okur.
     */
    suspend fun inspectTargetPdf(
        context: Context,
        uri: Uri,
        title: String
    ): PdfTargetInfo = withContext(Dispatchers.IO) {
        val pfd = openPdfFileDescriptor(context, uri)
        pfd.use { descriptor ->
            PdfRenderer(descriptor).use { renderer ->
                val count = renderer.pageCount
                val metrics = ArrayList<PdfTargetPageMetric>(count)
                for (i in 0 until count) {
                    coroutineContext.ensureActive()
                    renderer.openPage(i).use { page ->
                        metrics.add(
                            PdfTargetPageMetric(
                                widthPt = page.width.coerceAtLeast(1),
                                heightPt = page.height.coerceAtLeast(1)
                            )
                        )
                    }
                }
                PdfTargetInfo(
                    uri = uri,
                    title = title.ifBlank { resolveDisplayName(context, uri) },
                    pageCount = count,
                    pageMetrics = metrics
                )
            }
        }
    }

    /**
     * Tüm sonsuz not defterlerini tarayıp her birinin slayt kartı ve not özetini çıkarır.
     */
    suspend fun loadNotebookSlideCandidates(context: Context): List<NotebookSlideCandidate> =
        withContext(Dispatchers.IO) {
            val list = InfiniteNotebookStore.loadList(context)
            list.map { meta ->
                val content = InfiniteNotebookStore.loadContent(context, meta.id)
                val noteCount = content.strokes.size + content.textNotes.size + content.imageNotes.size
                NotebookSlideCandidate(
                    meta = meta,
                    slideCardCount = content.slideCards.size,
                    totalNoteCount = noteCount
                )
            }
        }

    /**
     * Katman aktarımı için görselleri izole kopyalayarak [LayerTransferSummary] hazırlar.
     * [persistToStore] true ise (defterden kapalı PDF'e aktarımda) sonucu doğrudan [AnnotationStore]'a kaydeder.
     */
    suspend fun executeOverlayLayerTransfer(
        context: Context,
        targetInfo: PdfTargetInfo,
        existingAnnotations: DocumentAnnotations?,
        extractedByCardId: Map<Long, ExtractedSlideAnnotations>,
        mappings: List<SlideCardPageMapping>,
        fitMode: SlideAspectFitMode,
        persistToStore: Boolean
    ): LayerTransferSummary = withContext(Dispatchers.IO) {
        val targetUriStr = targetInfo.uri.toString()
        val baseAnnotations = existingAnnotations ?: AnnotationStore.load(context, targetUriStr)
        val summary = buildMergedOverlayAnnotations(
            existing = baseAnnotations,
            extractedByCardId = extractedByCardId,
            mappings = mappings,
            targetPageAspects = targetInfo.pageMetrics.map { it.aspectRatio },
            fitMode = fitMode,
            idGenerator = ::nextUniqueId,
            imagePathMapper = { srcPath -> OverlayImageStore.duplicateImageFile(context, srcPath) }
        )
        if (persistToStore) {
            AnnotationStore.save(context, targetUriStr, summary.mergedDocument)
        }
        summary
    }

    /**
     * Ek sayfa olarak gömme: hedef PDF sayfalarının hemen arkasına eşleşen slayt kartlarını
     * kartın kendi en-boy oranında ve hedef PDF sayfasının genişliğine uyarlanmış boyutta gömer.
     */
    suspend fun exportPdfWithEmbeddedSlideCards(
        context: Context,
        targetInfo: PdfTargetInfo,
        existingAnnotations: DocumentAnnotations?,
        includeExistingPdfAnnotations: Boolean,
        notebookMeta: InfiniteNotebookMeta,
        notebookContent: InfiniteNotebookContent,
        mappings: List<SlideCardPageMapping>,
        layerOrder: List<ContentLayer>,
        includePaperTemplate: Boolean = true,
        includeReferenceImages: Boolean = false,
        appendOutOfBoundsToEnd: Boolean = false,
        existingPageMargins: DocumentPageMargins? = null,
        includePageMargins: Boolean = true,
        onProgress: (done: Int, total: Int) -> Unit
    ): ToolResult = withContext(Dispatchers.IO) {
        val cardById = notebookContent.slideCards.associateBy { it.id }
        val cardsAfterPage = HashMap<Int, MutableList<GhostSlideCard>>()
        val trailingCards = ArrayList<GhostSlideCard>()

        for (m in mappings) {
            if (!m.included) continue
            val card = cardById[m.cardId] ?: continue
            if (!m.isOutOfBounds) {
                cardsAfterPage.getOrPut(m.targetPageIndexZeroBased) { ArrayList() }.add(card)
            } else if (appendOutOfBoundsToEnd) {
                trailingCards.add(card)
            }
        }

        val embeddedCardCount = cardsAfterPage.values.sumOf { it.size } + trailingCards.size
        if (embeddedCardCount == 0) {
            throw IllegalStateException("Gömülecek geçerli slayt kartı bulunamadı.")
        }

        val loadedExisting = if (includeExistingPdfAnnotations) {
            existingAnnotations ?: AnnotationStore.load(context, targetInfo.uri.toString())
        } else {
            null
        }
        val activeMargins = if (includeExistingPdfAnnotations && includePageMargins) {
            (existingPageMargins ?: PageMarginStore.load(context, targetInfo.uri.toString()))
                .takeIf { it.hasAnyExpansion() }
        } else {
            null
        }

        val safeTitle = sanitizeFileName(
            "${targetInfo.title}_HayaletNotlu",
            defaultTimestampName("uPDF_HayaletNotlu")
        )
        val fileName = "$safeTitle.pdf"

        val pfd = openPdfFileDescriptor(context, targetInfo.uri)
        val outDoc = PdfDocument()
        val imgPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG or AndroidPaint.FILTER_BITMAP_FLAG)

        try {
            var writtenPageNum = 0
            var completedSteps = 0
            var lastPdfPageWidthPt = 595

            pfd.use { descriptor ->
                PdfRenderer(descriptor).use { renderer ->
                    val pdfTotal = renderer.pageCount
                    val totalSteps = (pdfTotal + embeddedCardCount).coerceAtLeast(1)

                    for (pageIdx in 0 until pdfTotal) {
                        coroutineContext.ensureActive()
                        onProgress(completedSteps, totalSteps)

                        var currentPageWidthPt = 595
                        val pageMargin = activeMargins?.effectiveMarginForPage(pageIdx) ?: PageMarginConfig.NONE
                        renderer.openPage(pageIdx).use { srcPage ->
                            val ptW = srcPage.width.coerceAtLeast(1)
                            val ptH = srcPage.height.coerceAtLeast(1)
                            val geom = PageMarginTransform.computeExportGeometry(
                                pdfWidthPt = ptW,
                                pdfHeightPt = ptH,
                                margin = pageMargin
                            )
                            currentPageWidthPt = geom.expPtW
                            lastPdfPageWidthPt = geom.expPtW

                            if (geom.hasExpansion) {
                                val pdfBmp = Bitmap.createBitmap(geom.pdfBmpW, geom.pdfBmpH, Bitmap.Config.ARGB_8888)
                                try {
                                    pdfBmp.eraseColor(AndroidColor.WHITE)
                                    srcPage.render(pdfBmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)

                                    val expBmp = Bitmap.createBitmap(geom.expBmpW, geom.expBmpH, Bitmap.Config.ARGB_8888)
                                    try {
                                        val expCanvas = AndroidCanvas(expBmp)
                                        drawAndroidMarginPaperPattern(expCanvas, geom, pageMargin)
                                        imgPaint.alpha = 255
                                        expCanvas.drawBitmap(
                                            pdfBmp,
                                            null,
                                            RectF(
                                                geom.pdfOriginX,
                                                geom.pdfOriginY,
                                                geom.pdfOriginX + geom.pdfBmpW.toFloat(),
                                                geom.pdfOriginY + geom.pdfBmpH.toFloat()
                                            ),
                                            imgPaint
                                        )
                                        drawAndroidMarginPdfBoundaryDivider(expCanvas, geom, pageMargin)

                                        if (loadedExisting != null) {
                                            expCanvas.save()
                                            expCanvas.translate(geom.pdfOriginX, geom.pdfOriginY)
                                            drawAndroidPageAnnotations(
                                                context = context,
                                                canvas = expCanvas,
                                                annotations = loadedExisting,
                                                pageIdx = pageIdx,
                                                pdfW = geom.pdfBmpW.toFloat(),
                                                pdfH = geom.pdfBmpH.toFloat(),
                                                layerOrder = layerOrder,
                                                includeStudyTapes = false,
                                                imgPaint = imgPaint
                                            )
                                            expCanvas.restore()
                                        }

                                        writtenPageNum++
                                        val pageInfo = PdfDocument.PageInfo.Builder(
                                            geom.expPtW,
                                            geom.expPtH,
                                            writtenPageNum
                                        ).create()
                                        val outPage = outDoc.startPage(pageInfo)
                                        val bgArgb = resolveMarginPalette(DarkMode.LIGHT, pageMargin.paperTone).bgArgb
                                        outPage.canvas.drawColor(bgArgb)
                                        imgPaint.alpha = 255
                                        outPage.canvas.drawBitmap(
                                            expBmp,
                                            null,
                                            RectF(0f, 0f, geom.expPtW.toFloat(), geom.expPtH.toFloat()),
                                            imgPaint
                                        )
                                        outDoc.finishPage(outPage)
                                    } finally {
                                        expBmp.recycle()
                                    }
                                } finally {
                                    pdfBmp.recycle()
                                }
                            } else {
                                val bmp = Bitmap.createBitmap(geom.pdfBmpW, geom.pdfBmpH, Bitmap.Config.ARGB_8888)
                                try {
                                    bmp.eraseColor(AndroidColor.WHITE)
                                    srcPage.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)

                                    if (loadedExisting != null) {
                                        val canvas = AndroidCanvas(bmp)
                                        drawAndroidPageAnnotations(
                                            context = context,
                                            canvas = canvas,
                                            annotations = loadedExisting,
                                            pageIdx = pageIdx,
                                            pdfW = geom.pdfBmpW.toFloat(),
                                            pdfH = geom.pdfBmpH.toFloat(),
                                            layerOrder = layerOrder,
                                            includeStudyTapes = false,
                                            imgPaint = imgPaint
                                        )
                                    }

                                    writtenPageNum++
                                    val pageInfo = PdfDocument.PageInfo.Builder(ptW, ptH, writtenPageNum).create()
                                    val outPage = outDoc.startPage(pageInfo)
                                    outPage.canvas.drawColor(AndroidColor.WHITE)
                                    imgPaint.alpha = 255
                                    outPage.canvas.drawBitmap(bmp, null, RectF(0f, 0f, ptW.toFloat(), ptH.toFloat()), imgPaint)
                                    outDoc.finishPage(outPage)
                                } finally {
                                    bmp.recycle()
                                }
                            }
                        }
                        completedSteps++

                        val attachedCards = cardsAfterPage[pageIdx].orEmpty()
                        for (card in attachedCards) {
                            coroutineContext.ensureActive()
                            onProgress(completedSteps, totalSteps)
                            writeEmbeddedSlideCardPage(
                                context = context,
                                outDoc = outDoc,
                                pageNumber = ++writtenPageNum,
                                targetWidthPt = currentPageWidthPt,
                                notebookMeta = notebookMeta,
                                notebookContent = notebookContent,
                                card = card,
                                layerOrder = layerOrder,
                                includePaperTemplate = includePaperTemplate,
                                includeReferenceImages = includeReferenceImages,
                                imgPaint = imgPaint
                            )
                            completedSteps++
                        }
                    }

                    for (card in trailingCards) {
                        coroutineContext.ensureActive()
                        onProgress(completedSteps, totalSteps)
                        writeEmbeddedSlideCardPage(
                            context = context,
                            outDoc = outDoc,
                            pageNumber = ++writtenPageNum,
                            targetWidthPt = lastPdfPageWidthPt,
                            notebookMeta = notebookMeta,
                            notebookContent = notebookContent,
                            card = card,
                            layerOrder = layerOrder,
                            includePaperTemplate = includePaperTemplate,
                            includeReferenceImages = includeReferenceImages,
                            imgPaint = imgPaint
                        )
                        completedSteps++
                    }

                    onProgress(totalSteps, totalSteps)
                }
            }

            val (outUri, pathLabel) = writeToDownloads(context, fileName, "application/pdf") { out ->
                outDoc.writeTo(out)
            }
            val annNote = if (includeExistingPdfAnnotations) "mevcut PDF notları dahil" else "yalnızca ham PDF sayfaları"
            ToolResult(
                uri = outUri,
                title = safeTitle,
                displayLocation = pathLabel,
                mimeType = "application/pdf",
                isPdf = true,
                summary = "$embeddedCardCount slayt kartı ilgili PDF sayfalarının arkasına ek sayfa olarak gömüldü ($writtenPageNum toplam sayfa, $annNote)."
            )
        } finally {
            outDoc.close()
        }
    }

    private fun writeEmbeddedSlideCardPage(
        context: Context,
        outDoc: PdfDocument,
        pageNumber: Int,
        targetWidthPt: Int,
        notebookMeta: InfiniteNotebookMeta,
        notebookContent: InfiniteNotebookContent,
        card: GhostSlideCard,
        layerOrder: List<ContentLayer>,
        includePaperTemplate: Boolean,
        includeReferenceImages: Boolean,
        imgPaint: AndroidPaint
    ) {
        val cardAspect = card.safeAspectRatio
        val ptW = targetWidthPt.coerceIn(240, 2000)
        val ptH = (ptW.toFloat() / cardAspect).roundToInt().coerceIn(200, 2400)
        val renderW = (max(ptW, ptH) * 2).coerceIn(1080, 1920)
        val bmpW = if (ptW >= ptH) renderW else (renderW * cardAspect).roundToInt().coerceIn(720, 1920)

        val bmp = GhostSlidePdfExporter.renderSlideCardBitmap(
            context = context,
            meta = notebookMeta,
            content = notebookContent,
            card = card,
            layerOrder = layerOrder,
            widthPx = bmpW,
            includeReferenceImage = includeReferenceImages,
            includePaperTemplate = includePaperTemplate
        )
        try {
            val pageInfo = PdfDocument.PageInfo.Builder(ptW, ptH, pageNumber).create()
            val outPage = outDoc.startPage(pageInfo)
            outPage.canvas.drawColor(notebookMeta.paperTheme.bgArgb)
            imgPaint.alpha = 255
            outPage.canvas.drawBitmap(bmp, null, RectF(0f, 0f, ptW.toFloat(), ptH.toFloat()), imgPaint)
            outDoc.finishPage(outPage)
        } finally {
            bmp.recycle()
        }
    }

    internal fun extractAllWithContext(
        context: Context,
        content: InfiniteNotebookContent
    ): List<ExtractedSlideAnnotations> =
        GhostSlideProjection.extractAllSorted(content = content, clampPoints = false) { note ->
            measureAndroidTextNoteHeightPx(context, note, REF_MEASURE_WIDTH_PX) / REF_MEASURE_WIDTH_PX
        }
}

// =========================================================================
// 3. Hedef PDF ve Kaynak Defter Seçim Diyalogları
// =========================================================================

@Composable
internal fun TargetPdfPickerDialog(
    recentPdfs: List<RecentPdf>,
    onPickFromDevice: () -> Unit,
    onSelectRecent: (RecentPdf) -> Unit,
    onDismiss: () -> Unit
) {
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
                .heightIn(max = 680.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Hedef PDF Seç",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                        Text(
                            text = "Slayt kartlarının eşleştirileceği gerçek ders PDF'ini seç",
                            fontSize = 12.sp,
                            color = Color(0xFF9E9EA8)
                        )
                    }
                    TextButton(onClick = onDismiss) { Text("Kapat") }
                }

                Button(
                    onClick = onPickFromDevice,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(46.dp)
                ) {
                    Text("📂 Cihazdan PDF Dosyası Seç", fontWeight = FontWeight.SemiBold)
                }

                if (recentPdfs.isNotEmpty()) {
                    Text(
                        text = "Son Açılan PDF'ler",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(0xFFB4B4BE)
                    )
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                            .heightIn(max = 360.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(recentPdfs, key = { it.uriString }) { pdf ->
                            Surface(
                                color = Color(0xFF232530),
                                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f)),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable { onSelectRecent(pdf) }
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 11.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                        Text(
                                            text = pdf.title,
                                            color = Color.White,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        val metaText = if (pdf.pageCount > 0) {
                                            "${pdf.pageCount} sayfa"
                                        } else {
                                            "Sayfa sayısı açılınca okunur"
                                        }
                                        Text(
                                            text = metaText,
                                            color = Color(0xFF9E9EA8),
                                            fontSize = 11.sp
                                        )
                                    }
                                    Text(
                                        text = "Seç →",
                                        color = Color(0xFF80D8FF),
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        }
                    }
                } else {
                    Text(
                        text = "Henüz son açılan PDF kaydı yok. Yukarıdan cihazındaki bir PDF'i seçebilirsin.",
                        color = Color(0xFF9E9EA8),
                        fontSize = 12.sp
                    )
                }
            }
        }
    }
}

@Composable
internal fun SourceNotebookPickerDialog(
    onSelectNotebook: (InfiniteNotebookMeta, InfiniteNotebookContent) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var isLoading by remember { mutableStateOf(true) }
    var candidates by remember { mutableStateOf<List<NotebookSlideCandidate>>(emptyList()) }
    var loadingNotebookId by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        isLoading = true
        candidates = GhostSlidePdfTransferEngine.loadNotebookSlideCandidates(context)
        isLoading = false
    }

    Dialog(
        onDismissRequest = { if (loadingNotebookId == null) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            color = Color(0xFF1A1B22),
            shape = RoundedCornerShape(22.dp),
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .widthIn(max = 520.dp)
                .heightIn(max = 680.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Sonsuz Defterden Slayt Notu Aktar",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                        Text(
                            text = "Slayt kartı içeren bir Sonsuz Not Defteri seç",
                            fontSize = 12.sp,
                            color = Color(0xFF9E9EA8)
                        )
                    }
                    TextButton(enabled = loadingNotebookId == null, onClick = onDismiss) { Text("Kapat") }
                }

                when {
                    isLoading -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(160.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                                Text("Not defterleri taranıyor...", color = Color(0xFFB4B4BE), fontSize = 13.sp)
                            }
                        }
                    }

                    candidates.isEmpty() -> {
                        Text(
                            text = "Henüz oluşturulmuş bir Sonsuz Not Defteri bulunmuyor.",
                            color = Color(0xFFB4B4BE),
                            fontSize = 13.sp
                        )
                    }

                    else -> {
                        val withCards = candidates.filter { it.slideCardCount > 0 }
                        val withoutCards = candidates.filter { it.slideCardCount == 0 }

                        if (withCards.isEmpty()) {
                            Surface(
                                color = Color(0x33FFB300),
                                border = BorderStroke(1.dp, Color(0x66FFB300)),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Text(
                                    text = "Hiçbir defterde henüz Hayalet Slayt Kartı yok. Sonsuz Not Defteri içinde '+Slayt' ile kart oluşturduktan sonra buradan aktarabilirsin.",
                                    color = Color(0xFFFFE082),
                                    fontSize = 12.sp,
                                    modifier = Modifier.padding(12.dp)
                                )
                            }
                        }

                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f, fill = false)
                                .heightIn(max = 420.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(withCards + withoutCards, key = { it.meta.id }) { item ->
                                val selectable = item.slideCardCount > 0 && loadingNotebookId == null
                                val isBusy = loadingNotebookId == item.meta.id
                                Surface(
                                    color = if (item.slideCardCount > 0) Color(0xFF232530) else Color(0xFF1F2028),
                                    border = BorderStroke(
                                        1.dp,
                                        if (item.slideCardCount > 0) Color(0xFF40C4FF).copy(alpha = 0.28f)
                                        else Color.White.copy(alpha = 0.05f)
                                    ),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .clickable(enabled = selectable) {
                                            loadingNotebookId = item.meta.id
                                            scope.launch {
                                                val content = InfiniteNotebookStore.loadContent(context, item.meta.id)
                                                loadingNotebookId = null
                                                onSelectNotebook(item.meta, content)
                                            }
                                        }
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 14.dp, vertical = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                            Text(
                                                text = item.meta.title,
                                                color = if (item.slideCardCount > 0) Color.White else Color(0xFF8C8C96),
                                                fontSize = 14.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            val subtitle = if (item.slideCardCount > 0) {
                                                "${item.slideCardCount} slayt kartı • ${item.totalNoteCount} öğe"
                                            } else {
                                                "Slayt kartı yok"
                                            }
                                            Text(
                                                text = subtitle,
                                                color = if (item.slideCardCount > 0) Color(0xFF80D8FF) else Color(0xFF70707A),
                                                fontSize = 11.sp
                                            )
                                        }
                                        if (isBusy) {
                                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                        } else if (item.slideCardCount > 0) {
                                            Text(
                                                text = "Eşleştir →",
                                                color = Color(0xFF80D8FF),
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

// =========================================================================
// 4. Slayt Kartı ↔ Gerçek PDF Eşleştirme ve Aktarım Diyaloğu
// =========================================================================

private sealed class TransferOutcome {
    data class OverlayCompleted(
        val summary: LayerTransferSummary,
        val appliedToOpenReader: Boolean
    ) : TransferOutcome()

    data class EmbeddedPdfCompleted(val result: ToolResult) : TransferOutcome()
}

@Composable
internal fun GhostSlidePdfMatchDialog(
    notebookMeta: InfiniteNotebookMeta,
    notebookContent: InfiniteNotebookContent,
    targetPdfUri: Uri,
    targetPdfTitle: String,
    layerOrder: List<ContentLayer>,
    livePdfAnnotationState: PdfAnnotationState? = null,
    onDismiss: () -> Unit,
    onOpenPdfAtPage: ((Uri, String, Int) -> Unit)? = null,
    onOpenExportedPdf: ((Uri, String) -> Unit)? = null,
    onJumpOpenReaderToPage: ((Int) -> Unit)? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var targetInfo by remember(targetPdfUri) { mutableStateOf<PdfTargetInfo?>(null) }
    var inspectError by remember(targetPdfUri) { mutableStateOf<String?>(null) }
    var isInspecting by remember(targetPdfUri) { mutableStateOf(true) }

    val extractedCards = remember(notebookMeta.id, notebookContent) {
        GhostSlidePdfTransferEngine.extractAllWithContext(context, notebookContent)
    }
    val extractedByCardId = remember(extractedCards) {
        extractedCards.associateBy { it.card.id }
    }
    val hasAnyReferenceImage = remember(notebookContent.slideCards) {
        notebookContent.slideCards.any { !it.referenceImagePath.isNullOrBlank() }
    }

    var transferMode by remember { mutableStateOf(SlidePdfTransferMode.OVERLAY_LAYER) }
    var aspectFitMode by remember { mutableStateOf(SlideAspectFitMode.PRESERVE_ASPECT_CENTER) }
    var globalOffset by remember { mutableIntStateOf(0) }
    var manualOverrides by remember { mutableStateOf<Map<Long, Int>>(emptyMap()) }
    var excludedCardIds by remember { mutableStateOf<Set<Long>>(emptySet()) }

    var includeExistingPdfAnnotations by remember { mutableStateOf(true) }
    var includePaperTemplate by remember { mutableStateOf(true) }
    var includeReferenceImages by remember { mutableStateOf(false) }
    var appendOutOfBoundsToEnd by remember { mutableStateOf(false) }

    var isTransferring by remember { mutableStateOf(false) }
    var progressRatio by remember { mutableFloatStateOf(0f) }
    var transferError by remember { mutableStateOf<String?>(null) }
    var outcome by remember { mutableStateOf<TransferOutcome?>(null) }

    LaunchedEffect(targetPdfUri) {
        isInspecting = true
        inspectError = null
        runCatching {
            GhostSlidePdfTransferEngine.inspectTargetPdf(context, targetPdfUri, targetPdfTitle)
        }.onSuccess { info ->
            targetInfo = info
            isInspecting = false
        }.onFailure { err ->
            inspectError = err.localizedMessage ?: "Hedef PDF okunamadı."
            isInspecting = false
        }
    }

    val pdfPageCount = targetInfo?.pageCount ?: 0
    val mappingSummary = remember(extractedCards, pdfPageCount, globalOffset, manualOverrides, excludedCardIds) {
        GhostSlidePdfTransferEngine.buildMappingSummary(
            extractedCards = extractedCards,
            pdfPageCount = pdfPageCount,
            globalOffset = globalOffset,
            manualOverrides = manualOverrides,
            excludedCardIds = excludedCardIds
        )
    }

    val hasNotableAspectDiff = remember(targetInfo, mappingSummary) {
        val info = targetInfo ?: return@remember false
        mappingSummary.mappings.any { m ->
            if (!m.included || m.isOutOfBounds) false
            else {
                val targetAsp = info.aspectRatioAt(m.targetPageIndexZeroBased)
                abs(m.cardAspectRatio - targetAsp) / targetAsp > 0.08f
            }
        }
    }

    val canExecute = remember(transferMode, mappingSummary, appendOutOfBoundsToEnd, targetInfo, isTransferring) {
        if (targetInfo == null || isTransferring) return@remember false
        when (transferMode) {
            SlidePdfTransferMode.OVERLAY_LAYER -> mappingSummary.validIncludedCount > 0
            SlidePdfTransferMode.EMBED_AFTER_PAGE -> {
                mappingSummary.validIncludedCount > 0 ||
                        (appendOutOfBoundsToEnd && mappingSummary.outOfBoundsIncludedCount > 0)
            }
        }
    }

    Dialog(
        onDismissRequest = { if (!isTransferring) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            color = Color(0xFF1A1B22),
            shape = RoundedCornerShape(22.dp),
            modifier = Modifier
                .fillMaxWidth(0.95f)
                .widthIn(max = 620.dp)
                .heightIn(max = 820.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Başlık
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(
                            text = "Slayt Notlarını PDF ile Eşleştir",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val info = targetInfo
                        val sub = buildString {
                            append(notebookMeta.title)
                            append(" → ")
                            append(info?.title ?: targetPdfTitle)
                            if (info != null) {
                                append(" (${info.pageCount} sayfa)")
                            }
                        }
                        Text(
                            text = sub,
                            fontSize = 12.sp,
                            color = Color(0xFF9E9EA8),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    TextButton(enabled = !isTransferring, onClick = onDismiss) { Text("Kapat") }
                }

                when {
                    isInspecting -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(180.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.5.dp)
                                Text("Hedef PDF inceleniyor...", color = Color(0xFFB4B4BE), fontSize = 13.sp)
                            }
                        }
                    }

                    inspectError != null -> {
                        Surface(
                            color = Color(0x33D32F2F),
                            border = BorderStroke(1.dp, Color(0x88EF5350)),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text(
                                text = inspectError ?: "Hedef PDF okunamadı.",
                                color = Color(0xFFFFCDD2),
                                fontSize = 13.sp,
                                modifier = Modifier.padding(14.dp)
                            )
                        }
                    }

                    outcome != null -> {
                        when (val done = outcome) {
                            is TransferOutcome.OverlayCompleted -> {
                                val s = done.summary
                                Surface(
                                    color = Color(0x262E7D32),
                                    border = BorderStroke(1.dp, Color(0x8066BB6A)),
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(
                                        modifier = Modifier.padding(14.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = "Aktarım tamamlandı",
                                            color = Color(0xFF7CE2A6),
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 15.sp
                                        )
                                        Text(
                                            text = "${s.transferredCardCount} slayt kartı, ${s.targetPageCount} PDF sayfasına mevcut notları ezmeden katman olarak eklendi.",
                                            color = Color.White,
                                            fontSize = 13.sp
                                        )
                                        Text(
                                            text = "Eklenen öğeler: ${s.addedStrokeCount} çizim • ${s.addedTextCount} metin • ${s.addedImageCount} görsel",
                                            color = Color(0xFFB4B4BE),
                                            fontSize = 12.sp
                                        )
                                        if (done.appliedToOpenReader) {
                                            Text(
                                                text = "İstersen çizim araç çubuğundaki Geri Al (↶) ile tüm aktarımı tek adımda geri alabilirsin.",
                                                color = Color(0xFF80D8FF),
                                                fontSize = 12.sp
                                            )
                                        }
                                    }
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.End,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    if (done.appliedToOpenReader && onJumpOpenReaderToPage != null) {
                                        OutlinedButton(
                                            onClick = {
                                                onJumpOpenReaderToPage(s.firstTargetPageIndex)
                                                onDismiss()
                                            }
                                        ) {
                                            Text("Sayfa ${s.firstTargetPageIndex + 1}'e Git")
                                        }
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Button(onClick = onDismiss) { Text("Tamam") }
                                    } else if (onOpenPdfAtPage != null) {
                                        TextButton(onClick = onDismiss) { Text("Kapat") }
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Button(
                                            onClick = {
                                                onOpenPdfAtPage(
                                                    targetPdfUri,
                                                    targetInfo?.title ?: targetPdfTitle,
                                                    s.firstTargetPageIndex
                                                )
                                            }
                                        ) {
                                            Text("Hedef PDF'i Aç (S.${s.firstTargetPageIndex + 1})")
                                        }
                                    } else {
                                        Button(onClick = onDismiss) { Text("Tamam") }
                                    }
                                }
                            }

                            is TransferOutcome.EmbeddedPdfCompleted -> {
                                val res = done.result
                                Surface(
                                    color = Color(0x262E7D32),
                                    border = BorderStroke(1.dp, Color(0x8066BB6A)),
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(
                                        modifier = Modifier.padding(14.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = "Ek Sayfalı PDF oluşturuldu",
                                            color = Color(0xFF7CE2A6),
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 15.sp
                                        )
                                        Text(text = res.summary, color = Color.White, fontSize = 13.sp)
                                        Text(
                                            text = "Konum: ${res.displayLocation}",
                                            color = Color(0xFFB4B4BE),
                                            fontSize = 12.sp
                                        )
                                    }
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.End,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    if (res.uri != null && res.uri.scheme == "content") {
                                        TextButton(
                                            onClick = {
                                                runCatching {
                                                    val intent = Intent(Intent.ACTION_SEND).apply {
                                                        type = res.mimeType
                                                        putExtra(Intent.EXTRA_STREAM, res.uri)
                                                        putExtra(Intent.EXTRA_SUBJECT, res.title)
                                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                                    }
                                                    context.startActivity(Intent.createChooser(intent, "PDF Paylaş"))
                                                }
                                            }
                                        ) { Text("Paylaş") }
                                    }
                                    if (res.uri != null && onOpenExportedPdf != null) {
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Button(onClick = { onOpenExportedPdf(res.uri, res.title) }) {
                                            Text("Hemen Aç")
                                        }
                                    } else {
                                        Button(onClick = onDismiss) { Text("Tamam") }
                                    }
                                }
                            }

                            null -> Unit
                        }
                    }

                    else -> {
                        val info = targetInfo!!
                        // Üst ayarlar + eşleştirme listesi
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f, fill = false),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            // 1. Aktarım Modu
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                SlidePdfTransferMode.entries.forEach { mode ->
                                    FilterChip(
                                        selected = transferMode == mode,
                                        enabled = !isTransferring,
                                        onClick = { transferMode = mode },
                                        label = {
                                            Text(
                                                text = mode.label,
                                                fontSize = 12.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                            Text(
                                text = transferMode.description,
                                color = Color(0xFFB4B4BE),
                                fontSize = 12.sp
                            )

                            // 2. Toplu Kaydırma (Offset ±N)
                            Surface(
                                color = Color(0xFF232530),
                                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f)),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f).padding(end = 6.dp)) {
                                        Text(
                                            text = "Toplu Kaydırma (Offset)",
                                            color = Color.White,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        Text(
                                            text = "Kapak/giriş sayfaları için tüm kartları kaydır",
                                            color = Color(0xFF9E9EA8),
                                            fontSize = 10.sp
                                        )
                                    }
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        OffsetStepButton("-5", enabled = !isTransferring) { globalOffset -= 5 }
                                        OffsetStepButton("-1", enabled = !isTransferring) { globalOffset -= 1 }
                                        Surface(
                                            color = if (globalOffset == 0) Color.White.copy(alpha = 0.08f) else Color(0xFF1565C0),
                                            shape = RoundedCornerShape(8.dp),
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(8.dp))
                                                .clickable(enabled = !isTransferring && globalOffset != 0) {
                                                    globalOffset = 0
                                                }
                                        ) {
                                            val label = if (globalOffset > 0) "+$globalOffset" else "$globalOffset"
                                            Text(
                                                text = label,
                                                color = Color.White,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                            )
                                        }
                                        OffsetStepButton("+1", enabled = !isTransferring) { globalOffset += 1 }
                                        OffsetStepButton("+5", enabled = !isTransferring) { globalOffset += 5 }
                                    }
                                }
                            }

                            // 3. Moda Özel Seçenekler
                            if (transferMode == SlidePdfTransferMode.OVERLAY_LAYER) {
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        SlideAspectFitMode.entries.forEach { mode ->
                                            FilterChip(
                                                selected = aspectFitMode == mode,
                                                enabled = !isTransferring,
                                                onClick = { aspectFitMode = mode },
                                                label = {
                                                    Text(
                                                        text = mode.label,
                                                        fontSize = 11.sp,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                },
                                                modifier = Modifier.weight(1f)
                                            )
                                        }
                                    }
                                    if (hasNotableAspectDiff) {
                                        Text(
                                            text = "Bazı slayt kartları ile hedef PDF sayfalarının en-boy oranı farklı. ${aspectFitMode.description}",
                                            color = Color(0xFF80D8FF),
                                            fontSize = 11.sp
                                        )
                                    }
                                }
                            } else {
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    CompactCheckRow(
                                        checked = includeExistingPdfAnnotations,
                                        enabled = !isTransferring,
                                        label = "Hedef PDF'in mevcut notlarını (kalem/metin/görsel) dahil et",
                                        onToggle = { includeExistingPdfAnnotations = it }
                                    )
                                    CompactCheckRow(
                                        checked = includePaperTemplate,
                                        enabled = !isTransferring,
                                        label = "Slayt kartlarına kağıt şablonunu uygula",
                                        onToggle = { includePaperTemplate = it }
                                    )
                                    if (hasAnyReferenceImage) {
                                        CompactCheckRow(
                                            checked = includeReferenceImages,
                                            enabled = !isTransferring,
                                            label = "Kartlardaki referans görselleri dahil et",
                                            onToggle = { includeReferenceImages = it }
                                        )
                                    }
                                    if (mappingSummary.outOfBoundsIncludedCount > 0) {
                                        CompactCheckRow(
                                            checked = appendOutOfBoundsToEnd,
                                            enabled = !isTransferring,
                                            label = "Sayfa sınırını aşan ${mappingSummary.outOfBoundsIncludedCount} kartı PDF sonuna ekle",
                                            onToggle = { appendOutOfBoundsToEnd = it }
                                        )
                                    }
                                }
                            }

                            // 4. Uyarı Şeritleri (Sınır aşımı + Çoklu eşleşme)
                            if (mappingSummary.outOfBoundsIncludedCount > 0) {
                                Surface(
                                    color = Color(0x33D32F2F),
                                    border = BorderStroke(1.dp, Color(0x99EF5350)),
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    val msg = if (transferMode == SlidePdfTransferMode.OVERLAY_LAYER) {
                                        "⚠ ${mappingSummary.outOfBoundsIncludedCount} kart hedef PDF sayfa sınırını (1–${info.pageCount}) aşıyor ve aktarılamayacak. Offset'i ayarlayabilir veya tekil hedef sayfayı düzenleyebilirsin."
                                    } else {
                                        "⚠ ${mappingSummary.outOfBoundsIncludedCount} kart hedef PDF sayfa sınırını (1–${info.pageCount}) aşıyor. Hedef sayfayı düzenleyebilir ya da yukarıdan 'PDF sonuna ekle' seçeneğini açabilirsin."
                                    }
                                    Text(
                                        text = msg,
                                        color = Color(0xFFFFCDD2),
                                        fontSize = 11.sp,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                                    )
                                }
                            }

                            if (mappingSummary.duplicateTargetPages.isNotEmpty()) {
                                val dupPagesText = mappingSummary.duplicateTargetPages.sorted().joinToString(", ") { "S.$it" }
                                Surface(
                                    color = Color(0x33FF9800),
                                    border = BorderStroke(1.dp, Color(0x99FFB74D)),
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    val msg = if (transferMode == SlidePdfTransferMode.OVERLAY_LAYER) {
                                        "⚠ Çoklu eşleşme ($dupPagesText): Aynı hedef sayfaya düşen kartların notları üst üste birleştirilecek. İstersen hedef sayfayı değiştir veya Ek Sayfa moduna geç."
                                    } else {
                                        "ℹ Aynı hedef sayfaya eşleşen kartlar ($dupPagesText) ilgili PDF sayfasının arkasına sırayla ayrı ek sayfalar olarak gömülecek."
                                    }
                                    Text(
                                        text = msg,
                                        color = Color(0xFFFFE0B2),
                                        fontSize = 11.sp,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                                    )
                                }
                            }

                            // 5. Kart → Sayfa Eşleştirme Listesi
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Kart Eşleşmeleri (${mappingSummary.validIncludedCount}/${mappingSummary.mappings.size} geçerli)",
                                    color = Color(0xFFDADAE4),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                if (manualOverrides.isNotEmpty()) {
                                    Text(
                                        text = "Özel düzenlemeleri sıfırla",
                                        color = Color(0xFF80D8FF),
                                        fontSize = 11.sp,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(6.dp))
                                            .clickable(enabled = !isTransferring) { manualOverrides = emptyMap() }
                                            .padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            }

                            LazyColumn(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f, fill = false)
                                    .heightIn(min = 120.dp, max = 310.dp),
                                verticalArrangement = Arrangement.spacedBy(7.dp)
                            ) {
                                items(mappingSummary.mappings, key = { it.cardId }) { row ->
                                    SlideMappingRowItem(
                                        mapping = row,
                                        pdfPageCount = info.pageCount,
                                        transferMode = transferMode,
                                        enabled = !isTransferring,
                                        onToggleIncluded = { inc ->
                                            excludedCardIds = if (inc) excludedCardIds - row.cardId
                                            else excludedCardIds + row.cardId
                                        },
                                        onSetTargetPage = { newPage ->
                                            manualOverrides = manualOverrides + (row.cardId to newPage)
                                        },
                                        onResetOverride = {
                                            manualOverrides = manualOverrides - row.cardId
                                        }
                                    )
                                }
                            }
                        }

                        if (transferError != null) {
                            Text(
                                text = transferError!!,
                                color = MaterialTheme.colorScheme.error,
                                fontSize = 12.sp
                            )
                        }

                        if (isTransferring) {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                LinearProgressIndicator(
                                    progress = { progressRatio },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(6.dp)
                                        .clip(RoundedCornerShape(3.dp))
                                )
                                Text(
                                    text = if (transferMode == SlidePdfTransferMode.OVERLAY_LAYER) {
                                        "Notlar hedef PDF katmanına aktarılıyor..."
                                    } else {
                                        "Sayfalar ve slayt kartları PDF'e gömülüyor..."
                                    },
                                    color = Color(0xFFB4B4BE),
                                    fontSize = 11.sp
                                )
                            }
                        }

                        // Alt aksiyon satırı
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TextButton(enabled = !isTransferring, onClick = onDismiss) { Text("İptal") }
                            Spacer(modifier = Modifier.width(8.dp))
                            Button(
                                enabled = canExecute,
                                onClick = {
                                    transferError = null
                                    isTransferring = true
                                    progressRatio = 0.08f
                                    scope.launch {
                                        runCatching {
                                            if (transferMode == SlidePdfTransferMode.OVERLAY_LAYER) {
                                                val liveState = livePdfAnnotationState
                                                val summary = GhostSlidePdfTransferEngine.executeOverlayLayerTransfer(
                                                    context = context,
                                                    targetInfo = info,
                                                    existingAnnotations = liveState?.snapshot(),
                                                    extractedByCardId = extractedByCardId,
                                                    mappings = mappingSummary.mappings,
                                                    fitMode = aspectFitMode,
                                                    persistToStore = liveState == null
                                                )
                                                if (liveState != null) {
                                                    liveState.mergeImportedAnnotations(summary.importedDelta)
                                                }
                                                TransferOutcome.OverlayCompleted(
                                                    summary = summary,
                                                    appliedToOpenReader = liveState != null
                                                )
                                            } else {
                                                val result = GhostSlidePdfTransferEngine.exportPdfWithEmbeddedSlideCards(
                                                    context = context,
                                                    targetInfo = info,
                                                    existingAnnotations = livePdfAnnotationState?.snapshot(),
                                                    includeExistingPdfAnnotations = includeExistingPdfAnnotations,
                                                    notebookMeta = notebookMeta,
                                                    notebookContent = notebookContent,
                                                    mappings = mappingSummary.mappings,
                                                    layerOrder = layerOrder,
                                                    includePaperTemplate = includePaperTemplate,
                                                    includeReferenceImages = includeReferenceImages,
                                                    appendOutOfBoundsToEnd = appendOutOfBoundsToEnd
                                                ) { done, total ->
                                                    progressRatio = if (total > 0) done.toFloat() / total else 0f
                                                }
                                                TransferOutcome.EmbeddedPdfCompleted(result)
                                            }
                                        }.onSuccess { done ->
                                            isTransferring = false
                                            progressRatio = 1f
                                            outcome = done
                                        }.onFailure { err ->
                                            isTransferring = false
                                            transferError = err.localizedMessage ?: "Aktarım sırasında hata oluştu."
                                        }
                                    }
                                },
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Text(
                                    text = if (transferMode == SlidePdfTransferMode.OVERLAY_LAYER) {
                                        "Katman Olarak Aktar (${mappingSummary.validIncludedCount})"
                                    } else {
                                        val count = mappingSummary.validIncludedCount +
                                                if (appendOutOfBoundsToEnd) mappingSummary.outOfBoundsIncludedCount else 0
                                        "Ek Sayfalı PDF Oluştur ($count)"
                                    },
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun OffsetStepButton(
    label: String,
    enabled: Boolean,
    onClick: () -> Unit
) {
    Surface(
        color = Color.White.copy(alpha = if (enabled) 0.10f else 0.04f),
        shape = RoundedCornerShape(8.dp),
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(enabled = enabled, onClick = onClick)
    ) {
        Text(
            text = label,
            color = Color.White.copy(alpha = if (enabled) 1f else 0.4f),
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
        )
    }
}

@Composable
private fun CompactCheckRow(
    checked: Boolean,
    enabled: Boolean,
    label: String,
    onToggle: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled) { onToggle(!checked) }
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Checkbox(
            checked = checked,
            enabled = enabled,
            onCheckedChange = onToggle,
            modifier = Modifier.size(32.dp)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = label,
            color = Color(0xFFDADAE4),
            fontSize = 12.sp
        )
    }
}

@Composable
private fun SlideMappingRowItem(
    mapping: SlideCardPageMapping,
    pdfPageCount: Int,
    transferMode: SlidePdfTransferMode,
    enabled: Boolean,
    onToggleIncluded: (Boolean) -> Unit,
    onSetTargetPage: (Int) -> Unit,
    onResetOverride: () -> Unit
) {
    var editingTargetDialog by remember { mutableStateOf(false) }

    val borderColor = when {
        !mapping.included -> Color.White.copy(alpha = 0.05f)
        mapping.isOutOfBounds -> Color(0xCCEF5350)
        mapping.hasDuplicateTarget && transferMode == SlidePdfTransferMode.OVERLAY_LAYER -> Color(0xCCFFB74D)
        else -> Color.White.copy(alpha = 0.10f)
    }

    Surface(
        color = if (mapping.included) Color(0xFF232530) else Color(0xFF1D1E26),
        border = BorderStroke(1.dp, borderColor),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Checkbox(
                    checked = mapping.included,
                    enabled = enabled,
                    onCheckedChange = onToggleIncluded,
                    modifier = Modifier.size(30.dp)
                )

                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "Slayt #${mapping.slideNumber}",
                            color = if (mapping.included) Color.White else Color(0xFF8C8C96),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                        if (mapping.label.isNotBlank()) {
                            Text(
                                text = "• ${mapping.label}",
                                color = Color(0xFFB4B4BE),
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    val noteSummary = if (mapping.totalNotesCount > 0) {
                        buildList {
                            if (mapping.strokeCount > 0) add("${mapping.strokeCount} çizim")
                            if (mapping.textCount > 0) add("${mapping.textCount} metin")
                            if (mapping.imageCount > 0) add("${mapping.imageCount} görsel")
                        }.joinToString(" · ")
                    } else {
                        "Boş kart"
                    }
                    Text(
                        text = noteSummary,
                        color = Color(0xFF8E909C),
                        fontSize = 11.sp
                    )
                }

                // Hedef PDF sayfası seçici
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    OffsetStepButton("-", enabled = enabled && mapping.included) {
                        onSetTargetPage((mapping.targetPageOneBased - 1).coerceAtLeast(1))
                    }
                    Surface(
                        color = when {
                            !mapping.included -> Color.White.copy(alpha = 0.05f)
                            mapping.isOutOfBounds -> Color(0x66D32F2F)
                            mapping.hasDuplicateTarget && transferMode == SlidePdfTransferMode.OVERLAY_LAYER -> Color(0x55FF9800)
                            else -> Color(0xFF2D3346)
                        },
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(enabled = enabled && mapping.included) { editingTargetDialog = true }
                    ) {
                        Text(
                            text = "S.${mapping.targetPageOneBased}",
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp)
                        )
                    }
                    OffsetStepButton("+", enabled = enabled && mapping.included) {
                        onSetTargetPage((mapping.targetPageOneBased + 1).coerceAtMost(max(pdfPageCount, 1)))
                    }
                }
            }

            // Rozetler (sınır aşımı, çoklu eşleşme, manuel override)
            if (mapping.included && (mapping.isOutOfBounds || mapping.hasDuplicateTarget || mapping.hasManualOverride)) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 36.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (mapping.isOutOfBounds) {
                        Text(
                            text = "Sınır dışı (PDF: 1–$pdfPageCount)",
                            color = Color(0xFFFF8A80),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(5.dp))
                                .background(Color(0x33D32F2F))
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                    if (mapping.hasDuplicateTarget) {
                        val badgeLabel = if (transferMode == SlidePdfTransferMode.OVERLAY_LAYER) {
                            "⚠ Aynı sayfada çoklu kart (üst üste birleşir)"
                        } else {
                            "Sırayla ek sayfa"
                        }
                        Text(
                            text = badgeLabel,
                            color = if (transferMode == SlidePdfTransferMode.OVERLAY_LAYER) Color(0xFFFFCC80) else Color(0xFF80D8FF),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(5.dp))
                                .background(
                                    if (transferMode == SlidePdfTransferMode.OVERLAY_LAYER) Color(0x33FF9800)
                                    else Color(0x2240C4FF)
                                )
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                    if (mapping.hasManualOverride) {
                        Text(
                            text = "Özel ↺",
                            color = Color(0xFF80D8FF),
                            fontSize = 10.sp,
                            modifier = Modifier
                                .clip(RoundedCornerShape(5.dp))
                                .background(Color(0x2240C4FF))
                                .clickable(enabled = enabled) { onResetOverride() }
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
            }
        }
    }

    if (editingTargetDialog) {
        var pageInput by remember(mapping.targetPageOneBased) {
            mutableStateOf(mapping.targetPageOneBased.coerceAtLeast(1).toString())
        }
        val parsed = pageInput.toIntOrNull()
        val isValid = parsed != null && parsed in 1..max(pdfPageCount, 1)
        AlertDialog(
            onDismissRequest = { editingTargetDialog = false },
            containerColor = Color(0xFF1C1D24),
            titleContentColor = Color.White,
            title = { Text("Slayt #${mapping.slideNumber} → Hedef Sayfa") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Bu slayt kartının eşleşeceği hedef PDF sayfa numarasını gir (1–$pdfPageCount).",
                        color = Color(0xFFB4B4BE),
                        fontSize = 12.sp
                    )
                    OutlinedTextField(
                        value = pageInput,
                        onValueChange = { raw -> pageInput = raw.filter { it.isDigit() }.take(5) },
                        singleLine = true,
                        isError = !isValid,
                        label = { Text("Hedef Sayfa (1–$pdfPageCount)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    enabled = isValid,
                    onClick = {
                        parsed?.let { onSetTargetPage(it) }
                        editingTargetDialog = false
                    }
                ) { Text("Uygula") }
            },
            dismissButton = {
                TextButton(onClick = { editingTargetDialog = false }) { Text("İptal") }
            }
        )
    }
}
