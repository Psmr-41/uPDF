package com.example.tippdf

import android.content.Context
import android.graphics.Canvas as AndroidCanvas
import android.graphics.DashPathEffect
import android.graphics.Paint as AndroidPaint
import android.graphics.RectF
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// =========================================================================
// 1. Kenar Boşluğu Veri Modelleri ve Sabitler
// =========================================================================

internal const val PAGE_MARGIN_MIN_RATIO = 0f
internal const val PAGE_MARGIN_MAX_RATIO = 1.0f
private const val PAGE_MARGIN_EPSILON = 0.001f

enum class MarginPaperTemplate(val label: String) {
    BLANK("Düz"),
    LINED("Çizgili"),
    GRID("Kareli"),
    DOTTED("Noktalı");

    companion object {
        fun fromName(name: String?): MarginPaperTemplate =
            entries.firstOrNull { it.name == name } ?: BLANK
    }
}

enum class MarginPaperTone(val label: String) {
    AUTO("Otomatik"),
    CREAM("Krem");

    companion object {
        fun fromName(name: String?): MarginPaperTone =
            entries.firstOrNull { it.name == name } ?: AUTO
    }
}

enum class MarginPreset(
    val label: String,
    val left: Float,
    val right: Float,
    val top: Float,
    val bottom: Float
) {
    NONE("Kapalı", 0f, 0f, 0f, 0f),
    RIGHT_COLUMN("Sağ Sütun", 0f, 0.45f, 0f, 0f),
    BOTTOM_NOTES("Alt Alan", 0f, 0f, 0f, 0.40f),
    RIGHT_AND_BOTTOM("Sağ + Alt", 0f, 0.40f, 0f, 0.35f),
    FRAME("Çerçeve", 0.25f, 0.25f, 0.25f, 0.25f);

    fun matches(config: PageMarginConfig): Boolean =
        abs(config.left - left) < 0.01f &&
                abs(config.right - right) < 0.01f &&
                abs(config.top - top) < 0.01f &&
                abs(config.bottom - bottom) < 0.01f
}

data class PageMarginConfig(
    val left: Float = 0f,
    val right: Float = 0f,
    val top: Float = 0f,
    val bottom: Float = 0f,
    val template: MarginPaperTemplate = MarginPaperTemplate.BLANK,
    val paperTone: MarginPaperTone = MarginPaperTone.AUTO
) {
    val sanitized: PageMarginConfig
        get() {
            val l = sanitizeMarginRatio(left)
            val r = sanitizeMarginRatio(right)
            val t = sanitizeMarginRatio(top)
            val b = sanitizeMarginRatio(bottom)
            return if (l == 0f && r == 0f && t == 0f && b == 0f) {
                NONE
            } else {
                copy(left = l, right = r, top = t, bottom = b)
            }
        }

    val hasExpansion: Boolean
        get() = left > PAGE_MARGIN_EPSILON ||
                right > PAGE_MARGIN_EPSILON ||
                top > PAGE_MARGIN_EPSILON ||
                bottom > PAGE_MARGIN_EPSILON

    val scaleX: Float get() = 1f + left.coerceAtLeast(0f) + right.coerceAtLeast(0f)
    val scaleY: Float get() = 1f + top.coerceAtLeast(0f) + bottom.coerceAtLeast(0f)

    val xPdfMin: Float get() = -left.coerceAtLeast(0f)
    val xPdfMax: Float get() = 1f + right.coerceAtLeast(0f)
    val yPdfMin: Float get() = -top.coerceAtLeast(0f)
    val yPdfMax: Float get() = 1f + bottom.coerceAtLeast(0f)

    val xPdfRange: ClosedFloatingPointRange<Float> get() = xPdfMin..xPdfMax
    val yPdfRange: ClosedFloatingPointRange<Float> get() = yPdfMin..yPdfMax

    fun expandedAspectRatio(pdfAspectRatio: Float): Float {
        val safePdfAspect = pdfAspectRatio.coerceIn(0.15f, 6.0f)
        return (safePdfAspect * (scaleX / scaleY)).coerceIn(0.10f, 10.0f)
    }

    fun semanticallyEquals(other: PageMarginConfig): Boolean {
        val a = sanitized
        val b = other.sanitized
        if (!a.hasExpansion && !b.hasExpansion) return true
        return abs(a.left - b.left) < PAGE_MARGIN_EPSILON &&
                abs(a.right - b.right) < PAGE_MARGIN_EPSILON &&
                abs(a.top - b.top) < PAGE_MARGIN_EPSILON &&
                abs(a.bottom - b.bottom) < PAGE_MARGIN_EPSILON &&
                a.template == b.template &&
                a.paperTone == b.paperTone
    }

    companion object {
        val NONE = PageMarginConfig()

        fun sanitizeMarginRatio(raw: Float): Float {
            if (!raw.isFinite()) return 0f
            val clamped = raw.coerceIn(PAGE_MARGIN_MIN_RATIO, PAGE_MARGIN_MAX_RATIO)
            return if (clamped < PAGE_MARGIN_EPSILON) 0f else (clamped * 1000f).roundToInt() / 1000f
        }
    }
}

data class DocumentPageMargins(
    val defaultMargin: PageMarginConfig = PageMarginConfig.NONE,
    val pageOverrides: Map<Int, PageMarginConfig> = emptyMap()
) {
    fun normalized(): DocumentPageMargins {
        val cleanDefault = defaultMargin.sanitized
        val cleanOverrides = LinkedHashMap<Int, PageMarginConfig>()
        pageOverrides.entries
            .filter { it.key >= 0 }
            .sortedBy { it.key }
            .forEach { (pageIdx, cfg) ->
                val sanitized = cfg.sanitized
                if (!sanitized.semanticallyEquals(cleanDefault)) {
                    cleanOverrides[pageIdx] = sanitized
                }
            }
        return DocumentPageMargins(
            defaultMargin = cleanDefault,
            pageOverrides = cleanOverrides
        )
    }

    fun effectiveMarginForPage(pageIndex: Int): PageMarginConfig =
        (pageOverrides[pageIndex] ?: defaultMargin).sanitized

    fun hasPageOverride(pageIndex: Int): Boolean {
        val ov = pageOverrides[pageIndex] ?: return false
        return !ov.semanticallyEquals(defaultMargin)
    }

    val overridePageCount: Int
        get() = normalized().pageOverrides.size

    fun isEmpty(): Boolean {
        val norm = normalized()
        return !norm.defaultMargin.hasExpansion && norm.pageOverrides.isEmpty()
    }

    fun hasAnyExpansion(): Boolean {
        val norm = normalized()
        return norm.defaultMargin.hasExpansion || norm.pageOverrides.values.any { it.hasExpansion }
    }

    fun expandedPageCount(totalPages: Int): Int {
        if (totalPages <= 0) return 0
        var count = 0
        for (i in 0 until totalPages) {
            if (effectiveMarginForPage(i).hasExpansion) count++
        }
        return count
    }

    companion object {
        val EMPTY = DocumentPageMargins()
    }
}

