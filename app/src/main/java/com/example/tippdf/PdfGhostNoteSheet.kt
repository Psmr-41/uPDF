package com.example.tippdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Paint as AndroidPaint
import android.graphics.RectF
import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

// =========================================================================
// 1. PDF Sayfalarına Bağlı Hayalet Not Yaprağı Veri Modelleri
// =========================================================================

internal const val GHOST_SHEET_MIN_REF_OPACITY = 0.05f
internal const val GHOST_SHEET_MAX_REF_OPACITY = 0.75f
internal const val GHOST_SHEET_DEFAULT_REF_OPACITY = 0.18f

data class GhostSheetSettings(
    val template: NotebookTemplate = NotebookTemplate.BLANK,
    val paperTheme: NotebookPaperTheme = NotebookPaperTheme.WHITE,
    val showPdfReference: Boolean = true,
    val referenceOpacity: Float = GHOST_SHEET_DEFAULT_REF_OPACITY
) {
    val safeOpacity: Float
        get() = referenceOpacity.coerceIn(GHOST_SHEET_MIN_REF_OPACITY, GHOST_SHEET_MAX_REF_OPACITY)
}

data class PageGhostSheet(
    val strokes: List<InkStroke> = emptyList(),
    val textNotes: List<TextNoteItem> = emptyList(),
    val imageNotes: List<ImageNoteItem> = emptyList(),
    val settings: GhostSheetSettings = GhostSheetSettings()
) {
    val hasContent: Boolean
        get() = strokes.isNotEmpty() || textNotes.isNotEmpty() || imageNotes.isNotEmpty()
}

data class DocumentGhostSheets(
    val sheetsByPage: Map<Int, PageGhostSheet> = emptyMap()
) {
    fun hasContent(pageIndex: Int): Boolean = sheetsByPage[pageIndex]?.hasContent == true
    fun hasAnyContent(): Boolean = sheetsByPage.values.any { it.hasContent }
    fun populatedPageIndicesSorted(): List<Int> =
        sheetsByPage.entries.filter { it.value.hasContent }.map { it.key }.sorted()
}

enum class GhostSheetExportMode(val label: String, val description: String) {
    NONE(
        label = "Dahil Etme",
        description = "Yalnızca PDF sayfaları ve normal notlar dışa aktarılır"
    ),
    APPEND_AFTER_PAGE(
        label = "Sayfa Arkasına",
        description = "Hayalet yaprağı olan her sayfanın hemen arkasına ek sayfa olarak eklenir"
    ),
    ONLY_GHOST_SHEETS(
        label = "Sadece Yapraklar",
        description = "Yalnızca dolu hayalet not yapraklarından oluşan ayrı PDF üretilir"
    )
}

// =========================================================================
// 2. İzole ve SHA-256 Tabanlı Depolama (pdf_ghost_sheets/ghost_<sha256>.json)
// =========================================================================

object PdfGhostSheetStore {
    private const val STORAGE_DIR_NAME = "pdf_ghost_sheets"

    fun sha256Hex(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(input.toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) {
            sb.append(String.format("%02x", b))
        }
        return sb.toString()
    }

    fun storageFileName(uriString: String): String = "ghost_${sha256Hex(uriString)}.json"

    internal fun fileForUri(context: Context, uriString: String): File {
        val dir = File(context.filesDir, STORAGE_DIR_NAME).apply { mkdirs() }
        return File(dir, storageFileName(uriString))
    }

