package com.example.tippdf

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Paint as AndroidPaint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.util.LruCache
import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.isTertiaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

private val NOTEBOOK_HANDLE_PAD_DP = 48.dp
private val NOTEBOOK_KNOB_GAP_DP = 24.dp
private const val MIN_NOTEBOOK_SCALE = 0.55f
private const val MAX_NOTEBOOK_SCALE = 5f

// =========================================================================
// 1. Sonsuz Not Defteri Veri Modeli ve Kalıcı Depolama
// =========================================================================

data class InfiniteNotebookMeta(
    val id: String,
    val title: String,
    val template: NotebookTemplate,
    val paperTheme: NotebookPaperTheme,
    val updatedMs: Long
)

data class InfiniteNotebookContent(
    val strokes: List<InkStroke> = emptyList(),
    val textNotes: List<TextNoteItem> = emptyList(),
    val imageNotes: List<ImageNoteItem> = emptyList(),
    val slideCards: List<GhostSlideCard> = emptyList()
)

object InfiniteNotebookStore {
    private fun rootDir(context: Context): File =
        File(context.filesDir, "infinite_notebooks").apply { mkdirs() }

    private fun indexFile(context: Context): File = File(rootDir(context), "index.json")
    private fun dataFile(context: Context, id: String): File = File(rootDir(context), "nb_$id.json")

    fun loadList(context: Context): List<InfiniteNotebookMeta> {
        val f = indexFile(context)
        if (!f.exists() || f.length() == 0L) return emptyList()
        return runCatching {
            val arr = JSONArray(f.readText(Charsets.UTF_8))
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    add(
                        InfiniteNotebookMeta(
                            id = o.getString("id"),
                            title = o.optString("title", "Not Defteri"),
                            template = NotebookTemplate.entries.firstOrNull { it.name == o.optString("template") }
                                ?: NotebookTemplate.LINED,
                            paperTheme = NotebookPaperTheme.entries.firstOrNull { it.name == o.optString("theme") }
                                ?: NotebookPaperTheme.WHITE,
                            updatedMs = o.optLong("updatedMs", 0L)
                        )
                    )
                }
            }.sortedByDescending { it.updatedMs }
        }.getOrDefault(emptyList())
    }

    private fun saveList(context: Context, list: List<InfiniteNotebookMeta>) {
        val arr = JSONArray()
        list.forEach { nb ->
            arr.put(
                JSONObject().apply {
                    put("id", nb.id)
                    put("title", nb.title)
                    put("template", nb.template.name)
                    put("theme", nb.paperTheme.name)
                    put("updatedMs", nb.updatedMs)
                }
            )
        }
        val f = indexFile(context)
        val tmp = File(f.parentFile, "index.json.tmp")
        tmp.writeText(arr.toString(), Charsets.UTF_8)
        if (f.exists()) f.delete()
        tmp.renameTo(f)
    }

    fun create(
        context: Context,
        title: String,
        template: NotebookTemplate,
        paperTheme: NotebookPaperTheme
    ): InfiniteNotebookMeta {
        val meta = InfiniteNotebookMeta(
            id = "${System.currentTimeMillis()}_${(100..999).random()}",
            title = title.trim().ifBlank { defaultTimestampName("Not") },
            template = template,
            paperTheme = paperTheme,
            updatedMs = System.currentTimeMillis()
        )
        val list = listOf(meta) + loadList(context)
        saveList(context, list)
        return meta
    }

    fun touch(context: Context, id: String) {
        val list = loadList(context).map {
            if (it.id == id) it.copy(updatedMs = System.currentTimeMillis()) else it
        }.sortedByDescending { it.updatedMs }
        saveList(context, list)
    }

    fun delete(context: Context, id: String): List<InfiniteNotebookMeta> {
        val list = loadList(context).filterNot { it.id == id }
        saveList(context, list)
        runCatching { dataFile(context, id).delete() }
        return list
    }

    suspend fun loadContent(context: Context, id: String): InfiniteNotebookContent =
        withContext(Dispatchers.IO) {
            val f = dataFile(context, id)
            if (!f.exists() || f.length() == 0L) return@withContext InfiniteNotebookContent()
            runCatching {
                val root = JSONObject(f.readText(Charsets.UTF_8))
                val strokes = ArrayList<InkStroke>()
                root.optJSONArray("strokes")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val s = arr.getJSONObject(i)
                        val tool = if (s.optString("t") == "HIGHLIGHTER") StrokeToolType.HIGHLIGHTER else StrokeToolType.PEN
                        val style = PenStyle.fromName(s.optString("ps", null))
                        val pArr = s.optJSONArray("p") ?: continue
                        val prArr = s.optJSONArray("pr")
                        val pts = ArrayList<NormPoint>(pArr.length() / 2)
                        var j = 0
                        var pIdx = 0
                        while (j + 1 < pArr.length()) {
                            val pr = if (prArr != null && pIdx < prArr.length()) {
                                prArr.optDouble(pIdx, 0.5).toFloat().coerceIn(0.05f, 1f)
                            } else 0.5f
                            pts.add(NormPoint(pArr.getDouble(j).toFloat(), pArr.getDouble(j + 1).toFloat(), pr))
                            j += 2
                            pIdx++
                        }
                        if (pts.isNotEmpty()) {
                            strokes.add(
                                InkStroke(
                                    id = s.optLong("id", nextUniqueId()),
                                    tool = tool,
                                    penStyle = style,
                                    colorArgb = s.optInt("c", DefaultDrawingPresets.penColors[0]),
                                    widthNorm = s.optDouble("w", 0.004).toFloat(),
                                    points = pts
                                )
                            )
                        }
                    }
                }

                val texts = ArrayList<TextNoteItem>()
                root.optJSONArray("texts")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        val txt = o.optString("txt", "")
                        if (txt.isNotEmpty()) {
                            texts.add(
                                TextNoteItem(
                                    id = o.optLong("id", nextUniqueId()),
                                    xNorm = o.optDouble("x", 0.1).toFloat(),
                                    yNorm = o.optDouble("y", 0.1).toFloat(),
                                    widthNorm = o.optDouble("w", 0.42).toFloat(),
                                    text = txt,
                                    fontId = o.optString("f", CustomFontStore.FONT_SANS),
                                    fontSizeNorm = o.optDouble("fs", 0.026).toFloat(),
                                    colorArgb = o.optInt("c", OverlayPalettes.textColors[0]),
                                    bgColorArgb = o.optInt("bg", OverlayPalettes.textBgColors[1]),
                                    bold = o.optBoolean("b", false),
                                    italic = o.optBoolean("i", false),
                                    underline = o.optBoolean("u", false),
                                    alignment = TextAlignOption.fromName(o.optString("al", null)),
                                    rotationDeg = o.optDouble("rot", 0.0).toFloat()
                                )
                            )
                        }
                    }
                }

                val images = ArrayList<ImageNoteItem>()
                root.optJSONArray("images")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        val fp = o.optString("fp", "")
                        if (fp.isNotEmpty() && File(fp).exists()) {
                            images.add(
                                ImageNoteItem(
                                    id = o.optLong("id", nextUniqueId()),
                                    xNorm = o.optDouble("x", 0.1).toFloat(),
                                    yNorm = o.optDouble("y", 0.1).toFloat(),
                                    widthNorm = o.optDouble("w", 0.4).toFloat(),
                                    heightNorm = o.optDouble("h", 0.3).toFloat(),
                                    rotationDeg = o.optDouble("rot", 0.0).toFloat(),
                                    filePath = fp,
                                    cropLeft = o.optDouble("cl", 0.0).toFloat().coerceIn(0f, 0.9f),
                                    cropTop = o.optDouble("ct", 0.0).toFloat().coerceIn(0f, 0.9f),
                                    cropRight = o.optDouble("cr", 1.0).toFloat().coerceIn(0.1f, 1f),
                                    cropBottom = o.optDouble("cb", 1.0).toFloat().coerceIn(0.1f, 1f),
                                    opacity = o.optDouble("op", 1.0).toFloat().coerceIn(0.15f, 1f)
                                )
                            )
                        }
                    }
                }

                val slideCards = GhostSlideJson.fromJsonArray(root.optJSONArray("slideCards"))

                InfiniteNotebookContent(strokes, texts, images, slideCards)
            }.getOrDefault(InfiniteNotebookContent())
        }

    suspend fun saveContent(context: Context, id: String, content: InfiniteNotebookContent) =
        withContext(Dispatchers.IO) {
            runCatching {
                val strokesArr = JSONArray()
                content.strokes.forEach { s ->
                    val pArr = JSONArray()
                    val savePr = s.tool == StrokeToolType.PEN &&
                            (s.penStyle == PenStyle.FOUNTAIN || s.penStyle == PenStyle.PENCIL)
                    val prArr = if (savePr) JSONArray() else null
                    s.points.forEach { pt ->
                        pArr.put(((pt.x * 10000f).toInt()) / 10000.0)
                        pArr.put(((pt.y * 10000f).toInt()) / 10000.0)
                        prArr?.put(((pt.pressure * 100f).toInt()) / 100.0)
                    }
                    strokesArr.put(
                        JSONObject().apply {
                            put("id", s.id)
                            put("t", s.tool.name)
                            if (s.tool == StrokeToolType.PEN && s.penStyle != PenStyle.BALLPOINT) put("ps", s.penStyle.name)
                            put("c", s.colorArgb)
                            put("w", s.widthNorm.toDouble())
                            put("p", pArr)
                            if (prArr != null) put("pr", prArr)
                        }
                    )
                }

                val textsArr = JSONArray()
                content.textNotes.forEach { n ->
                    textsArr.put(
                        JSONObject().apply {
                            put("id", n.id)
                            put("x", n.xNorm.toDouble())
                            put("y", n.yNorm.toDouble())
                            put("w", n.widthNorm.toDouble())
                            put("txt", n.text)
                            put("f", n.fontId)
                            put("fs", n.fontSizeNorm.toDouble())
                            put("c", n.colorArgb)
                            put("bg", n.bgColorArgb)
                            put("b", n.bold)
                            put("i", n.italic)
                            put("u", n.underline)
                            put("al", n.alignment.name)
                            if (abs(n.rotationDeg) > 0.05f) put("rot", n.rotationDeg.toDouble())
                        }
                    )
                }

                val imgsArr = JSONArray()
                content.imageNotes.forEach { img ->
                    imgsArr.put(
                        JSONObject().apply {
                            put("id", img.id)
                            put("x", img.xNorm.toDouble())
                            put("y", img.yNorm.toDouble())
                            put("w", img.widthNorm.toDouble())
                            put("h", img.heightNorm.toDouble())
                            put("rot", img.rotationDeg.toDouble())
                            put("fp", img.filePath)
                            if (img.cropLeft > 0.001f) put("cl", img.cropLeft.toDouble())
                            if (img.cropTop > 0.001f) put("ct", img.cropTop.toDouble())
                            if (img.cropRight < 0.999f) put("cr", img.cropRight.toDouble())
                            if (img.cropBottom < 0.999f) put("cb", img.cropBottom.toDouble())
                            if (img.opacity < 0.999f) put("op", img.opacity.toDouble())
                        }
                    )
                }

                val root = JSONObject().apply {
                    put("v", 3)
                    put("strokes", strokesArr)
                    put("texts", textsArr)
                    put("images", imgsArr)
                    if (content.slideCards.isNotEmpty()) {
                        put("slideCards", GhostSlideJson.toJsonArray(content.slideCards))
                    }
                }
                val f = dataFile(context, id)
                val tmp = File(f.parentFile, "${f.name}.tmp")
                tmp.writeText(root.toString(), Charsets.UTF_8)
                if (f.exists()) f.delete()
                tmp.renameTo(f)
                touch(context, id)
            }
        }
}

// =========================================================================
// 2. Akıllı Sayfa Bölmeli PDF Dışa Aktarma Motoru (İçerik Asla Bölünmez)
// =========================================================================

private data class VerticalSpan(val top: Float, val bottom: Float)

data class NotebookPageSlice(
    val pageIndex: Int,
    val topNorm: Float,
    val bottomNorm: Float
)

object InfiniteNotebookPdfExporter {
    private const val A4_W_PT = 595
    private const val A4_H_PT = 842
    internal const val A4_RATIO = A4_H_PT.toFloat() / A4_W_PT.toFloat()
    internal const val A4_ASPECT_RATIO = A4_W_PT.toFloat() / A4_H_PT.toFloat()
    private const val PAGE_MARGIN_NORM = 0.036f
    internal const val USABLE_HEIGHT_NORM = A4_RATIO - PAGE_MARGIN_NORM * 2f
    private const val REF_MEASURE_WIDTH_PX = 1488f

    fun computeSmartPageSlices(
        content: InfiniteNotebookContent,
        measureTextNoteHeightNorm: (TextNoteItem) -> Float
    ): List<NotebookPageSlice> {
        val rawSpans = ArrayList<VerticalSpan>()
        val strokeIntervals = content.strokes.mapNotNull { s ->
            if (s.points.isEmpty()) return@mapNotNull null
            var minY = Float.MAX_VALUE
            var maxY = -Float.MAX_VALUE
            s.points.forEach { pt ->
                if (pt.y < minY) minY = pt.y
                if (pt.y > maxY) maxY = pt.y
            }
            val pad = max(s.widthNorm * 0.6f, 0.004f)
            VerticalSpan((minY - pad).coerceAtLeast(0f), maxY + pad)
        }.sortedBy { it.top }

        val mergedStrokeSpans = ArrayList<VerticalSpan>()
        for (sp in strokeIntervals) {
            val prev = mergedStrokeSpans.lastOrNull()
            if (prev != null && sp.top <= prev.bottom + 0.006f && (max(prev.bottom, sp.bottom) - prev.top) <= 0.14f) {
                mergedStrokeSpans[mergedStrokeSpans.lastIndex] = VerticalSpan(prev.top, max(prev.bottom, sp.bottom))
            } else {
                mergedStrokeSpans.add(sp)
            }
        }
        rawSpans.addAll(mergedStrokeSpans)

        content.textNotes.forEach { note ->
            val measuredH = measureTextNoteHeightNorm(note).coerceAtLeast(0.02f)
            rawSpans.add(VerticalSpan(note.yNorm.coerceAtLeast(0f), note.yNorm + measuredH + 0.008f))
        }

        content.imageNotes.forEach { img ->
            rawSpans.add(VerticalSpan(img.yNorm.coerceAtLeast(0f), img.yNorm + img.heightNorm + 0.008f))
        }

        content.slideCards.forEach { card ->
            rawSpans.add(VerticalSpan(card.headerTopNorm, card.bottomNorm + 0.01f))
        }

        val maxContentY = (rawSpans.maxOfOrNull { it.bottom } ?: USABLE_HEIGHT_NORM).coerceAtLeast(USABLE_HEIGHT_NORM)
        val rawSlices = computeSmartSlices(rawSpans, maxContentY)
        return rawSlices.mapIndexed { idx, (top, bottom) ->
            NotebookPageSlice(pageIndex = idx, topNorm = top, bottomNorm = bottom)
        }
    }

    fun computeSmartPageSlices(
        context: Context,
        content: InfiniteNotebookContent
    ): List<NotebookPageSlice> = computeSmartPageSlices(content) { note ->
        measureAndroidTextNoteHeightPx(context, note, REF_MEASURE_WIDTH_PX) / REF_MEASURE_WIDTH_PX
    }

    internal fun findActiveSliceIndex(
        slices: List<NotebookPageSlice>,
        scrollYNorm: Float,
        viewportW: Float,
        viewportH: Float,
        scale: Float
    ): Int {
        if (slices.isEmpty()) return 0
        val safeW = viewportW.coerceAtLeast(1f)
        val safeScale = scale.coerceAtLeast(MIN_NOTEBOOK_SCALE)
        val visibleHeightNorm = viewportH / (safeW * safeScale)
        val probeOffset = minOf(visibleHeightNorm * 0.25f, USABLE_HEIGHT_NORM * 0.18f)
        val focusY = (scrollYNorm + probeOffset).coerceAtLeast(0f)
        val idx = slices.indexOfLast { focusY >= it.topNorm }
        return idx.coerceIn(0, slices.lastIndex)
    }

    internal fun renderPageSliceBitmap(
        context: Context,
        meta: InfiniteNotebookMeta,
        content: InfiniteNotebookContent,
        layerOrder: List<ContentLayer>,
        slice: NotebookPageSlice,
        widthPx: Int
    ): Bitmap {
        val bmpW = widthPx.coerceAtLeast(120)
        val bmpH = (bmpW * A4_RATIO).roundToInt().coerceAtLeast(160)
        val wFloat = bmpW.toFloat()
        val isDarkPaper = meta.paperTheme == NotebookPaperTheme.DARK
        val imgPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG or AndroidPaint.FILTER_BITMAP_FLAG)

        val bmp = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
        val canvas = AndroidCanvas(bmp)
        canvas.drawColor(meta.paperTheme.bgArgb)

        drawPdfPaperPattern(canvas, wFloat, bmpH.toFloat(), meta.template, meta.paperTheme)

        val sliceTop = slice.topNorm
        val sliceBottom = slice.bottomNorm
        val marginPx = PAGE_MARGIN_NORM * wFloat
        val clipBottomPx = (marginPx + (sliceBottom - sliceTop) * wFloat).coerceAtMost(bmpH - marginPx)

        canvas.save()
        canvas.clipRect(0f, marginPx, wFloat, clipBottomPx)
        canvas.translate(0f, marginPx - sliceTop * wFloat)

        content.slideCards.forEach { card ->
            if (card.bottomNorm >= sliceTop - 0.08f && card.headerTopNorm <= sliceBottom + 0.08f) {
                drawAndroidSlideCardOnSheet(canvas, card, wFloat, isDarkPaper, imgPaint)
            }
        }