// =========================================================================
// 2. Saf Kotlin Koordinat Eşleme ve Dışa Aktarma Geometrisi
// =========================================================================

data class MarginCanvasMetrics(
    val expW: Float,
    val expH: Float,
    val pdfW: Float,
    val pdfH: Float,
    val pdfOriginX: Float,
    val pdfOriginY: Float
) {
    val pdfAspect: Float
        get() = if (pdfH > 0.0001f) pdfW / pdfH else 1f
}

data class MarginExportGeometry(
    val expPtW: Int,
    val expPtH: Int,
    val expBmpW: Int,
    val expBmpH: Int,
    val pdfBmpW: Int,
    val pdfBmpH: Int,
    val pdfOriginX: Float,
    val pdfOriginY: Float,
    val hasExpansion: Boolean
)

object PageMarginTransform {
    const val DEFAULT_EXPORT_MAX_LONG_EDGE_PX = 2200

    fun canvasMetrics(
        expW: Float,
        expH: Float,
        margin: PageMarginConfig
    ): MarginCanvasMetrics {
        val safeExpW = expW.coerceAtLeast(1f)
        val safeExpH = expH.coerceAtLeast(1f)
        val m = margin.sanitized
        if (!m.hasExpansion) {
            return MarginCanvasMetrics(
                expW = safeExpW,
                expH = safeExpH,
                pdfW = safeExpW,
                pdfH = safeExpH,
                pdfOriginX = 0f,
                pdfOriginY = 0f
            )
        }
        val pdfW = (safeExpW / m.scaleX).coerceAtLeast(1f)
        val pdfH = (safeExpH / m.scaleY).coerceAtLeast(1f)
        return MarginCanvasMetrics(
            expW = safeExpW,
            expH = safeExpH,
            pdfW = pdfW,
            pdfH = pdfH,
            pdfOriginX = pdfW * m.left,
            pdfOriginY = pdfH * m.top
        )
    }

    /**
     * PDF-sabit normalize koordinatını ([-left..1+right], [-top..1+bottom])
     * genişletilmiş tuval normalize koordinatına ([0..1], [0..1]) eşler.
     */
    fun pdfNormToExpandedNorm(
        xPdf: Float,
        yPdf: Float,
        margin: PageMarginConfig
    ): Pair<Float, Float> {
        val m = margin.sanitized
        val u = (xPdf + m.left) / m.scaleX
        val v = (yPdf + m.top) / m.scaleY
        return u to v
    }

    /**
     * Genişletilmiş tuval normalize koordinatını ([0..1], [0..1])
     * PDF-sabit normalize koordinatına ([-left..1+right], [-top..1+bottom]) eşler.
     */
    fun expandedNormToPdfNorm(
        uExp: Float,
        vExp: Float,
        margin: PageMarginConfig
    ): Pair<Float, Float> {
        val m = margin.sanitized
        val xPdf = uExp * m.scaleX - m.left
        val yPdf = vExp * m.scaleY - m.top
        return xPdf to yPdf
    }

    fun pdfNormToExpandedPx(
        xPdf: Float,
        yPdf: Float,
        metrics: MarginCanvasMetrics
    ): Pair<Float, Float> =
        (metrics.pdfOriginX + xPdf * metrics.pdfW) to (metrics.pdfOriginY + yPdf * metrics.pdfH)

    fun expandedPxToPdfNorm(
        xPx: Float,
        yPx: Float,
        metrics: MarginCanvasMetrics,
        margin: PageMarginConfig,
        clampToExpandedCanvas: Boolean = true
    ): Pair<Float, Float> {
        val rawX = (xPx - metrics.pdfOriginX) / metrics.pdfW
        val rawY = (yPx - metrics.pdfOriginY) / metrics.pdfH
        if (!clampToExpandedCanvas) return rawX to rawY
        val m = margin.sanitized
        return rawX.coerceIn(m.xPdfMin, m.xPdfMax) to rawY.coerceIn(m.yPdfMin, m.yPdfMax)
    }