    fun serializeToJsonString(doc: DocumentGhostSheets): String {
        val sheetsMap = LinkedHashMap<String, Any?>()
        doc.sheetsByPage.entries.sortedBy { it.key }.forEach { (pageIdx, sheet) ->
            if (!sheet.hasContent) return@forEach

            val strokesList = sheet.strokes.map { s ->
                val ptsList = ArrayList<Double>(s.points.size * 2)
                val savePressure = s.tool == StrokeToolType.PEN &&
                        (s.penStyle == PenStyle.FOUNTAIN || s.penStyle == PenStyle.PENCIL)
                val prList = if (savePressure) ArrayList<Double>(s.points.size) else null
                s.points.forEach { pt ->
                    ptsList.add(((pt.x * 10000f).toInt()) / 10000.0)
                    ptsList.add(((pt.y * 10000f).toInt()) / 10000.0)
                    prList?.add(((pt.pressure * 100f).toInt()) / 100.0)
                }
                LinkedHashMap<String, Any?>().apply {
                    put("id", s.id)
                    put("t", s.tool.name)
                    if (s.tool == StrokeToolType.PEN && s.penStyle != PenStyle.BALLPOINT) {
                        put("ps", s.penStyle.name)
                    }
                    put("c", s.colorArgb)
                    put("w", s.widthNorm.toDouble())
                    put("p", ptsList)
                    if (prList != null) put("pr", prList)
                }
            }

            val textsList = sheet.textNotes.map { n ->
                LinkedHashMap<String, Any?>().apply {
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
            }

            val imagesList = sheet.imageNotes.map { img ->
                LinkedHashMap<String, Any?>().apply {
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
            }

            val cfgMap = LinkedHashMap<String, Any?>().apply {
                put("tpl", sheet.settings.template.name)
                put("thm", sheet.settings.paperTheme.name)
                put("ref", sheet.settings.showPdfReference)
                put("op", sheet.settings.safeOpacity.toDouble())
            }

            val pageMap = LinkedHashMap<String, Any?>().apply {
                put("strokes", strokesList)
                put("texts", textsList)
                put("images", imagesList)
                put("cfg", cfgMap)
            }
            sheetsMap[pageIdx.toString()] = pageMap
        }

        val root = LinkedHashMap<String, Any?>().apply {
            put("v", 1)
            put("sheets", sheetsMap)
        }
        return SimpleJsonCodec.encode(root)
    }

    @Suppress("UNCHECKED_CAST")
    fun deserializeFromJsonString(
        rawJson: String,
        verifyImageFilesExist: Boolean = true
    ): DocumentGhostSheets {
        val root = SimpleJsonCodec.decode(rawJson) as? Map<String, Any?> ?: return DocumentGhostSheets()
        val sheetsMap = root["sheets"] as? Map<String, Any?> ?: return DocumentGhostSheets()
        val result = HashMap<Int, PageGhostSheet>()

        for ((key, rawPage) in sheetsMap) {
            val pageIdx = key.toIntOrNull() ?: continue
            val pageObj = rawPage as? Map<String, Any?> ?: continue

            val strokes = ArrayList<InkStroke>()
            (pageObj["strokes"] as? List<Any?>)?.forEach { rawStroke ->
                val sObj = rawStroke as? Map<String, Any?> ?: return@forEach
                val tool = if (sObj.str("t", "PEN") == "HIGHLIGHTER") {
                    StrokeToolType.HIGHLIGHTER
                } else {
                    StrokeToolType.PEN
                }
                val penStyle = PenStyle.fromName(sObj.str("ps", "").ifBlank { null })
                val ptsArr = sObj["p"] as? List<Any?> ?: return@forEach
                val prArr = sObj["pr"] as? List<Any?>
                val pts = ArrayList<NormPoint>(ptsArr.size / 2)
                var j = 0
                var ptIdx = 0
                while (j + 1 < ptsArr.size) {
                    val px = (ptsArr[j] as? Number)?.toFloat() ?: break
                    val py = (ptsArr[j + 1] as? Number)?.toFloat() ?: break
                    val pr = if (prArr != null && ptIdx < prArr.size) {
                        ((prArr[ptIdx] as? Number)?.toFloat() ?: 0.5f).coerceIn(0.05f, 1f)
                    } else 0.5f
                    pts.add(NormPoint(px, py, pr))
                    j += 2
                    ptIdx++
                }
                if (pts.isNotEmpty()) {
                    strokes.add(
                        InkStroke(
                            id = sObj.longVal("id", nextUniqueId()),
                            tool = tool,
                            penStyle = penStyle,
                            colorArgb = sObj.intVal("c", DefaultDrawingPresets.penColors[0]),
                            widthNorm = sObj.floatVal("w", 0.004f),
                            points = pts
                        )
                    )
                }
            }

            val texts = ArrayList<TextNoteItem>()
            (pageObj["texts"] as? List<Any?>)?.forEach { rawText ->
                val o = rawText as? Map<String, Any?> ?: return@forEach
                val txt = o.str("txt", "")
                if (txt.isNotEmpty()) {
                    texts.add(
                        TextNoteItem(
                            id = o.longVal("id", nextUniqueId()),
                            xNorm = o.floatVal("x", 0.1f),
                            yNorm = o.floatVal("y", 0.1f),
                            widthNorm = o.floatVal("w", 0.42f),
                            text = txt,
                            fontId = o.str("f", CustomFontStore.FONT_SANS),
                            fontSizeNorm = o.floatVal("fs", 0.026f),
                            colorArgb = o.intVal("c", OverlayPalettes.textColors[0]),
                            bgColorArgb = o.intVal("bg", OverlayPalettes.textBgColors[1]),
                            bold = o.boolVal("b", false),
                            italic = o.boolVal("i", false),
                            underline = o.boolVal("u", false),
                            alignment = TextAlignOption.fromName(o.str("al", "").ifBlank { null }),
                            rotationDeg = o.floatVal("rot", 0f)
                        )
                    )
                }
            }

            val images = ArrayList<ImageNoteItem>()
            (pageObj["images"] as? List<Any?>)?.forEach { rawImg ->
                val o = rawImg as? Map<String, Any?> ?: return@forEach
                val path = o.str("fp", "")
                if (path.isNotEmpty() && (!verifyImageFilesExist || File(path).exists())) {
                    images.add(
                        ImageNoteItem(
                            id = o.longVal("id", nextUniqueId()),
                            xNorm = o.floatVal("x", 0.1f),
                            yNorm = o.floatVal("y", 0.1f),
                            widthNorm = o.floatVal("w", 0.35f),
                            heightNorm = o.floatVal("h", 0.25f),
                            rotationDeg = o.floatVal("rot", 0f),
                            filePath = path,
                            cropLeft = o.floatVal("cl", 0f).coerceIn(0f, 0.9f),
                            cropTop = o.floatVal("ct", 0f).coerceIn(0f, 0.9f),
                            cropRight = o.floatVal("cr", 1f).coerceIn(0.1f, 1f),
                            cropBottom = o.floatVal("cb", 1f).coerceIn(0.1f, 1f),
                            opacity = o.floatVal("op", 1f).coerceIn(0.15f, 1f)
                        )
                    )
                }
            }

            val cfgObj = pageObj["cfg"] as? Map<String, Any?>
            val settings = if (cfgObj != null) {
                GhostSheetSettings(
                    template = NotebookTemplate.entries.firstOrNull { it.name == cfgObj.str("tpl", "") }
                        ?: NotebookTemplate.BLANK,
                    paperTheme = NotebookPaperTheme.entries.firstOrNull { it.name == cfgObj.str("thm", "") }
                        ?: NotebookPaperTheme.WHITE,
                    showPdfReference = cfgObj.boolVal("ref", true),
                    referenceOpacity = cfgObj.floatVal("op", GHOST_SHEET_DEFAULT_REF_OPACITY)
                        .coerceIn(GHOST_SHEET_MIN_REF_OPACITY, GHOST_SHEET_MAX_REF_OPACITY)
                )
            } else {
                GhostSheetSettings()
            }

            val sheet = PageGhostSheet(
                strokes = strokes,
                textNotes = texts,
                imageNotes = images,
                settings = settings
            )
            if (sheet.hasContent) {
                result[pageIdx] = sheet
            }
        }
        return DocumentGhostSheets(result)
    }

    private fun Map<String, Any?>.str(key: String, default: String): String =
        (this[key] as? String) ?: default

    private fun Map<String, Any?>.longVal(key: String, default: Long): Long =
        (this[key] as? Number)?.toLong() ?: default

    private fun Map<String, Any?>.intVal(key: String, default: Int): Int =
        (this[key] as? Number)?.toInt() ?: default

    private fun Map<String, Any?>.floatVal(key: String, default: Float): Float =
        (this[key] as? Number)?.toFloat() ?: default

    private fun Map<String, Any?>.boolVal(key: String, default: Boolean): Boolean =
        (this[key] as? Boolean) ?: default

    fun saveToFile(file: File, snapshot: DocumentGhostSheets) {
        if (!snapshot.hasAnyContent()) {
            if (file.exists()) file.delete()
            return
        }
        file.parentFile?.mkdirs()
        val jsonText = serializeToJsonString(snapshot)
        val tmpFile = File(file.parentFile, "${file.name}.tmp")
        tmpFile.writeText(jsonText, Charsets.UTF_8)
        if (file.exists()) file.delete()
        if (!tmpFile.renameTo(file)) {
            tmpFile.copyTo(file, overwrite = true)
            tmpFile.delete()
        }
    }

    fun loadFromFile(
        file: File,
        verifyImageFilesExist: Boolean = true
    ): DocumentGhostSheets {
        if (!file.exists() || file.length() == 0L) return DocumentGhostSheets()
        return runCatching {
            deserializeFromJsonString(file.readText(Charsets.UTF_8), verifyImageFilesExist)
        }.getOrDefault(DocumentGhostSheets())
    }

    suspend fun load(context: Context, uriString: String): DocumentGhostSheets =
        withContext(Dispatchers.IO) {
            loadFromFile(fileForUri(context, uriString), verifyImageFilesExist = true)
        }

    suspend fun save(context: Context, uriString: String, snapshot: DocumentGhostSheets) =
        withContext(Dispatchers.IO) {
            runCatching {
                saveToFile(fileForUri(context, uriString), snapshot)
            }
        }
}

private object SimpleJsonCodec {
    fun encode(value: Any?): String {
        val sb = StringBuilder(256)
        writeValue(sb, value)
        return sb.toString()
    }

    private fun writeValue(sb: StringBuilder, value: Any?) {
        when (value) {
            null -> sb.append("null")
            is Boolean -> sb.append(if (value) "true" else "false")
            is Int, is Long -> sb.append(value.toString())
            is Float -> {
                if (value.isFinite()) sb.append(value.toString()) else sb.append("0")
            }
            is Double -> {
                if (value.isFinite()) sb.append(value.toString()) else sb.append("0")
            }
            is Number -> sb.append(value.toString())
            is String -> writeEscapedString(sb, value)
            is Map<*, *> -> {
                sb.append('{')
                var first = true
                for ((k, v) in value) {
                    if (k !is String) continue
                    if (!first) sb.append(',')
                    first = false
                    writeEscapedString(sb, k)
                    sb.append(':')
                    writeValue(sb, v)
                }
                sb.append('}')
            }
            is List<*> -> {
                sb.append('[')
                for (i in value.indices) {
                    if (i > 0) sb.append(',')
                    writeValue(sb, value[i])
                }
                sb.append(']')
            }
            else -> writeEscapedString(sb, value.toString())
        }
    }

    private fun writeEscapedString(sb: StringBuilder, s: String) {
        sb.append('"')
        for (ch in s) {
            when (ch) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> {
                    if (ch.code < 0x20) {
                        sb.append(String.format("\\u%04x", ch.code))
                    } else {
                        sb.append(ch)
                    }
                }
            }
        }
        sb.append('"')
    }

    fun decode(raw: String): Any? = Parser(raw).parseRoot()

    private class Parser(private val src: String) {
        private var pos = 0

        fun parseRoot(): Any? {
            skipWs()
            if (pos >= src.length) return null
            return parseValue()
        }

        private fun skipWs() {
            while (pos < src.length && src[pos].isWhitespace()) pos++
        }

        private fun parseValue(): Any? {
            skipWs()
            if (pos >= src.length) return null
            return when (src[pos]) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> parseString()
                't' -> parseLiteral("true", true)
                'f' -> parseLiteral("false", false)
                'n' -> parseLiteral("null", null)
                else -> parseNumber()
            }
        }

        private fun parseObject(): Map<String, Any?> {
            pos++ // '{'
            val map = LinkedHashMap<String, Any?>()
            skipWs()
            if (pos < src.length && src[pos] == '}') {
                pos++
                return map
            }
            while (pos < src.length) {
                skipWs()
                if (pos >= src.length || src[pos] != '"') break
                val key = parseString()
                skipWs()
                if (pos >= src.length || src[pos] != ':') break
                pos++
                val value = parseValue()
                map[key] = value
                skipWs()
                if (pos < src.length && src[pos] == ',') {
                    pos++
                } else {
                    if (pos < src.length && src[pos] == '}') pos++
                    break
                }
            }
            return map
        }

        private fun parseArray(): List<Any?> {
            pos++ // '['
            val list = ArrayList<Any?>()
            skipWs()
            if (pos < src.length && src[pos] == ']') {
                pos++
                return list
            }
            while (pos < src.length) {
                list.add(parseValue())
                skipWs()
                if (pos < src.length && src[pos] == ',') {
                    pos++
                } else {
                    if (pos < src.length && src[pos] == ']') pos++
                    break
                }
            }
            return list
        }

        private fun parseString(): String {
            pos++ // opening '"'
            val sb = StringBuilder()
            while (pos < src.length) {
                val ch = src[pos++]
                if (ch == '"') break
                if (ch == '\\' && pos < src.length) {
                    when (val esc = src[pos++]) {
                        '"' -> sb.append('"')
                        '\\' -> sb.append('\\')
                        '/' -> sb.append('/')
                        'b' -> sb.append('\b')
                        'f' -> sb.append('\u000C')
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'u' -> {
                            if (pos + 4 <= src.length) {
                                val hex = src.substring(pos, pos + 4)
                                val code = hex.toIntOrNull(16)
                                if (code != null) {
                                    sb.append(code.toChar())
                                    pos += 4
                                }
                            }
                        }
                        else -> sb.append(esc)
                    }
                } else {
                    sb.append(ch)
                }
            }
            return sb.toString()
        }

        private fun parseLiteral(expected: String, value: Any?): Any? {
            if (src.startsWith(expected, pos)) {
                pos += expected.length
                return value
            }
            return null
        }

        private fun parseNumber(): Number {
            val start = pos
            var isFloat = false
            if (pos < src.length && src[pos] == '-') pos++
            while (pos < src.length && src[pos].isDigit()) pos++
            if (pos < src.length && src[pos] == '.') {
                isFloat = true
                pos++
                while (pos < src.length && src[pos].isDigit()) pos++
            }
            if (pos < src.length && (src[pos] == 'e' || src[pos] == 'E')) {
                isFloat = true
                pos++
                if (pos < src.length && (src[pos] == '+' || src[pos] == '-')) pos++
                while (pos < src.length && src[pos].isDigit()) pos++
            }
            val token = src.substring(start, pos)
            return if (isFloat) {
                token.toDoubleOrNull() ?: 0.0
            } else {
                token.toLongOrNull() ?: token.toDoubleOrNull() ?: 0L
            }
        }
    }
}

