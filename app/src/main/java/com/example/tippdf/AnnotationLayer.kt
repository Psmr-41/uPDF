package com.example.tippdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Color as AndroidColor
import android.graphics.DashPathEffect
import android.graphics.Paint as AndroidPaint
import android.graphics.Path as AndroidPath
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.SystemClock
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.LruCache
import android.view.KeyEvent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.*
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isTertiaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

object StylusHardwareState {
    @Volatile
    var isSideButtonPressed: Boolean = false
    @Volatile
    var isMouseSecondaryPressed: Boolean = false
    @Volatile
    var lastMouseSecondaryEventUptimeMs: Long = 0L
    @Volatile
    var suppressMouseBack: Boolean = false
}

object KeyboardShortcutHost {
    @Volatile
    var activeHandler: ((KeyEvent) -> Boolean)? = null
}

internal fun dispatchDocumentShortcutKey(
    event: KeyEvent,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onNavLeft: () -> Unit,
    onNavRight: () -> Unit,
    onNavUp: () -> Unit,
    onNavDown: () -> Unit,
    onPageUp: () -> Unit,
    onPageDown: () -> Unit,
    onZoomIn: () -> Unit,
    onZoomOut: () -> Unit,
    onResetZoom: () -> Unit,
    onEscape: () -> Boolean
): Boolean {
    if (event.action != KeyEvent.ACTION_DOWN) return false
    if (event.isAltPressed || event.isMetaPressed) return false

    val ctrl = event.isCtrlPressed
    val shift = event.isShiftPressed
    val keyCode = event.keyCode

    if (ctrl) {
        return when (keyCode) {
            KeyEvent.KEYCODE_Z -> {
                if (shift) onRedo() else onUndo()
                true
            }
            KeyEvent.KEYCODE_Y -> {
                if (!shift) {
                    onRedo()
                    true
                } else false
            }
            KeyEvent.KEYCODE_PLUS,
            KeyEvent.KEYCODE_EQUALS,
            KeyEvent.KEYCODE_NUMPAD_ADD -> {
                onZoomIn()
                true
            }
            KeyEvent.KEYCODE_MINUS,
            KeyEvent.KEYCODE_NUMPAD_SUBTRACT -> {
                onZoomOut()
                true
            }
            KeyEvent.KEYCODE_0,
            KeyEvent.KEYCODE_NUMPAD_0 -> {
                if (!shift && event.repeatCount == 0) {
                    onResetZoom()
                    true
                } else false
            }
            else -> false
        }
    }

    return when (keyCode) {
        KeyEvent.KEYCODE_DPAD_RIGHT -> {
            onNavRight()
            true
        }
        KeyEvent.KEYCODE_DPAD_LEFT -> {
            onNavLeft()
            true
        }
        KeyEvent.KEYCODE_DPAD_DOWN -> {
            onNavDown()
            true
        }
        KeyEvent.KEYCODE_DPAD_UP -> {
            onNavUp()
            true
        }
        KeyEvent.KEYCODE_PAGE_DOWN -> {
            onPageDown()
            true
        }
        KeyEvent.KEYCODE_PAGE_UP -> {
            onPageUp()
            true
        }
        KeyEvent.KEYCODE_ESCAPE -> {
            if (event.repeatCount == 0) onEscape() else true
        }
        else -> false
    }
}

private val strokeIdGenerator = AtomicLong(System.nanoTime())
internal fun nextUniqueId(): Long = strokeIdGenerator.incrementAndGet()

enum class DrawingTool(val label: String) {
    NONE("Okuma"),
    PEN("Kalem"),
    HIGHLIGHTER("Fosforlu"),
    ERASER("Silgi"),
    TEXT("Metin"),
    IMAGE("Görsel"),
    TAPE("Bant");

    val isInkTool: Boolean
        get() = this == PEN || this == HIGHLIGHTER || this == ERASER

    fun toOverlayEditMode(): OverlayEditMode = when (this) {
        TEXT -> OverlayEditMode.EDIT_TEXT
        IMAGE -> OverlayEditMode.EDIT_IMAGE
        TAPE -> OverlayEditMode.EDIT_TAPE
        else -> OverlayEditMode.READ_ONLY
    }

    companion object {
        fun fromName(name: String): DrawingTool =
            entries.firstOrNull { it.name == name } ?: NONE
    }
}

enum class StrokeToolType {
    PEN,
    HIGHLIGHTER
}

data class NormPoint(
    val x: Float,
    val y: Float,
    val pressure: Float = 0.5f
)

data class InkStroke(
    val id: Long,
    val tool: StrokeToolType,
    val penStyle: PenStyle = PenStyle.BALLPOINT,
    val colorArgb: Int,
    val widthNorm: Float,
    val points: List<NormPoint>
)

class StylusTracker {
    @Volatile
    var lastStylusMs: Long = 0L

    @Volatile
    var isStylusDown: Boolean = false
}

data class DocumentAnnotations(
    val strokesByPage: Map<Int, List<InkStroke>> = emptyMap(),
    val textNotesByPage: Map<Int, List<TextNoteItem>> = emptyMap(),
    val imageNotesByPage: Map<Int, List<ImageNoteItem>> = emptyMap(),
    val studyTapesByPage: Map<Int, List<StudyTapeItem>> = emptyMap()
)

sealed class AnnotationAction {
    data class AddStroke(val pageIndex: Int, val stroke: InkStroke) : AnnotationAction()
    data class ReplaceStrokes(
        val pageIndex: Int,
        val sessionId: Long,
        val oldStrokes: List<InkStroke>,
        val newStrokes: List<InkStroke>
    ) : AnnotationAction()

    data class AddText(val pageIndex: Int, val item: TextNoteItem) : AnnotationAction()
    data class UpdateText(val pageIndex: Int, val oldItem: TextNoteItem, val newItem: TextNoteItem) : AnnotationAction()
    data class RemoveText(val pageIndex: Int, val item: TextNoteItem, val originalIndex: Int) : AnnotationAction()
    data class MoveText(
        val fromPage: Int,
        val toPage: Int,
        val oldItem: TextNoteItem,
        val newItem: TextNoteItem,
        val originalIndex: Int
    ) : AnnotationAction()

    data class AddImage(val pageIndex: Int, val item: ImageNoteItem) : AnnotationAction()
    data class UpdateImage(val pageIndex: Int, val oldItem: ImageNoteItem, val newItem: ImageNoteItem) : AnnotationAction()
    data class RemoveImage(val pageIndex: Int, val item: ImageNoteItem, val originalIndex: Int) : AnnotationAction()
    data class MoveImage(
        val fromPage: Int,
        val toPage: Int,
        val oldItem: ImageNoteItem,
        val newItem: ImageNoteItem,
        val originalIndex: Int
    ) : AnnotationAction()

    data class AddTape(val pageIndex: Int, val item: StudyTapeItem) : AnnotationAction()
    data class UpdateTape(val pageIndex: Int, val oldItem: StudyTapeItem, val newItem: StudyTapeItem) : AnnotationAction()
    data class SetTapeOpacity(val pageIndex: Int, val id: Long, val oldOpacity: Float, val newOpacity: Float) : AnnotationAction()
    data class SetAllTapesOpacity(val oldOpacities: Map<Long, Float>, val newOpacity: Float) : AnnotationAction()
    data class RemoveTape(val pageIndex: Int, val item: StudyTapeItem, val originalIndex: Int) : AnnotationAction()
    data class MoveTape(
        val fromPage: Int,
        val toPage: Int,
        val oldItem: StudyTapeItem,
        val newItem: StudyTapeItem,
        val originalIndex: Int
    ) : AnnotationAction()

    data class ClearPage(
        val pageIndex: Int,
        val oldStrokes: List<InkStroke>,
        val oldTexts: List<TextNoteItem>,
        val oldImages: List<ImageNoteItem>,
        val oldTapes: List<StudyTapeItem>
    ) : AnnotationAction()

    data class BatchImport(
        val addedStrokesByPage: Map<Int, List<InkStroke>>,
        val addedTextsByPage: Map<Int, List<TextNoteItem>>,
        val addedImagesByPage: Map<Int, List<ImageNoteItem>>
    ) : AnnotationAction()
}

object AnnotationStore {
    const val STORAGE_DIR_NAME = "pdf_annotations"

    fun storageFileName(uriString: String): String = "ink_${sha256Hex(uriString)}.json"

    fun legacyStorageFileName(uriString: String): String {
        val hash = uriString.hashCode().toUInt().toString(16)
        return "ink_$hash.json"
    }

    internal fun storageDir(context: Context): File =
        File(context.filesDir, STORAGE_DIR_NAME).apply { mkdirs() }

