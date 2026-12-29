package com.example.tippdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

object OverlayGestureState {
    @Volatile
    var selectedItemId: Long? = null

    @Volatile
    var selectedItemBoundsInRoot: Rect? = null

    fun updateSelectionBounds(itemId: Long, bounds: Rect) {
        selectedItemId = itemId
        selectedItemBoundsInRoot = bounds
    }

    fun clearSelectionBounds(itemId: Long? = null) {
        if (itemId == null || selectedItemId == itemId) {
            selectedItemId = null
            selectedItemBoundsInRoot = null
        }
    }
}

enum class CrossPageAxis {
    VERTICAL,
    HORIZONTAL
}

enum class TextAlignOption(val label: String) {
    LEFT("Sol"),
    CENTER("Orta"),
    RIGHT("Sağ");

    fun toCompose(): TextAlign = when (this) {
        LEFT -> TextAlign.Start
        CENTER -> TextAlign.Center
        RIGHT -> TextAlign.End
    }

    companion object {
        fun fromName(name: String?): TextAlignOption =
            entries.firstOrNull { it.name == name } ?: LEFT
    }
}

enum class OverlayEditMode {
    READ_ONLY,
    EDIT_TEXT,
    EDIT_IMAGE,
    EDIT_TAPE
}

data class TextNoteItem(
    val id: Long,
    val xNorm: Float,
    val yNorm: Float,
    val widthNorm: Float = 0.42f,
    val text: String,
    val fontId: String = CustomFontStore.FONT_SANS,
    val fontSizeNorm: Float = 0.026f,
    val colorArgb: Int = 0xFF151518.toInt(),
    val bgColorArgb: Int = 0x00000000,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val alignment: TextAlignOption = TextAlignOption.LEFT,
    val rotationDeg: Float = 0f
)

data class ImageNoteItem(
    val id: Long,
    val xNorm: Float,
    val yNorm: Float,
    val widthNorm: Float,
    val heightNorm: Float,
    val rotationDeg: Float = 0f,
    val filePath: String,
    val cropLeft: Float = 0f,
    val cropTop: Float = 0f,
    val cropRight: Float = 1f,
    val cropBottom: Float = 1f,
    val opacity: Float = 1f
)

data class StudyTapeItem(
    val id: Long,
    val xNorm: Float,
    val yNorm: Float,
    val widthNorm: Float,
    val heightNorm: Float,
    val colorArgb: Int = 0xFFFFB300.toInt(),
    val rotationDeg: Float = 0f,
    val opacity: Float = 1f
)

object OverlayPalettes {
    val textColors = listOf(
        0xFF151518.toInt(),
        0xFFFFFFFF.toInt(),
        0xFFD32F2F.toInt(),
        0xFF1565C0.toInt(),
        0xFF2E7D32.toInt(),
        0xFF6A1B9A.toInt(),
        0xFFE65100.toInt()
    )

    val textBgColors = listOf(
        0x00000000,
        0xE6FFF9C4.toInt(),
        0xF2FFFFFF.toInt(),
        0xE61C1D24.toInt(),
        0xE6E3F2FD.toInt(),
        0xE6E8F5E9.toInt(),
        0xE6FCE4EC.toInt()
    )

    val tapeColors = listOf(
        0xFFFFB300.toInt(),
        0xFF26A69A.toInt(),
        0xFF5C6BC0.toInt(),
        0xFFEC407A.toInt(),
        0xFF546E7A.toInt()
    )
}

data class TextNoteStylePrefs(
    val fontId: String = CustomFontStore.FONT_SANS,
    val fontSizeNorm: Float = 0.026f,
    val colorArgb: Int = OverlayPalettes.textColors[0],
    val bgColorArgb: Int = OverlayPalettes.textBgColors[0],
    val bold: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val alignment: TextAlignOption = TextAlignOption.LEFT
)

object TextNoteStyleStore {
    private const val PREFS_NAME = "tip_pdf_text_note_style"
    private const val KEY_JSON = "style_v1"

    fun load(context: Context): TextNoteStylePrefs {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_JSON, null) ?: return TextNoteStylePrefs()
        return runCatching {
            val obj = JSONObject(raw)
            val savedFontId = obj.optString("fontId", CustomFontStore.FONT_SANS)
                .ifBlank { CustomFontStore.FONT_SANS }
            TextNoteStylePrefs(
                fontId = savedFontId,
                fontSizeNorm = obj.optDouble("fontSizeNorm", 0.026).toFloat().coerceIn(0.013f, 0.065f),
                colorArgb = obj.optInt("colorArgb", OverlayPalettes.textColors[0]),
                bgColorArgb = obj.optInt("bgColorArgb", OverlayPalettes.textBgColors[0]),
                bold = obj.optBoolean("bold", false),
                italic = obj.optBoolean("italic", false),
                underline = obj.optBoolean("underline", false),
                alignment = TextAlignOption.fromName(obj.optString("alignment", ""))
            )
        }.getOrDefault(TextNoteStylePrefs())
    }

    fun save(context: Context, prefs: TextNoteStylePrefs) {
        val obj = JSONObject().apply {
            put("fontId", prefs.fontId)
            put("fontSizeNorm", prefs.fontSizeNorm.coerceIn(0.013f, 0.065f).toDouble())
            put("colorArgb", prefs.colorArgb)
            put("bgColorArgb", prefs.bgColorArgb)
            put("bold", prefs.bold)
            put("italic", prefs.italic)
            put("underline", prefs.underline)
            put("alignment", prefs.alignment.name)
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_JSON, obj.toString())
            .apply()
    }
}

object OverlayImageStore {
    private fun imagesDir(context: Context): File =
        File(context.filesDir, "pdf_overlay_images").apply { mkdirs() }

    suspend fun importImage(
        context: Context,
        uri: Uri,
        maxDimensionPx: Int = 1600
    ): Pair<String, Float>? = withContext(Dispatchers.IO) {
        runCatching {
            val bmp = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val source = ImageDecoder.createSource(context.contentResolver, uri)
                ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    val w = info.size.width
                    val h = info.size.height
                    val maxSide = max(w, h)
                    if (maxSide > maxDimensionPx && maxSide > 0) {
                        val ratio = maxDimensionPx.toFloat() / maxSide.toFloat()
                        decoder.setTargetSize(
                            (w * ratio).roundToInt().coerceAtLeast(1),
                            (h * ratio).roundToInt().coerceAtLeast(1)
                        )
                    }
                }
            } else {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                context.contentResolver.openInputStream(uri)?.use {
                    BitmapFactory.decodeStream(it, null, bounds)
                }
                var sample = 1
                val maxSide = max(bounds.outWidth, bounds.outHeight)
                while (maxSide / (sample * 2) >= maxDimensionPx) sample *= 2
                val opts = BitmapFactory.Options().apply {
                    inSampleSize = sample
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                context.contentResolver.openInputStream(uri)?.use {
                    BitmapFactory.decodeStream(it, null, opts)
                }
            } ?: return@runCatching null

            try {
                val aspect = if (bmp.height > 0) bmp.width.toFloat() / bmp.height.toFloat() else 1f
                val hasAlpha = bmp.hasAlpha()
                val ext = if (hasAlpha) "png" else "jpg"
                val outFile = File(
                    imagesDir(context),
                    "img_${System.currentTimeMillis()}_${(1000..9999).random()}.$ext"
                )
                FileOutputStream(outFile).use { fos ->
                    if (hasAlpha) bmp.compress(Bitmap.CompressFormat.PNG, 100, fos)
                    else bmp.compress(Bitmap.CompressFormat.JPEG, 90, fos)
                }
                outFile.absolutePath to aspect
            } finally {
                bmp.recycle()
            }
        }.getOrNull()
    }

    fun duplicateImageFile(context: Context, sourcePath: String): String {
        val src = File(sourcePath)
        if (!src.exists() || !src.isFile) return sourcePath
        return runCatching {
            val ext = src.extension.takeIf { it.isNotBlank() } ?: "png"
            val dst = File(
                imagesDir(context),
                "img_${System.currentTimeMillis()}_${nextUniqueId().toUInt().toString(16)}.$ext"
            )
            src.copyTo(dst, overwrite = true)
            dst.absolutePath
        }.getOrDefault(sourcePath)
    }
}

internal fun loadCroppedOverlayBitmap(item: ImageNoteItem): Bitmap? {
    val full = runCatching { BitmapFactory.decodeFile(item.filePath) }.getOrNull() ?: return null
    val l = item.cropLeft.coerceIn(0f, 0.92f)
    val t = item.cropTop.coerceIn(0f, 0.92f)
    val r = item.cropRight.coerceIn(l + 0.05f, 1f)
    val b = item.cropBottom.coerceIn(t + 0.05f, 1f)
    if (l <= 0.002f && t <= 0.002f && r >= 0.998f && b >= 0.998f) return full

    val x = (l * full.width).roundToInt().coerceIn(0, (full.width - 2).coerceAtLeast(0))
    val y = (t * full.height).roundToInt().coerceIn(0, (full.height - 2).coerceAtLeast(0))
    val w = ((r - l) * full.width).roundToInt().coerceIn(1, (full.width - x).coerceAtLeast(1))
    val h = ((b - t) * full.height).roundToInt().coerceIn(1, (full.height - y).coerceAtLeast(1))
    val cropped = runCatching { Bitmap.createBitmap(full, x, y, w, h) }.getOrNull()
    if (cropped != null && cropped !== full) {
        full.recycle()
        return cropped
    }
    return full
}

internal fun normalizeAngleDeg(deg: Float): Float {
    var a = deg % 360f
    if (a > 180f) a -= 360f
    if (a < -180f) a += 360f
    return a
}

internal fun snapCardinalAngle(deg: Float): Pair<Float, Boolean> {
    val norm = normalizeAngleDeg(deg)
    val cardinals = floatArrayOf(0f, 90f, -90f, 180f, -180f)
    for (c in cardinals) {
        if (abs(norm - c) <= 4.0f) {
            return (if (c == -180f) 180f else c) to true
        }
    }
    return norm to false
}

internal fun rotateLocalDeltaToParent(localDelta: Offset, rotationDeg: Float): Offset {
    if (abs(rotationDeg) < 0.01f) return localDelta
    val rad = Math.toRadians(rotationDeg.toDouble())
    val c = cos(rad).toFloat()
    val s = sin(rad).toFloat()
    return Offset(
        x = localDelta.x * c - localDelta.y * s,
        y = localDelta.x * s + localDelta.y * c
    )
}

internal fun rotateParentDeltaToLocal(parentDelta: Offset, rotationDeg: Float): Offset {
    if (abs(rotationDeg) < 0.01f) return parentDelta
    val rad = Math.toRadians(rotationDeg.toDouble())
    val c = cos(rad).toFloat()
    val s = sin(rad).toFloat()
    return Offset(
        x = parentDelta.x * c + parentDelta.y * s,
        y = -parentDelta.x * s + parentDelta.y * c
    )
}

private data class MagneticEdgePull(
    val direction: Int,
    val progress: Float
)

internal data class ImageRectPx(
    val x: Float,
    val y: Float,
    val width: Float,
    val height: Float
)

internal data class ImageLiveTransform(
    val x: Float,
    val y: Float,
    val width: Float,
    val height: Float,
    val rotationDeg: Float
)

internal enum class ImageResizeCorner(val sx: Float, val sy: Float) {
    TOP_LEFT(-1f, -1f),
    TOP_RIGHT(+1f, -1f),
    BOTTOM_LEFT(-1f, +1f),
    BOTTOM_RIGHT(+1f, +1f)
}

internal fun Modifier.unboundedExactSize(widthPx: Float, heightPx: Float): Modifier =
    this.layout { measurable, _ ->
        val w = widthPx.roundToInt().coerceAtLeast(1)
        val h = heightPx.roundToInt().coerceAtLeast(1)
        val placeable = measurable.measure(Constraints.fixed(w, h))
        layout(w, h) {
            placeable.place(0, 0)
        }
    }

internal fun resolveImageAspectRatio(
    bitmap: Bitmap?,
    item: ImageNoteItem,
    refW: Float,
    refH: Float
): Float {
    if (bitmap != null && bitmap.width > 0 && bitmap.height > 0) {
        return (bitmap.width.toFloat() / bitmap.height.toFloat()).coerceIn(0.05f, 20f)
    }
    val baseW = item.widthNorm * refW
    val baseH = item.heightNorm * refH
    return if (baseW > 1f && baseH > 1f) (baseW / baseH).coerceIn(0.05f, 20f) else 1f
}