        layerOrder.forEach { layer ->
            when (layer) {
                ContentLayer.IMAGE -> {
                    content.imageNotes.forEach { img ->
                        if (img.yNorm + img.heightNorm >= sliceTop - 0.08f && img.yNorm <= sliceBottom + 0.08f) {
                            drawAndroidImageNote(canvas, img, wFloat, wFloat, imgPaint)
                        }
                    }
                }
                ContentLayer.INK -> {
                    val visibleStrokes = content.strokes.filter { s ->
                        if (s.points.isEmpty()) return@filter false
                        var minY = Float.MAX_VALUE
                        var maxY = -Float.MAX_VALUE
                        s.points.forEach { pt ->
                            if (pt.y < minY) minY = pt.y
                            if (pt.y > maxY) maxY = pt.y
                        }
                        val pad = max(s.widthNorm, 0.02f)
                        maxY + pad >= sliceTop && minY - pad <= sliceBottom
                    }
                    visibleStrokes.filter { it.tool == StrokeToolType.HIGHLIGHTER }
                        .forEach { drawAndroidStroke(canvas, it, wFloat, wFloat, isDarkPaper) }
                    visibleStrokes.filter { it.tool == StrokeToolType.PEN }
                        .forEach { drawAndroidStroke(canvas, it, wFloat, wFloat, isDarkPaper) }
                }
                ContentLayer.TEXT -> {
                    content.textNotes.forEach { note ->
                        if (note.yNorm <= sliceBottom + 0.08f) {
                            drawAndroidTextNote(context, canvas, note, wFloat, wFloat)
                        }
                    }
                }
            }
        }
        canvas.restore()
        return bmp
    }

    suspend fun exportSmartPdf(
        context: Context,
        meta: InfiniteNotebookMeta,
        content: InfiniteNotebookContent,
        layerOrder: List<ContentLayer>,
        onProgress: (done: Int, total: Int) -> Unit
    ): ToolResult = withContext(Dispatchers.IO) {
        val safeTitle = sanitizeFileName(meta.title, defaultTimestampName("NotDefteri"))
        val fileName = "$safeTitle.pdf"
        val bmpW = REF_MEASURE_WIDTH_PX.roundToInt()

        val slices = computeSmartPageSlices(context, content)
        val totalPages = slices.size.coerceAtLeast(1)

        val outDoc = PdfDocument()
        val imgPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG or AndroidPaint.FILTER_BITMAP_FLAG)

        try {
            slices.forEachIndexed { pageIdx, slice ->
                onProgress(pageIdx, totalPages)
                val bmp = renderPageSliceBitmap(context, meta, content, layerOrder, slice, bmpW)
                try {
                    val pageInfo = PdfDocument.PageInfo.Builder(A4_W_PT, A4_H_PT, pageIdx + 1).create()
                    val outPage = outDoc.startPage(pageInfo)
                    outPage.canvas.drawColor(meta.paperTheme.bgArgb)
                    imgPaint.alpha = 255
                    outPage.canvas.drawBitmap(bmp, null, RectF(0f, 0f, A4_W_PT.toFloat(), A4_H_PT.toFloat()), imgPaint)
                    outDoc.finishPage(outPage)
                } finally {
                    bmp.recycle()
                }
            }

            onProgress(totalPages, totalPages)
            val (outUri, pathLabel) = writeToDownloads(context, fileName, "application/pdf") { out ->
                outDoc.writeTo(out)
            }
            ToolResult(
                uri = outUri,
                title = safeTitle,
                displayLocation = pathLabel,
                mimeType = "application/pdf",
                isPdf = true,
                summary = "$totalPages sayfalık akıllı bölünmüş PDF oluşturuldu (yazı ve görseller bölünmeden yerleştirildi)."
            )
        } finally {
            outDoc.close()
        }
    }

    private fun computeSmartSlices(spans: List<VerticalSpan>, maxContentY: Float): List<Pair<Float, Float>> {
        val result = ArrayList<Pair<Float, Float>>()
        var curTop = 0f
        val minSliceH = USABLE_HEIGHT_NORM * 0.42f
        val gapPad = 0.008f

        var guard = 0
        while (curTop < maxContentY - 0.005f && guard < 300) {
            guard++
            val idealBottom = curTop + USABLE_HEIGHT_NORM
            if (idealBottom >= maxContentY) {
                result.add(curTop to maxContentY)
                break
            }

            var cutY = idealBottom
            var searchLoop = 0
            while (searchLoop < 12) {
                searchLoop++
                val crossing = spans.filter { sp ->
                    val h = sp.bottom - sp.top
                    h <= USABLE_HEIGHT_NORM * 0.85f &&
                            sp.top > curTop + 0.01f &&
                            sp.top < cutY &&
                            sp.bottom > cutY
                }
                if (crossing.isEmpty()) break
                val earliestTop = crossing.minOf { it.top }
                val proposed = (earliestTop - gapPad).coerceAtLeast(curTop + minSliceH)
                if (proposed >= cutY - 0.001f) break
                cutY = proposed
            }

            val stillCrossing = spans.count { sp ->
                (sp.bottom - sp.top) <= USABLE_HEIGHT_NORM * 0.85f && sp.top < cutY && sp.bottom > cutY
            }
            if (stillCrossing > 0) {
                var bestY = cutY
                var bestCount = stillCrossing
                for (i in 0..28) {
                    val cand = idealBottom - (idealBottom - (curTop + minSliceH)) * (i / 28f)
                    val cnt = spans.count { sp ->
                        (sp.bottom - sp.top) <= USABLE_HEIGHT_NORM * 0.85f && sp.top < cand && sp.bottom > cand
                    }
                    if (cnt < bestCount) {
                        bestCount = cnt
                        bestY = cand
                        if (cnt == 0) break
                    }
                }
                cutY = bestY
            }

            val safeCut = cutY.coerceAtLeast(curTop + minSliceH * 0.5f)
            result.add(curTop to safeCut)
            curTop = safeCut
        }

        if (result.isEmpty()) result.add(0f to USABLE_HEIGHT_NORM)
        return result
    }

    internal fun drawPdfPaperPattern(
        canvas: AndroidCanvas,
        w: Float,
        h: Float,
        template: NotebookTemplate,
        paperTheme: NotebookPaperTheme
    ) {
        val scaleFactor = (w / REF_MEASURE_WIDTH_PX).coerceIn(0.35f, 1.5f)
        val linePaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
            color = paperTheme.lineArgb; strokeWidth = max(0.8f, 1.6f * scaleFactor); style = AndroidPaint.Style.STROKE
        }
        val dotPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
            color = paperTheme.lineArgb; style = AndroidPaint.Style.FILL
        }
        val accentPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
            color = paperTheme.accentArgb; strokeWidth = max(1.1f, 2.4f * scaleFactor); style = AndroidPaint.Style.STROKE
        }
        val dotRadius = max(0.9f, 2.2f * scaleFactor)
        val step = w * 0.042f

        when (template) {
            NotebookTemplate.BLANK -> Unit
            NotebookTemplate.LINED -> {
                var y = step
                while (y < h) { canvas.drawLine(w * 0.04f, y, w * 0.96f, y, linePaint); y += step }
                canvas.drawLine(w * 0.12f, 0f, w * 0.12f, h, accentPaint)
            }
            NotebookTemplate.GRID -> {
                var x = step
                while (x < w) { canvas.drawLine(x, 0f, x, h, linePaint); x += step }
                var y = step
                while (y < h) { canvas.drawLine(0f, y, w, y, linePaint); y += step }
            }
            NotebookTemplate.DOTTED -> {
                var y = step
                while (y < h) {
                    var x = step
                    while (x < w) { canvas.drawCircle(x, y, dotRadius, dotPaint); x += step }
                    y += step
                }
            }
            NotebookTemplate.CORNELL -> {
                val cueX = w * 0.28f
                canvas.drawLine(cueX, 0f, cueX, h, accentPaint)
                var y = step
                while (y < h) { canvas.drawLine(cueX + w * 0.02f, y, w * 0.96f, y, linePaint); y += step }
            }
        }
    }
}

// =========================================================================
// 3. Sonsuz Not Defteri Oluşturma Penceresi
// =========================================================================