// =========================================================================
// 3. Hayalet Yaprak Durum Yönetimi (150 Adımlı Undo/Redo + Debounced Kayıt)
// =========================================================================

sealed class GhostSheetAction {
    data class AddStroke(val pageIndex: Int, val stroke: InkStroke) : GhostSheetAction()
    data class ReplaceStrokes(
        val pageIndex: Int,
        val sessionId: Long,
        val oldStrokes: List<InkStroke>,
        val newStrokes: List<InkStroke>
    ) : GhostSheetAction()

    data class AddText(val pageIndex: Int, val item: TextNoteItem) : GhostSheetAction()
    data class UpdateText(val pageIndex: Int, val oldItem: TextNoteItem, val newItem: TextNoteItem) : GhostSheetAction()
    data class RemoveText(val pageIndex: Int, val item: TextNoteItem, val originalIndex: Int) : GhostSheetAction()

    data class AddImage(val pageIndex: Int, val item: ImageNoteItem) : GhostSheetAction()
    data class UpdateImage(val pageIndex: Int, val oldItem: ImageNoteItem, val newItem: ImageNoteItem) : GhostSheetAction()
    data class RemoveImage(val pageIndex: Int, val item: ImageNoteItem, val originalIndex: Int) : GhostSheetAction()

    data class ClearPage(
        val pageIndex: Int,
        val oldStrokes: List<InkStroke>,
        val oldTexts: List<TextNoteItem>,
        val oldImages: List<ImageNoteItem>
    ) : GhostSheetAction()
}

class PdfGhostSheetState(
    private val onPersist: ((DocumentGhostSheets) -> Unit)? = null
) {
    val strokesByPage = mutableStateMapOf<Int, List<InkStroke>>()
    val textNotesByPage = mutableStateMapOf<Int, List<TextNoteItem>>()
    val imageNotesByPage = mutableStateMapOf<Int, List<ImageNoteItem>>()
    val settingsByPage = mutableStateMapOf<Int, GhostSheetSettings>()

    private var defaultSettings by mutableStateOf(GhostSheetSettings())

    private val undoStack = mutableStateListOf<GhostSheetAction>()
    private val redoStack = mutableStateListOf<GhostSheetAction>()

    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()

    fun pageStrokes(pageIndex: Int): List<InkStroke> = strokesByPage[pageIndex].orEmpty()
    fun pageTextNotes(pageIndex: Int): List<TextNoteItem> = textNotesByPage[pageIndex].orEmpty()
    fun pageImageNotes(pageIndex: Int): List<ImageNoteItem> = imageNotesByPage[pageIndex].orEmpty()
    fun pageSettings(pageIndex: Int): GhostSheetSettings = settingsByPage[pageIndex] ?: defaultSettings

    fun hasSheetContent(pageIndex: Int): Boolean =
        !strokesByPage[pageIndex].isNullOrEmpty() ||
                !textNotesByPage[pageIndex].isNullOrEmpty() ||
                !imageNotesByPage[pageIndex].isNullOrEmpty()

    fun hasAnySheetContent(): Boolean =
        strokesByPage.values.any { it.isNotEmpty() } ||
                textNotesByPage.values.any { it.isNotEmpty() } ||
                imageNotesByPage.values.any { it.isNotEmpty() }

    fun snapshot(): DocumentGhostSheets {
        val allPages = LinkedHashSet<Int>().apply {
            addAll(strokesByPage.keys)
            addAll(textNotesByPage.keys)
            addAll(imageNotesByPage.keys)
        }
        val map = HashMap<Int, PageGhostSheet>()
        for (pIdx in allPages) {
            val s = strokesByPage[pIdx].orEmpty()
            val t = textNotesByPage[pIdx].orEmpty()
            val i = imageNotesByPage[pIdx].orEmpty()
            if (s.isNotEmpty() || t.isNotEmpty() || i.isNotEmpty()) {
                map[pIdx] = PageGhostSheet(
                    strokes = s,
                    textNotes = t,
                    imageNotes = i,
                    settings = settingsByPage[pIdx] ?: defaultSettings
                )
            }
        }
        return DocumentGhostSheets(map)
    }

    fun loadInitial(loaded: DocumentGhostSheets) {
        strokesByPage.clear()
        textNotesByPage.clear()
        imageNotesByPage.clear()
        settingsByPage.clear()
        loaded.sheetsByPage.forEach { (pIdx, sheet) ->
            if (sheet.hasContent) {
                if (sheet.strokes.isNotEmpty()) strokesByPage[pIdx] = sheet.strokes
                if (sheet.textNotes.isNotEmpty()) textNotesByPage[pIdx] = sheet.textNotes
                if (sheet.imageNotes.isNotEmpty()) imageNotesByPage[pIdx] = sheet.imageNotes
                settingsByPage[pIdx] = sheet.settings
            }
        }
        undoStack.clear()
        redoStack.clear()
    }

    private fun triggerPersist() {
        onPersist?.invoke(snapshot())
    }

    private fun pushUndo(action: GhostSheetAction) {
        undoStack.add(action)
        if (undoStack.size > 150) undoStack.removeAt(0)
        redoStack.clear()
        triggerPersist()
    }

    private fun ensurePageSettings(pageIndex: Int) {
        if (pageIndex !in settingsByPage) {
            settingsByPage[pageIndex] = defaultSettings
        }
    }

    fun updateSettings(pageIndex: Int, newSettings: GhostSheetSettings) {
        val sanitized = newSettings.copy(referenceOpacity = newSettings.safeOpacity)
        defaultSettings = sanitized
        settingsByPage[pageIndex] = sanitized
        if (hasSheetContent(pageIndex)) {
            triggerPersist()
        }
    }

    fun addStroke(pageIndex: Int, stroke: InkStroke) {
        ensurePageSettings(pageIndex)
        strokesByPage[pageIndex] = strokesByPage[pageIndex].orEmpty() + stroke
        pushUndo(GhostSheetAction.AddStroke(pageIndex, stroke))
    }

    fun eraseAt(
        pageIndex: Int,
        normPos: NormPoint,
        pageAspectRatio: Float,
        eraserMode: EraserMode = EraserMode.STROKE,
        eraserRadiusNorm: Float = DefaultDrawingPresets.DEFAULT_ERASER_RADIUS,
        sessionId: Long = 0L
    ) {
        val current = strokesByPage[pageIndex].orEmpty()
        if (current.isEmpty()) return

        val (updated, changed) = applyEraserToStrokes(
            strokes = current,
            normPos = normPos,
            pageAspectRatio = pageAspectRatio,
            eraserMode = eraserMode,
            eraserRadiusNorm = eraserRadiusNorm
        )
        if (!changed) return

        if (updated.isEmpty()) strokesByPage.remove(pageIndex)
        else strokesByPage[pageIndex] = updated

        val last = undoStack.lastOrNull()
        if (sessionId != 0L &&
            last is GhostSheetAction.ReplaceStrokes &&
            last.pageIndex == pageIndex &&
            last.sessionId == sessionId
        ) {
            undoStack[undoStack.lastIndex] = last.copy(newStrokes = updated)
        } else {
            undoStack.add(GhostSheetAction.ReplaceStrokes(pageIndex, sessionId, current, updated))
            if (undoStack.size > 150) undoStack.removeAt(0)
        }
        redoStack.clear()
        triggerPersist()
    }

    fun addTextNote(pageIndex: Int, item: TextNoteItem) {
        ensurePageSettings(pageIndex)
        textNotesByPage[pageIndex] = textNotesByPage[pageIndex].orEmpty() + item
        pushUndo(GhostSheetAction.AddText(pageIndex, item))
    }

    fun updateTextNote(pageIndex: Int, updated: TextNoteItem) {
        val list = textNotesByPage[pageIndex].orEmpty()
        val idx = list.indexOfFirst { it.id == updated.id }
        if (idx < 0 || list[idx] == updated) return
        val old = list[idx]
        textNotesByPage[pageIndex] = list.toMutableList().apply { this[idx] = updated }
        pushUndo(GhostSheetAction.UpdateText(pageIndex, old, updated))
    }

    fun removeTextNote(pageIndex: Int, id: Long) {
        val list = textNotesByPage[pageIndex].orEmpty()
        val idx = list.indexOfFirst { it.id == id }
        if (idx < 0) return
        val removed = list[idx]
        val next = list.toMutableList().apply { removeAt(idx) }
        if (next.isEmpty()) textNotesByPage.remove(pageIndex) else textNotesByPage[pageIndex] = next
        pushUndo(GhostSheetAction.RemoveText(pageIndex, removed, idx))
    }

    fun addImageNote(pageIndex: Int, item: ImageNoteItem) {
        ensurePageSettings(pageIndex)
        imageNotesByPage[pageIndex] = imageNotesByPage[pageIndex].orEmpty() + item
        pushUndo(GhostSheetAction.AddImage(pageIndex, item))
    }

    fun updateImageNote(pageIndex: Int, updated: ImageNoteItem) {
        val list = imageNotesByPage[pageIndex].orEmpty()
        val idx = list.indexOfFirst { it.id == updated.id }
        if (idx < 0 || list[idx] == updated) return
        val old = list[idx]
        imageNotesByPage[pageIndex] = list.toMutableList().apply { this[idx] = updated }
        pushUndo(GhostSheetAction.UpdateImage(pageIndex, old, updated))
    }

    fun removeImageNote(pageIndex: Int, id: Long) {
        val list = imageNotesByPage[pageIndex].orEmpty()
        val idx = list.indexOfFirst { it.id == id }
        if (idx < 0) return
        val removed = list[idx]
        val next = list.toMutableList().apply { removeAt(idx) }
        if (next.isEmpty()) imageNotesByPage.remove(pageIndex) else imageNotesByPage[pageIndex] = next
        pushUndo(GhostSheetAction.RemoveImage(pageIndex, removed, idx))
    }

    fun clearPage(pageIndex: Int) {
        val oldS = strokesByPage[pageIndex].orEmpty()
        val oldT = textNotesByPage[pageIndex].orEmpty()
        val oldI = imageNotesByPage[pageIndex].orEmpty()
        if (oldS.isEmpty() && oldT.isEmpty() && oldI.isEmpty()) return

        strokesByPage.remove(pageIndex)
        textNotesByPage.remove(pageIndex)
        imageNotesByPage.remove(pageIndex)
        pushUndo(GhostSheetAction.ClearPage(pageIndex, oldS, oldT, oldI))
    }

    fun undo() {
        if (undoStack.isEmpty()) return
        val action = undoStack.removeAt(undoStack.lastIndex)
        when (action) {
            is GhostSheetAction.AddStroke -> {
                val filtered = strokesByPage[action.pageIndex].orEmpty().filterNot { it.id == action.stroke.id }
                if (filtered.isEmpty()) strokesByPage.remove(action.pageIndex) else strokesByPage[action.pageIndex] = filtered
            }
            is GhostSheetAction.ReplaceStrokes -> {
                if (action.oldStrokes.isEmpty()) strokesByPage.remove(action.pageIndex)
                else strokesByPage[action.pageIndex] = action.oldStrokes
            }
            is GhostSheetAction.AddText -> {
                val filtered = textNotesByPage[action.pageIndex].orEmpty().filterNot { it.id == action.item.id }
                if (filtered.isEmpty()) textNotesByPage.remove(action.pageIndex) else textNotesByPage[action.pageIndex] = filtered
            }
            is GhostSheetAction.UpdateText -> {
                val cur = textNotesByPage[action.pageIndex].orEmpty().toMutableList()
                val idx = cur.indexOfFirst { it.id == action.newItem.id }
                if (idx >= 0) cur[idx] = action.oldItem
                textNotesByPage[action.pageIndex] = cur
            }
            is GhostSheetAction.RemoveText -> {
                val cur = textNotesByPage[action.pageIndex].orEmpty().toMutableList()
                cur.add(action.originalIndex.coerceIn(0, cur.size), action.item)
                textNotesByPage[action.pageIndex] = cur
            }
            is GhostSheetAction.AddImage -> {
                val filtered = imageNotesByPage[action.pageIndex].orEmpty().filterNot { it.id == action.item.id }
                if (filtered.isEmpty()) imageNotesByPage.remove(action.pageIndex) else imageNotesByPage[action.pageIndex] = filtered
            }
            is GhostSheetAction.UpdateImage -> {
                val cur = imageNotesByPage[action.pageIndex].orEmpty().toMutableList()
                val idx = cur.indexOfFirst { it.id == action.newItem.id }
                if (idx >= 0) cur[idx] = action.oldItem
                imageNotesByPage[action.pageIndex] = cur
            }
            is GhostSheetAction.RemoveImage -> {
                val cur = imageNotesByPage[action.pageIndex].orEmpty().toMutableList()
                cur.add(action.originalIndex.coerceIn(0, cur.size), action.item)
                imageNotesByPage[action.pageIndex] = cur
            }
            is GhostSheetAction.ClearPage -> {
                if (action.oldStrokes.isNotEmpty()) strokesByPage[action.pageIndex] = action.oldStrokes
                if (action.oldTexts.isNotEmpty()) textNotesByPage[action.pageIndex] = action.oldTexts
                if (action.oldImages.isNotEmpty()) imageNotesByPage[action.pageIndex] = action.oldImages
            }
        }
        redoStack.add(action)
        triggerPersist()
    }

    fun redo() {
        if (redoStack.isEmpty()) return
        val action = redoStack.removeAt(redoStack.lastIndex)
        when (action) {
            is GhostSheetAction.AddStroke -> {
                strokesByPage[action.pageIndex] = strokesByPage[action.pageIndex].orEmpty() + action.stroke
            }
            is GhostSheetAction.ReplaceStrokes -> {
                if (action.newStrokes.isEmpty()) strokesByPage.remove(action.pageIndex)
                else strokesByPage[action.pageIndex] = action.newStrokes
            }
            is GhostSheetAction.AddText -> {
                textNotesByPage[action.pageIndex] = textNotesByPage[action.pageIndex].orEmpty() + action.item
            }
            is GhostSheetAction.UpdateText -> {
                val cur = textNotesByPage[action.pageIndex].orEmpty().toMutableList()
                val idx = cur.indexOfFirst { it.id == action.oldItem.id }
                if (idx >= 0) cur[idx] = action.newItem
                textNotesByPage[action.pageIndex] = cur
            }
            is GhostSheetAction.RemoveText -> {
                val filtered = textNotesByPage[action.pageIndex].orEmpty().filterNot { it.id == action.item.id }
                if (filtered.isEmpty()) textNotesByPage.remove(action.pageIndex) else textNotesByPage[action.pageIndex] = filtered
            }
            is GhostSheetAction.AddImage -> {
                imageNotesByPage[action.pageIndex] = imageNotesByPage[action.pageIndex].orEmpty() + action.item
            }
            is GhostSheetAction.UpdateImage -> {
                val cur = imageNotesByPage[action.pageIndex].orEmpty().toMutableList()
                val idx = cur.indexOfFirst { it.id == action.oldItem.id }
                if (idx >= 0) cur[idx] = action.newItem
                imageNotesByPage[action.pageIndex] = cur
            }
            is GhostSheetAction.RemoveImage -> {
                val filtered = imageNotesByPage[action.pageIndex].orEmpty().filterNot { it.id == action.item.id }
                if (filtered.isEmpty()) imageNotesByPage.remove(action.pageIndex) else imageNotesByPage[action.pageIndex] = filtered
            }
            is GhostSheetAction.ClearPage -> {
                strokesByPage.remove(action.pageIndex)
                textNotesByPage.remove(action.pageIndex)
                imageNotesByPage.remove(action.pageIndex)
            }
        }
        undoStack.add(action)
        triggerPersist()
    }
}