internal fun computeProportionalImageSize(
    desiredWidthPx: Float,
    aspectRatio: Float,
    minWidthPx: Float,
    minHeightPx: Float,
    maxWidthPx: Float,
    maxHeightPx: Float
): Pair<Float, Float> {
    val safeAspect = aspectRatio.coerceIn(0.05f, 20f)
    val maxWByLimits = minOf(maxWidthPx, maxHeightPx * safeAspect).coerceAtLeast(1e-4f)
    val minWByLimits = maxOf(minWidthPx, minHeightPx * safeAspect)
    val effectiveMinW = minOf(minWByLimits, maxWByLimits)
    val clampedW = desiredWidthPx.coerceIn(effectiveMinW, maxWByLimits)
    val clampedH = clampedW / safeAspect
    return clampedW to clampedH
}

internal fun computeLooseImageAxisBounds(
    itemSizePx: Float,
    containerSizePx: Float,
    minVisibleRatio: Float = 0.16f,
    minVisibleDpPx: Float = 36f
): Pair<Float, Float> {
    val minVisible = minOf(
        itemSizePx,
        maxOf(
            minOf(itemSizePx * 0.25f, containerSizePx * minVisibleRatio),
            minOf(itemSizePx * 0.5f, minVisibleDpPx)
        )
    ).coerceAtLeast(1f)
    val minPos = -(itemSizePx - minVisible)
    val maxPos = containerSizePx - minVisible
    return if (minPos <= maxPos) minPos to maxPos else maxPos to minPos
}

internal fun computeCornerResizeRect(
    startRect: ImageRectPx,
    rotationDeg: Float,
    corner: ImageResizeCorner,
    draggedCornerPos: Offset,
    aspectRatio: Float,
    minWidthPx: Float,
    minHeightPx: Float,
    maxWidthPx: Float,
    maxHeightPx: Float
): ImageRectPx {
    val startCenter = Offset(startRect.x + startRect.width * 0.5f, startRect.y + startRect.height * 0.5f)
    val anchorLocal = Offset(-corner.sx * startRect.width * 0.5f, -corner.sy * startRect.height * 0.5f)
    val anchorPos = startCenter + rotateLocalDeltaToParent(anchorLocal, rotationDeg)

    val vecLocal = rotateParentDeltaToLocal(draggedCornerPos - anchorPos, rotationDeg)
    val projW = vecLocal.x * corner.sx
    val projH = vecLocal.y * corner.sy

    val safeAspect = aspectRatio.coerceIn(0.05f, 20f)
    val diagScale = (projW * safeAspect + projH) / (safeAspect * safeAspect + 1f)
    val desiredW = diagScale * safeAspect

    val (newW, newH) = computeProportionalImageSize(
        desiredWidthPx = desiredW,
        aspectRatio = safeAspect,
        minWidthPx = minWidthPx,
        minHeightPx = minHeightPx,
        maxWidthPx = maxWidthPx,
        maxHeightPx = maxHeightPx
    )

    val newCenterOffsetLocal = Offset(corner.sx * newW * 0.5f, corner.sy * newH * 0.5f)
    val newCenterPos = anchorPos + rotateLocalDeltaToParent(newCenterOffsetLocal, rotationDeg)
    return ImageRectPx(
        x = newCenterPos.x - newW * 0.5f,
        y = newCenterPos.y - newH * 0.5f,
        width = newW,
        height = newH
    )
}

private const val MAGNETIC_RELEASE_THRESHOLD = 0.72f
private val HANDLE_PAD_DP = 48.dp
private val ROTATE_KNOB_GAP_DP = 24.dp

internal fun isRotatedBoxVisibleInCanvas(
    centerX: Float,
    centerY: Float,
    width: Float,
    height: Float,
    rotationDeg: Float,
    canvasW: Float,
    canvasH: Float
): Boolean {
    val rad = Math.toRadians(normalizeAngleDeg(rotationDeg).toDouble())
    val cosR = abs(cos(rad).toFloat())
    val sinR = abs(sin(rad).toFloat())
    val halfW = (width * cosR + height * sinR) * 0.5f
    val halfH = (width * sinR + height * cosR) * 0.5f
    return (centerX + halfW) > 0f && (centerX - halfW) < canvasW &&
            (centerY + halfH) > 0f && (centerY - halfH) < canvasH
}

// =========================================================================
// 1. Bağımsız Görsel Katmanı
// =========================================================================
@Composable
fun PageImageOverlayLayer(
    pageIndex: Int,
    pageCount: Int,
    crossPageAxis: CrossPageAxis,
    editable: Boolean,
    imageNotes: List<ImageNoteItem>,
    selectedItemId: Long?,
    onSelectItem: (Long?) -> Unit,
    onEditImageCrop: (pageIndex: Int, item: ImageNoteItem) -> Unit,
    onDuplicateImage: (pageIndex: Int, item: ImageNoteItem) -> Unit,
    onUpdateImageNote: (pageIndex: Int, item: ImageNoteItem) -> Unit,
    onMoveImageToPage: ((fromPage: Int, toPage: Int, movedItem: ImageNoteItem) -> Unit)? = null,
    onDeleteImageNote: (pageIndex: Int, id: Long) -> Unit,
    pageMargin: PageMarginConfig = PageMarginConfig.NONE,
    modifier: Modifier = Modifier
) {
    if (imageNotes.isEmpty()) return
    var pageCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    BoxWithConstraints(
        modifier = modifier.onGloballyPositioned { pageCoords = it }
    ) {
        val density = LocalDensity.current
        val expW = with(density) { maxWidth.toPx().coerceAtLeast(1f) }
        val expH = with(density) { maxHeight.toPx().coerceAtLeast(1f) }
        val metrics = PageMarginTransform.canvasMetrics(expW, expH, pageMargin)

        val selectedItem = if (editable && selectedItemId != null) {
            imageNotes.firstOrNull { it.id == selectedItemId }
        } else null

        Box(modifier = Modifier.fillMaxSize().clipToBounds()) {
            imageNotes.forEach { img ->
                if (img.id == selectedItem?.id) return@forEach
                key(img.id) {
                    OverlayImageBox(
                        item = img,
                        pageIndex = pageIndex,
                        pageCount = pageCount,
                        crossPageAxis = crossPageAxis,
                        metrics = metrics,
                        pageCoordsProvider = { pageCoords },
                        editable = editable,
                        selected = false,
                        onSelect = { onSelectItem(img.id) },
                        onEditCrop = { onEditImageCrop(pageIndex, img) },
                        onDuplicate = { onDuplicateImage(pageIndex, img) },
                        onUpdate = { updated -> onUpdateImageNote(pageIndex, updated) },
                        onMoveToPage = onMoveImageToPage?.let { mover ->
                            { targetPage, moved -> mover(pageIndex, targetPage, moved) }
                        },
                        onDelete = {
                            onSelectItem(null)
                            onDeleteImageNote(pageIndex, img.id)
                        }
                    )
                }
            }
        }

        if (selectedItem != null) {
            key(selectedItem.id) {
                OverlayImageBox(
                    item = selectedItem,
                    pageIndex = pageIndex,
                    pageCount = pageCount,
                    crossPageAxis = crossPageAxis,
                    metrics = metrics,
                    pageCoordsProvider = { pageCoords },
                    editable = editable,
                    selected = true,
                    onSelect = { onSelectItem(selectedItem.id) },
                    onEditCrop = { onEditImageCrop(pageIndex, selectedItem) },
                    onDuplicate = { onDuplicateImage(pageIndex, selectedItem) },
                    onUpdate = { updated -> onUpdateImageNote(pageIndex, updated) },
                    onMoveToPage = onMoveImageToPage?.let { mover ->
                        { targetPage, moved -> mover(pageIndex, targetPage, moved) }
                    },
                    onDelete = {
                        onSelectItem(null)
                        onDeleteImageNote(pageIndex, selectedItem.id)
                    }
                )
            }
        }
    }
}

// =========================================================================
// 2. Bağımsız Metin Katmanı
// =========================================================================
@Composable
fun PageTextOverlayLayer(
    pageIndex: Int,
    pageCount: Int,
    crossPageAxis: CrossPageAxis,
    editable: Boolean,
    textNotes: List<TextNoteItem>,
    selectedItemId: Long?,
    onSelectItem: (Long?) -> Unit,
    onEditTextNote: (pageIndex: Int, item: TextNoteItem) -> Unit,
    onDuplicateText: (pageIndex: Int, item: TextNoteItem) -> Unit,
    onUpdateTextNote: (pageIndex: Int, item: TextNoteItem) -> Unit,
    onMoveTextToPage: ((fromPage: Int, toPage: Int, movedItem: TextNoteItem) -> Unit)? = null,
    onDeleteTextNote: (pageIndex: Int, id: Long) -> Unit,
    pageMargin: PageMarginConfig = PageMarginConfig.NONE,
    modifier: Modifier = Modifier
) {
    if (textNotes.isEmpty()) return
    BoxWithConstraints(modifier = modifier) {
        val density = LocalDensity.current
        val expW = with(density) { maxWidth.toPx().coerceAtLeast(1f) }
        val expH = with(density) { maxHeight.toPx().coerceAtLeast(1f) }
        val metrics = PageMarginTransform.canvasMetrics(expW, expH, pageMargin)

        val selectedItem = if (editable && selectedItemId != null) {
            textNotes.firstOrNull { it.id == selectedItemId }
        } else null

        Box(modifier = Modifier.fillMaxSize().clipToBounds()) {
            textNotes.forEach { note ->
                if (note.id == selectedItem?.id) return@forEach
                key(note.id) {
                    OverlayTextBox(
                        item = note,
                        pageIndex = pageIndex,
                        pageCount = pageCount,
                        crossPageAxis = crossPageAxis,
                        metrics = metrics,
                        editable = editable,
                        selected = false,
                        onSelect = { onSelectItem(note.id) },
                        onEdit = { onEditTextNote(pageIndex, note) },
                        onDuplicate = { onDuplicateText(pageIndex, note) },
                        onUpdate = { updated -> onUpdateTextNote(pageIndex, updated) },
                        onMoveToPage = onMoveTextToPage?.let { mover ->
                            { targetPage, moved -> mover(pageIndex, targetPage, moved) }
                        },
                        onDelete = {
                            onSelectItem(null)
                            onDeleteTextNote(pageIndex, note.id)
                        }
                    )
                }
            }
        }

        if (selectedItem != null) {
            key(selectedItem.id) {
                OverlayTextBox(
                    item = selectedItem,
                    pageIndex = pageIndex,
                    pageCount = pageCount,
                    crossPageAxis = crossPageAxis,
                    metrics = metrics,
                    editable = editable,
                    selected = true,
                    onSelect = { onSelectItem(selectedItem.id) },
                    onEdit = { onEditTextNote(pageIndex, selectedItem) },
                    onDuplicate = { onDuplicateText(pageIndex, selectedItem) },
                    onUpdate = { updated -> onUpdateTextNote(pageIndex, updated) },
                    onMoveToPage = onMoveTextToPage?.let { mover ->
                        { targetPage, moved -> mover(pageIndex, targetPage, moved) }
                    },
                    onDelete = {
                        onSelectItem(null)
                        onDeleteTextNote(pageIndex, selectedItem.id)
                    }
                )
            }
        }
    }
}

// =========================================================================
// 3. Bağımsız Çalışma Bandı Katmanı
// =========================================================================
@Composable
fun PageTapeOverlayLayer(
    pageIndex: Int,
    pageCount: Int,
    crossPageAxis: CrossPageAxis,
    editMode: OverlayEditMode,
    studyTapes: List<StudyTapeItem>,
    selectedItemId: Long?,
    revealedTapeIds: Set<Long>,
    onToggleTapeReveal: (Long) -> Unit,
    onSelectItem: (Long?) -> Unit,
    onDuplicateTape: (pageIndex: Int, item: StudyTapeItem) -> Unit,
    onUpdateStudyTape: (pageIndex: Int, item: StudyTapeItem) -> Unit,
    onMoveTapeToPage: ((fromPage: Int, toPage: Int, movedItem: StudyTapeItem) -> Unit)? = null,
    onDeleteStudyTape: (pageIndex: Int, id: Long) -> Unit,
    pageMargin: PageMarginConfig = PageMarginConfig.NONE,
    modifier: Modifier = Modifier
) {
    if (studyTapes.isEmpty()) return
    BoxWithConstraints(modifier = modifier) {
        val density = LocalDensity.current
        val expW = with(density) { maxWidth.toPx().coerceAtLeast(1f) }
        val expH = with(density) { maxHeight.toPx().coerceAtLeast(1f) }
        val metrics = PageMarginTransform.canvasMetrics(expW, expH, pageMargin)

        val selectedItem = if (editMode == OverlayEditMode.EDIT_TAPE && selectedItemId != null) {
            studyTapes.firstOrNull { it.id == selectedItemId }
        } else null

        Box(modifier = Modifier.fillMaxSize().clipToBounds()) {
            studyTapes.forEach { tape ->
                if (tape.id == selectedItem?.id) return@forEach
                key(tape.id) {
                    OverlayStudyTapeBox(
                        item = tape,
                        pageIndex = pageIndex,
                        pageCount = pageCount,
                        crossPageAxis = crossPageAxis,
                        metrics = metrics,
                        editMode = editMode,
                        selected = false,
                        isRevealed = tape.id in revealedTapeIds,
                        onToggleReveal = { onToggleTapeReveal(tape.id) },
                        onSelect = { onSelectItem(tape.id) },
                        onDuplicate = { onDuplicateTape(pageIndex, tape) },
                        onUpdate = { updated -> onUpdateStudyTape(pageIndex, updated) },
                        onMoveToPage = onMoveTapeToPage?.let { mover ->
                            { targetPage, moved -> mover(pageIndex, targetPage, moved) }
                        },
                        onDelete = {
                            onSelectItem(null)
                            onDeleteStudyTape(pageIndex, tape.id)
                        }
                    )
                }
            }
        }

        if (selectedItem != null) {
            key(selectedItem.id) {
                OverlayStudyTapeBox(
                    item = selectedItem,
                    pageIndex = pageIndex,
                    pageCount = pageCount,
                    crossPageAxis = crossPageAxis,
                    metrics = metrics,
                    editMode = editMode,
                    selected = true,
                    isRevealed = selectedItem.id in revealedTapeIds,
                    onToggleReveal = { onToggleTapeReveal(selectedItem.id) },
                    onSelect = { onSelectItem(selectedItem.id) },
                    onDuplicate = { onDuplicateTape(pageIndex, selectedItem) },
                    onUpdate = { updated -> onUpdateStudyTape(pageIndex, updated) },
                    onMoveToPage = onMoveTapeToPage?.let { mover ->
                        { targetPage, moved -> mover(pageIndex, targetPage, moved) }
                    },
                    onDelete = {
                        onSelectItem(null)
                        onDeleteStudyTape(pageIndex, selectedItem.id)
                    }
                )
            }
        }
    }
}