    /**
     * PDF dışa aktarmada çıktı sayfa nokta boyutunu ve bellek tavanlı (~2200 px) bitmap
     * boyutlarını hesaplar. Genişletme yoksa mevcut 1800 px ölçeğini birebir korur.
     */
    fun computeExportGeometry(
        pdfWidthPt: Int,
        pdfHeightPt: Int,
        margin: PageMarginConfig,
        maxLongEdgePx: Int = DEFAULT_EXPORT_MAX_LONG_EDGE_PX
    ): MarginExportGeometry {
        val safePtW = pdfWidthPt.coerceAtLeast(1)
        val safePtH = pdfHeightPt.coerceAtLeast(1)
        val m = margin.sanitized
        val safeCap = maxLongEdgePx.coerceAtLeast(400)

        if (!m.hasExpansion) {
            val scale = (1800f / max(safePtW, safePtH).toFloat()).coerceIn(1f, 2.6f)
            val bmpW = (safePtW * scale).roundToInt().coerceAtLeast(1)
            val bmpH = (safePtH * scale).roundToInt().coerceAtLeast(1)
            return MarginExportGeometry(
                expPtW = safePtW,
                expPtH = safePtH,
                expBmpW = bmpW,
                expBmpH = bmpH,
                pdfBmpW = bmpW,
                pdfBmpH = bmpH,
                pdfOriginX = 0f,
                pdfOriginY = 0f,
                hasExpansion = false
            )
        }

        val expPtW = (safePtW * m.scaleX).roundToInt().coerceAtLeast(safePtW)
        val expPtH = (safePtH * m.scaleY).roundToInt().coerceAtLeast(safePtH)
        val longPt = max(expPtW, expPtH).toFloat().coerceAtLeast(1f)
        val rawScale = (safeCap.toFloat() / longPt).coerceAtMost(2.6f)
        // Büyük PDF sayfalarında bile uzun kenar safeCap tavanını asla aşmasın
        val scale = min(rawScale, safeCap.toFloat() / longPt).coerceAtLeast(0.1f)

        val expBmpW = (expPtW * scale).roundToInt().coerceIn(1, safeCap)
        val expBmpH = (expPtH * scale).roundToInt().coerceIn(1, safeCap)
        val pdfBmpW = (expBmpW.toFloat() / m.scaleX).roundToInt().coerceIn(1, expBmpW)
        val pdfBmpH = (expBmpH.toFloat() / m.scaleY).roundToInt().coerceIn(1, expBmpH)
        val pdfOriginX = (expBmpW.toFloat() / m.scaleX) * m.left
        val pdfOriginY = (expBmpH.toFloat() / m.scaleY) * m.top

        return MarginExportGeometry(
            expPtW = expPtW,
            expPtH = expPtH,
            expBmpW = expBmpW,
            expBmpH = expBmpH,
            pdfBmpW = pdfBmpW,
            pdfBmpH = pdfBmpH,
            pdfOriginX = pdfOriginX,
            pdfOriginY = pdfOriginY,
            hasExpansion = true
        )
    }

    /**
     * Bir sayfadaki mevcut çizim/metin/görsel/bant notlarından herhangi birinin
     * verilen kenar boşluğu sınırlarının dışına taşıp taşmadığını kontrol eder.
     */
    fun hasAnnotationsOutsideMargin(
        annotations: DocumentAnnotations,
        pageIndex: Int,
        margin: PageMarginConfig
    ): Boolean {
        val m = margin.sanitized
        val xMin = m.xPdfMin - 0.005f
        val xMax = m.xPdfMax + 0.005f
        val yMin = m.yPdfMin - 0.005f
        val yMax = m.yPdfMax + 0.005f

        annotations.strokesByPage[pageIndex].orEmpty().forEach { s ->
            if (s.points.any { it.x < xMin || it.x > xMax || it.y < yMin || it.y > yMax }) {
                return true
            }
        }
        annotations.textNotesByPage[pageIndex].orEmpty().forEach { n ->
            if (n.xNorm < xMin || n.xNorm + n.widthNorm > xMax || n.yNorm < yMin || n.yNorm > yMax) {
                return true
            }
        }
        annotations.imageNotesByPage[pageIndex].orEmpty().forEach { img ->
            if (img.xNorm < xMin || img.xNorm + img.widthNorm > xMax ||
                img.yNorm < yMin || img.yNorm + img.heightNorm > yMax
            ) {
                return true
            }
        }
        annotations.studyTapesByPage[pageIndex].orEmpty().forEach { tp ->
            if (tp.xNorm < xMin || tp.xNorm + tp.widthNorm > xMax ||
                tp.yNorm < yMin || tp.yNorm + tp.heightNorm > yMax
            ) {
                return true
            }
        }
        return false
    }
}

// =========================================================================
// 3. İzole ve SHA-256 Tabanlı Depolama (pdf_margins/margin_<sha256>.json)
// =========================================================================

object PageMarginStore {
    const val STORAGE_DIR_NAME = "pdf_margins"

    fun storageFileName(uriString: String): String = "margin_${sha256Hex(uriString)}.json"

    internal fun fileForUri(context: Context, uriString: String): File {
        val dir = File(context.filesDir, STORAGE_DIR_NAME).apply { mkdirs() }
        return File(dir, storageFileName(uriString))
    }

    private fun encodeConfig(cfg: PageMarginConfig): Map<String, Any?> {
        val s = cfg.sanitized
        return LinkedHashMap<String, Any?>().apply {
            put("l", s.left.toDouble())
            put("r", s.right.toDouble())
            put("t", s.top.toDouble())
            put("b", s.bottom.toDouble())
            if (s.template != MarginPaperTemplate.BLANK) {
                put("tpl", s.template.name)
            }
            if (s.paperTone != MarginPaperTone.AUTO) {
                put("tn", s.paperTone.name)
            }
        }
    }

    private fun decodeConfig(obj: Map<String, Any?>?): PageMarginConfig {
        if (obj == null) return PageMarginConfig.NONE
        return PageMarginConfig(
            left = obj.jsonFloat("l", 0f),
            right = obj.jsonFloat("r", 0f),
            top = obj.jsonFloat("t", 0f),
            bottom = obj.jsonFloat("b", 0f),
            template = MarginPaperTemplate.fromName(obj.jsonStr("tpl", MarginPaperTemplate.BLANK.name)),
            paperTone = MarginPaperTone.fromName(obj.jsonStr("tn", MarginPaperTone.AUTO.name))
        ).sanitized
    }

    fun serializeToJsonString(doc: DocumentPageMargins): String {
        val norm = doc.normalized()
        val pagesObj = LinkedHashMap<String, Any?>()
        norm.pageOverrides.entries
            .sortedBy { it.key }
            .forEach { (pageIdx, cfg) ->
                pagesObj[pageIdx.toString()] = encodeConfig(cfg)
            }
        val root = LinkedHashMap<String, Any?>().apply {
            put("v", 1)
            put("default", encodeConfig(norm.defaultMargin))
            if (pagesObj.isNotEmpty()) {
                put("pages", pagesObj)
            }
        }
        return SimpleJsonCodec.encode(root)
    }