@Composable
fun rememberPdfGhostSheetState(uriString: String): PdfGhostSheetState {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val saveJobRef = remember(uriString) { arrayOfNulls<Job>(1) }

    val state = remember(uriString) {
        PdfGhostSheetState(
            onPersist = { snap ->
                saveJobRef[0]?.cancel()
                saveJobRef[0] = scope.launch {
                    delay(160L)
                    PdfGhostSheetStore.save(context, uriString, snap)
                }
            }
        )
    }

    LaunchedEffect(uriString) {
        val loaded = PdfGhostSheetStore.load(context, uriString)
        state.loadInitial(loaded)
    }
    return state
}

// =========================================================================
// 4. Hayalet Not Yaprağı Yüksek Çözünürlüklü Bitmap Render Yardımcısı
// =========================================================================

internal fun renderGhostSheetBitmap(
    context: Context,
    sheet: PageGhostSheet,
    layerOrder: List<ContentLayer>,
    widthPx: Int,
    heightPx: Int,
    pdfReferenceBitmap: Bitmap? = null,
    includePdfReference: Boolean = false
): Bitmap {
    val bmpW = widthPx.coerceAtLeast(160)
    val bmpH = heightPx.coerceAtLeast(160)
    val w = bmpW.toFloat()
    val h = bmpH.toFloat()
    val settings = sheet.settings
    val isDarkPaper = settings.paperTheme == NotebookPaperTheme.DARK
    val imgPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG or AndroidPaint.FILTER_BITMAP_FLAG)

    val bmp = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
    val canvas = AndroidCanvas(bmp)
    canvas.drawColor(settings.paperTheme.bgArgb)

    InfiniteNotebookPdfExporter.drawPdfPaperPattern(
        canvas = canvas,
        w = w,
        h = h,
        template = settings.template,
        paperTheme = settings.paperTheme
    )

    if (includePdfReference && pdfReferenceBitmap != null && !pdfReferenceBitmap.isRecycled) {
        imgPaint.alpha = (settings.safeOpacity * 255f).roundToInt().coerceIn(12, 200)
        canvas.drawBitmap(pdfReferenceBitmap, null, RectF(0f, 0f, w, h), imgPaint)
        imgPaint.alpha = 255
    }

    canvas.save()
    canvas.clipRect(0f, 0f, w, h)
    layerOrder.forEach { layer ->
        when (layer) {
            ContentLayer.IMAGE -> {
                sheet.imageNotes.forEach { img ->
                    drawAndroidImageNote(canvas, img, w, h, imgPaint)
                }
            }
            ContentLayer.INK -> {
                sheet.strokes.filter { it.tool == StrokeToolType.HIGHLIGHTER }
                    .forEach { drawAndroidStroke(canvas, it, w, h, isDarkPaper = isDarkPaper) }
                sheet.strokes.filter { it.tool == StrokeToolType.PEN }
                    .forEach { drawAndroidStroke(canvas, it, w, h, isDarkPaper = isDarkPaper) }
            }
            ContentLayer.TEXT -> {
                sheet.textNotes.forEach { note ->
                    drawAndroidTextNote(context, canvas, note, w, h)
                }
            }
        }
    }
    canvas.restore()
    return bmp
}