// =========================================================================
// Görsel Kutusu
// =========================================================================
private data class PinchGestureRef(
    val span: Float,
    val angleRad: Double,
    val mid: Offset,
    val state: ImageLiveTransform
)

private data class CornerResizeSession(
    val startRect: ImageRectPx,
    val rotationDeg: Float,
    val corner: ImageResizeCorner,
    val grabOffset: Offset,
    val aspect: Float
)

@Composable
private fun OverlayImageBox(
    item: ImageNoteItem,
    pageIndex: Int,
    pageCount: Int,
    crossPageAxis: CrossPageAxis,
    metrics: MarginCanvasMetrics,
    pageCoordsProvider: () -> LayoutCoordinates?,
    editable: Boolean,
    selected: Boolean,
    onSelect: () -> Unit,
    onEditCrop: () -> Unit,
    onDuplicate: () -> Unit,
    onUpdate: (ImageNoteItem) -> Unit,
    onMoveToPage: ((targetPage: Int, movedItem: ImageNoteItem) -> Unit)?,
    onDelete: () -> Unit
) {
    val expW = metrics.expW
    val expH = metrics.expH
    val pdfW = metrics.pdfW
    val pdfH = metrics.pdfH
    val originX = metrics.pdfOriginX
    val originY = metrics.pdfOriginY

    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val padPx = with(density) { HANDLE_PAD_DP.toPx() }
    val knobGapPx = with(density) { ROTATE_KNOB_GAP_DP.toPx() }
    val magThresholdPx = with(density) { 68.dp.toPx() }
    val minVisiblePx = with(density) { 36.dp.toPx() }

    val minW = pdfW * 0.08f
    val minH = pdfH * 0.05f
    val maxW = expW * 2.0f
    val maxH = expH * 2.0f

    var bitmap by remember(item.filePath, item.cropLeft, item.cropTop, item.cropRight, item.cropBottom) {
        mutableStateOf<Bitmap?>(null)
    }
    LaunchedEffect(item.filePath, item.cropLeft, item.cropTop, item.cropRight, item.cropBottom) {
        bitmap = withContext(Dispatchers.IO) { loadCroppedOverlayBitmap(item) }
    }

    val aspect = resolveImageAspectRatio(bitmap, item, pdfW, pdfH)
    val savedW = (item.widthNorm * pdfW).coerceAtLeast(1f)
    val savedH = (item.heightNorm * pdfH).coerceAtLeast(1f)
    val (baseW, baseH) = computeProportionalImageSize(savedW, aspect, minW, minH, maxW, maxH)
    val baseX = originX + item.xNorm * pdfW + (savedW - baseW) * 0.5f
    val baseY = originY + item.yNorm * pdfH + (savedH - baseH) * 0.5f
    val baseTransform = ImageLiveTransform(
        x = baseX,
        y = baseY,
        width = baseW,
        height = baseH,
        rotationDeg = normalizeAngleDeg(item.rotationDeg)
    )

    var liveTransform by remember(item.id) { mutableStateOf<ImageLiveTransform?>(null) }
    var magneticPull by remember(item.id) { mutableStateOf<MagneticEdgePull?>(null) }
    var contentCenterRoot by remember(item.id) { mutableStateOf(Offset.Zero) }
    var bodyCoords by remember(item.id) { mutableStateOf<LayoutCoordinates?>(null) }
    var wasSnapped by remember(item.id) { mutableStateOf(false) }
    var activeCornerSession by remember(item.id) { mutableStateOf<CornerResizeSession?>(null) }

    val isInteracting = liveTransform != null
    val activeTransform = liveTransform ?: baseTransform
    val liveW = activeTransform.width
    val liveH = activeTransform.height
    val (minX, maxX) = computeLooseImageAxisBounds(liveW, expW, minVisibleDpPx = minVisiblePx)
    val (minY, maxY) = computeLooseImageAxisBounds(liveH, expH, minVisibleDpPx = minVisiblePx)

    val canPrev = onMoveToPage != null && pageIndex > 0
    val canNext = onMoveToPage != null && pageIndex < pageCount - 1

    // Pasif gösterimde dışarıda kalan kenar boşluğu görsellerini coerce etmeden kendi konumunda koru
    val liveX = if (!isInteracting) {
        activeTransform.x
    } else when {
        crossPageAxis == CrossPageAxis.HORIZONTAL && canPrev && activeTransform.x < minX ->
            minX + ((activeTransform.x - minX) * 0.24f).coerceAtLeast(-22f)
        crossPageAxis == CrossPageAxis.HORIZONTAL && canNext && activeTransform.x > maxX ->
            maxX + ((activeTransform.x - maxX) * 0.24f).coerceAtMost(22f)
        else -> activeTransform.x.coerceIn(minX, maxX)
    }
    val liveY = if (!isInteracting) {
        activeTransform.y
    } else when {
        crossPageAxis == CrossPageAxis.VERTICAL && canPrev && activeTransform.y < minY ->
            minY + ((activeTransform.y - minY) * 0.24f).coerceAtLeast(-22f)
        crossPageAxis == CrossPageAxis.VERTICAL && canNext && activeTransform.y > maxY ->
            maxY + ((activeTransform.y - maxY) * 0.24f).coerceAtMost(22f)
        else -> activeTransform.y.coerceIn(minY, maxY)
    }
    val liveRot = normalizeAngleDeg(activeTransform.rotationDeg)
    val centerX = liveX + liveW * 0.5f
    val centerY = liveY + liveH * 0.5f

    val isVisibleInCanvas = isInteracting || isRotatedBoxVisibleInCanvas(
        centerX = centerX,
        centerY = centerY,
        width = liveW,
        height = liveH,
        rotationDeg = liveRot,
        canvasW = expW,
        canvasH = expH
    )

    DisposableEffect(selected, item.id, isVisibleInCanvas) {
        if (!isVisibleInCanvas && selected) {
            OverlayGestureState.clearSelectionBounds(item.id)
        }
        onDispose { if (selected) OverlayGestureState.clearSelectionBounds(item.id) }
    }

    if (!isVisibleInCanvas) return

    val latestItem by rememberUpdatedState(item)
    val latestOnUpdate by rememberUpdatedState(onUpdate)
    val latestOnMove by rememberUpdatedState(onMoveToPage)
    val latestAxis by rememberUpdatedState(crossPageAxis)
    val latestAspect by rememberUpdatedState(aspect)
    val latestBaseTransform by rememberUpdatedState(baseTransform)
    val latestPageCoordsProvider by rememberUpdatedState(pageCoordsProvider)

    fun toPagePos(localPos: Offset): Offset? {
        val pageC = latestPageCoordsProvider()
        val bodyC = bodyCoords
        if (pageC != null && bodyC != null && pageC.isAttached && bodyC.isAttached) {
            return pageC.localPositionOf(bodyC, localPos)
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

    val bodyGestureMod = if (editable) {
        Modifier.pointerInput(item.id, expW, expH, pdfW, pdfH, originX, originY, pageIndex, pageCount) {
            awaitEachGesture {
                val firstDown = awaitFirstDown(requireUnconsumed = false)
                firstDown.consume()
                onSelect()

                val startBase = latestBaseTransform
                val downRoot = toRootPos(firstDown.position) ?: firstDown.position
                val slop = viewConfiguration.touchSlop

                var moved = false
                var usedMulti = false
                var readyTicked = false
                var singleAnchorPage: Offset? = null
                var pinchRef: PinchGestureRef? = null
                var current = startBase

                do {
                    val ev = awaitPointerEvent()
                    val pressed = ev.changes.filter { it.pressed }
                    val countChanged = ev.changes.any { it.pressed != it.previousPressed }

                    if (pressed.size >= 2) {
                        usedMulti = true
                        moved = true
                        magneticPull = null
                        readyTicked = false

                        val p0 = toPagePos(pressed[0].position)
                        val p1 = toPagePos(pressed[1].position)
                        if (p0 != null && p1 != null) {
                            val span = hypot(p1.x - p0.x, p1.y - p0.y)
                            val angle = atan2((p1.y - p0.y).toDouble(), (p1.x - p0.x).toDouble())
                            val mid = Offset((p0.x + p1.x) * 0.5f, (p0.y + p1.y) * 0.5f)
                            if (pinchRef == null || countChanged) {
                                pinchRef = PinchGestureRef(
                                    span = span.coerceAtLeast(16f),
                                    angleRad = angle,
                                    mid = mid,
                                    state = current
                                )
                            } else {
                                val ref = pinchRef!!
                                val zoomFactor = (span / ref.span).coerceIn(0.1f, 10f)
                                val angleDeltaDeg = Math.toDegrees(angle - ref.angleRad).toFloat()
                                val panDelta = mid - ref.mid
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
                                val (loX, hiX) = computeLooseImageAxisBounds(nw, expW, minVisibleDpPx = minVisiblePx)
                                val (loY, hiY) = computeLooseImageAxisBounds(nh, expH, minVisibleDpPx = minVisiblePx)
                                val nx = (refCx + panDelta.x - nw * 0.5f).coerceIn(loX, hiX)
                                val ny = (refCy + panDelta.y - nh * 0.5f).coerceIn(loY, hiY)
                                current = ImageLiveTransform(
                                    x = nx,
                                    y = ny,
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
                            singleAnchorPage = toPagePos(ch.position)
                        }
                        if (!countChanged && moved) {
                            val curPage = toPagePos(ch.position)
                            val anchor = singleAnchorPage ?: curPage.also { singleAnchorPage = it }
                            if (curPage != null && anchor != null) {
                                val delta = curPage - anchor
                                val rawX = startBase.x + delta.x
                                val rawY = startBase.y + delta.y
                                val pull = computeImageMagneticPull(
                                    axis = latestAxis,
                                    rawX = rawX,
                                    rawY = rawY,
                                    itemW = startBase.width,
                                    itemH = startBase.height,
                                    pageW = expW,
                                    pageH = expH,
                                    canPrev = latestOnMove != null && pageIndex > 0,
                                    canNext = latestOnMove != null && pageIndex < pageCount - 1,
                                    thresholdPx = magThresholdPx
                                )
                                magneticPull = pull
                                val isReady = pull != null && pull.progress >= MAGNETIC_RELEASE_THRESHOLD
                                if (isReady && !readyTicked) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                }
                                readyTicked = isReady

                                val (loX, hiX) = computeLooseImageAxisBounds(startBase.width, expW, minVisibleDpPx = minVisiblePx)
                                val (loY, hiY) = computeLooseImageAxisBounds(startBase.height, expH, minVisibleDpPx = minVisiblePx)
                                val allowOverX = latestAxis == CrossPageAxis.HORIZONTAL &&
                                        ((latestOnMove != null && pageIndex > 0 && rawX < loX) ||
                                                (latestOnMove != null && pageIndex < pageCount - 1 && rawX > hiX))
                                val allowOverY = latestAxis == CrossPageAxis.VERTICAL &&
                                        ((latestOnMove != null && pageIndex > 0 && rawY < loY) ||
                                                (latestOnMove != null && pageIndex < pageCount - 1 && rawY > hiY))

                                current = startBase.copy(
                                    x = if (allowOverX) rawX else rawX.coerceIn(loX, hiX),
                                    y = if (allowOverY) rawY else rawY.coerceIn(loY, hiY)
                                )
                                liveTransform = current
                            }
                        }
                        ch.consume()
                    }
                } while (ev.changes.any { it.pressed })

                if (moved) {
                    val cur = latestItem
                    val finalW = current.width
                    val finalH = current.height
                    val finalRot = snapCardinalAngle(current.rotationDeg).first
                    val newW = finalW / pdfW
                    val newH = finalH / pdfH

                    val pullNow = magneticPull
                    val mover = latestOnMove
                    if (pullNow != null && pullNow.progress >= MAGNETIC_RELEASE_THRESHOLD && mover != null) {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        val targetPage = pageIndex + pullNow.direction
                        val (loX, hiX) = computeLooseImageAxisBounds(finalW, expW, minVisibleDpPx = minVisiblePx)
                        val (loY, hiY) = computeLooseImageAxisBounds(finalH, expH, minVisibleDpPx = minVisiblePx)
                        val entryX = when {
                            latestAxis == CrossPageAxis.HORIZONTAL && pullNow.direction > 0 ->
                                0.03f
                            latestAxis == CrossPageAxis.HORIZONTAL && pullNow.direction < 0 ->
                                (0.97f - newW).coerceIn(-newW * 0.5f, 0.95f)
                            else -> (current.x.coerceIn(loX, hiX) - originX) / pdfW
                        }
                        val entryY = when {
                            latestAxis == CrossPageAxis.VERTICAL && pullNow.direction > 0 ->
                                0.03f
                            latestAxis == CrossPageAxis.VERTICAL && pullNow.direction < 0 ->
                                (0.97f - newH).coerceIn(-newH * 0.5f, 0.95f)
                            else -> (current.y.coerceIn(loY, hiY) - originY) / pdfH
                        }
                        liveTransform = null
                        magneticPull = null
                        mover(
                            targetPage,
                            cur.copy(
                                xNorm = entryX,
                                yNorm = entryY,
                                widthNorm = newW,
                                heightNorm = newH,
                                rotationDeg = finalRot
                            )
                        )
                    } else {
                        val (loX, hiX) = computeLooseImageAxisBounds(finalW, expW, minVisibleDpPx = minVisiblePx)
                        val (loY, hiY) = computeLooseImageAxisBounds(finalH, expH, minVisibleDpPx = minVisiblePx)
                        val nx = (current.x.coerceIn(loX, hiX) - originX) / pdfW
                        val ny = (current.y.coerceIn(loY, hiY) - originY) / pdfH
                        liveTransform = null
                        magneticPull = null
                        latestOnUpdate(
                            cur.copy(
                                xNorm = nx,
                                yNorm = ny,
                                widthNorm = newW,
                                heightNorm = newH,
                                rotationDeg = finalRot
                            )
                        )
                    }
                } else {
                    liveTransform = null
                    magneticPull = null
                }
            }
        }
    } else Modifier

    Box(
        modifier = Modifier
            .offset { IntOffset((centerX - outerW * 0.5f).roundToInt(), (centerY - outerH * 0.5f).roundToInt()) }
            .unboundedExactSize(outerW, outerH)
            .onGloballyPositioned { coords ->
                if (selected) OverlayGestureState.updateSelectionBounds(item.id, coords.boundsInRoot())
            }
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
                    else if (editable) Modifier.border(1.dp, Color.White.copy(alpha = 0.30f), RoundedCornerShape(4.dp))
                    else Modifier
                )
                .then(bodyGestureMod)
        ) {
            val bmp = bitmap
            if (bmp != null) {
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = "Eklenen görsel",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize().alpha(item.opacity.coerceIn(0.15f, 1f))
                )
            } else {
                Box(modifier = Modifier.fillMaxSize().background(Color(0x6622242C)), contentAlignment = Alignment.Center) {
                    Text("Görsel", color = Color.White, fontSize = 11.sp)
                }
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
                    containerCoordsProvider = pageCoordsProvider,
                    onResizeStart = { downPagePos ->
                        val start = liveTransform ?: latestBaseTransform
                        val startRect = ImageRectPx(start.x, start.y, start.width, start.height)
                        val startCenter = Offset(startRect.x + startRect.width * 0.5f, startRect.y + startRect.height * 0.5f)
                        val startCornerPos = startCenter + rotateLocalDeltaToParent(
                            Offset(corner.sx * startRect.width * 0.5f, corner.sy * startRect.height * 0.5f),
                            start.rotationDeg
                        )
                        activeCornerSession = CornerResizeSession(
                            startRect = startRect,
                            rotationDeg = start.rotationDeg,
                            corner = corner,
                            grabOffset = downPagePos - startCornerPos,
                            aspect = latestAspect
                        )
                    },
                    onResizeMove = { curPagePos ->
                        val session = activeCornerSession ?: return@ImageCornerResizeHandle
                        val resized = computeCornerResizeRect(
                            startRect = session.startRect,
                            rotationDeg = session.rotationDeg,
                            corner = session.corner,
                            draggedCornerPos = curPagePos - session.grabOffset,
                            aspectRatio = session.aspect,
                            minWidthPx = minW,
                            minHeightPx = minH,
                            maxWidthPx = maxW,
                            maxHeightPx = maxH
                        )
                        val (loX, hiX) = computeLooseImageAxisBounds(resized.width, expW, minVisibleDpPx = minVisiblePx)
                        val (loY, hiY) = computeLooseImageAxisBounds(resized.height, expH, minVisibleDpPx = minVisiblePx)
                        liveTransform = ImageLiveTransform(
                            x = resized.x.coerceIn(loX, hiX),
                            y = resized.y.coerceIn(loY, hiY),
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
                            val (loX, hiX) = computeLooseImageAxisBounds(finalT.width, expW, minVisibleDpPx = minVisiblePx)
                            val (loY, hiY) = computeLooseImageAxisBounds(finalT.height, expH, minVisibleDpPx = minVisiblePx)
                            latestOnUpdate(
                                latestItem.copy(
                                    xNorm = (finalT.x.coerceIn(loX, hiX) - originX) / pdfW,
                                    yNorm = (finalT.y.coerceIn(loY, hiY) - originY) / pdfH,
                                    widthNorm = finalT.width / pdfW,
                                    heightNorm = finalT.height / pdfH,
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
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 6.dp)
                    .wrapContentWidth(unbounded = true)
            ) {
                MiniHandleButton("✂ Kırp", bg = Color(0xE61565C0)) { onEditCrop() }
                MiniHandleButton("⧉", bg = Color(0xE637474F)) { onDuplicate() }
                MiniHandleButton("✕", bg = Color(0xE6C62828)) { onDelete() }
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

            magneticPull?.let { pull ->
                MagneticTransferPill(
                    targetPageNumber = pageIndex + pull.direction + 1,
                    progress = pull.progress,
                    modifier = Modifier.align(Alignment.Center)
                )
            }
        }
    }
}

// =========================================================================
// Metin Kutusu
// =========================================================================
@Composable
private fun OverlayTextBox(
    item: TextNoteItem,
    pageIndex: Int,
    pageCount: Int,
    crossPageAxis: CrossPageAxis,
    metrics: MarginCanvasMetrics,
    editable: Boolean,
    selected: Boolean,
    onSelect: () -> Unit,
    onEdit: () -> Unit,
    onDuplicate: () -> Unit,
    onUpdate: (TextNoteItem) -> Unit,
    onMoveToPage: ((targetPage: Int, movedItem: TextNoteItem) -> Unit)?,
    onDelete: () -> Unit
) {
    val expW = metrics.expW
    val expH = metrics.expH
    val pdfW = metrics.pdfW
    val pdfH = metrics.pdfH
    val originX = metrics.pdfOriginX
    val originY = metrics.pdfOriginY

    val context = LocalContext.current
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val padPx = with(density) { HANDLE_PAD_DP.toPx() }
    val knobGapPx = with(density) { ROTATE_KNOB_GAP_DP.toPx() }
    val magThresholdPx = with(density) { 68.dp.toPx() }

    val latestItem by rememberUpdatedState(item)
    val latestOnUpdate by rememberUpdatedState(onUpdate)
    val latestOnMove by rememberUpdatedState(onMoveToPage)
    val latestAxis by rememberUpdatedState(crossPageAxis)

    var dragDx by remember(item.id) { mutableFloatStateOf(0f) }
    var dragDy by remember(item.id) { mutableFloatStateOf(0f) }
    var resizeDw by remember(item.id) { mutableFloatStateOf(0f) }
    var pinchScale by remember(item.id) { mutableFloatStateOf(1f) }
    var rotDelta by remember(item.id) { mutableFloatStateOf(0f) }
    var measuredH by remember(item.id) { mutableFloatStateOf(64f) }
    var contentCenterRoot by remember(item.id) { mutableStateOf(Offset.Zero) }
    var magneticPull by remember(item.id) { mutableStateOf<MagneticEdgePull?>(null) }
    var wasSnapped by remember(item.id) { mutableStateOf(false) }
    var lastTapMs by remember(item.id) { mutableLongStateOf(0L) }

    val isInteracting = dragDx != 0f || dragDy != 0f || resizeDw != 0f || pinchScale != 1f || rotDelta != 0f
    val minBoxW = pdfW * 0.14f
    val maxBoxW = expW * 0.94f
    val liveW = ((item.widthNorm * pdfW + resizeDw) * pinchScale).coerceIn(minBoxW, maxBoxW.coerceAtLeast(minBoxW))
    val liveH = measuredH.coerceAtLeast(28f)
    val rawX = originX + item.xNorm * pdfW + dragDx
    val rawY = originY + item.yNorm * pdfH + dragDy

    val canPrev = onMoveToPage != null && pageIndex > 0
    val canNext = onMoveToPage != null && pageIndex < pageCount - 1

    // Pasif gösterimde dışarıda kalan kenar boşluğu metinlerini coerce etmeden koru
    val liveX = if (!isInteracting) {
        rawX
    } else when {
        crossPageAxis == CrossPageAxis.HORIZONTAL && canPrev && rawX < 0f -> (rawX * 0.24f).coerceAtLeast(-22f)
        crossPageAxis == CrossPageAxis.HORIZONTAL && canNext && rawX + liveW > expW ->
            (expW - liveW) + ((rawX + liveW - expW) * 0.24f).coerceAtMost(22f)
        else -> rawX.coerceIn(0f, (expW - liveW).coerceAtLeast(0f))
    }
    val liveY = if (!isInteracting) {
        rawY
    } else when {
        crossPageAxis == CrossPageAxis.VERTICAL && canPrev && rawY < 0f -> (rawY * 0.24f).coerceAtLeast(-22f)
        crossPageAxis == CrossPageAxis.VERTICAL && canNext && rawY + liveH > expH ->
            (expH - liveH).coerceAtLeast(0f) + ((rawY + liveH - expH) * 0.24f).coerceAtMost(22f)
        else -> rawY.coerceIn(0f, (expH - 28f).coerceAtLeast(0f))
    }
    val liveRot = normalizeAngleDeg(item.rotationDeg + rotDelta)
    val latestLiveRot by rememberUpdatedState(liveRot)

    val centerX = liveX + liveW * 0.5f
    val centerY = liveY + liveH * 0.5f
    val estimatedVisH = max(
        liveH,
        (item.fontSizeNorm * pdfW * 1.45f * (item.text.count { it == '\n' } + 1)).coerceAtLeast(28f)
    )
    val isVisibleInCanvas = isInteracting || isRotatedBoxVisibleInCanvas(
        centerX = centerX,
        centerY = liveY + estimatedVisH * 0.5f,
        width = liveW,
        height = estimatedVisH,
        rotationDeg = liveRot,
        canvasW = expW,
        canvasH = expH
    )

    DisposableEffect(selected, item.id, isVisibleInCanvas) {
        if (!isVisibleInCanvas && selected) {
            OverlayGestureState.clearSelectionBounds(item.id)
        }
        onDispose { if (selected) OverlayGestureState.clearSelectionBounds(item.id) }
    }

    if (!isVisibleInCanvas) return

    val rad = Math.toRadians(liveRot.toDouble())
    val cosR = cos(rad).toFloat()
    val sinR = sin(rad).toFloat()
    val rotBoundW = abs(liveW * cosR) + abs(liveH * sinR)
    val rotBoundH = abs(liveW * sinR) + abs(liveH * cosR)
    val outerW = rotBoundW + padPx * 2f
    val outerH = rotBoundH + padPx * 2f

    val liveFontPx = (item.fontSizeNorm * pinchScale * pdfW).coerceIn(9f, 110f)
    val fontSizeSp = with(density) { liveFontPx.toSp() }
    val fontFamily = remember(item.fontId) { CustomFontStore.resolveComposeFontFamily(context, item.fontId) }

    val bodyGestureMod = if (editable) {
        Modifier.pointerInput(item.id, expW, expH, pdfW, pdfH, originX, originY, pageIndex, pageCount) {
            awaitEachGesture {
                val firstDown = awaitFirstDown(requireUnconsumed = false)
                firstDown.consume()
                onSelect()

                var moved = false
                var usedMulti = false
                var readyTicked = false
                val startPos = firstDown.position
                val slop = viewConfiguration.touchSlop

                do {
                    val ev = awaitPointerEvent()
                    val pressed = ev.changes.filter { it.pressed }
                    val countChanged = ev.changes.any { it.pressed != it.previousPressed }

                    if (pressed.size >= 2) {
                        usedMulti = true; moved = true; magneticPull = null; readyTicked = false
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

                            val cur = latestItem
                            val cw = (cur.widthNorm * pdfW).coerceIn(minBoxW, maxBoxW.coerceAtLeast(minBoxW))
                            val rx = originX + cur.xNorm * pdfW + dragDx
                            val ry = originY + cur.yNorm * pdfH + dragDy

                            val pull = computeMagneticPull(
                                axis = latestAxis,
                                rawX = rx,
                                rawY = ry,
                                itemW = cw,
                                itemH = measuredH,
                                pageW = expW,
                                pageH = expH,
                                canPrev = latestOnMove != null && pageIndex > 0,
                                canNext = latestOnMove != null && pageIndex < pageCount - 1,
                                thresholdPx = magThresholdPx
                            )
                            magneticPull = pull
                            val isReady = pull != null && pull.progress >= MAGNETIC_RELEASE_THRESHOLD
                            if (isReady && !readyTicked) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                            readyTicked = isReady
                        }
                        ch.consume()
                    }
                } while (ev.changes.any { it.pressed })

                if (!moved && !usedMulti) {
                    val now = System.currentTimeMillis()
                    if (now - lastTapMs < 320L) {
                        lastTapMs = 0L
                        onEdit()
                    } else {
                        lastTapMs = now
                    }
                } else if (moved) {
                    val cur = latestItem
                    val maxWNorm = (maxBoxW / pdfW).coerceAtLeast(0.14f)
                    val newW = (cur.widthNorm * pinchScale).coerceIn(0.14f, maxWNorm)
                    val newWPx = newW * pdfW
                    val newFs = (cur.fontSizeNorm * pinchScale).coerceIn(0.012f, 0.075f)
                    val finalRot = snapCardinalAngle(cur.rotationDeg + rotDelta).first
                    val rx = originX + cur.xNorm * pdfW + dragDx
                    val ry = originY + cur.yNorm * pdfH + dragDy

                    val pullNow = magneticPull
                    val mover = latestOnMove
                    if (pullNow != null && pullNow.progress >= MAGNETIC_RELEASE_THRESHOLD && mover != null) {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        val targetPage = pageIndex + pullNow.direction
                        val clampedRxPdf = (rx.coerceIn(0f, (expW - newWPx).coerceAtLeast(0f)) - originX) / pdfW
                        val clampedRyPdf = (ry.coerceIn(0f, (expH - 28f).coerceAtLeast(0f)) - originY) / pdfH
                        val entryX = when {
                            latestAxis == CrossPageAxis.HORIZONTAL && pullNow.direction > 0 -> 0.03f
                            latestAxis == CrossPageAxis.HORIZONTAL && pullNow.direction < 0 -> (0.97f - newW).coerceAtLeast(0.02f)
                            else -> clampedRxPdf
                        }
                        val entryY = when {
                            latestAxis == CrossPageAxis.VERTICAL && pullNow.direction > 0 -> 0.04f
                            latestAxis == CrossPageAxis.VERTICAL && pullNow.direction < 0 -> (0.95f - (measuredH / pdfH)).coerceIn(0.04f, 0.88f)
                            else -> clampedRyPdf
                        }
                        dragDx = 0f; dragDy = 0f; pinchScale = 1f; rotDelta = 0f; magneticPull = null
                        mover(targetPage, cur.copy(xNorm = entryX, yNorm = entryY, widthNorm = newW, fontSizeNorm = newFs, rotationDeg = finalRot))
                    } else {
                        val clampedRx = rx.coerceIn(0f, (expW - newWPx).coerceAtLeast(0f))
                        val clampedRy = ry.coerceIn(0f, (expH - 28f).coerceAtLeast(0f))
                        val nx = (clampedRx - originX) / pdfW
                        val ny = (clampedRy - originY) / pdfH
                        dragDx = 0f; dragDy = 0f; pinchScale = 1f; rotDelta = 0f; magneticPull = null
                        latestOnUpdate(cur.copy(xNorm = nx, yNorm = ny, widthNorm = newW, fontSizeNorm = newFs, rotationDeg = finalRot))
                    }
                }
                magneticPull = null
            }
        }
    } else Modifier

    Box(
        modifier = Modifier
            .offset { IntOffset((centerX - outerW * 0.5f).roundToInt(), (centerY - outerH * 0.5f).roundToInt()) }
            .size(with(density) { outerW.toDp() }, with(density) { outerH.toDp() })
            .onGloballyPositioned { coords ->
                if (selected) OverlayGestureState.updateSelectionBounds(item.id, coords.boundsInRoot())
            }
    ) {
        val bgColor = if (item.bgColorArgb != 0) Color(item.bgColorArgb) else Color.Transparent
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
                .background(bgColor)
                .then(
                    if (selected) Modifier.border(2.dp, Color(0xFF40C4FF), RoundedCornerShape(6.dp))
                    else if (editable) Modifier.border(1.dp, Color.White.copy(alpha = 0.28f), RoundedCornerShape(6.dp))
                    else Modifier
                )
                .then(bodyGestureMod)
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
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 6.dp)
                    .wrapContentWidth(unbounded = true)
            ) {
                MiniHandleButton("✎ Düzenle", bg = Color(0xE61E88E5)) { onEdit() }
                MiniHandleButton("⧉", bg = Color(0xE637474F)) { onDuplicate() }
                MiniHandleButton("✕", bg = Color(0xE6C62828)) { onDelete() }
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
                    val maxWNorm = (maxBoxW / pdfW).coerceAtLeast(0.14f)
                    val newW = ((cur.widthNorm * pdfW + resizeDw) / pdfW).coerceIn(0.14f, maxWNorm)
                    resizeDw = 0f
                    latestOnUpdate(cur.copy(widthNorm = newW))
                },
                modifier = Modifier
                    .align(Alignment.Center)
                    .offset { IntOffset(crOffX, crOffY) }
            )

            magneticPull?.let { pull ->
                MagneticTransferPill(
                    targetPageNumber = pageIndex + pull.direction + 1,
                    progress = pull.progress,
                    modifier = Modifier.align(Alignment.Center)
                )
            }
        }
    }
}