@Composable
fun InfiniteNotebookCreatorDialog(
    onDismiss: () -> Unit,
    onCreated: (InfiniteNotebookMeta) -> Unit
) {
    val context = LocalContext.current
    var title by remember { mutableStateOf(defaultTimestampName("NotDefteri")) }
    var template by remember { mutableStateOf(NotebookTemplate.LINED) }
    var paperTheme by remember { mutableStateOf(NotebookPaperTheme.WHITE) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            color = Color(0xFF1A1B22),
            shape = RoundedCornerShape(22.dp),
            modifier = Modifier.fillMaxWidth(0.92f).widthIn(max = 520.dp)
        ) {
            Column(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column {
                        Text("Yeni Sonsuz Not Defteri", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = Color.White)
                        Text("Aşağı indikçe sınırsız uzar • Dışa aktarımda akıllı PDF'e bölünür", fontSize = 12.sp, color = Color(0xFF9E9EA8))
                    }
                    TextButton(onClick = onDismiss) { Text("Kapat") }
                }
                Spacer(modifier = Modifier.height(14.dp))

                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    singleLine = true,
                    label = { Text("Defter Adı") },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(14.dp))

                Text("Kağıt Şablonu", fontSize = 13.sp, color = Color(0xFFB4B4BE))
                Spacer(modifier = Modifier.height(6.dp))
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(NotebookTemplate.BLANK, NotebookTemplate.LINED, NotebookTemplate.GRID).forEach { t ->
                            FilterChip(selected = template == t, onClick = { template = t }, label = { Text(t.label, fontSize = 12.sp) }, modifier = Modifier.weight(1f))
                        }
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(NotebookTemplate.DOTTED, NotebookTemplate.CORNELL).forEach { t ->
                            FilterChip(selected = template == t, onClick = { template = t }, label = { Text(t.label, fontSize = 12.sp) }, modifier = Modifier.weight(1f))
                        }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))
                Text("Kağıt Rengi", fontSize = 13.sp, color = Color(0xFFB4B4BE))
                Spacer(modifier = Modifier.height(6.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NotebookPaperTheme.entries.forEach { theme ->
                        val selected = paperTheme == theme
                        Surface(
                            color = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.2f) else Color(0xFF24262E),
                            border = BorderStroke(if (selected) 2.dp else 1.dp, if (selected) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.1f)),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).clickable { paperTheme = theme }
                        ) {
                            Row(modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                                Box(modifier = Modifier.size(16.dp).clip(CircleShape).background(Color(theme.bgArgb)).border(1.dp, Color.White.copy(alpha = 0.4f), CircleShape))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(theme.label, color = Color.White, fontSize = 13.sp)
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(20.dp))
                Button(
                    onClick = { onCreated(InfiniteNotebookStore.create(context, title, template, paperTheme)) },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth().height(48.dp)
                ) {
                    Text("Not Defterini Aç", fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

// =========================================================================
// 4. Sonsuz Akışlı Not Defteri Çalışma Ekranı
// =========================================================================

private sealed class NotebookUndoAction {
    data class AddStroke(val stroke: InkStroke) : NotebookUndoAction()
    data class ReplaceStrokes(val sessionId: Long, val oldList: List<InkStroke>, val newList: List<InkStroke>) : NotebookUndoAction()
    data class AddText(val item: TextNoteItem) : NotebookUndoAction()
    data class UpdateText(val oldItem: TextNoteItem, val newItem: TextNoteItem) : NotebookUndoAction()
    data class RemoveText(val item: TextNoteItem, val index: Int) : NotebookUndoAction()
    data class AddImage(val item: ImageNoteItem) : NotebookUndoAction()
    data class UpdateImage(val oldItem: ImageNoteItem, val newItem: ImageNoteItem) : NotebookUndoAction()
    data class RemoveImage(val item: ImageNoteItem, val index: Int) : NotebookUndoAction()
    data class AddSlideCard(val card: GhostSlideCard) : NotebookUndoAction()
    data class UpdateSlideCard(val oldCard: GhostSlideCard, val newCard: GhostSlideCard) : NotebookUndoAction()
    data class RemoveSlideCard(val card: GhostSlideCard, val index: Int) : NotebookUndoAction()
    data class RemoveSlideCardWithContents(
        val card: GhostSlideCard,
        val index: Int,
        val oldStrokes: List<InkStroke>,
        val oldTexts: List<TextNoteItem>,
        val oldImages: List<ImageNoteItem>,
        val newStrokes: List<InkStroke>,
        val newTexts: List<TextNoteItem>,
        val newImages: List<ImageNoteItem>
    ) : NotebookUndoAction()
    data class ClearAll(val old: InfiniteNotebookContent) : NotebookUndoAction()
}

private data class NotebookTextEditReq(val existing: TextNoteItem?, val xNorm: Float, val yNorm: Float)

private fun recognizeInfiniteShape(rawPoints: List<NormPoint>, allowClosedShapes: Boolean): RecognizedShape? {
    if (rawPoints.size < 4) return null
    var minY = Float.MAX_VALUE
    var maxY = -Float.MAX_VALUE
    for (p in rawPoints) {
        if (p.y < minY) minY = p.y
        if (p.y > maxY) maxY = p.y
    }
    if (maxY - minY > 0.86f) return null
    val yOrigin = minY - 0.06f
    val shifted = rawPoints.map { NormPoint(it.x, (it.y - yOrigin).coerceIn(0f, 1f), it.pressure) }
    val rec = ShapeRecognizer.recognize(shifted, pageAspectRatio = 1f, allowClosedShapes = allowClosedShapes) ?: return null
    return rec.copy(points = rec.points.map { NormPoint(it.x, (it.y + yOrigin).coerceAtLeast(0f), it.pressure) })
}

private fun buildInfiniteSnappedLine(start: NormPoint, end: NormPoint): List<NormPoint> {
    val sx = start.x
    val sy = start.y
    var ex = end.x
    var ey = end.y
    val angleDeg = abs(atan2((ey - sy).toDouble(), (ex - sx).toDouble()) * 180.0 / PI)
    if (angleDeg <= 5.0 || angleDeg >= 175.0) ey = sy
    else if (abs(angleDeg - 90.0) <= 5.0) ex = sx

    val len = hypot(ex - sx, ey - sy)
    val count = max(2, (len / 0.02f).roundToInt()).coerceAtMost(60)
    return List(count + 1) { i ->
        val t = i.toFloat() / count.toFloat()
        NormPoint((sx + (ex - sx) * t).coerceIn(0f, 1f), (sy + (ey - sy) * t).coerceAtLeast(0f), 0.55f)
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun InfiniteNotebookScreen(
    meta: InfiniteNotebookMeta,
    drawingConfig: DrawingConfig,
    onUpdateDrawingConfig: (DrawingConfig) -> Unit,
    onOpenExportedPdf: (Uri, String) -> Unit,
    onClose: () -> Unit,
    recentPdfs: List<RecentPdf> = emptyList(),
    onOpenPdfAtPage: (Uri, String, Int) -> Unit = { uri, title, _ -> onOpenExportedPdf(uri, title) },
    immersiveMode: Boolean = true,
    keepScreenOn: Boolean = true
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val stylusTracker = remember { StylusTracker() }

    var strokes by remember(meta.id) { mutableStateOf<List<InkStroke>>(emptyList()) }
    var textNotes by remember(meta.id) { mutableStateOf<List<TextNoteItem>>(emptyList()) }
    var imageNotes by remember(meta.id) { mutableStateOf<List<ImageNoteItem>>(emptyList()) }
    var slideCards by remember(meta.id) { mutableStateOf<List<GhostSlideCard>>(emptyList()) }
    val undoStack = remember(meta.id) { mutableStateListOf<NotebookUndoAction>() }
    val redoStack = remember(meta.id) { mutableStateListOf<NotebookUndoAction>() }
    var saveJob by remember { mutableStateOf<Job?>(null) }

    LaunchedEffect(meta.id) {
        val loaded = InfiniteNotebookStore.loadContent(context, meta.id)
        strokes = loaded.strokes
        textNotes = loaded.textNotes
        imageNotes = loaded.imageNotes
        slideCards = loaded.slideCards
        undoStack.clear()
        redoStack.clear()
    }

    fun persistNow() {
        val snap = InfiniteNotebookContent(strokes, textNotes, imageNotes, slideCards)
        saveJob?.cancel()
        saveJob = scope.launch {
            delay(180L)
            InfiniteNotebookStore.saveContent(context, meta.id, snap)
        }
    }

    fun pushUndo(action: NotebookUndoAction) {
        undoStack.add(action)
        if (undoStack.size > 150) undoStack.removeAt(0)
        redoStack.clear()
        persistNow()
    }

    fun undo() {
        if (undoStack.isEmpty()) return
        val act = undoStack.removeAt(undoStack.lastIndex)
        when (act) {
            is NotebookUndoAction.AddStroke -> strokes = strokes.filterNot { it.id == act.stroke.id }
            is NotebookUndoAction.ReplaceStrokes -> strokes = act.oldList
            is NotebookUndoAction.AddText -> textNotes = textNotes.filterNot { it.id == act.item.id }
            is NotebookUndoAction.UpdateText -> textNotes = textNotes.map { if (it.id == act.newItem.id) act.oldItem else it }
            is NotebookUndoAction.RemoveText -> textNotes = textNotes.toMutableList().apply { add(act.index.coerceIn(0, size), act.item) }
            is NotebookUndoAction.AddImage -> imageNotes = imageNotes.filterNot { it.id == act.item.id }
            is NotebookUndoAction.UpdateImage -> imageNotes = imageNotes.map { if (it.id == act.newItem.id) act.oldItem else it }
            is NotebookUndoAction.RemoveImage -> imageNotes = imageNotes.toMutableList().apply { add(act.index.coerceIn(0, size), act.item) }
            is NotebookUndoAction.AddSlideCard -> slideCards = slideCards.filterNot { it.id == act.card.id }
            is NotebookUndoAction.UpdateSlideCard -> slideCards = slideCards.map { if (it.id == act.newCard.id) act.oldCard else it }
            is NotebookUndoAction.RemoveSlideCard -> slideCards = slideCards.toMutableList().apply { add(act.index.coerceIn(0, size), act.card) }
            is NotebookUndoAction.RemoveSlideCardWithContents -> {
                slideCards = slideCards.toMutableList().apply { add(act.index.coerceIn(0, size), act.card) }
                strokes = act.oldStrokes
                textNotes = act.oldTexts
                imageNotes = act.oldImages
            }
            is NotebookUndoAction.ClearAll -> {
                strokes = act.old.strokes
                textNotes = act.old.textNotes
                imageNotes = act.old.imageNotes
                slideCards = act.old.slideCards
            }
        }
        redoStack.add(act)
        persistNow()
    }

    fun redo() {
        if (redoStack.isEmpty()) return
        val act = redoStack.removeAt(redoStack.lastIndex)
        when (act) {
            is NotebookUndoAction.AddStroke -> strokes = strokes + act.stroke
            is NotebookUndoAction.ReplaceStrokes -> strokes = act.newList
            is NotebookUndoAction.AddText -> textNotes = textNotes + act.item
            is NotebookUndoAction.UpdateText -> textNotes = textNotes.map { if (it.id == act.oldItem.id) act.newItem else it }
            is NotebookUndoAction.RemoveText -> textNotes = textNotes.filterNot { it.id == act.item.id }
            is NotebookUndoAction.AddImage -> imageNotes = imageNotes + act.item
            is NotebookUndoAction.UpdateImage -> imageNotes = imageNotes.map { if (it.id == act.oldItem.id) act.newItem else it }
            is NotebookUndoAction.RemoveImage -> imageNotes = imageNotes.filterNot { it.id == act.item.id }
            is NotebookUndoAction.AddSlideCard -> slideCards = slideCards + act.card
            is NotebookUndoAction.UpdateSlideCard -> slideCards = slideCards.map { if (it.id == act.oldCard.id) act.newCard else it }
            is NotebookUndoAction.RemoveSlideCard -> slideCards = slideCards.filterNot { it.id == act.card.id }
            is NotebookUndoAction.RemoveSlideCardWithContents -> {
                slideCards = slideCards.filterNot { it.id == act.card.id }
                strokes = act.newStrokes
                textNotes = act.newTexts
                imageNotes = act.newImages
            }
            is NotebookUndoAction.ClearAll -> {
                strokes = emptyList()
                textNotes = emptyList()
                imageNotes = emptyList()
                slideCards = emptyList()
            }
        }
        undoStack.add(act)
        persistNow()
    }

    var activeToolName by rememberSaveable { mutableStateOf(DrawingTool.PEN.name) }
    var stylusOnly by rememberSaveable { mutableStateOf(true) }
    var penColorIdx by rememberSaveable { mutableIntStateOf(if (meta.paperTheme == NotebookPaperTheme.DARK) 3 else 2) }
    var highlighterColorIdx by rememberSaveable { mutableIntStateOf(0) }
    var penSizeIdx by rememberSaveable { mutableIntStateOf(1) }
    var highlighterSizeIdx by rememberSaveable { mutableIntStateOf(1) }

    val activeTool = DrawingTool.fromName(activeToolName).let {
        if (it == DrawingTool.NONE || it == DrawingTool.TAPE) DrawingTool.PEN else it
    }
    val safePenColorIdx = penColorIdx.coerceIn(0, drawingConfig.penColors.lastIndex)
    val safeHlColorIdx = highlighterColorIdx.coerceIn(0, drawingConfig.highlighterColors.lastIndex)
    val safePenSizeIdx = penSizeIdx.coerceIn(0, drawingConfig.penWidths.lastIndex)
    val safeHlSizeIdx = highlighterSizeIdx.coerceIn(0, drawingConfig.highlighterWidths.lastIndex)

    val penColorArgb = drawingConfig.penColors[safePenColorIdx]
    val highlighterColorArgb = drawingConfig.highlighterColors[safeHlColorIdx]
    val penWidthNorm = drawingConfig.penWidths[safePenSizeIdx]
    val highlighterWidthNorm = drawingConfig.highlighterWidths[safeHlSizeIdx]

    var scale by remember { mutableFloatStateOf(1f) }
    var offsetX by remember { mutableFloatStateOf(0f) }
    var scrollYNorm by remember { mutableFloatStateOf(0f) }

    var viewportWState by remember { mutableFloatStateOf(1080f) }
    var viewportHState by remember { mutableFloatStateOf(1400f) }
    var containerCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var paperCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }

    var activeStroke by remember { mutableStateOf<InkStroke?>(null) }
    var eraserCursor by remember { mutableStateOf<Offset?>(null) }
    var selectedItemId by remember { mutableStateOf<Long?>(null) }
    var textEditReq by remember { mutableStateOf<NotebookTextEditReq?>(null) }
    var editingImageCrop by remember { mutableStateOf<ImageNoteItem?>(null) }
    var editingColorSlot by remember { mutableStateOf<Pair<Boolean, Int>?>(null) }
    var editingSizeSlot by remember { mutableStateOf<Pair<Boolean, Int>?>(null) }
    var showLayerDialog by remember { mutableStateOf(false) }
    var showClearDialog by remember { mutableStateOf(false) }
    var showExportDialog by remember { mutableStateOf(false) }
    var showTargetPdfPicker by remember { mutableStateOf(false) }
    var pendingMatchTargetPdf by remember { mutableStateOf<Pair<Uri, String>?>(null) }
    var showPageGrid by remember(meta.id) { mutableStateOf(false) }
    var editingSlideCardId by remember(meta.id) { mutableStateOf<Long?>(null) }
    var pendingRefCardId by remember(meta.id) { mutableStateOf<Long?>(null) }
    var isToolbarCollapsed by remember(meta.id) { mutableStateOf(false) }
    var pageJumpJob by remember { mutableStateOf<Job?>(null) }

    val contentSnapshot = remember(strokes, textNotes, imageNotes, slideCards) {
        InfiniteNotebookContent(strokes, textNotes, imageNotes, slideCards)
    }
    var pageSlices by remember(meta.id) {
        mutableStateOf(listOf(NotebookPageSlice(0, 0f, InfiniteNotebookPdfExporter.USABLE_HEIGHT_NORM)))
    }
    LaunchedEffect(meta.id, contentSnapshot) {
        pageSlices = withContext(Dispatchers.Default) {
            InfiniteNotebookPdfExporter.computeSmartPageSlices(context, contentSnapshot)
        }
    }
    val activePageIndex = remember(pageSlices, scrollYNorm, viewportWState, viewportHState, scale) {
        InfiniteNotebookPdfExporter.findActiveSliceIndex(
            slices = pageSlices,
            scrollYNorm = scrollYNorm,
            viewportW = viewportWState,
            viewportH = viewportHState,
            scale = scale
        )
    }

    ReaderWindowEffects(
        immersive = immersiveMode &&
                textEditReq == null &&
                editingImageCrop == null &&
                editingColorSlot == null &&
                editingSizeSlot == null &&
                editingSlideCardId == null &&
                !showLayerDialog &&
                !showClearDialog &&
                !showExportDialog &&
                !showTargetPdfPicker &&
                pendingMatchTargetPdf == null &&
                !showPageGrid,
        keepScreenOn = keepScreenOn
    )

    val maxContentY = remember(strokes, textNotes, imageNotes, slideCards, pageSlices) {
        var maxY = 0f
        strokes.forEach { s -> s.points.forEach { if (it.y > maxY) maxY = it.y } }
        textNotes.forEach { n -> if (n.yNorm + 0.2f > maxY) maxY = n.yNorm + 0.2f }
        imageNotes.forEach { img -> if (img.yNorm + img.heightNorm > maxY) maxY = img.yNorm + img.heightNorm }
        slideCards.forEach { card -> if (card.bottomNorm > maxY) maxY = card.bottomNorm }
        val sliceBottom = pageSlices.lastOrNull()?.bottomNorm ?: 0f
        max(maxY, sliceBottom)
    }
    val dynamicMaxScrollY = max(maxContentY, scrollYNorm) + 2.4f

    fun clampOffsetX(rawX: Float, targetScale: Float, vpW: Float): Float =
        if (targetScale > 1.001f) {
            rawX.coerceIn(-vpW * (targetScale - 1f), 0f)
        } else {
            (vpW * (1f - targetScale) * 0.5f).coerceAtLeast(0f)
        }

    fun currentViewCenterNorm(): Pair<Float, Float> {
        val sw = viewportWState.coerceAtLeast(1f)
        val cx = (((viewportWState * 0.5f) - offsetX) / (sw * scale)).coerceIn(0.08f, 0.92f)
        val cy = (scrollYNorm + (viewportHState * 0.54f) / (sw * scale)).coerceAtLeast(0.06f)
        return cx to cy
    }

    val imagePickerLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            val scaleAtPick = scale.coerceAtLeast(1f)
            val (cx, cy) = currentViewCenterNorm()
            scope.launch {
                val imported = OverlayImageStore.importImage(context, uri) ?: return@launch
                val (filePath, imgAspect) = imported
                val desiredW = (0.44f / scaleAtPick).coerceIn(0.16f, 0.48f)
                val (wNorm, hNorm) = computeProportionalImageSize(
                    desiredWidthPx = desiredW,
                    aspectRatio = imgAspect,
                    minWidthPx = 0.10f,
                    minHeightPx = 0.08f,
                    maxWidthPx = 0.85f,
                    maxHeightPx = 0.80f
                )
                val item = ImageNoteItem(
                    id = nextUniqueId(),
                    xNorm = (cx - wNorm * 0.5f).coerceIn(0.02f, (1f - wNorm).coerceAtLeast(0.02f)),
                    yNorm = (cy - hNorm * 0.5f).coerceAtLeast(0.03f),
                    widthNorm = wNorm,
                    heightNorm = hNorm,
                    filePath = filePath
                )
                imageNotes = imageNotes + item
                selectedItemId = item.id
                pushUndo(NotebookUndoAction.AddImage(item))
            }
        }
    }

    val referenceImagePickerLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        val targetCardId = pendingRefCardId
        pendingRefCardId = null
        if (uri != null && targetCardId != null) {
            scope.launch {
                val imported = OverlayImageStore.importImage(context, uri) ?: return@launch
                val (filePath, _) = imported
                val old = slideCards.firstOrNull { it.id == targetCardId } ?: return@launch
                val updated = old.copy(
                    referenceImagePath = filePath,
                    referenceVisible = true,
                    referenceLocked = true
                )
                slideCards = slideCards.map { if (it.id == targetCardId) updated else it }
                pushUndo(NotebookUndoAction.UpdateSlideCard(old, updated))
            }
        }
    }

    val targetPdfPickerLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: SecurityException) {}
            val title = resolveDisplayName(context, uri)
            showTargetPdfPicker = false
            pendingMatchTargetPdf = uri to title
        }
    }

    LaunchedEffect(activeTool) {
        selectedItemId = null
        OverlayGestureState.clearSelectionBounds()
    }

    fun applyNotebookZoom(
        factor: Float,
        anchorX: Float = viewportWState * 0.5f,
        anchorY: Float = viewportHState * 0.5f
    ) {
        pageJumpJob?.cancel()
        val vpW = viewportWState.coerceAtLeast(1f)
        val oldS = scale
        val newS = (oldS * factor).coerceIn(MIN_NOTEBOOK_SCALE, MAX_NOTEBOOK_SCALE)
        val ratio = newS / oldS
        val rawX = offsetX * ratio + anchorX * (1f - ratio)
        val worldAnchorY = scrollYNorm + anchorY / (vpW * oldS)
        val newScrollY = worldAnchorY - anchorY / (vpW * newS)
        scale = newS
        offsetX = clampOffsetX(rawX, newS, vpW)
        scrollYNorm = newScrollY.coerceIn(0f, dynamicMaxScrollY)
    }

    fun scrollNotebookByViewportFraction(fraction: Float) {
        pageJumpJob?.cancel()
        val vpW = viewportWState.coerceAtLeast(1f)
        val vpH = viewportHState.coerceAtLeast(480f)
        val deltaNorm = (vpH * fraction) / (vpW * scale)
        scrollYNorm = (scrollYNorm + deltaNorm).coerceIn(0f, dynamicMaxScrollY)
    }

    val currentKeyHandler by rememberUpdatedState(newValue = { event: KeyEvent ->
        val hasBlockingDialog = textEditReq != null ||
                editingImageCrop != null ||
                editingColorSlot != null ||
                editingSizeSlot != null ||
                editingSlideCardId != null ||
                showLayerDialog ||
                showClearDialog ||
                showExportDialog ||
                showTargetPdfPicker ||
                pendingMatchTargetPdf != null
        if (hasBlockingDialog) {
            false
        } else if (showPageGrid) {
            if (event.action == KeyEvent.ACTION_DOWN && event.keyCode == KeyEvent.KEYCODE_ESCAPE && event.repeatCount == 0) {
                showPageGrid = false
                true
            } else false
        } else {
            dispatchDocumentShortcutKey(
                event = event,
                onUndo = { undo() },
                onRedo = { redo() },
                onNavLeft = { scrollNotebookByViewportFraction(-0.22f) },
                onNavRight = { scrollNotebookByViewportFraction(0.22f) },
                onNavUp = { scrollNotebookByViewportFraction(-0.22f) },
                onNavDown = { scrollNotebookByViewportFraction(0.22f) },
                onPageUp = { scrollNotebookByViewportFraction(-0.85f) },
                onPageDown = { scrollNotebookByViewportFraction(0.85f) },
                onZoomIn = { applyNotebookZoom(1.22f) },
                onZoomOut = { applyNotebookZoom(1f / 1.22f) },
                onResetZoom = { scale = 1f; offsetX = 0f },
                onEscape = {
                    when {
                        selectedItemId != null -> {
                            selectedItemId = null
                            OverlayGestureState.clearSelectionBounds()
                            true
                        }
                        activeTool == DrawingTool.TEXT || activeTool == DrawingTool.IMAGE -> {
                            activeToolName = DrawingTool.PEN.name
                            true
                        }
                        isToolbarCollapsed -> {
                            isToolbarCollapsed = false
                            true
                        }
                        else -> true
                    }
                }
            )
        }
    })

    DisposableEffect(Unit) {
        StylusHardwareState.suppressMouseBack = true
        val wrapper: (KeyEvent) -> Boolean = { ev -> currentKeyHandler(ev) }
        KeyboardShortcutHost.activeHandler = wrapper
        onDispose {
            pageJumpJob?.cancel()
            StylusHardwareState.suppressMouseBack = false
            if (KeyboardShortcutHost.activeHandler === wrapper) {
                KeyboardShortcutHost.activeHandler = null
            }
            OverlayGestureState.clearSelectionBounds()
        }
    }
    BackHandler {
        if (showPageGrid) {
            showPageGrid = false
        } else {
            onClose()
        }
    }

    val isDarkPaper = meta.paperTheme == NotebookPaperTheme.DARK
    val currentScale by rememberUpdatedState(scale)
    val currentOffsetX by rememberUpdatedState(offsetX)
    val currentScrollYNorm by rememberUpdatedState(scrollYNorm)
    val currentTool by rememberUpdatedState(activeTool)
    val currentStylusOnly by rememberUpdatedState(stylusOnly)
    val currentConfig by rememberUpdatedState(drawingConfig)
    val currentPenColor by rememberUpdatedState(penColorArgb)
    val currentHlColor by rememberUpdatedState(highlighterColorArgb)
    val currentPenWidth by rememberUpdatedState(penWidthNorm)
    val currentHlWidth by rememberUpdatedState(highlighterWidthNorm)
    val currentMaxScroll by rememberUpdatedState(dynamicMaxScrollY)

    fun openPageGrid() {
        pageJumpJob?.cancel()
        selectedItemId = null
        OverlayGestureState.clearSelectionBounds()
        showPageGrid = true
    }

    fun jumpToNormY(targetNormY: Float) {
        pageJumpJob?.cancel()
        val vpW = viewportWState.coerceAtLeast(1f)
        val safeScale = scale.coerceIn(MIN_NOTEBOOK_SCALE, MAX_NOTEBOOK_SCALE)
        offsetX = clampOffsetX(offsetX, safeScale, vpW)
        val safeTarget = targetNormY.coerceAtLeast(0f)
        val maxScrollCeiling = max(currentMaxScroll, safeTarget + 1.2f)
        val targetY = safeTarget.coerceIn(0f, maxScrollCeiling)
        val startY = scrollYNorm.coerceIn(0f, maxScrollCeiling)
        pageJumpJob = scope.launch {
            animate(
                initialValue = startY,
                targetValue = targetY,
                animationSpec = tween(durationMillis = 300)
            ) { value, _ ->
                scrollYNorm = value.coerceIn(0f, max(currentMaxScroll, maxScrollCeiling))
            }
        }
    }

    fun jumpToPageSlice(slice: NotebookPageSlice) {
        val maxScrollCeiling = max(maxContentY, slice.topNorm)
            .coerceAtMost(currentMaxScroll)
            .coerceAtLeast(0f)
        jumpToNormY(slice.topNorm.coerceIn(0f, maxScrollCeiling))
    }

    fun addNewSlideCard() {
        val spec = computeNextSlideCardSpawn(
            content = contentSnapshot,
            scrollYNorm = scrollYNorm
        ) { note ->
            measureAndroidTextNoteHeightPx(context, note, 1488f) / 1488f
        }
        val newCard = GhostSlideCard(
            id = nextUniqueId(),
            slideNumber = spec.slideNumber,
            xNorm = spec.xNorm,
            yNorm = spec.yNorm,
            widthNorm = spec.widthNorm,
            aspectRatio = spec.aspectRatio
        )
        slideCards = slideCards + newCard
        selectedItemId = null
        OverlayGestureState.clearSelectionBounds()
        pushUndo(NotebookUndoAction.AddSlideCard(newCard))
        jumpToNormY((newCard.headerTopNorm - 0.04f).coerceAtLeast(0f))
    }

    fun eraseAtWorld(worldPt: NormPoint, sessionId: Long) {
        val (updated, changed) = applyEraserToStrokes(
            strokes = strokes,
            normPos = worldPt,
            pageAspectRatio = 1f,
            eraserMode = currentConfig.eraserMode,
            eraserRadiusNorm = currentConfig.eraserRadiusNorm
        )
        if (!changed) return
        val oldList = strokes
        strokes = updated
        val last = undoStack.lastOrNull()
        if (sessionId != 0L && last is NotebookUndoAction.ReplaceStrokes && last.sessionId == sessionId) {
            undoStack[undoStack.lastIndex] = last.copy(newList = updated)
        } else {
            undoStack.add(NotebookUndoAction.ReplaceStrokes(sessionId, oldList, updated))
            if (undoStack.size > 150) undoStack.removeAt(0)
        }
        redoStack.clear()
        persistNow()
    }

    val workspaceBg = if (isDarkPaper) Color(0xFF0E0F14) else Color(0xFF1E2028)
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(workspaceBg)
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .clipToBounds()
                .onGloballyPositioned { containerCoords = it }
        ) {
            val density = LocalDensity.current
            val viewportW = with(density) { maxWidth.toPx().coerceAtLeast(1f) }
            val viewportH = with(density) { maxHeight.toPx().coerceAtLeast(1f) }
            val sheetW = viewportW
            val scrollYPx = scrollYNorm * sheetW

            LaunchedEffect(viewportW, viewportH) {
                viewportWState = viewportW
                viewportHState = viewportH
                offsetX = clampOffsetX(offsetX, scale, viewportW)
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(viewportW, viewportH) {
                        awaitPointerEventScope {
                            val wheelStepPx = 96.dp.toPx()
                            while (true) {
                                val ev = awaitPointerEvent(PointerEventPass.Initial)
                                if (ev.type != PointerEventType.Scroll) continue
                                var scrollX = 0f
                                var scrollY = 0f
                                ev.changes.forEach { ch ->
                                    scrollX += ch.scrollDelta.x
                                    scrollY += ch.scrollDelta.y
                                }
                                if (scrollX == 0f && scrollY == 0f) continue
                                pageJumpJob?.cancel()

                                if (ev.keyboardModifiers.isCtrlPressed && scrollY != 0f) {
                                    val anchor = ev.changes.firstOrNull()?.position
                                        ?: Offset(viewportW * 0.5f, viewportH * 0.5f)
                                    val oldS = currentScale
                                    val zoomFactor = 1.15f.pow(-scrollY.coerceIn(-3f, 3f))
                                    val newS = (oldS * zoomFactor).coerceIn(MIN_NOTEBOOK_SCALE, MAX_NOTEBOOK_SCALE)
                                    val ratio = newS / oldS
                                    val rawX = currentOffsetX * ratio + anchor.x * (1f - ratio)
                                    val worldAnchorY = currentScrollYNorm + anchor.y / (sheetW * oldS)
                                    val newScrollY = worldAnchorY - anchor.y / (sheetW * newS)
                                    scale = newS
                                    offsetX = clampOffsetX(rawX, newS, viewportW)
                                    scrollYNorm = newScrollY.coerceIn(0f, currentMaxScroll)
                                    ev.changes.forEach { it.consume() }
                                    continue
                                }

                                val shift = ev.keyboardModifiers.isShiftPressed
                                val deltaX = (if (shift && scrollX == 0f) scrollY else scrollX) * wheelStepPx
                                val deltaY = (if (shift && scrollX == 0f) 0f else scrollY) * wheelStepPx
                                if (currentScale > 1.001f && deltaX != 0f) {
                                    offsetX = (currentOffsetX - deltaX).coerceIn(-viewportW * (currentScale - 1f), 0f)
                                }
                                if (deltaY != 0f) {
                                    scrollYNorm = (currentScrollYNorm + deltaY / (sheetW * currentScale))
                                        .coerceIn(0f, currentMaxScroll)
                                }
                                ev.changes.forEach { it.consume() }
                            }
                        }
                    }
                    .pointerInput(viewportW, viewportH) {
                        awaitEachGesture {
                            val firstDown = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                            val firstIsStylus = firstDown.type == PointerType.Stylus || firstDown.type == PointerType.Eraser
                            val firstIsMouseSecondary = firstDown.type == PointerType.Mouse && (
                                    currentEvent.buttons.isSecondaryPressed ||
                                            StylusHardwareState.isMouseSecondaryPressed
                                    )

                            if (firstIsMouseSecondary) {
                                if (!currentTool.isInkTool) {
                                    firstDown.consume()
                                    do {
                                        val ev = awaitPointerEvent(pass = PointerEventPass.Initial)
                                        ev.changes.forEach { if (it.type == PointerType.Mouse) it.consume() }
                                    } while (ev.changes.any { it.pressed })
                                }
                                return@awaitEachGesture
                            }

                            if (firstIsStylus) {
                                stylusTracker.lastStylusMs = System.currentTimeMillis()
                                stylusTracker.isStylusDown = true
                                if (currentTool.isInkTool) {
                                    do {
                                        val ev = awaitPointerEvent(pass = PointerEventPass.Initial)
                                        val still = ev.changes.any { it.pressed && (it.type == PointerType.Stylus || it.type == PointerType.Eraser) }
                                        stylusTracker.isStylusDown = still
                                        if (still) stylusTracker.lastStylusMs = System.currentTimeMillis()
                                        ev.changes.forEach { if (it.type == PointerType.Touch) it.consume() }
                                    } while (ev.changes.any { it.pressed })
                                    stylusTracker.isStylusDown = false
                                    stylusTracker.lastStylusMs = System.currentTimeMillis()
                                    return@awaitEachGesture
                                }
                            }

                            if (currentTool.isInkTool &&
                                currentStylusOnly &&
                                firstDown.type == PointerType.Touch &&
                                (stylusTracker.isStylusDown || (System.currentTimeMillis() - stylusTracker.lastStylusMs) < 450L)
                            ) {
                                firstDown.consume()
                                do {
                                    val ev = awaitPointerEvent(pass = PointerEventPass.Initial)
                                    ev.changes.forEach { if (it.type == PointerType.Touch) it.consume() }
                                } while (ev.changes.any { it.pressed })
                                return@awaitEachGesture
                            }

                            var wasMultiTouch = false
                            var overlayOwnsMultiTouch = false
                            do {
                                val ev = awaitPointerEvent(pass = PointerEventPass.Initial)
                                val touches = ev.changes.filter { it.pressed && it.type == PointerType.Touch }
                                val countChanged = ev.changes.any { it.pressed != it.previousPressed }
                                if (touches.size >= 2) {
                                    if (!wasMultiTouch) {
                                        val selBounds = OverlayGestureState.selectedItemBoundsInRoot
                                        val coords = containerCoords
                                        if (selBounds != null && coords != null &&
                                            touches.any { selBounds.inflate(44f).contains(coords.localToRoot(it.position)) }
                                        ) {
                                            overlayOwnsMultiTouch = true
                                        }
                                    }
                                    wasMultiTouch = true
                                    if (overlayOwnsMultiTouch) continue

                                    if (!countChanged) {
                                        pageJumpJob?.cancel()
                                        val zoomChange = ev.calculateZoom()
                                        val panChange = ev.calculatePan()
                                        val oldCentroid = ev.calculateCentroid(useCurrent = false)
                                        if (oldCentroid != Offset.Unspecified) {
                                            val oldS = currentScale
                                            val newS = (oldS * zoomChange).coerceIn(MIN_NOTEBOOK_SCALE, MAX_NOTEBOOK_SCALE)
                                            val ratio = newS / oldS
                                            val rawX = currentOffsetX * ratio + oldCentroid.x * (1f - ratio) + panChange.x
                                            val worldAnchorY = currentScrollYNorm + oldCentroid.y / (sheetW * oldS)
                                            val newScrollY = worldAnchorY - (oldCentroid.y + panChange.y) / (sheetW * newS)

                                            scale = newS
                                            offsetX = clampOffsetX(rawX, newS, viewportW)
                                            scrollYNorm = newScrollY.coerceIn(0f, currentMaxScroll)
                                        }
                                    }
                                    ev.changes.forEach { it.consume() }
                                }
                            } while (ev.changes.any { it.pressed })
                        }
                    }
                    .pointerInput(sheetW) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = true, pass = PointerEventPass.Final)
                            val isTouch = down.type == PointerType.Touch
                            val isMousePrimary = down.type == PointerType.Mouse &&
                                    !currentEvent.buttons.isSecondaryPressed &&
                                    !StylusHardwareState.isMouseSecondaryPressed
                            if (!isTouch && !isMousePrimary) return@awaitEachGesture
                            if (currentTool.isInkTool && !currentStylusOnly) return@awaitEachGesture

                            var moved = false
                            val startPos = down.position
                            val slop = viewConfiguration.touchSlop
                            do {
                                val ev = awaitPointerEvent(pass = PointerEventPass.Final)
                                val ch = if (isTouch) {
                                    val touches = ev.changes.filter { it.pressed && it.type == PointerType.Touch }
                                    if (touches.size != 1) break
                                    touches[0]
                                } else {
                                    if (ev.buttons.isSecondaryPressed || StylusHardwareState.isMouseSecondaryPressed) break
                                    ev.changes.firstOrNull { it.id == down.id && it.pressed } ?: break
                                }
                                if (ch.isConsumed) break
                                if (!moved && (ch.position - startPos).getDistance() > slop) moved = true
                                val delta = ch.position - ch.previousPosition
                                if (delta != Offset.Zero) {
                                    pageJumpJob?.cancel()
                                    if (currentScale > 1.001f) {
                                        offsetX = (currentOffsetX + delta.x).coerceIn(-viewportW * (currentScale - 1f), 0f)
                                    }
                                    scrollYNorm = (currentScrollYNorm - delta.y / (sheetW * currentScale))
                                        .coerceIn(0f, currentMaxScroll)
                                    ch.consume()
                                }
                            } while (ev.changes.any { it.pressed })

                            if (!moved && (currentTool == DrawingTool.IMAGE || currentTool == DrawingTool.TEXT)) {
                                selectedItemId = null
                            }
                        }
                    }
            ) {
                val paperLocalH = (viewportH / scale.coerceAtMost(1f)).coerceAtLeast(viewportH)
                val paperLocalHDp = with(density) { paperLocalH.toDp() }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .wrapContentHeight(align = Alignment.Top, unbounded = true)
                            .height(paperLocalHDp)
                            .graphicsLayer {
                                scaleX = scale
                                scaleY = scale
                                translationX = offsetX
                                transformOrigin = TransformOrigin(0f, 0f)
                            }
                            .onGloballyPositioned { paperCoords = it }
                            .background(Color(meta.paperTheme.bgArgb))
                    ) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        drawInfinitePaperBackground(
                            sheetW = sheetW,
                            scrollYPx = scrollYPx,
                            viewportH = viewportH / scale,
                            template = meta.template,
                            paperTheme = meta.paperTheme,
                            showSideEdges = scale < 0.999f
                        )
                    }

                    // Hayalet Slayt Kartı çerçeveleri ve kilitli referans görselleri (tüm not katmanlarının altında)
                    slideCards.forEach { card ->
                        val topPx = card.headerTopNorm * sheetW - scrollYPx
                        val bottomPx = card.bottomNorm * sheetW - scrollYPx
                        if (bottomPx >= -sheetW * 0.6f && topPx <= (viewportH / scale) + sheetW * 0.6f) {
                            key("slide_bg_${card.id}") {
                                GhostSlideCardBackground(
                                    card = card,
                                    sheetW = sheetW,
                                    scrollYPx = scrollYPx,
                                    isDarkPaper = isDarkPaper
                                )
                            }
                        }
                    }

                    drawingConfig.layerOrder.forEach { layer ->
                        when (layer) {
                            ContentLayer.IMAGE -> {
                                imageNotes.forEach { img ->
                                    val topPx = img.yNorm * sheetW - scrollYPx
                                    val bottomPx = (img.yNorm + img.heightNorm) * sheetW - scrollYPx
                                    if (selectedItemId == img.id ||
                                        (bottomPx >= -sheetW * 0.8f && topPx <= (viewportH / scale) + sheetW * 0.8f)
                                    ) {
                                        key(img.id) {
                                            InfiniteOverlayImageBox(
                                                item = img,
                                                sheetW = sheetW,
                                                scrollYPx = scrollYPx,
                                                paperCoordsProvider = { paperCoords },
                                                editable = activeTool == DrawingTool.IMAGE,
                                                selected = activeTool == DrawingTool.IMAGE && selectedItemId == img.id,
                                                onSelect = { selectedItemId = img.id },
                                                onEditCrop = { editingImageCrop = img },
                                                onDuplicate = {
                                                    val (loX, hiX) = computeLooseImageAxisBounds(img.widthNorm * sheetW, sheetW)
                                                    val copy = img.copy(
                                                        id = nextUniqueId(),
                                                        xNorm = ((img.xNorm + 0.04f) * sheetW).coerceIn(loX, hiX) / sheetW,
                                                        yNorm = img.yNorm + 0.04f
                                                    )
                                                    imageNotes = imageNotes + copy
                                                    selectedItemId = copy.id
                                                    pushUndo(NotebookUndoAction.AddImage(copy))
                                                },
                                                onUpdate = { updated ->
                                                    val old = imageNotes.firstOrNull { it.id == updated.id } ?: return@InfiniteOverlayImageBox
                                                    if (old != updated) {
                                                        imageNotes = imageNotes.map { if (it.id == updated.id) updated else it }
                                                        pushUndo(NotebookUndoAction.UpdateImage(old, updated))
                                                    }
                                                },
                                                onDelete = {
                                                    val idx = imageNotes.indexOfFirst { it.id == img.id }
                                                    if (idx >= 0) {
                                                        val removed = imageNotes[idx]
                                                        imageNotes = imageNotes.filterNot { it.id == img.id }
                                                        selectedItemId = null
                                                        pushUndo(NotebookUndoAction.RemoveImage(removed, idx))
                                                    }
                                                }
                                            )
                                        }
                                    }
                                }
                            }

                            ContentLayer.INK -> {
                                val inkGestureMod = if (activeTool.isInkTool) {
                                    Modifier.pointerInput(sheetW) {
                                        awaitEachGesture {
                                            val firstDown = awaitFirstDown(requireUnconsumed = false)
                                            if (firstDown.isConsumed) return@awaitEachGesture
                                            val isStylus = firstDown.type == PointerType.Stylus || firstDown.type == PointerType.Eraser
                                            val isMouse = firstDown.type == PointerType.Mouse
                                            val mouseRightHeld = isMouse && (
                                                    StylusHardwareState.isMouseSecondaryPressed ||
                                                            currentEvent.buttons.isSecondaryPressed
                                                    )
                                            if (currentStylusOnly && !isStylus && !mouseRightHeld) return@awaitEachGesture

                                            val stylusButtonHeld = isStylus && (
                                                    StylusHardwareState.isSideButtonPressed ||
                                                            currentEvent.buttons.isSecondaryPressed ||
                                                            currentEvent.buttons.isTertiaryPressed
                                                    )
                                            val toolNow = if (firstDown.type == PointerType.Eraser || stylusButtonHeld || mouseRightHeld) {
                                                DrawingTool.ERASER
                                            } else currentTool
                                            if (!toolNow.isInkTool) return@awaitEachGesture

                                            fun toWorld(pos: Offset, pressure: Float): NormPoint = NormPoint(
                                                x = (pos.x / sheetW).coerceIn(0f, 1f),
                                                y = (currentScrollYNorm + pos.y / sheetW).coerceAtLeast(0f),
                                                pressure = if (pressure > 0.01f) pressure.coerceIn(0.05f, 1f) else 0.5f
                                            )

                                            if (toolNow == DrawingTool.ERASER) {
                                                val sessionId = nextUniqueId()
                                                firstDown.consume()
                                                eraserCursor = firstDown.position
                                                eraseAtWorld(toWorld(firstDown.position, 0.5f), sessionId)
                                                do {
                                                    val ev = awaitPointerEvent()
                                                    if (!isStylus && ev.changes.count { it.pressed && it.type == PointerType.Touch } >= 2) break
                                                    val ch = ev.changes.firstOrNull { it.id == firstDown.id }
                                                    if (ch != null) {
                                                        if (ch.isConsumed) break
                                                        if (ch.pressed) {
                                                            eraserCursor = ch.position
                                                            ch.historical.forEach { h -> eraseAtWorld(toWorld(h.position, 0.5f), sessionId) }
                                                            eraseAtWorld(toWorld(ch.position, 0.5f), sessionId)
                                                        }
                                                        ch.consume()
                                                    }
                                                } while (ev.changes.any { it.id == firstDown.id && it.pressed })
                                                eraserCursor = null
                                            } else {
                                                val strokeType = if (toolNow == DrawingTool.HIGHLIGHTER) StrokeToolType.HIGHLIGHTER else StrokeToolType.PEN
                                                val pStyle = if (strokeType == StrokeToolType.PEN) currentConfig.penStyle else PenStyle.BALLPOINT
                                                val colorArgb = if (strokeType == StrokeToolType.HIGHLIGHTER) currentHlColor else currentPenColor
                                                val widthNorm = if (strokeType == StrokeToolType.HIGHLIGHTER) currentHlWidth else currentPenWidth

                                                firstDown.consume()
                                                val strokeId = nextUniqueId()
                                                val pts = ArrayList<NormPoint>(64)
                                                val startW = toWorld(firstDown.position, firstDown.pressure)
                                                pts.add(startW)
                                                var lastRaw = firstDown.position
                                                var holdAnchor = firstDown.position
                                                var cancelled = false
                                                var switchedToEraser = false
                                                var lateEraseSession = 0L
                                                var snappedType: RecognizedShapeType? = null
                                                var holdJob: Job? = null

                                                fun scheduleSnap() {
                                                    holdJob?.cancel()
                                                    if (!currentConfig.shapeSnapEnabled || snappedType != null) return
                                                    holdJob = scope.launch {
                                                        delay(500L)
                                                        if (snappedType != null || pts.size < 4) return@launch
                                                        val rec = recognizeInfiniteShape(pts.toList(), strokeType == StrokeToolType.PEN)
                                                        if (rec != null) {
                                                            snappedType = rec.type
                                                            activeStroke = InkStroke(strokeId, strokeType, pStyle, colorArgb, widthNorm, rec.points)
                                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                        }
                                                    }
                                                }

                                                activeStroke = InkStroke(strokeId, strokeType, pStyle, colorArgb, widthNorm, pts.toList())
                                                try {
                                                    do {
                                                        val ev = awaitPointerEvent()
                                                        if (!isStylus && ev.changes.count { it.pressed && it.type == PointerType.Touch } >= 2) {
                                                            cancelled = true
                                                            break
                                                        }
                                                        val ch = ev.changes.firstOrNull { it.id == firstDown.id }
                                                        if (ch != null) {
                                                            if (ch.isConsumed) {
                                                                cancelled = true
                                                                break
                                                            }
                                                            val lateBtn = !switchedToEraser && pts.size <= 5 && (
                                                                    (isStylus && (
                                                                            StylusHardwareState.isSideButtonPressed ||
                                                                                    ev.buttons.isSecondaryPressed ||
                                                                                    ev.buttons.isTertiaryPressed
                                                                            )) ||
                                                                            (isMouse && (
                                                                                    StylusHardwareState.isMouseSecondaryPressed ||
                                                                                            ev.buttons.isSecondaryPressed
                                                                                    ))
                                                                    )
                                                            if (lateBtn) {
                                                                switchedToEraser = true
                                                                lateEraseSession = nextUniqueId()
                                                                cancelled = true
                                                                holdJob?.cancel()
                                                                activeStroke = null
                                                            }
                                                            if (ch.pressed) {
                                                                if (switchedToEraser) {
                                                                    eraserCursor = ch.position
                                                                    ch.historical.forEach { h -> eraseAtWorld(toWorld(h.position, 0.5f), lateEraseSession) }
                                                                    eraseAtWorld(toWorld(ch.position, 0.5f), lateEraseSession)
                                                                    ch.consume()
                                                                    continue
                                                                }
                                                                if (snappedType == RecognizedShapeType.LINE) {
                                                                    val liveEnd = toWorld(ch.position, ch.pressure)
                                                                    activeStroke = InkStroke(strokeId, strokeType, pStyle, colorArgb, widthNorm, buildInfiniteSnappedLine(startW, liveEnd))
                                                                } else if (snappedType == null) {
                                                                    val minPointDist = (1.6f / currentScale.coerceAtLeast(1f)).coerceAtLeast(0.28f)
                                                                    var added = false
                                                                    ch.historical.forEach { h ->
                                                                        if ((h.position - lastRaw).getDistance() >= minPointDist) {
                                                                            pts.add(toWorld(h.position, ch.pressure))
                                                                            lastRaw = h.position
                                                                            added = true
                                                                        }
                                                                    }
                                                                    if ((ch.position - lastRaw).getDistance() >= minPointDist) {
                                                                        pts.add(toWorld(ch.position, ch.pressure))
                                                                        lastRaw = ch.position
                                                                        added = true
                                                                    }
                                                                    if (added) {
                                                                        activeStroke = InkStroke(strokeId, strokeType, pStyle, colorArgb, widthNorm, pts.toList())
                                                                    }
                                                                    val holdSlop = (4.5f / currentScale.coerceAtLeast(0.55f)).coerceIn(0.6f, 9f)
                                                                    if ((ch.position - holdAnchor).getDistance() >= holdSlop) {
                                                                        holdAnchor = ch.position
                                                                        scheduleSnap()
                                                                    }
                                                                }
                                                            }
                                                            ch.consume()
                                                        }
                                                    } while (ev.changes.any { it.id == firstDown.id && it.pressed })
                                                } finally {
                                                    holdJob?.cancel()
                                                    eraserCursor = null
                                                }

                                                val fin = activeStroke
                                                activeStroke = null
                                                if (!cancelled && fin != null && fin.points.isNotEmpty()) {
                                                    strokes = strokes + fin
                                                    pushUndo(NotebookUndoAction.AddStroke(fin))
                                                }
                                            }
                                        }
                                    }
                                } else Modifier

                                Canvas(modifier = Modifier.fillMaxSize().then(inkGestureMod)) {
                                    val visibleTopNorm = scrollYNorm - 0.5f
                                    val visibleBottomNorm = scrollYNorm + (viewportH / (sheetW * scale)) + 0.5f
                                    clipRect(0f, 0f, size.width, size.height) {
                                        withTransform({ translate(top = -scrollYPx) }) {
                                            strokes.forEach { s ->
                                                if (s.tool == StrokeToolType.HIGHLIGHTER &&
                                                    s.points.any { it.y in visibleTopNorm..visibleBottomNorm }
                                                ) drawInkStroke(s, sheetW, sheetW, isDarkPaper, zoomScale = scale, usePathCache = true)
                                            }
                                            activeStroke?.let {
                                                if (it.tool == StrokeToolType.HIGHLIGHTER) {
                                                    drawInkStroke(it, sheetW, sheetW, isDarkPaper, zoomScale = scale, usePathCache = false)
                                                }
                                            }

                                            strokes.forEach { s ->
                                                if (s.tool == StrokeToolType.PEN &&
                                                    s.points.any { it.y in visibleTopNorm..visibleBottomNorm }
                                                ) drawInkStroke(s, sheetW, sheetW, isDarkPaper, zoomScale = scale, usePathCache = true)
                                            }
                                            activeStroke?.let {
                                                if (it.tool == StrokeToolType.PEN) {
                                                    drawInkStroke(it, sheetW, sheetW, isDarkPaper, zoomScale = scale, usePathCache = false)
                                                }
                                            }
                                        }

                                        eraserCursor?.let { center ->
                                            val r = max(8f, drawingConfig.eraserRadiusNorm * sheetW)
                                            val fill = if (drawingConfig.eraserMode == EraserMode.AREA) Color(0x4540C4FF) else Color(0x45FF5252)
                                            val ring = if (drawingConfig.eraserMode == EraserMode.AREA) Color(0xFF40C4FF) else Color(0xFFFF5252)
                                            drawCircle(color = fill, radius = r, center = center)
                                            drawCircle(color = ring, radius = r, center = center, style = Stroke(width = 2.2f / scale.coerceAtLeast(0.55f)))
                                        }
                                    }
                                }
                            }

                            ContentLayer.TEXT -> {
                                textNotes.forEach { note ->
                                    val topPx = note.yNorm * sheetW - scrollYPx
                                    if (topPx >= -sheetW && topPx <= (viewportH / scale) + sheetW * 0.6f) {
                                        key(note.id) {
                                            InfiniteOverlayTextBox(
                                                item = note,
                                                sheetW = sheetW,
                                                scrollYPx = scrollYPx,
                                                editable = activeTool == DrawingTool.TEXT,
                                                selected = activeTool == DrawingTool.TEXT && selectedItemId == note.id,
                                                onSelect = { selectedItemId = note.id },
                                                onEdit = { textEditReq = NotebookTextEditReq(note, note.xNorm, note.yNorm) },
                                                onDuplicate = {
                                                    val copy = note.copy(
                                                        id = nextUniqueId(),
                                                        xNorm = (note.xNorm + 0.04f).coerceIn(0f, (1f - note.widthNorm).coerceAtLeast(0f)),
                                                        yNorm = note.yNorm + 0.04f
                                                    )
                                                    textNotes = textNotes + copy
                                                    selectedItemId = copy.id
                                                    pushUndo(NotebookUndoAction.AddText(copy))
                                                },
                                                onUpdate = { updated ->
                                                    val old = textNotes.firstOrNull { it.id == updated.id } ?: return@InfiniteOverlayTextBox
                                                    if (old != updated) {
                                                        textNotes = textNotes.map { if (it.id == updated.id) updated else it }
                                                        pushUndo(NotebookUndoAction.UpdateText(old, updated))
                                                    }
                                                },
                                                onDelete = {
                                                    val idx = textNotes.indexOfFirst { it.id == note.id }
                                                    if (idx >= 0) {
                                                        val removed = textNotes[idx]
                                                        textNotes = textNotes.filterNot { it.id == note.id }
                                                        selectedItemId = null
                                                        pushUndo(NotebookUndoAction.RemoveText(removed, idx))
                                                    }
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Slayt Kartı başlık şeritleri (çerçeve dışında ince üst şerit, yalnızca tap ile açılır)
                    slideCards.forEach { card ->
                        val topPx = card.headerTopNorm * sheetW - scrollYPx
                        val bottomPx = card.bottomNorm * sheetW - scrollYPx
                        if (bottomPx >= -sheetW * 0.4f && topPx <= (viewportH / scale) + sheetW * 0.4f) {
                            key("slide_hdr_${card.id}") {
                                GhostSlideCardHeader(
                                    card = card,
                                    sheetW = sheetW,
                                    scrollYPx = scrollYPx,
                                    isDarkPaper = isDarkPaper,
                                    onEditCard = { editingSlideCardId = card.id },
                                    onPickReference = {
                                        pendingRefCardId = card.id
                                        referenceImagePickerLauncher.launch("image/*")
                                    },
                                    onToggleReferenceVisible = {
                                        val old = slideCards.firstOrNull { it.id == card.id } ?: return@GhostSlideCardHeader
                                        val updated = old.copy(referenceVisible = !old.referenceVisible)
                                        slideCards = slideCards.map { if (it.id == card.id) updated else it }
                                        pushUndo(NotebookUndoAction.UpdateSlideCard(old, updated))
                                    }
                                )
                            }
                        }
                    }
                    }
                }
            }
        }

        // Üst Çizim & Not Araç Çubuğu (gizlenebilir)
        val restoreTabColorArgb = when (activeTool) {
            DrawingTool.PEN -> penColorArgb
            DrawingTool.HIGHLIGHTER -> highlighterColorArgb
            else -> null
        }

        AnimatedVisibility(
            visible = !isToolbarCollapsed && !showPageGrid,
            enter = slideInVertically(tween(220)) { -it } + fadeIn(tween(180)),
            exit = slideOutVertically(tween(200)) { -it } + fadeOut(tween(150)),
            modifier = Modifier.align(Alignment.TopCenter)
        ) {
            DrawingToolbar(
                activeTool = activeTool,
                drawingConfig = drawingConfig,
                stylusOnly = stylusOnly,
                penColorIdx = safePenColorIdx,
                highlighterColorIdx = safeHlColorIdx,
                penSizeIdx = safePenSizeIdx,
                highlighterSizeIdx = safeHlSizeIdx,
                activeTapeColorArgb = OverlayPalettes.tapeColors[0],
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
                hasStrokesOnCurrentPage = strokes.isNotEmpty() || textNotes.isNotEmpty() || imageNotes.isNotEmpty() || slideCards.isNotEmpty(),
                hasAnyAnnotations = true,
                currentPageIndex = 0,
                pageCount = 1,
                onSelectTool = { activeToolName = it.name },
                onSelectPenStyle = { onUpdateDrawingConfig(drawingConfig.copy(penStyle = it)) },
                onToggleShapeSnap = { onUpdateDrawingConfig(drawingConfig.copy(shapeSnapEnabled = !drawingConfig.shapeSnapEnabled)) },
                onSelectEraserMode = { onUpdateDrawingConfig(drawingConfig.copy(eraserMode = it)) },
                onChangeEraserRadius = { onUpdateDrawingConfig(drawingConfig.copy(eraserRadiusNorm = it)) },
                onOpenLayerOrder = { showLayerDialog = true },
                onToggleStylusOnly = { stylusOnly = !stylusOnly },
                onSelectPenColorSlot = { penColorIdx = it },
                onEditPenColorSlot = { editingColorSlot = false to it },
                onSelectHighlighterColorSlot = { highlighterColorIdx = it },
                onEditHighlighterColorSlot = { editingColorSlot = true to it },
                onSelectPenSizeSlot = { penSizeIdx = it },
                onEditPenSizeSlot = { editingSizeSlot = false to it },
                onSelectHighlighterSizeSlot = { highlighterSizeIdx = it },
                onEditHighlighterSizeSlot = { editingSizeSlot = true to it },
                onSelectTapeColor = {},
                onAddTextCenter = {
                    val (cx, cy) = currentViewCenterNorm()
                    val defaultW = (0.42f / scale.coerceAtLeast(1f)).coerceIn(0.18f, 0.44f)
                    val spawnX = (cx - defaultW * 0.5f).coerceIn(0.03f, (1f - defaultW).coerceAtLeast(0.03f))
                    val spawnY = (cy - 0.04f).coerceAtLeast(0.03f)
                    textEditReq = NotebookTextEditReq(existing = null, xNorm = spawnX, yNorm = spawnY)
                },
                onPickImageForPage = { imagePickerLauncher.launch("image/*") },
                onAddTapeCenter = {},
                onRequestExportPdf = { showExportDialog = true },
                onUndo = { undo() },
                onRedo = { redo() },
                onRequestClearPage = { showClearDialog = true },
                onPrevPage = {},
                onNextPage = {},
                onExitDrawing = onClose,
                exitLabel = "← Çık",
                showTapeTool = false,
                alwaysShowExport = true,
                onOpenPageGrid = { openPageGrid() },
                onAddSlideCard = { addNewSlideCard() },
                onCollapse = { isToolbarCollapsed = true }
            )
        }

        // Araç çubuğu gizliyken üst sağ geri getirme kulakçığı
        AnimatedVisibility(
            visible = isToolbarCollapsed && !showPageGrid,
            enter = slideInVertically(tween(200)) { -it } + fadeIn(tween(180)),
            exit = slideOutVertically(tween(160)) { -it } + fadeOut(tween(120)),
            modifier = Modifier.align(Alignment.TopEnd)
        ) {
            DrawingToolbarRestoreTab(
                activeTool = activeTool,
                activeColorArgb = restoreTabColorArgb,
                onExpand = { isToolbarCollapsed = false }
            )
        }

        // Sağ alt bilgi rozeti
        if (!showPageGrid) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .navigationBarsPadding()
                    .padding(14.dp)
            ) {
                if (scale > 1.05f || scale < 0.95f) {
                    Surface(
                        color = Color.Black.copy(alpha = 0.65f),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.14f)),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.clip(RoundedCornerShape(14.dp)).clickable { scale = 1f; offsetX = 0f }
                    ) {
                        Text(
                            text = "%${(scale * 100f).roundToInt()}",
                            color = Color.White,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                }
                val pageBadgeText = buildString {
                    append(meta.title)
                    if (slideCards.isNotEmpty()) {
                        append(" • ")
                        append(slideCards.size)
                        append(" Slayt")
                    }
                    append(" • Sayfa ")
                    append(activePageIndex + 1)
                    if (pageSlices.size > 1) {
                        append("/")
                        append(pageSlices.size)
                    }
                }
                Surface(
                    color = Color.Black.copy(alpha = 0.62f),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.14f)),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .clickable { openPageGrid() }
                ) {
                    Text(
                        text = pageBadgeText,
                        color = Color.White,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }
            }
        }

        // Çoklu sayfa / bölüm önizleme ızgarası
        AnimatedVisibility(
            visible = showPageGrid,
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(150)),
            modifier = Modifier.fillMaxSize()
        ) {
            NotebookPageGridOverlay(
                meta = meta,
                content = contentSnapshot,
                layerOrder = drawingConfig.layerOrder,
                slices = pageSlices,
                activePageIndex = activePageIndex,
                onSelectSlice = { targetSlice ->
                    showPageGrid = false
                    jumpToPageSlice(targetSlice)
                },
                onSelectSlideCard = { targetCard ->
                    showPageGrid = false
                    jumpToNormY((targetCard.headerTopNorm - 0.04f).coerceAtLeast(0f))
                },
                onRequestMatchWithPdf = {
                    showPageGrid = false
                    showTargetPdfPicker = true
                },
                onClose = { showPageGrid = false }
            )
        }

        // Diyaloglar
        val req = textEditReq
        if (req != null) {
            TextNoteEditorDialog(
                initialNote = req.existing,
                spawnXNorm = req.xNorm,
                spawnYNorm = req.yNorm,
                onDismiss = { textEditReq = null },
                onSave = { saved ->
                    val adjusted = if (req.existing == null && scale > 1.2f) {
                        saved.copy(widthNorm = (saved.widthNorm / scale).coerceIn(0.18f, 0.44f))
                    } else saved
                    if (req.existing == null) {
                        textNotes = textNotes + adjusted
                        pushUndo(NotebookUndoAction.AddText(adjusted))
                    } else {
                        val old = textNotes.firstOrNull { it.id == adjusted.id }
                        textNotes = textNotes.map { if (it.id == adjusted.id) adjusted else it }
                        if (old != null && old != adjusted) pushUndo(NotebookUndoAction.UpdateText(old, adjusted))
                    }
                    selectedItemId = adjusted.id
                    textEditReq = null
                },
                onDelete = if (req.existing != null) { id ->
                    val idx = textNotes.indexOfFirst { it.id == id }
                    if (idx >= 0) {
                        val rem = textNotes[idx]
                        textNotes = textNotes.filterNot { it.id == id }
                        pushUndo(NotebookUndoAction.RemoveText(rem, idx))
                    }
                    selectedItemId = null
                    textEditReq = null
                } else null
            )
        }

        val cropImg = editingImageCrop
        if (cropImg != null) {
            ImageCropAndAdjustDialog(
                item = cropImg,
                pageAspectRatio = 1f,
                onDismiss = { editingImageCrop = null },
                onSave = { updated ->
                    val old = imageNotes.firstOrNull { it.id == updated.id }
                    imageNotes = imageNotes.map { if (it.id == updated.id) updated else it }
                    if (old != null && old != updated) pushUndo(NotebookUndoAction.UpdateImage(old, updated))
                    editingImageCrop = null
                }
            )
        }

        if (showLayerDialog) {
            LayerOrderDialog(
                layerOrder = drawingConfig.layerOrder,
                onUpdateOrder = { onUpdateDrawingConfig(drawingConfig.copy(layerOrder = it)) },
                onDismiss = { showLayerDialog = false }
            )
        }

        val cEdit = editingColorSlot
        if (cEdit != null) {
            val (isHl, slotIdx) = cEdit
            val curColors = if (isHl) drawingConfig.highlighterColors else drawingConfig.penColors
            val defColors = if (isHl) DefaultDrawingPresets.highlighterColors else DefaultDrawingPresets.penColors
            val safeIdx = slotIdx.coerceIn(0, curColors.lastIndex)
            ColorWheelDialog(safeIdx, curColors[safeIdx], defColors[safeIdx], isHl, { editingColorSlot = null }) { newArgb ->
                val updated = curColors.toMutableList().apply { this[safeIdx] = newArgb }
                if (isHl) {
                    onUpdateDrawingConfig(drawingConfig.copy(highlighterColors = updated))
                    highlighterColorIdx = safeIdx
                } else {
                    onUpdateDrawingConfig(drawingConfig.copy(penColors = updated))
                    penColorIdx = safeIdx
                }
                editingColorSlot = null
            }
        }

        val sEdit = editingSizeSlot
        if (sEdit != null) {
            val (isHl, slotIdx) = sEdit
            val curW = if (isHl) drawingConfig.highlighterWidths else drawingConfig.penWidths
            val defW = if (isHl) DefaultDrawingPresets.highlighterWidths else DefaultDrawingPresets.penWidths
            val safeIdx = slotIdx.coerceIn(0, curW.lastIndex)
            StrokeSizeDialog(safeIdx, curW[safeIdx], defW[safeIdx], if (isHl) highlighterColorArgb else penColorArgb, isHl, { editingSizeSlot = null }) { newW ->
                val updated = curW.toMutableList().apply { this[safeIdx] = newW }
                if (isHl) {
                    onUpdateDrawingConfig(drawingConfig.copy(highlighterWidths = updated))
                    highlighterSizeIdx = safeIdx
                } else {
                    onUpdateDrawingConfig(drawingConfig.copy(penWidths = updated))
                    penSizeIdx = safeIdx
                }
                editingSizeSlot = null
            }
        }

        if (showClearDialog) {
            AlertDialog(
                onDismissRequest = { showClearDialog = false },
                title = { Text("Tüm Not Defterini Temizle") },
                text = { Text("Bu sonsuz not defterindeki tüm çizim, metin, görsel ve slayt kartlarını temizlemek istiyor musun? (Geri Al ile kurtarabilirsin)") },
                confirmButton = {
                    Button(
                        onClick = {
                            val old = InfiniteNotebookContent(strokes, textNotes, imageNotes, slideCards)
                            strokes = emptyList(); textNotes = emptyList(); imageNotes = emptyList(); slideCards = emptyList()
                            selectedItemId = null
                            pushUndo(NotebookUndoAction.ClearAll(old))
                            showClearDialog = false
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFD32F2F))
                    ) { Text("Temizle", color = Color.White) }
                },
                dismissButton = { TextButton(onClick = { showClearDialog = false }) { Text("İptal") } }
            )
        }

        val editCard = editingSlideCardId?.let { id -> slideCards.firstOrNull { it.id == id } }
        if (editCard != null) {
            val memberSummary = remember(editCard, strokes, textNotes, imageNotes, slideCards) {
                GhostSlideProjection.findMemberIds(editCard, contentSnapshot) { note ->
                    measureAndroidTextNoteHeightPx(context, note, 1488f) / 1488f
                }
            }
            GhostSlideCardEditorDialog(
                card = editCard,
                memberSummary = memberSummary,
                onDismiss = { editingSlideCardId = null },
                onSave = { updated ->
                    val old = slideCards.firstOrNull { it.id == updated.id }
                    if (old != null && old != updated) {
                        slideCards = slideCards.map { if (it.id == updated.id) updated else it }
                        pushUndo(NotebookUndoAction.UpdateSlideCard(old, updated))
                    }
                    editingSlideCardId = null
                },
                onPickReferenceImage = {
                    pendingRefCardId = editCard.id
                    referenceImagePickerLauncher.launch("image/*")
                },
                onDeleteFrameOnly = {
                    val idx = slideCards.indexOfFirst { it.id == editCard.id }
                    if (idx >= 0) {
                        val removed = slideCards[idx]
                        slideCards = slideCards.filterNot { it.id == editCard.id }
                        pushUndo(NotebookUndoAction.RemoveSlideCard(removed, idx))
                    }
                    editingSlideCardId = null
                },
                onDeleteWithContents = {
                    val idx = slideCards.indexOfFirst { it.id == editCard.id }
                    if (idx >= 0) {
                        val removed = slideCards[idx]
                        val oldStrokes = strokes
                        val oldTexts = textNotes
                        val oldImages = imageNotes
                        val newStrokes = oldStrokes.filterNot { it.id in memberSummary.strokeIds }
                        val newTexts = oldTexts.filterNot { it.id in memberSummary.textNoteIds }
                        val newImages = oldImages.filterNot { it.id in memberSummary.imageNoteIds }
                        slideCards = slideCards.filterNot { it.id == editCard.id }
                        strokes = newStrokes
                        textNotes = newTexts
                        imageNotes = newImages
                        selectedItemId = null
                        OverlayGestureState.clearSelectionBounds()
                        pushUndo(
                            NotebookUndoAction.RemoveSlideCardWithContents(
                                card = removed,
                                index = idx,
                                oldStrokes = oldStrokes,
                                oldTexts = oldTexts,
                                oldImages = oldImages,
                                newStrokes = newStrokes,
                                newTexts = newTexts,
                                newImages = newImages
                            )
                        )
                    }
                    editingSlideCardId = null
                }
            )
        }

        if (showExportDialog) {
            ExportInfiniteNotebookDialog(
                meta = meta,
                content = contentSnapshot,
                layerOrder = drawingConfig.layerOrder,
                onDismiss = { showExportDialog = false },
                onOpenPdf = { uri, title ->
                    showExportDialog = false
                    onOpenExportedPdf(uri, title)
                },
                onRequestMatchWithPdf = {
                    showExportDialog = false
                    showTargetPdfPicker = true
                }
            )
        }

        if (showTargetPdfPicker) {
            TargetPdfPickerDialog(
                recentPdfs = recentPdfs,
                onPickFromDevice = {
                    targetPdfPickerLauncher.launch(arrayOf("application/pdf"))
                },
                onSelectRecent = { pdf ->
                    showTargetPdfPicker = false
                    pendingMatchTargetPdf = Uri.parse(pdf.uriString) to pdf.title
                },
                onDismiss = { showTargetPdfPicker = false }
            )
        }

        val matchTarget = pendingMatchTargetPdf
        if (matchTarget != null) {
            GhostSlidePdfMatchDialog(
                notebookMeta = meta,
                notebookContent = contentSnapshot,
                targetPdfUri = matchTarget.first,
                targetPdfTitle = matchTarget.second,
                layerOrder = drawingConfig.layerOrder,
                onDismiss = { pendingMatchTargetPdf = null },
                onOpenPdfAtPage = { uri, title, pageIdx ->
                    pendingMatchTargetPdf = null
                    onOpenPdfAtPage(uri, title, pageIdx)
                },
                onOpenExportedPdf = { uri, title ->
                    pendingMatchTargetPdf = null
                    onOpenExportedPdf(uri, title)
                }
            )
        }
    }
}