    fun serializeToJsonString(snapshot: DocumentAnnotations): String {
        val pagesObj = LinkedHashMap<String, Any?>()
        snapshot.strokesByPage.entries.sortedBy { it.key }.forEach { (pageIdx, strokes) ->
            if (strokes.isNotEmpty()) {
                val arr = strokes.map { s ->
                    val ptsArr = ArrayList<Double>(s.points.size * 2)
                    val savePressure = s.tool == StrokeToolType.PEN &&
                            (s.penStyle == PenStyle.FOUNTAIN || s.penStyle == PenStyle.PENCIL)
                    val prArr = if (savePressure) ArrayList<Double>(s.points.size) else null
                    s.points.forEach { pt ->
                        ptsArr.add(((pt.x * 10000f).toInt()) / 10000.0)
                        ptsArr.add(((pt.y * 10000f).toInt()) / 10000.0)
                        prArr?.add(((pt.pressure * 100f).toInt()) / 100.0)
                    }
                    LinkedHashMap<String, Any?>().apply {
                        put("id", s.id)
                        put("t", s.tool.name)
                        if (s.tool == StrokeToolType.PEN && s.penStyle != PenStyle.BALLPOINT) {
                            put("ps", s.penStyle.name)
                        }
                        put("c", s.colorArgb)
                        put("w", s.widthNorm.toDouble())
                        put("p", ptsArr)
                        if (prArr != null) put("pr", prArr)
                    }
                }
                pagesObj[pageIdx.toString()] = arr
            }
        }

        val textsObj = LinkedHashMap<String, Any?>()
        snapshot.textNotesByPage.entries.sortedBy { it.key }.forEach { (pageIdx, list) ->
            if (list.isNotEmpty()) {
                val arr = list.map { n ->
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
                textsObj[pageIdx.toString()] = arr
            }
        }

        val imagesObj = LinkedHashMap<String, Any?>()
        snapshot.imageNotesByPage.entries.sortedBy { it.key }.forEach { (pageIdx, list) ->
            if (list.isNotEmpty()) {
                val arr = list.map { img ->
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
                imagesObj[pageIdx.toString()] = arr
            }
        }

        val tapesObj = LinkedHashMap<String, Any?>()
        snapshot.studyTapesByPage.entries.sortedBy { it.key }.forEach { (pageIdx, list) ->
            if (list.isNotEmpty()) {
                val arr = list.map { tp ->
                    LinkedHashMap<String, Any?>().apply {
                        put("id", tp.id)
                        put("x", tp.xNorm.toDouble())
                        put("y", tp.yNorm.toDouble())
                        put("w", tp.widthNorm.toDouble())
                        put("h", tp.heightNorm.toDouble())
                        put("c", tp.colorArgb)
                        if (abs(tp.rotationDeg) > 0.05f) put("rot", tp.rotationDeg.toDouble())
                        if (tp.opacity < 0.999f) put("op", tp.opacity.toDouble())
                    }
                }
                tapesObj[pageIdx.toString()] = arr
            }
        }

        val root = LinkedHashMap<String, Any?>().apply {
            put("v", 5)
            put("pages", pagesObj)
            put("texts", textsObj)
            put("images", imagesObj)
            put("tapes", tapesObj)
        }
        return SimpleJsonCodec.encode(root)
    }

    @Suppress("UNCHECKED_CAST")
    fun deserializeFromJsonString(
        rawJson: String,
        verifyImageFilesExist: Boolean = true
    ): DocumentAnnotations {
        val root = SimpleJsonCodec.decodeStrict(rawJson) as? Map<String, Any?>
            ?: throw IllegalArgumentException("Annotation JSON kökü nesne değil")

        val strokesMap = HashMap<Int, List<InkStroke>>()
        (root["pages"] as? Map<String, Any?>)?.forEach { (key, rawArr) ->
            val pageIdx = key.toIntOrNull() ?: return@forEach
            val arr = rawArr as? List<Any?> ?: return@forEach
            val strokes = ArrayList<InkStroke>(arr.size)
            for (rawItem in arr) {
                val sObj = rawItem as? Map<String, Any?> ?: continue
                val tool = if (sObj.jsonStr("t", "PEN") == "HIGHLIGHTER") {
                    StrokeToolType.HIGHLIGHTER
                } else {
                    StrokeToolType.PEN
                }
                val penStyle = PenStyle.fromName(sObj.jsonStr("ps", "").ifBlank { null })
                val ptsArr = sObj["p"] as? List<Any?> ?: continue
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
                    pts.add(NormPoint(x = px, y = py, pressure = pr))
                    j += 2
                    ptIdx++
                }
                if (pts.isNotEmpty()) {
                    strokes.add(
                        InkStroke(
                            id = sObj.jsonLong("id", nextUniqueId()),
                            tool = tool,
                            penStyle = penStyle,
                            colorArgb = sObj.jsonInt("c", DefaultDrawingPresets.penColors[0]),
                            widthNorm = sObj.jsonFloat("w", 0.004f),
                            points = pts
                        )
                    )
                }
            }
            if (strokes.isNotEmpty()) strokesMap[pageIdx] = strokes
        }

        val textsMap = HashMap<Int, List<TextNoteItem>>()
        (root["texts"] as? Map<String, Any?>)?.forEach { (key, rawArr) ->
            val pageIdx = key.toIntOrNull() ?: return@forEach
            val arr = rawArr as? List<Any?> ?: return@forEach
            val list = ArrayList<TextNoteItem>(arr.size)
            for (rawItem in arr) {
                val o = rawItem as? Map<String, Any?> ?: continue
                val txt = o.jsonStr("txt", "")
                if (txt.isNotEmpty()) {
                    list.add(
                        TextNoteItem(
                            id = o.jsonLong("id", nextUniqueId()),
                            xNorm = o.jsonFloat("x", 0.1f),
                            yNorm = o.jsonFloat("y", 0.1f),
                            widthNorm = o.jsonFloat("w", 0.42f),
                            text = txt,
                            fontId = o.jsonStr("f", CustomFontStore.FONT_SANS),
                            fontSizeNorm = o.jsonFloat("fs", 0.026f),
                            colorArgb = o.jsonInt("c", OverlayPalettes.textColors[0]),
                            bgColorArgb = o.jsonInt("bg", OverlayPalettes.textBgColors[1]),
                            bold = o.jsonBool("b", false),
                            italic = o.jsonBool("i", false),
                            underline = o.jsonBool("u", false),
                            alignment = TextAlignOption.fromName(o.jsonStr("al", "").ifBlank { null }),
                            rotationDeg = o.jsonFloat("rot", 0f)
                        )
                    )
                }
            }
            if (list.isNotEmpty()) textsMap[pageIdx] = list
        }

        val imagesMap = HashMap<Int, List<ImageNoteItem>>()
        (root["images"] as? Map<String, Any?>)?.forEach { (key, rawArr) ->
            val pageIdx = key.toIntOrNull() ?: return@forEach
            val arr = rawArr as? List<Any?> ?: return@forEach
            val list = ArrayList<ImageNoteItem>(arr.size)
            for (rawItem in arr) {
                val o = rawItem as? Map<String, Any?> ?: continue
                val path = o.jsonStr("fp", "")
                if (path.isNotEmpty() && (!verifyImageFilesExist || File(path).exists())) {
                    list.add(
                        ImageNoteItem(
                            id = o.jsonLong("id", nextUniqueId()),
                            xNorm = o.jsonFloat("x", 0.1f),
                            yNorm = o.jsonFloat("y", 0.1f),
                            widthNorm = o.jsonFloat("w", 0.35f),
                            heightNorm = o.jsonFloat("h", 0.25f),
                            rotationDeg = o.jsonFloat("rot", 0f),
                            filePath = path,
                            cropLeft = o.jsonFloat("cl", 0f).coerceIn(0f, 0.9f),
                            cropTop = o.jsonFloat("ct", 0f).coerceIn(0f, 0.9f),
                            cropRight = o.jsonFloat("cr", 1f).coerceIn(0.1f, 1f),
                            cropBottom = o.jsonFloat("cb", 1f).coerceIn(0.1f, 1f),
                            opacity = o.jsonFloat("op", 1f).coerceIn(0.15f, 1f)
                        )
                    )
                }
            }
            if (list.isNotEmpty()) imagesMap[pageIdx] = list
        }

        val tapesMap = HashMap<Int, List<StudyTapeItem>>()
        (root["tapes"] as? Map<String, Any?>)?.forEach { (key, rawArr) ->
            val pageIdx = key.toIntOrNull() ?: return@forEach
            val arr = rawArr as? List<Any?> ?: return@forEach
            val list = ArrayList<StudyTapeItem>(arr.size)
            for (rawItem in arr) {
                val o = rawItem as? Map<String, Any?> ?: continue
                list.add(
                    StudyTapeItem(
                        id = o.jsonLong("id", nextUniqueId()),
                        xNorm = o.jsonFloat("x", 0.1f),
                        yNorm = o.jsonFloat("y", 0.1f),
                        widthNorm = o.jsonFloat("w", 0.22f),
                        heightNorm = o.jsonFloat("h", 0.05f),
                        colorArgb = o.jsonInt("c", OverlayPalettes.tapeColors[0]),
                        rotationDeg = o.jsonFloat("rot", 0f),
                        opacity = o.jsonFloat("op", 1f).coerceIn(0.35f, 1f)
                    )
                )
            }
            if (list.isNotEmpty()) tapesMap[pageIdx] = list
        }

        return DocumentAnnotations(strokesMap, textsMap, imagesMap, tapesMap)
    }

    private fun tryReadFile(
        file: File,
        verifyImageFilesExist: Boolean
    ): DocumentAnnotations? {
        if (!file.exists() || file.length() <= 0L) return null
        return runCatching {
            deserializeFromJsonString(file.readText(Charsets.UTF_8), verifyImageFilesExist)
        }.getOrNull()
    }

    private fun verifyPersistedFile(file: File): Boolean {
        if (!file.exists() || file.length() <= 0L) return false
        return runCatching {
            val parsed = SimpleJsonCodec.decodeStrict(file.readText(Charsets.UTF_8))
            parsed is Map<*, *> && parsed.containsKey("v")
        }.getOrDefault(false)
    }

    fun loadFromDir(
        dir: File,
        uriString: String,
        verifyImageFilesExist: Boolean = true
    ): DocumentAnnotations {
        val shaFile = File(dir, storageFileName(uriString))
        tryReadFile(shaFile, verifyImageFilesExist)?.let { return it }

        val legacyFile = File(dir, legacyStorageFileName(uriString))
        if (legacyFile != shaFile) {
            tryReadFile(legacyFile, verifyImageFilesExist)?.let { return it }
        }
        return DocumentAnnotations()
    }

    fun saveToDir(
        dir: File,
        uriString: String,
        snapshot: DocumentAnnotations
    ): Boolean {
        val shaFile = File(dir, storageFileName(uriString))
        val legacyFile = File(dir, legacyStorageFileName(uriString))

        val isEmptyAll = snapshot.strokesByPage.values.all { it.isEmpty() } &&
                snapshot.textNotesByPage.values.all { it.isEmpty() } &&
                snapshot.imageNotesByPage.values.all { it.isEmpty() } &&
                snapshot.studyTapesByPage.values.all { it.isEmpty() }

        if (isEmptyAll) {
            if (shaFile.exists()) runCatching { shaFile.delete() }
            if (legacyFile != shaFile && legacyFile.exists()) runCatching { legacyFile.delete() }
            return true
        }

        if (!dir.exists() && !dir.mkdirs()) return false
        if (!dir.isDirectory) return false

        val jsonText = serializeToJsonString(snapshot)
        val tmpFile = File(dir, "${shaFile.name}.tmp")
        val written = runCatching {
            tmpFile.writeText(jsonText, Charsets.UTF_8)
            tmpFile.exists() && tmpFile.length() > 0L
        }.getOrDefault(false)

        if (!written) {
            runCatching { tmpFile.delete() }
            return false
        }

        val moved = tmpFile.renameTo(shaFile) || runCatching {
            tmpFile.copyTo(shaFile, overwrite = true)
            tmpFile.delete()
            true
        }.getOrDefault(false)

        if (!moved) {
            runCatching { tmpFile.delete() }
            return false
        }

        val verified = verifyPersistedFile(shaFile)
        if (verified && legacyFile != shaFile && legacyFile.exists()) {
            runCatching { legacyFile.delete() }
        }
        return verified
    }

    suspend fun load(context: Context, uriString: String): DocumentAnnotations =
        withContext(Dispatchers.IO) {
            loadFromDir(storageDir(context), uriString, verifyImageFilesExist = true)
        }

    suspend fun save(
        context: Context,
        uriString: String,
        snapshot: DocumentAnnotations
    ) = withContext(Dispatchers.IO) {
        runCatching {
            saveToDir(storageDir(context), uriString, snapshot)
        }
        Unit
    }
}

class PdfAnnotationState(
    private val context: Context,
    private val uriString: String,
    private val scope: CoroutineScope
) {
    val strokesByPage = mutableStateMapOf<Int, List<InkStroke>>()
    val textNotesByPage = mutableStateMapOf<Int, List<TextNoteItem>>()
    val imageNotesByPage = mutableStateMapOf<Int, List<ImageNoteItem>>()
    val studyTapesByPage = mutableStateMapOf<Int, List<StudyTapeItem>>()

    private val undoStack = mutableStateListOf<AnnotationAction>()
    private val redoStack = mutableStateListOf<AnnotationAction>()
    private var saveJob: Job? = null

    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()

    fun pageStrokes(pageIndex: Int): List<InkStroke> = strokesByPage[pageIndex].orEmpty()
    fun pageTextNotes(pageIndex: Int): List<TextNoteItem> = textNotesByPage[pageIndex].orEmpty()
    fun pageImageNotes(pageIndex: Int): List<ImageNoteItem> = imageNotesByPage[pageIndex].orEmpty()
    fun pageStudyTapes(pageIndex: Int): List<StudyTapeItem> = studyTapesByPage[pageIndex].orEmpty()

    fun hasStrokes(pageIndex: Int): Boolean =
        !strokesByPage[pageIndex].isNullOrEmpty() ||
                !textNotesByPage[pageIndex].isNullOrEmpty() ||
                !imageNotesByPage[pageIndex].isNullOrEmpty() ||
                !studyTapesByPage[pageIndex].isNullOrEmpty()

    fun hasAnyAnnotations(): Boolean =
        strokesByPage.values.any { it.isNotEmpty() } ||
                textNotesByPage.values.any { it.isNotEmpty() } ||
                imageNotesByPage.values.any { it.isNotEmpty() } ||
                studyTapesByPage.values.any { it.isNotEmpty() }

    fun allTapeIds(): Set<Long> =
        studyTapesByPage.values.flatten().mapTo(HashSet()) { it.id }

    fun findStudyTape(id: Long): Pair<Int, StudyTapeItem>? {
        for ((pIdx, list) in studyTapesByPage) {
            val found = list.firstOrNull { it.id == id }
            if (found != null) return pIdx to found
        }
        return null
    }

    fun snapshot(): DocumentAnnotations = DocumentAnnotations(
        strokesByPage = HashMap(strokesByPage),
        textNotesByPage = HashMap(textNotesByPage),
        imageNotesByPage = HashMap(imageNotesByPage),
        studyTapesByPage = HashMap(studyTapesByPage)
    )

    fun loadInitial(loaded: DocumentAnnotations) {
        strokesByPage.clear()
        textNotesByPage.clear()
        imageNotesByPage.clear()
        studyTapesByPage.clear()
        loaded.strokesByPage.forEach { (k, v) -> if (v.isNotEmpty()) strokesByPage[k] = v }
        loaded.textNotesByPage.forEach { (k, v) -> if (v.isNotEmpty()) textNotesByPage[k] = v }
        loaded.imageNotesByPage.forEach { (k, v) -> if (v.isNotEmpty()) imageNotesByPage[k] = v }
        loaded.studyTapesByPage.forEach { (k, v) -> if (v.isNotEmpty()) studyTapesByPage[k] = v }
        undoStack.clear()
        redoStack.clear()
    }

    fun cancelPendingSave() {
        saveJob?.cancel()
        saveJob = null
    }

    /**
     * Paket içe aktarma sonrası canlı durumu anında yeniler; bekleyen debounce kaydını iptal eder
     * ve tutarlılık için undo/redo yığınlarını sıfırlar.
     */
    fun applyImportedSnapshot(imported: DocumentAnnotations, persistNow: Boolean = false) {
        cancelPendingSave()
        loadInitial(imported)
        if (persistNow) {
            val snap = snapshot()
            saveJob = scope.launch {
                AnnotationStore.save(context, uriString, snap)
            }
        }
    }

    private fun pushUndo(action: AnnotationAction) {
        undoStack.add(action)
        if (undoStack.size > 150) undoStack.removeAt(0)
        redoStack.clear()
        persistDebounced()
    }

    private fun persistDebounced() {
        val snap = snapshot()
        saveJob?.cancel()
        saveJob = scope.launch {
            delay(160L)
            AnnotationStore.save(context, uriString, snap)
        }
    }

    // --- Kalem & Çift Modlu Silgi ---
    fun addStroke(pageIndex: Int, stroke: InkStroke) {
        strokesByPage[pageIndex] = strokesByPage[pageIndex].orEmpty() + stroke
        pushUndo(AnnotationAction.AddStroke(pageIndex, stroke))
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
            last is AnnotationAction.ReplaceStrokes &&
            last.pageIndex == pageIndex &&
            last.sessionId == sessionId
        ) {
            undoStack[undoStack.lastIndex] = last.copy(newStrokes = updated)
        } else {
            undoStack.add(AnnotationAction.ReplaceStrokes(pageIndex, sessionId, current, updated))
            if (undoStack.size > 150) undoStack.removeAt(0)
        }
        redoStack.clear()
        persistDebounced()
    }