// =========================================================================
// Çalışma Bandı Kutusu (%35–%100 Ayarlanabilir Opaklık, Varsayılan %100 Opak)
// =========================================================================
@Composable
private fun OverlayStudyTapeBox(
    item: StudyTapeItem,
    pageIndex: Int,
    pageCount: Int,
    crossPageAxis: CrossPageAxis,
    metrics: MarginCanvasMetrics,
    editMode: OverlayEditMode,
    selected: Boolean,
    isRevealed: Boolean,
    onToggleReveal: () -> Unit,
    onSelect: () -> Unit,
    onDuplicate: () -> Unit,
    onUpdate: (StudyTapeItem) -> Unit,
    onMoveToPage: ((targetPage: Int, movedItem: StudyTapeItem) -> Unit)?,
    onDelete: () -> Unit
) {
    val expW = metrics.expW
    val expH = metrics.expH
    val pdfW = metrics.pdfW
    val pdfH = metrics.pdfH
    val originX = metrics.pdfOriginX
    val originY = metrics.pdfOriginY

    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val padPx = with(density) { HANDLE_PAD_DP.toPx() }
    val knobGapPx = with(density) { ROTATE_KNOB_GAP_DP.toPx() }
    val magThresholdPx = with(density) { 68.dp.toPx() }

    val latestItem by rememberUpdatedState(item)
    val latestOnUpdate by rememberUpdatedState(onUpdate)
    val latestOnMove by rememberUpdatedState(onMoveToPage)
    val latestAxis by rememberUpdatedState(crossPageAxis)

    var dragDx by remember(item.id) { mutableFloatStateOf(0f) }
    var dragDy by remember(item.id) { mutableFloatStateOf(0f) }
    var resizeDw by remember(item.id) { mutableFloatStateOf(0f) }
    var resizeDh by remember(item.id) { mutableFloatStateOf(0f) }
    var pinchScale by remember(item.id) { mutableFloatStateOf(1f) }
    var rotDelta by remember(item.id) { mutableFloatStateOf(0f) }
    var contentCenterRoot by remember(item.id) { mutableStateOf(Offset.Zero) }
    var magneticPull by remember(item.id) { mutableStateOf<MagneticEdgePull?>(null) }
    var wasSnapped by remember(item.id) { mutableStateOf(false) }

    val isInteracting = dragDx != 0f || dragDy != 0f || resizeDw != 0f || resizeDh != 0f || pinchScale != 1f || rotDelta != 0f
    val minTapeW = pdfW * 0.05f
    val maxTapeW = expW * 0.98f
    val minTapeH = pdfH * 0.022f
    val maxTapeH = expH * 0.98f
    val liveW = ((item.widthNorm * pdfW + resizeDw) * pinchScale).coerceIn(minTapeW, maxTapeW.coerceAtLeast(minTapeW))
    val liveH = ((item.heightNorm * pdfH + resizeDh) * pinchScale).coerceIn(minTapeH, maxTapeH.coerceAtLeast(minTapeH))
    val rawX = originX + item.xNorm * pdfW + dragDx
    val rawY = originY + item.yNorm * pdfH + dragDy

    val canPrev = onMoveToPage != null && pageIndex > 0
    val canNext = onMoveToPage != null && pageIndex < pageCount - 1

    // Pasif gösterimde dışarıda kalan bantları coerce etmeden kendi konumunda koru
    val liveX = if (!isInteracting) {
        rawX
    } else when {
        crossPageAxis == CrossPageAxis.HORIZONTAL && canPrev && rawX < 0f -> (rawX * 0.24f).coerceAtLeast(-22f)
        crossPageAxis == CrossPageAxis.HORIZONTAL && canNext && rawX + liveW > expW ->
            (expW - liveW) + ((rawX + liveW - expW) * 0.24f).coerceAtMost(22f)
        else -> rawX.coerceIn(0f, (expW - liveW).coerceAtLeast(0f))
    }
    val liveY = if (!isInteracting) {
        rawY
    } else when {
        crossPageAxis == CrossPageAxis.VERTICAL && canPrev && rawY < 0f -> (rawY * 0.24f).coerceAtLeast(-22f)
        crossPageAxis == CrossPageAxis.VERTICAL && canNext && rawY + liveH > expH ->
            (expH - liveH) + ((rawY + liveH - expH) * 0.24f).coerceAtMost(22f)
        else -> rawY.coerceIn(0f, (expH - liveH).coerceAtLeast(0f))
    }
    val liveRot = normalizeAngleDeg(item.rotationDeg + rotDelta)
    val latestLiveRot by rememberUpdatedState(liveRot)

    val centerX = liveX + liveW * 0.5f
    val centerY = liveY + liveH * 0.5f
    val isVisibleInCanvas = isInteracting || isRotatedBoxVisibleInCanvas(
        centerX = centerX,
        centerY = centerY,
        width = liveW,
        height = liveH,
        rotationDeg = liveRot,
        canvasW = expW,
        canvasH = expH
    )

    DisposableEffect(selected, item.id, isVisibleInCanvas) {
        if (!isVisibleInCanvas && selected) {
            OverlayGestureState.clearSelectionBounds(item.id)
        }
        onDispose { if (selected) OverlayGestureState.clearSelectionBounds(item.id) }
    }

    if (!isVisibleInCanvas) return

    val rad = Math.toRadians(liveRot.toDouble())
    val cosR = cos(rad).toFloat()
    val sinR = sin(rad).toFloat()
    val rotBoundW = abs(liveW * cosR) + abs(liveH * sinR)
    val rotBoundH = abs(liveW * sinR) + abs(liveH * cosR)
    val outerW = rotBoundW + padPx * 2f
    val outerH = rotBoundH + padPx * 2f

    val closedAlpha = item.opacity.coerceIn(0.35f, 1f)
    val tapeAlpha by animateFloatAsState(
        targetValue = when {
            isRevealed && editMode == OverlayEditMode.READ_ONLY -> 0.10f
            isRevealed -> 0.22f
            else -> closedAlpha
        },
        label = "tapeAlpha"
    )

    val editable = editMode == OverlayEditMode.EDIT_TAPE
    val bodyGestureMod = when {
        editable -> {
            Modifier.pointerInput(item.id, expW, expH, pdfW, pdfH, originX, originY, pageIndex, pageCount) {
                awaitEachGesture {
                    val firstDown = awaitFirstDown(requireUnconsumed = false)
                    firstDown.consume()
                    onSelect()

                    var moved = false
                    var usedMulti = false
                    var readyTicked = false
                    val startPos = firstDown.position
                    val slop = viewConfiguration.touchSlop

                    do {
                        val ev = awaitPointerEvent()
                        val pressed = ev.changes.filter { it.pressed }
                        val countChanged = ev.changes.any { it.pressed != it.previousPressed }
                        if (pressed.size >= 2) {
                            usedMulti = true; moved = true; magneticPull = null; readyTicked = false
                            if (!countChanged) {
                                pinchScale = (pinchScale * ev.calculateZoom()).coerceIn(0.4f, 3.5f)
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

                                val cur = latestItem
                                val cw = cur.widthNorm * pdfW
                                val chH = cur.heightNorm * pdfH
                                val rx = originX + cur.xNorm * pdfW + dragDx
                                val ry = originY + cur.yNorm * pdfH + dragDy

                                val pull = computeMagneticPull(
                                    axis = latestAxis,
                                    rawX = rx,
                                    rawY = ry,
                                    itemW = cw,
                                    itemH = chH,
                                    pageW = expW,
                                    pageH = expH,
                                    canPrev = latestOnMove != null && pageIndex > 0,
                                    canNext = latestOnMove != null && pageIndex < pageCount - 1,
                                    thresholdPx = magThresholdPx
                                )
                                magneticPull = pull
                                val isReady = pull != null && pull.progress >= MAGNETIC_RELEASE_THRESHOLD
                                if (isReady && !readyTicked) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                }
                                readyTicked = isReady
                            }
                            ch.consume()
                        }
                    } while (ev.changes.any { it.pressed })

                    if (moved) {
                        val cur = latestItem
                        val maxWNorm = (maxTapeW / pdfW).coerceAtLeast(0.05f)
                        val maxHNorm = (maxTapeH / pdfH).coerceAtLeast(0.022f)
                        val nw = (cur.widthNorm * pinchScale).coerceIn(0.05f, maxWNorm)
                        val nh = (cur.heightNorm * pinchScale).coerceIn(0.022f, maxHNorm)
                        val nwPx = nw * pdfW
                        val nhPx = nh * pdfH
                        val finalRot = snapCardinalAngle(cur.rotationDeg + rotDelta).first
                        val rx = originX + cur.xNorm * pdfW + dragDx
                        val ry = originY + cur.yNorm * pdfH + dragDy

                        val pullNow = magneticPull
                        val mover = latestOnMove
                        if (pullNow != null && pullNow.progress >= MAGNETIC_RELEASE_THRESHOLD && mover != null) {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            val targetPage = pageIndex + pullNow.direction
                            val clampedRxPdf = (rx.coerceIn(0f, (expW - nwPx).coerceAtLeast(0f)) - originX) / pdfW
                            val clampedRyPdf = (ry.coerceIn(0f, (expH - nhPx).coerceAtLeast(0f)) - originY) / pdfH
                            val entryX = when {
                                latestAxis == CrossPageAxis.HORIZONTAL && pullNow.direction > 0 -> 0.03f
                                latestAxis == CrossPageAxis.HORIZONTAL && pullNow.direction < 0 -> (0.97f - nw).coerceAtLeast(0.02f)
                                else -> clampedRxPdf
                            }
                            val entryY = when {
                                latestAxis == CrossPageAxis.VERTICAL && pullNow.direction > 0 -> 0.03f
                                latestAxis == CrossPageAxis.VERTICAL && pullNow.direction < 0 -> (0.97f - nh).coerceAtLeast(0.02f)
                                else -> clampedRyPdf
                            }
                            dragDx = 0f; dragDy = 0f; pinchScale = 1f; rotDelta = 0f; magneticPull = null
                            mover(targetPage, cur.copy(xNorm = entryX, yNorm = entryY, widthNorm = nw, heightNorm = nh, rotationDeg = finalRot))
                        } else {
                            val clampedRx = rx.coerceIn(0f, (expW - nwPx).coerceAtLeast(0f))
                            val clampedRy = ry.coerceIn(0f, (expH - nhPx).coerceAtLeast(0f))
                            val nx = (clampedRx - originX) / pdfW
                            val ny = (clampedRy - originY) / pdfH
                            dragDx = 0f; dragDy = 0f; pinchScale = 1f; rotDelta = 0f; magneticPull = null
                            latestOnUpdate(cur.copy(xNorm = nx, yNorm = ny, widthNorm = nw, heightNorm = nh, rotationDeg = finalRot))
                        }
                    } else {
                        magneticPull = null
                    }
                }
            }
        }

        editMode == OverlayEditMode.READ_ONLY -> {
            Modifier.pointerInput(item.id) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    var moved = false
                    val start = down.position
                    val slop = viewConfiguration.touchSlop
                    do {
                        val ev = awaitPointerEvent()
                        val ch = ev.changes.firstOrNull { it.id == down.id }
                        if (ch != null && ch.pressed && (ch.position - start).getDistance() > slop) moved = true
                    } while (ev.changes.any { it.id == down.id && it.pressed })
                    if (!moved) onToggleReveal()
                }
            }
        }

        else -> Modifier
    }

    Box(
        modifier = Modifier
            .offset { IntOffset((centerX - outerW * 0.5f).roundToInt(), (centerY - outerH * 0.5f).roundToInt()) }
            .size(with(density) { outerW.toDp() }, with(density) { outerH.toDp() })
            .onGloballyPositioned { coords ->
                if (selected) OverlayGestureState.updateSelectionBounds(item.id, coords.boundsInRoot())
            }
    ) {
        val tapeColor = Color(item.colorArgb)
        Canvas(
            modifier = Modifier
                .align(Alignment.Center)
                .size(with(density) { liveW.toDp() }, with(density) { liveH.toDp() })
                .onGloballyPositioned { contentCenterRoot = it.boundsInRoot().center }
                .graphicsLayer { rotationZ = liveRot }
                .clip(RoundedCornerShape(4.dp))
                .then(bodyGestureMod)
        ) {
            drawRect(color = tapeColor.copy(alpha = tapeAlpha))
            if (tapeAlpha > 0.35f) {
                val stripeColor = Color.White.copy(alpha = 0.14f)
                val step = 18f
                var x = -size.height
                while (x < size.width + size.height) {
                    drawLine(stripeColor, Offset(x, size.height), Offset(x + size.height, 0f), 4f)
                    x += step
                }
            }
            val borderStroke = if (isRevealed && !selected) {
                Stroke(width = 2.2f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 7f), 0f))
            } else {
                Stroke(width = if (selected) 3.5f else 1.5f)
            }
            drawRect(
                color = if (selected) Color.White else tapeColor.copy(alpha = 0.85f),
                style = borderStroke
            )
        }

        if (selected) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 6.dp)
                    .wrapContentWidth(unbounded = true)
            ) {
                MiniHandleButton("⧉", bg = Color(0xE637474F)) { onDuplicate() }
                MiniHandleButton("✕", bg = Color(0xE6C62828)) { onDelete() }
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

            val brOffX = (cosR * (liveW * 0.5f) - sinR * (liveH * 0.5f)).roundToInt()
            val brOffY = (sinR * (liveW * 0.5f) + cosR * (liveH * 0.5f)).roundToInt()
            CornerResizeHandle(
                color = tapeColor,
                ringColor = Color.White,
                onDrag = { dx, dy ->
                    val localD = rotateParentDeltaToLocal(Offset(dx, dy), latestLiveRot)
                    resizeDw += localD.x
                    resizeDh += localD.y
                },
                onDragEnd = {
                    val cur = latestItem
                    val maxWNorm = (maxTapeW / pdfW).coerceAtLeast(0.05f)
                    val maxHNorm = (maxTapeH / pdfH).coerceAtLeast(0.022f)
                    val nw = ((cur.widthNorm * pdfW + resizeDw) / pdfW).coerceIn(0.05f, maxWNorm)
                    val nh = ((cur.heightNorm * pdfH + resizeDh) / pdfH).coerceIn(0.022f, maxHNorm)
                    resizeDw = 0f; resizeDh = 0f
                    latestOnUpdate(cur.copy(widthNorm = nw, heightNorm = nh))
                },
                modifier = Modifier
                    .align(Alignment.Center)
                    .offset { IntOffset(brOffX, brOffY) }
            )

            magneticPull?.let { pull ->
                MagneticTransferPill(
                    targetPageNumber = pageIndex + pull.direction + 1,
                    progress = pull.progress,
                    modifier = Modifier.align(Alignment.Center)
                )
            }
        }
    }
}