private fun DrawScope.drawInfinitePaperBackground(
    sheetW: Float,
    scrollYPx: Float,
    viewportH: Float,
    template: NotebookTemplate,
    paperTheme: NotebookPaperTheme,
    showSideEdges: Boolean = false
) {
    val lineColor = Color(paperTheme.lineArgb)
    val accentColor = Color(paperTheme.accentArgb)
    val step = sheetW * 0.042f
    val firstLineY = -(scrollYPx % step)

    when (template) {
        NotebookTemplate.BLANK -> Unit
        NotebookTemplate.LINED -> {
            var y = firstLineY
            while (y <= viewportH) {
                if (y >= 0f) drawLine(lineColor, Offset(sheetW * 0.03f, y), Offset(sheetW * 0.97f, y), 1.2f)
                y += step
            }
            drawLine(accentColor, Offset(sheetW * 0.12f, 0f), Offset(sheetW * 0.12f, viewportH), 1.8f)
        }
        NotebookTemplate.GRID -> {
            var x = step
            while (x < sheetW) { drawLine(lineColor, Offset(x, 0f), Offset(x, viewportH), 1.1f); x += step }
            var y = firstLineY
            while (y <= viewportH) {
                if (y >= 0f) drawLine(lineColor, Offset(0f, y), Offset(sheetW, y), 1.1f)
                y += step
            }
        }
        NotebookTemplate.DOTTED -> {
            var y = firstLineY
            while (y <= viewportH) {
                if (y >= 0f) {
                    var x = step
                    while (x < sheetW) { drawCircle(lineColor, radius = 1.8f, center = Offset(x, y)); x += step }
                }
                y += step
            }
        }
        NotebookTemplate.CORNELL -> {
            val cueX = sheetW * 0.28f
            drawLine(accentColor, Offset(cueX, 0f), Offset(cueX, viewportH), 1.8f)
            var y = firstLineY
            while (y <= viewportH) {
                if (y >= 0f) drawLine(lineColor, Offset(cueX + sheetW * 0.02f, y), Offset(sheetW * 0.97f, y), 1.2f)
                y += step
            }
        }
    }

    val pageStridePx = sheetW * 1.343f
    var pageIdx = max(1, (scrollYPx / pageStridePx).toInt())
    while (true) {
        val screenY = pageIdx * pageStridePx - scrollYPx
        if (screenY > viewportH) break
        if (screenY >= 0f) {
            drawLine(
                color = accentColor.copy(alpha = 0.28f),
                start = Offset(0f, screenY),
                end = Offset(sheetW, screenY),
                strokeWidth = 1.4f,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 10f), 0f)
            )
        }
        pageIdx++
    }

    if (showSideEdges) {
        val edgeColor = if (paperTheme == NotebookPaperTheme.DARK) {
            Color.White.copy(alpha = 0.14f)
        } else {
            Color.Black.copy(alpha = 0.14f)
        }
        drawLine(edgeColor, Offset(0.75f, 0f), Offset(0.75f, viewportH), 1.5f)
        drawLine(edgeColor, Offset(sheetW - 0.75f, 0f), Offset(sheetW - 0.75f, viewportH), 1.5f)
    }
}