    // --- Metin Kutuları ---
    fun addTextNote(pageIndex: Int, item: TextNoteItem) {
        textNotesByPage[pageIndex] = textNotesByPage[pageIndex].orEmpty() + item
        pushUndo(AnnotationAction.AddText(pageIndex, item))
    }

    fun updateTextNote(pageIndex: Int, updated: TextNoteItem) {
        val list = textNotesByPage[pageIndex].orEmpty()
        val idx = list.indexOfFirst { it.id == updated.id }
        if (idx < 0 || list[idx] == updated) return
        val old = list[idx]
        textNotesByPage[pageIndex] = list.toMutableList().apply { this[idx] = updated }
        pushUndo(AnnotationAction.UpdateText(pageIndex, old, updated))
    }

    fun removeTextNote(pageIndex: Int, id: Long) {
        val list = textNotesByPage[pageIndex].orEmpty()
        val idx = list.indexOfFirst { it.id == id }
        if (idx < 0) return
        val removed = list[idx]
        val next = list.toMutableList().apply { removeAt(idx) }
        if (next.isEmpty()) textNotesByPage.remove(pageIndex) else textNotesByPage[pageIndex] = next
        pushUndo(AnnotationAction.RemoveText(pageIndex, removed, idx))
    }

    fun moveTextNoteToPage(fromPage: Int, toPage: Int, movedItem: TextNoteItem) {
        if (fromPage == toPage) return
        val list = textNotesByPage[fromPage].orEmpty()
        val idx = list.indexOfFirst { it.id == movedItem.id }
        if (idx < 0) return
        val oldItem = list[idx]
        val nextFrom = list.toMutableList().apply { removeAt(idx) }
        if (nextFrom.isEmpty()) textNotesByPage.remove(fromPage) else textNotesByPage[fromPage] = nextFrom
        textNotesByPage[toPage] = textNotesByPage[toPage].orEmpty() + movedItem
        pushUndo(AnnotationAction.MoveText(fromPage, toPage, oldItem, movedItem, idx))
    }

    // --- Fotoğraf Notları ---
    fun addImageNote(pageIndex: Int, item: ImageNoteItem) {
        imageNotesByPage[pageIndex] = imageNotesByPage[pageIndex].orEmpty() + item
        pushUndo(AnnotationAction.AddImage(pageIndex, item))
    }

    fun updateImageNote(pageIndex: Int, updated: ImageNoteItem) {
        val list = imageNotesByPage[pageIndex].orEmpty()
        val idx = list.indexOfFirst { it.id == updated.id }
        if (idx < 0 || list[idx] == updated) return
        val old = list[idx]
        imageNotesByPage[pageIndex] = list.toMutableList().apply { this[idx] = updated }
        pushUndo(AnnotationAction.UpdateImage(pageIndex, old, updated))
    }

    fun removeImageNote(pageIndex: Int, id: Long) {
        val list = imageNotesByPage[pageIndex].orEmpty()
        val idx = list.indexOfFirst { it.id == id }
        if (idx < 0) return
        val removed = list[idx]
        val next = list.toMutableList().apply { removeAt(idx) }
        if (next.isEmpty()) imageNotesByPage.remove(pageIndex) else imageNotesByPage[pageIndex] = next
        pushUndo(AnnotationAction.RemoveImage(pageIndex, removed, idx))
    }

    fun moveImageNoteToPage(fromPage: Int, toPage: Int, movedItem: ImageNoteItem) {
        if (fromPage == toPage) return
        val list = imageNotesByPage[fromPage].orEmpty()
        val idx = list.indexOfFirst { it.id == movedItem.id }
        if (idx < 0) return
        val oldItem = list[idx]
        val nextFrom = list.toMutableList().apply { removeAt(idx) }
        if (nextFrom.isEmpty()) imageNotesByPage.remove(fromPage) else imageNotesByPage[fromPage] = nextFrom
        imageNotesByPage[toPage] = imageNotesByPage[toPage].orEmpty() + movedItem
        pushUndo(AnnotationAction.MoveImage(fromPage, toPage, oldItem, movedItem, idx))
    }

    // --- Çalışma Bandı ---
    fun addStudyTape(pageIndex: Int, item: StudyTapeItem) {
        studyTapesByPage[pageIndex] = studyTapesByPage[pageIndex].orEmpty() + item
        pushUndo(AnnotationAction.AddTape(pageIndex, item))
    }

    fun updateStudyTape(pageIndex: Int, updated: StudyTapeItem) {
        val list = studyTapesByPage[pageIndex].orEmpty()
        val idx = list.indexOfFirst { it.id == updated.id }
        if (idx < 0 || list[idx] == updated) return
        val old = list[idx]
        studyTapesByPage[pageIndex] = list.toMutableList().apply { this[idx] = updated }
        pushUndo(AnnotationAction.UpdateTape(pageIndex, old, updated))
    }

    fun updateStudyTapeOpacity(pageIndex: Int, id: Long, opacity: Float) {
        val clamped = opacity.coerceIn(0.35f, 1f)
        val list = studyTapesByPage[pageIndex].orEmpty()
        val idx = list.indexOfFirst { it.id == id }
        if (idx < 0) return
        val old = list[idx]
        if (abs(old.opacity - clamped) < 0.002f) return
        studyTapesByPage[pageIndex] = list.toMutableList().apply { this[idx] = old.copy(opacity = clamped) }

        val last = undoStack.lastOrNull()
        if (last is AnnotationAction.SetTapeOpacity && last.pageIndex == pageIndex && last.id == id) {
            undoStack[undoStack.lastIndex] = last.copy(newOpacity = clamped)
        } else {
            undoStack.add(AnnotationAction.SetTapeOpacity(pageIndex, id, old.opacity, clamped))
            if (undoStack.size > 150) undoStack.removeAt(0)
        }
        redoStack.clear()
        persistDebounced()
    }

    fun updateAllStudyTapesOpacity(opacity: Float) {
        val clamped = opacity.coerceIn(0.35f, 1f)
        val oldMap = HashMap<Long, Float>()
        var changed = false
        for (pIdx in studyTapesByPage.keys.toList()) {
            val list = studyTapesByPage[pIdx].orEmpty()
            if (list.isEmpty()) continue
            var pageChanged = false
            val updatedList = list.map { tape ->
                oldMap[tape.id] = tape.opacity
                if (abs(tape.opacity - clamped) >= 0.002f) {
                    pageChanged = true
                    changed = true
                    tape.copy(opacity = clamped)
                } else tape
            }
            if (pageChanged) studyTapesByPage[pIdx] = updatedList
        }
        if (!changed) return

        val last = undoStack.lastOrNull()
        if (last is AnnotationAction.SetAllTapesOpacity) {
            undoStack[undoStack.lastIndex] = last.copy(newOpacity = clamped)
        } else {
            undoStack.add(AnnotationAction.SetAllTapesOpacity(oldMap, clamped))
            if (undoStack.size > 150) undoStack.removeAt(0)
        }
        redoStack.clear()
        persistDebounced()
    }

    fun removeStudyTape(pageIndex: Int, id: Long) {
        val list = studyTapesByPage[pageIndex].orEmpty()
        val idx = list.indexOfFirst { it.id == id }
        if (idx < 0) return
        val removed = list[idx]
        val next = list.toMutableList().apply { removeAt(idx) }
        if (next.isEmpty()) studyTapesByPage.remove(pageIndex) else studyTapesByPage[pageIndex] = next
        pushUndo(AnnotationAction.RemoveTape(pageIndex, removed, idx))
    }

    fun moveStudyTapeToPage(fromPage: Int, toPage: Int, movedItem: StudyTapeItem) {
        if (fromPage == toPage) return
        val list = studyTapesByPage[fromPage].orEmpty()
        val idx = list.indexOfFirst { it.id == movedItem.id }
        if (idx < 0) return
        val oldItem = list[idx]
        val nextFrom = list.toMutableList().apply { removeAt(idx) }
        if (nextFrom.isEmpty()) studyTapesByPage.remove(fromPage) else studyTapesByPage[fromPage] = nextFrom
        studyTapesByPage[toPage] = studyTapesByPage[toPage].orEmpty() + movedItem
        pushUndo(AnnotationAction.MoveTape(fromPage, toPage, oldItem, movedItem, idx))
    }

    fun clearPage(pageIndex: Int) {
        val oldS = strokesByPage[pageIndex].orEmpty()
        val oldT = textNotesByPage[pageIndex].orEmpty()
        val oldI = imageNotesByPage[pageIndex].orEmpty()
        val oldTp = studyTapesByPage[pageIndex].orEmpty()
        if (oldS.isEmpty() && oldT.isEmpty() && oldI.isEmpty() && oldTp.isEmpty()) return

        strokesByPage.remove(pageIndex)
        textNotesByPage.remove(pageIndex)
        imageNotesByPage.remove(pageIndex)
        studyTapesByPage.remove(pageIndex)
        pushUndo(AnnotationAction.ClearPage(pageIndex, oldS, oldT, oldI, oldTp))
    }

    fun mergeImportedAnnotations(imported: DocumentAnnotations) {
        val addedStrokes = imported.strokesByPage.filterValues { it.isNotEmpty() }
        val addedTexts = imported.textNotesByPage.filterValues { it.isNotEmpty() }
        val addedImages = imported.imageNotesByPage.filterValues { it.isNotEmpty() }
        if (addedStrokes.isEmpty() && addedTexts.isEmpty() && addedImages.isEmpty()) return

        addedStrokes.forEach { (pIdx, list) ->
            strokesByPage[pIdx] = strokesByPage[pIdx].orEmpty() + list
        }
        addedTexts.forEach { (pIdx, list) ->
            textNotesByPage[pIdx] = textNotesByPage[pIdx].orEmpty() + list
        }
        addedImages.forEach { (pIdx, list) ->
            imageNotesByPage[pIdx] = imageNotesByPage[pIdx].orEmpty() + list
        }
        pushUndo(
            AnnotationAction.BatchImport(
                addedStrokesByPage = addedStrokes,
                addedTextsByPage = addedTexts,
                addedImagesByPage = addedImages
            )
        )
    }