private fun computeImageMagneticPull(
    axis: CrossPageAxis,
    rawX: Float,
    rawY: Float,
    itemW: Float,
    itemH: Float,
    pageW: Float,
    pageH: Float,
    canPrev: Boolean,
    canNext: Boolean,
    thresholdPx: Float
): MagneticEdgePull? {
    val deadZone = thresholdPx * 0.16f
    return when (axis) {
        CrossPageAxis.VERTICAL -> {
            val slack = minOf(itemH * 0.35f, pageH * 0.25f)
            val pullStartMin = minOf(0f, pageH - itemH) - slack
            val pullStartMax = maxOf(pageH - itemH, 0f) + slack
            when {
                canPrev && rawY < pullStartMin - deadZone ->
                    MagneticEdgePull(-1, ((pullStartMin - rawY - deadZone) / (thresholdPx - deadZone)).coerceIn(0f, 1f))
                canNext && rawY > pullStartMax + deadZone ->
                    MagneticEdgePull(+1, ((rawY - pullStartMax - deadZone) / (thresholdPx - deadZone)).coerceIn(0f, 1f))
                else -> null
            }
        }
        CrossPageAxis.HORIZONTAL -> {
            val slack = minOf(itemW * 0.35f, pageW * 0.25f)
            val pullStartMin = minOf(0f, pageW - itemW) - slack
            val pullStartMax = maxOf(pageW - itemW, 0f) + slack
            when {
                canPrev && rawX < pullStartMin - deadZone ->
                    MagneticEdgePull(-1, ((pullStartMin - rawX - deadZone) / (thresholdPx - deadZone)).coerceIn(0f, 1f))
                canNext && rawX > pullStartMax + deadZone ->
                    MagneticEdgePull(+1, ((rawX - pullStartMax - deadZone) / (thresholdPx - deadZone)).coerceIn(0f, 1f))
                else -> null
            }
        }
    }
}