    @Suppress("UNCHECKED_CAST")
    fun deserializeFromJsonString(rawJson: String): DocumentPageMargins {
        val root = SimpleJsonCodec.decodeStrict(rawJson) as? Map<String, Any?>
            ?: return DocumentPageMargins.EMPTY
        val defaultCfg = decodeConfig(root["default"] as? Map<String, Any?>)
        val overrides = LinkedHashMap<Int, PageMarginConfig>()
        (root["pages"] as? Map<String, Any?>)?.forEach { (key, rawEntry) ->
            val pageIdx = key.toIntOrNull() ?: return@forEach
            if (pageIdx < 0) return@forEach
            val obj = rawEntry as? Map<String, Any?> ?: return@forEach
            overrides[pageIdx] = decodeConfig(obj)
        }
        return DocumentPageMargins(
            defaultMargin = defaultCfg,
            pageOverrides = overrides
        ).normalized()
    }

    /**
     * Gerçek atomik kayıt: hedef dosya önce silinmeden doğrudan `tmpFile.renameTo(file)` denenir;
     * yalnızca `false` dönerse `copyTo(file, overwrite = true)` + `tmpFile.delete()` fallback'i çalışır.
     * Tüm kenar boşlukları sıfırsa mevcut dosya diskten temizlenir.
     */
    fun saveToFile(file: File, snapshot: DocumentPageMargins) {
        val norm = snapshot.normalized()
        if (norm.isEmpty()) {
            if (file.exists()) file.delete()
            return
        }
        file.parentFile?.mkdirs()
        val jsonText = serializeToJsonString(norm)
        val tmpFile = File(file.parentFile, "${file.name}.tmp")
        tmpFile.writeText(jsonText, Charsets.UTF_8)
        if (!tmpFile.renameTo(file)) {
            tmpFile.copyTo(file, overwrite = true)
            tmpFile.delete()
        }
    }

    fun loadFromFile(file: File): DocumentPageMargins {
        if (!file.exists() || file.length() == 0L) return DocumentPageMargins.EMPTY
        return runCatching {
            deserializeFromJsonString(file.readText(Charsets.UTF_8))
        }.getOrDefault(DocumentPageMargins.EMPTY)
    }

    suspend fun load(context: Context, uriString: String): DocumentPageMargins =
        withContext(Dispatchers.IO) {
            loadFromFile(fileForUri(context, uriString))
        }

    suspend fun save(context: Context, uriString: String, snapshot: DocumentPageMargins) =
        withContext(Dispatchers.IO) {
            runCatching {
                saveToFile(fileForUri(context, uriString), snapshot)
            }
        }
}

// =========================================================================
// 4. Compose Durum Yönetimi (120 ms Debounced + Dispose Flush)
// =========================================================================

private val marginFlushScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

@Stable
class PageMarginState(
    private val appContext: Context,
    private val uriString: String,
    private val scope: CoroutineScope
) {
    var defaultMargin by mutableStateOf(PageMarginConfig.NONE)
        private set

    private val pageOverrides = mutableStateMapOf<Int, PageMarginConfig>()
    private var saveJob: Job? = null
    private var mutationVersion: Long = 0L
    private var persistedVersion: Long = 0L

    val overridePageCount: Int
        get() = pageOverrides.count { (_, v) -> !v.semanticallyEquals(defaultMargin) }

    fun effectiveMargin(pageIndex: Int): PageMarginConfig =
        (pageOverrides[pageIndex] ?: defaultMargin).sanitized

    fun hasPageOverride(pageIndex: Int): Boolean {
        val ov = pageOverrides[pageIndex] ?: return false
        return !ov.semanticallyEquals(defaultMargin)
    }

    fun hasAnyExpansion(): Boolean =
        defaultMargin.hasExpansion || pageOverrides.values.any { it.hasExpansion }

    fun snapshot(): DocumentPageMargins = DocumentPageMargins(
        defaultMargin = defaultMargin,
        pageOverrides = HashMap(pageOverrides)
    ).normalized()

    fun setPageMargin(pageIndex: Int, config: PageMarginConfig) {
        if (pageIndex < 0) return
        val sanitized = config.sanitized
        if (sanitized.semanticallyEquals(defaultMargin)) {
            if (pageOverrides.remove(pageIndex) != null) {
                scheduleSave()
            }
        } else {
            val prev = pageOverrides[pageIndex]
            if (prev == null || !prev.semanticallyEquals(sanitized)) {
                pageOverrides[pageIndex] = sanitized
                scheduleSave()
            }
        }
    }

    fun clearPageOverride(pageIndex: Int) {
        if (pageOverrides.remove(pageIndex) != null) {
            scheduleSave()
        }
    }

    fun setDocumentDefault(config: PageMarginConfig, clearExistingOverrides: Boolean) {
        val sanitized = config.sanitized
        var changed = !defaultMargin.semanticallyEquals(sanitized)
        defaultMargin = sanitized
        if (clearExistingOverrides) {
            if (pageOverrides.isNotEmpty()) {
                pageOverrides.clear()
                changed = true
            }
        } else {
            val redundantKeys = pageOverrides.entries
                .filter { (_, v) -> v.semanticallyEquals(sanitized) }
                .map { it.key }
            if (redundantKeys.isNotEmpty()) {
                redundantKeys.forEach { pageOverrides.remove(it) }
                changed = true
            }
        }
        if (changed) scheduleSave()
    }

    fun resetAll() {
        val hadAny = defaultMargin.hasExpansion || pageOverrides.isNotEmpty()
        defaultMargin = PageMarginConfig.NONE
        pageOverrides.clear()
        if (hadAny) scheduleSave()
    }

    fun cancelPendingSave() {
        saveJob?.cancel()
        saveJob = null
    }

    /**
     * Paket içe aktarma sonrası kenar boşluklarını canlı state'e uygular ve disk senkronizasyon
     * sürümünü günceller.
     */
    fun applyImportedSnapshot(imported: DocumentPageMargins, alreadyPersisted: Boolean = true) {
        cancelPendingSave()
        val norm = imported.normalized()
        defaultMargin = norm.defaultMargin
        pageOverrides.clear()
        pageOverrides.putAll(norm.pageOverrides)
        if (alreadyPersisted) {
            mutationVersion++
            persistedVersion = mutationVersion
        } else {
            scheduleSave()
        }
    }

    suspend fun loadFromDisk() {
        val loaded = PageMarginStore.load(appContext, uriString)
        if (mutationVersion == 0L) {
            defaultMargin = loaded.defaultMargin
            pageOverrides.clear()
            pageOverrides.putAll(loaded.pageOverrides)
        } else {
            if (!defaultMargin.hasExpansion && loaded.defaultMargin.hasExpansion) {
                defaultMargin = loaded.defaultMargin
            }
            loaded.pageOverrides.forEach { (pIdx, cfg) ->
                if (!pageOverrides.containsKey(pIdx) && !cfg.semanticallyEquals(defaultMargin)) {
                    pageOverrides[pIdx] = cfg
                }
            }
            scheduleSave()
        }
    }

    private fun scheduleSave() {
        val targetVersion = ++mutationVersion
        saveJob?.cancel()
        val snap = snapshot()
        saveJob = scope.launch {
            delay(120L)
            PageMarginStore.save(appContext, uriString, snap)
            if (targetVersion > persistedVersion) {
                persistedVersion = targetVersion
            }
        }
    }

    fun flushPendingSaveOnDispose() {
        saveJob?.cancel()
        saveJob = null
        if (mutationVersion > persistedVersion) {
            val targetVersion = mutationVersion
            val snap = snapshot()
            val ctx = appContext
            val uri = uriString
            marginFlushScope.launch {
                PageMarginStore.save(ctx, uri, snap)
                if (targetVersion > persistedVersion) {
                    persistedVersion = targetVersion
                }
            }
        }
    }
}