private data class NotebookPinchRef(
    val span: Float,
    val angleRad: Double,
    val midWorld: Offset,
    val state: ImageLiveTransform
)

private data class NotebookCornerSession(
    val startRect: ImageRectPx,
    val rotationDeg: Float,
    val corner: ImageResizeCorner,
    val grabOffsetWorld: Offset,
    val aspect: Float
)

@Composable
private fun InfiniteOverlayImageBox(
    item: ImageNoteItem,
    sheetW: Float,
    scrollYPx: Float,
    paperCoordsProvider: () -> LayoutCoordinates?,
    editable: Boolean,
    selected: Boolean,
    onSelect: () -> Unit,
    onEditCrop: () -> Unit,
    onDuplicate: () -> Unit,
    onUpdate: (ImageNoteItem) -> Unit,
    onDelete: () -> Unit
) {
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val padPx = with(density) { NOTEBOOK_HANDLE_PAD_DP.toPx() }
    val knobGapPx = with(density) { NOTEBOOK_KNOB_GAP_DP.toPx() }
    val minVisiblePx = with(density) { 36.dp.toPx() }

    val minW = sheetW * 0.08f
    val minH = sheetW * 0.06f
    val maxW = sheetW * 2.0f
    val maxH = sheetW * 2.5f

    var bitmap by remember(item.filePath, item.cropLeft, item.cropTop, item.cropRight, item.cropBottom) {
        mutableStateOf<Bitmap?>(null)
    }
    LaunchedEffect(item.filePath, item.cropLeft, item.cropTop, item.cropRight, item.cropBottom) {
        bitmap = withContext(Dispatchers.IO) { loadCroppedOverlayBitmap(item) }
    }

    val aspect = resolveImageAspectRatio(bitmap, item, sheetW, sheetW)
    val savedW = (item.widthNorm * sheetW).coerceAtLeast(1f)
    val savedH = (item.heightNorm * sheetW).coerceAtLeast(1f)
    val (baseW, baseH) = computeProportionalImageSize(savedW, aspect, minW, minH, maxW, maxH)
    val baseX = item.xNorm * sheetW + (savedW - baseW) * 0.5f
    val baseY = item.yNorm * sheetW + (savedH - baseH) * 0.5f
    val baseTransform = ImageLiveTransform(
        x = baseX,
        y = baseY,
        width = baseW,
        height = baseH,
        rotationDeg = normalizeAngleDeg(item.rotationDeg)
    )

    var liveTransform by remember(item.id) { mutableStateOf<ImageLiveTransform?>(null) }
    var contentCenterRoot by remember(item.id) { mutableStateOf(Offset.Zero) }
    var bodyCoords by remember(item.id) { mutableStateOf<LayoutCoordinates?>(null) }
    var wasSnapped by remember(item.id) { mutableStateOf(false) }
    var activeCornerSession by remember(item.id) { mutableStateOf<NotebookCornerSession?>(null) }

    val activeTransform = liveTransform ?: baseTransform
    val liveW = activeTransform.width
    val liveH = activeTransform.height
    val (minX, maxX) = computeLooseImageAxisBounds(liveW, sheetW, minVisibleDpPx = minVisiblePx)
    val minY = computeLooseImageAxisBounds(liveH, sheetW, minVisibleDpPx = minVisiblePx).first
    val liveX = activeTransform.x.coerceIn(minX, maxX)
    val liveY = activeTransform.y.coerceAtLeast(minY) - scrollYPx
    val liveRot = normalizeAngleDeg(activeTransform.rotationDeg)

    val latestItem by rememberUpdatedState(item)
    val latestOnUpdate by rememberUpdatedState(onUpdate)
    val latestAspect by rememberUpdatedState(aspect)
    val latestBaseTransform by rememberUpdatedState(baseTransform)
    val latestScrollYPx by rememberUpdatedState(scrollYPx)
    val latestPaperCoordsProvider by rememberUpdatedState(paperCoordsProvider)

    fun toWorldPos(localPos: Offset): Offset? {
        val paperC = latestPaperCoordsProvider()
        val bodyC = bodyCoords
        if (paperC != null && bodyC != null && paperC.isAttached && bodyC.isAttached) {
            val paperPos = paperC.localPositionOf(bodyC, localPos)
            return Offset(paperPos.x, paperPos.y + latestScrollYPx)
        }
        return null
    }

    fun toRootPos(localPos: Offset): Offset? {
        val bodyC = bodyCoords
        return if (bodyC != null && bodyC.isAttached) bodyC.localToRoot(localPos) else null
    }

    val rad = Math.toRadians(liveRot.toDouble())
    val cosR = cos(rad).toFloat()
    val sinR = sin(rad).toFloat()
    val rotBoundW = abs(liveW * cosR) + abs(liveH * sinR)
    val rotBoundH = abs(liveW * sinR) + abs(liveH * cosR)
    val outerW = rotBoundW + padPx * 2f
    val outerH = rotBoundH + padPx * 2f
    val centerX = liveX + liveW * 0.5f
    val centerY = liveY + liveH * 0.5f

    DisposableEffect(selected, item.id) {
        onDispose { if (selected) OverlayGestureState.clearSelectionBounds(item.id) }
    }

    val gestureMod = if (editable) {
        Modifier.pointerInput(item.id, sheetW) {
            awaitEachGesture {
                val firstDown = awaitFirstDown(requireUnconsumed = false)
                firstDown.consume()
                onSelect()

                val startBase = latestBaseTransform
                val downRoot = toRootPos(firstDown.position) ?: firstDown.position
                val slop = viewConfiguration.touchSlop

                var moved = false
                var usedMulti = false
                var singleAnchorWorld: Offset? = null
                var pinchRef: NotebookPinchRef? = null
                var current = startBase

                do {
                    val ev = awaitPointerEvent()
                    val pressed = ev.changes.filter { it.pressed }
                    val countChanged = ev.changes.any { it.pressed != it.previousPressed }
                    if (pressed.size >= 2) {
                        usedMulti = true
                        moved = true
                        val p0 = toWorldPos(pressed[0].position)
                        val p1 = toWorldPos(pressed[1].position)
                        if (p0 != null && p1 != null) {
                            val span = hypot(p1.x - p0.x, p1.y - p0.y)
                            val angle = atan2((p1.y - p0.y).toDouble(), (p1.x - p0.x).toDouble())
                            val mid = Offset((p0.x + p1.x) * 0.5f, (p0.y + p1.y) * 0.5f)
                            if (pinchRef == null || countChanged) {
                                pinchRef = NotebookPinchRef(
                                    span = span.coerceAtLeast(16f),
                                    angleRad = angle,
                                    midWorld = mid,
                                    state = current
                                )
                            } else {
                                val ref = pinchRef!!
                                val zoomFactor = (span / ref.span).coerceIn(0.1f, 10f)
                                val angleDeltaDeg = Math.toDegrees(angle - ref.angleRad).toFloat()
                                val panDelta = mid - ref.midWorld
                                val (nw, nh) = computeProportionalImageSize(
                                    desiredWidthPx = ref.state.width * zoomFactor,
                                    aspectRatio = latestAspect,
                                    minWidthPx = minW,
                                    minHeightPx = minH,
                                    maxWidthPx = maxW,
                                    maxHeightPx = maxH
                                )
                                val refCx = ref.state.x + ref.state.width * 0.5f
                                val refCy = ref.state.y + ref.state.height * 0.5f
                                val (loX, hiX) = computeLooseImageAxisBounds(nw, sheetW, minVisibleDpPx = minVisiblePx)
                                val loY = computeLooseImageAxisBounds(nh, sheetW, minVisibleDpPx = minVisiblePx).first
                                current = ImageLiveTransform(
                                    x = (refCx + panDelta.x - nw * 0.5f).coerceIn(loX, hiX),
                                    y = (refCy + panDelta.y - nh * 0.5f).coerceAtLeast(loY),
                                    width = nw,
                                    height = nh,
                                    rotationDeg = normalizeAngleDeg(ref.state.rotationDeg + angleDeltaDeg)
                                )
                                liveTransform = current
                            }
                        }
                        ev.changes.forEach { it.consume() }
                    } else if (pressed.size == 1 && !usedMulti) {
                        val ch = pressed[0]
                        val curRoot = toRootPos(ch.position) ?: ch.position
                        if (!moved && (curRoot - downRoot).getDistance() > slop) {
                            moved = true
                            singleAnchorWorld = toWorldPos(ch.position)
                        }
                        if (!countChanged && moved) {
                            val curWorld = toWorldPos(ch.position)
                            val anchor = singleAnchorWorld ?: curWorld.also { singleAnchorWorld = it }
                            if (curWorld != null && anchor != null) {
                                val delta = curWorld - anchor
                                val (loX, hiX) = computeLooseImageAxisBounds(startBase.width, sheetW, minVisibleDpPx = minVisiblePx)
                                val loY = computeLooseImageAxisBounds(startBase.height, sheetW, minVisibleDpPx = minVisiblePx).first
                                current = startBase.copy(
                                    x = (startBase.x + delta.x).coerceIn(loX, hiX),
                                    y = (startBase.y + delta.y).coerceAtLeast(loY)
                                )
                                liveTransform = current
                            }
                        }
                        ch.consume()
                    }
                } while (ev.changes.any { it.pressed })

                if (moved) {
                    val cur = latestItem
                    val (loX, hiX) = computeLooseImageAxisBounds(current.width, sheetW, minVisibleDpPx = minVisiblePx)
                    val loY = computeLooseImageAxisBounds(current.height, sheetW, minVisibleDpPx = minVisiblePx).first
                    val nx = current.x.coerceIn(loX, hiX) / sheetW
                    val ny = current.y.coerceAtLeast(loY) / sheetW
                    val finalRot = snapCardinalAngle(current.rotationDeg).first
                    liveTransform = null
                    latestOnUpdate(
                        cur.copy(
                            xNorm = nx,
                            yNorm = ny,
                            widthNorm = current.width / sheetW,
                            heightNorm = current.height / sheetW,
                            rotationDeg = finalRot
                        )
                    )
                } else {
                    liveTransform = null
                }
            }
        }
    } else Modifier

    Box(
        modifier = Modifier
            .offset { IntOffset((centerX - outerW * 0.5f).roundToInt(), (centerY - outerH * 0.5f).roundToInt()) }
            .unboundedExactSize(outerW, outerH)
            .onGloballyPositioned { if (selected) OverlayGestureState.updateSelectionBounds(item.id, it.boundsInRoot()) }
    ) {
        Box(
            modifier = Modifier
                .align(Alignment.Center)
                .unboundedExactSize(liveW, liveH)
                .graphicsLayer { rotationZ = liveRot }
                .onGloballyPositioned { coords ->
                    bodyCoords = coords
                    contentCenterRoot = coords.boundsInRoot().center
                }
                .then(
                    if (selected) Modifier.border(2.dp, Color(0xFF40C4FF), RoundedCornerShape(4.dp))
                    else if (editable) Modifier.border(1.dp, Color.Gray.copy(alpha = 0.4f), RoundedCornerShape(4.dp))
                    else Modifier
                )
                .then(gestureMod)
        ) {
            val bmp = bitmap
            if (bmp != null) {
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize().alpha(item.opacity.coerceIn(0.15f, 1f))
                )
            }
        }
        if (selected) {
            ImageResizeCorner.entries.forEach { corner ->
                val cornerOff = rotateLocalDeltaToParent(
                    Offset(corner.sx * liveW * 0.5f, corner.sy * liveH * 0.5f),
                    liveRot
                )
                ImageCornerResizeHandle(
                    handleKey = item.id to corner,
                    color = Color(0xFF40C4FF),
                    containerCoordsProvider = paperCoordsProvider,
                    onResizeStart = { downPaperPos ->
                        val downWorld = Offset(downPaperPos.x, downPaperPos.y + latestScrollYPx)
                        val start = liveTransform ?: latestBaseTransform
                        val startRect = ImageRectPx(start.x, start.y, start.width, start.height)
                        val startCenter = Offset(startRect.x + startRect.width * 0.5f, startRect.y + startRect.height * 0.5f)
                        val startCornerWorld = startCenter + rotateLocalDeltaToParent(
                            Offset(corner.sx * startRect.width * 0.5f, corner.sy * startRect.height * 0.5f),
                            start.rotationDeg
                        )
                        activeCornerSession = NotebookCornerSession(
                            startRect = startRect,
                            rotationDeg = start.rotationDeg,
                            corner = corner,
                            grabOffsetWorld = downWorld - startCornerWorld,
                            aspect = latestAspect
                        )
                    },
                    onResizeMove = { curPaperPos ->
                        val session = activeCornerSession ?: return@ImageCornerResizeHandle
                        val curWorld = Offset(curPaperPos.x, curPaperPos.y + latestScrollYPx)
                        val resized = computeCornerResizeRect(
                            startRect = session.startRect,
                            rotationDeg = session.rotationDeg,
                            corner = session.corner,
                            draggedCornerPos = curWorld - session.grabOffsetWorld,
                            aspectRatio = session.aspect,
                            minWidthPx = minW,
                            minHeightPx = minH,
                            maxWidthPx = maxW,
                            maxHeightPx = maxH
                        )
                        val (loX, hiX) = computeLooseImageAxisBounds(resized.width, sheetW, minVisibleDpPx = minVisiblePx)
                        val loY = computeLooseImageAxisBounds(resized.height, sheetW, minVisibleDpPx = minVisiblePx).first
                        liveTransform = ImageLiveTransform(
                            x = resized.x.coerceIn(loX, hiX),
                            y = resized.y.coerceAtLeast(loY),
                            width = resized.width,
                            height = resized.height,
                            rotationDeg = session.rotationDeg
                        )
                    },
                    onResizeEnd = {
                        val finalT = liveTransform
                        activeCornerSession = null
                        liveTransform = null
                        if (finalT != null) {
                            val (loX, hiX) = computeLooseImageAxisBounds(finalT.width, sheetW, minVisibleDpPx = minVisiblePx)
                            val loY = computeLooseImageAxisBounds(finalT.height, sheetW, minVisibleDpPx = minVisiblePx).first
                            latestOnUpdate(
                                latestItem.copy(
                                    xNorm = finalT.x.coerceIn(loX, hiX) / sheetW,
                                    yNorm = finalT.y.coerceAtLeast(loY) / sheetW,
                                    widthNorm = finalT.width / sheetW,
                                    heightNorm = finalT.height / sheetW,
                                    rotationDeg = normalizeAngleDeg(finalT.rotationDeg)
                                )
                            )
                        }
                    },
                    modifier = Modifier
                        .align(Alignment.Center)
                        .offset { IntOffset(cornerOff.x.roundToInt(), cornerOff.y.roundToInt()) }
                )
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 6.dp).wrapContentWidth(unbounded = true)
            ) {
                MiniHandleButton("✂ Kırp", Color(0xE61565C0)) { onEditCrop() }
                MiniHandleButton("⧉", Color(0xE637474F)) { onDuplicate() }
                MiniHandleButton("✕", Color(0xE6C62828)) { onDelete() }
            }

            val knobOffX = (-sinR * (liveH * 0.5f + knobGapPx)).roundToInt()
            val knobOffY = (cosR * (liveH * 0.5f + knobGapPx)).roundToInt()
            FreeRotateKnob(
                centerInRootProvider = { contentCenterRoot },
                onRotateDelta = { delta ->
                    val base = latestBaseTransform
                    val (snapped, isCardinal) = snapCardinalAngle(base.rotationDeg + delta)
                    if (isCardinal && !wasSnapped) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    wasSnapped = isCardinal
                    liveTransform = base.copy(rotationDeg = snapped)
                },
                onRotateFinished = {
                    val finalRot = snapCardinalAngle((liveTransform ?: latestBaseTransform).rotationDeg).first
                    liveTransform = null
                    wasSnapped = false
                    latestOnUpdate(latestItem.copy(rotationDeg = finalRot))
                },
                modifier = Modifier
                    .align(Alignment.Center)
                    .offset { IntOffset(knobOffX, knobOffY) }
            )
        }
    }
}