private fun computeMagneticPull(
    axis: CrossPageAxis,
    rawX: Float,
    rawY: Float,
    itemW: Float,
    itemH: Float,
    pageW: Float,
    pageH: Float,
    canPrev: Boolean,
    canNext: Boolean,
    thresholdPx: Float
): MagneticEdgePull? {
    val deadZone = thresholdPx * 0.16f
    return when (axis) {
        CrossPageAxis.VERTICAL -> {
            when {
                canPrev && rawY < -deadZone ->
                    MagneticEdgePull(-1, ((-rawY - deadZone) / (thresholdPx - deadZone)).coerceIn(0f, 1f))
                canNext && rawY + itemH > pageH + deadZone ->
                    MagneticEdgePull(+1, (((rawY + itemH - pageH) - deadZone) / (thresholdPx - deadZone)).coerceIn(0f, 1f))
                else -> null
            }
        }
        CrossPageAxis.HORIZONTAL -> {
            when {
                canPrev && rawX < -deadZone ->
                    MagneticEdgePull(-1, ((-rawX - deadZone) / (thresholdPx - deadZone)).coerceIn(0f, 1f))
                canNext && rawX + itemW > pageW + deadZone ->
                    MagneticEdgePull(+1, (((rawX + itemW - pageW) - deadZone) / (thresholdPx - deadZone)).coerceIn(0f, 1f))
                else -> null
            }
        }
    }
}

// =========================================================================
// Ortak Tutamaçlar
// =========================================================================