@Composable
fun rememberPageMarginState(uriString: String): PageMarginState {
    val appContext = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val state = remember(uriString) { PageMarginState(appContext, uriString, scope) }
    LaunchedEffect(state) { state.loadFromDisk() }
    DisposableEffect(state) {
        onDispose { state.flushPendingSaveOnDispose() }
    }
    return state
}

// =========================================================================
// 5. Kağıt Rengi, Şablon ve Ayırıcı Çizgi (Compose + Android Canvas)
// =========================================================================

internal data class ResolvedMarginPalette(
    val bgArgb: Int,
    val lineArgb: Int,
    val dividerArgb: Int
)

internal fun resolveMarginPalette(
    darkMode: DarkMode,
    tone: MarginPaperTone
): ResolvedMarginPalette = when (darkMode) {
    DarkMode.LIGHT -> when (tone) {
        MarginPaperTone.AUTO -> ResolvedMarginPalette(
            bgArgb = 0xFFFFFFFF.toInt(),
            lineArgb = 0xFFD0D7E2.toInt(),
            dividerArgb = 0xFFB8C4D4.toInt()
        )
        MarginPaperTone.CREAM -> ResolvedMarginPalette(
            bgArgb = 0xFFFAF4E4.toInt(),
            lineArgb = 0xFFDBD0B8.toInt(),
            dividerArgb = 0xFFCBBFA2.toInt()
        )
    }
    DarkMode.SMART_HUE -> ResolvedMarginPalette(
        bgArgb = 0xFF101010.toInt(),
        lineArgb = 0xFF282C36.toInt(),
        dividerArgb = 0xFF3A3F4D.toInt()
    )
    DarkMode.ANATOMY_PRESERVE -> ResolvedMarginPalette(
        bgArgb = 0xFF141414.toInt(),
        lineArgb = 0xFF2B303B.toInt(),
        dividerArgb = 0xFF3D4252.toInt()
    )
}

internal fun DrawScope.drawMarginPaperBackground(
    margin: PageMarginConfig,
    metrics: MarginCanvasMetrics,
    darkMode: DarkMode
) {
    val m = margin.sanitized
    val palette = resolveMarginPalette(darkMode, m.paperTone)
    drawRect(color = Color(palette.bgArgb), topLeft = Offset.Zero, size = size)

    if (!m.hasExpansion || m.template == MarginPaperTemplate.BLANK) return

    val pdfLeft = metrics.pdfOriginX
    val pdfTop = metrics.pdfOriginY
    val pdfRight = pdfLeft + metrics.pdfW
    val pdfBottom = pdfTop + metrics.pdfH
    val step = (metrics.pdfW * 0.042f).coerceAtLeast(8f)
    val lineColor = Color(palette.lineArgb)

    // Şablonu yalnızca kenar boşluğu bölgelerine çiz (PDF dikdörtgenini hariç tut)
    clipRect(
        left = pdfLeft,
        top = pdfTop,
        right = pdfRight,
        bottom = pdfBottom,
        clipOp = ClipOp.Difference
    ) {
        val startX = pdfLeft - ((pdfLeft / step).toInt() + 1) * step
        val startY = pdfTop - ((pdfTop / step).toInt() + 1) * step
        when (m.template) {
            MarginPaperTemplate.BLANK -> Unit
            MarginPaperTemplate.LINED -> {
                var y = startY
                while (y < size.height) {
                    if (y > 0f) {
                        drawLine(lineColor, Offset(0f, y), Offset(size.width, y), strokeWidth = 1.0f)
                    }
                    y += step
                }
            }
            MarginPaperTemplate.GRID -> {
                var x = startX
                while (x < size.width) {
                    if (x > 0f) {
                        drawLine(lineColor, Offset(x, 0f), Offset(x, size.height), strokeWidth = 0.9f)
                    }
                    x += step
                }
                var y = startY
                while (y < size.height) {
                    if (y > 0f) {
                        drawLine(lineColor, Offset(0f, y), Offset(size.width, y), strokeWidth = 0.9f)
                    }
                    y += step
                }
            }
            MarginPaperTemplate.DOTTED -> {
                var y = startY
                while (y < size.height) {
                    if (y > 0f) {
                        var x = startX
                        while (x < size.width) {
                            if (x > 0f) {
                                drawCircle(lineColor, radius = 1.5f, center = Offset(x, y))
                            }
                            x += step
                        }
                    }
                    y += step
                }
            }
        }
    }
}