    fun undo() {
        if (undoStack.isEmpty()) return
        val action = undoStack.removeAt(undoStack.lastIndex)
        when (action) {
            is AnnotationAction.AddStroke -> {
                val filtered = strokesByPage[action.pageIndex].orEmpty().filterNot { it.id == action.stroke.id }
                if (filtered.isEmpty()) strokesByPage.remove(action.pageIndex) else strokesByPage[action.pageIndex] = filtered
            }
            is AnnotationAction.ReplaceStrokes -> {
                if (action.oldStrokes.isEmpty()) strokesByPage.remove(action.pageIndex)
                else strokesByPage[action.pageIndex] = action.oldStrokes
            }
            is AnnotationAction.AddText -> {
                val filtered = textNotesByPage[action.pageIndex].orEmpty().filterNot { it.id == action.item.id }
                if (filtered.isEmpty()) textNotesByPage.remove(action.pageIndex) else textNotesByPage[action.pageIndex] = filtered
            }
            is AnnotationAction.UpdateText -> {
                val cur = textNotesByPage[action.pageIndex].orEmpty().toMutableList()
                val idx = cur.indexOfFirst { it.id == action.newItem.id }
                if (idx >= 0) cur[idx] = action.oldItem
                textNotesByPage[action.pageIndex] = cur
            }
            is AnnotationAction.RemoveText -> {
                val cur = textNotesByPage[action.pageIndex].orEmpty().toMutableList()
                cur.add(action.originalIndex.coerceIn(0, cur.size), action.item)
                textNotesByPage[action.pageIndex] = cur
            }
            is AnnotationAction.MoveText -> {
                val toList = textNotesByPage[action.toPage].orEmpty().filterNot { it.id == action.newItem.id }
                if (toList.isEmpty()) textNotesByPage.remove(action.toPage) else textNotesByPage[action.toPage] = toList
                val fromList = textNotesByPage[action.fromPage].orEmpty().toMutableList()
                fromList.add(action.originalIndex.coerceIn(0, fromList.size), action.oldItem)
                textNotesByPage[action.fromPage] = fromList
            }
            is AnnotationAction.AddImage -> {
                val filtered = imageNotesByPage[action.pageIndex].orEmpty().filterNot { it.id == action.item.id }
                if (filtered.isEmpty()) imageNotesByPage.remove(action.pageIndex) else imageNotesByPage[action.pageIndex] = filtered
            }
            is AnnotationAction.UpdateImage -> {
                val cur = imageNotesByPage[action.pageIndex].orEmpty().toMutableList()
                val idx = cur.indexOfFirst { it.id == action.newItem.id }
                if (idx >= 0) cur[idx] = action.oldItem
                imageNotesByPage[action.pageIndex] = cur
            }
            is AnnotationAction.RemoveImage -> {
                val cur = imageNotesByPage[action.pageIndex].orEmpty().toMutableList()
                cur.add(action.originalIndex.coerceIn(0, cur.size), action.item)
                imageNotesByPage[action.pageIndex] = cur
            }
            is AnnotationAction.MoveImage -> {
                val toList = imageNotesByPage[action.toPage].orEmpty().filterNot { it.id == action.newItem.id }
                if (toList.isEmpty()) imageNotesByPage.remove(action.toPage) else imageNotesByPage[action.toPage] = toList
                val fromList = imageNotesByPage[action.fromPage].orEmpty().toMutableList()
                fromList.add(action.originalIndex.coerceIn(0, fromList.size), action.oldItem)
                imageNotesByPage[action.fromPage] = fromList
            }
            is AnnotationAction.AddTape -> {
                val filtered = studyTapesByPage[action.pageIndex].orEmpty().filterNot { it.id == action.item.id }
                if (filtered.isEmpty()) studyTapesByPage.remove(action.pageIndex) else studyTapesByPage[action.pageIndex] = filtered
            }
            is AnnotationAction.UpdateTape -> {
                val cur = studyTapesByPage[action.pageIndex].orEmpty().toMutableList()
                val idx = cur.indexOfFirst { it.id == action.newItem.id }
                if (idx >= 0) cur[idx] = action.oldItem
                studyTapesByPage[action.pageIndex] = cur
            }
            is AnnotationAction.SetTapeOpacity -> {
                val cur = studyTapesByPage[action.pageIndex].orEmpty().toMutableList()
                val idx = cur.indexOfFirst { it.id == action.id }
                if (idx >= 0) cur[idx] = cur[idx].copy(opacity = action.oldOpacity)
                studyTapesByPage[action.pageIndex] = cur
            }
            is AnnotationAction.SetAllTapesOpacity -> {
                for (pIdx in studyTapesByPage.keys.toList()) {
                    val list = studyTapesByPage[pIdx].orEmpty()
                    if (list.isNotEmpty()) {
                        studyTapesByPage[pIdx] = list.map { tape ->
                            action.oldOpacities[tape.id]?.let { tape.copy(opacity = it) } ?: tape
                        }
                    }
                }
            }
            is AnnotationAction.RemoveTape -> {
                val cur = studyTapesByPage[action.pageIndex].orEmpty().toMutableList()
                cur.add(action.originalIndex.coerceIn(0, cur.size), action.item)
                studyTapesByPage[action.pageIndex] = cur
            }
            is AnnotationAction.MoveTape -> {
                val toList = studyTapesByPage[action.toPage].orEmpty().filterNot { it.id == action.newItem.id }
                if (toList.isEmpty()) studyTapesByPage.remove(action.toPage) else studyTapesByPage[action.toPage] = toList
                val fromList = studyTapesByPage[action.fromPage].orEmpty().toMutableList()
                fromList.add(action.originalIndex.coerceIn(0, fromList.size), action.oldItem)
                studyTapesByPage[action.fromPage] = fromList
            }
            is AnnotationAction.ClearPage -> {
                if (action.oldStrokes.isNotEmpty()) strokesByPage[action.pageIndex] = action.oldStrokes
                if (action.oldTexts.isNotEmpty()) textNotesByPage[action.pageIndex] = action.oldTexts
                if (action.oldImages.isNotEmpty()) imageNotesByPage[action.pageIndex] = action.oldImages
                if (action.oldTapes.isNotEmpty()) studyTapesByPage[action.pageIndex] = action.oldTapes
            }
            is AnnotationAction.BatchImport -> {
                action.addedStrokesByPage.forEach { (pIdx, added) ->
                    val ids = added.mapTo(HashSet()) { it.id }
                    val rem = strokesByPage[pIdx].orEmpty().filterNot { it.id in ids }
                    if (rem.isEmpty()) strokesByPage.remove(pIdx) else strokesByPage[pIdx] = rem
                }
                action.addedTextsByPage.forEach { (pIdx, added) ->
                    val ids = added.mapTo(HashSet()) { it.id }
                    val rem = textNotesByPage[pIdx].orEmpty().filterNot { it.id in ids }
                    if (rem.isEmpty()) textNotesByPage.remove(pIdx) else textNotesByPage[pIdx] = rem
                }
                action.addedImagesByPage.forEach { (pIdx, added) ->
                    val ids = added.mapTo(HashSet()) { it.id }
                    val rem = imageNotesByPage[pIdx].orEmpty().filterNot { it.id in ids }
                    if (rem.isEmpty()) imageNotesByPage.remove(pIdx) else imageNotesByPage[pIdx] = rem
                }
            }
        }
        redoStack.add(action)
        persistDebounced()
    }

    fun redo() {
        if (redoStack.isEmpty()) return
        val action = redoStack.removeAt(redoStack.lastIndex)
        when (action) {
            is AnnotationAction.AddStroke -> {
                strokesByPage[action.pageIndex] = strokesByPage[action.pageIndex].orEmpty() + action.stroke
            }
            is AnnotationAction.ReplaceStrokes -> {
                if (action.newStrokes.isEmpty()) strokesByPage.remove(action.pageIndex)
                else strokesByPage[action.pageIndex] = action.newStrokes
            }
            is AnnotationAction.AddText -> {
                textNotesByPage[action.pageIndex] = textNotesByPage[action.pageIndex].orEmpty() + action.item
            }
            is AnnotationAction.UpdateText -> {
                val cur = textNotesByPage[action.pageIndex].orEmpty().toMutableList()
                val idx = cur.indexOfFirst { it.id == action.oldItem.id }
                if (idx >= 0) cur[idx] = action.newItem
                textNotesByPage[action.pageIndex] = cur
            }
            is AnnotationAction.RemoveText -> {
                val filtered = textNotesByPage[action.pageIndex].orEmpty().filterNot { it.id == action.item.id }
                if (filtered.isEmpty()) textNotesByPage.remove(action.pageIndex) else textNotesByPage[action.pageIndex] = filtered
            }
            is AnnotationAction.MoveText -> {
                val fromList = textNotesByPage[action.fromPage].orEmpty().filterNot { it.id == action.oldItem.id }
                if (fromList.isEmpty()) textNotesByPage.remove(action.fromPage) else textNotesByPage[action.fromPage] = fromList
                textNotesByPage[action.toPage] = textNotesByPage[action.toPage].orEmpty() + action.newItem
            }
            is AnnotationAction.AddImage -> {
                imageNotesByPage[action.pageIndex] = imageNotesByPage[action.pageIndex].orEmpty() + action.item
            }
            is AnnotationAction.UpdateImage -> {
                val cur = imageNotesByPage[action.pageIndex].orEmpty().toMutableList()
                val idx = cur.indexOfFirst { it.id == action.oldItem.id }
                if (idx >= 0) cur[idx] = action.newItem
                imageNotesByPage[action.pageIndex] = cur
            }
            is AnnotationAction.RemoveImage -> {
                val filtered = imageNotesByPage[action.pageIndex].orEmpty().filterNot { it.id == action.item.id }
                if (filtered.isEmpty()) imageNotesByPage.remove(action.pageIndex) else imageNotesByPage[action.pageIndex] = filtered
            }
            is AnnotationAction.MoveImage -> {
                val fromList = imageNotesByPage[action.fromPage].orEmpty().filterNot { it.id == action.oldItem.id }
                if (fromList.isEmpty()) imageNotesByPage.remove(action.fromPage) else imageNotesByPage[action.fromPage] = fromList
                imageNotesByPage[action.toPage] = imageNotesByPage[action.toPage].orEmpty() + action.newItem
            }
            is AnnotationAction.AddTape -> {
                studyTapesByPage[action.pageIndex] = studyTapesByPage[action.pageIndex].orEmpty() + action.item
            }
            is AnnotationAction.UpdateTape -> {
                val cur = studyTapesByPage[action.pageIndex].orEmpty().toMutableList()
                val idx = cur.indexOfFirst { it.id == action.oldItem.id }
                if (idx >= 0) cur[idx] = action.newItem
                studyTapesByPage[action.pageIndex] = cur
            }
            is AnnotationAction.SetTapeOpacity -> {
                val cur = studyTapesByPage[action.pageIndex].orEmpty().toMutableList()
                val idx = cur.indexOfFirst { it.id == action.id }
                if (idx >= 0) cur[idx] = cur[idx].copy(opacity = action.newOpacity)
                studyTapesByPage[action.pageIndex] = cur
            }
            is AnnotationAction.SetAllTapesOpacity -> {
                for (pIdx in studyTapesByPage.keys.toList()) {
                    val list = studyTapesByPage[pIdx].orEmpty()
                    if (list.isNotEmpty()) {
                        studyTapesByPage[pIdx] = list.map { tape ->
                            if (tape.id in action.oldOpacities) tape.copy(opacity = action.newOpacity) else tape
                        }
                    }
                }
            }
            is AnnotationAction.RemoveTape -> {
                val filtered = studyTapesByPage[action.pageIndex].orEmpty().filterNot { it.id == action.item.id }
                if (filtered.isEmpty()) studyTapesByPage.remove(action.pageIndex) else studyTapesByPage[action.pageIndex] = filtered
            }
            is AnnotationAction.MoveTape -> {
                val fromList = studyTapesByPage[action.fromPage].orEmpty().filterNot { it.id == action.oldItem.id }
                if (fromList.isEmpty()) studyTapesByPage.remove(action.fromPage) else studyTapesByPage[action.fromPage] = fromList
                studyTapesByPage[action.toPage] = studyTapesByPage[action.toPage].orEmpty() + action.newItem
            }
            is AnnotationAction.ClearPage -> {
                strokesByPage.remove(action.pageIndex)
                textNotesByPage.remove(action.pageIndex)
                imageNotesByPage.remove(action.pageIndex)
                studyTapesByPage.remove(action.pageIndex)
            }
            is AnnotationAction.BatchImport -> {
                action.addedStrokesByPage.forEach { (pIdx, added) ->
                    strokesByPage[pIdx] = strokesByPage[pIdx].orEmpty() + added
                }
                action.addedTextsByPage.forEach { (pIdx, added) ->
                    textNotesByPage[pIdx] = textNotesByPage[pIdx].orEmpty() + added
                }
                action.addedImagesByPage.forEach { (pIdx, added) ->
                    imageNotesByPage[pIdx] = imageNotesByPage[pIdx].orEmpty() + added
                }
            }
        }
        undoStack.add(action)
        persistDebounced()
    }
}

@Composable
fun rememberPdfAnnotationState(uriString: String): PdfAnnotationState {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state = remember(uriString) { PdfAnnotationState(context, uriString, scope) }
    LaunchedEffect(uriString) {
        val loaded = AnnotationStore.load(context, uriString)
        state.loadInitial(loaded)
    }
    return state
}

// =========================================================================
// Ortak Silgi Motoru (Çizgi Silgisi + Matematiksel Alan Silgisi)
// =========================================================================

internal fun applyEraserToStrokes(
    strokes: List<InkStroke>,
    normPos: NormPoint,
    pageAspectRatio: Float,
    eraserMode: EraserMode,
    eraserRadiusNorm: Float
): Pair<List<InkStroke>, Boolean> {
    if (strokes.isEmpty()) return strokes to false
    val invAspect = 1f / pageAspectRatio.coerceIn(0.05f, 3.0f)
    val px = normPos.x
    val py = normPos.y * invAspect

    val result = ArrayList<InkStroke>(strokes.size)
    var changed = false

    for (stroke in strokes) {
        val hitR = eraserRadiusNorm + stroke.widthNorm * 0.45f
        if (!isPointNearStroke(px, py, invAspect, stroke, hitR)) {
            result.add(stroke)
            continue
        }
        changed = true
        if (eraserMode == EraserMode.AREA) {
            result.addAll(clipStrokeWithCircle(stroke, px, py, invAspect, eraserRadiusNorm))
        }
    }
    return result to changed
}