@Composable
private fun InfiniteOverlayTextBox(
    item: TextNoteItem,
    sheetW: Float,
    scrollYPx: Float,
    editable: Boolean,
    selected: Boolean,
    onSelect: () -> Unit,
    onEdit: () -> Unit,
    onDuplicate: () -> Unit,
    onUpdate: (TextNoteItem) -> Unit,
    onDelete: () -> Unit
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val padPx = with(density) { NOTEBOOK_HANDLE_PAD_DP.toPx() }
    val knobGapPx = with(density) { NOTEBOOK_KNOB_GAP_DP.toPx() }

    val latestItem by rememberUpdatedState(item)
    val latestOnUpdate by rememberUpdatedState(onUpdate)

    var dragDx by remember(item.id) { mutableFloatStateOf(0f) }
    var dragDy by remember(item.id) { mutableFloatStateOf(0f) }
    var resizeDw by remember(item.id) { mutableFloatStateOf(0f) }
    var pinchScale by remember(item.id) { mutableFloatStateOf(1f) }
    var rotDelta by remember(item.id) { mutableFloatStateOf(0f) }
    var measuredH by remember(item.id) { mutableFloatStateOf(64f) }
    var contentCenterRoot by remember(item.id) { mutableStateOf(Offset.Zero) }
    var wasSnapped by remember(item.id) { mutableStateOf(false) }
    var lastTapMs by remember(item.id) { mutableLongStateOf(0L) }

    val liveW = ((item.widthNorm * sheetW + resizeDw) * pinchScale).coerceIn(sheetW * 0.14f, sheetW * 0.94f)
    val liveH = measuredH.coerceAtLeast(28f)
    val liveX = (item.xNorm * sheetW + dragDx).coerceIn(0f, (sheetW - liveW).coerceAtLeast(0f))
    val liveY = (item.yNorm * sheetW + dragDy).coerceAtLeast(0f) - scrollYPx
    val liveRot = normalizeAngleDeg(item.rotationDeg + rotDelta)
    val latestLiveRot by rememberUpdatedState(liveRot)

    val rad = Math.toRadians(liveRot.toDouble())
    val cosR = cos(rad).toFloat()
    val sinR = sin(rad).toFloat()
    val rotBoundW = abs(liveW * cosR) + abs(liveH * sinR)
    val rotBoundH = abs(liveW * sinR) + abs(liveH * cosR)
    val outerW = rotBoundW + padPx * 2f
    val outerH = rotBoundH + padPx * 2f
    val centerX = liveX + liveW * 0.5f
    val centerY = liveY + liveH * 0.5f

    val fontSizeSp = with(density) { (item.fontSizeNorm * pinchScale * sheetW).coerceIn(9f, 110f).toSp() }
    val fontFamily = remember(item.fontId) { CustomFontStore.resolveComposeFontFamily(context, item.fontId) }

    DisposableEffect(selected, item.id) {
        onDispose { if (selected) OverlayGestureState.selectedItemBoundsInRoot = null }
    }

    val gestureMod = if (editable) {
        Modifier.pointerInput(item.id, sheetW) {
            awaitEachGesture {
                val firstDown = awaitFirstDown(requireUnconsumed = false)
                firstDown.consume()
                onSelect()

                var moved = false
                var usedMulti = false
                val startPos = firstDown.position
                val slop = viewConfiguration.touchSlop

                do {
                    val ev = awaitPointerEvent()
                    val pressed = ev.changes.filter { it.pressed }
                    val countChanged = ev.changes.any { it.pressed != it.previousPressed }
                    if (pressed.size >= 2) {
                        usedMulti = true; moved = true
                        if (!countChanged) {
                            pinchScale = (pinchScale * ev.calculateZoom()).coerceIn(0.45f, 3.0f)
                            rotDelta += ev.calculateRotation()
                            val pParent = rotateLocalDeltaToParent(ev.calculatePan(), latestLiveRot)
                            dragDx += pParent.x; dragDy += pParent.y
                        }
                        ev.changes.forEach { it.consume() }
                    } else if (pressed.size == 1 && !usedMulti) {
                        val ch = pressed[0]
                        if (!moved && (ch.position - startPos).getDistance() > slop) moved = true
                        if (!countChanged && moved) {
                            val dParent = rotateLocalDeltaToParent(ch.position - ch.previousPosition, latestLiveRot)
                            dragDx += dParent.x; dragDy += dParent.y
                        }
                        ch.consume()
                    }
                } while (ev.changes.any { it.pressed })

                if (!moved && !usedMulti) {
                    val now = System.currentTimeMillis()
                    if (now - lastTapMs < 320L) {
                        lastTapMs = 0L
                        onEdit()
                    } else lastTapMs = now
                } else if (moved) {
                    val cur = latestItem
                    val newW = ((cur.widthNorm * sheetW * pinchScale) / sheetW).coerceIn(0.14f, 0.94f)
                    val newFs = (cur.fontSizeNorm * pinchScale).coerceIn(0.012f, 0.075f)
                    val nx = ((cur.xNorm * sheetW + dragDx) / sheetW).coerceIn(0f, (1f - newW).coerceAtLeast(0f))
                    val ny = ((cur.yNorm * sheetW + dragDy) / sheetW).coerceAtLeast(0f)
                    val finalRot = snapCardinalAngle(cur.rotationDeg + rotDelta).first
                    dragDx = 0f; dragDy = 0f; pinchScale = 1f; rotDelta = 0f
                    latestOnUpdate(cur.copy(xNorm = nx, yNorm = ny, widthNorm = newW, fontSizeNorm = newFs, rotationDeg = finalRot))
                }
            }
        }
    } else Modifier

    Box(
        modifier = Modifier
            .offset { IntOffset((centerX - outerW * 0.5f).roundToInt(), (centerY - outerH * 0.5f).roundToInt()) }
            .size(with(density) { outerW.toDp() }, with(density) { outerH.toDp() })
            .onGloballyPositioned { if (selected) OverlayGestureState.selectedItemBoundsInRoot = it.boundsInRoot() }
    ) {
        val bg = if (item.bgColorArgb != 0) Color(item.bgColorArgb) else Color.Transparent
        Box(
            modifier = Modifier
                .align(Alignment.Center)
                .width(with(density) { liveW.toDp() })
                .onGloballyPositioned {
                    contentCenterRoot = it.boundsInRoot().center
                    measuredH = it.size.height.toFloat().coerceAtLeast(24f)
                }
                .graphicsLayer { rotationZ = liveRot }
                .clip(RoundedCornerShape(6.dp))
                .background(bg)
                .then(
                    if (selected) Modifier.border(2.dp, Color(0xFF40C4FF), RoundedCornerShape(6.dp))
                    else if (editable) Modifier.border(1.dp, Color.Gray.copy(alpha = 0.4f), RoundedCornerShape(6.dp))
                    else Modifier
                )
                .then(gestureMod)
                .padding(horizontal = 6.dp, vertical = 4.dp)
        ) {
            Text(
                text = item.text,
                color = Color(item.colorArgb),
                fontFamily = fontFamily,
                fontSize = fontSizeSp,
                fontWeight = if (item.bold) FontWeight.Bold else FontWeight.Normal,
                fontStyle = if (item.italic) FontStyle.Italic else FontStyle.Normal,
                textDecoration = if (item.underline) TextDecoration.Underline else TextDecoration.None,
                textAlign = item.alignment.toCompose(),
                lineHeight = fontSizeSp * 1.24f,
                modifier = Modifier.fillMaxWidth()
            )
        }
        if (selected) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 6.dp).wrapContentWidth(unbounded = true)
            ) {
                MiniHandleButton("✎ Düzenle", Color(0xE61E88E5)) { onEdit() }
                MiniHandleButton("⧉", Color(0xE637474F)) { onDuplicate() }
                MiniHandleButton("✕", Color(0xE6C62828)) { onDelete() }
            }

            val knobOffX = (-sinR * (liveH * 0.5f + knobGapPx)).roundToInt()
            val knobOffY = (cosR * (liveH * 0.5f + knobGapPx)).roundToInt()
            FreeRotateKnob(
                centerInRootProvider = { contentCenterRoot },
                onRotateDelta = { delta ->
                    val (snapped, isCardinal) = snapCardinalAngle(latestItem.rotationDeg + delta)
                    if (isCardinal && !wasSnapped) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    wasSnapped = isCardinal
                    rotDelta = snapped - latestItem.rotationDeg
                },
                onRotateFinished = {
                    val finalRot = snapCardinalAngle(latestItem.rotationDeg + rotDelta).first
                    rotDelta = 0f; wasSnapped = false
                    latestOnUpdate(latestItem.copy(rotationDeg = finalRot))
                },
                modifier = Modifier
                    .align(Alignment.Center)
                    .offset { IntOffset(knobOffX, knobOffY) }
            )

            val crOffX = (cosR * (liveW * 0.5f)).roundToInt()
            val crOffY = (sinR * (liveW * 0.5f)).roundToInt()
            CornerResizeHandle(
                color = Color(0xFF40C4FF),
                onDrag = { dx, dy ->
                    val localD = rotateParentDeltaToLocal(Offset(dx, dy), latestLiveRot)
                    resizeDw += localD.x
                },
                onDragEnd = {
                    val cur = latestItem
                    val nw = ((cur.widthNorm * sheetW + resizeDw) / sheetW).coerceIn(0.14f, 0.94f)
                    resizeDw = 0f
                    latestOnUpdate(cur.copy(widthNorm = nw))
                },
                modifier = Modifier
                    .align(Alignment.Center)
                    .offset { IntOffset(crOffX, crOffY) }
            )
        }
    }
}