internal fun DrawScope.drawMarginPdfBoundaryDivider(
    margin: PageMarginConfig,
    metrics: MarginCanvasMetrics,
    darkMode: DarkMode
) {
    val m = margin.sanitized
    if (!m.hasExpansion) return
    val palette = resolveMarginPalette(darkMode, m.paperTone)
    val dividerColor = Color(palette.dividerArgb)
    val dash = PathEffect.dashPathEffect(floatArrayOf(8f, 6f), 0f)
    val strokeW = 1.2f

    val left = metrics.pdfOriginX
    val top = metrics.pdfOriginY
    val right = left + metrics.pdfW
    val bottom = top + metrics.pdfH

    if (m.left > PAGE_MARGIN_EPSILON) {
        drawLine(dividerColor, Offset(left, top), Offset(left, bottom), strokeWidth = strokeW, pathEffect = dash)
    }
    if (m.right > PAGE_MARGIN_EPSILON) {
        drawLine(dividerColor, Offset(right, top), Offset(right, bottom), strokeWidth = strokeW, pathEffect = dash)
    }
    if (m.top > PAGE_MARGIN_EPSILON) {
        drawLine(dividerColor, Offset(left, top), Offset(right, top), strokeWidth = strokeW, pathEffect = dash)
    }
    if (m.bottom > PAGE_MARGIN_EPSILON) {
        drawLine(dividerColor, Offset(left, bottom), Offset(right, bottom), strokeWidth = strokeW, pathEffect = dash)
    }
}

internal fun drawAndroidMarginPaperPattern(
    canvas: AndroidCanvas,
    geometry: MarginExportGeometry,
    margin: PageMarginConfig
) {
    val m = margin.sanitized
    val palette = resolveMarginPalette(DarkMode.LIGHT, m.paperTone)
    canvas.drawColor(palette.bgArgb)
    if (!m.hasExpansion || m.template == MarginPaperTemplate.BLANK) return

    val expW = geometry.expBmpW.toFloat()
    val expH = geometry.expBmpH.toFloat()
    val pdfW = geometry.pdfBmpW.toFloat()
    val step = (pdfW * 0.042f).coerceAtLeast(10f)
    val scaleFactor = (pdfW / 1488f).coerceIn(0.4f, 1.5f)
    val linePaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
        color = palette.lineArgb
        strokeWidth = max(0.8f, 1.5f * scaleFactor)
        style = AndroidPaint.Style.STROKE
    }
    val dotPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
        color = palette.lineArgb
        style = AndroidPaint.Style.FILL
    }
    val dotRadius = max(1.0f, 2.0f * scaleFactor)

    val startX = geometry.pdfOriginX - ((geometry.pdfOriginX / step).toInt() + 1) * step
    val startY = geometry.pdfOriginY - ((geometry.pdfOriginY / step).toInt() + 1) * step

    when (m.template) {
        MarginPaperTemplate.BLANK -> Unit
        MarginPaperTemplate.LINED -> {
            var y = startY
            while (y < expH) {
                if (y > 0f) canvas.drawLine(0f, y, expW, y, linePaint)
                y += step
            }
        }
        MarginPaperTemplate.GRID -> {
            var x = startX
            while (x < expW) {
                if (x > 0f) canvas.drawLine(x, 0f, x, expH, linePaint)
                x += step
            }
            var y = startY
            while (y < expH) {
                if (y > 0f) canvas.drawLine(0f, y, expW, y, linePaint)
                y += step
            }
        }
        MarginPaperTemplate.DOTTED -> {
            var y = startY
            while (y < expH) {
                if (y > 0f) {
                    var x = startX
                    while (x < expW) {
                        if (x > 0f) canvas.drawCircle(x, y, dotRadius, dotPaint)
                        x += step
                    }
                }
                y += step
            }
        }
    }
}

internal fun drawAndroidMarginPdfBoundaryDivider(
    canvas: AndroidCanvas,
    geometry: MarginExportGeometry,
    margin: PageMarginConfig
) {
    val m = margin.sanitized
    if (!m.hasExpansion) return
    val palette = resolveMarginPalette(DarkMode.LIGHT, m.paperTone)
    val scaleFactor = (geometry.pdfBmpW.toFloat() / 1488f).coerceIn(0.45f, 1.5f)
    val paint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
        color = palette.dividerArgb
        style = AndroidPaint.Style.STROKE
        strokeWidth = max(1.0f, 1.8f * scaleFactor)
        pathEffect = DashPathEffect(floatArrayOf(10f * scaleFactor, 7f * scaleFactor), 0f)
    }
    val left = geometry.pdfOriginX
    val top = geometry.pdfOriginY
    val right = left + geometry.pdfBmpW.toFloat()
    val bottom = top + geometry.pdfBmpH.toFloat()

    if (m.left > PAGE_MARGIN_EPSILON) canvas.drawLine(left, top, left, bottom, paint)
    if (m.right > PAGE_MARGIN_EPSILON) canvas.drawLine(right, top, right, bottom, paint)
    if (m.top > PAGE_MARGIN_EPSILON) canvas.drawLine(left, top, right, top, paint)
    if (m.bottom > PAGE_MARGIN_EPSILON) canvas.drawLine(left, bottom, right, bottom, paint)
}

// =========================================================================
// 6. Kenar Boşluğu Genişletme Ayar Paneli (ModalBottomSheet)
// =========================================================================