private fun clipStrokeWithCircle(
    stroke: InkStroke,
    cx: Float,
    cy: Float,
    invAspect: Float,
    radius: Float
): List<InkStroke> {
    val pts = stroke.points
    if (pts.isEmpty()) return emptyList()
    if (pts.size == 1) {
        val d = hypot(pts[0].x - cx, pts[0].y * invAspect - cy)
        return if (d <= radius) emptyList() else listOf(stroke)
    }

    val runs = ArrayList<List<NormPoint>>()
    var currentRun = ArrayList<NormPoint>()

    fun flushRun() {
        if (currentRun.size >= 2) runs.add(currentRun)
        currentRun = ArrayList()
    }

    fun lerpPt(a: NormPoint, b: NormPoint, t: Float): NormPoint {
        val tc = t.coerceIn(0f, 1f)
        return NormPoint(
            x = a.x + (b.x - a.x) * tc,
            y = a.y + (b.y - a.y) * tc,
            pressure = a.pressure + (b.pressure - a.pressure) * tc
        )
    }

    if (hypot(pts[0].x - cx, pts[0].y * invAspect - cy) > radius) currentRun.add(pts[0])

    val rSq = radius * radius
    for (i in 0 until pts.lastIndex) {
        val a = pts[i]
        val b = pts[i + 1]
        val ax = a.x
        val ay = a.y * invAspect
        val bx = b.x
        val by = b.y * invAspect
        val dx = bx - ax
        val dy = by - ay
        val fx = ax - cx
        val fy = ay - cy

        val aCoeff = dx * dx + dy * dy
        if (aCoeff < 1e-10f) {
            if (hypot(fx, fy) > radius) {
                if (currentRun.isEmpty()) currentRun.add(a)
            } else flushRun()
            continue
        }

        val bCoeff = 2f * (fx * dx + fy * dy)
        val cCoeff = fx * fx + fy * fy - rSq
        val disc = bCoeff * bCoeff - 4f * aCoeff * cCoeff

        if (disc <= 0f) {
            if (currentRun.isEmpty()) currentRun.add(a)
            currentRun.add(b)
            continue
        }

        val sqrtDisc = sqrt(disc)
        val t1 = (-bCoeff - sqrtDisc) / (2f * aCoeff)
        val t2 = (-bCoeff + sqrtDisc) / (2f * aCoeff)

        when {
            t2 <= 0f || t1 >= 1f -> {
                if (currentRun.isEmpty()) currentRun.add(a)
                currentRun.add(b)
            }
            t1 <= 0f && t2 >= 1f -> flushRun()
            t1 > 0f && t1 < 1f && t2 >= 1f -> {
                if (currentRun.isEmpty()) currentRun.add(a)
                currentRun.add(lerpPt(a, b, t1))
                flushRun()
            }
            t1 <= 0f && t2 > 0f && t2 < 1f -> {
                flushRun()
                currentRun.add(lerpPt(a, b, t2))
                currentRun.add(b)
            }
            else -> {
                if (currentRun.isEmpty()) currentRun.add(a)
                currentRun.add(lerpPt(a, b, t1))
                flushRun()
                currentRun.add(lerpPt(a, b, t2))
                currentRun.add(b)
            }
        }
    }
    flushRun()
    return runs.map { runPts -> stroke.copy(id = nextUniqueId(), points = runPts) }
}

private fun isPointNearStroke(px: Float, py: Float, invAspect: Float, stroke: InkStroke, threshold: Float): Boolean {
    val pts = stroke.points
    if (pts.isEmpty()) return false
    if (pts.size == 1) return hypot(px - pts[0].x, py - pts[0].y * invAspect) <= threshold
    for (i in 0 until pts.lastIndex) {
        if (pointToSegmentDist(px, py, pts[i].x, pts[i].y * invAspect, pts[i + 1].x, pts[i + 1].y * invAspect) <= threshold) {
            return true
        }
    }
    return false
}

private fun pointToSegmentDist(px: Float, py: Float, x1: Float, y1: Float, x2: Float, y2: Float): Float {
    val dx = x2 - x1
    val dy = y2 - y1
    val lenSq = dx * dx + dy * dy
    if (lenSq < 1e-9f) return hypot(px - x1, py - y1)
    val t = (((px - x1) * dx + (py - y1) * dy) / lenSq).coerceIn(0f, 1f)
    return hypot(px - (x1 + t * dx), py - (y1 + t * dy))
}

private data class StrokePathCacheKey(
    val strokeId: Long,
    val pointCount: Int,
    val widthBits: Int,
    val heightBits: Int,
    val widthQuantized: Int,
    val isCalligraphy: Boolean
)

private object StrokePathCache {
    private val cache = LruCache<StrokePathCacheKey, Path>(768)

    fun getSmoothPath(stroke: InkStroke, widthPx: Float, heightPx: Float, allowCache: Boolean): Path {
        if (!allowCache) return buildSmoothStrokePath(stroke.points, widthPx, heightPx)
        val key = StrokePathCacheKey(
            strokeId = stroke.id,
            pointCount = stroke.points.size,
            widthBits = widthPx.toBits(),
            heightBits = heightPx.toBits(),
            widthQuantized = 0,
            isCalligraphy = false
        )
        return cache.get(key) ?: buildSmoothStrokePath(stroke.points, widthPx, heightPx).also {
            cache.put(key, it)
        }
    }

    fun getCalligraphyPath(
        stroke: InkStroke,
        widthPx: Float,
        heightPx: Float,
        baseWidthPx: Float,
        allowCache: Boolean
    ): Path {
        if (!allowCache) return buildCalligraphyStrokePath(stroke.points, widthPx, heightPx, baseWidthPx)
        val key = StrokePathCacheKey(
            strokeId = stroke.id,
            pointCount = stroke.points.size,
            widthBits = widthPx.toBits(),
            heightBits = heightPx.toBits(),
            widthQuantized = (baseWidthPx * 20f).roundToInt(),
            isCalligraphy = true
        )
        return cache.get(key) ?: buildCalligraphyStrokePath(stroke.points, widthPx, heightPx, baseWidthPx).also {
            cache.put(key, it)
        }
    }
}

private fun buildSmoothStrokePath(points: List<NormPoint>, widthPx: Float, heightPx: Float): Path {
    val path = Path()
    if (points.isEmpty()) return path
    val x0 = points[0].x * widthPx
    val y0 = points[0].y * heightPx
    if (points.size == 1) {
        path.moveTo(x0, y0)
        path.lineTo(x0 + 0.05f, y0 + 0.05f)
        return path
    }
    if (points.size == 2) {
        path.moveTo(x0, y0)
        path.lineTo(points[1].x * widthPx, points[1].y * heightPx)
        return path
    }
    path.moveTo(x0, y0)
    val x1 = points[1].x * widthPx
    val y1 = points[1].y * heightPx
    path.lineTo((x0 + x1) * 0.5f, (y0 + y1) * 0.5f)
    for (i in 1 until points.size - 1) {
        val cx = points[i].x * widthPx
        val cy = points[i].y * heightPx
        val nx = points[i + 1].x * widthPx
        val ny = points[i + 1].y * heightPx
        path.quadraticTo(cx, cy, (cx + nx) * 0.5f, (cy + ny) * 0.5f)
    }
    val last = points.last()
    path.lineTo(last.x * widthPx, last.y * heightPx)
    return path
}

internal fun buildSnappedLinePoints(
    start: NormPoint,
    end: NormPoint,
    aspect: Float,
    xBounds: ClosedFloatingPointRange<Float> = 0f..1f,
    yBounds: ClosedFloatingPointRange<Float> = 0f..1f
): List<NormPoint> {
    val sx = start.x * aspect
    val sy = start.y
    var ex = end.x * aspect
    var ey = end.y

    val angleDeg = abs(atan2((ey - sy).toDouble(), (ex - sx).toDouble()) * 180.0 / PI)
    if (angleDeg <= 5.0 || angleDeg >= 175.0) ey = sy
    else if (abs(angleDeg - 90.0) <= 5.0) ex = sx

    val len = hypot(ex - sx, ey - sy)
    val count = max(2, (len / 0.02f).roundToInt()).coerceAtMost(48)
    return List(count + 1) { i ->
        val t = i.toFloat() / count.toFloat()
        NormPoint(
            x = ((sx + (ex - sx) * t) / aspect).coerceIn(xBounds.start, xBounds.endInclusive),
            y = (sy + (ey - sy) * t).coerceIn(yBounds.start, yBounds.endInclusive),
            pressure = 0.55f
        )
    }
}

private fun buildCalligraphyStrokePath(
    points: List<NormPoint>,
    w: Float,
    h: Float,
    baseWidthPx: Float
): Path {
    val path = Path().apply { fillType = PathFillType.NonZero }
    if (points.isEmpty()) return path

    val x0 = points[0].x * w
    val y0 = points[0].y * h
    if (points.size == 1) {
        val r = max(0.45f, baseWidthPx * 0.6f)
        path.addOval(Rect(x0 - r, y0 - r, x0 + r, y0 + r))
        return path
    }

    // Yumuşak eğri noktaları (orta-nokta quadratic alt-örnekleme)
    val subSteps = if (points.size <= 300) 2 else 1
    val smoothX = FloatArray(points.size * subSteps + 2)
    val smoothY = FloatArray(points.size * subSteps + 2)
    val smoothP = FloatArray(points.size * subSteps + 2)
    var smoothCount = 0

    fun pushSample(sx: Float, sy: Float, sp: Float) {
        if (smoothCount < smoothX.size) {
            smoothX[smoothCount] = sx
            smoothY[smoothCount] = sy
            smoothP[smoothCount] = sp
            smoothCount++
        }
    }

    pushSample(x0, y0, points[0].pressure)
    if (points.size == 2) {
        pushSample(points[1].x * w, points[1].y * h, points[1].pressure)
    } else {
        var prevMx = (x0 + points[1].x * w) * 0.5f
        var prevMy = (y0 + points[1].y * h) * 0.5f
        var prevMp = (points[0].pressure + points[1].pressure) * 0.5f
        pushSample(prevMx, prevMy, prevMp)

        for (i in 1 until points.size - 1) {
            val cx = points[i].x * w
            val cy = points[i].y * h
            val cp = points[i].pressure
            val nx = points[i + 1].x * w
            val ny = points[i + 1].y * h
            val np = points[i + 1].pressure
            val mx = (cx + nx) * 0.5f
            val my = (cy + ny) * 0.5f
            val mp = (cp + np) * 0.5f

            for (step in 1..subSteps) {
                val t = step.toFloat() / subSteps.toFloat()
                val inv = 1f - t
                val qx = inv * inv * prevMx + 2f * inv * t * cx + t * t * mx
                val qy = inv * inv * prevMy + 2f * inv * t * cy + t * t * my
                val qp = prevMp + (mp - prevMp) * t
                pushSample(qx, qy, qp)
            }
            prevMx = mx
            prevMy = my
            prevMp = mp
        }
        val last = points.last()
        pushSample(last.x * w, last.y * h, last.pressure)
    }

    val nibAngleRad = -38.0 * PI / 180.0
    val minRadius = max(0.25f, baseWidthPx * 0.22f)
    var prevRadius = max(minRadius, baseWidthPx * 0.42f)
    path.addOval(Rect(smoothX[0] - prevRadius, smoothY[0] - prevRadius, smoothX[0] + prevRadius, smoothY[0] + prevRadius))

    for (i in 0 until smoothCount - 1) {
        val x1 = smoothX[i]
        val y1 = smoothY[i]
        val x2 = smoothX[i + 1]
        val y2 = smoothY[i + 1]
        val dx = x2 - x1
        val dy = y2 - y1
        val segLen = hypot(dx, dy)
        if (segLen < 0.05f) continue

        val segAngle = atan2(dy.toDouble(), dx.toDouble())
        val angleFactor = 0.24f + 1.06f * abs(sin(segAngle - nibAngleRad)).toFloat()
        val avgPressure = ((smoothP[i] + smoothP[i + 1]) * 0.5f).coerceIn(0.05f, 1f)
        val pressureFactor = 0.48f + 1.12f * avgPressure.pow(0.85f)
        val targetRadius = max(minRadius, (baseWidthPx * 0.56f) * angleFactor * pressureFactor)

        val r1 = prevRadius
        val r2 = prevRadius * 0.35f + targetRadius * 0.65f
        prevRadius = r2

        val nx = -dy / segLen
        val ny = dx / segLen

        path.moveTo(x1 + nx * r1, y1 + ny * r1)
        path.lineTo(x2 + nx * r2, y2 + ny * r2)
        path.lineTo(x2 - nx * r2, y2 - ny * r2)
        path.lineTo(x1 - nx * r1, y1 - ny * r1)
        path.close()
        path.addOval(Rect(x2 - r2, y2 - r2, x2 + r2, y2 + r2))
    }
    return path
}