// =========================================================================
// 5. Tam Ekran Hayalet Not Yaprağı Çalışma Arayüzü (PdfGhostSheetOverlay)
// =========================================================================

private data class GhostSheetTextEditReq(
    val existing: TextNoteItem?,
    val xNorm: Float,
    val yNorm: Float,
    val spawnScale: Float = 1f
)

private fun DrawScope.drawGhostSheetPaperPattern(
    template: NotebookTemplate,
    theme: NotebookPaperTheme
) {
    if (template == NotebookTemplate.BLANK) return
    val w = size.width
    val h = size.height
    if (w <= 1f || h <= 1f) return
    val lineColor = Color(theme.lineArgb)
    val accentColor = Color(theme.accentArgb)
    val step = (w * 0.042f).coerceAtLeast(8f)

    when (template) {
        NotebookTemplate.BLANK -> Unit
        NotebookTemplate.LINED -> {
            var y = step
            while (y < h) {
                drawLine(lineColor, Offset(w * 0.03f, y), Offset(w * 0.97f, y), 1.1f)
                y += step
            }
            drawLine(accentColor, Offset(w * 0.12f, 0f), Offset(w * 0.12f, h), 1.6f)
        }
        NotebookTemplate.GRID -> {
            var x = step
            while (x < w) {
                drawLine(lineColor, Offset(x, 0f), Offset(x, h), 1.0f)
                x += step
            }
            var y = step
            while (y < h) {
                drawLine(lineColor, Offset(0f, y), Offset(w, y), 1.0f)
                y += step
            }
        }
        NotebookTemplate.DOTTED -> {
            var y = step
            while (y < h) {
                var x = step
                while (x < w) {
                    drawCircle(lineColor, radius = 1.6f, center = Offset(x, y))
                    x += step
                }
                y += step
            }
        }
        NotebookTemplate.CORNELL -> {
            val cueX = w * 0.28f
            drawLine(accentColor, Offset(cueX, 0f), Offset(cueX, h), 1.6f)
            var y = step
            while (y < h) {
                drawLine(lineColor, Offset(cueX + w * 0.02f, y), Offset(w * 0.97f, y), 1.1f)
                y += step
            }
        }
    }
}