private enum class MarginApplyScope(val label: String) {
    CURRENT_PAGE("Yalnızca Bu Sayfa"),
    ENTIRE_DOCUMENT("Tüm Belge")
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun PageMarginSettingsSheet(
    currentPageIndex: Int,
    pageCount: Int,
    pdfAspectRatio: Float,
    darkMode: DarkMode,
    marginState: PageMarginState,
    annotationsSnapshot: DocumentAnnotations,
    onApplied: () -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val initialConfig = remember(currentPageIndex) { marginState.effectiveMargin(currentPageIndex) }
    val hasExistingOverride = marginState.hasPageOverride(currentPageIndex)
    val totalOverrideCount = marginState.overridePageCount

    var leftRatio by remember(currentPageIndex) { mutableFloatStateOf(initialConfig.left) }
    var rightRatio by remember(currentPageIndex) { mutableFloatStateOf(initialConfig.right) }
    var topRatio by remember(currentPageIndex) { mutableFloatStateOf(initialConfig.top) }
    var bottomRatio by remember(currentPageIndex) { mutableFloatStateOf(initialConfig.bottom) }
    var selectedTemplate by remember(currentPageIndex) { mutableStateOf(initialConfig.template) }
    var selectedTone by remember(currentPageIndex) { mutableStateOf(initialConfig.paperTone) }
    var applyScope by remember(currentPageIndex) {
        mutableStateOf(
            if (hasExistingOverride) MarginApplyScope.CURRENT_PAGE else MarginApplyScope.ENTIRE_DOCUMENT
        )
    }
    var clearPageOverridesOnDocumentApply by remember(currentPageIndex) { mutableStateOf(false) }

    val draftConfig = PageMarginConfig(
        left = leftRatio,
        right = rightRatio,
        top = topRatio,
        bottom = bottomRatio,
        template = selectedTemplate,
        paperTone = selectedTone
    ).sanitized

    val hasHiddenNotesWarning = remember(draftConfig, currentPageIndex, annotationsSnapshot) {
        PageMarginTransform.hasAnnotationsOutsideMargin(annotationsSnapshot, currentPageIndex, draftConfig)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Color(0xFF1B1C21),
        contentColor = Color.White
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Kenar Boşluğu Genişletme",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                    val scopeInfo = if (hasExistingOverride) {
                        "Sayfa ${currentPageIndex + 1} / $pageCount • Bu sayfada özel kenar ayarı var"
                    } else {
                        "Sayfa ${currentPageIndex + 1} / $pageCount • Mevcut slayt notları kaymaz"
                    }
                    Text(
                        text = scopeInfo,
                        fontSize = 12.sp,
                        color = if (hasExistingOverride) Color(0xFF80D8FF) else Color(0xFF9E9EA8),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                TextButton(onClick = onDismiss) { Text("Kapat") }
            }

            // Canlı mini önizleme
            MarginLivePreviewCard(
                pdfAspectRatio = pdfAspectRatio,
                config = draftConfig,
                darkMode = darkMode
            )

            // Hazır kalıplar
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Hazır Kalıplar", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    MarginPreset.entries.forEach { preset ->
                        val selected = preset.matches(draftConfig)
                        FilterChip(
                            selected = selected,
                            onClick = {
                                leftRatio = preset.left
                                rightRatio = preset.right
                                topRatio = preset.top
                                bottomRatio = preset.bottom
                            },
                            label = { Text(preset.label, fontSize = 12.sp) }
                        )
                    }
                }
            }

            // İnce ayar kaydırıcıları (Sağ, Alt, Sol, Üst)
            Surface(
                color = Color.White.copy(alpha = 0.04f),
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = "İnce Ayar (Orijinal Slayt Boyutuna Oranla)",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(0xFFDADAE4)
                    )
                    MarginRatioSliderRow("Sağ Boşluk", rightRatio) { rightRatio = it }
                    MarginRatioSliderRow("Alt Boşluk", bottomRatio) { bottomRatio = it }
                    MarginRatioSliderRow("Sol Boşluk", leftRatio) { leftRatio = it }
                    MarginRatioSliderRow("Üst Boşluk", topRatio) { topRatio = it }
                }
            }

            // Şablon ve kağıt tonu
            if (draftConfig.hasExpansion) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Boşluk Şablonu", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        MarginPaperTemplate.entries.forEach { tpl ->
                            FilterChip(
                                selected = selectedTemplate == tpl,
                                onClick = { selectedTemplate = tpl },
                                label = { Text(tpl.label, fontSize = 12.sp, maxLines = 1) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }

                    Text("Kağıt Tonu", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        MarginPaperTone.entries.forEach { tone ->
                            val subtitle = if (tone == MarginPaperTone.CREAM) "Krem (Açık Mod)" else "Otomatik (Sayfa)"
                            FilterChip(
                                selected = selectedTone == tone,
                                onClick = { selectedTone = tone },
                                label = {
                                    Text(
                                        text = subtitle,
                                        fontSize = 12.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }

            HorizontalDivider(color = Color.White.copy(alpha = 0.08f))

            // Uygulama kapsamı
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Uygulama Kapsamı", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    MarginApplyScope.entries.forEach { scopeOpt ->
                        val lbl = if (scopeOpt == MarginApplyScope.CURRENT_PAGE) {
                            "Bu Sayfa (S.${currentPageIndex + 1})"
                        } else {
                            "Tüm Belge"
                        }
                        FilterChip(
                            selected = applyScope == scopeOpt,
                            onClick = { applyScope = scopeOpt },
                            label = { Text(lbl, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                if (applyScope == MarginApplyScope.ENTIRE_DOCUMENT && totalOverrideCount > 0) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { clearPageOverridesOnDocumentApply = !clearPageOverridesOnDocumentApply }
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = clearPageOverridesOnDocumentApply,
                            onCheckedChange = { clearPageOverridesOnDocumentApply = it }
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Column {
                            Text(
                                text = "Özel sayfa ayarlarını da bununla değiştir",
                                color = Color.White,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = "$totalOverrideCount sayfada özel kenar boşluğu tanımlı",
                                color = Color(0xFF9E9EA8),
                                fontSize = 11.sp
                            )
                        }
                    }
                }

                if (hasExistingOverride && applyScope == MarginApplyScope.CURRENT_PAGE) {
                    TextButton(
                        onClick = {
                            marginState.clearPageOverride(currentPageIndex)
                            onApplied()
                            onDismiss()
                        }
                    ) {
                        Text("Bu sayfayı belge varsayılanına döndür", color = Color(0xFF80D8FF), fontSize = 12.sp)
                    }
                }
            }

            if (hasHiddenNotesWarning) {
                Surface(
                    color = Color(0x26FFB300),
                    border = BorderStroke(1.dp, Color(0x66FFB300)),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Bu sayfanın kenar boşluğunda kalan notlar silinmez; kenar boşluğunu tekrar açtığında eski konumunda görünür.",
                        color = Color(0xFFFFE082),
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (marginState.hasAnyExpansion()) {
                    OutlinedButton(
                        onClick = {
                            marginState.resetAll()
                            onApplied()
                            onDismiss()
                        }
                    ) {
                        Text("Tümünü Kapat", color = Color(0xFFE57373))
                    }
                }
                Button(
                    onClick = {
                        when (applyScope) {
                            MarginApplyScope.CURRENT_PAGE -> {
                                marginState.setPageMargin(currentPageIndex, draftConfig)
                            }
                            MarginApplyScope.ENTIRE_DOCUMENT -> {
                                marginState.setDocumentDefault(
                                    config = draftConfig,
                                    clearExistingOverrides = clearPageOverridesOnDocumentApply
                                )
                            }
                        }
                        onApplied()
                        onDismiss()
                    },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Uygula", fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun MarginRatioSliderRow(
    label: String,
    value: Float,
    onValueChange: (Float) -> Unit
) {
    val pct = (value * 100f).roundToInt()
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(label, fontSize = 12.sp, color = Color(0xFFB4B4BE))
            Text(
                text = if (pct == 0) "Kapalı" else "+%$pct",
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (pct == 0) Color(0xFF8C8C98) else Color(0xFF80D8FF)
            )
        }
        Slider(
            value = value,
            onValueChange = { raw ->
                val snapped = (raw * 20f).roundToInt() / 20f // %5 adımlı hassas kontrol
                onValueChange(snapped.coerceIn(0f, 1f))
            },
            valueRange = 0f..1f,
            modifier = Modifier.fillMaxWidth().height(30.dp)
        )
    }
}

@Composable
private fun MarginLivePreviewCard(
    pdfAspectRatio: Float,
    config: PageMarginConfig,
    darkMode: DarkMode
) {
    val expAspect = config.expandedAspectRatio(pdfAspectRatio)
    val palette = resolveMarginPalette(darkMode, config.paperTone)

    Surface(
        color = Color(0xFF111217),
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxWidth()
                .height(126.dp)
                .padding(12.dp)
        ) {
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(102.dp)
            ) {
                val availW = size.width
                val availH = size.height
                val drawW: Float
                val drawH: Float
                if (availW / availH >= expAspect) {
                    drawH = availH
                    drawW = availH * expAspect
                } else {
                    drawW = availW
                    drawH = availW / expAspect
                }
                val boxLeft = (availW - drawW) * 0.5f
                val boxTop = (availH - drawH) * 0.5f

                val metrics = PageMarginTransform.canvasMetrics(drawW, drawH, config)
                val pdfLeft = boxLeft + metrics.pdfOriginX
                val pdfTop = boxTop + metrics.pdfOriginY

                // Genişletilmiş kağıt zemini
                drawRect(
                    color = Color(palette.bgArgb),
                    topLeft = Offset(boxLeft, boxTop),
                    size = Size(drawW, drawH)
                )

                // Kenar boşluğu şablon önizlemesi
                if (config.hasExpansion && config.template != MarginPaperTemplate.BLANK) {
                    val step = (metrics.pdfW * 0.14f).coerceAtLeast(6f)
                    val lineCol = Color(palette.lineArgb)
                    clipRect(boxLeft, boxTop, boxLeft + drawW, boxTop + drawH) {
                        clipRect(pdfLeft, pdfTop, pdfLeft + metrics.pdfW, pdfTop + metrics.pdfH, ClipOp.Difference) {
                            when (config.template) {
                                MarginPaperTemplate.BLANK -> Unit
                                MarginPaperTemplate.LINED -> {
                                    var y = boxTop + step
                                    while (y < boxTop + drawH) {
                                        drawLine(lineCol, Offset(boxLeft, y), Offset(boxLeft + drawW, y), 1f)
                                        y += step
                                    }
                                }
                                MarginPaperTemplate.GRID -> {
                                    var x = boxLeft + step
                                    while (x < boxLeft + drawW) {
                                        drawLine(lineCol, Offset(x, boxTop), Offset(x, boxTop + drawH), 1f)
                                        x += step
                                    }
                                    var y = boxTop + step
                                    while (y < boxTop + drawH) {
                                        drawLine(lineCol, Offset(boxLeft, y), Offset(boxLeft + drawW, y), 1f)
                                        y += step
                                    }
                                }
                                MarginPaperTemplate.DOTTED -> {
                                    var y = boxTop + step
                                    while (y < boxTop + drawH) {
                                        var x = boxLeft + step
                                        while (x < boxLeft + drawW) {
                                            drawCircle(lineCol, radius = 1.2f, center = Offset(x, y))
                                            x += step
                                        }
                                        y += step
                                    }
                                }
                            }
                        }
                    }
                }

                // Orijinal PDF slayt alanı temsili
                val slideTint = if (darkMode != DarkMode.LIGHT) Color(0xFF263042) else Color(0xFFE3ECFA)
                drawRect(
                    color = slideTint,
                    topLeft = Offset(pdfLeft, pdfTop),
                    size = Size(metrics.pdfW, metrics.pdfH)
                )
                // Slayt içi sahte metin satırları
                val barCol = if (darkMode != DarkMode.LIGHT) Color(0xFF607494) else Color(0xFF90A4C4)
                for (i in 0..2) {
                    val y = pdfTop + metrics.pdfH * (0.24f + i * 0.22f)
                    val barW = metrics.pdfW * if (i == 0) 0.56f else if (i == 1) 0.72f else 0.44f
                    drawLine(
                        color = barCol,
                        start = Offset(pdfLeft + metrics.pdfW * 0.14f, y),
                        end = Offset(pdfLeft + metrics.pdfW * 0.14f + barW, y),
                        strokeWidth = 2.4f
                    )
                }

                // Orijinal PDF sınırı ayırıcı çizgisi
                if (config.hasExpansion) {
                    drawRect(
                        color = Color(0xFF40C4FF).copy(alpha = 0.75f),
                        topLeft = Offset(pdfLeft, pdfTop),
                        size = Size(metrics.pdfW, metrics.pdfH),
                        style = Stroke(width = 1.4f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 4f), 0f))
                    )
                }

                // Dış çerçeve
                drawRect(
                    color = Color.White.copy(alpha = 0.24f),
                    topLeft = Offset(boxLeft, boxTop),
                    size = Size(drawW, drawH),
                    style = Stroke(width = 1.2f)
                )
            }
        }
    }
}