internal fun DrawScope.drawInkStroke(
    stroke: InkStroke,
    w: Float,
    h: Float,
    isDarkPage: Boolean,
    zoomScale: Float = 1f,
    usePathCache: Boolean = true
) {
    val safeScale = zoomScale.coerceAtLeast(0.5f)
    val minStrokeLocal = (0.9f / safeScale).coerceIn(0.15f, 1.8f)
    val strokePx = max(minStrokeLocal, stroke.widthNorm * w)
    val baseColor = Color(stroke.colorArgb)

    if (stroke.tool == StrokeToolType.HIGHLIGHTER) {
        val path = StrokePathCache.getSmoothPath(stroke, w, h, usePathCache)
        if (isDarkPage) {
            val darkHlColor = Color(
                red = (baseColor.red * 0.52f).coerceIn(0f, 0.52f),
                green = (baseColor.green * 0.52f).coerceIn(0f, 0.52f),
                blue = (baseColor.blue * 0.52f).coerceIn(0f, 0.52f),
                alpha = 1f
            )
            drawPath(
                path = path,
                color = darkHlColor,
                style = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round),
                blendMode = BlendMode.Lighten
            )
        } else {
            val lightHlColor = Color(
                red = (baseColor.red * 0.62f + 0.38f).coerceIn(0f, 1f),
                green = (baseColor.green * 0.62f + 0.38f).coerceIn(0f, 1f),
                blue = (baseColor.blue * 0.62f + 0.38f).coerceIn(0f, 1f),
                alpha = 1f
            )
            drawPath(
                path = path,
                color = lightHlColor,
                style = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round),
                blendMode = BlendMode.Darken
            )
        }
        return
    }

    when (stroke.penStyle) {
        PenStyle.BALLPOINT -> {
            drawPath(
                path = StrokePathCache.getSmoothPath(stroke, w, h, usePathCache),
                color = baseColor,
                style = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round),
                blendMode = BlendMode.SrcOver
            )
        }
        PenStyle.DASHED -> {
            val dashOn = max(strokePx * 3.2f, 10f)
            val dashOff = max(strokePx * 2.2f, 7f)
            drawPath(
                path = StrokePathCache.getSmoothPath(stroke, w, h, usePathCache),
                color = baseColor,
                style = Stroke(
                    width = strokePx,
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(dashOn, dashOff), 0f)
                ),
                blendMode = BlendMode.SrcOver
            )
        }
        PenStyle.PENCIL -> {
            val path = StrokePathCache.getSmoothPath(stroke, w, h, usePathCache)
            drawPath(path, baseColor.copy(alpha = 0.24f), style = Stroke(strokePx * 1.45f, cap = StrokeCap.Round, join = StrokeJoin.Round))
            drawPath(path, baseColor.copy(alpha = 0.72f), style = Stroke(strokePx * 0.88f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        PenStyle.FOUNTAIN -> {
            val path = StrokePathCache.getCalligraphyPath(stroke, w, h, strokePx, usePathCache)
            drawPath(path = path, color = baseColor, blendMode = BlendMode.SrcOver)
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun PageAnnotationCanvas(
    pageIndex: Int,
    strokes: List<InkStroke>,
    isDarkPage: Boolean,
    activeTool: DrawingTool,
    penStyle: PenStyle,
    shapeSnapEnabled: Boolean,
    eraserMode: EraserMode,
    eraserRadiusNorm: Float,
    stylusOnly: Boolean,
    penColorArgb: Int,
    highlighterColorArgb: Int,
    penWidthNorm: Float,
    highlighterWidthNorm: Float,
    onStrokeFinished: (pageIndex: Int, stroke: InkStroke) -> Unit,
    onEraseAt: (pageIndex: Int, normPos: NormPoint, pageAspectRatio: Float, sessionId: Long) -> Unit,
    zoomScale: Float = 1f,
    pageMargin: PageMarginConfig = PageMarginConfig.NONE,
    modifier: Modifier = Modifier
) {
    var activeStroke by remember(pageIndex) { mutableStateOf<InkStroke?>(null) }
    var eraserCursor by remember(pageIndex) { mutableStateOf<Offset?>(null) }

    val coroutineScope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current

    val currentTool by rememberUpdatedState(activeTool)
    val currentPenStyle by rememberUpdatedState(penStyle)
    val currentShapeSnap by rememberUpdatedState(shapeSnapEnabled)
    val currentEraserMode by rememberUpdatedState(eraserMode)
    val currentEraserRadius by rememberUpdatedState(eraserRadiusNorm)
    val currentStylusOnly by rememberUpdatedState(stylusOnly)
    val currentPenColor by rememberUpdatedState(penColorArgb)
    val currentHighlighterColor by rememberUpdatedState(highlighterColorArgb)
    val currentPenWidth by rememberUpdatedState(penWidthNorm)
    val currentHighlighterWidth by rememberUpdatedState(highlighterWidthNorm)
    val currentOnStrokeFinished by rememberUpdatedState(onStrokeFinished)
    val currentOnEraseAt by rememberUpdatedState(onEraseAt)
    val currentZoomScale by rememberUpdatedState(zoomScale)
    val currentPageMargin by rememberUpdatedState(pageMargin)

    val pointerModifier = if (activeTool.isInkTool) {
        Modifier.pointerInput(pageIndex) {
            awaitEachGesture {
                val firstDown = awaitFirstDown(requireUnconsumed = false)
                if (firstDown.isConsumed) return@awaitEachGesture

                val isStylus = firstDown.type == PointerType.Stylus ||
                        firstDown.type == PointerType.Eraser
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
                } else {
                    currentTool
                }
                if (!toolNow.isInkTool) return@awaitEachGesture

                val w = size.width.toFloat().coerceAtLeast(1f)
                val h = size.height.toFloat().coerceAtLeast(1f)
                val marginNow = currentPageMargin.sanitized
                val metrics = PageMarginTransform.canvasMetrics(w, h, marginNow)
                val aspect = metrics.pdfAspect
                val xBounds = marginNow.xPdfRange
                val yBounds = marginNow.yPdfRange

                fun toNorm(pos: Offset, rawPressure: Float): NormPoint {
                    val (nx, ny) = PageMarginTransform.expandedPxToPdfNorm(
                        xPx = pos.x,
                        yPx = pos.y,
                        metrics = metrics,
                        margin = marginNow,
                        clampToExpandedCanvas = true
                    )
                    return NormPoint(
                        x = nx,
                        y = ny,
                        pressure = if (rawPressure > 0.01f) rawPressure.coerceIn(0.05f, 1f) else 0.5f
                    )
                }

                if (toolNow == DrawingTool.ERASER) {
                    val eraseSession = nextUniqueId()
                    firstDown.consume()
                    eraserCursor = firstDown.position
                    currentOnEraseAt(pageIndex, toNorm(firstDown.position, 0.5f), aspect, eraseSession)

                    do {
                        val event = awaitPointerEvent()
                        val touchCount = event.changes.count { it.pressed && it.type == PointerType.Touch }
                        if (!isStylus && touchCount >= 2) break

                        val ch = event.changes.firstOrNull { it.id == firstDown.id }
                        if (ch != null) {
                            if (ch.isConsumed) break
                            if (ch.pressed) {
                                eraserCursor = ch.position
                                ch.historical.forEach { hist ->
                                    currentOnEraseAt(pageIndex, toNorm(hist.position, 0.5f), aspect, eraseSession)
                                }
                                currentOnEraseAt(pageIndex, toNorm(ch.position, 0.5f), aspect, eraseSession)
                                ch.consume()
                            } else {
                                ch.consume()
                            }
                        }
                    } while (event.changes.any { it.id == firstDown.id && it.pressed })

                    eraserCursor = null
                } else {
                    val strokeType = if (toolNow == DrawingTool.HIGHLIGHTER) StrokeToolType.HIGHLIGHTER else StrokeToolType.PEN
                    val activePenStyle = if (strokeType == StrokeToolType.PEN) currentPenStyle else PenStyle.BALLPOINT
                    val colorArgb = if (strokeType == StrokeToolType.HIGHLIGHTER) currentHighlighterColor else currentPenColor
                    val widthNorm = if (strokeType == StrokeToolType.HIGHLIGHTER) currentHighlighterWidth else currentPenWidth

                    firstDown.consume()
                    val strokeId = nextUniqueId()
                    val pts = ArrayList<NormPoint>(64)
                    val startNorm = toNorm(firstDown.position, firstDown.pressure)
                    pts.add(startNorm)
                    var lastRaw = firstDown.position
                    var holdAnchor = firstDown.position
                    var cancelled = false
                    var switchedToEraser = false
                    var lateEraseSession = 0L
                    var snappedShapeType: RecognizedShapeType? = null
                    var holdJob: Job? = null

                    fun scheduleShapeSnap() {
                        holdJob?.cancel()
                        if (!currentShapeSnap || snappedShapeType != null) return
                        holdJob = coroutineScope.launch {
                            delay(500L)
                            if (snappedShapeType != null || pts.size < 4) return@launch
                            val recognized = ShapeRecognizer.recognize(
                                rawPoints = pts.toList(),
                                pageAspectRatio = aspect,
                                allowClosedShapes = strokeType == StrokeToolType.PEN,
                                xBounds = xBounds,
                                yBounds = yBounds
                            )
                            if (recognized != null) {
                                snappedShapeType = recognized.type
                                activeStroke = InkStroke(strokeId, strokeType, activePenStyle, colorArgb, widthNorm, recognized.points)
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            }
                        }
                    }

                    activeStroke = InkStroke(strokeId, strokeType, activePenStyle, colorArgb, widthNorm, pts.toList())

                    try {
                        do {
                            val event = awaitPointerEvent()
                            val touchCount = event.changes.count { it.pressed && it.type == PointerType.Touch }
                            if (!isStylus && touchCount >= 2) {
                                cancelled = true
                                break
                            }

                            val ch = event.changes.firstOrNull { it.id == firstDown.id }
                            if (ch != null) {
                                if (ch.isConsumed) {
                                    cancelled = true
                                    break
                                }

                                val lateButtonPress = !switchedToEraser && pts.size <= 5 && (
                                        (isStylus && (
                                                StylusHardwareState.isSideButtonPressed ||
                                                        event.buttons.isSecondaryPressed ||
                                                        event.buttons.isTertiaryPressed
                                                )) ||
                                                (isMouse && (
                                                        StylusHardwareState.isMouseSecondaryPressed ||
                                                                event.buttons.isSecondaryPressed
                                                        ))
                                        )
                                if (lateButtonPress) {
                                    switchedToEraser = true
                                    lateEraseSession = nextUniqueId()
                                    cancelled = true
                                    holdJob?.cancel()
                                    activeStroke = null
                                }

                                if (ch.pressed) {
                                    if (switchedToEraser) {
                                        eraserCursor = ch.position
                                        ch.historical.forEach { hist ->
                                            currentOnEraseAt(pageIndex, toNorm(hist.position, 0.5f), aspect, lateEraseSession)
                                        }
                                        currentOnEraseAt(pageIndex, toNorm(ch.position, 0.5f), aspect, lateEraseSession)
                                        ch.consume()
                                        continue
                                    }

                                    val snappedNow = snappedShapeType
                                    if (snappedNow == RecognizedShapeType.LINE) {
                                        val liveEnd = toNorm(ch.position, ch.pressure)
                                        activeStroke = InkStroke(
                                            strokeId, strokeType, activePenStyle, colorArgb, widthNorm,
                                            buildSnappedLinePoints(startNorm, liveEnd, aspect, xBounds, yBounds)
                                        )
                                    } else if (snappedNow == null) {
                                        val minPointDist = (1.6f / currentZoomScale.coerceAtLeast(1f)).coerceAtLeast(0.28f)
                                        var added = false
                                        ch.historical.forEach { hist ->
                                            if ((hist.position - lastRaw).getDistance() >= minPointDist) {
                                                pts.add(toNorm(hist.position, ch.pressure))
                                                lastRaw = hist.position
                                                added = true
                                            }
                                        }
                                        if ((ch.position - lastRaw).getDistance() >= minPointDist) {
                                            pts.add(toNorm(ch.position, ch.pressure))
                                            lastRaw = ch.position
                                            added = true
                                        }
                                        if (added) {
                                            activeStroke = InkStroke(strokeId, strokeType, activePenStyle, colorArgb, widthNorm, pts.toList())
                                        }
                                        val holdSlop = (4.5f / currentZoomScale.coerceAtLeast(0.55f)).coerceIn(0.6f, 9f)
                                        if ((ch.position - holdAnchor).getDistance() >= holdSlop) {
                                            holdAnchor = ch.position
                                            scheduleShapeSnap()
                                        }
                                    }
                                    ch.consume()
                                } else {
                                    ch.consume()
                                }
                            }
                        } while (event.changes.any { it.id == firstDown.id && it.pressed })
                    } finally {
                        holdJob?.cancel()
                        eraserCursor = null
                    }

                    val finished = activeStroke
                    activeStroke = null
                    if (!cancelled && finished != null && finished.points.isNotEmpty()) {
                        currentOnStrokeFinished(pageIndex, finished)
                    }
                }
            }
        }
    } else {
        Modifier
    }

    Canvas(modifier = modifier.then(pointerModifier)) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas

        val metrics = PageMarginTransform.canvasMetrics(w, h, pageMargin)
        val pdfW = metrics.pdfW
        val pdfH = metrics.pdfH

        clipRect(0f, 0f, w, h) {
            translate(left = metrics.pdfOriginX, top = metrics.pdfOriginY) {
                strokes.forEach {
                    if (it.tool == StrokeToolType.HIGHLIGHTER) {
                        drawInkStroke(it, pdfW, pdfH, isDarkPage, zoomScale = zoomScale, usePathCache = true)
                    }
                }
                activeStroke?.let {
                    if (it.tool == StrokeToolType.HIGHLIGHTER) {
                        drawInkStroke(it, pdfW, pdfH, isDarkPage, zoomScale = zoomScale, usePathCache = false)
                    }
                }

                strokes.forEach {
                    if (it.tool == StrokeToolType.PEN) {
                        drawInkStroke(it, pdfW, pdfH, isDarkPage, zoomScale = zoomScale, usePathCache = true)
                    }
                }
                activeStroke?.let {
                    if (it.tool == StrokeToolType.PEN) {
                        drawInkStroke(it, pdfW, pdfH, isDarkPage, zoomScale = zoomScale, usePathCache = false)
                    }
                }
            }

            eraserCursor?.let { center ->
                val r = max(8f, currentEraserRadius * pdfW)
                val fillColor = if (currentEraserMode == EraserMode.AREA) Color(0x4540C4FF) else Color(0x45FF5252)
                val ringColor = if (currentEraserMode == EraserMode.AREA) Color(0xFF40C4FF) else Color(0xFFFF5252)
                drawCircle(color = fillColor, radius = r, center = center)
                drawCircle(
                    color = ringColor,
                    radius = r,
                    center = center,
                    style = Stroke(width = 2.2f / zoomScale.coerceAtLeast(0.55f))
                )
            }
        }
    }
}

// =========================================================================
// Katman Sırasına, Kırpma/Saydamlık ve Döndürmeye Duyarlı PDF Dışa Aktarma
// =========================================================================

internal fun drawAndroidPageAnnotations(
    context: Context,
    canvas: AndroidCanvas,
    annotations: DocumentAnnotations,
    pageIdx: Int,
    pdfW: Float,
    pdfH: Float,
    layerOrder: List<ContentLayer>,
    includeStudyTapes: Boolean,
    imgPaint: AndroidPaint
) {
    layerOrder.forEach { layer ->
        when (layer) {
            ContentLayer.IMAGE -> {
                annotations.imageNotesByPage[pageIdx].orEmpty().forEach { img ->
                    drawAndroidImageNote(canvas, img, pdfW, pdfH, imgPaint)
                }
            }
            ContentLayer.INK -> {
                val pageStrokes = annotations.strokesByPage[pageIdx].orEmpty()
                pageStrokes.filter { it.tool == StrokeToolType.HIGHLIGHTER }
                    .forEach { drawAndroidStroke(canvas, it, pdfW, pdfH, isDarkPaper = false) }
                pageStrokes.filter { it.tool == StrokeToolType.PEN }
                    .forEach { drawAndroidStroke(canvas, it, pdfW, pdfH, isDarkPaper = false) }
            }
            ContentLayer.TEXT -> {
                annotations.textNotesByPage[pageIdx].orEmpty().forEach { note ->
                    drawAndroidTextNote(context, canvas, note, pdfW, pdfH)
                }
            }
        }
    }

    if (includeStudyTapes) {
        annotations.studyTapesByPage[pageIdx].orEmpty().forEach { tape ->
            val p = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
                color = tape.colorArgb
                alpha = (tape.opacity.coerceIn(0.35f, 1f) * 255f).roundToInt()
                style = AndroidPaint.Style.FILL
            }
            val left = tape.xNorm * pdfW
            val top = tape.yNorm * pdfH
            val tw = tape.widthNorm * pdfW
            val th = tape.heightNorm * pdfH
            canvas.save()
            if (abs(tape.rotationDeg) > 0.05f) {
                canvas.rotate(tape.rotationDeg, left + tw / 2f, top + th / 2f)
            }
            canvas.drawRoundRect(RectF(left, top, left + tw, top + th), 6f, 6f, p)
            canvas.restore()
        }
    }
}

object AnnotatedPdfExporter {
    suspend fun export(
        context: Context,
        sourceUri: Uri,
        sourceTitle: String,
        annotations: DocumentAnnotations,
        layerOrder: List<ContentLayer> = DefaultDrawingPresets.defaultLayerOrder,
        includeStudyTapes: Boolean = false,
        ghostSheets: DocumentGhostSheets? = null,
        ghostSheetExportMode: GhostSheetExportMode = GhostSheetExportMode.NONE,
        includeGhostPdfReference: Boolean = false,
        pageMargins: DocumentPageMargins? = null,
        includePageMargins: Boolean = true,
        onProgress: (done: Int, total: Int) -> Unit
    ): ToolResult = withContext(Dispatchers.IO) {
        val effectiveGhostMode = if (ghostSheets?.hasAnyContent() == true) {
            ghostSheetExportMode
        } else {
            GhostSheetExportMode.NONE
        }
        val activeMargins = if (includePageMargins && pageMargins?.hasAnyExpansion() == true) {
            pageMargins
        } else {
            null
        }
        val suffix = when (effectiveGhostMode) {
            GhostSheetExportMode.ONLY_GHOST_SHEETS -> "${sourceTitle}_HayaletYapraklar"
            GhostSheetExportMode.APPEND_AFTER_PAGE -> "${sourceTitle}_NotluYaprakli"
            GhostSheetExportMode.NONE -> "${sourceTitle}_Notlu"
        }
        val safeTitle = sanitizeFileName(suffix, defaultTimestampName("uPDF_Notlu"))
        val fileName = "$safeTitle.pdf"

        val pfd = runCatching { openPdfFileDescriptor(context, sourceUri) }.getOrNull()
            ?: throw IllegalStateException("Kaynak PDF açılamadı.")

        val outDoc = PdfDocument()
        val imgPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG or AndroidPaint.FILTER_BITMAP_FLAG)

        try {
            var writtenPageNum = 0
            var appendedGhostCount = 0
            var expandedPageCount = 0

            pfd.use { descriptor ->
                PdfRenderer(descriptor).use { renderer ->
                    val total = renderer.pageCount

                    if (effectiveGhostMode == GhostSheetExportMode.ONLY_GHOST_SHEETS) {
                        val targetPages = ghostSheets?.populatedPageIndicesSorted()
                            .orEmpty()
                            .filter { it in 0 until total }
                        if (targetPages.isEmpty()) {
                            throw IllegalStateException("Dışa aktarılacak hayalet not yaprağı bulunamadı.")
                        }
                        targetPages.forEachIndexed { idx, pageIdx ->
                            onProgress(idx, targetPages.size)
                            val sheet = ghostSheets?.sheetsByPage?.get(pageIdx) ?: return@forEachIndexed
                            renderer.openPage(pageIdx).use { srcPage ->
                                val ptW = srcPage.width.coerceAtLeast(1)
                                val ptH = srcPage.height.coerceAtLeast(1)
                                val scale = (1800f / max(ptW, ptH).toFloat()).coerceIn(1f, 2.6f)
                                val bmpW = (ptW * scale).roundToInt().coerceAtLeast(1)
                                val bmpH = (ptH * scale).roundToInt().coerceAtLeast(1)

                                var refBmp: Bitmap? = null
                                if (includeGhostPdfReference) {
                                    refBmp = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888).also {
                                        it.eraseColor(AndroidColor.WHITE)
                                        srcPage.render(it, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                    }
                                }
                                try {
                                    val ghostBmp = renderGhostSheetBitmap(
                                        context = context,
                                        sheet = sheet,
                                        layerOrder = layerOrder,
                                        widthPx = bmpW,
                                        heightPx = bmpH,
                                        pdfReferenceBitmap = refBmp,
                                        includePdfReference = includeGhostPdfReference
                                    )
                                    try {
                                        writtenPageNum++
                                        val pageInfo = PdfDocument.PageInfo.Builder(ptW, ptH, writtenPageNum).create()
                                        val outPage = outDoc.startPage(pageInfo)
                                        outPage.canvas.drawColor(sheet.settings.paperTheme.bgArgb)
                                        imgPaint.alpha = 255
                                        outPage.canvas.drawBitmap(
                                            ghostBmp,
                                            null,
                                            RectF(0f, 0f, ptW.toFloat(), ptH.toFloat()),
                                            imgPaint
                                        )
                                        outDoc.finishPage(outPage)
                                        appendedGhostCount++
                                    } finally {
                                        ghostBmp.recycle()
                                    }
                                } finally {
                                    refBmp?.recycle()
                                }
                            }
                        }
                        onProgress(targetPages.size, targetPages.size)
                    } else {
                        for (pageIdx in 0 until total) {
                            onProgress(pageIdx, total)
                            val attachedGhost = if (effectiveGhostMode == GhostSheetExportMode.APPEND_AFTER_PAGE) {
                                ghostSheets?.sheetsByPage?.get(pageIdx)?.takeIf { it.hasContent }
                            } else null
                            val pageMargin = activeMargins?.effectiveMarginForPage(pageIdx) ?: PageMarginConfig.NONE

                            renderer.openPage(pageIdx).use { srcPage ->
                                val ptW = srcPage.width.coerceAtLeast(1)
                                val ptH = srcPage.height.coerceAtLeast(1)
                                val geom = PageMarginTransform.computeExportGeometry(
                                    pdfWidthPt = ptW,
                                    pdfHeightPt = ptH,
                                    margin = pageMargin
                                )

                                if (geom.hasExpansion) {
                                    expandedPageCount++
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

                                            expCanvas.save()
                                            expCanvas.translate(geom.pdfOriginX, geom.pdfOriginY)
                                            drawAndroidPageAnnotations(
                                                context = context,
                                                canvas = expCanvas,
                                                annotations = annotations,
                                                pageIdx = pageIdx,
                                                pdfW = geom.pdfBmpW.toFloat(),
                                                pdfH = geom.pdfBmpH.toFloat(),
                                                layerOrder = layerOrder,
                                                includeStudyTapes = includeStudyTapes,
                                                imgPaint = imgPaint
                                            )
                                            expCanvas.restore()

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

                                        if (attachedGhost != null) {
                                            val ghostBmp = renderGhostSheetBitmap(
                                                context = context,
                                                sheet = attachedGhost,
                                                layerOrder = layerOrder,
                                                widthPx = geom.pdfBmpW,
                                                heightPx = geom.pdfBmpH,
                                                pdfReferenceBitmap = if (includeGhostPdfReference) pdfBmp else null,
                                                includePdfReference = includeGhostPdfReference
                                            )
                                            try {
                                                writtenPageNum++
                                                val gInfo = PdfDocument.PageInfo.Builder(ptW, ptH, writtenPageNum).create()
                                                val gOut = outDoc.startPage(gInfo)
                                                gOut.canvas.drawColor(attachedGhost.settings.paperTheme.bgArgb)
                                                imgPaint.alpha = 255
                                                gOut.canvas.drawBitmap(
                                                    ghostBmp,
                                                    null,
                                                    RectF(0f, 0f, ptW.toFloat(), ptH.toFloat()),
                                                    imgPaint
                                                )
                                                outDoc.finishPage(gOut)
                                                appendedGhostCount++
                                            } finally {
                                                ghostBmp.recycle()
                                            }
                                        }
                                    } finally {
                                        pdfBmp.recycle()
                                    }
                                } else {
                                    val bmp = Bitmap.createBitmap(geom.pdfBmpW, geom.pdfBmpH, Bitmap.Config.ARGB_8888)
                                    var cleanRefBmp: Bitmap? = null
                                    try {
                                        bmp.eraseColor(AndroidColor.WHITE)
                                        srcPage.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)

                                        if (attachedGhost != null && includeGhostPdfReference) {
                                            cleanRefBmp = bmp.copy(Bitmap.Config.ARGB_8888, false)
                                        }

                                        val canvas = AndroidCanvas(bmp)
                                        drawAndroidPageAnnotations(
                                            context = context,
                                            canvas = canvas,
                                            annotations = annotations,
                                            pageIdx = pageIdx,
                                            pdfW = geom.pdfBmpW.toFloat(),
                                            pdfH = geom.pdfBmpH.toFloat(),
                                            layerOrder = layerOrder,
                                            includeStudyTapes = includeStudyTapes,
                                            imgPaint = imgPaint
                                        )

                                        writtenPageNum++
                                        val pageInfo = PdfDocument.PageInfo.Builder(ptW, ptH, writtenPageNum).create()
                                        val outPage = outDoc.startPage(pageInfo)
                                        outPage.canvas.drawColor(AndroidColor.WHITE)
                                        imgPaint.alpha = 255
                                        outPage.canvas.drawBitmap(bmp, null, RectF(0f, 0f, ptW.toFloat(), ptH.toFloat()), imgPaint)
                                        outDoc.finishPage(outPage)

                                        if (attachedGhost != null) {
                                            val ghostBmp = renderGhostSheetBitmap(
                                                context = context,
                                                sheet = attachedGhost,
                                                layerOrder = layerOrder,
                                                widthPx = geom.pdfBmpW,
                                                heightPx = geom.pdfBmpH,
                                                pdfReferenceBitmap = cleanRefBmp,
                                                includePdfReference = includeGhostPdfReference
                                            )
                                            try {
                                                writtenPageNum++
                                                val gInfo = PdfDocument.PageInfo.Builder(ptW, ptH, writtenPageNum).create()
                                                val gOut = outDoc.startPage(gInfo)
                                                gOut.canvas.drawColor(attachedGhost.settings.paperTheme.bgArgb)
                                                imgPaint.alpha = 255
                                                gOut.canvas.drawBitmap(
                                                    ghostBmp,
                                                    null,
                                                    RectF(0f, 0f, ptW.toFloat(), ptH.toFloat()),
                                                    imgPaint
                                                )
                                                outDoc.finishPage(gOut)
                                                appendedGhostCount++
                                            } finally {
                                                ghostBmp.recycle()
                                            }
                                        }
                                    } finally {
                                        cleanRefBmp?.recycle()
                                        bmp.recycle()
                                    }
                                }
                            }
                        }
                        onProgress(total, total)
                    }
                }
            }

            val (outUri, pathLabel) = writeToDownloads(context, fileName, "application/pdf") { out ->
                outDoc.writeTo(out)
            }
            val marginNote = if (expandedPageCount > 0) " ($expandedPageCount genişletilmiş sayfa dahil)" else ""
            val summaryText = when (effectiveGhostMode) {
                GhostSheetExportMode.ONLY_GHOST_SHEETS ->
                    "$appendedGhostCount hayalet not yaprağı ayrı PDF olarak dışa aktarıldı."
                GhostSheetExportMode.APPEND_AFTER_PAGE ->
                    "Tüm notlar ve $appendedGhostCount hayalet not yaprağı ilgili sayfaların arkasına eklenerek PDF oluşturuldu$marginNote."
                GhostSheetExportMode.NONE ->
                    "Tüm notlar ve çizimler seçtiğin katman sırasıyla PDF'e gömüldü$marginNote."
            }
            ToolResult(
                uri = outUri,
                title = safeTitle,
                displayLocation = pathLabel,
                mimeType = "application/pdf",
                isPdf = true,
                summary = summaryText
            )
        } finally {
            outDoc.close()
        }
    }
}