private enum class NotebookExportMode {
    SMART_A4,
    SLIDE_CARDS
}

@Composable
private fun ExportInfiniteNotebookDialog(
    meta: InfiniteNotebookMeta,
    content: InfiniteNotebookContent,
    layerOrder: List<ContentLayer>,
    onDismiss: () -> Unit,
    onOpenPdf: (Uri, String) -> Unit,
    onRequestMatchWithPdf: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val hasSlideCards = content.slideCards.isNotEmpty()
    val hasAnyReferenceImage = remember(content.slideCards) {
        content.slideCards.any { !it.referenceImagePath.isNullOrBlank() }
    }
    var exportMode by remember(hasSlideCards) {
        mutableStateOf(if (hasSlideCards) NotebookExportMode.SLIDE_CARDS else NotebookExportMode.SMART_A4)
    }
    var includeReferenceImages by remember { mutableStateOf(false) }
    var includePaperTemplate by remember { mutableStateOf(true) }
    var isExporting by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var result by remember { mutableStateOf<ToolResult?>(null) }

    AlertDialog(
        onDismissRequest = { if (!isExporting) onDismiss() },
        containerColor = Color(0xFF1C1D24),
        titleContentColor = Color.White,
        title = {
            Text(
                text = if (hasSlideCards) "PDF Olarak Dışa Aktar" else "Akıllı PDF Olarak Dışa Aktar",
                fontWeight = FontWeight.Bold,
                fontSize = 18.sp
            )
        },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                val finished = result
                if (finished != null) {
                    Text(finished.summary, color = Color(0xFF7CE2A6), fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    Spacer(modifier = Modifier.height(6.dp))
                    Text("Konum: ${finished.displayLocation}", color = Color(0xFFB4B4BE), fontSize = 12.sp)
                } else {
                    if (hasSlideCards) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            FilterChip(
                                selected = exportMode == NotebookExportMode.SLIDE_CARDS,
                                enabled = !isExporting,
                                onClick = { exportMode = NotebookExportMode.SLIDE_CARDS },
                                label = { Text("Slayt Kartları (${content.slideCards.size})", fontSize = 12.sp) },
                                modifier = Modifier.weight(1f)
                            )
                            FilterChip(
                                selected = exportMode == NotebookExportMode.SMART_A4,
                                enabled = !isExporting,
                                onClick = { exportMode = NotebookExportMode.SMART_A4 },
                                label = { Text("Akıllı A4", fontSize = 12.sp) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                    }

                    if (exportMode == NotebookExportMode.SLIDE_CARDS && hasSlideCards) {
                        Text(
                            text = "Slayt kartları numara sırasına göre her kart ayrı PDF sayfası olacak şekilde dışa aktarılır.",
                            color = Color(0xFFB4B4BE),
                            fontSize = 13.sp
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = !isExporting) { includePaperTemplate = !includePaperTemplate },
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = includePaperTemplate,
                                enabled = !isExporting,
                                onCheckedChange = { includePaperTemplate = it }
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Kağıt şablonunu uygula", color = Color(0xFFDADAE4), fontSize = 13.sp)
                        }
                        if (hasAnyReferenceImage) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(enabled = !isExporting) { includeReferenceImages = !includeReferenceImages },
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = includeReferenceImages,
                                    enabled = !isExporting,
                                    onCheckedChange = { includeReferenceImages = it }
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Referans görselleri dahil et", color = Color(0xFFDADAE4), fontSize = 13.sp)
                            }
                        }
                        if (onRequestMatchWithPdf != null) {
                            Spacer(modifier = Modifier.height(10.dp))
                            OutlinedButton(
                                enabled = !isExporting,
                                onClick = onRequestMatchWithPdf,
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, Color(0xFF40C4FF).copy(alpha = 0.55f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = "🔗 Gerçek PDF ile Eşleştir ve Aktar",
                                    color = Color(0xFF80D8FF),
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    } else {
                        Text(
                            text = "Sonsuz defterin A4 sayfalarına dönüştürülürken sayfa sınırına denk gelen yazılar, çizimler ve görseller otomatik algılanır; kesim noktası boşluğa kaydırılarak hiçbir içerik ortadan bölünmez.",
                            color = Color(0xFFB4B4BE),
                            fontSize = 13.sp
                        )
                    }

                    if (errorText != null) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(errorText!!, color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
                    }
                    if (isExporting) {
                        Spacer(modifier = Modifier.height(14.dp))
                        LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)))
                    }
                }
            }
        },
        confirmButton = {
            val finished = result
            if (finished != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (finished.uri != null && finished.uri.scheme == "content") {
                        TextButton(onClick = {
                            runCatching {
                                val intent = Intent(Intent.ACTION_SEND).apply {
                                    type = finished.mimeType
                                    putExtra(Intent.EXTRA_STREAM, finished.uri)
                                    putExtra(Intent.EXTRA_SUBJECT, finished.title)
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                context.startActivity(Intent.createChooser(intent, "PDF Paylaş"))
                            }
                        }) { Text("Paylaş") }
                    }
                    if (finished.uri != null) {
                        Button(onClick = { onOpenPdf(finished.uri, finished.title) }) { Text("Hemen Aç") }
                    }
                }
            } else {
                Button(
                    enabled = !isExporting,
                    onClick = {
                        errorText = null
                        isExporting = true
                        progress = 0f
                        scope.launch {
                            runCatching {
                                if (exportMode == NotebookExportMode.SLIDE_CARDS && hasSlideCards) {
                                    GhostSlidePdfExporter.exportSlideCardsPdf(
                                        context = context,
                                        meta = meta,
                                        content = content,
                                        layerOrder = layerOrder,
                                        includeReferenceImages = includeReferenceImages,
                                        includePaperTemplate = includePaperTemplate
                                    ) { d, t ->
                                        progress = if (t > 0) d.toFloat() / t else 0f
                                    }
                                } else {
                                    InfiniteNotebookPdfExporter.exportSmartPdf(context, meta, content, layerOrder) { d, t ->
                                        progress = if (t > 0) d.toFloat() / t else 0f
                                    }
                                }
                            }.onSuccess { res ->
                                isExporting = false
                                result = res
                            }.onFailure { err ->
                                isExporting = false
                                errorText = err.localizedMessage ?: "PDF oluşturulamadı."
                            }
                        }
                    }
                ) {
                    Text(
                        if (exportMode == NotebookExportMode.SLIDE_CARDS && hasSlideCards) "Slayt PDF Oluştur"
                        else "Akıllı PDF Oluştur"
                    )
                }
            }
        },
        dismissButton = {
            if (!isExporting) TextButton(onClick = onDismiss) { Text("Kapat") }
        }
    )
}