@Composable
internal fun ImageCornerResizeHandle(
    handleKey: Any,
    color: Color,
    ringColor: Color = Color.White,
    containerCoordsProvider: () -> LayoutCoordinates?,
    onResizeStart: (containerPos: Offset) -> Unit,
    onResizeMove: (containerPos: Offset) -> Unit,
    onResizeEnd: () -> Unit,
    modifier: Modifier = Modifier
) {
    val latestContainerProvider by rememberUpdatedState(containerCoordsProvider)
    val latestOnStart by rememberUpdatedState(onResizeStart)
    val latestOnMove by rememberUpdatedState(onResizeMove)
    val latestOnEnd by rememberUpdatedState(onResizeEnd)
    var handleCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(32.dp)
            .onGloballyPositioned { handleCoords = it }
            .pointerInput(handleKey) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()

                    fun toContainer(pos: Offset): Offset? {
                        val container = latestContainerProvider()
                        val hc = handleCoords
                        if (container != null && hc != null && container.isAttached && hc.isAttached) {
                            return container.localPositionOf(hc, pos)
                        }
                        return null
                    }

                    val startPos = toContainer(down.position)
                    if (startPos != null) {
                        latestOnStart(startPos)
                    }

                    do {
                        val ev = awaitPointerEvent()
                        val ch = ev.changes.firstOrNull { it.id == down.id }
                        if (ch != null) {
                            if (ch.pressed) {
                                val curPos = toContainer(ch.position)
                                if (curPos != null) {
                                    latestOnMove(curPos)
                                }
                            }
                            ch.consume()
                        }
                    } while (ev.changes.any { it.id == down.id && it.pressed })
                    latestOnEnd()
                }
            }
    ) {
        Box(
            modifier = Modifier
                .size(18.dp)
                .clip(CircleShape)
                .background(color)
                .border(2.dp, ringColor, CircleShape)
        )
    }
}

@Composable
internal fun CornerResizeHandle(
    color: Color,
    ringColor: Color = Color.White,
    onDrag: (dx: Float, dy: Float) -> Unit,
    onDragEnd: () -> Unit,
    modifier: Modifier = Modifier
) {
    val latestOnDrag by rememberUpdatedState(onDrag)
    val latestOnEnd by rememberUpdatedState(onDragEnd)

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(34.dp)
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    var prev = down.position
                    do {
                        val ev = awaitPointerEvent()
                        val ch = ev.changes.firstOrNull { it.id == down.id }
                        if (ch != null) {
                            if (ch.pressed) {
                                val delta = ch.position - prev
                                prev = ch.position
                                if (delta != Offset.Zero) latestOnDrag(delta.x, delta.y)
                            }
                            ch.consume()
                        }
                    } while (ev.changes.any { it.id == down.id && it.pressed })
                    latestOnEnd()
                }
            }
    ) {
        Box(
            modifier = Modifier
                .size(22.dp)
                .clip(CircleShape)
                .background(color)
                .border(2.2.dp, ringColor, CircleShape)
        )
    }
}

@Composable
internal fun FreeRotateKnob(
    centerInRootProvider: () -> Offset,
    onRotateDelta: (Float) -> Unit,
    onRotateFinished: () -> Unit,
    modifier: Modifier = Modifier
) {
    val latestCenter by rememberUpdatedState(centerInRootProvider)
    val latestOnDelta by rememberUpdatedState(onRotateDelta)
    val latestOnFinish by rememberUpdatedState(onRotateFinished)
    var knobCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(34.dp)
            .onGloballyPositioned { knobCoords = it }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    val coords = knobCoords ?: return@awaitEachGesture
                    val center0 = latestCenter()
                    val startRoot = coords.localToRoot(down.position)
                    var prevAngle = Math.toDegrees(
                        atan2((startRoot.y - center0.y).toDouble(), (startRoot.x - center0.x).toDouble())
                    ).toFloat()
                    var accumDelta = 0f

                    do {
                        val ev = awaitPointerEvent()
                        val ch = ev.changes.firstOrNull { it.id == down.id }
                        if (ch != null) {
                            if (ch.pressed) {
                                val cNow = knobCoords
                                if (cNow != null) {
                                    val curRoot = cNow.localToRoot(ch.position)
                                    val c = latestCenter()
                                    if (hypot(curRoot.x - c.x, curRoot.y - c.y) > 10f) {
                                        val curAngle = Math.toDegrees(
                                            atan2((curRoot.y - c.y).toDouble(), (curRoot.x - c.x).toDouble())
                                        ).toFloat()
                                        var step = curAngle - prevAngle
                                        while (step > 180f) step -= 360f
                                        while (step < -180f) step += 360f
                                        accumDelta += step
                                        prevAngle = curAngle
                                        latestOnDelta(accumDelta)
                                    }
                                }
                            }
                            ch.consume()
                        }
                    } while (ev.changes.any { it.id == down.id && it.pressed })
                    latestOnFinish()
                }
            }
    ) {
        Surface(
            color = Color(0xF020232D),
            shape = CircleShape,
            border = BorderStroke(1.8.dp, Color(0xFF40C4FF)),
            modifier = Modifier.size(26.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text("⟳", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun MagneticTransferPill(
    targetPageNumber: Int,
    progress: Float,
    modifier: Modifier = Modifier
) {
    val isReady = progress >= MAGNETIC_RELEASE_THRESHOLD
    val accent = if (isReady) Color(0xFF69F0AE) else Color(0xFF40C4FF)
    Surface(
        color = Color(0xEE181B24),
        border = BorderStroke(1.5.dp, accent),
        shape = RoundedCornerShape(14.dp),
        modifier = modifier
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
        ) {
            Text(
                text = if (isReady) "Bırak → Sayfa $targetPageNumber" else "Sayfa $targetPageNumber için çek",
                color = if (isReady) Color(0xFF69F0AE) else Color.White,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(4.dp))
            LinearProgressIndicator(
                progress = { (progress / MAGNETIC_RELEASE_THRESHOLD).coerceIn(0f, 1f) },
                color = accent,
                trackColor = Color.White.copy(alpha = 0.16f),
                modifier = Modifier.width(108.dp).height(4.dp).clip(RoundedCornerShape(2.dp))
            )
        }
    }
}

@Composable
internal fun MiniHandleButton(
    label: String,
    bg: Color = Color(0xE61F222B),
    onClick: () -> Unit
) {
    Surface(
        color = bg,
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.22f)),
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
    ) {
        Text(
            text = label,
            color = Color.White,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
        )
    }
}

// =========================================================================
// 4. Etkileşimli Görsel Kırpma ve Saydamlık Penceresi
// =========================================================================

@Composable
fun ImageCropAndAdjustDialog(
    item: ImageNoteItem,
    pageAspectRatio: Float,
    pageMargin: PageMarginConfig = PageMarginConfig.NONE,
    onDismiss: () -> Unit,
    onSave: (ImageNoteItem) -> Unit
) {
    var fullBitmap by remember(item.filePath) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(item.filePath) {
        fullBitmap = withContext(Dispatchers.IO) {
            runCatching { BitmapFactory.decodeFile(item.filePath) }.getOrNull()
        }
    }

    var cLeft by remember(item.id) { mutableFloatStateOf(item.cropLeft.coerceIn(0f, 0.9f)) }
    var cTop by remember(item.id) { mutableFloatStateOf(item.cropTop.coerceIn(0f, 0.9f)) }
    var cRight by remember(item.id) { mutableFloatStateOf(item.cropRight.coerceIn(cLeft + 0.08f, 1f)) }
    var cBottom by remember(item.id) { mutableFloatStateOf(item.cropBottom.coerceIn(cTop + 0.08f, 1f)) }
    var opacity by remember(item.id) { mutableFloatStateOf(item.opacity.coerceIn(0.2f, 1f)) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            color = Color(0xFF1A1B22),
            shape = RoundedCornerShape(22.dp),
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .widthIn(max = 560.dp)
                .heightIn(max = 760.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text("Görseli Kırp & Ayarla", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = Color.White)
                        Text("Köşelerden sürükleyerek kırp, içinden sürükleyip kaydır", fontSize = 12.sp, color = Color(0xFF9E9EA8))
                    }
                    TextButton(onClick = onDismiss) { Text("Kapat") }
                }

                Spacer(modifier = Modifier.height(14.dp))

                val bmp = fullBitmap
                if (bmp != null) {
                    val imgAspect = if (bmp.height > 0) (bmp.width.toFloat() / bmp.height.toFloat()).coerceIn(0.05f, 20f) else 1f
                    BoxWithConstraints(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(320.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color(0xFF101116))
                            .padding(10.dp)
                    ) {
                        val availW = maxWidth
                        val availH = maxHeight
                        val boxAspect = if (availH.value > 0f) availW.value / availH.value else 1f
                        val (fitW, fitH) = if (imgAspect >= boxAspect) {
                            availW to (availW / imgAspect)
                        } else {
                            (availH * imgAspect) to availH
                        }
                        Box(modifier = Modifier.size(fitW, fitH)) {
                            Image(
                                bitmap = bmp.asImageBitmap(),
                                contentDescription = null,
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.fillMaxSize().alpha(opacity)
                            )
                            Canvas(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .pointerInput(Unit) {
                                        awaitEachGesture {
                                            val down = awaitFirstDown(requireUnconsumed = false)
                                            down.consume()
                                            val w = size.width.toFloat().coerceAtLeast(1f)
                                            val h = size.height.toFloat().coerceAtLeast(1f)
                                            val hitR = 46f

                                            val lx = cLeft * w; val ty = cTop * h
                                            val rx = cRight * w; val by = cBottom * h
                                            val p = down.position

                                            val mode = when {
                                                hypot(p.x - lx, p.y - ty) <= hitR -> 0
                                                hypot(p.x - rx, p.y - ty) <= hitR -> 1
                                                hypot(p.x - lx, p.y - by) <= hitR -> 2
                                                hypot(p.x - rx, p.y - by) <= hitR -> 3
                                                abs(p.x - lx) <= hitR * 0.7f && p.y in ty..by -> 5
                                                abs(p.x - rx) <= hitR * 0.7f && p.y in ty..by -> 6
                                                abs(p.y - ty) <= hitR * 0.7f && p.x in lx..rx -> 7
                                                abs(p.y - by) <= hitR * 0.7f && p.x in lx..rx -> 8
                                                p.x in lx..rx && p.y in ty..by -> 4
                                                else -> -1
                                            }
                                            if (mode == -1) return@awaitEachGesture

                                            val minSpan = 0.08f
                                            var prev = p
                                            do {
                                                val ev = awaitPointerEvent()
                                                val ch = ev.changes.firstOrNull { it.id == down.id }
                                                if (ch != null && ch.pressed) {
                                                    val dx = (ch.position.x - prev.x) / w
                                                    val dy = (ch.position.y - prev.y) / h
                                                    prev = ch.position
                                                    when (mode) {
                                                        0 -> { cLeft = (cLeft + dx).coerceIn(0f, cRight - minSpan); cTop = (cTop + dy).coerceIn(0f, cBottom - minSpan) }
                                                        1 -> { cRight = (cRight + dx).coerceIn(cLeft + minSpan, 1f); cTop = (cTop + dy).coerceIn(0f, cBottom - minSpan) }
                                                        2 -> { cLeft = (cLeft + dx).coerceIn(0f, cRight - minSpan); cBottom = (cBottom + dy).coerceIn(cTop + minSpan, 1f) }
                                                        3 -> { cRight = (cRight + dx).coerceIn(cLeft + minSpan, 1f); cBottom = (cBottom + dy).coerceIn(cTop + minSpan, 1f) }
                                                        4 -> {
                                                            val spanW = cRight - cLeft; val spanH = cBottom - cTop
                                                            val nl = (cLeft + dx).coerceIn(0f, 1f - spanW)
                                                            val nt = (cTop + dy).coerceIn(0f, 1f - spanH)
                                                            cLeft = nl; cRight = nl + spanW; cTop = nt; cBottom = nt + spanH
                                                        }
                                                        5 -> cLeft = (cLeft + dx).coerceIn(0f, cRight - minSpan)
                                                        6 -> cRight = (cRight + dx).coerceIn(cLeft + minSpan, 1f)
                                                        7 -> cTop = (cTop + dy).coerceIn(0f, cBottom - minSpan)
                                                        8 -> cBottom = (cBottom + dy).coerceIn(cTop + minSpan, 1f)
                                                    }
                                                    ch.consume()
                                                }
                                            } while (ev.changes.any { it.id == down.id && it.pressed })
                                        }
                                    }
                            ) {
                                val lx = cLeft * size.width; val ty = cTop * size.height
                                val rx = cRight * size.width; val by = cBottom * size.height
                                val shade = Color.Black.copy(alpha = 0.62f)
                                drawRect(shade, Offset(0f, 0f), Size(size.width, ty))
                                drawRect(shade, Offset(0f, by), Size(size.width, size.height - by))
                                drawRect(shade, Offset(0f, ty), Size(lx, by - ty))
                                drawRect(shade, Offset(rx, ty), Size(size.width - rx, by - ty))

                                val cw = rx - lx; val ch = by - ty
                                drawRect(Color(0xFF40C4FF), Offset(lx, ty), Size(cw, ch), style = Stroke(width = 3f))
                                for (k in 1..2) {
                                    val gx = lx + cw * (k / 3f); val gy = ty + ch * (k / 3f)
                                    drawLine(Color.White.copy(alpha = 0.35f), Offset(gx, ty), Offset(gx, by), 1.2f)
                                    drawLine(Color.White.copy(alpha = 0.35f), Offset(lx, gy), Offset(rx, gy), 1.2f)
                                }
                                listOf(Offset(lx, ty), Offset(rx, ty), Offset(lx, by), Offset(rx, by)).forEach { pt ->
                                    drawCircle(Color(0xFF40C4FF), radius = 12f, center = pt)
                                    drawCircle(Color.White, radius = 12f, center = pt, style = Stroke(width = 3f))
                                }
                            }
                        }
                    }
                } else {
                    Box(modifier = Modifier.fillMaxWidth().height(200.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Saydamlık (Opaklık)", fontSize = 13.sp, color = Color(0xFFB4B4BE))
                    Text("${(opacity * 100f).roundToInt()}%", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                }
                Slider(value = opacity, onValueChange = { opacity = it }, valueRange = 0.2f..1f, modifier = Modifier.fillMaxWidth())

                Spacer(modifier = Modifier.height(12.dp))

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(onClick = { cLeft = 0f; cTop = 0f; cRight = 1f; cBottom = 1f; opacity = 1f }) { Text("Sıfırla") }
                    Button(
                        onClick = {
                            val b = fullBitmap
                            val newCropAspect = if (b != null && b.height > 0) {
                                ((cRight - cLeft) * b.width) / ((cBottom - cTop) * b.height).coerceAtLeast(1f)
                            } else 1f
                            val safePageAspect = pageAspectRatio.coerceIn(0.2f, 5f)
                            val (pw, ph) = computeProportionalImageSize(
                                desiredWidthPx = item.widthNorm * safePageAspect,
                                aspectRatio = newCropAspect,
                                minWidthPx = 0.08f * safePageAspect,
                                minHeightPx = 0.06f,
                                maxWidthPx = 1.8f * safePageAspect,
                                maxHeightPx = 1.8f
                            )
                            val nw = pw / safePageAspect
                            val nh = ph
                            val m = pageMargin.sanitized
                            val (loExpX, hiExpX) = computeLooseImageAxisBounds(nw, m.scaleX, minVisibleDpPx = 0.06f)
                            val nx = (item.xNorm + (item.widthNorm - nw) * 0.5f).coerceIn(loExpX - m.left, hiExpX - m.left)
                            val ny = item.yNorm + (item.heightNorm - nh) * 0.5f
                            onSave(
                                item.copy(
                                    xNorm = nx,
                                    yNorm = ny,
                                    widthNorm = nw,
                                    heightNorm = nh,
                                    cropLeft = cLeft,
                                    cropTop = cTop,
                                    cropRight = cRight,
                                    cropBottom = cBottom,
                                    opacity = opacity
                                )
                            )
                        },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f)
                    ) { Text("Uygula", fontWeight = FontWeight.SemiBold) }
                }
            }
        }
    }
}