internal fun drawAndroidImageNote(
    canvas: AndroidCanvas,
    img: ImageNoteItem,
    w: Float,
    h: Float,
    imgPaint: AndroidPaint
) {
    val imgBmp = loadCroppedOverlayBitmap(img) ?: return
    try {
        val left = img.xNorm * w
        val top = img.yNorm * h
        val iw = img.widthNorm * w
        val ih = img.heightNorm * h
        val bmpAspect = if (imgBmp.height > 0) imgBmp.width.toFloat() / imgBmp.height.toFloat() else 1f
        val drawW: Float
        val drawH: Float
        if (iw > 0f && ih > 0f) {
            if (iw / ih > bmpAspect) {
                drawH = ih
                drawW = ih * bmpAspect
            } else {
                drawW = iw
                drawH = iw / bmpAspect
            }
        } else {
            drawW = iw
            drawH = ih
        }
        val cx = left + iw * 0.5f
        val cy = top + ih * 0.5f
        val drawLeft = cx - drawW * 0.5f
        val drawTop = cy - drawH * 0.5f
        imgPaint.alpha = (img.opacity.coerceIn(0.15f, 1f) * 255f).roundToInt()
        canvas.save()
        if (abs(img.rotationDeg) > 0.05f) {
            canvas.rotate(img.rotationDeg, cx, cy)
        }
        canvas.drawBitmap(imgBmp, null, RectF(drawLeft, drawTop, drawLeft + drawW, drawTop + drawH), imgPaint)
        canvas.restore()
        imgPaint.alpha = 255
    } finally {
        imgBmp.recycle()
    }
}