@Composable
internal fun PdfGhostSheetOverlay(
    controller: PdfController,
    ghostSheetState: PdfGhostSheetState,
    pageIndex: Int,
    drawingConfig: DrawingConfig,
    darkMode: DarkMode,
    maxZoom: Float,
    immersiveMode: Boolean,
    keepScreenOn: Boolean,
    onUpdateDrawingConfig: (DrawingConfig) -> Unit,
    onChangePage: (Int) -> Unit,
    onRequestExportPdf: () -> Unit,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val stylusTracker = remember { StylusTracker() }

    val safePageIndex = pageIndex.coerceIn(0, (controller.pageCount - 1).coerceAtLeast(0))
    val settings = ghostSheetState.pageSettings(safePageIndex)
    val isDarkPaper = settings.paperTheme == NotebookPaperTheme.DARK

    var activeToolName by rememberSaveable { mutableStateOf(DrawingTool.PEN.name) }
    var stylusOnly by rememberSaveable { mutableStateOf(true) }
    var penColorIdx by rememberSaveable { mutableIntStateOf(if (isDarkPaper) 3 else 2) }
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

    var scale by remember(safePageIndex) { mutableFloatStateOf(1f) }
    var offsetX by remember(safePageIndex) { mutableFloatStateOf(0f) }
    var offsetY by remember(safePageIndex) { mutableFloatStateOf(0f) }
    var viewportW by remember { mutableFloatStateOf(1080f) }
    var viewportH by remember { mutableFloatStateOf(1400f) }
    var toolbarBottomPx by remember { mutableFloatStateOf(0f) }
    var containerCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var sheetCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }

    var selectedOverlayId by remember(safePageIndex) { mutableStateOf<Long?>(null) }
    var isToolbarCollapsed by remember { mutableStateOf(false) }
    var showSettingsBar by remember { mutableStateOf(false) }
    var showLayerDialog by remember { mutableStateOf(false) }
    var showClearDialog by remember { mutableStateOf(false) }
    var editingColorSlot by remember { mutableStateOf<Pair<Boolean, Int>?>(null) }
    var editingSizeSlot by remember { mutableStateOf<Pair<Boolean, Int>?>(null) }
    var textEditReq by remember { mutableStateOf<GhostSheetTextEditReq?>(null) }
    var cropEditImg by remember { mutableStateOf<ImageNoteItem?>(null) }

    val preserveImagesDark = isDarkPaper && darkMode == DarkMode.ANATOMY_PRESERVE
    var refBitmap by remember(controller, safePageIndex, preserveImagesDark) {
        mutableStateOf(controller.getCachedPage(safePageIndex, preserveImagesDark))
    }

    val pageAspect = remember(refBitmap, controller) {
        val bmp = refBitmap
        if (bmp != null && bmp.height > 0) bmp.width.toFloat() / bmp.height.toFloat()
        else controller.defaultAspectRatio
    }

    fun resetZoom() {
        scale = 1f; offsetX = 0f; offsetY = 0f
    }

    fun applyCenteredZoom(factor: Float) {
        val vpW = viewportW.coerceAtLeast(1f)
        val vpH = viewportH.coerceAtLeast(1f)
        val oldScale = scale
        val newScale = (oldScale * factor).coerceIn(1f, maxZoom)
        if (newScale <= 1.001f) {
            resetZoom()
            return
        }
        val ratio = newScale / oldScale
        val cx = vpW * 0.5f
        val cy = vpH * 0.5f
        scale = newScale
        offsetX = (offsetX * ratio + cx * (1f - ratio)).coerceIn(-vpW * (newScale - 1f), 0f)
        offsetY = (offsetY * ratio + cy * (1f - ratio)).coerceIn(-vpH * (newScale - 1f), 0f)
    }

    fun resolveCenterOnSheet(): Pair<Float, Float> {
        val cCoords = containerCoords
        val sCoords = sheetCoords
        if (cCoords == null || sCoords == null || !cCoords.isAttached || !sCoords.isAttached) {
            return 0.5f to 0.5f
        }
        val safeScale = scale.coerceAtLeast(1f)
        val visTop = toolbarBottomPx.coerceIn(0f, viewportH * 0.42f)
        val screenCx = viewportW * 0.5f
        val screenCy = (visTop + viewportH) * 0.5f
        val localPt = Offset(
            x = (screenCx - offsetX) / safeScale,
            y = (screenCy - offsetY) / safeScale
        )
        val rect = runCatching { cCoords.localBoundingBoxOf(sCoords, clipBounds = false) }.getOrNull()
            ?: return 0.5f to 0.5f
        if (rect.width < 10f || rect.height < 10f) return 0.5f to 0.5f
        val nx = ((localPt.x - rect.left) / rect.width).coerceIn(0.08f, 0.92f)
        val ny = ((localPt.y - rect.top) / rect.height).coerceIn(0.08f, 0.92f)
        return nx to ny
    }

    val imagePickerLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            val (cx, cy) = resolveCenterOnSheet()
            val scaleAtPick = scale.coerceAtLeast(1f)
            val safeAspect = pageAspect.coerceIn(0.15f, 6.0f)
            scope.launch {
                val imported = OverlayImageStore.importImage(context, uri) ?: return@launch
                val (filePath, imgAspect) = imported
                val desiredW = (0.42f / scaleAtPick).coerceIn(0.12f, 0.46f)
                val (pw, ph) = computeProportionalImageSize(
                    desiredWidthPx = desiredW * safeAspect,
                    aspectRatio = imgAspect,
                    minWidthPx = 0.08f * safeAspect,
                    minHeightPx = 0.06f,
                    maxWidthPx = 0.85f * safeAspect,
                    maxHeightPx = 0.68f
                )
                val wNorm = pw / safeAspect
                val hNorm = ph
                val item = ImageNoteItem(
                    id = nextUniqueId(),
                    xNorm = (cx - wNorm * 0.5f).coerceIn(0.01f, (1f - wNorm).coerceAtLeast(0.01f)),
                    yNorm = (cy - hNorm * 0.5f).coerceIn(0.01f, (1f - hNorm).coerceAtLeast(0.01f)),
                    widthNorm = wNorm,
                    heightNorm = hNorm,
                    filePath = filePath
                )
                ghostSheetState.addImageNote(safePageIndex, item)
                selectedOverlayId = item.id
            }
        }
    }

    LaunchedEffect(activeTool, safePageIndex) {
        selectedOverlayId = null
        OverlayGestureState.clearSelectionBounds()
    }

    DisposableEffect(Unit) {
        OverlayGestureState.clearSelectionBounds()
        onDispose { OverlayGestureState.clearSelectionBounds() }
    }

    BackHandler {
        when {
            selectedOverlayId != null -> {
                selectedOverlayId = null
                OverlayGestureState.clearSelectionBounds()
            }
            else -> onClose()
        }
    }

    ReaderWindowEffects(
        immersive = immersiveMode &&
                !showLayerDialog &&
                !showClearDialog &&
                textEditReq == null &&
                cropEditImg == null &&
                editingColorSlot == null &&
                editingSizeSlot == null,
        keepScreenOn = keepScreenOn
    )

    val currentKeyHandler by rememberUpdatedState(newValue = { event: KeyEvent ->
        val hasBlockingDialog = showLayerDialog ||
                showClearDialog ||
                textEditReq != null ||
                cropEditImg != null ||
                editingColorSlot != null ||
                editingSizeSlot != null
        if (hasBlockingDialog) {
            false
        } else {
            dispatchDocumentShortcutKey(
                event = event,
                onUndo = { if (ghostSheetState.canUndo) ghostSheetState.undo() },
                onRedo = { if (ghostSheetState.canRedo) ghostSheetState.redo() },
                onNavLeft = {
                    if (safePageIndex > 0) {
                        resetZoom()
                        onChangePage(safePageIndex - 1)
                    }
                },
                onNavRight = {
                    if (safePageIndex < controller.pageCount - 1) {
                        resetZoom()
                        onChangePage(safePageIndex + 1)
                    }
                },
                onNavUp = {
                    if (scale > 1.001f) {
                        offsetY = (offsetY + viewportH * 0.2f).coerceIn(-viewportH * (scale - 1f), 0f)
                    } else if (safePageIndex > 0) {
                        resetZoom()
                        onChangePage(safePageIndex - 1)
                    }
                },
                onNavDown = {
                    if (scale > 1.001f) {
                        offsetY = (offsetY - viewportH * 0.2f).coerceIn(-viewportH * (scale - 1f), 0f)
                    } else if (safePageIndex < controller.pageCount - 1) {
                        resetZoom()
                        onChangePage(safePageIndex + 1)
                    }
                },
                onPageUp = {
                    if (safePageIndex > 0) {
                        resetZoom()
                        onChangePage(safePageIndex - 1)
                    }
                },
                onPageDown = {
                    if (safePageIndex < controller.pageCount - 1) {
                        resetZoom()
                        onChangePage(safePageIndex + 1)
                    }
                },
                onZoomIn = { applyCenteredZoom(1.22f) },
                onZoomOut = { applyCenteredZoom(1f / 1.22f) },
                onResetZoom = { resetZoom() },
                onEscape = {
                    if (selectedOverlayId != null) {
                        selectedOverlayId = null
                        OverlayGestureState.clearSelectionBounds()
                    } else {
                        onClose()
                    }
                    true
                }
            )
        }
    })

    DisposableEffect(Unit) {
        val previous = KeyboardShortcutHost.activeHandler
        val wrapper: (KeyEvent) -> Boolean = { ev -> currentKeyHandler(ev) }
        KeyboardShortcutHost.activeHandler = wrapper
        onDispose {
            if (KeyboardShortcutHost.activeHandler === wrapper) {
                KeyboardShortcutHost.activeHandler = previous
            }
        }
    }

    val curScale by rememberUpdatedState(scale)
    val curOffX by rememberUpdatedState(offsetX)
    val curOffY by rememberUpdatedState(offsetY)
    val curActiveTool by rememberUpdatedState(activeTool)
    val curStylusOnly by rememberUpdatedState(stylusOnly)
    val curMaxZoom by rememberUpdatedState(maxZoom)
    val curSelectedId by rememberUpdatedState(selectedOverlayId)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(if (isDarkPaper) Color(0xFF0E1016) else Color(0xFF23252E))
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .clipToBounds()
                .onGloballyPositioned { coords ->
                    containerCoords = coords
                    viewportW = coords.size.width.toFloat().coerceAtLeast(1f)
                    viewportH = coords.size.height.toFloat().coerceAtLeast(1f)
                }
                .pointerInput(safePageIndex) {
                    // Aşama 1 (Initial): Stylus takibi, 450 ms avuç içi reddi, 2 parmak zoom/pan
                    awaitEachGesture {
                        val firstDown = awaitFirstDown(requireUnconsumed = false)
                        if (firstDown.type == PointerType.Stylus || firstDown.type == PointerType.Eraser) {
                            stylusTracker.isStylusDown = true
                            stylusTracker.lastStylusMs = System.currentTimeMillis()
                            do {
                                val ev = awaitPointerEvent(PointerEventPass.Initial)
                                val hasStylus = ev.changes.any {
                                    it.pressed && (it.type == PointerType.Stylus || it.type == PointerType.Eraser)
                                }
                                if (hasStylus) {
                                    stylusTracker.lastStylusMs = System.currentTimeMillis()
                                }
                                ev.changes.forEach { ch ->
                                    if (ch.type != PointerType.Stylus && ch.type != PointerType.Eraser) {
                                        ch.consume()
                                    }
                                }
                            } while (ev.changes.any { it.pressed })
                            stylusTracker.isStylusDown = false
                            stylusTracker.lastStylusMs = System.currentTimeMillis()
                            return@awaitEachGesture
                        }

                        // Avuç içi reddi (stylus kalktıktan sonra 450 ms boyunca dokunmayı yut)
                        if (stylusTracker.isStylusDown || (System.currentTimeMillis() - stylusTracker.lastStylusMs < 450L)) {
                            firstDown.consume()
                            do {
                                val ev = awaitPointerEvent(PointerEventPass.Initial)
                                ev.changes.forEach { it.consume() }
                            } while (ev.changes.any { it.pressed })
                            return@awaitEachGesture
                        }

                        var wasMulti = false
                        do {
                            val ev = awaitPointerEvent(PointerEventPass.Initial)
                            if (ev.changes.any { it.type == PointerType.Stylus || it.type == PointerType.Eraser }) {
                                stylusTracker.isStylusDown = true
                                stylusTracker.lastStylusMs = System.currentTimeMillis()
                                return@awaitEachGesture
                            }
                            val pressed = ev.changes.filter { it.pressed }
                            if (pressed.size >= 2) {
                                val selBounds = OverlayGestureState.selectedItemBoundsInRoot
                                val overlayOwnsPinch = curSelectedId != null &&
                                        selBounds != null &&
                                        containerCoords != null &&
                                        pressed.any { ch ->
                                            val rootPt = containerCoords!!.localToRoot(ch.position)
                                            selBounds.inflate(48f).contains(rootPt)
                                        }
                                if (!overlayOwnsPinch) {
                                    wasMulti = true
                                    val countChanged = ev.changes.any { it.pressed != it.previousPressed }
                                    if (!countChanged) {
                                        val zoom = ev.calculateZoom()
                                        val pan = ev.calculatePan()
                                        val centroid = ev.calculateCentroid(useCurrent = false)
                                        val vpW = viewportW.coerceAtLeast(1f)
                                        val vpH = viewportH.coerceAtLeast(1f)
                                        val oldS = curScale
                                        val newS = (oldS * zoom).coerceIn(1f, curMaxZoom)
                                        if (newS <= 1.001f) {
                                            scale = 1f; offsetX = 0f; offsetY = 0f
                                        } else {
                                            val ratio = newS / oldS
                                            val rawX = curOffX * ratio + centroid.x * (1f - ratio) + pan.x
                                            val rawY = curOffY * ratio + centroid.y * (1f - ratio) + pan.y
                                            scale = newS
                                            offsetX = rawX.coerceIn(-vpW * (newS - 1f), 0f)
                                            offsetY = rawY.coerceIn(-vpH * (newS - 1f), 0f)
                                        }
                                    }
                                    ev.changes.forEach { it.consume() }
                                }
                            } else if (wasMulti) {
                                ev.changes.forEach { it.consume() }
                            }
                        } while (ev.changes.any { it.pressed })
                    }
                }
                .pointerInput(safePageIndex) {
                    // Aşama 2 (Final): Yakınlaştırılmışken tek parmak pan ve boşluğa dokununca seçim temizleme
                    val slop = viewConfiguration.touchSlop
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        if (down.isConsumed || down.type == PointerType.Stylus || down.type == PointerType.Eraser) {
                            return@awaitEachGesture
                        }
                        val allowFingerPan = !curActiveTool.isInkTool || curStylusOnly
                        val startPos = down.position
                        var moved = false
                        var multiSeen = false
                        do {
                            val ev = awaitPointerEvent(PointerEventPass.Final)
                            val pressed = ev.changes.filter { it.pressed }
                            if (pressed.size >= 2) {
                                multiSeen = true
                                continue
                            }
                            val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                            if (ch.isConsumed) {
                                moved = true
                                break
                            }
                            if (!moved && (ch.position - startPos).getDistance() > slop) {
                                moved = true
                            }
                            if (moved && !multiSeen && allowFingerPan && curScale > 1.001f && ch.pressed) {
                                val delta = ch.position - ch.previousPosition
                                val vpW = viewportW.coerceAtLeast(1f)
                                val vpH = viewportH.coerceAtLeast(1f)
                                offsetX = (curOffX + delta.x).coerceIn(-vpW * (curScale - 1f), 0f)
                                offsetY = (curOffY + delta.y).coerceIn(-vpH * (curScale - 1f), 0f)
                                ch.consume()
                            }
                        } while (ev.changes.any { it.pressed })

                        if (!moved && !multiSeen && curSelectedId != null) {
                            selectedOverlayId = null
                            OverlayGestureState.clearSelectionBounds()
                        }
                    }
                }
        ) {
            val density = LocalDensity.current
            val renderWidthPx = (with(density) { maxWidth.toPx() } * 1.8f).roundToInt().coerceIn(760, 2200)

            LaunchedEffect(controller, safePageIndex, renderWidthPx, preserveImagesDark) {
                refBitmap = controller.renderPage(safePageIndex, renderWidthPx, preserveImagesDark)
            }

            val topReserveDp = with(density) { toolbarBottomPx.toDp() }.coerceIn(0.dp, 200.dp)
            val maxSheetW = (maxWidth - 20.dp).coerceAtLeast(120.dp)
            val maxSheetH = (maxHeight - topReserveDp - 24.dp).coerceAtLeast(140.dp)
            val widthLimitedH = maxSheetW / pageAspect
            val (sheetWidthDp, sheetHeightDp) = if (widthLimitedH <= maxSheetH) {
                maxSheetW to widthLimitedH
            } else {
                (maxSheetH * pageAspect) to maxSheetH
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        transformOrigin = TransformOrigin(0f, 0f)
                        scaleX = scale
                        scaleY = scale
                        translationX = offsetX
                        translationY = offsetY
                        compositingStrategy = CompositingStrategy.Offscreen
                    },
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .padding(top = topReserveDp * 0.5f)
                        .width(sheetWidthDp)
                        .height(sheetHeightDp)
                        .onGloballyPositioned { sheetCoords = it }
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(settings.paperTheme.bgArgb))
                        .border(
                            width = 1.dp,
                            color = if (isDarkPaper) Color(0x5580D8FF) else Color(0x331565C0),
                            shape = RoundedCornerShape(8.dp)
                        )
                ) {
                    // 1. Katman: Kağıt şablonu deseni
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        drawGhostSheetPaperPattern(settings.template, settings.paperTheme)
                    }

                    // 2. Katman: İsteğe bağlı silik PDF sayfası referansı (kilitli, dokunmayı tüketmez)
                    val bmp = refBitmap
                    if (settings.showPdfReference && bmp != null && !bmp.isRecycled) {
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = "PDF sayfa ${safePageIndex + 1} referansı",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .fillMaxSize()
                                .alpha(settings.safeOpacity)
                        )
                    }

                    // 3. Katman: drawingConfig.layerOrder sırasıyla görsel, çizim ve metin
                    drawingConfig.layerOrder.forEach { layer ->
                        when (layer) {
                            ContentLayer.IMAGE -> {
                                PageImageOverlayLayer(
                                    pageIndex = safePageIndex,
                                    pageCount = 1,
                                    crossPageAxis = CrossPageAxis.VERTICAL,
                                    editable = activeTool == DrawingTool.IMAGE,
                                    imageNotes = ghostSheetState.pageImageNotes(safePageIndex),
                                    selectedItemId = selectedOverlayId,
                                    onSelectItem = { selectedOverlayId = it },
                                    onEditImageCrop = { _, img -> cropEditImg = img },
                                    onDuplicateImage = { pIdx, img ->
                                        val (loX, hiX) = computeLooseImageAxisBounds(img.widthNorm, 1f, minVisibleDpPx = 0.06f)
                                        val (loY, hiY) = computeLooseImageAxisBounds(img.heightNorm, 1f, minVisibleDpPx = 0.06f)
                                        val copy = img.copy(
                                            id = nextUniqueId(),
                                            xNorm = (img.xNorm + 0.04f).coerceIn(loX, hiX),
                                            yNorm = (img.yNorm + 0.04f).coerceIn(loY, hiY)
                                        )
                                        ghostSheetState.addImageNote(pIdx, copy)
                                        selectedOverlayId = copy.id
                                    },
                                    onUpdateImageNote = { pIdx, item -> ghostSheetState.updateImageNote(pIdx, item) },
                                    onMoveImageToPage = null,
                                    onDeleteImageNote = { pIdx, id -> ghostSheetState.removeImageNote(pIdx, id) },
                                    modifier = Modifier.fillMaxSize()
                                )
                            }

                            ContentLayer.INK -> {
                                PageAnnotationCanvas(
                                    pageIndex = safePageIndex,
                                    strokes = ghostSheetState.pageStrokes(safePageIndex),
                                    isDarkPage = isDarkPaper,
                                    activeTool = activeTool,
                                    penStyle = drawingConfig.penStyle,
                                    shapeSnapEnabled = drawingConfig.shapeSnapEnabled,
                                    eraserMode = drawingConfig.eraserMode,
                                    eraserRadiusNorm = drawingConfig.eraserRadiusNorm,
                                    stylusOnly = stylusOnly,
                                    penColorArgb = penColorArgb,
                                    highlighterColorArgb = highlighterColorArgb,
                                    penWidthNorm = penWidthNorm,
                                    highlighterWidthNorm = highlighterWidthNorm,
                                    onStrokeFinished = { pIdx, stroke -> ghostSheetState.addStroke(pIdx, stroke) },
                                    onEraseAt = { pIdx, normPos, aspect, sessionId ->
                                        ghostSheetState.eraseAt(
                                            pageIndex = pIdx,
                                            normPos = normPos,
                                            pageAspectRatio = aspect,
                                            eraserMode = drawingConfig.eraserMode,
                                            eraserRadiusNorm = drawingConfig.eraserRadiusNorm,
                                            sessionId = sessionId
                                        )
                                    },
                                    zoomScale = scale,
                                    modifier = Modifier.fillMaxSize()
                                )
                            }

                            ContentLayer.TEXT -> {
                                PageTextOverlayLayer(
                                    pageIndex = safePageIndex,
                                    pageCount = 1,
                                    crossPageAxis = CrossPageAxis.VERTICAL,
                                    editable = activeTool == DrawingTool.TEXT,
                                    textNotes = ghostSheetState.pageTextNotes(safePageIndex),
                                    selectedItemId = selectedOverlayId,
                                    onSelectItem = { selectedOverlayId = it },
                                    onEditTextNote = { _, note ->
                                        textEditReq = GhostSheetTextEditReq(
                                            existing = note,
                                            xNorm = note.xNorm,
                                            yNorm = note.yNorm
                                        )
                                    },
                                    onDuplicateText = { pIdx, note ->
                                        val copy = note.copy(
                                            id = nextUniqueId(),
                                            xNorm = (note.xNorm + 0.04f).coerceIn(0f, (1f - note.widthNorm).coerceAtLeast(0f)),
                                            yNorm = (note.yNorm + 0.04f).coerceIn(0f, 0.90f)
                                        )
                                        ghostSheetState.addTextNote(pIdx, copy)
                                        selectedOverlayId = copy.id
                                    },
                                    onUpdateTextNote = { pIdx, item -> ghostSheetState.updateTextNote(pIdx, item) },
                                    onMoveTextToPage = null,
                                    onDeleteTextNote = { pIdx, id -> ghostSheetState.removeTextNote(pIdx, id) },
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                        }
                    }
                }
            }
        }

        // Üst Çizim Araç Çubuğu + Kompakt Hayalet Yaprak Ayar Şeridi
        val restoreTabColorArgb = when (activeTool) {
            DrawingTool.PEN -> penColorArgb
            DrawingTool.HIGHLIGHTER -> highlighterColorArgb
            else -> null
        }

        AnimatedVisibility(
            visible = !isToolbarCollapsed,
            enter = slideInVertically(tween(220)) { -it } + fadeIn(tween(180)),
            exit = slideOutVertically(tween(200)) { -it } + fadeOut(tween(150)),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .onGloballyPositioned { coords ->
                    toolbarBottomPx = coords.size.height.toFloat()
                }
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.fillMaxWidth()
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
                    canUndo = ghostSheetState.canUndo,
                    canRedo = ghostSheetState.canRedo,
                    hasStrokesOnCurrentPage = ghostSheetState.hasSheetContent(safePageIndex),
                    hasAnyAnnotations = ghostSheetState.hasAnySheetContent(),
                    currentPageIndex = safePageIndex,
                    pageCount = controller.pageCount,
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
                        val (cx, cy) = resolveCenterOnSheet()
                        val safeScale = scale.coerceAtLeast(1f)
                        val defaultW = (0.42f / safeScale).coerceIn(0.14f, 0.44f)
                        textEditReq = GhostSheetTextEditReq(
                            existing = null,
                            xNorm = (cx - defaultW * 0.5f).coerceIn(0.02f, (1f - defaultW).coerceAtLeast(0.02f)),
                            yNorm = (cy - (0.04f / safeScale)).coerceIn(0.02f, 0.92f),
                            spawnScale = safeScale
                        )
                    },
                    onPickImageForPage = { imagePickerLauncher.launch("image/*") },
                    onAddTapeCenter = {},
                    onRequestExportPdf = onRequestExportPdf,
                    onUndo = { ghostSheetState.undo() },
                    onRedo = { ghostSheetState.redo() },
                    onRequestClearPage = { showClearDialog = true },
                    onPrevPage = {
                        if (safePageIndex > 0) {
                            resetZoom()
                            onChangePage(safePageIndex - 1)
                        }
                    },
                    onNextPage = {
                        if (safePageIndex < controller.pageCount - 1) {
                            resetZoom()
                            onChangePage(safePageIndex + 1)
                        }
                    },
                    onExitDrawing = onClose,
                    exitLabel = "← PDF'e Dön",
                    showTapeTool = false,
                    pageLabelOverride = "Yaprak ${safePageIndex + 1}/${controller.pageCount}",
                    canPrevPage = safePageIndex > 0,
                    canNextPage = safePageIndex < controller.pageCount - 1,
                    onCollapse = { isToolbarCollapsed = true }
                )

                // Kompakt, açılıp gizlenebilir Hayalet Yaprak Ayar Şeridi
                GhostSheetCompactSettingsBar(
                    pageNumberOneBased = safePageIndex + 1,
                    settings = settings,
                    expanded = showSettingsBar,
                    scale = scale,
                    onToggleExpanded = { showSettingsBar = !showSettingsBar },
                    onResetZoom = { resetZoom() },
                    onUpdateSettings = { updated ->
                        ghostSheetState.updateSettings(safePageIndex, updated)
                    }
                )
            }
        }

        // Araç çubuğu gizliyken üst sağ geri getirme kulakçığı
        AnimatedVisibility(
            visible = isToolbarCollapsed,
            enter = slideInVertically(tween(200)) { -it } + fadeIn(tween(180)),
            exit = slideOutVertically(tween(160)) { -it } + fadeOut(tween(120)),
            modifier = Modifier.align(Alignment.TopEnd)
        ) {
            LaunchedEffect(Unit) { toolbarBottomPx = 0f }
            DrawingToolbarRestoreTab(
                activeTool = activeTool,
                activeColorArgb = restoreTabColorArgb,
                onExpand = { isToolbarCollapsed = false }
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
                onSave = { savedNote ->
                    val adjusted = if (req.existing == null && req.spawnScale > 1.15f) {
                        savedNote.copy(
                            widthNorm = (savedNote.widthNorm / req.spawnScale).coerceIn(0.14f, 0.44f),
                            fontSizeNorm = (savedNote.fontSizeNorm / req.spawnScale.coerceAtMost(2.4f)).coerceIn(0.012f, 0.065f)
                        )
                    } else savedNote
                    if (req.existing == null) ghostSheetState.addTextNote(safePageIndex, adjusted)
                    else ghostSheetState.updateTextNote(safePageIndex, adjusted)
                    selectedOverlayId = adjusted.id
                    textEditReq = null
                },
                onDelete = if (req.existing != null) { id ->
                    ghostSheetState.removeTextNote(safePageIndex, id)
                    selectedOverlayId = null
                    textEditReq = null
                } else null
            )
        }

        val cropImg = cropEditImg
        if (cropImg != null) {
            ImageCropAndAdjustDialog(
                item = cropImg,
                pageAspectRatio = pageAspect,
                onDismiss = { cropEditImg = null },
                onSave = { updated ->
                    ghostSheetState.updateImageNote(safePageIndex, updated)
                    cropEditImg = null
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

        val colorEdit = editingColorSlot
        if (colorEdit != null) {
            val (isHl, slotIdx) = colorEdit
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

        val sizeEdit = editingSizeSlot
        if (sizeEdit != null) {
            val (isHl, slotIdx) = sizeEdit
            val curWidths = if (isHl) drawingConfig.highlighterWidths else drawingConfig.penWidths
            val defWidths = if (isHl) DefaultDrawingPresets.highlighterWidths else DefaultDrawingPresets.penWidths
            val safeIdx = slotIdx.coerceIn(0, curWidths.lastIndex)
            StrokeSizeDialog(
                safeIdx,
                curWidths[safeIdx],
                defWidths[safeIdx],
                if (isHl) highlighterColorArgb else penColorArgb,
                isHl,
                { editingSizeSlot = null }
            ) { newWidth ->
                val updated = curWidths.toMutableList().apply { this[safeIdx] = newWidth }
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
                containerColor = Color(0xFF1C1D24),
                titleContentColor = Color.White,
                title = { Text("Hayalet Yaprağı Temizle") },
                text = {
                    Text(
                        text = "Sayfa ${safePageIndex + 1} Hayalet Not Yaprağı'ndaki tüm çizim, metin ve görselleri temizlemek istiyor musun? (Geri Al ile kurtarabilirsin)",
                        color = Color(0xFFD0D0DA),
                        fontSize = 13.sp
                    )
                },
                confirmButton = {
                    Button(
                        onClick = {
                            ghostSheetState.clearPage(safePageIndex)
                            selectedOverlayId = null
                            showClearDialog = false
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFD32F2F))
                    ) { Text("Temizle", color = Color.White) }
                },
                dismissButton = {
                    TextButton(onClick = { showClearDialog = false }) { Text("İptal") }
                }
            )
        }
    }
}

@Composable
private fun GhostSheetCompactSettingsBar(
    pageNumberOneBased: Int,
    settings: GhostSheetSettings,
    expanded: Boolean,
    scale: Float,
    onToggleExpanded: () -> Unit,
    onResetZoom: () -> Unit,
    onUpdateSettings: (GhostSheetSettings) -> Unit
) {
    Surface(
        color = Color(0xEB1A1C24),
        border = BorderStroke(1.dp, Color(0xFF80D8FF).copy(alpha = 0.25f)),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .padding(horizontal = 12.dp)
            .widthIn(max = 760.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onToggleExpanded)
                        .padding(vertical = 2.dp)
                ) {
                    Text(
                        text = "👻 Sayfa $pageNumberOneBased Hayalet Yaprağı",
                        color = Color(0xFFE3F2FD),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                    val refLabel = if (settings.showPdfReference) {
                        "• PDF %${(settings.safeOpacity * 100f).roundToInt()}"
                    } else {
                        "• Referans Kapalı"
                    }
                    Text(
                        text = "$refLabel • ${settings.template.label}",
                        color = Color(0xFF9EA6B8),
                        fontSize = 11.sp,
                        maxLines = 1
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (scale > 1.05f) {
                        Surface(
                            color = Color.White.copy(alpha = 0.10f),
                            shape = RoundedCornerShape(7.dp),
                            modifier = Modifier
                                .clip(RoundedCornerShape(7.dp))
                                .clickable(onClick = onResetZoom)
                        ) {
                            Text(
                                text = "%100",
                                color = Color.White,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                            )
                        }
                    }

                    Surface(
                        color = if (expanded) Color(0xFF1565C0) else Color.White.copy(alpha = 0.08f),
                        shape = RoundedCornerShape(7.dp),
                        modifier = Modifier
                            .clip(RoundedCornerShape(7.dp))
                            .clickable(onClick = onToggleExpanded)
                    ) {
                        Text(
                            text = if (expanded) "▲ Gizle" else "▾ Yaprak Ayarı",
                            color = Color.White,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }
            }

            if (expanded) {
                HorizontalDivider(color = Color.White.copy(alpha = 0.08f))

                // PDF Referans Aç/Kapa + Opaklık
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable {
                                onUpdateSettings(settings.copy(showPdfReference = !settings.showPdfReference))
                            }
                    ) {
                        Text("PDF Referansı", color = Color(0xFFDADAE4), fontSize = 12.sp)
                        Spacer(modifier = Modifier.width(6.dp))
                        Switch(
                            checked = settings.showPdfReference,
                            onCheckedChange = {
                                onUpdateSettings(settings.copy(showPdfReference = it))
                            }
                        )
                    }

                    if (settings.showPdfReference) {
                        Slider(
                            value = settings.safeOpacity,
                            onValueChange = {
                                onUpdateSettings(settings.copy(referenceOpacity = it))
                            },
                            valueRange = GHOST_SHEET_MIN_REF_OPACITY..GHOST_SHEET_MAX_REF_OPACITY,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = "%${(settings.safeOpacity * 100f).roundToInt()}",
                            color = Color(0xFF80D8FF),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                // Kağıt Teması
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text("Kağıt:", color = Color(0xFF9E9EA8), fontSize = 11.sp)
                    NotebookPaperTheme.entries.forEach { theme ->
                        FilterChip(
                            selected = settings.paperTheme == theme,
                            onClick = { onUpdateSettings(settings.copy(paperTheme = theme)) },
                            label = { Text(theme.label, fontSize = 11.sp) }
                        )
                    }
                }

                // Şablon
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text("Şablon:", color = Color(0xFF9E9EA8), fontSize = 11.sp)
                    NotebookTemplate.entries.forEach { tpl ->
                        FilterChip(
                            selected = settings.template == tpl,
                            onClick = { onUpdateSettings(settings.copy(template = tpl)) },
                            label = { Text(tpl.label, fontSize = 11.sp) }
                        )
                    }
                }
            }
        }
    }
}