// =========================================================================
// 5. Metin Notu Düzenleme Penceresi
// =========================================================================

@Composable
fun TextNoteEditorDialog(
    initialNote: TextNoteItem?,
    spawnXNorm: Float,
    spawnYNorm: Float,
    onDismiss: () -> Unit,
    onSave: (TextNoteItem) -> Unit,
    onDelete: ((Long) -> Unit)? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var fonts by remember { mutableStateOf(CustomFontStore.loadAll(context)) }
    var fontError by remember { mutableStateOf<String?>(null) }

    val savedDefaults = remember(initialNote) {
        if (initialNote == null) TextNoteStyleStore.load(context) else null
    }
    val initialFontId = remember(initialNote, savedDefaults) {
        val candidate = initialNote?.fontId ?: savedDefaults?.fontId ?: CustomFontStore.FONT_SANS
        if (fonts.any { it.id == candidate }) candidate else CustomFontStore.FONT_SANS
    }

    var text by remember(initialNote) { mutableStateOf(initialNote?.text ?: "") }
    var fontId by remember(initialNote) { mutableStateOf(initialFontId) }
    var fontSizeNorm by remember(initialNote) {
        mutableFloatStateOf(initialNote?.fontSizeNorm ?: savedDefaults?.fontSizeNorm ?: 0.026f)
    }
    var colorArgb by remember(initialNote) {
        mutableIntStateOf(initialNote?.colorArgb ?: savedDefaults?.colorArgb ?: OverlayPalettes.textColors[0])
    }
    var bgColorArgb by remember(initialNote) {
        mutableIntStateOf(initialNote?.bgColorArgb ?: savedDefaults?.bgColorArgb ?: OverlayPalettes.textBgColors[0])
    }
    var bold by remember(initialNote) { mutableStateOf(initialNote?.bold ?: savedDefaults?.bold ?: false) }
    var italic by remember(initialNote) { mutableStateOf(initialNote?.italic ?: savedDefaults?.italic ?: false) }
    var underline by remember(initialNote) { mutableStateOf(initialNote?.underline ?: savedDefaults?.underline ?: false) }
    var alignment by remember(initialNote) {
        mutableStateOf(initialNote?.alignment ?: savedDefaults?.alignment ?: TextAlignOption.LEFT)
    }

    val fontPickerLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                val res = CustomFontStore.importFont(context, uri)
                res.onSuccess { newFont ->
                    fonts = CustomFontStore.loadAll(context)
                    fontId = newFont.id
                    fontError = null
                }.onFailure { err ->
                    fontError = err.localizedMessage ?: "Font yüklenemedi."
                }
            }
        }
    }

    val previewFontFamily = remember(fontId, fonts) {
        CustomFontStore.resolveComposeFontFamily(context, fontId)
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            color = Color(0xFF1A1B22),
            shape = RoundedCornerShape(22.dp),
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .widthIn(max = 560.dp)
                .heightIn(max = 760.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp)
            ) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = if (initialNote == null) "Metin Notu Ekle" else "Metin Notunu Düzenle",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                    TextButton(onClick = onDismiss) { Text("Kapat") }
                }

                Spacer(modifier = Modifier.height(10.dp))

                val previewBgColor = when {
                    bgColorArgb != 0 -> Color(bgColorArgb)
                    Color(colorArgb).luminance() < 0.45f -> Color(0xFFE8EAF0)
                    else -> Color(0xFF262832)
                }
                Surface(
                    color = previewBgColor,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.16f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    OutlinedTextField(
                        value = text,
                        onValueChange = { text = it },
                        placeholder = { Text("Notunu buraya yaz...", color = Color(colorArgb).copy(alpha = 0.45f)) },
                        textStyle = TextStyle(
                            color = Color(colorArgb),
                            fontFamily = previewFontFamily,
                            fontSize = (fontSizeNorm * 720f).coerceIn(13f, 34f).sp,
                            fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
                            fontStyle = if (italic) FontStyle.Italic else FontStyle.Normal,
                            textDecoration = if (underline) TextDecoration.Underline else TextDecoration.None,
                            textAlign = alignment.toCompose()
                        ),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = Color.Transparent,
                            unfocusedBorderColor = Color.Transparent,
                            cursorColor = Color(colorArgb)
                        ),
                        minLines = 3,
                        maxLines = 6,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                Spacer(modifier = Modifier.height(14.dp))

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Yazı Tipi (Font)", fontSize = 13.sp, color = Color(0xFFB4B4BE))
                    TextButton(
                        onClick = {
                            fontPickerLauncher.launch(
                                arrayOf("font/ttf", "font/otf", "application/x-font-ttf", "application/octet-stream", "*/*")
                            )
                        }
                    ) { Text("+ Font Yükle (.ttf/.otf)", fontSize = 12.sp) }
                }

                Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    fonts.forEach { f ->
                        val sel = f.id == fontId
                        Surface(
                            color = if (sel) MaterialTheme.colorScheme.primary else Color(0xFF272934),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable { fontId = f.id }
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)) {
                                Text(
                                    text = f.label,
                                    color = if (sel) MaterialTheme.colorScheme.onPrimary else Color.White,
                                    fontFamily = CustomFontStore.resolveComposeFontFamily(context, f.id),
                                    fontSize = 13.sp
                                )
                                if (f.isCustom) {
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "✕",
                                        color = if (sel) MaterialTheme.colorScheme.onPrimary else Color(0xFFE57373),
                                        fontSize = 11.sp,
                                        modifier = Modifier.clickable {
                                            CustomFontStore.deleteCustomFont(context, f.id)
                                            fonts = CustomFontStore.loadAll(context)
                                            if (fontId == f.id) fontId = CustomFontStore.FONT_SANS
                                        }
                                    )
                                }
                            }
                        }
                    }
                }

                if (fontError != null) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(fontError!!, color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
                }

                Spacer(modifier = Modifier.height(12.dp))

                Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    FilterChip(selected = bold, onClick = { bold = !bold }, label = { Text("B", fontWeight = FontWeight.ExtraBold) })
                    FilterChip(selected = italic, onClick = { italic = !italic }, label = { Text("I", fontStyle = FontStyle.Italic, fontWeight = FontWeight.Bold) })
                    FilterChip(selected = underline, onClick = { underline = !underline }, label = { Text("U", textDecoration = TextDecoration.Underline, fontWeight = FontWeight.Bold) })
                    Spacer(modifier = Modifier.width(4.dp))
                    TextAlignOption.entries.forEach { opt ->
                        FilterChip(selected = alignment == opt, onClick = { alignment = opt }, label = { Text(opt.label, fontSize = 12.sp) })
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Yazı Boyutu", fontSize = 13.sp, color = Color(0xFFB4B4BE))
                    Text("${(fontSizeNorm * 1000f).roundToInt()} pt", fontSize = 12.sp, color = Color.White)
                }
                Slider(value = fontSizeNorm, onValueChange = { fontSizeNorm = it }, valueRange = 0.013f..0.065f, modifier = Modifier.fillMaxWidth())

                Text("Yazı Rengi", fontSize = 13.sp, color = Color(0xFFB4B4BE))
                Spacer(modifier = Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OverlayPalettes.textColors.forEach { c ->
                        val sel = c == colorArgb
                        Box(
                            modifier = Modifier
                                .size(if (sel) 30.dp else 25.dp)
                                .clip(CircleShape)
                                .background(Color(c))
                                .border(if (sel) 2.5.dp else 1.dp, Color.White, CircleShape)
                                .clickable { colorArgb = c }
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                Text("Kutu Arka Planı", fontSize = 13.sp, color = Color(0xFFB4B4BE))
                Spacer(modifier = Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OverlayPalettes.textBgColors.forEach { bg ->
                        val sel = bg == bgColorArgb
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(if (sel) 30.dp else 25.dp)
                                .clip(CircleShape)
                                .background(if (bg == 0) Color(0xFF2B2D38) else Color(bg))
                                .border(if (sel) 2.5.dp else 1.dp, Color.White, CircleShape)
                                .clickable { bgColorArgb = bg }
                        ) {
                            if (bg == 0) Text("∅", color = Color.White, fontSize = 12.sp)
                        }
                    }
                }

                Spacer(modifier = Modifier.height(18.dp))

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (initialNote != null && onDelete != null) {
                        OutlinedButton(
                            onClick = { onDelete(initialNote.id) },
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFFE57373))
                        ) { Text("Sil") }
                    }
                    Button(
                        onClick = {
                            val trimmed = text.trim()
                            if (trimmed.isEmpty()) return@Button
                            val styleChanged = initialNote == null ||
                                fontId != initialFontId ||
                                abs(fontSizeNorm - initialNote.fontSizeNorm) > 0.0001f ||
                                colorArgb != initialNote.colorArgb ||
                                bgColorArgb != initialNote.bgColorArgb ||
                                bold != initialNote.bold ||
                                italic != initialNote.italic ||
                                underline != initialNote.underline ||
                                alignment != initialNote.alignment
                            if (styleChanged) {
                                TextNoteStyleStore.save(
                                    context,
                                    TextNoteStylePrefs(
                                        fontId = fontId,
                                        fontSizeNorm = fontSizeNorm,
                                        colorArgb = colorArgb,
                                        bgColorArgb = bgColorArgb,
                                        bold = bold,
                                        italic = italic,
                                        underline = underline,
                                        alignment = alignment
                                    )
                                )
                            }
                            val saved = TextNoteItem(
                                id = initialNote?.id ?: nextUniqueId(),
                                xNorm = initialNote?.xNorm ?: spawnXNorm,
                                yNorm = initialNote?.yNorm ?: spawnYNorm,
                                widthNorm = initialNote?.widthNorm ?: 0.42f,
                                text = trimmed,
                                fontId = fontId,
                                fontSizeNorm = fontSizeNorm,
                                colorArgb = colorArgb,
                                bgColorArgb = bgColorArgb,
                                bold = bold,
                                italic = italic,
                                underline = underline,
                                alignment = alignment,
                                rotationDeg = initialNote?.rotationDeg ?: 0f
                            )
                            onSave(saved)
                        },
                        enabled = text.isNotBlank(),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(if (initialNote == null) "Sayfaya Ekle" else "Değişiklikleri Kaydet")
                    }
                }
            }
        }
    }
}