internal fun drawAndroidStroke(
    canvas: AndroidCanvas,
    stroke: InkStroke,
    w: Float,
    h: Float,
    isDarkPaper: Boolean
) {
    val pts = stroke.points
    if (pts.isEmpty()) return
    val strokePx = max(1.5f, stroke.widthNorm * w)

    if (stroke.tool == StrokeToolType.PEN && stroke.penStyle == PenStyle.FOUNTAIN) {
        val fillPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
            color = stroke.colorArgb
            style = AndroidPaint.Style.FILL
        }
        val nibAngleRad = -38.0 * PI / 180.0
        var prevR = max(0.75f, strokePx * 0.42f)
        canvas.drawCircle(pts[0].x * w, pts[0].y * h, prevR, fillPaint)
        val quad = AndroidPath()
        for (i in 0 until pts.lastIndex) {
            val x1 = pts[i].x * w
            val y1 = pts[i].y * h
            val x2 = pts[i + 1].x * w
            val y2 = pts[i + 1].y * h
            val dx = x2 - x1
            val dy = y2 - y1
            val len = hypot(dx, dy)
            if (len < 0.25f) continue
            val segAngle = atan2(dy.toDouble(), dx.toDouble())
            val angleFactor = 0.24f + 1.06f * abs(sin(segAngle - nibAngleRad)).toFloat()
            val avgP = ((pts[i].pressure + pts[i + 1].pressure) * 0.5f).coerceIn(0.05f, 1f)
            val pFactor = 0.48f + 1.12f * avgP.pow(0.85f)
            val targetR = max(0.65f, (strokePx * 0.56f) * angleFactor * pFactor)
            val r1 = prevR
            val r2 = prevR * 0.32f + targetR * 0.68f
            prevR = r2
            val nx = -dy / len
            val ny = dx / len
            quad.reset()
            quad.moveTo(x1 + nx * r1, y1 + ny * r1)
            quad.lineTo(x2 + nx * r2, y2 + ny * r2)
            quad.lineTo(x2 - nx * r2, y2 - ny * r2)
            quad.lineTo(x1 - nx * r1, y1 - ny * r1)
            quad.close()
            canvas.drawPath(quad, fillPaint)
            canvas.drawCircle(x2, y2, r2, fillPaint)
        }
        return
    }

    val path = AndroidPath()
    path.moveTo(pts[0].x * w, pts[0].y * h)
    if (pts.size == 1) {
        path.lineTo(pts[0].x * w + 0.1f, pts[0].y * h + 0.1f)
    } else {
        for (i in 1 until pts.size - 1) {
            val x1 = pts[i].x * w
            val y1 = pts[i].y * h
            val x2 = pts[i + 1].x * w
            val y2 = pts[i + 1].y * h
            path.quadTo(x1, y1, (x1 + x2) * 0.5f, (y1 + y2) * 0.5f)
        }
        path.lineTo(pts.last().x * w, pts.last().y * h)
    }

    val paint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
        style = AndroidPaint.Style.STROKE
        strokeCap = AndroidPaint.Cap.ROUND
        strokeJoin = AndroidPaint.Join.ROUND
        strokeWidth = strokePx
    }

    if (stroke.tool == StrokeToolType.HIGHLIGHTER) {
        if (isDarkPaper) {
            val r = (AndroidColor.red(stroke.colorArgb) * 0.52f).roundToInt().coerceIn(0, 140)
            val g = (AndroidColor.green(stroke.colorArgb) * 0.52f).roundToInt().coerceIn(0, 140)
            val b = (AndroidColor.blue(stroke.colorArgb) * 0.52f).roundToInt().coerceIn(0, 140)
            paint.color = AndroidColor.rgb(r, g, b)
            paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.LIGHTEN)
        } else {
            val r = (AndroidColor.red(stroke.colorArgb) * 0.62f + 255f * 0.38f).roundToInt().coerceIn(0, 255)
            val g = (AndroidColor.green(stroke.colorArgb) * 0.62f + 255f * 0.38f).roundToInt().coerceIn(0, 255)
            val b = (AndroidColor.blue(stroke.colorArgb) * 0.62f + 255f * 0.38f).roundToInt().coerceIn(0, 255)
            paint.color = AndroidColor.rgb(r, g, b)
            paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.DARKEN)
        }
        canvas.drawPath(path, paint)
    } else {
        paint.color = stroke.colorArgb
        when (stroke.penStyle) {
            PenStyle.DASHED -> {
                paint.pathEffect = DashPathEffect(
                    floatArrayOf(max(strokePx * 3.2f, 10f), max(strokePx * 2.2f, 7f)),
                    0f
                )
                canvas.drawPath(path, paint)
            }
            PenStyle.PENCIL -> {
                paint.alpha = 65
                paint.strokeWidth = strokePx * 1.45f
                canvas.drawPath(path, paint)
                paint.alpha = 185
                paint.strokeWidth = strokePx * 0.88f
                canvas.drawPath(path, paint)
            }
            else -> canvas.drawPath(path, paint)
        }
    }
}

internal fun measureAndroidTextNoteHeightPx(context: Context, note: TextNoteItem, w: Float): Float {
    val boxW = (note.widthNorm * w).coerceAtLeast(40f)
    val pad = w * 0.008f
    val textW = (boxW - pad * 2f).roundToInt().coerceAtLeast(20)
    val tp = TextPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
        textSize = (note.fontSizeNorm * w).coerceIn(10f, 120f)
        typeface = CustomFontStore.resolveAndroidTypeface(context, note.fontId, note.bold, note.italic)
    }
    val layout = StaticLayout.Builder
        .obtain(note.text, 0, note.text.length, tp, textW)
        .setLineSpacing(0f, 1.24f)
        .setIncludePad(false)
        .build()
    return layout.height + pad * 2f
}

internal fun drawAndroidTextNote(
    context: Context,
    canvas: AndroidCanvas,
    note: TextNoteItem,
    w: Float,
    h: Float
) {
    val left = note.xNorm * w
    val top = note.yNorm * h
    val boxW = (note.widthNorm * w).coerceAtLeast(40f)
    val pad = w * 0.008f
    val textW = (boxW - pad * 2f).roundToInt().coerceAtLeast(20)

    val tp = TextPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
        color = note.colorArgb
        textSize = (note.fontSizeNorm * w).coerceIn(10f, 120f)
        typeface = CustomFontStore.resolveAndroidTypeface(context, note.fontId, note.bold, note.italic)
        isUnderlineText = note.underline
    }
    val align = when (note.alignment) {
        TextAlignOption.LEFT -> Layout.Alignment.ALIGN_NORMAL
        TextAlignOption.CENTER -> Layout.Alignment.ALIGN_CENTER
        TextAlignOption.RIGHT -> Layout.Alignment.ALIGN_OPPOSITE
    }
    val layout = StaticLayout.Builder
        .obtain(note.text, 0, note.text.length, tp, textW)
        .setAlignment(align)
        .setLineSpacing(0f, 1.24f)
        .setIncludePad(false)
        .build()

    val boxH = layout.height + pad * 2f
    canvas.save()
    if (abs(note.rotationDeg) > 0.05f) {
        canvas.rotate(note.rotationDeg, left + boxW / 2f, top + boxH / 2f)
    }
    if (note.bgColorArgb != 0) {
        val bgPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
            color = note.bgColorArgb
            style = AndroidPaint.Style.FILL
        }
        canvas.drawRoundRect(RectF(left, top, left + boxW, top + boxH), 8f, 8f, bgPaint)
    }
    canvas.translate(left + pad, top + pad)
    layout.draw(canvas)
    canvas.restore()
}