// =========================================================================
// 5. Sonsuz Not Defteri Çoklu Sayfa / Slayt Kartı Önizleme Izgarası
// =========================================================================

private enum class NotebookGridTab {
    A4_PAGES,
    SLIDE_CARDS
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NotebookPageGridOverlay(
    meta: InfiniteNotebookMeta,
    content: InfiniteNotebookContent,
    layerOrder: List<ContentLayer>,
    slices: List<NotebookPageSlice>,
    activePageIndex: Int,
    onSelectSlice: (NotebookPageSlice) -> Unit,
    onSelectSlideCard: (GhostSlideCard) -> Unit,
    onRequestMatchWithPdf: (() -> Unit)? = null,
    onClose: () -> Unit
) {
    val safeSlices = remember(slices) {
        if (slices.isNotEmpty()) slices
        else listOf(NotebookPageSlice(0, 0f, InfiniteNotebookPdfExporter.USABLE_HEIGHT_NORM))
    }
    val sortedSlideCards = remember(content.slideCards) {
        content.slideCards.sortedDeterministic()
    }
    val hasSlides = sortedSlideCards.isNotEmpty()
    var activeTab by remember(hasSlides) {
        mutableStateOf(if (hasSlides) NotebookGridTab.SLIDE_CARDS else NotebookGridTab.A4_PAGES)
    }
    val safeActiveIdx = activePageIndex.coerceIn(0, safeSlices.lastIndex)

    // Önizleme bitmap önbelleği yalnızca ızgara açıkken yaşar ve içerik/tema/katman değişiminde yenilenir.
    val thumbCache = remember(meta, content, layerOrder) {
        object : LruCache<Int, Bitmap>(16 * 1024) {
            override fun sizeOf(key: Int, value: Bitmap): Int =
                (value.allocationByteCount / 1024).coerceAtLeast(1)
        }
    }
    val slideThumbCache = remember(meta, content, layerOrder) {
        object : LruCache<Long, Bitmap>(16 * 1024) {
            override fun sizeOf(key: Long, value: Bitmap): Int =
                (value.allocationByteCount / 1024).coerceAtLeast(1)
        }
    }
    DisposableEffect(thumbCache, slideThumbCache) {
        onDispose {
            thumbCache.evictAll()
            slideThumbCache.evictAll()
        }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF121216))
    ) {
        val defaultCols = when {
            maxWidth >= 700.dp -> 4
            maxWidth >= 460.dp -> 3
            else -> 2
        }
        val columnOptions = if (maxWidth >= 520.dp) listOf(2, 3, 4, 5) else listOf(2, 3, 4)
        var columnCount by rememberSaveable { mutableIntStateOf(defaultCols) }
        val safeCols = columnCount.coerceIn(columnOptions.first(), columnOptions.last())
        val initialFirstIdx = (safeActiveIdx - safeCols).coerceAtLeast(0)
        val gridState = rememberLazyGridState(initialFirstVisibleItemIndex = initialFirstIdx)

        Scaffold(
            containerColor = Color(0xFF121216),
            topBar = {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = Color(0xFF1A1B20),
                        titleContentColor = Color.White
                    ),
                    navigationIcon = {
                        TextButton(onClick = onClose) {
                            Text("←", color = Color.White, fontSize = 20.sp)
                        }
                    },
                    title = {
                        Column {
                            Text(
                                text = if (activeTab == NotebookGridTab.SLIDE_CARDS && hasSlides) "Slayt Kartları" else "Sayfa Önizleme",
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = if (activeTab == NotebookGridTab.SLIDE_CARDS && hasSlides) {
                                    "${sortedSlideCards.size} slayt kartı • Numara sırasına göre"
                                } else {
                                    "${safeSlices.size} sayfa • Şu an ${safeActiveIdx + 1}. sayfadasın"
                                },
                                fontSize = 11.sp,
                                color = Color(0xFF9E9EA8),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    },
                    actions = {
                        columnOptions.forEach { cols ->
                            val selected = safeCols == cols
                            Surface(
                                color = if (selected) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.08f),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier
                                    .padding(horizontal = 3.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { columnCount = cols }
                            ) {
                                Text(
                                    text = "$cols",
                                    color = if (selected) MaterialTheme.colorScheme.onPrimary else Color.White,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp,
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp)
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                    }
                )
            }
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (hasSlides) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilterChip(
                            selected = activeTab == NotebookGridTab.SLIDE_CARDS,
                            onClick = { activeTab = NotebookGridTab.SLIDE_CARDS },
                            label = { Text("Slaytlar (${sortedSlideCards.size})", fontSize = 12.sp) }
                        )
                        FilterChip(
                            selected = activeTab == NotebookGridTab.A4_PAGES,
                            onClick = { activeTab = NotebookGridTab.A4_PAGES },
                            label = { Text("A4 Sayfalar (${safeSlices.size})", fontSize = 12.sp) }
                        )
                        if (onRequestMatchWithPdf != null) {
                            Spacer(modifier = Modifier.weight(1f))
                            FilledTonalButton(
                                onClick = onRequestMatchWithPdf,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Text("PDF ile Eşleştir", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }

                if (activeTab == NotebookGridTab.SLIDE_CARDS && hasSlides) {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(safeCols.coerceAtMost(3)),
                        contentPadding = PaddingValues(14.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(
                            items = sortedSlideCards,
                            key = { it.id }
                        ) { card ->
                            NotebookSlideGridCell(
                                meta = meta,
                                content = content,
                                layerOrder = layerOrder,
                                card = card,
                                thumbCache = slideThumbCache,
                                onClick = { onSelectSlideCard(card) }
                            )
                        }
                    }
                } else {
                    LazyVerticalGrid(
                        state = gridState,
                        columns = GridCells.Fixed(safeCols),
                        contentPadding = PaddingValues(14.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(
                            items = safeSlices,
                            key = { it.pageIndex }
                        ) { slice ->
                            NotebookPageGridCell(
                                meta = meta,
                                content = content,
                                layerOrder = layerOrder,
                                slice = slice,
                                isCurrent = slice.pageIndex == safeActiveIdx,
                                thumbCache = thumbCache,
                                onClick = { onSelectSlice(slice) }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NotebookSlideGridCell(
    meta: InfiniteNotebookMeta,
    content: InfiniteNotebookContent,
    layerOrder: List<ContentLayer>,
    card: GhostSlideCard,
    thumbCache: LruCache<Long, Bitmap>,
    onClick: () -> Unit
) {
    val context = LocalContext.current
    var thumb by remember(thumbCache, card.id, card.aspectRatio, card.referenceImagePath, card.referenceOpacity, card.referenceVisible) {
        mutableStateOf(thumbCache.get(card.id))
    }

    LaunchedEffect(thumbCache, card.id, card.aspectRatio, card.referenceImagePath, card.referenceOpacity, card.referenceVisible) {
        if (thumb == null) {
            val rendered = withContext(Dispatchers.Default) {
                GhostSlidePdfExporter.renderSlideCardBitmap(
                    context = context,
                    meta = meta,
                    content = content,
                    card = card,
                    layerOrder = layerOrder,
                    widthPx = 440,
                    includeReferenceImage = true,
                    includePaperTemplate = true
                )
            }
            thumbCache.put(card.id, rendered)
            thumb = rendered
        }
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = Color(0xFF1D1F26)),
        border = BorderStroke(1.dp, Color(0xFF80D8FF).copy(alpha = 0.28f)),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        Column(
            modifier = Modifier.padding(6.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(card.safeAspectRatio)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(meta.paperTheme.bgArgb)),
                contentAlignment = Alignment.Center
            ) {
                val bmp = thumb
                if (bmp != null) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = "Slayt #${card.slideNumber}",
                        contentScale = ContentScale.FillBounds,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    CircularProgressIndicator(
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = if (card.label.isNotBlank()) "Slayt #${card.slideNumber} • ${card.label}" else "Slayt #${card.slideNumber}",
                color = Color(0xFFE3F2FD),
                fontWeight = FontWeight.SemiBold,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun NotebookPageGridCell(
    meta: InfiniteNotebookMeta,
    content: InfiniteNotebookContent,
    layerOrder: List<ContentLayer>,
    slice: NotebookPageSlice,
    isCurrent: Boolean,
    thumbCache: LruCache<Int, Bitmap>,
    onClick: () -> Unit
) {
    val context = LocalContext.current
    var thumb by remember(thumbCache, slice.pageIndex, slice.topNorm, slice.bottomNorm) {
        mutableStateOf(thumbCache.get(slice.pageIndex))
    }

    LaunchedEffect(thumbCache, slice.pageIndex, slice.topNorm, slice.bottomNorm) {
        if (thumb == null) {
            val rendered = withContext(Dispatchers.Default) {
                InfiniteNotebookPdfExporter.renderPageSliceBitmap(
                    context = context,
                    meta = meta,
                    content = content,
                    layerOrder = layerOrder,
                    slice = slice,
                    widthPx = 384
                )
            }
            thumbCache.put(slice.pageIndex, rendered)
            thumb = rendered
        }
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = Color(0xFF1D1F26)),
        border = if (isCurrent) {
            BorderStroke(2.5.dp, MaterialTheme.colorScheme.primary)
        } else {
            BorderStroke(1.dp, Color.White.copy(alpha = 0.08f))
        },
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        Column(
            modifier = Modifier.padding(6.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(InfiniteNotebookPdfExporter.A4_ASPECT_RATIO)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(meta.paperTheme.bgArgb)),
                contentAlignment = Alignment.Center
            ) {
                val bmp = thumb
                if (bmp != null) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = "Sayfa ${slice.pageIndex + 1}",
                        contentScale = ContentScale.FillBounds,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    CircularProgressIndicator(
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(20.dp)
                    )
                }
                if (isCurrent) {
                    Surface(
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.92f),
                        shape = RoundedCornerShape(6.dp),
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(5.dp)
                    ) {
                        Text(
                            text = "Aktif",
                            color = MaterialTheme.colorScheme.onPrimary,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "Sayfa ${slice.pageIndex + 1}",
                color = if (isCurrent) MaterialTheme.colorScheme.primary else Color(0xFFD0D0DA),
                fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Medium,
                fontSize = 12.sp
            )
        }
    }
}
