package com.example.tippdf

import android.app.Activity
import android.content.ContentResolver
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color as AndroidColor
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.provider.OpenableColumns
import android.util.LruCache
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.EditText
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

private const val COMPACT_SCREEN_WIDTH_DP = 600

enum class DarkMode(val label: String) {
    LIGHT("Açık"),
    SMART_HUE("Ton Koyu"),
    ANATOMY_PRESERVE("Anatomi");

    fun next(): DarkMode = when (this) {
        LIGHT -> SMART_HUE
        SMART_HUE -> ANATOMY_PRESERVE
        ANATOMY_PRESERVE -> LIGHT
    }

    companion object {
        fun fromName(name: String): DarkMode = entries.firstOrNull { it.name == name } ?: LIGHT
    }
}

enum class FitMode(val label: String) {
    FIT_PAGE("Sığdır"),
    FIT_WIDTH("Geniş");

    fun toggle(): FitMode = if (this == FIT_PAGE) FIT_WIDTH else FIT_PAGE

    companion object {
        fun fromName(name: String): FitMode = entries.firstOrNull { it.name == name } ?: FIT_PAGE
    }
}

enum class ViewMode(val label: String) {
    CONTINUOUS("Sürekli"),
    SINGLE_PAGE("Tek Sayfa"),
    MULTI_PAGE_FIT("Çoklu Sığdır");

    fun toggle(): ViewMode = when (this) {
        CONTINUOUS -> SINGLE_PAGE
        SINGLE_PAGE -> MULTI_PAGE_FIT
        MULTI_PAGE_FIT -> CONTINUOUS
    }

    companion object {
        fun fromName(name: String): ViewMode = entries.firstOrNull { it.name == name } ?: CONTINUOUS
    }
}

enum class MultiPageLayout(
    val label: String,
    val shortLabel: String,
    val rows: Int,
    val cols: Int
) {
    SIDE_BY_SIDE_2("Yan Yana 2", "1×2", 1, 2),
    STACKED_2("Alt Alta 2", "2×1", 2, 1),
    GRID_2X2("2×2 (4 Sayfa)", "2×2", 2, 2);

    fun next(): MultiPageLayout = when (this) {
        SIDE_BY_SIDE_2 -> STACKED_2
        STACKED_2 -> GRID_2X2
        GRID_2X2 -> SIDE_BY_SIDE_2
    }

    companion object {
        fun fromName(name: String?): MultiPageLayout = entries.firstOrNull { it.name == name } ?: SIDE_BY_SIDE_2
    }
}

private fun buildMultiPageGroups(
    pageCount: Int,
    layout: MultiPageLayout,
    separateCoverPage: Boolean
): List<List<Int>> {
    if (pageCount <= 0) return emptyList()
    val result = ArrayList<List<Int>>()
    if (layout == MultiPageLayout.SIDE_BY_SIDE_2 && separateCoverPage) {
        result.add(listOf(0))
        var idx = 1
        while (idx < pageCount) {
            val end = min(idx + 2, pageCount)
            result.add((idx until end).toList())
            idx += 2
        }
    } else {
        val perGroup = layout.rows * layout.cols
        var idx = 0
        while (idx < pageCount) {
            val end = min(idx + perGroup, pageCount)
            result.add((idx until end).toList())
            idx += perGroup
        }
    }
    return result
}

private fun findMultiPageGroupIndex(groups: List<List<Int>>, pageIndex: Int): Int {
    if (groups.isEmpty()) return 0
    val found = groups.indexOfFirst { pageIndex in it }
    return if (found >= 0) found else 0
}

private fun formatMultiPageRangeShort(pages: List<Int>, pageCount: Int): String {
    if (pages.isEmpty()) return "1 / $pageCount"
    val first = pages.first() + 1
    val last = pages.last() + 1
    return if (first == last) "$first / $pageCount" else "$first–$last / $pageCount"
}

private fun formatMultiPageRangeCompact(pages: List<Int>, pageCount: Int): String {
    if (pages.isEmpty()) return "1/$pageCount"
    val first = pages.first() + 1
    val last = pages.last() + 1
    return if (first == last) "$first/$pageCount" else "$first–$last/$pageCount"
}

enum class SwipeDirection(val label: String) {
    BOTH("Yatay + Dikey"),
    HORIZONTAL("Sadece Yatay"),
    VERTICAL("Sadece Dikey");

    companion object {
        fun fromName(name: String?): SwipeDirection = entries.firstOrNull { it.name == name } ?: BOTH
    }
}

enum class PageGap(val label: String, val dpValue: Dp) {
    NONE("Yok", 0.dp),
    COMPACT("Dar", 6.dp),
    WIDE("Geniş", 16.dp);

    companion object {
        fun fromName(name: String?): PageGap = entries.firstOrNull { it.name == name } ?: COMPACT
    }
}

data class ViewerSettings(
    val swipeDirection: SwipeDirection = SwipeDirection.BOTH,
    val pageGap: PageGap = PageGap.COMPACT,
    val multiPageLayout: MultiPageLayout = MultiPageLayout.SIDE_BY_SIDE_2,
    val separateCoverPage: Boolean = false,
    val keepScreenOn: Boolean = true,
    val immersiveMode: Boolean = true,
    val doubleTapZoom: Boolean = true,
    val maxZoom: Float = 6f,
    val showCornerPageBadge: Boolean = true
)

object ViewerSettingsStore {
    private const val PREFS_NAME = "tip_pdf_viewer_settings"

    fun load(context: Context): ViewerSettings {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return ViewerSettings(
            swipeDirection = SwipeDirection.fromName(prefs.getString("swipeDirection", null)),
            pageGap = PageGap.fromName(prefs.getString("pageGap", null)),
            multiPageLayout = MultiPageLayout.fromName(prefs.getString("multiPageLayout", null)),
            separateCoverPage = prefs.getBoolean("separateCoverPage", false),
            keepScreenOn = prefs.getBoolean("keepScreenOn", true),
            immersiveMode = prefs.getBoolean("immersiveMode", true),
            doubleTapZoom = prefs.getBoolean("doubleTapZoom", true),
            maxZoom = prefs.getFloat("maxZoom", 6f).coerceIn(4f, 10f),
            showCornerPageBadge = prefs.getBoolean("showCornerPageBadge", true)
        )
    }

    fun save(context: Context, settings: ViewerSettings) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString("swipeDirection", settings.swipeDirection.name)
            .putString("pageGap", settings.pageGap.name)
            .putString("multiPageLayout", settings.multiPageLayout.name)
            .putBoolean("separateCoverPage", settings.separateCoverPage)
            .putBoolean("keepScreenOn", settings.keepScreenOn)
            .putBoolean("immersiveMode", settings.immersiveMode)
            .putBoolean("doubleTapZoom", settings.doubleTapZoom)
            .putFloat("maxZoom", settings.maxZoom)
            .putBoolean("showCornerPageBadge", settings.showCornerPageBadge)
            .apply()
    }
}

data class RecentPdf(
    val uriString: String,
    val title: String,
    val pageCount: Int,
    val lastPage: Int,
    val lastOpenedMs: Long,
    val thumbPath: String?
)

object RecentPdfStore {
    private const val PREFS_NAME = "tip_pdf_library"
    private const val KEY_RECENTS = "recent_pdfs_v1"
    private const val MAX_ITEMS = 30

    fun load(context: Context): List<RecentPdf> {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getString(KEY_RECENTS, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    add(
                        RecentPdf(
                            uriString = obj.getString("uri"),
                            title = obj.optString("title", "Adsız Belge"),
                            pageCount = obj.optInt("pageCount", 0),
                            lastPage = obj.optInt("lastPage", 0),
                            lastOpenedMs = obj.optLong("lastOpenedMs", 0L),
                            thumbPath = obj.optString("thumbPath", "").ifBlank { null }
                        )
                    )
                }
            }.sortedByDescending { it.lastOpenedMs }
        }.getOrDefault(emptyList())
    }

    private fun save(context: Context, list: List<RecentPdf>) {
        val arr = JSONArray()
        list.take(MAX_ITEMS).forEach { item ->
            arr.put(
                JSONObject().apply {
                    put("uri", item.uriString)
                    put("title", item.title)
                    put("pageCount", item.pageCount)
                    put("lastPage", item.lastPage)
                    put("lastOpenedMs", item.lastOpenedMs)
                    put("thumbPath", item.thumbPath ?: "")
                }
            )
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putString(KEY_RECENTS, arr.toString()).apply()
    }

    fun recordOpen(context: Context, uriString: String, title: String): List<RecentPdf> {
        val current = load(context).toMutableList()
        val existingIdx = current.indexOfFirst { it.uriString == uriString }
        val now = System.currentTimeMillis()
        val updated = if (existingIdx >= 0) {
            val old = current.removeAt(existingIdx)
            old.copy(title = title.ifBlank { old.title }, lastOpenedMs = now)
        } else {
            RecentPdf(uriString, title.ifBlank { "Adsız Belge" }, 0, 0, now, null)
        }
        current.add(0, updated)
        save(context, current)
        return current
    }

    fun updateMetadata(context: Context, uriString: String, pageCount: Int, thumbPath: String?): List<RecentPdf> {
        val current = load(context).toMutableList()
        val idx = current.indexOfFirst { it.uriString == uriString }
        if (idx >= 0) {
            val old = current[idx]
            current[idx] = old.copy(pageCount = if (pageCount > 0) pageCount else old.pageCount, thumbPath = thumbPath ?: old.thumbPath)
            save(context, current)
        }
        return current
    }

    fun updateProgress(context: Context, uriString: String, lastPage: Int, pageCount: Int): List<RecentPdf> {
        val current = load(context).toMutableList()
        val idx = current.indexOfFirst { it.uriString == uriString }
        if (idx >= 0) {
            val old = current[idx]
            current[idx] = old.copy(
                lastPage = lastPage.coerceAtLeast(0),
                pageCount = if (pageCount > 0) pageCount else old.pageCount,
                lastOpenedMs = System.currentTimeMillis()
            )
            save(context, current)
        }
        return current
    }

    fun remove(context: Context, uriString: String): List<RecentPdf> {
        val current = load(context).toMutableList()
        current.firstOrNull { it.uriString == uriString }?.thumbPath?.let { runCatching { File(it).delete() } }
        current.removeAll { it.uriString == uriString }
        save(context, current)
        return current
    }
}

private data class TextEditorRequest(
    val pageIndex: Int,
    val existing: TextNoteItem?,
    val xNorm: Float,
    val yNorm: Float,
    val spawnScale: Float = 1f
)

private data class SpawnAnchor(
    val pageIndex: Int,
    val xNorm: Float,
    val yNorm: Float,
    val pageAspect: Float,
    val scaleAtCapture: Float
)

private class ViewportPageLocator {
    var contentCoords: LayoutCoordinates? = null
    var viewerWidthPx: Float = 0f
    var viewerHeightPx: Float = 0f
    var toolbarHeightPx: Float = 0f
    val pageCoords = HashMap<Int, LayoutCoordinates>()
    val pageAspects = HashMap<Int, Float>()
    val pageMargins = HashMap<Int, PageMarginConfig>()

    fun resolveCenterAnchor(
        scale: Float,
        offsetX: Float,
        offsetY: Float,
        fallbackPage: Int,
        fallbackAspect: Float
    ): SpawnAnchor {
        val cCoords = contentCoords
        val safeScale = scale.coerceAtLeast(1f)
        if (cCoords == null || !cCoords.isAttached || viewerWidthPx <= 1f || viewerHeightPx <= 1f) {
            return SpawnAnchor(fallbackPage, 0.5f, 0.5f, fallbackAspect, safeScale)
        }

        val visibleTop = toolbarHeightPx.coerceIn(0f, viewerHeightPx * 0.42f)
        val screenCenterX = viewerWidthPx * 0.5f
        val screenCenterY = (visibleTop + viewerHeightPx) * 0.5f

        val targetLocal = Offset(
            x = (screenCenterX - offsetX) / safeScale,
            y = (screenCenterY - offsetY) / safeScale
        )

        var bestPage = fallbackPage
        var bestRect: Rect? = null
        var bestDist = Float.MAX_VALUE

        val staleKeys = ArrayList<Int>()
        for ((pIdx, pCoord) in pageCoords) {
            if (!pCoord.isAttached) {
                staleKeys.add(pIdx)
                continue
            }
            val rect = runCatching {
                cCoords.localBoundingBoxOf(pCoord, clipBounds = false)
            }.getOrNull() ?: continue
            if (rect.width < 10f || rect.height < 10f) continue

            if (rect.contains(targetLocal)) {
                bestPage = pIdx
                bestRect = rect
                break
            }
            val cx = targetLocal.x.coerceIn(rect.left, rect.right)
            val cy = targetLocal.y.coerceIn(rect.top, rect.bottom)
            val d = hypot(targetLocal.x - cx, targetLocal.y - cy)
            if (d < bestDist) {
                bestDist = d
                bestPage = pIdx
                bestRect = rect
            }
        }
        staleKeys.forEach { pageCoords.remove(it) }

        val chosen = bestRect ?: return SpawnAnchor(fallbackPage, 0.5f, 0.5f, fallbackAspect, safeScale)
        val uExp = ((targetLocal.x - chosen.left) / chosen.width).coerceIn(0.05f, 0.95f)
        val vExp = ((targetLocal.y - chosen.top) / chosen.height).coerceIn(0.05f, 0.95f)
        val margin = pageMargins[bestPage] ?: PageMarginConfig.NONE
        val (xNorm, yNorm) = PageMarginTransform.expandedNormToPdfNorm(uExp, vExp, margin)
        val aspect = pageAspects[bestPage] ?: fallbackAspect
        return SpawnAnchor(bestPage, xNorm, yNorm, aspect, safeScale)
    }
}

private data class OverlayCallbacks(
    val onSelectItem: (Long?) -> Unit,
    val onToggleTapeReveal: (Long) -> Unit,
    val onEditTextNote: (Int, TextNoteItem) -> Unit,
    val onEditImageCrop: (Int, ImageNoteItem) -> Unit,
    val onDuplicateImage: (Int, ImageNoteItem) -> Unit,
    val onDuplicateText: (Int, TextNoteItem) -> Unit,
    val onDuplicateTape: (Int, StudyTapeItem) -> Unit,
    val onMoveImageToPage: (Int, Int, ImageNoteItem) -> Unit,
    val onMoveTextToPage: (Int, Int, TextNoteItem) -> Unit,
    val onMoveTapeToPage: (Int, Int, StudyTapeItem) -> Unit
)

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

internal fun resolveDisplayName(context: Context, uri: Uri): String {
    val queried = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) cursor.getString(idx) else null
            } else null
        }
    }.getOrNull()

    val rawName = queried?.takeIf { it.isNotBlank() }
        ?: uri.lastPathSegment?.substringAfterLast('/')
        ?: "Adsız Belge"

    return rawName.removeSuffix(".pdf").removeSuffix(".PDF")
}

private fun formatRelativeTime(timestampMs: Long): String {
    if (timestampMs <= 0L) return ""
    val diffMs = System.currentTimeMillis() - timestampMs
    val minutes = diffMs / 60_000L
    val hours = minutes / 60L
    val days = hours / 24L
    return when {
        minutes < 1L -> "Az önce"
        minutes < 60L -> "$minutes dk önce"
        hours < 24L -> "$hours saat önce"
        days == 1L -> "Dün"
        days < 7L -> "$days gün önce"
        else -> SimpleDateFormat("d MMM", Locale("tr", "TR")).format(Date(timestampMs))
    }
}

data class ExternalPdfRequest(
    val id: Long,
    val uri: Uri
)

private data class ResolvedExternalPdf(
    val uri: Uri,
    val displayTitle: String
)

private fun extractViewPdfUri(intent: Intent?): Uri? {
    if (intent?.action != Intent.ACTION_VIEW) return null
    val uri = intent.data ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri ?: return null
    val scheme = uri.scheme?.lowercase(Locale.ROOT)
    return if (scheme == ContentResolver.SCHEME_CONTENT || scheme == ContentResolver.SCHEME_FILE) uri else null
}

internal fun openPdfFileDescriptor(context: Context, uri: Uri): ParcelFileDescriptor {
    if (uri.scheme.equals(ContentResolver.SCHEME_FILE, ignoreCase = true)) {
        val path = uri.path ?: throw IllegalStateException("PDF dosya yolu geçersiz.")
        val file = File(path)
        if (!file.exists() || !file.isFile) {
            throw IllegalStateException("PDF dosyası bulunamadı.")
        }
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }
    return context.contentResolver.openFileDescriptor(uri, "r")
        ?: throw IllegalStateException("PDF dosyası okunamadı.")
}

private object ExternalPdfImporter {
    private const val IMPORTED_DIR_NAME = "imported_pdfs"

    fun resolve(context: Context, uri: Uri): ResolvedExternalPdf? {
        val displayTitle = resolveDisplayName(context, uri)
        val scheme = uri.scheme?.lowercase(Locale.ROOT)

        if (scheme == ContentResolver.SCHEME_FILE) {
            val path = uri.path ?: return null
            val file = File(path)
            if (!file.exists() || !file.isFile || !file.canRead()) return null
            return ResolvedExternalPdf(Uri.fromFile(file), displayTitle)
        }

        if (scheme == ContentResolver.SCHEME_CONTENT) {
            if (tryTakePersistableReadPermission(context, uri) && canOpenReadable(context, uri)) {
                return ResolvedExternalPdf(uri, displayTitle)
            }
            val copiedFile = copyToDeterministicLocalFile(context, uri) ?: return null
            return ResolvedExternalPdf(Uri.fromFile(copiedFile), displayTitle)
        }

        return null
    }

    private fun tryTakePersistableReadPermission(context: Context, uri: Uri): Boolean {
        return try {
            context.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
            context.contentResolver.persistedUriPermissions.any {
                it.uri == uri && it.isReadPermission
            }
        } catch (_: SecurityException) {
            false
        } catch (_: UnsupportedOperationException) {
            false
        }
    }

    private fun canOpenReadable(context: Context, uri: Uri): Boolean {
        return runCatching {
            context.contentResolver.openFileDescriptor(uri, "r")?.use { true } ?: false
        }.getOrDefault(false)
    }

    private fun copyToDeterministicLocalFile(context: Context, uri: Uri): File? {
        val importedDir = File(context.filesDir, IMPORTED_DIR_NAME).apply { mkdirs() }
        val tempFile = File(importedDir, "tmp_${System.nanoTime()}.pdf")
        return try {
            val digest = MessageDigest.getInstance("SHA-256")
            var totalBytes = 0L
            val input = context.contentResolver.openInputStream(uri) ?: return null
            input.use { src ->
                FileOutputStream(tempFile).use { dst ->
                    val buffer = ByteArray(32 * 1024)
                    while (true) {
                        val read = src.read(buffer)
                        if (read <= 0) break
                        digest.update(buffer, 0, read)
                        dst.write(buffer, 0, read)
                        totalBytes += read
                    }
                    dst.flush()
                }
            }
            if (totalBytes <= 0L) {
                tempFile.delete()
                return null
            }
            val sha256Hex = digest.digest().joinToString("") { "%02x".format(it) }
            val targetFile = File(importedDir, "$sha256Hex.pdf")
            if (targetFile.exists() && targetFile.length() == totalBytes) {
                tempFile.delete()
                return targetFile
            }
            if (targetFile.exists()) {
                targetFile.delete()
            }
            if (!tempFile.renameTo(targetFile)) {
                tempFile.copyTo(targetFile, overwrite = true)
                tempFile.delete()
            }
            targetFile
        } catch (_: Exception) {
            tempFile.delete()
            null
        }
    }
}

class MainActivity : ComponentActivity() {
    var keepImmersive: Boolean = false
    private var nextExternalRequestId = 1L
    private var pendingExternalPdf by mutableStateOf<ExternalPdfRequest?>(null)
    private var consumedShortcutKeyCode: Int = KeyEvent.KEYCODE_UNKNOWN

    private fun enqueueExternalIntent(intent: Intent?) {
        val uri = extractViewPdfUri(intent) ?: return
        pendingExternalPdf = ExternalPdfRequest(id = nextExternalRequestId++, uri = uri)
    }

    private fun updateStylusButtonState(ev: MotionEvent?) {
        if (ev == null) return
        val hasStylus = (0 until ev.pointerCount).any { idx ->
            val tt = ev.getToolType(idx)
            tt == MotionEvent.TOOL_TYPE_STYLUS || tt == MotionEvent.TOOL_TYPE_ERASER
        }
        if (hasStylus) {
            val mask = MotionEvent.BUTTON_STYLUS_PRIMARY or
                    MotionEvent.BUTTON_STYLUS_SECONDARY or
                    MotionEvent.BUTTON_SECONDARY or
                    MotionEvent.BUTTON_TERTIARY
            val isEraserTip = (0 until ev.pointerCount).any { ev.getToolType(it) == MotionEvent.TOOL_TYPE_ERASER }
            StylusHardwareState.isSideButtonPressed = isEraserTip || ((ev.buttonState and mask) != 0)
        }

        val hasMouse = (0 until ev.pointerCount).any { idx ->
            ev.getToolType(idx) == MotionEvent.TOOL_TYPE_MOUSE
        } || ev.isFromSource(InputDevice.SOURCE_MOUSE)
        if (hasMouse) {
            val action = ev.actionMasked
            val secondaryDown = (ev.buttonState and MotionEvent.BUTTON_SECONDARY) != 0
            val isSecondaryButtonAction =
                (action == MotionEvent.ACTION_BUTTON_PRESS || action == MotionEvent.ACTION_BUTTON_RELEASE) &&
                        ev.actionButton == MotionEvent.BUTTON_SECONDARY
            if (secondaryDown || isSecondaryButtonAction) {
                StylusHardwareState.lastMouseSecondaryEventUptimeMs = SystemClock.uptimeMillis()
            }
            StylusHardwareState.isMouseSecondaryPressed = when (action) {
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> false
                MotionEvent.ACTION_BUTTON_RELEASE ->
                    if (ev.actionButton == MotionEvent.BUTTON_SECONDARY) false else secondaryDown
                else -> secondaryDown
            }
        }
    }

    override fun dispatchTouchEvent(ev: MotionEvent?): Boolean {
        updateStylusButtonState(ev)
        val handled = super.dispatchTouchEvent(ev)
        if (!handled && ev != null && StylusHardwareState.suppressMouseBack) {
            val isMouse = (0 until ev.pointerCount).any { ev.getToolType(it) == MotionEvent.TOOL_TYPE_MOUSE } ||
                    ev.isFromSource(InputDevice.SOURCE_MOUSE)
            if (isMouse) {
                val isSecondary = (ev.buttonState and MotionEvent.BUTTON_SECONDARY) != 0
                val justReleasedSecondary = ev.actionMasked == MotionEvent.ACTION_UP &&
                        (SystemClock.uptimeMillis() - StylusHardwareState.lastMouseSecondaryEventUptimeMs) < 140L
                if (isSecondary || justReleasedSecondary) return true
            }
        }
        return handled
    }

    override fun dispatchGenericMotionEvent(ev: MotionEvent?): Boolean {
        updateStylusButtonState(ev)
        val handled = super.dispatchGenericMotionEvent(ev)
        if (!handled && ev != null && StylusHardwareState.suppressMouseBack) {
            val action = ev.actionMasked
            if ((action == MotionEvent.ACTION_BUTTON_PRESS || action == MotionEvent.ACTION_BUTTON_RELEASE) &&
                ev.actionButton == MotionEvent.BUTTON_SECONDARY
            ) {
                return true
            }
        }
        return handled
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_BACK && StylusHardwareState.suppressMouseBack) {
            val isMouseBack = event.isFromSource(InputDevice.SOURCE_MOUSE) ||
                    StylusHardwareState.isMouseSecondaryPressed ||
                    (SystemClock.uptimeMillis() - StylusHardwareState.lastMouseSecondaryEventUptimeMs) < 180L
            if (isMouseBack) return true
        }

        if (event.action == KeyEvent.ACTION_UP &&
            consumedShortcutKeyCode != KeyEvent.KEYCODE_UNKNOWN &&
            event.keyCode == consumedShortcutKeyCode
        ) {
            consumedShortcutKeyCode = KeyEvent.KEYCODE_UNKNOWN
            return true
        }

        val focused = currentFocus
        val isTextEditorFocused = focused != null && (focused is EditText || focused.onCheckIsTextEditor())
        if (!isTextEditorFocused) {
            val handler = KeyboardShortcutHost.activeHandler
            if (handler != null && handler(event)) {
                if (event.action == KeyEvent.ACTION_DOWN) {
                    consumedShortcutKeyCode = event.keyCode
                }
                return true
            }
        }

        return super.dispatchKeyEvent(event)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            enqueueExternalIntent(intent)
            lifecycleScope.launch {
                OverlayImageGarbageCollector.runOnColdStartOnce(applicationContext)
            }
        }
        enableEdgeToEdge()
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Surface(modifier = Modifier.fillMaxSize(), color = Color(0xFF121214)) {
                    TipPdfApp(
                        externalPdfRequest = pendingExternalPdf,
                        onExternalPdfHandled = { handledId ->
                            if (pendingExternalPdf?.id == handledId) {
                                pendingExternalPdf = null
                            }
                        }
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        enqueueExternalIntent(intent)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && keepImmersive) {
            val controller = WindowCompat.getInsetsController(window, window.decorView)
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        }
    }
}

@Composable
internal fun ReaderWindowEffects(immersive: Boolean, keepScreenOn: Boolean) {
    val view = LocalView.current
    DisposableEffect(view, immersive, keepScreenOn) {
        val activity = view.context.findActivity()
        (activity as? MainActivity)?.keepImmersive = immersive
        val window = activity?.window
        if (window != null) {
            if (keepScreenOn) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            val controller = WindowCompat.getInsetsController(window, view)
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (immersive) controller.hide(WindowInsetsCompat.Type.systemBars())
            else controller.show(WindowInsetsCompat.Type.systemBars())
        }
        onDispose {
            val act = view.context.findActivity()
            act?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            if (immersive) {
                (act as? MainActivity)?.keepImmersive = false
                act?.window?.let { w -> WindowCompat.getInsetsController(w, view).show(WindowInsetsCompat.Type.systemBars()) }
            }
        }
    }
}

class PdfController(context: Context, uri: Uri) {
    private val lock = Any()
    private var isClosed = false
    private val fileDescriptor: ParcelFileDescriptor = openPdfFileDescriptor(context, uri)
    private val renderer: PdfRenderer = PdfRenderer(fileDescriptor)

    val pageCount: Int = renderer.pageCount

    val defaultAspectRatio: Float = if (pageCount > 0) {
        renderer.openPage(0).use { page ->
            if (page.height > 0) page.width.toFloat() / page.height.toFloat() else 0.707f
        }
    } else 0.707f

    private val maxMemoryKb = (Runtime.getRuntime().maxMemory() / 1024).toInt()
    private val cacheSizeKb = (maxMemoryKb / 5).coerceIn(24 * 1024, 128 * 1024)
    private val thumbCacheSizeKb = (maxMemoryKb / 12).coerceIn(8 * 1024, 24 * 1024)

    private val bitmapCache = object : LruCache<String, Bitmap>(cacheSizeKb) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
    }

    private val thumbCache = object : LruCache<Int, Bitmap>(thumbCacheSizeKb) {
        override fun sizeOf(key: Int, value: Bitmap): Int = value.byteCount / 1024
    }

    fun getCachedPage(pageIndex: Int, preserveImagesDark: Boolean): Bitmap? {
        if (pageIndex !in 0 until pageCount) return null
        return bitmapCache.get(if (preserveImagesDark) "${pageIndex}_ANATOMY_V2" else "${pageIndex}_BASE")
    }

    fun getCachedThumb(pageIndex: Int): Bitmap? = if (pageIndex in 0 until pageCount) thumbCache.get(pageIndex) else null

    suspend fun renderThumbnail(pageIndex: Int, targetWidthPx: Int = 340): Bitmap? =
        withContext(Dispatchers.IO) {
            if (pageIndex !in 0 until pageCount) return@withContext null
            thumbCache.get(pageIndex)?.let { return@withContext it }
            synchronized(lock) {
                if (isClosed || pageIndex !in 0 until pageCount) return@withContext null
                thumbCache.get(pageIndex)?.let { return@withContext it }
                renderer.openPage(pageIndex).use { page ->
                    val aspect = page.height.toFloat() / page.width.toFloat()
                    val w = targetWidthPx.coerceIn(180, 420)
                    val h = (w * aspect).roundToInt().coerceIn(100, 620)
                    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                    bmp.eraseColor(AndroidColor.WHITE)
                    page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    thumbCache.put(pageIndex, bmp)
                    bmp
                }
            }
        }

    private fun renderBasePageLocked(pageIndex: Int, targetWidthPx: Int): Bitmap? {
        if (isClosed || pageIndex !in 0 until pageCount) return null
        val baseKey = "${pageIndex}_BASE"
        val desiredWidth = targetWidthPx.coerceIn(760, 2400)
        bitmapCache.get(baseKey)?.let { cached ->
            if (cached.width >= (desiredWidth * 0.82f).roundToInt() || cached.height >= 2780) {
                return cached
            }
        }
        return renderer.openPage(pageIndex).use { page ->
            val aspectRatio = page.height.toFloat() / page.width.toFloat()
            var width = desiredWidth
            var height = (width * aspectRatio).roundToInt().coerceAtLeast(1)
            if (height > 2800) {
                height = 2800
                width = (height / aspectRatio).roundToInt().coerceAtLeast(1)
            }
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(AndroidColor.WHITE)
            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            bitmapCache.put(baseKey, bitmap)
            bitmapCache.remove("${pageIndex}_ANATOMY_V2")
            bitmap
        }
    }

    suspend fun renderPage(pageIndex: Int, targetWidthPx: Int, preserveImagesDark: Boolean): Bitmap? =
        withContext(Dispatchers.IO) {
            if (pageIndex !in 0 until pageCount) return@withContext null
            val targetKey = if (preserveImagesDark) "${pageIndex}_ANATOMY_V2" else "${pageIndex}_BASE"
            val desiredWidth = targetWidthPx.coerceIn(760, 2400)
            bitmapCache.get(targetKey)?.let { cached ->
                if (cached.width >= (desiredWidth * 0.82f).roundToInt() || cached.height >= 2780) {
                    return@withContext cached
                }
            }

            val baseBitmap = synchronized(lock) { renderBasePageLocked(pageIndex, desiredWidth) } ?: return@withContext null
            if (!preserveImagesDark) return@withContext baseBitmap

            val processed = applyAnatomyDarkMode(baseBitmap)
            synchronized(lock) { if (!isClosed) bitmapCache.put(targetKey, processed) }
            processed
        }

    suspend fun ensureThumbnail(context: Context, uriString: String): String? =
        withContext(Dispatchers.IO) {
            val dir = File(context.filesDir, "pdf_thumbs").apply { mkdirs() }
            val outFile = File(dir, "thumb_${uriString.hashCode().toUInt().toString(16)}.jpg")
            if (outFile.exists() && outFile.length() > 0L) return@withContext outFile.absolutePath

            val thumbBitmap = synchronized(lock) {
                if (isClosed || pageCount <= 0) return@synchronized null
                renderer.openPage(0).use { page ->
                    val aspect = page.height.toFloat() / page.width.toFloat()
                    val w = 360
                    val h = (w * aspect).roundToInt().coerceIn(180, 540)
                    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                    bmp.eraseColor(AndroidColor.WHITE)
                    page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    bmp
                }
            } ?: return@withContext null

            val saved = runCatching {
                FileOutputStream(outFile).use { fos -> thumbBitmap.compress(Bitmap.CompressFormat.JPEG, 82, fos) }
                outFile.absolutePath
            }.getOrNull()

            thumbBitmap.recycle()
            saved
        }

    fun close() {
        synchronized(lock) {
            if (!isClosed) {
                isClosed = true
                bitmapCache.evictAll()
                thumbCache.evictAll()
                renderer.close()
                fileDescriptor.close()
            }
        }
    }
}

private fun invertLightnessPreserveHue(pixel: Int): Int {
    val r = ((pixel ushr 16) and 0xFF) / 255f
    val g = ((pixel ushr 8) and 0xFF) / 255f
    val b = (pixel and 0xFF) / 255f
    val maxC = max(r, max(g, b))
    val minC = min(r, min(g, b))
    val l = (maxC + minC) * 0.5f
    val d = maxC - minC
    val newL = 0.08f + (1f - l) * 0.83f
    if (d < 0.0001f) {
        val v = (newL * 255f).roundToInt().coerceIn(0, 255)
        return (0xFF shl 24) or (v shl 16) or (v shl 8) or v
    }
    val s = if (l > 0.5f) d / (2f - maxC - minC) else d / (maxC + minC)
    val h = when (maxC) {
        r -> ((g - b) / d + (if (g < b) 6f else 0f)) / 6f
        g -> ((b - r) / d + 2f) / 6f
        else -> ((r - g) / d + 4f) / 6f
    }
    val q = if (newL < 0.5f) newL * (1f + s) else newL + s - newL * s
    val p = 2f * newL - q
    fun hueToRgb(tRaw: Float): Int {
        var t = tRaw
        if (t < 0f) t += 1f
        if (t > 1f) t -= 1f
        val v = when {
            t < 1f / 6f -> p + (q - p) * 6f * t
            t < 0.5f -> q
            t < 2f / 3f -> p + (q - p) * (2f / 3f - t) * 6f
            else -> p
        }
        return (v * 255f).roundToInt().coerceIn(0, 255)
    }
    return (0xFF shl 24) or (hueToRgb(h + 1f / 3f) shl 16) or (hueToRgb(h) shl 8) or hueToRgb(h - 1f / 3f)
}

private fun applyAnatomyDarkMode(source: Bitmap): Bitmap {
    val width = source.width
    val height = source.height
    val origPixels = IntArray(width * height)
    source.getPixels(origPixels, 0, width, 0, 0, width, height)

    var lumSum = 0L
    var lumSamples = 0
    var sy = 0
    while (sy < height) {
        val rowOff = sy * width
        var sx = 0
        while (sx < width) {
            val p = origPixels[rowOff + sx]
            lumSum += (((p ushr 16) and 0xFF) * 77 + ((p ushr 8) and 0xFF) * 150 + (p and 0xFF) * 29) ushr 8
            lumSamples++
            sx += 10
        }
        sy += 10
    }
    if (lumSamples > 0 && (lumSum / lumSamples) < 115L) return source

    val cellSize = (min(width, height) / 90).coerceIn(8, 16)
    val cols = (width + cellSize - 1) / cellSize
    val rows = (height + cellSize - 1) / cellSize
    val totalCells = rows * cols
    val marginC = max(1, cols / 45)
    val marginR = max(1, rows / 45)
    val candidate = BooleanArray(totalCells)
    val strong = BooleanArray(totalCells)

    for (row in marginR until (rows - marginR)) {
        val yStart = row * cellSize
        val yEnd = min(yStart + cellSize, height)
        for (col in marginC until (cols - marginC)) {
            val xStart = col * cellSize
            val xEnd = min(xStart + cellSize, width)
            var sampled = 0; var chromatic = 0; var midtone = 0
            var y = yStart
            while (y < yEnd) {
                val rowOff = y * width
                var x = xStart
                while (x < xEnd) {
                    val p = origPixels[rowOff + x]
                    val r = (p ushr 16) and 0xFF; val g = (p ushr 8) and 0xFF; val b = p and 0xFF
                    val lum = (r * 77 + g * 150 + b * 29) ushr 8
                    if (max(r, max(g, b)) - min(r, min(g, b)) > 20 && lum < 246) chromatic++
                    if (lum in 38..218) midtone++
                    sampled++; x += 2
                }
                y += 2
            }
            if (sampled > 0) {
                val isStrong = (chromatic * 100 >= sampled * 12) || (midtone * 100 >= sampled * 36)
                val isSchematic = chromatic >= 2 && (chromatic * 100 >= sampled * 3)
                if (isStrong || isSchematic) {
                    val idx = row * cols + col
                    candidate[idx] = true
                    if (isStrong) strong[idx] = true
                }
            }
        }
    }

    val dilated = BooleanArray(totalCells)
    for (r in 0 until rows) {
        for (c in 0 until cols) {
            if (!candidate[r * cols + c]) continue
            for (nr in max(0, r - 2)..min(rows - 1, r + 2)) {
                val off = nr * cols
                for (nc in max(0, c - 2)..min(cols - 1, c + 2)) dilated[off + nc] = true
            }
        }
    }

    val visited = BooleanArray(totalCells)
    val queue = IntArray(totalCells)
    val preservedRects = ArrayList<IntArray>()

    for (start in 0 until totalCells) {
        if (!dilated[start] || visited[start]) continue
        var head = 0; var tail = 0
        queue[tail++] = start; visited[start] = true
        var minR = rows; var maxR = -1; var minC = cols; var maxC = -1; var candCount = 0; var strongCount = 0

        while (head < tail) {
            val cur = queue[head++]
            val cr = cur / cols; val cc = cur % cols
            if (candidate[cur]) {
                candCount++; if (strong[cur]) strongCount++
                if (cr < minR) minR = cr; if (cr > maxR) maxR = cr
                if (cc < minC) minC = cc; if (cc > maxC) maxC = cc
            }
            for (dr in -1..1) {
                val nr = cr + dr
                if (nr !in 0 until rows) continue
                for (dc in -1..1) {
                    if (dr == 0 && dc == 0) continue
                    val nc = cc + dc
                    if (nc !in 0 until cols) continue
                    val nIdx = nr * cols + nc
                    if (dilated[nIdx] && !visited[nIdx]) { visited[nIdx] = true; queue[tail++] = nIdx }
                }
            }
        }

        if (maxR < minR || maxC < minC) continue
        val boxW = maxC - minC + 1; val boxH = maxR - minR + 1
        if (boxH < 4 || boxW < 4 || candCount < 10) continue
        if (boxW > cols * 0.85f && boxH < rows * 0.14f) continue
        if (boxH > rows * 0.85f && boxW < cols * 0.12f) continue
        if (strongCount < 6 && candCount.toFloat() / (boxW * boxH) < 0.06f) continue

        preservedRects.add(
            intArrayOf(
                (minC * cellSize - 4).coerceIn(0, width - 1),
                (minR * cellSize - 4).coerceIn(0, height - 1),
                ((maxC + 1) * cellSize + 4).coerceIn(0, width),
                ((maxR + 1) * cellSize + 4).coerceIn(0, height)
            )
        )
    }

    val outPixels = IntArray(width * height) { i -> invertLightnessPreserveHue(origPixels[i]) }
    for (rect in preservedRects) {
        for (y in rect[1] until rect[3]) {
            val rowOff = y * width
            for (x in rect[0] until rect[2]) {
                val p = origPixels[rowOff + x]
                val r = (((p ushr 16) and 0xFF) * 235) ushr 8
                val g = (((p ushr 8) and 0xFF) * 235) ushr 8
                val b = ((p and 0xFF) * 235) ushr 8
                outPixels[rowOff + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
    }
    return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply { setPixels(outPixels, 0, width, 0, 0, width, height) }
}

@Composable
fun TipPdfApp(
    externalPdfRequest: ExternalPdfRequest? = null,
    onExternalPdfHandled: (Long) -> Unit = {}
) {
    val context = LocalContext.current

    var activeUriString by rememberSaveable { mutableStateOf<String?>(null) }
    var activeNotebookId by rememberSaveable { mutableStateOf<String?>(null) }
    var activeTitle by rememberSaveable { mutableStateOf("") }
    var activePageIndex by rememberSaveable { mutableIntStateOf(0) }
    var darkModeName by rememberSaveable { mutableStateOf(DarkMode.LIGHT.name) }
    var fitModeName by rememberSaveable { mutableStateOf(FitMode.FIT_PAGE.name) }
    var viewModeName by rememberSaveable { mutableStateOf(ViewMode.CONTINUOUS.name) }
    var showControls by rememberSaveable { mutableStateOf(false) }

    var recentPdfs by remember { mutableStateOf(RecentPdfStore.load(context)) }
    var notebooks by remember { mutableStateOf(InfiniteNotebookStore.loadList(context)) }
    var viewerSettings by remember { mutableStateOf(ViewerSettingsStore.load(context)) }
    var drawingConfig by remember { mutableStateOf(DrawingConfigStore.load(context)) }

    var pendingPhotoUris by remember { mutableStateOf<List<Uri>?>(null) }
    var showConverterSheet by remember { mutableStateOf(false) }
    var showNotebookCreator by remember { mutableStateOf(false) }
    var showStandalonePackageImport by remember { mutableStateOf(false) }
    var exportingRecentPackage by remember { mutableStateOf<RecentPdf?>(null) }
    var importingRequestId by remember { mutableStateOf<Long?>(null) }

    val darkMode = DarkMode.fromName(darkModeName)
    val fitMode = FitMode.fromName(fitModeName)
    val viewMode = ViewMode.fromName(viewModeName)

    fun updateSettings(newSettings: ViewerSettings) {
        viewerSettings = newSettings
        ViewerSettingsStore.save(context, newSettings)
    }

    fun updateDrawingConfig(newConfig: DrawingConfig) {
        drawingConfig = newConfig
        DrawingConfigStore.save(context, newConfig)
    }

    fun openPdfUri(uri: Uri, startPage: Int? = null, knownTitle: String? = null) {
        val uriStr = uri.toString()
        val existing = recentPdfs.firstOrNull { it.uriString == uriStr }
        val title = knownTitle?.takeIf { it.isNotBlank() && it != "Adsız Belge" }
            ?: existing?.title?.takeIf { it.isNotBlank() }
            ?: knownTitle?.takeIf { it.isNotBlank() }
            ?: resolveDisplayName(context, uri)
        recentPdfs = RecentPdfStore.recordOpen(context, uriStr, title)
        pendingPhotoUris = null
        showConverterSheet = false
        showNotebookCreator = false
        showStandalonePackageImport = false
        exportingRecentPackage = null
        activeNotebookId = null
        activeTitle = title
        activePageIndex = startPage ?: existing?.lastPage ?: 0
        showControls = false
        activeUriString = uriStr
    }

    LaunchedEffect(externalPdfRequest?.id) {
        val request = externalPdfRequest ?: return@LaunchedEffect
        importingRequestId = request.id
        try {
            val resolved = withContext(Dispatchers.IO) {
                ExternalPdfImporter.resolve(context, request.uri)
            }
            if (importingRequestId == request.id) {
                if (resolved != null) {
                    openPdfUri(resolved.uri, knownTitle = resolved.displayTitle)
                } else {
                    Toast.makeText(context, "PDF dosyası açılamadı.", Toast.LENGTH_SHORT).show()
                }
            }
        } finally {
            if (importingRequestId == request.id) {
                importingRequestId = null
            }
            onExternalPdfHandled(request.id)
        }
    }

    val pdfPickerLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: SecurityException) {}
            openPdfUri(uri)
        }
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
        if (uris.isNotEmpty()) pendingPhotoUris = uris
    }

    val activeNotebook = remember(activeNotebookId, notebooks) {
        activeNotebookId?.let { id -> notebooks.firstOrNull { it.id == id } }
    }
    val currentUriStr = activeUriString

    Box(modifier = Modifier.fillMaxSize()) {
        when {
        activeNotebook != null -> {
            InfiniteNotebookScreen(
                meta = activeNotebook,
                drawingConfig = drawingConfig,
                onUpdateDrawingConfig = { updateDrawingConfig(it) },
                onOpenExportedPdf = { uri, title ->
                    notebooks = InfiniteNotebookStore.loadList(context)
                    openPdfUri(uri, startPage = 0, knownTitle = title)
                },
                onClose = {
                    activeNotebookId = null
                    notebooks = InfiniteNotebookStore.loadList(context)
                },
                recentPdfs = recentPdfs,
                onOpenPdfAtPage = { uri, title, pageIdx ->
                    notebooks = InfiniteNotebookStore.loadList(context)
                    openPdfUri(uri, startPage = pageIdx, knownTitle = title)
                },
                immersiveMode = viewerSettings.immersiveMode,
                keepScreenOn = viewerSettings.keepScreenOn
            )
        }

        currentUriStr != null -> {
            BackHandler { activeUriString = null }
            key(currentUriStr) {
                PdfReaderScreen(
                    uriString = currentUriStr,
                    title = activeTitle,
                    initialPageIndex = activePageIndex,
                    darkMode = darkMode,
                    fitMode = fitMode,
                    viewMode = viewMode,
                    viewerSettings = viewerSettings,
                    drawingConfig = drawingConfig,
                    showControls = showControls,
                    onSetShowControls = { showControls = it },
                    onToggleControls = { showControls = !showControls },
                    onChangeDarkMode = { darkModeName = darkMode.next().name },
                    onToggleFitMode = { fitModeName = fitMode.toggle().name },
                    onToggleViewMode = { viewModeName = viewMode.toggle().name },
                    onSelectViewMode = { viewModeName = it.name },
                    onUpdateSettings = { updateSettings(it) },
                    onUpdateDrawingConfig = { updateDrawingConfig(it) },
                    onPickNewPdf = { pdfPickerLauncher.launch(arrayOf("application/pdf")) },
                    onOpenExportedPdf = { uri, title -> openPdfUri(uri, startPage = 0, knownTitle = title) },
                    onClose = { activeUriString = null },
                    onRemoveBrokenRecent = {
                        recentPdfs = RecentPdfStore.remove(context, currentUriStr)
                        activeUriString = null
                    },
                    onMetadataReady = { pageCount, thumbPath ->
                        recentPdfs = RecentPdfStore.updateMetadata(context, currentUriStr, pageCount, thumbPath)
                    },
                    onPageChanged = { pageIdx, pageCount ->
                        activePageIndex = pageIdx
                        recentPdfs = RecentPdfStore.updateProgress(context, currentUriStr, pageIdx, pageCount)
                    }
                )
            }
        }

        else -> {
            ReaderWindowEffects(immersive = false, keepScreenOn = false)
            HomeLibraryScreen(
                recentPdfs = recentPdfs,
                notebooks = notebooks,
                onPickNewPdf = { pdfPickerLauncher.launch(arrayOf("application/pdf")) },
                onCreateNotebook = { showNotebookCreator = true },
                onOpenNotebook = { nb -> activeNotebookId = nb.id },
                onDeleteNotebook = { nb -> notebooks = InfiniteNotebookStore.delete(context, nb.id) },
                onStartPhotoToPdf = { photoPickerLauncher.launch("image/*") },
                onOpenConverter = { showConverterSheet = true },
                onOpenRecent = { item -> openPdfUri(Uri.parse(item.uriString), startPage = item.lastPage, knownTitle = item.title) },
                onExportRecentPackage = { item -> exportingRecentPackage = item },
                onRemoveRecent = { item -> recentPdfs = RecentPdfStore.remove(context, item.uriString) }
            )

            if (showNotebookCreator) {
                InfiniteNotebookCreatorDialog(
                    onDismiss = { showNotebookCreator = false },
                    onCreated = { created ->
                        showNotebookCreator = false
                        notebooks = InfiniteNotebookStore.loadList(context)
                        activeNotebookId = created.id
                    }
                )
            }

            val photos = pendingPhotoUris
            if (photos != null) {
                PhotoToPdfDialog(
                    initialUris = photos,
                    onDismiss = { pendingPhotoUris = null },
                    onOpenGeneratedPdf = { uri, title ->
                        pendingPhotoUris = null
                        openPdfUri(uri = uri, startPage = 0, knownTitle = title)
                    }
                )
            }

            if (showConverterSheet) {
                PdfConverterSheet(
                    recentPdfs = recentPdfs,
                    onOpenNotePackageImport = {
                        showConverterSheet = false
                        showStandalonePackageImport = true
                    },
                    onDismiss = { showConverterSheet = false },
                    onOpenGeneratedPdf = { uri, title ->
                        showConverterSheet = false
                        openPdfUri(uri = uri, startPage = 0, knownTitle = title)
                    }
                )
            }

            if (showStandalonePackageImport) {
                StandalonePackageImportDialog(
                    recentPdfs = recentPdfs,
                    onOpenPdfWithNotes = { uri, title ->
                        showStandalonePackageImport = false
                        openPdfUri(uri = uri, startPage = 0, knownTitle = title)
                    },
                    onDismiss = { showStandalonePackageImport = false }
                )
            }

            val pkgTarget = exportingRecentPackage
            if (pkgTarget != null) {
                ExportNotePackageDialog(
                    sourceUri = Uri.parse(pkgTarget.uriString),
                    sourceTitle = pkgTarget.title,
                    knownPageCount = pkgTarget.pageCount,
                    onDismiss = { exportingRecentPackage = null }
                )
            }
        }
    }

        if (importingRequestId != null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.55f)),
                contentAlignment = Alignment.Center
            ) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = Color(0xFF1E1F24)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.5.dp)
                        Text("PDF açılıyor...", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HomeLibraryScreen(
    recentPdfs: List<RecentPdf>,
    notebooks: List<InfiniteNotebookMeta>,
    onPickNewPdf: () -> Unit,
    onCreateNotebook: () -> Unit,
    onOpenNotebook: (InfiniteNotebookMeta) -> Unit,
    onDeleteNotebook: (InfiniteNotebookMeta) -> Unit,
    onStartPhotoToPdf: () -> Unit,
    onOpenConverter: () -> Unit,
    onOpenRecent: (RecentPdf) -> Unit,
    onExportRecentPackage: (RecentPdf) -> Unit,
    onRemoveRecent: (RecentPdf) -> Unit
) {
    var searchQuery by rememberSaveable { mutableStateOf("") }
    val filteredPdfs = remember(recentPdfs, searchQuery) {
        val q = searchQuery.trim()
        if (q.isEmpty()) recentPdfs else recentPdfs.filter { it.title.contains(q, ignoreCase = true) }
    }

    Scaffold(
        containerColor = Color(0xFF121214),
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color(0xFF121214), titleContentColor = Color.White),
                title = {
                    Column {
                        Text("uPDF", fontWeight = FontWeight.Bold, fontSize = 22.sp)
                        Text("Tıp Çalışma & Not Alanı", fontSize = 12.sp, color = Color(0xFF9E9EA8))
                    }
                },
                actions = {
                    Button(onClick = onPickNewPdf, shape = RoundedCornerShape(12.dp), modifier = Modifier.padding(end = 12.dp)) {
                        Text("+ PDF Aç", fontWeight = FontWeight.SemiBold)
                    }
                }
            )
        }
    ) { innerPadding ->
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 185.dp),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier.fillMaxSize().padding(innerPadding)
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                QuickToolsRow(onCreateNotebook, onStartPhotoToPdf, onOpenConverter)
            }

            if (notebooks.isNotEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Sonsuz Not Defterlerim", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = Color.White)
                            Text("${notebooks.size} defter", fontSize = 13.sp, color = Color(0xFF9E9EA8))
                        }
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            items(notebooks, key = { it.id }) { nb ->
                                NotebookShelfCard(nb, onOpen = { onOpenNotebook(nb) }, onDelete = { onDeleteNotebook(nb) })
                            }
                        }
                    }
                }
            }

            if (recentPdfs.isEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Box(modifier = Modifier.fillMaxWidth().padding(top = 28.dp), contentAlignment = Alignment.Center) {
                        Surface(shape = RoundedCornerShape(24.dp), color = Color(0xFF1E1F24), modifier = Modifier.widthIn(max = 480.dp)) {
                            Column(modifier = Modifier.padding(28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.size(60.dp)) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Text("PDF", fontWeight = FontWeight.ExtraBold, fontSize = 18.sp, color = MaterialTheme.colorScheme.onPrimaryContainer)
                                    }
                                }
                                Spacer(modifier = Modifier.height(16.dp))
                                Text("Henüz PDF Açmadın", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = Color.White)
                                Spacer(modifier = Modifier.height(8.dp))
                                Text("Ders slaytı açabilir veya yukarıdan sonsuz akışlı not defteri oluşturup hemen yazmaya başlayabilirsin.", style = MaterialTheme.typography.bodyMedium, color = Color(0xFFB4B4BE))
                                Spacer(modifier = Modifier.height(20.dp))
                                Button(onClick = onPickNewPdf, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth().height(48.dp)) {
                                    Text("Cihazdan PDF Seç", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    }
                }
            } else {
                if (recentPdfs.size >= 2) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            singleLine = true,
                            placeholder = { Text("Son açılanlarda ara (örn. anatomi, kurul)...") },
                            trailingIcon = { if (searchQuery.isNotEmpty()) TextButton(onClick = { searchQuery = "" }) { Text("Temizle") } },
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }

                if (searchQuery.isBlank() && recentPdfs.isNotEmpty()) {
                    val latest = recentPdfs.first()
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        ContinueReadingCard(item = latest, onClick = { onOpenRecent(latest) })
                    }
                }

                item(span = { GridItemSpan(maxLineSpan) }) {
                    Row(modifier = Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text(if (searchQuery.isBlank()) "Son Açılan PDF'ler" else "Arama Sonuçları", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = Color.White)
                        Text("${filteredPdfs.size} belge", fontSize = 13.sp, color = Color(0xFF9E9EA8))
                    }
                }

                if (filteredPdfs.isEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Box(modifier = Modifier.fillMaxWidth().padding(vertical = 36.dp), contentAlignment = Alignment.Center) {
                            Text("\"$searchQuery\" ile eşleşen belge bulunamadı.", color = Color(0xFF9E9EA8))
                        }
                    }
                } else {
                    items(filteredPdfs, key = { it.uriString }) { item ->
                        RecentPdfCard(
                            item = item,
                            onOpen = { onOpenRecent(item) },
                            onExportPackage = { onExportRecentPackage(item) },
                            onRemove = { onRemoveRecent(item) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun NotebookShelfCard(meta: InfiniteNotebookMeta, onOpen: () -> Unit, onDelete: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = Color(0xFF1D1F28)),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f)),
        shape = RoundedCornerShape(15.dp),
        modifier = Modifier.width(185.dp).clickable(onClick = onOpen)
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier.size(26.dp).clip(RoundedCornerShape(7.dp)).background(Color(meta.paperTheme.bgArgb))
                        .border(1.dp, Color.White.copy(alpha = 0.3f), RoundedCornerShape(7.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Text("∞", color = if (meta.paperTheme == NotebookPaperTheme.DARK) Color.White else Color(0xFF1E222B), fontWeight = FontWeight.ExtraBold, fontSize = 14.sp)
                }
                Spacer(modifier = Modifier.width(8.dp))
                Text(meta.template.label, color = Color(0xFFFFB74D), fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            }
            Spacer(modifier = Modifier.height(8.dp))
            Text(meta.title, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.heightIn(min = 36.dp))
            Spacer(modifier = Modifier.height(6.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(formatRelativeTime(meta.updatedMs), fontSize = 11.sp, color = Color(0xFF9494A0))
                TextButton(onClick = onDelete, contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp), modifier = Modifier.height(26.dp)) {
                    Text("Sil", fontSize = 11.sp, color = Color(0xFFCF7B7B))
                }
            }
        }
    }
}

@Composable
private fun QuickToolsRow(onCreateNotebook: () -> Unit, onStartPhotoToPdf: () -> Unit, onOpenConverter: () -> Unit) {
    val isCompactWidth = LocalConfiguration.current.screenWidthDp < COMPACT_SCREEN_WIDTH_DP
    Row(
        modifier = if (isCompactWidth) {
            Modifier.fillMaxWidth().height(IntrinsicSize.Min)
        } else {
            Modifier.fillMaxWidth()
        },
        horizontalArrangement = Arrangement.spacedBy(if (isCompactWidth) 8.dp else 10.dp)
    ) {
        val cardModifier = if (isCompactWidth) Modifier.weight(1f).fillMaxHeight() else Modifier.weight(1f)
        QuickToolCard("∞", "Not Defteri", "Sonsuz akışlı defter", Color(0xFFE67E22), onCreateNotebook, isCompactWidth, cardModifier)
        QuickToolCard("IMG", "Foto → PDF", "Fotoğrafları PDF yap", Color(0xFF3A7BD5), onStartPhotoToPdf, isCompactWidth, cardModifier)
        QuickToolCard("⇄", "Dönüştür", "Görsel, ZIP, Birleştir", Color(0xFF2E9E6F), onOpenConverter, isCompactWidth, cardModifier)
    }
}

@Composable
private fun QuickToolCard(
    badge: String,
    title: String,
    subtitle: String,
    accentColor: Color,
    onClick: () -> Unit,
    isCompactWidth: Boolean,
    modifier: Modifier = Modifier
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = Color(0xFF1B1D24)),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f)),
        shape = RoundedCornerShape(if (isCompactWidth) 14.dp else 16.dp),
        modifier = modifier.clickable(onClick = onClick)
    ) {
        if (isCompactWidth) {
            Column(
                modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Top
            ) {
                Surface(color = accentColor.copy(alpha = 0.2f), shape = RoundedCornerShape(10.dp), modifier = Modifier.size(34.dp)) {
                    Box(contentAlignment = Alignment.Center) { Text(badge, color = accentColor, fontWeight = FontWeight.ExtraBold, fontSize = 14.sp) }
                }
                Spacer(modifier = Modifier.height(7.dp))
                Text(
                    title,
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    subtitle,
                    color = Color(0xFF9E9EA8),
                    fontSize = 11.sp,
                    lineHeight = 13.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center
                )
            }
        } else {
            Row(modifier = Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Surface(color = accentColor.copy(alpha = 0.2f), shape = RoundedCornerShape(10.dp), modifier = Modifier.size(38.dp)) {
                    Box(contentAlignment = Alignment.Center) { Text(badge, color = accentColor, fontWeight = FontWeight.ExtraBold, fontSize = 15.sp) }
                }
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(subtitle, color = Color(0xFF9E9EA8), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun ContinueReadingCard(item: RecentPdf, onClick: () -> Unit) {
    val isCompactWidth = LocalConfiguration.current.screenWidthDp < COMPACT_SCREEN_WIDTH_DP
    val progress = if (item.pageCount > 0) ((item.lastPage + 1).toFloat() / item.pageCount).coerceIn(0f, 1f) else 0f
    val info = buildString {
        if (item.pageCount > 0) append("Sayfa ${item.lastPage + 1} / ${item.pageCount}")
        val rel = formatRelativeTime(item.lastOpenedMs)
        if (rel.isNotEmpty()) { if (isNotEmpty()) append(" • "); append(rel) }
    }
    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF1D2029)), shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(if (isCompactWidth) 14.dp else 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            PdfThumbnailBox(
                item.thumbPath,
                Modifier
                    .width(if (isCompactWidth) 76.dp else 84.dp)
                    .height(if (isCompactWidth) 100.dp else 106.dp)
                    .clip(RoundedCornerShape(10.dp))
            )
            Spacer(modifier = Modifier.width(if (isCompactWidth) 12.dp else 16.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text("KALDIĞIN YERDEN DEVAM ET", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                Spacer(modifier = Modifier.height(6.dp))
                Text(item.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Spacer(modifier = Modifier.height(if (isCompactWidth) 8.dp else 10.dp))
                if (item.pageCount > 0) {
                    LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)))
                    Spacer(modifier = Modifier.height(6.dp))
                }
                if (isCompactWidth) {
                    if (info.isNotEmpty()) {
                        Text(info, fontSize = 12.sp, color = Color(0xFFB0B0BA), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Spacer(modifier = Modifier.height(8.dp))
                    }
                    FilledTonalButton(
                        onClick = onClick,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
                        modifier = Modifier.align(Alignment.End).defaultMinSize(minHeight = 34.dp)
                    ) {
                        Text("Devam Et", fontSize = 13.sp, maxLines = 1, softWrap = false)
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(info, fontSize = 12.sp, color = Color(0xFFB0B0BA), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        FilledTonalButton(onClick = onClick, contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)) {
                            Text("Devam Et", fontSize = 13.sp, maxLines = 1, softWrap = false)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RecentPdfCard(
    item: RecentPdf,
    onOpen: () -> Unit,
    onExportPackage: () -> Unit,
    onRemove: () -> Unit
) {
    var showCardMenu by remember { mutableStateOf(false) }
    val progress = if (item.pageCount > 0) ((item.lastPage + 1).toFloat() / item.pageCount).coerceIn(0f, 1f) else 0f
    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF1C1D22)), shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth().clickable(onClick = onOpen)) {
        Column(modifier = Modifier.padding(12.dp)) {
            Box(modifier = Modifier.fillMaxWidth().height(145.dp).clip(RoundedCornerShape(10.dp))) {
                PdfThumbnailBox(item.thumbPath, Modifier.fillMaxSize())
                if (item.pageCount > 0) {
                    Surface(color = Color.Black.copy(alpha = 0.72f), shape = RoundedCornerShape(8.dp), modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp)) {
                        Text("${item.lastPage + 1}/${item.pageCount}", color = Color.White, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp))
                    }
                }
            }
            Spacer(modifier = Modifier.height(10.dp))
            Text(item.title, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.heightIn(min = 38.dp))
            Spacer(modifier = Modifier.height(6.dp))
            if (item.pageCount > 0) {
                LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)))
                Spacer(modifier = Modifier.height(6.dp))
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(formatRelativeTime(item.lastOpenedMs), fontSize = 11.sp, color = Color(0xFF9494A0), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Box {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .clickable { showCardMenu = true }
                    ) {
                        Text("⋮", color = Color(0xFFB4B4BE), fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    }
                    DropdownMenu(
                        expanded = showCardMenu,
                        onDismissRequest = { showCardMenu = false },
                        containerColor = Color(0xFF23252D)
                    ) {
                        DropdownMenuItem(
                            text = { Text("📦 Not Paketini Yedekle / Paylaş", color = Color.White) },
                            onClick = {
                                showCardMenu = false
                                onExportPackage()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Listeden Kaldır", color = Color(0xFFEF9A9A)) },
                            onClick = {
                                showCardMenu = false
                                onRemove()
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PdfThumbnailBox(thumbPath: String?, modifier: Modifier = Modifier) {
    var bitmap by remember(thumbPath) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(thumbPath) {
        bitmap = if (thumbPath != null) withContext(Dispatchers.IO) { runCatching { BitmapFactory.decodeFile(thumbPath) }.getOrNull() } else null
    }
    Box(modifier = modifier.background(Color(0xFF2B2D35)), contentAlignment = Alignment.Center) {
        val bmp = bitmap
        if (bmp != null) Image(bitmap = bmp.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        else Text("PDF", color = Color(0xFF8E909C), fontWeight = FontWeight.Bold, fontSize = 15.sp)
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
private fun PdfReaderScreen(
    uriString: String,
    title: String,
    initialPageIndex: Int,
    darkMode: DarkMode,
    fitMode: FitMode,
    viewMode: ViewMode,
    viewerSettings: ViewerSettings,
    drawingConfig: DrawingConfig,
    showControls: Boolean,
    onSetShowControls: (Boolean) -> Unit,
    onToggleControls: () -> Unit,
    onChangeDarkMode: () -> Unit,
    onToggleFitMode: () -> Unit,
    onToggleViewMode: () -> Unit,
    onSelectViewMode: (ViewMode) -> Unit,
    onUpdateSettings: (ViewerSettings) -> Unit,
    onUpdateDrawingConfig: (DrawingConfig) -> Unit,
    onPickNewPdf: () -> Unit,
    onOpenExportedPdf: (Uri, String) -> Unit,
    onClose: () -> Unit,
    onRemoveBrokenRecent: () -> Unit,
    onMetadataReady: (pageCount: Int, thumbPath: String?) -> Unit,
    onPageChanged: (pageIndex: Int, pageCount: Int) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val pdfUri = remember(uriString) { Uri.parse(uriString) }

    val annotationState = rememberPdfAnnotationState(uriString)
    val ghostSheetState = rememberPdfGhostSheetState(uriString)
    val bookmarkState = rememberPageBookmarkState(uriString)
    val marginState = rememberPageMarginState(uriString)
    val stylusTracker = remember { StylusTracker() }
    val pageLocator = remember { ViewportPageLocator() }

    var activeToolName by rememberSaveable { mutableStateOf(DrawingTool.NONE.name) }
    var stylusOnly by rememberSaveable { mutableStateOf(true) }
    var penColorIdx by rememberSaveable { mutableIntStateOf(0) }
    var highlighterColorIdx by rememberSaveable { mutableIntStateOf(0) }
    var penSizeIdx by rememberSaveable { mutableIntStateOf(1) }
    var highlighterSizeIdx by rememberSaveable { mutableIntStateOf(1) }
    var activeTapeColorArgb by rememberSaveable { mutableIntStateOf(OverlayPalettes.tapeColors[0]) }
    var activeTapeOpacity by rememberSaveable { mutableFloatStateOf(1f) }

    var editingColorSlot by remember { mutableStateOf<Pair<Boolean, Int>?>(null) }
    var editingSizeSlot by remember { mutableStateOf<Pair<Boolean, Int>?>(null) }
    var cropEditRequest by remember { mutableStateOf<Pair<Int, ImageNoteItem>?>(null) }
    var pendingImageAnchor by remember { mutableStateOf<SpawnAnchor?>(null) }
    var showLayerDialog by remember { mutableStateOf(false) }
    var selectedOverlayId by remember { mutableStateOf<Long?>(null) }
    var revealedTapeIds by remember { mutableStateOf(emptySet<Long>()) }
    var textEditorRequest by remember { mutableStateOf<TextEditorRequest?>(null) }
    var showExportDialog by remember { mutableStateOf(false) }
    var showNotePackageHub by remember { mutableStateOf(false) }
    var showNotePackageExport by remember { mutableStateOf(false) }
    var pendingImportPackageUri by remember { mutableStateOf<Uri?>(null) }
    var lastTapeToggleMs by remember { mutableLongStateOf(0L) }

    val activeTool = DrawingTool.fromName(activeToolName)
    val safePenColorIdx = penColorIdx.coerceIn(0, drawingConfig.penColors.lastIndex)
    val safeHlColorIdx = highlighterColorIdx.coerceIn(0, drawingConfig.highlighterColors.lastIndex)
    val safePenSizeIdx = penSizeIdx.coerceIn(0, drawingConfig.penWidths.lastIndex)
    val safeHlSizeIdx = highlighterSizeIdx.coerceIn(0, drawingConfig.highlighterWidths.lastIndex)

    val penColorArgb = drawingConfig.penColors[safePenColorIdx]
    val highlighterColorArgb = drawingConfig.highlighterColors[safeHlColorIdx]
    val penWidthNorm = drawingConfig.penWidths[safePenSizeIdx]
    val highlighterWidthNorm = drawingConfig.highlighterWidths[safeHlSizeIdx]

    val selectedTapeEntry = if (activeTool == DrawingTool.TAPE) {
        selectedOverlayId?.let { annotationState.findStudyTape(it) }
    } else null

    var scale by remember { mutableFloatStateOf(1f) }
    var offsetX by remember { mutableFloatStateOf(0f) }
    var offsetY by remember { mutableFloatStateOf(0f) }
    var showGoToPageDialog by remember { mutableStateOf(false) }
    var showSettingsSheet by remember { mutableStateOf(false) }
    var showMarginSheet by remember { mutableStateOf(false) }
    var showPageGrid by remember { mutableStateOf(false) }
    var showClearPageDialog by remember { mutableStateOf(false) }
    var showOverflowMenu by remember { mutableStateOf(false) }
    var showSourceNotebookPicker by remember { mutableStateOf(false) }
    var pendingNotebookMatch by remember { mutableStateOf<Pair<InfiniteNotebookMeta, InfiniteNotebookContent>?>(null) }
    var activeGhostSheetPage by rememberSaveable(uriString) { mutableStateOf<Int?>(null) }
    var isToolbarCollapsed by remember(uriString) { mutableStateOf(false) }
    var editingBookmarkPage by remember(uriString) { mutableStateOf<Int?>(null) }
    var quickBookmarkPromptPage by remember(uriString) { mutableStateOf<Int?>(null) }

    val jumpRequests = remember { MutableSharedFlow<Int>(extraBufferCapacity = 4) }
    val scrollRequests = remember { MutableSharedFlow<Float>(extraBufferCapacity = 8) }

    val pdfResult = remember(pdfUri) { runCatching { PdfController(context, pdfUri) } }
    val controller = pdfResult.getOrNull()
    val errorMessage = pdfResult.exceptionOrNull()?.localizedMessage

    var currentPageIndex by remember {
        mutableIntStateOf(
            if (controller != null && controller.pageCount > 0) initialPageIndex.coerceIn(0, controller.pageCount - 1) else 0
        )
    }

    val multiPageGroups = remember(controller?.pageCount, viewerSettings.multiPageLayout, viewerSettings.separateCoverPage) {
        val count = controller?.pageCount ?: 0
        buildMultiPageGroups(count, viewerSettings.multiPageLayout, viewerSettings.separateCoverPage)
    }
    val activeGroupIndex = if (viewMode == ViewMode.MULTI_PAGE_FIT && multiPageGroups.isNotEmpty()) {
        findMultiPageGroupIndex(multiPageGroups, currentPageIndex)
    } else 0
    val activeGroupPages = if (viewMode == ViewMode.MULTI_PAGE_FIT && multiPageGroups.isNotEmpty()) {
        multiPageGroups[activeGroupIndex]
    } else listOf(currentPageIndex)
    val currentActiveGroupPages by rememberUpdatedState(activeGroupPages)

    fun jumpToAdjacentMultiGroup(delta: Int) {
        if (multiPageGroups.isEmpty()) return
        val targetGroup = (activeGroupIndex + delta).coerceIn(0, multiPageGroups.lastIndex)
        if (targetGroup != activeGroupIndex) {
            val targetPage = multiPageGroups[targetGroup].first()
            scale = 1f; offsetX = 0f; offsetY = 0f
            jumpRequests.tryEmit(targetPage)
        }
    }

    val notePackagePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            pendingImportPackageUri = uri
        }
    }

    val overlayImagePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        val anchor = pendingImageAnchor ?: controller?.let {
            pageLocator.resolveCenterAnchor(scale, offsetX, offsetY, currentPageIndex, it.defaultAspectRatio)
        }
        pendingImageAnchor = null
        if (uri != null && anchor != null) {
            val pageAspect = anchor.pageAspect.coerceIn(0.15f, 6.0f)
            val scaleAtPick = anchor.scaleAtCapture.coerceAtLeast(1f)
            scope.launch {
                val imported = OverlayImageStore.importImage(context, uri) ?: return@launch
                val (filePath, imgAspect) = imported
                val desiredW = (0.42f / scaleAtPick).coerceIn(0.12f, 0.46f)
                val (pw, ph) = computeProportionalImageSize(
                    desiredWidthPx = desiredW * pageAspect,
                    aspectRatio = imgAspect,
                    minWidthPx = 0.08f * pageAspect,
                    minHeightPx = 0.06f,
                    maxWidthPx = 0.85f * pageAspect,
                    maxHeightPx = 0.68f
                )
                val wNorm = pw / pageAspect
                val hNorm = ph
                val anchorMargin = marginState.effectiveMargin(anchor.pageIndex)
                val minX = anchorMargin.xPdfMin + 0.01f
                val maxX = (anchorMargin.xPdfMax - wNorm).coerceAtLeast(minX)
                val minY = anchorMargin.yPdfMin + 0.01f
                val maxY = (anchorMargin.yPdfMax - hNorm).coerceAtLeast(minY)
                val item = ImageNoteItem(
                    id = nextUniqueId(),
                    xNorm = (anchor.xNorm - wNorm * 0.5f).coerceIn(minX, maxX),
                    yNorm = (anchor.yNorm - hNorm * 0.5f).coerceIn(minY, maxY),
                    widthNorm = wNorm,
                    heightNorm = hNorm,
                    filePath = filePath
                )
                annotationState.addImageNote(anchor.pageIndex, item)
                selectedOverlayId = item.id
            }
        }
    }

    LaunchedEffect(activeTool) {
        selectedOverlayId = null
        OverlayGestureState.clearSelectionBounds()
        if (activeTool == DrawingTool.NONE) {
            isToolbarCollapsed = false
        }
    }
    LaunchedEffect(isToolbarCollapsed) {
        if (isToolbarCollapsed) {
            pageLocator.toolbarHeightPx = 0f
        }
    }
    DisposableEffect(Unit) {
        onDispose { OverlayGestureState.clearSelectionBounds() }
    }

    BackHandler(enabled = showPageGrid || activeTool != DrawingTool.NONE) {
        when {
            showPageGrid -> showPageGrid = false
            activeTool != DrawingTool.NONE -> activeToolName = DrawingTool.NONE.name
        }
    }

    LaunchedEffect(quickBookmarkPromptPage) {
        if (quickBookmarkPromptPage != null) {
            delay(2500L)
            quickBookmarkPromptPage = null
        }
    }
    LaunchedEffect(
        currentPageIndex,
        activeTool,
        showPageGrid,
        activeGhostSheetPage,
        showSettingsSheet,
        showMarginSheet,
        showOverflowMenu,
        editingBookmarkPage
    ) {
        quickBookmarkPromptPage = null
    }

    ReaderWindowEffects(
        immersive = controller != null &&
                viewerSettings.immersiveMode &&
                !showControls &&
                !showGoToPageDialog &&
                !showSettingsSheet &&
                !showMarginSheet &&
                !showPageGrid &&
                !showClearPageDialog &&
                !showExportDialog &&
                !showNotePackageHub &&
                !showNotePackageExport &&
                pendingImportPackageUri == null &&
                !showLayerDialog &&
                !showSourceNotebookPicker &&
                pendingNotebookMatch == null &&
                activeGhostSheetPage == null &&
                editingBookmarkPage == null &&
                cropEditRequest == null &&
                textEditorRequest == null &&
                editingColorSlot == null &&
                editingSizeSlot == null,
        keepScreenOn = controller != null && viewerSettings.keepScreenOn
    )

    DisposableEffect(controller) { onDispose { controller?.close() } }

    LaunchedEffect(controller, uriString) {
        if (controller != null) {
            val thumbPath = controller.ensureThumbnail(context, uriString)
            onMetadataReady(controller.pageCount, thumbPath)
        }
    }

    fun resetZoom() {
        scale = 1f; offsetX = 0f; offsetY = 0f
    }

    fun applyCenteredZoom(factor: Float) {
        val vpW = pageLocator.viewerWidthPx.coerceAtLeast(1f)
        val vpH = pageLocator.viewerHeightPx.coerceAtLeast(1f)
        val oldScale = scale
        val newScale = (oldScale * factor).coerceIn(1f, viewerSettings.maxZoom)
        if (newScale <= 1.001f) {
            resetZoom()
            return
        }
        val ratio = newScale / oldScale
        val cx = vpW * 0.5f
        val cy = vpH * 0.5f
        val rawX = offsetX * ratio + cx * (1f - ratio)
        val rawY = offsetY * ratio + cy * (1f - ratio)
        scale = newScale
        offsetX = rawX.coerceIn(-vpW * (newScale - 1f), 0f)
        offsetY = rawY.coerceIn(-vpH * (newScale - 1f), 0f)
    }

    fun toggleCurrentPageBookmark() {
        if (controller == null || controller.pageCount <= 0) return
        val created = bookmarkState.toggleBookmark(currentPageIndex)
        quickBookmarkPromptPage = if (created != null) currentPageIndex else null
    }

    fun jumpToAdjacentBookmark(forward: Boolean) {
        if (controller == null || controller.pageCount <= 0) return
        val target = if (forward) {
            bookmarkState.nextBookmarkedPage(currentPageIndex)
        } else {
            bookmarkState.prevBookmarkedPage(currentPageIndex)
        }
        if (target != null && target in 0 until controller.pageCount) {
            quickBookmarkPromptPage = null
            resetZoom()
            jumpRequests.tryEmit(target)
        } else {
            val msg = when {
                bookmarkState.count == 0 -> "Bu belgede yer imi yok"
                forward -> "Sonraki yer imi yok"
                else -> "Önceki yer imi yok"
            }
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
        }
    }

    val currentKeyHandler by rememberUpdatedState(newValue = { event: KeyEvent ->
        val hasBlockingDialog = showGoToPageDialog ||
                showClearPageDialog ||
                showExportDialog ||
                showNotePackageHub ||
                showNotePackageExport ||
                pendingImportPackageUri != null ||
                showLayerDialog ||
                showSourceNotebookPicker ||
                pendingNotebookMatch != null ||
                activeGhostSheetPage != null ||
                editingBookmarkPage != null ||
                cropEditRequest != null ||
                textEditorRequest != null ||
                editingColorSlot != null ||
                editingSizeSlot != null
        if (hasBlockingDialog) {
            false
        } else if (showPageGrid || showSettingsSheet || showMarginSheet || showOverflowMenu) {
            if (event.action == KeyEvent.ACTION_DOWN && event.keyCode == KeyEvent.KEYCODE_ESCAPE && event.repeatCount == 0) {
                when {
                    showOverflowMenu -> showOverflowMenu = false
                    showMarginSheet -> showMarginSheet = false
                    showSettingsSheet -> showSettingsSheet = false
                    showPageGrid -> showPageGrid = false
                }
                true
            } else false
        } else if (controller == null || controller.pageCount <= 0) {
            false
        } else {
            val bookmarkShortcutHandled = dispatchBookmarkShortcutKey(
                event = event,
                onToggleBookmark = { toggleCurrentPageBookmark() },
                onEditBookmark = {
                    quickBookmarkPromptPage = null
                    editingBookmarkPage = currentPageIndex
                },
                onPrevBookmark = { jumpToAdjacentBookmark(forward = false) },
                onNextBookmark = { jumpToAdjacentBookmark(forward = true) }
            )
            if (bookmarkShortcutHandled) {
                true
            } else {
                val vpH = pageLocator.viewerHeightPx.coerceAtLeast(480f)
                dispatchDocumentShortcutKey(
                event = event,
                onUndo = { if (annotationState.canUndo) annotationState.undo() },
                onRedo = { if (annotationState.canRedo) annotationState.redo() },
                onNavLeft = {
                    when (viewMode) {
                        ViewMode.SINGLE_PAGE -> {
                            if (currentPageIndex > 0) {
                                resetZoom()
                                jumpRequests.tryEmit(currentPageIndex - 1)
                            }
                        }
                        ViewMode.MULTI_PAGE_FIT -> jumpToAdjacentMultiGroup(-1)
                        ViewMode.CONTINUOUS -> scrollRequests.tryEmit(-vpH * 0.24f)
                    }
                },
                onNavRight = {
                    when (viewMode) {
                        ViewMode.SINGLE_PAGE -> {
                            if (currentPageIndex < controller.pageCount - 1) {
                                resetZoom()
                                jumpRequests.tryEmit(currentPageIndex + 1)
                            }
                        }
                        ViewMode.MULTI_PAGE_FIT -> jumpToAdjacentMultiGroup(1)
                        ViewMode.CONTINUOUS -> scrollRequests.tryEmit(vpH * 0.24f)
                    }
                },
                onNavUp = {
                    when (viewMode) {
                        ViewMode.SINGLE_PAGE -> {
                            if (scale > 1.001f) {
                                val minY = -vpH * (scale - 1f)
                                offsetY = (offsetY + vpH * 0.20f).coerceIn(minY, 0f)
                            } else if (currentPageIndex > 0) {
                                resetZoom()
                                jumpRequests.tryEmit(currentPageIndex - 1)
                            }
                        }
                        ViewMode.MULTI_PAGE_FIT -> {
                            if (scale > 1.001f) {
                                val minY = -vpH * (scale - 1f)
                                offsetY = (offsetY + vpH * 0.20f).coerceIn(minY, 0f)
                            } else {
                                jumpToAdjacentMultiGroup(-1)
                            }
                        }
                        ViewMode.CONTINUOUS -> scrollRequests.tryEmit(-vpH * 0.24f)
                    }
                },
                onNavDown = {
                    when (viewMode) {
                        ViewMode.SINGLE_PAGE -> {
                            if (scale > 1.001f) {
                                val minY = -vpH * (scale - 1f)
                                offsetY = (offsetY - vpH * 0.20f).coerceIn(minY, 0f)
                            } else if (currentPageIndex < controller.pageCount - 1) {
                                resetZoom()
                                jumpRequests.tryEmit(currentPageIndex + 1)
                            }
                        }
                        ViewMode.MULTI_PAGE_FIT -> {
                            if (scale > 1.001f) {
                                val minY = -vpH * (scale - 1f)
                                offsetY = (offsetY - vpH * 0.20f).coerceIn(minY, 0f)
                            } else {
                                jumpToAdjacentMultiGroup(1)
                            }
                        }
                        ViewMode.CONTINUOUS -> scrollRequests.tryEmit(vpH * 0.24f)
                    }
                },
                onPageUp = {
                    when (viewMode) {
                        ViewMode.SINGLE_PAGE -> {
                            if (currentPageIndex > 0) {
                                resetZoom()
                                jumpRequests.tryEmit(currentPageIndex - 1)
                            }
                        }
                        ViewMode.MULTI_PAGE_FIT -> jumpToAdjacentMultiGroup(-1)
                        ViewMode.CONTINUOUS -> scrollRequests.tryEmit(-vpH * 0.85f)
                    }
                },
                onPageDown = {
                    when (viewMode) {
                        ViewMode.SINGLE_PAGE -> {
                            if (currentPageIndex < controller.pageCount - 1) {
                                resetZoom()
                                jumpRequests.tryEmit(currentPageIndex + 1)
                            }
                        }
                        ViewMode.MULTI_PAGE_FIT -> jumpToAdjacentMultiGroup(1)
                        ViewMode.CONTINUOUS -> scrollRequests.tryEmit(vpH * 0.85f)
                    }
                },
                onZoomIn = { applyCenteredZoom(1.22f) },
                onZoomOut = { applyCenteredZoom(1f / 1.22f) },
                onResetZoom = { resetZoom() },
                onEscape = {
                    when {
                        selectedOverlayId != null -> {
                            selectedOverlayId = null
                            OverlayGestureState.clearSelectionBounds()
                            true
                        }
                        activeTool != DrawingTool.NONE -> {
                            activeToolName = DrawingTool.NONE.name
                            true
                        }
                        showControls -> {
                            onSetShowControls(false)
                            true
                        }
                        else -> true
                    }
                }
            )
            }
        }
    })

    DisposableEffect(Unit) {
        StylusHardwareState.suppressMouseBack = true
        val wrapper: (KeyEvent) -> Boolean = { ev -> currentKeyHandler(ev) }
        KeyboardShortcutHost.activeHandler = wrapper
        onDispose {
            StylusHardwareState.suppressMouseBack = false
            if (KeyboardShortcutHost.activeHandler === wrapper) {
                KeyboardShortcutHost.activeHandler = null
            }
        }
    }

    val safeToggleControls: () -> Unit = {
        quickBookmarkPromptPage = null
        if (System.currentTimeMillis() - lastTapeToggleMs > 350L) onToggleControls()
    }

    val currentViewMode by rememberUpdatedState(viewMode)
    val overlayCallbacks = remember(annotationState, marginState) {
        OverlayCallbacks(
            onSelectItem = { selectedOverlayId = it },
            onToggleTapeReveal = { id ->
                lastTapeToggleMs = System.currentTimeMillis()
                revealedTapeIds = if (id in revealedTapeIds) revealedTapeIds - id else revealedTapeIds + id
            },
            onEditTextNote = { pIdx, note ->
                textEditorRequest = TextEditorRequest(pIdx, existing = note, xNorm = note.xNorm, yNorm = note.yNorm)
            },
            onEditImageCrop = { pIdx, img ->
                cropEditRequest = pIdx to img
            },
            onDuplicateImage = { pIdx, img ->
                val m = marginState.effectiveMargin(pIdx)
                val (loExpX, hiExpX) = computeLooseImageAxisBounds(img.widthNorm, m.scaleX, minVisibleDpPx = 0.06f)
                val (loExpY, hiExpY) = computeLooseImageAxisBounds(img.heightNorm, m.scaleY, minVisibleDpPx = 0.06f)
                val copy = img.copy(
                    id = nextUniqueId(),
                    xNorm = (img.xNorm + 0.04f).coerceIn(loExpX - m.left, hiExpX - m.left),
                    yNorm = (img.yNorm + 0.04f).coerceIn(loExpY - m.top, hiExpY - m.top)
                )
                annotationState.addImageNote(pIdx, copy)
                selectedOverlayId = copy.id
            },
            onDuplicateText = { pIdx, note ->
                val m = marginState.effectiveMargin(pIdx)
                val minX = m.xPdfMin
                val maxX = (m.xPdfMax - note.widthNorm).coerceAtLeast(minX)
                val minY = m.yPdfMin
                val maxY = (m.yPdfMax - 0.10f).coerceAtLeast(minY)
                val copy = note.copy(
                    id = nextUniqueId(),
                    xNorm = (note.xNorm + 0.04f).coerceIn(minX, maxX),
                    yNorm = (note.yNorm + 0.04f).coerceIn(minY, maxY)
                )
                annotationState.addTextNote(pIdx, copy)
                selectedOverlayId = copy.id
            },
            onDuplicateTape = { pIdx, tape ->
                val m = marginState.effectiveMargin(pIdx)
                val minX = m.xPdfMin
                val maxX = (m.xPdfMax - tape.widthNorm).coerceAtLeast(minX)
                val minY = m.yPdfMin
                val maxY = (m.yPdfMax - tape.heightNorm).coerceAtLeast(minY)
                val copy = tape.copy(
                    id = nextUniqueId(),
                    xNorm = (tape.xNorm + 0.03f).coerceIn(minX, maxX),
                    yNorm = (tape.yNorm + 0.05f).coerceIn(minY, maxY)
                )
                annotationState.addStudyTape(pIdx, copy)
                selectedOverlayId = copy.id
            },
            onMoveImageToPage = { fromPage, toPage, moved ->
                val destM = marginState.effectiveMargin(toPage)
                val (loExpX, hiExpX) = computeLooseImageAxisBounds(moved.widthNorm, destM.scaleX, minVisibleDpPx = 0.06f)
                val (loExpY, hiExpY) = computeLooseImageAxisBounds(moved.heightNorm, destM.scaleY, minVisibleDpPx = 0.06f)
                val safeMoved = moved.copy(
                    xNorm = moved.xNorm.coerceIn(loExpX - destM.left, hiExpX - destM.left),
                    yNorm = moved.yNorm.coerceIn(loExpY - destM.top, hiExpY - destM.top)
                )
                annotationState.moveImageNoteToPage(fromPage, toPage, safeMoved)
                if (currentViewMode == ViewMode.SINGLE_PAGE ||
                    (currentViewMode == ViewMode.MULTI_PAGE_FIT && toPage !in currentActiveGroupPages)
                ) {
                    resetZoom()
                    jumpRequests.tryEmit(toPage)
                }
                selectedOverlayId = safeMoved.id
            },
            onMoveTextToPage = { fromPage, toPage, moved ->
                val destM = marginState.effectiveMargin(toPage)
                val safeW = moved.widthNorm.coerceIn(0.14f, (0.94f * destM.scaleX).coerceAtLeast(0.14f))
                val safeMoved = moved.copy(
                    widthNorm = safeW,
                    xNorm = moved.xNorm.coerceIn(destM.xPdfMin, (destM.xPdfMax - safeW).coerceAtLeast(destM.xPdfMin)),
                    yNorm = moved.yNorm.coerceIn(destM.yPdfMin, (destM.yPdfMax - 0.06f).coerceAtLeast(destM.yPdfMin))
                )
                annotationState.moveTextNoteToPage(fromPage, toPage, safeMoved)
                if (currentViewMode == ViewMode.SINGLE_PAGE ||
                    (currentViewMode == ViewMode.MULTI_PAGE_FIT && toPage !in currentActiveGroupPages)
                ) {
                    resetZoom()
                    jumpRequests.tryEmit(toPage)
                }
                selectedOverlayId = safeMoved.id
            },
            onMoveTapeToPage = { fromPage, toPage, moved ->
                val destM = marginState.effectiveMargin(toPage)
                val safeW = moved.widthNorm.coerceIn(0.05f, (0.98f * destM.scaleX).coerceAtLeast(0.05f))
                val safeH = moved.heightNorm.coerceIn(0.022f, (0.98f * destM.scaleY).coerceAtLeast(0.022f))
                val safeMoved = moved.copy(
                    widthNorm = safeW,
                    heightNorm = safeH,
                    xNorm = moved.xNorm.coerceIn(destM.xPdfMin, (destM.xPdfMax - safeW).coerceAtLeast(destM.xPdfMin)),
                    yNorm = moved.yNorm.coerceIn(destM.yPdfMin, (destM.yPdfMax - safeH).coerceAtLeast(destM.yPdfMin))
                )
                annotationState.moveStudyTapeToPage(fromPage, toPage, safeMoved)
                if (currentViewMode == ViewMode.SINGLE_PAGE ||
                    (currentViewMode == ViewMode.MULTI_PAGE_FIT && toPage !in currentActiveGroupPages)
                ) {
                    resetZoom()
                    jumpRequests.tryEmit(toPage)
                }
                selectedOverlayId = safeMoved.id
            }
        )
    }

    LaunchedEffect(viewMode, viewerSettings.swipeDirection, viewerSettings.multiPageLayout, viewerSettings.separateCoverPage) {
        pageLocator.pageCoords.clear()
        resetZoom()
    }
    LaunchedEffect(viewerSettings.maxZoom) { if (scale > viewerSettings.maxZoom) resetZoom() }

    val backgroundColor = if (darkMode != DarkMode.LIGHT) Color(0xFF101010) else Color(0xFF2B2B2B)
    val allTapeIds = annotationState.allTapeIds()
    val hasAnyTapes = allTapeIds.isNotEmpty()
    val allTapesRevealed = hasAnyTapes && allTapeIds.all { it in revealedTapeIds }

    Box(modifier = Modifier.fillMaxSize().background(backgroundColor)) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .clipToBounds()
        ) {
            val containerWidthDp = maxWidth
            val containerHeightDp = maxHeight
            val density = LocalDensity.current
            val containerWidthPx = with(density) { containerWidthDp.toPx() }
            val containerHeightPx = with(density) { containerHeightDp.toPx() }
            val renderWidthPx = (containerWidthPx * 1.8f).roundToInt()

            LaunchedEffect(containerWidthPx, containerHeightPx) {
                pageLocator.viewerWidthPx = containerWidthPx
                pageLocator.viewerHeightPx = containerHeightPx
                resetZoom()
            }

            if (controller == null || controller.pageCount <= 0) {
                Column(
                    modifier = Modifier.fillMaxSize().padding(24.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = if (controller == null) "Bu PDF dosyasına erişilemedi." else "Bu PDF dosyasında sayfa yok.",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.error
                    )
                    if (!errorMessage.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text("Dosya taşınmış, silinmiş veya erişim izni sona ermiş olabilir.", color = Color(0xFFB4B4BE), fontSize = 13.sp)
                    }
                    Spacer(modifier = Modifier.height(20.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        OutlinedButton(onClick = onRemoveBrokenRecent) { Text("Listeden Kaldır") }
                        Button(onClick = onClose) { Text("Ana Sayfaya Dön") }
                    }
                }
            } else {
                when (viewMode) {
                    ViewMode.CONTINUOUS -> {
                        ContinuousPdfViewer(
                            controller = controller,
                            annotationState = annotationState,
                            marginState = marginState,
                            stylusTracker = stylusTracker,
                            pageLocator = pageLocator,
                            activeTool = activeTool,
                            drawingConfig = drawingConfig,
                            stylusOnly = stylusOnly,
                            penColorArgb = penColorArgb,
                            highlighterColorArgb = highlighterColorArgb,
                            penWidthNorm = penWidthNorm,
                            highlighterWidthNorm = highlighterWidthNorm,
                            selectedOverlayId = selectedOverlayId,
                            revealedTapeIds = revealedTapeIds,
                            overlayCallbacks = overlayCallbacks,
                            initialPageIndex = currentPageIndex,
                            renderWidthPx = renderWidthPx,
                            containerWidthDp = containerWidthDp,
                            containerHeightDp = containerHeightDp,
                            containerWidthPx = containerWidthPx,
                            containerHeightPx = containerHeightPx,
                            fitMode = fitMode,
                            darkMode = darkMode,
                            pageGapDp = viewerSettings.pageGap.dpValue,
                            doubleTapZoom = viewerSettings.doubleTapZoom,
                            maxZoom = viewerSettings.maxZoom,
                            scale = scale,
                            offsetX = offsetX,
                            offsetY = offsetY,
                            onTransformUpdate = { s, x, y -> scale = s; offsetX = x; offsetY = y },
                            onToggleControls = safeToggleControls,
                            jumpRequests = jumpRequests,
                            scrollRequests = scrollRequests,
                            onPageChanged = { idx ->
                                currentPageIndex = idx
                                onPageChanged(idx, controller.pageCount)
                            }
                        )
                    }

                    ViewMode.SINGLE_PAGE -> {
                        key(viewerSettings.swipeDirection) {
                            SinglePagePdfViewer(
                                controller = controller,
                                annotationState = annotationState,
                                marginState = marginState,
                                stylusTracker = stylusTracker,
                                pageLocator = pageLocator,
                                activeTool = activeTool,
                                drawingConfig = drawingConfig,
                                stylusOnly = stylusOnly,
                                penColorArgb = penColorArgb,
                                highlighterColorArgb = highlighterColorArgb,
                                penWidthNorm = penWidthNorm,
                                highlighterWidthNorm = highlighterWidthNorm,
                                selectedOverlayId = selectedOverlayId,
                                revealedTapeIds = revealedTapeIds,
                                overlayCallbacks = overlayCallbacks,
                                initialPageIndex = currentPageIndex,
                                renderWidthPx = renderWidthPx,
                                containerWidthDp = containerWidthDp,
                                containerHeightDp = containerHeightDp,
                                containerWidthPx = containerWidthPx,
                                containerHeightPx = containerHeightPx,
                                darkMode = darkMode,
                                backgroundColor = backgroundColor,
                                swipeDirection = viewerSettings.swipeDirection,
                                doubleTapZoom = viewerSettings.doubleTapZoom,
                                maxZoom = viewerSettings.maxZoom,
                                scale = scale,
                                offsetX = offsetX,
                                offsetY = offsetY,
                                onTransformUpdate = { s, x, y -> scale = s; offsetX = x; offsetY = y },
                                onToggleControls = safeToggleControls,
                                jumpRequests = jumpRequests,
                                onPageChanged = { idx ->
                                    currentPageIndex = idx
                                    onPageChanged(idx, controller.pageCount)
                                }
                            )
                        }
                    }

                    ViewMode.MULTI_PAGE_FIT -> {
                        key(viewerSettings.multiPageLayout, viewerSettings.separateCoverPage) {
                            MultiPageFitViewer(
                                controller = controller,
                                annotationState = annotationState,
                                marginState = marginState,
                                stylusTracker = stylusTracker,
                                pageLocator = pageLocator,
                                activeTool = activeTool,
                                drawingConfig = drawingConfig,
                                stylusOnly = stylusOnly,
                                penColorArgb = penColorArgb,
                                highlighterColorArgb = highlighterColorArgb,
                                penWidthNorm = penWidthNorm,
                                highlighterWidthNorm = highlighterWidthNorm,
                                selectedOverlayId = selectedOverlayId,
                                revealedTapeIds = revealedTapeIds,
                                overlayCallbacks = overlayCallbacks,
                                initialPageIndex = currentPageIndex,
                                containerWidthDp = containerWidthDp,
                                containerHeightDp = containerHeightDp,
                                containerWidthPx = containerWidthPx,
                                containerHeightPx = containerHeightPx,
                                darkMode = darkMode,
                                layout = viewerSettings.multiPageLayout,
                                separateCoverPage = viewerSettings.separateCoverPage,
                                doubleTapZoom = viewerSettings.doubleTapZoom,
                                maxZoom = viewerSettings.maxZoom,
                                scale = scale,
                                offsetX = offsetX,
                                offsetY = offsetY,
                                onTransformUpdate = { s, x, y -> scale = s; offsetX = x; offsetY = y },
                                onToggleControls = safeToggleControls,
                                jumpRequests = jumpRequests,
                                onPageChanged = { idx ->
                                    currentPageIndex = idx
                                    onPageChanged(idx, controller.pageCount)
                                }
                            )
                        }
                    }
                }
            }
        }

        // Üst okuma menüsü
        val isCompactWidth = LocalConfiguration.current.screenWidthDp < COMPACT_SCREEN_WIDTH_DP
        val isTopBarVisible = (showControls || controller == null) && !showPageGrid && activeTool == DrawingTool.NONE && activeGhostSheetPage == null
        LaunchedEffect(isTopBarVisible, isCompactWidth) {
            if (!isTopBarVisible || !isCompactWidth) showOverflowMenu = false
        }
        AnimatedVisibility(
            visible = isTopBarVisible,
            enter = slideInVertically { -it } + fadeIn(),
            exit = slideOutVertically { -it } + fadeOut(),
            modifier = Modifier.align(Alignment.TopCenter)
        ) {
            val currentBookmark = if (controller != null && controller.pageCount > 0) {
                bookmarkState.get(currentPageIndex)
            } else null

            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color(0xEB1C1C1E), titleContentColor = Color.White, actionIconContentColor = Color.White),
                navigationIcon = {
                    if (isCompactWidth) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .padding(start = 2.dp)
                                .size(40.dp)
                                .clip(CircleShape)
                                .clickable(onClick = onClose)
                        ) {
                            Text("←", color = Color.White, fontSize = 20.sp)
                        }
                    } else {
                        TextButton(onClick = onClose) { Text("←", color = Color.White, fontSize = 20.sp) }
                    }
                },
                title = {
                    Column {
                        Text(title.ifBlank { "uPDF" }, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (controller != null && controller.pageCount > 0) {
                            val pageSubtitle = if (viewMode == ViewMode.MULTI_PAGE_FIT) {
                                "Sayfa ${formatMultiPageRangeShort(activeGroupPages, controller.pageCount)}"
                            } else {
                                "Sayfa ${currentPageIndex + 1} / ${controller.pageCount}"
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Text(pageSubtitle, fontSize = 11.sp, color = Color(0xFFB4B4BE), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (currentBookmark != null && currentBookmark.normalizedLabel.isNotEmpty()) {
                                    Box(
                                        modifier = Modifier
                                            .size(6.dp)
                                            .clip(CircleShape)
                                            .background(Color(currentBookmark.color.argb))
                                    )
                                    Text(
                                        text = currentBookmark.normalizedLabel,
                                        fontSize = 11.sp,
                                        color = Color(currentBookmark.color.argb),
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                },
                actions = {
                    if (isCompactWidth) {
                        if (controller != null && controller.pageCount > 0) {
                            if (scale > 1.05f) {
                                Surface(
                                    color = Color.White.copy(alpha = 0.12f),
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier
                                        .padding(end = 2.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { resetZoom() }
                                ) {
                                    Text(
                                        text = "%100",
                                        color = Color.White,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 5.dp)
                                    )
                                }
                            }
                            TextButton(
                                onClick = { onSetShowControls(false); activeToolName = DrawingTool.PEN.name },
                                contentPadding = PaddingValues(horizontal = 6.dp),
                                modifier = Modifier.defaultMinSize(minWidth = 38.dp)
                            ) {
                                Text("✎ Çiz", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            }
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .combinedClickable(
                                        onClick = { toggleCurrentPageBookmark() },
                                        onLongClick = {
                                            quickBookmarkPromptPage = null
                                            editingBookmarkPage = currentPageIndex
                                        }
                                    )
                            ) {
                                BookmarkRibbonIcon(
                                    filled = currentBookmark != null,
                                    color = if (currentBookmark != null) Color(currentBookmark.color.argb) else Color.White,
                                    modifier = Modifier.size(19.dp)
                                )
                            }
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .clickable { showPageGrid = true }
                            ) {
                                Text("⊞", color = Color.White, fontSize = 17.sp)
                            }
                            Box {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .size(36.dp)
                                        .clip(CircleShape)
                                        .clickable { showOverflowMenu = true }
                                ) {
                                    Text("⋮", color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                                }
                                DropdownMenu(
                                    expanded = showOverflowMenu,
                                    onDismissRequest = { showOverflowMenu = false },
                                    containerColor = Color(0xFF23252D)
                                ) {
                                    DropdownMenuItem(
                                        text = { Text("Görünüm: ${viewMode.label}", color = Color.White) },
                                        onClick = {
                                            showOverflowMenu = false
                                            resetZoom()
                                            onToggleViewMode()
                                        }
                                    )
                                    if (viewMode == ViewMode.CONTINUOUS) {
                                        DropdownMenuItem(
                                            text = { Text("Sığdırma: ${fitMode.label}", color = Color.White) },
                                            onClick = {
                                                showOverflowMenu = false
                                                resetZoom()
                                                onToggleFitMode()
                                            }
                                        )
                                    }
                                    if (viewMode == ViewMode.MULTI_PAGE_FIT) {
                                        DropdownMenuItem(
                                            text = { Text("Düzen: ${viewerSettings.multiPageLayout.label}", color = Color.White) },
                                            onClick = {
                                                showOverflowMenu = false
                                                resetZoom()
                                                onUpdateSettings(viewerSettings.copy(multiPageLayout = viewerSettings.multiPageLayout.next()))
                                            }
                                        )
                                        if (viewerSettings.multiPageLayout == MultiPageLayout.SIDE_BY_SIDE_2) {
                                            DropdownMenuItem(
                                                text = {
                                                    Text(
                                                        "Kapak Sayfası Ayrı: ${if (viewerSettings.separateCoverPage) "Açık" else "Kapalı"}",
                                                        color = Color.White
                                                    )
                                                },
                                                onClick = {
                                                    showOverflowMenu = false
                                                    resetZoom()
                                                    onUpdateSettings(viewerSettings.copy(separateCoverPage = !viewerSettings.separateCoverPage))
                                                }
                                            )
                                        }
                                    }
                                    DropdownMenuItem(
                                        text = { Text("Tema: ${darkMode.label}", color = Color.White) },
                                        onClick = {
                                            showOverflowMenu = false
                                            onChangeDarkMode()
                                        }
                                    )
                                    HorizontalDivider(color = Color.White.copy(alpha = 0.1f))
                                    DropdownMenuItem(
                                        text = {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                BookmarkRibbonIcon(
                                                    filled = currentBookmark != null,
                                                    color = if (currentBookmark != null) Color(currentBookmark.color.argb) else Color.White,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                                Text(
                                                    text = if (currentBookmark != null) "Yer İmi Etiketi Düzenle (S.${currentPageIndex + 1})" else "Etiketli Yer İmi Ekle (S.${currentPageIndex + 1})",
                                                    color = Color.White
                                                )
                                            }
                                        },
                                        onClick = {
                                            showOverflowMenu = false
                                            quickBookmarkPromptPage = null
                                            editingBookmarkPage = currentPageIndex
                                        }
                                    )
                                    if (bookmarkState.count > 0) {
                                        DropdownMenuItem(
                                            text = { Text("‹ Önceki Yer İmi", color = Color.White) },
                                            onClick = {
                                                showOverflowMenu = false
                                                jumpToAdjacentBookmark(forward = false)
                                            }
                                        )
                                        DropdownMenuItem(
                                            text = { Text("› Sonraki Yer İmi", color = Color.White) },
                                            onClick = {
                                                showOverflowMenu = false
                                                jumpToAdjacentBookmark(forward = true)
                                            }
                                        )
                                    }
                                    DropdownMenuItem(
                                        text = {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                Text("⬚ Kenar Boşluğu (S.${currentPageIndex + 1})", color = Color.White)
                                                if (marginState.effectiveMargin(currentPageIndex).hasExpansion) {
                                                    Box(
                                                        modifier = Modifier
                                                            .size(7.dp)
                                                            .clip(CircleShape)
                                                            .background(Color(0xFF40C4FF))
                                                    )
                                                }
                                            }
                                        },
                                        onClick = {
                                            showOverflowMenu = false
                                            showMarginSheet = true
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                Text("👻 Hayalet Yaprak (S.${currentPageIndex + 1})", color = Color.White)
                                                if (ghostSheetState.hasSheetContent(currentPageIndex)) {
                                                    Box(
                                                        modifier = Modifier
                                                            .size(7.dp)
                                                            .clip(CircleShape)
                                                            .background(Color(0xFF40C4FF))
                                                    )
                                                }
                                            }
                                        },
                                        onClick = {
                                            showOverflowMenu = false
                                            onSetShowControls(false)
                                            activeGhostSheetPage = currentPageIndex
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("▦ Slayt Notu Aktar (Defterden)", color = Color.White) },
                                        onClick = {
                                            showOverflowMenu = false
                                            showSourceNotebookPicker = true
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("📦 Not Paketi (Yedekle / İçe Aktar)", color = Color.White) },
                                        onClick = {
                                            showOverflowMenu = false
                                            showNotePackageHub = true
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("⚙ Görünüm Ayarları", color = Color.White) },
                                        onClick = {
                                            showOverflowMenu = false
                                            showSettingsSheet = true
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("PDF Aç", color = Color.White) },
                                        onClick = {
                                            showOverflowMenu = false
                                            onPickNewPdf()
                                        }
                                    )
                                }
                            }
                        } else {
                            FilledTonalButton(onClick = onPickNewPdf, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp), modifier = Modifier.padding(end = 8.dp)) {
                                Text("PDF Aç")
                            }
                        }
                    } else {
                        if (controller != null && controller.pageCount > 0) {
                            TextButton(onClick = { onSetShowControls(false); activeToolName = DrawingTool.PEN.name }, contentPadding = PaddingValues(horizontal = 8.dp)) {
                                Text("✎ Çiz", fontWeight = FontWeight.SemiBold)
                            }
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(CircleShape)
                                    .combinedClickable(
                                        onClick = { toggleCurrentPageBookmark() },
                                        onLongClick = {
                                            quickBookmarkPromptPage = null
                                            editingBookmarkPage = currentPageIndex
                                        }
                                    )
                            ) {
                                BookmarkRibbonIcon(
                                    filled = currentBookmark != null,
                                    color = if (currentBookmark != null) Color(currentBookmark.color.argb) else Color.White,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            TextButton(onClick = { showPageGrid = true }, contentPadding = PaddingValues(horizontal = 8.dp)) { Text("⊞", fontSize = 18.sp) }
                            TextButton(onClick = { resetZoom(); onToggleViewMode() }, contentPadding = PaddingValues(horizontal = 8.dp)) { Text(viewMode.label) }
                            if (viewMode == ViewMode.CONTINUOUS) {
                                TextButton(onClick = { resetZoom(); onToggleFitMode() }, contentPadding = PaddingValues(horizontal = 8.dp)) { Text(fitMode.label) }
                            }
                            if (viewMode == ViewMode.MULTI_PAGE_FIT) {
                                TextButton(
                                    onClick = {
                                        resetZoom()
                                        onUpdateSettings(viewerSettings.copy(multiPageLayout = viewerSettings.multiPageLayout.next()))
                                    },
                                    contentPadding = PaddingValues(horizontal = 8.dp)
                                ) {
                                    Text(viewerSettings.multiPageLayout.shortLabel, fontWeight = FontWeight.SemiBold)
                                }
                            }
                            TextButton(onClick = onChangeDarkMode, contentPadding = PaddingValues(horizontal = 8.dp)) { Text(darkMode.label) }
                            if (scale > 1.05f) {
                                TextButton(onClick = { resetZoom() }, contentPadding = PaddingValues(horizontal = 8.dp)) { Text("%100") }
                            }
                            TextButton(
                                onClick = { onSetShowControls(false); activeGhostSheetPage = currentPageIndex },
                                contentPadding = PaddingValues(horizontal = 8.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(
                                        text = "👻 Yaprak",
                                        fontSize = 13.sp,
                                        fontWeight = if (ghostSheetState.hasSheetContent(currentPageIndex)) FontWeight.Bold else FontWeight.Medium
                                    )
                                    if (ghostSheetState.hasSheetContent(currentPageIndex)) {
                                        Box(
                                            modifier = Modifier
                                                .size(6.dp)
                                                .clip(CircleShape)
                                                .background(Color(0xFF40C4FF))
                                        )
                                    }
                                }
                            }
                            TextButton(onClick = { showSourceNotebookPicker = true }, contentPadding = PaddingValues(horizontal = 8.dp)) {
                                Text("▦ Aktar", fontSize = 13.sp)
                            }
                            TextButton(onClick = { showSettingsSheet = true }, contentPadding = PaddingValues(horizontal = 8.dp)) { Text("⚙", fontSize = 17.sp) }
                        }
                        FilledTonalButton(onClick = onPickNewPdf, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp), modifier = Modifier.padding(end = 8.dp)) {
                            Text("PDF Aç")
                        }
                    }
                }
            )
        }

        val isDrawingUiActive = controller != null && controller.pageCount > 0 && activeTool != DrawingTool.NONE && !showPageGrid && activeGhostSheetPage == null
        val restoreTabColorArgb = when (activeTool) {
            DrawingTool.PEN -> penColorArgb
            DrawingTool.HIGHLIGHTER -> highlighterColorArgb
            DrawingTool.TAPE -> selectedTapeEntry?.second?.colorArgb ?: activeTapeColorArgb
            else -> null
        }

        // Sabit 'Bitti' butonlu gizlenebilir araç çubuğu
        AnimatedVisibility(
            visible = isDrawingUiActive && !isToolbarCollapsed,
            enter = slideInVertically(tween(220)) { -it } + fadeIn(tween(180)),
            exit = slideOutVertically(tween(200)) { -it } + fadeOut(tween(150)),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .onGloballyPositioned { pageLocator.toolbarHeightPx = it.size.height.toFloat() }
        ) {
            if (controller != null && controller.pageCount > 0) {
                DrawingToolbar(
                    activeTool = activeTool,
                    drawingConfig = drawingConfig,
                    stylusOnly = stylusOnly,
                    penColorIdx = safePenColorIdx,
                    highlighterColorIdx = safeHlColorIdx,
                    penSizeIdx = safePenSizeIdx,
                    highlighterSizeIdx = safeHlSizeIdx,
                    activeTapeColorArgb = selectedTapeEntry?.second?.colorArgb ?: activeTapeColorArgb,
                    activeTapeOpacity = selectedTapeEntry?.second?.opacity ?: activeTapeOpacity,
                    isTapeSelected = selectedTapeEntry != null,
                    canUndo = annotationState.canUndo,
                    canRedo = annotationState.canRedo,
                    hasStrokesOnCurrentPage = activeGroupPages.any { annotationState.hasStrokes(it) },
                    hasAnyAnnotations = annotationState.hasAnyAnnotations() || ghostSheetState.hasAnySheetContent() || marginState.hasAnyExpansion(),
                    hasAnyTapes = hasAnyTapes,
                    allTapesRevealed = allTapesRevealed,
                    currentPageIndex = currentPageIndex,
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
                    onSelectTapeColor = { color ->
                        activeTapeColorArgb = color
                        if (selectedTapeEntry != null) {
                            val (pIdx, tape) = selectedTapeEntry
                            annotationState.updateStudyTape(pIdx, tape.copy(colorArgb = color))
                        }
                    },
                    onChangeTapeOpacity = { op ->
                        val clamped = op.coerceIn(0.35f, 1f)
                        if (selectedTapeEntry != null) {
                            val (pIdx, tape) = selectedTapeEntry
                            annotationState.updateStudyTapeOpacity(pIdx, tape.id, clamped)
                        } else {
                            activeTapeOpacity = clamped
                            annotationState.updateAllStudyTapesOpacity(clamped)
                        }
                    },
                    onToggleAllTapes = {
                        revealedTapeIds = if (allTapesRevealed) emptySet() else allTapeIds
                    },
                    onAddTextCenter = {
                        val anchor = pageLocator.resolveCenterAnchor(scale, offsetX, offsetY, currentPageIndex, controller.defaultAspectRatio)
                        val m = marginState.effectiveMargin(anchor.pageIndex)
                        val defaultW = (0.42f / anchor.scaleAtCapture).coerceIn(0.14f, 0.44f)
                        val minX = m.xPdfMin + 0.02f
                        val maxX = (m.xPdfMax - defaultW).coerceAtLeast(minX)
                        val minY = m.yPdfMin + 0.02f
                        val maxY = (m.yPdfMax - 0.08f).coerceAtLeast(minY)
                        val spawnX = (anchor.xNorm - defaultW * 0.5f).coerceIn(minX, maxX)
                        val spawnY = (anchor.yNorm - (0.04f / anchor.scaleAtCapture)).coerceIn(minY, maxY)
                        textEditorRequest = TextEditorRequest(
                            pageIndex = anchor.pageIndex,
                            existing = null,
                            xNorm = spawnX,
                            yNorm = spawnY,
                            spawnScale = anchor.scaleAtCapture
                        )
                    },
                    onPickImageForPage = {
                        pendingImageAnchor = pageLocator.resolveCenterAnchor(
                            scale, offsetX, offsetY, currentPageIndex, controller.defaultAspectRatio
                        )
                        overlayImagePicker.launch("image/*")
                    },
                    onAddTapeCenter = {
                        val anchor = pageLocator.resolveCenterAnchor(scale, offsetX, offsetY, currentPageIndex, controller.defaultAspectRatio)
                        val m = marginState.effectiveMargin(anchor.pageIndex)
                        val wNorm = (0.34f / anchor.scaleAtCapture).coerceIn(0.08f, 0.38f)
                        val hNorm = (0.062f / anchor.scaleAtCapture).coerceIn(0.024f, 0.075f)
                        val minX = m.xPdfMin + 0.01f
                        val maxX = (m.xPdfMax - wNorm).coerceAtLeast(minX)
                        val minY = m.yPdfMin + 0.01f
                        val maxY = (m.yPdfMax - hNorm).coerceAtLeast(minY)
                        val tape = StudyTapeItem(
                            id = nextUniqueId(),
                            xNorm = (anchor.xNorm - wNorm * 0.5f).coerceIn(minX, maxX),
                            yNorm = (anchor.yNorm - hNorm * 0.5f).coerceIn(minY, maxY),
                            widthNorm = wNorm,
                            heightNorm = hNorm,
                            colorArgb = activeTapeColorArgb,
                            opacity = activeTapeOpacity
                        )
                        annotationState.addStudyTape(anchor.pageIndex, tape)
                        selectedOverlayId = tape.id
                    },
                    onRequestExportPdf = { showExportDialog = true },
                    onUndo = { annotationState.undo() },
                    onRedo = { annotationState.redo() },
                    onRequestClearPage = { showClearPageDialog = true },
                    onPrevPage = {
                        if (viewMode == ViewMode.MULTI_PAGE_FIT) {
                            jumpToAdjacentMultiGroup(-1)
                        } else if (currentPageIndex > 0) {
                            resetZoom()
                            jumpRequests.tryEmit(currentPageIndex - 1)
                        }
                    },
                    onNextPage = {
                        if (viewMode == ViewMode.MULTI_PAGE_FIT) {
                            jumpToAdjacentMultiGroup(1)
                        } else if (currentPageIndex < controller.pageCount - 1) {
                            resetZoom()
                            jumpRequests.tryEmit(currentPageIndex + 1)
                        }
                    },
                    onExitDrawing = { activeToolName = DrawingTool.NONE.name },
                    pageLabelOverride = if (viewMode == ViewMode.MULTI_PAGE_FIT) {
                        formatMultiPageRangeCompact(activeGroupPages, controller.pageCount)
                    } else null,
                    canPrevPage = if (viewMode == ViewMode.MULTI_PAGE_FIT) activeGroupIndex > 0 else currentPageIndex > 0,
                    canNextPage = if (viewMode == ViewMode.MULTI_PAGE_FIT) activeGroupIndex < multiPageGroups.lastIndex else currentPageIndex < controller.pageCount - 1,
                    onOpenGhostSheet = { activeGhostSheetPage = currentPageIndex },
                    hasGhostSheetOnCurrentPage = ghostSheetState.hasSheetContent(currentPageIndex),
                    onOpenPageMargins = { showMarginSheet = true },
                    hasMarginOnCurrentPage = marginState.effectiveMargin(currentPageIndex).hasExpansion,
                    onCollapse = { isToolbarCollapsed = true }
                )
            }
        }

        // Araç çubuğu gizliyken üst sağ geri getirme kulakçığı
        AnimatedVisibility(
            visible = isDrawingUiActive && isToolbarCollapsed,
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

        // Alt hızlı sayfa gezinti çubuğu
        AnimatedVisibility(
            visible = showControls && activeTool == DrawingTool.NONE && !showPageGrid && activeGhostSheetPage == null && controller != null && controller.pageCount > 1,
            enter = slideInVertically { it } + fadeIn(),
            exit = slideOutVertically { it } + fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            if (controller != null && controller.pageCount > 1) {
                PageScrubberBar(
                    currentPageIndex = currentPageIndex,
                    pageCount = controller.pageCount,
                    onJumpToPage = { target -> resetZoom(); jumpRequests.tryEmit(target) },
                    onOpenGoToPageDialog = { showGoToPageDialog = true },
                    pageLabelOverride = if (viewMode == ViewMode.MULTI_PAGE_FIT) {
                        formatMultiPageRangeCompact(activeGroupPages, controller.pageCount)
                    } else null,
                    canPrevStep = if (viewMode == ViewMode.MULTI_PAGE_FIT) activeGroupIndex > 0 else currentPageIndex > 0,
                    canNextStep = if (viewMode == ViewMode.MULTI_PAGE_FIT) activeGroupIndex < multiPageGroups.lastIndex else currentPageIndex < controller.pageCount - 1,
                    onPrevStep = if (viewMode == ViewMode.MULTI_PAGE_FIT) {
                        { jumpToAdjacentMultiGroup(-1) }
                    } else null,
                    onNextStep = if (viewMode == ViewMode.MULTI_PAGE_FIT) {
                        { jumpToAdjacentMultiGroup(1) }
                    } else null
                )
            }
        }

        // Sağ alt sayfa göstergesi
        if (controller != null && controller.pageCount > 0 && !showControls && !showPageGrid &&
            activeTool == DrawingTool.NONE && activeGhostSheetPage == null && viewerSettings.showCornerPageBadge
        ) {
            val badgeText = if (viewMode == ViewMode.MULTI_PAGE_FIT) {
                formatMultiPageRangeShort(activeGroupPages, controller.pageCount)
            } else {
                "${currentPageIndex + 1} / ${controller.pageCount}"
            }
            Surface(
                color = Color.Black.copy(alpha = 0.62f),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.16f)),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp).clip(RoundedCornerShape(16.dp)).clickable { showGoToPageDialog = true }
            ) {
                Text(badgeText, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp))
            }
        }

        // Hızlı yer imi eklendikten sonra ~2.5 sn'lik "Etiket Ekle" mini hapı
        val promptPage = quickBookmarkPromptPage
        val promptBookmark = promptPage?.let { bookmarkState.get(it) }
        AnimatedVisibility(
            visible = promptPage != null && promptBookmark != null && !showPageGrid && activeGhostSheetPage == null,
            enter = slideInVertically(tween(180)) { -it / 2 } + fadeIn(tween(160)),
            exit = slideOutVertically(tween(160)) { -it / 2 } + fadeOut(tween(140)),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = if (isTopBarVisible) 66.dp else 14.dp)
        ) {
            if (promptPage != null && promptBookmark != null) {
                BookmarkQuickAddedBanner(
                    pageIndex = promptPage,
                    bookmark = promptBookmark,
                    onEditClick = {
                        quickBookmarkPromptPage = null
                        editingBookmarkPage = promptPage
                    },
                    onDismiss = { quickBookmarkPromptPage = null }
                )
            }
        }

        // Çoklu sayfa görünümü
        AnimatedVisibility(
            visible = showPageGrid && controller != null && controller.pageCount > 0,
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(150)),
            modifier = Modifier.fillMaxSize()
        ) {
            if (controller != null && controller.pageCount > 0) {
                PageGridOverlay(
                    controller = controller,
                    annotationState = annotationState,
                    ghostSheetState = ghostSheetState,
                    bookmarkState = bookmarkState,
                    currentPageIndex = currentPageIndex,
                    highlightedPages = activeGroupPages.toSet(),
                    darkMode = darkMode,
                    onSelectPage = { target -> showPageGrid = false; resetZoom(); jumpRequests.tryEmit(target) },
                    onEditBookmark = { targetPage -> editingBookmarkPage = targetPage },
                    onClose = { showPageGrid = false }
                )
            }
        }

        val bmEditPage = editingBookmarkPage
        if (bmEditPage != null && controller != null && bmEditPage in 0 until controller.pageCount) {
            BookmarkEditDialog(
                pageIndex = bmEditPage,
                existing = bookmarkState.get(bmEditPage),
                onDismiss = { editingBookmarkPage = null },
                onSave = { lbl, col ->
                    bookmarkState.upsertBookmark(bmEditPage, lbl, col)
                    editingBookmarkPage = null
                },
                onRemove = {
                    bookmarkState.removeBookmark(bmEditPage)
                    editingBookmarkPage = null
                }
            )
        }

        if (showGoToPageDialog && controller != null && controller.pageCount > 0) {
            GoToPageDialog(currentPageIndex + 1, controller.pageCount, { showGoToPageDialog = false }) { targetIndex ->
                showGoToPageDialog = false; resetZoom(); jumpRequests.tryEmit(targetIndex)
            }
        }

        val textReq = textEditorRequest
        if (textReq != null) {
            TextNoteEditorDialog(
                initialNote = textReq.existing,
                spawnXNorm = textReq.xNorm,
                spawnYNorm = textReq.yNorm,
                onDismiss = { textEditorRequest = null },
                onSave = { savedNote ->
                    val adjusted = if (textReq.existing == null && textReq.spawnScale > 1.15f) {
                        savedNote.copy(
                            widthNorm = (savedNote.widthNorm / textReq.spawnScale).coerceIn(0.14f, 0.44f),
                            fontSizeNorm = (savedNote.fontSizeNorm / textReq.spawnScale.coerceAtMost(2.4f)).coerceIn(0.012f, 0.065f)
                        )
                    } else savedNote
                    if (textReq.existing == null) annotationState.addTextNote(textReq.pageIndex, adjusted)
                    else annotationState.updateTextNote(textReq.pageIndex, adjusted)
                    selectedOverlayId = adjusted.id
                    textEditorRequest = null
                },
                onDelete = if (textReq.existing != null) { id ->
                    annotationState.removeTextNote(textReq.pageIndex, id)
                    selectedOverlayId = null
                    textEditorRequest = null
                } else null
            )
        }

        val cropReq = cropEditRequest
        if (cropReq != null && controller != null) {
            val (pIdx, imgItem) = cropReq
            val pAspect = pageLocator.pageAspects[pIdx] ?: controller.defaultAspectRatio
            ImageCropAndAdjustDialog(
                item = imgItem,
                pageAspectRatio = pAspect,
                pageMargin = marginState.effectiveMargin(pIdx),
                onDismiss = { cropEditRequest = null },
                onSave = { updated ->
                    annotationState.updateImageNote(pIdx, updated)
                    cropEditRequest = null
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

        val ghostPage = activeGhostSheetPage
        if (ghostPage != null && controller != null && controller.pageCount > 0) {
            PdfGhostSheetOverlay(
                controller = controller,
                ghostSheetState = ghostSheetState,
                pageIndex = ghostPage,
                drawingConfig = drawingConfig,
                darkMode = darkMode,
                maxZoom = viewerSettings.maxZoom,
                immersiveMode = viewerSettings.immersiveMode && !showExportDialog,
                keepScreenOn = viewerSettings.keepScreenOn,
                onUpdateDrawingConfig = onUpdateDrawingConfig,
                onChangePage = { targetIdx ->
                    val clamped = targetIdx.coerceIn(0, controller.pageCount - 1)
                    activeGhostSheetPage = clamped
                    resetZoom()
                    jumpRequests.tryEmit(clamped)
                },
                onRequestExportPdf = { showExportDialog = true },
                onClose = { activeGhostSheetPage = null }
            )
        }

        if (showExportDialog) {
            ExportAnnotatedPdfDialog(
                sourceUri = pdfUri,
                sourceTitle = title,
                annotations = annotationState.snapshot(),
                layerOrder = drawingConfig.layerOrder,
                ghostSheets = ghostSheetState.snapshot(),
                pageMargins = marginState.snapshot(),
                pageCount = controller?.pageCount ?: 0,
                onOpenNotePackage = {
                    showExportDialog = false
                    showNotePackageHub = true
                },
                onDismiss = { showExportDialog = false },
                onOpenExportedPdf = { uri, newTitle -> showExportDialog = false; onOpenExportedPdf(uri, newTitle) }
            )
        }

        if (showNotePackageHub) {
            val liveAnn = annotationState.snapshot()
            val liveGhost = ghostSheetState.snapshot()
            val liveBm = bookmarkState.snapshot()
            val liveMargin = marginState.snapshot()
            val uniqueImgCount = remember(liveAnn, liveGhost) {
                val set = HashSet<String>()
                liveAnn.imageNotesByPage.values.flatten().forEach { if (it.filePath.isNotBlank()) set.add(it.filePath) }
                liveGhost.sheetsByPage.values.flatMap { it.imageNotes }.forEach { if (it.filePath.isNotBlank()) set.add(it.filePath) }
                set.size
            }
            NotePackageHubDialog(
                documentTitle = title,
                summary = PdfNotePackageEngine.computeSummary(
                    annotations = liveAnn,
                    ghostSheets = liveGhost,
                    bookmarks = liveBm,
                    margins = liveMargin,
                    bundledImageCount = uniqueImgCount
                ),
                onExportPackage = {
                    showNotePackageHub = false
                    showNotePackageExport = true
                },
                onImportPackage = {
                    showNotePackageHub = false
                    notePackagePickerLauncher.launch(NOTE_PACKAGE_PICKER_MIME_TYPES)
                },
                onDismiss = { showNotePackageHub = false }
            )
        }

        if (showNotePackageExport) {
            ExportNotePackageDialog(
                sourceUri = pdfUri,
                sourceTitle = title,
                knownPageCount = controller?.pageCount ?: 0,
                liveAnnotations = annotationState.snapshot(),
                liveGhostSheets = ghostSheetState.snapshot(),
                liveBookmarks = bookmarkState.snapshot(),
                liveMargins = marginState.snapshot(),
                onDismiss = { showNotePackageExport = false }
            )
        }

        val importPkgUri = pendingImportPackageUri
        if (importPkgUri != null) {
            ImportNotePackageDialog(
                packageUri = importPkgUri,
                targetPdfUri = pdfUri,
                targetPdfPageCount = controller?.pageCount ?: 0,
                annotationState = annotationState,
                ghostSheetState = ghostSheetState,
                bookmarkState = bookmarkState,
                marginState = marginState,
                onImported = { res ->
                    pendingImportPackageUri = null
                    selectedOverlayId = null
                    OverlayGestureState.clearSelectionBounds()
                    revealedTapeIds = emptySet()
                    resetZoom()
                    val msg = buildString {
                        append("Not paketi içe aktarıldı")
                        if (res.skippedOutOfRangePages > 0) {
                            append(" (${res.skippedOutOfRangePages} taşan sayfa atlandı)")
                        }
                    }
                    Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                },
                onDismiss = { pendingImportPackageUri = null }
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
                if (isHl) { onUpdateDrawingConfig(drawingConfig.copy(highlighterColors = updated)); highlighterColorIdx = safeIdx }
                else { onUpdateDrawingConfig(drawingConfig.copy(penColors = updated)); penColorIdx = safeIdx }
                editingColorSlot = null
            }
        }

        val sizeEdit = editingSizeSlot
        if (sizeEdit != null) {
            val (isHl, slotIdx) = sizeEdit
            val curWidths = if (isHl) drawingConfig.highlighterWidths else drawingConfig.penWidths
            val defWidths = if (isHl) DefaultDrawingPresets.highlighterWidths else DefaultDrawingPresets.penWidths
            val safeIdx = slotIdx.coerceIn(0, curWidths.lastIndex)
            StrokeSizeDialog(safeIdx, curWidths[safeIdx], defWidths[safeIdx], if (isHl) highlighterColorArgb else penColorArgb, isHl, { editingSizeSlot = null }) { newWidth ->
                val updated = curWidths.toMutableList().apply { this[safeIdx] = newWidth }
                if (isHl) { onUpdateDrawingConfig(drawingConfig.copy(highlighterWidths = updated)); highlighterSizeIdx = safeIdx }
                else { onUpdateDrawingConfig(drawingConfig.copy(penWidths = updated)); penSizeIdx = safeIdx }
                editingSizeSlot = null
            }
        }

        if (showClearPageDialog) {
            val pagesToClear = activeGroupPages.filter { annotationState.hasStrokes(it) }.ifEmpty { listOf(currentPageIndex) }
            val clearPrompt = if (pagesToClear.size > 1) {
                "${pagesToClear.first() + 1}–${pagesToClear.last() + 1}. sayfalardaki tüm çizim, metin, görsel ve bantları temizlemek istiyor musun? (Geri Al ile kurtarabilirsin)"
            } else {
                "${pagesToClear.first() + 1}. sayfadaki tüm çizim, metin, görsel ve bantları temizlemek istiyor musun? (Geri Al ile kurtarabilirsin)"
            }
            AlertDialog(
                onDismissRequest = { showClearPageDialog = false },
                title = { Text(if (pagesToClear.size > 1) "Ekrandaki Notları Temizle" else "Sayfadaki Notları Temizle") },
                text = { Text(clearPrompt) },
                confirmButton = {
                    Button(
                        onClick = {
                            pagesToClear.forEach { annotationState.clearPage(it) }
                            showClearPageDialog = false
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFD32F2F))
                    ) { Text("Temizle", color = Color.White) }
                },
                dismissButton = { TextButton(onClick = { showClearPageDialog = false }) { Text("İptal") } }
            )
        }

        if (showSettingsSheet) {
            ViewerSettingsSheet(
                viewMode = viewMode,
                settings = viewerSettings,
                hasActivePageMargin = controller != null && controller.pageCount > 0 &&
                        marginState.effectiveMargin(currentPageIndex).hasExpansion,
                onOpenPageMargins = if (controller != null && controller.pageCount > 0) {
                    {
                        showSettingsSheet = false
                        showMarginSheet = true
                    }
                } else null,
                onOpenNotePackage = if (controller != null && controller.pageCount > 0) {
                    {
                        showSettingsSheet = false
                        showNotePackageHub = true
                    }
                } else null,
                onSelectViewMode = { mode ->
                    resetZoom()
                    onSelectViewMode(mode)
                },
                onUpdate = onUpdateSettings,
                onDismiss = { showSettingsSheet = false }
            )
        }

        if (showMarginSheet && controller != null && controller.pageCount > 0) {
            PageMarginSettingsSheet(
                currentPageIndex = currentPageIndex,
                pageCount = controller.pageCount,
                pdfAspectRatio = pageLocator.pageAspects[currentPageIndex] ?: controller.defaultAspectRatio,
                darkMode = darkMode,
                marginState = marginState,
                annotationsSnapshot = annotationState.snapshot(),
                onApplied = {
                    selectedOverlayId = null
                    OverlayGestureState.clearSelectionBounds()
                    resetZoom()
                },
                onDismiss = { showMarginSheet = false }
            )
        }

        if (showSourceNotebookPicker && controller != null && controller.pageCount > 0) {
            SourceNotebookPickerDialog(
                onSelectNotebook = { nbMeta, nbContent ->
                    showSourceNotebookPicker = false
                    pendingNotebookMatch = nbMeta to nbContent
                },
                onDismiss = { showSourceNotebookPicker = false }
            )
        }

        val nbMatch = pendingNotebookMatch
        if (nbMatch != null && controller != null && controller.pageCount > 0) {
            GhostSlidePdfMatchDialog(
                notebookMeta = nbMatch.first,
                notebookContent = nbMatch.second,
                targetPdfUri = pdfUri,
                targetPdfTitle = title,
                layerOrder = drawingConfig.layerOrder,
                livePdfAnnotationState = annotationState,
                onDismiss = { pendingNotebookMatch = null },
                onJumpOpenReaderToPage = { targetIdx ->
                    resetZoom()
                    jumpRequests.tryEmit(targetIdx)
                },
                onOpenExportedPdf = { uri, newTitle ->
                    pendingNotebookMatch = null
                    onOpenExportedPdf(uri, newTitle)
                }
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PageGridOverlay(
    controller: PdfController,
    annotationState: PdfAnnotationState,
    ghostSheetState: PdfGhostSheetState,
    bookmarkState: PageBookmarkState,
    currentPageIndex: Int,
    highlightedPages: Set<Int> = setOf(currentPageIndex),
    darkMode: DarkMode,
    onSelectPage: (Int) -> Unit,
    onEditBookmark: (Int) -> Unit,
    onClose: () -> Unit
) {
    BoxWithConstraints(modifier = Modifier.fillMaxSize().background(Color(0xFF121216))) {
        val defaultCols = if (maxWidth >= 700.dp) 4 else 3
        var columnCount by rememberSaveable { mutableIntStateOf(defaultCols) }
        var activeFilterName by rememberSaveable { mutableStateOf(PageGridFilter.ALL.name) }
        var selectedBookmarkLabel by rememberSaveable { mutableStateOf<String?>(null) }

        val activeFilter = PageGridFilter.entries.firstOrNull { it.name == activeFilterName } ?: PageGridFilter.ALL
        val bookmarkSnapshot = bookmarkState.snapshot()
        val distinctLabels = bookmarkSnapshot.distinctLabelsWithCounts()

        val annotatedPages = HashSet<Int>().apply {
            for (i in 0 until controller.pageCount) {
                if (annotationState.hasStrokes(i)) add(i)
            }
        }
        val ghostSheetPages = HashSet<Int>().apply {
            for (i in 0 until controller.pageCount) {
                if (ghostSheetState.hasSheetContent(i)) add(i)
            }
        }

        LaunchedEffect(activeFilter, distinctLabels) {
            if (activeFilter != PageGridFilter.BOOKMARKED) {
                selectedBookmarkLabel = null
            } else if (selectedBookmarkLabel != null && distinctLabels.none { it.first.equals(selectedBookmarkLabel, ignoreCase = true) }) {
                selectedBookmarkLabel = null
            }
        }

        val filteredPages = filterGridPages(
            pageCount = controller.pageCount,
            filter = activeFilter,
            bookmarks = bookmarkSnapshot,
            annotatedPages = annotatedPages,
            ghostSheetPages = ghostSheetPages,
            selectedBookmarkLabel = selectedBookmarkLabel
        )

        val initialGridIndex = filteredPages.indexOf(currentPageIndex).let { idx ->
            if (idx >= 0) idx else 0
        }
        val gridState = rememberLazyGridState(initialFirstVisibleItemIndex = initialGridIndex)

        val thumbColorFilter = remember(darkMode) {
            if (darkMode != DarkMode.LIGHT) {
                ColorFilter.colorMatrix(
                    ColorMatrix(
                        floatArrayOf(
                            0.517f, -1.287f, -0.130f, 0f, 245f,
                            -0.383f, -0.387f, -0.130f, 0f, 245f,
                            -0.383f, -1.287f, 0.770f, 0f, 245f,
                            0f, 0f, 0f, 1f, 0f
                        )
                    )
                )
            } else null
        }

        Scaffold(
            containerColor = Color(0xFF121216),
            topBar = {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Color(0xFF1A1B20), titleContentColor = Color.White),
                    navigationIcon = { TextButton(onClick = onClose) { Text("←", color = Color.White, fontSize = 20.sp) } },
                    title = {
                        Column {
                            Text("Çoklu Sayfa Görünümü", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                            val gridSubtitle = if (activeFilter != PageGridFilter.ALL) {
                                val filterDesc = if (selectedBookmarkLabel != null) {
                                    "${activeFilter.label}: $selectedBookmarkLabel"
                                } else {
                                    activeFilter.label
                                }
                                "${filteredPages.size} / ${controller.pageCount} sayfa • $filterDesc"
                            } else if (highlightedPages.size > 1) {
                                val lo = highlightedPages.min() + 1
                                val hi = highlightedPages.max() + 1
                                "${controller.pageCount} sayfa • Şu an $lo–$hi. sayfalardasın"
                            } else {
                                "${controller.pageCount} sayfa • Şu an ${currentPageIndex + 1}. sayfadasın"
                            }
                            Text(gridSubtitle, fontSize = 11.sp, color = Color(0xFF9E9EA8), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    },
                    actions = {
                        listOf(2, 3, 4, 5).forEach { cols ->
                            val selected = columnCount == cols
                            Surface(
                                color = if (selected) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.08f),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.padding(horizontal = 3.dp).clip(RoundedCornerShape(8.dp)).clickable { columnCount = cols }
                            ) {
                                Text("$cols", color = if (selected) MaterialTheme.colorScheme.onPrimary else Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp))
                            }
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                    }
                )
            }
        ) { innerPadding ->
            Column(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
                // Kompakt filtre çipleri satırı
                Surface(
                    color = Color(0xFF16171C),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                        ) {
                            val filterCounts = mapOf(
                                PageGridFilter.ALL to controller.pageCount,
                                PageGridFilter.BOOKMARKED to bookmarkSnapshot.count,
                                PageGridFilter.ANNOTATED to annotatedPages.size,
                                PageGridFilter.GHOST_SHEET to ghostSheetPages.size
                            )
                            PageGridFilter.entries.forEach { filterOption ->
                                val isSelected = activeFilter == filterOption
                                val itemCount = filterCounts[filterOption] ?: 0
                                val accentColor = when (filterOption) {
                                    PageGridFilter.BOOKMARKED -> Color(0xFFFFB300)
                                    PageGridFilter.ANNOTATED -> Color(0xFFFFCA28)
                                    PageGridFilter.GHOST_SHEET -> Color(0xFF40C4FF)
                                    PageGridFilter.ALL -> MaterialTheme.colorScheme.primary
                                }
                                Surface(
                                    color = if (isSelected) accentColor.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.07f),
                                    border = BorderStroke(
                                        1.dp,
                                        if (isSelected) accentColor else Color.White.copy(alpha = 0.12f)
                                    ),
                                    shape = RoundedCornerShape(18.dp),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(18.dp))
                                        .clickable {
                                            activeFilterName = filterOption.name
                                            if (filterOption != PageGridFilter.BOOKMARKED) {
                                                selectedBookmarkLabel = null
                                            }
                                        }
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp)
                                    ) {
                                        if (filterOption == PageGridFilter.BOOKMARKED) {
                                            BookmarkRibbonIcon(
                                                filled = true,
                                                color = if (isSelected) accentColor else Color(0xFFB4B4BE),
                                                modifier = Modifier.size(13.dp)
                                            )
                                        }
                                        Text(
                                            text = "${filterOption.label} ($itemCount)",
                                            color = if (isSelected) accentColor else Color(0xFFE0E0E8),
                                            fontSize = 12.sp,
                                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium
                                        )
                                    }
                                }
                            }
                        }

                        if (activeFilter == PageGridFilter.BOOKMARKED && distinctLabels.isNotEmpty()) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState())
                            ) {
                                val allLabelsSelected = selectedBookmarkLabel == null
                                Surface(
                                    color = if (allLabelsSelected) Color.White.copy(alpha = 0.18f) else Color.White.copy(alpha = 0.05f),
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(14.dp))
                                        .clickable { selectedBookmarkLabel = null }
                                ) {
                                    Text(
                                        text = "Tüm Etiketler",
                                        color = if (allLabelsSelected) Color.White else Color(0xFFB4B4BE),
                                        fontSize = 11.sp,
                                        fontWeight = if (allLabelsSelected) FontWeight.SemiBold else FontWeight.Normal,
                                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                                    )
                                }
                                distinctLabels.forEach { (lbl, cnt) ->
                                    val isLblSelected = selectedBookmarkLabel.equals(lbl, ignoreCase = true)
                                    Surface(
                                        color = if (isLblSelected) Color(0x33FFB300) else Color.White.copy(alpha = 0.05f),
                                        border = if (isLblSelected) BorderStroke(1.dp, Color(0xFFFFB300)) else null,
                                        shape = RoundedCornerShape(14.dp),
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(14.dp))
                                            .clickable {
                                                selectedBookmarkLabel = if (isLblSelected) null else lbl
                                            }
                                    ) {
                                        Text(
                                            text = "$lbl ($cnt)",
                                            color = if (isLblSelected) Color(0xFFFFCA28) else Color(0xFFD0D0DA),
                                            fontSize = 11.sp,
                                            fontWeight = if (isLblSelected) FontWeight.SemiBold else FontWeight.Normal,
                                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                if (filteredPages.isEmpty()) {
                    Column(
                        modifier = Modifier.fillMaxSize().padding(28.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        val emptyText = when (activeFilter) {
                            PageGridFilter.BOOKMARKED -> if (selectedBookmarkLabel != null) {
                                "\"$selectedBookmarkLabel\" etiketli yer imi bulunamadı."
                            } else {
                                "Henüz yer imli sayfa yok.\nHerhangi bir sayfaya uzun basarak etiketli yer imi ekleyebilirsin."
                            }
                            PageGridFilter.ANNOTATED -> "Henüz not veya çizim içeren sayfa yok."
                            PageGridFilter.GHOST_SHEET -> "Henüz dolu hayalet yaprağı olan sayfa yok."
                            PageGridFilter.ALL -> "Gösterilecek sayfa bulunamadı."
                        }
                        Text(
                            text = emptyText,
                            color = Color(0xFFB4B4BE),
                            fontSize = 14.sp,
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(14.dp))
                        FilledTonalButton(
                            onClick = {
                                activeFilterName = PageGridFilter.ALL.name
                                selectedBookmarkLabel = null
                            }
                        ) {
                            Text("Tüm Sayfaları Göster")
                        }
                    }
                } else {
                    LazyVerticalGrid(
                        state = gridState,
                        columns = GridCells.Fixed(columnCount),
                        contentPadding = PaddingValues(14.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(filteredPages, key = { it }) { pageIndex ->
                            PageGridThumbnailCell(
                                controller = controller,
                                pageIndex = pageIndex,
                                isCurrent = pageIndex in highlightedPages,
                                hasNotes = pageIndex in annotatedPages,
                                hasGhostSheet = pageIndex in ghostSheetPages,
                                bookmark = bookmarkSnapshot.get(pageIndex),
                                colorFilter = thumbColorFilter,
                                onClick = { onSelectPage(pageIndex) },
                                onEditBookmark = { onEditBookmark(pageIndex) }
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PageGridThumbnailCell(
    controller: PdfController,
    pageIndex: Int,
    isCurrent: Boolean,
    hasNotes: Boolean,
    hasGhostSheet: Boolean,
    bookmark: PageBookmark?,
    colorFilter: ColorFilter?,
    onClick: () -> Unit,
    onEditBookmark: () -> Unit
) {
    var thumb by remember(controller, pageIndex) { mutableStateOf(controller.getCachedThumb(pageIndex)) }
    LaunchedEffect(controller, pageIndex) { if (thumb == null) thumb = controller.renderThumbnail(pageIndex, 340) }
    val aspectRatio = remember(thumb, controller) {
        val b = thumb
        if (b != null && b.height > 0) (b.width.toFloat() / b.height).coerceIn(0.55f, 1.9f) else controller.defaultAspectRatio.coerceIn(0.55f, 1.9f)
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = Color(0xFF1D1F26)),
        border = if (isCurrent) BorderStroke(2.5.dp, MaterialTheme.colorScheme.primary)
        else if (bookmark != null) BorderStroke(1.dp, Color(bookmark.color.argb).copy(alpha = 0.5f))
        else BorderStroke(1.dp, Color.White.copy(alpha = 0.08f)),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .combinedClickable(
                onClick = onClick,
                onLongClick = onEditBookmark
            )
    ) {
        Column(modifier = Modifier.padding(6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                modifier = Modifier.fillMaxWidth().aspectRatio(aspectRatio).clip(RoundedCornerShape(8.dp))
                    .background(if (colorFilter != null) Color(0xFF161618) else Color.White),
                contentAlignment = Alignment.Center
            ) {
                val bmp = thumb
                if (bmp != null) Image(bitmap = bmp.asImageBitmap(), contentDescription = "Sayfa ${pageIndex + 1}", contentScale = ContentScale.Fit, colorFilter = colorFilter, modifier = Modifier.fillMaxSize())
                else CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(20.dp))

                if (bookmark != null) {
                    Surface(
                        color = Color(0xCC12141A),
                        shape = RoundedCornerShape(6.dp),
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(4.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .clickable(onClick = onEditBookmark)
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 3.dp)
                        ) {
                            BookmarkRibbonIcon(
                                filled = true,
                                color = Color(bookmark.color.argb),
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    }
                }

                if (hasNotes || hasGhostSheet) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.align(Alignment.TopEnd).padding(5.dp)
                    ) {
                        if (hasGhostSheet) {
                            Box(modifier = Modifier.size(9.dp).clip(CircleShape).background(Color(0xFF40C4FF)))
                        }
                        if (hasNotes) {
                            Box(modifier = Modifier.size(9.dp).clip(CircleShape).background(Color(0xFFFFB300)))
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(5.dp))
            Text("${pageIndex + 1}", color = if (isCurrent) MaterialTheme.colorScheme.primary else Color(0xFFD0D0DA), fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Medium, fontSize = 12.sp)
            if (bookmark != null && bookmark.normalizedLabel.isNotEmpty()) {
                Spacer(modifier = Modifier.height(3.dp))
                Surface(
                    color = Color(bookmark.color.argb).copy(alpha = 0.20f),
                    border = BorderStroke(0.5.dp, Color(bookmark.color.argb).copy(alpha = 0.55f)),
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = bookmark.normalizedLabel,
                        color = Color(bookmark.color.argb),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ViewerSettingsSheet(
    viewMode: ViewMode,
    settings: ViewerSettings,
    hasActivePageMargin: Boolean = false,
    onOpenPageMargins: (() -> Unit)? = null,
    onOpenNotePackage: (() -> Unit)? = null,
    onSelectViewMode: (ViewMode) -> Unit,
    onUpdate: (ViewerSettings) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState, containerColor = Color(0xFF1B1C21), contentColor = Color.White) {
        Column(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 28.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column {
                    Text("Görüntüleme Ayarları", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = Color.White)
                    Text("Kaydırma, yakınlaştırma ve ekran tercihleri", fontSize = 12.sp, color = Color(0xFF9E9EA8))
                }
                TextButton(onClick = onDismiss) { Text("Kapat") }
            }
            Spacer(modifier = Modifier.height(18.dp))

            if (onOpenPageMargins != null) {
                Surface(
                    color = if (hasActivePageMargin) Color(0x2640C4FF) else Color.White.copy(alpha = 0.05f),
                    border = BorderStroke(
                        1.dp,
                        if (hasActivePageMargin) Color(0x8840C4FF) else Color.White.copy(alpha = 0.12f)
                    ),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .clickable(onClick = onOpenPageMargins)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                            Text(
                                text = "⬚ Kenar Boşluğu Genişletme",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White
                            )
                            Text(
                                text = "Kalabalık slaytlara sağ/alt/çerçeve not alanı ekle",
                                fontSize = 12.sp,
                                color = Color(0xFF9E9EA8)
                            )
                        }
                        Surface(
                            color = if (hasActivePageMargin) Color(0xFF0288D1) else Color.White.copy(alpha = 0.10f),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text(
                                text = if (hasActivePageMargin) "Aktif →" else "Ayarla →",
                                color = Color.White,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                            )
                        }
                    }
                }
                if (onOpenNotePackage == null) SettingsDivider() else Spacer(modifier = Modifier.height(10.dp))
            }

            if (onOpenNotePackage != null) {
                Surface(
                    color = Color.White.copy(alpha = 0.05f),
                    border = BorderStroke(1.dp, Color(0xFF40C4FF).copy(alpha = 0.35f)),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .clickable(onClick = onOpenNotePackage)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                            Text(
                                text = "📦 Not Paketi (Yedekle / İçe Aktar)",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White
                            )
                            Text(
                                text = "Tüm not katmanlarını tek .updfpkg.zip paketinde paylaş veya geri yükle",
                                fontSize = 12.sp,
                                color = Color(0xFF9E9EA8)
                            )
                        }
                        Surface(
                            color = Color.White.copy(alpha = 0.10f),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text(
                                text = "Aç →",
                                color = Color.White,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                            )
                        }
                    }
                }
                SettingsDivider()
            }

            val isCompactWidth = LocalConfiguration.current.screenWidthDp < COMPACT_SCREEN_WIDTH_DP

            SettingsSectionTitle("Görüntüleme Modu", "Sürekli akış, tek sayfa veya ekrana çoklu sığdırma")
            Spacer(modifier = Modifier.height(8.dp))
            SettingsOptionRow(
                options = ViewMode.entries,
                selected = viewMode,
                labelOf = { it.label },
                isCompactWidth = isCompactWidth,
                onSelect = onSelectViewMode
            )
            SettingsDivider()

            SettingsSectionTitle("Çoklu Sayfa Sığdırma Düzeni", "Çoklu Sığdır modunda ekrana aynı anda sığacak sayfalar")
            Spacer(modifier = Modifier.height(8.dp))
            SettingsOptionRow(
                options = MultiPageLayout.entries,
                selected = settings.multiPageLayout,
                labelOf = { it.label },
                isCompactWidth = isCompactWidth,
                onSelect = { chosen ->
                    onUpdate(settings.copy(multiPageLayout = chosen))
                    if (viewMode != ViewMode.MULTI_PAGE_FIT) onSelectViewMode(ViewMode.MULTI_PAGE_FIT)
                }
            )
            if (settings.multiPageLayout == MultiPageLayout.SIDE_BY_SIDE_2) {
                Spacer(modifier = Modifier.height(4.dp))
                SettingsSwitchRow(
                    title = "Kapak Sayfası Ayrı (1 | 2–3 | 4–5)",
                    subtitle = "Yan Yana 2 modunda ilk sayfayı tek başına göster",
                    checked = settings.separateCoverPage
                ) { onUpdate(settings.copy(separateCoverPage = it)) }
            }
            SettingsDivider()

            SettingsSectionTitle("Tek Sayfa Geçiş Yönü", "Tek Sayfa modunda slayt değiştirme ekseni")
            Spacer(modifier = Modifier.height(8.dp))
            SettingsOptionRow(
                options = SwipeDirection.entries,
                selected = settings.swipeDirection,
                labelOf = { it.label },
                isCompactWidth = isCompactWidth,
                onSelect = { onUpdate(settings.copy(swipeDirection = it)) }
            )
            SettingsDivider()

            SettingsSectionTitle("Sayfalar Arası Boşluk", "Sürekli kaydırma modundaki sayfa aralığı")
            Spacer(modifier = Modifier.height(8.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PageGap.entries.forEach { gap ->
                    FilterChip(selected = settings.pageGap == gap, onClick = { onUpdate(settings.copy(pageGap = gap)) }, label = { Text(gap.label, fontSize = 13.sp) }, modifier = Modifier.weight(1f))
                }
            }
            SettingsDivider()

            SettingsSectionTitle("Maksimum Yakınlaştırma", "Detaylı anatomi ve histoloji incelemesi için üst sınır")
            Spacer(modifier = Modifier.height(8.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(4f, 6f, 10f).forEach { z ->
                    FilterChip(selected = abs(settings.maxZoom - z) < 0.1f, onClick = { onUpdate(settings.copy(maxZoom = z)) }, label = { Text("${z.toInt()}x", fontSize = 13.sp) }, modifier = Modifier.weight(1f))
                }
            }
            SettingsDivider()

            SettingsSwitchRow("Çift Dokunuşla Yakınlaştırma", "İstediğin bölgeye çift dokunarak hızlı yakınlaştır / sıfırla", settings.doubleTapZoom) { onUpdate(settings.copy(doubleTapZoom = it)) }
            SettingsSwitchRow("Ekranı Açık Tut", "Ders çalışırken tablet ekranı otomatik kapanmasın", settings.keepScreenOn) { onUpdate(settings.copy(keepScreenOn = it)) }
            SettingsSwitchRow("Tam Ekran (Sistem Çubuklarını Gizle)", "Menü kapalıyken alt ve üst sistem çubuklarını otomatik gizle", settings.immersiveMode) { onUpdate(settings.copy(immersiveMode = it)) }
            SettingsSwitchRow("Köşe Sayfa Göstergesi", "Menü gizliyken sağ altta tıklanabilir sayfa numarasını göster", settings.showCornerPageBadge) { onUpdate(settings.copy(showCornerPageBadge = it)) }
        }
    }
}

@Composable
private fun <T> SettingsOptionRow(
    options: List<T>,
    selected: T,
    labelOf: (T) -> String,
    isCompactWidth: Boolean,
    onSelect: (T) -> Unit
) {
    if (isCompactWidth) {
        Row(
            modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            options.forEach { option ->
                val isSelected = option == selected
                Surface(
                    onClick = { onSelect(option) },
                    shape = RoundedCornerShape(8.dp),
                    color = if (isSelected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
                    border = if (isSelected) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f)),
                    modifier = Modifier.weight(1f).fillMaxHeight()
                ) {
                    Box(
                        modifier = Modifier.fillMaxSize().padding(horizontal = 6.dp, vertical = 10.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = labelOf(option),
                            fontSize = 12.sp,
                            lineHeight = 14.sp,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (isSelected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    } else {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach { option ->
                FilterChip(
                    selected = option == selected,
                    onClick = { onSelect(option) },
                    label = { Text(labelOf(option), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun SettingsSectionTitle(title: String, subtitle: String) {
    Column {
        Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
        Text(subtitle, fontSize = 12.sp, color = Color(0xFF9E9EA8))
    }
}

@Composable
private fun SettingsDivider() {
    Box(modifier = Modifier.fillMaxWidth().padding(vertical = 14.dp).height(1.dp).background(Color.White.copy(alpha = 0.08f)))
}

@Composable
private fun SettingsSwitchRow(title: String, subtitle: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(modifier = Modifier.fillMaxWidth().clickable { onCheckedChange(!checked) }.padding(vertical = 10.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = Color.White)
            Text(subtitle, fontSize = 12.sp, color = Color(0xFF9E9EA8))
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun GoToPageDialog(currentPage: Int, pageCount: Int, onDismiss: () -> Unit, onConfirm: (Int) -> Unit) {
    var pageInput by remember { mutableStateOf("") }
    var errorText by remember { mutableStateOf<String?>(null) }
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { focusRequester.requestFocus() }

    fun submit() {
        val parsed = pageInput.trim().toIntOrNull()
        if (parsed == null || parsed !in 1..pageCount) errorText = "1 ile $pageCount arasında bir sayı gir"
        else onConfirm(parsed - 1)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Sayfaya Git") },
        text = {
            OutlinedTextField(
                value = pageInput,
                onValueChange = { raw -> pageInput = raw.filter { it.isDigit() }; errorText = null },
                singleLine = true,
                placeholder = { Text("Sayfa no (1 - $pageCount, şu an $currentPage)") },
                isError = errorText != null,
                supportingText = { if (errorText != null) Text(errorText!!) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { submit() }),
                modifier = Modifier.fillMaxWidth().focusRequester(focusRequester)
            )
        },
        confirmButton = { Button(onClick = { submit() }) { Text("Git") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("İptal") } }
    )
}

@Composable
private fun PageScrubberBar(
    currentPageIndex: Int,
    pageCount: Int,
    onJumpToPage: (Int) -> Unit,
    onOpenGoToPageDialog: () -> Unit,
    pageLabelOverride: String? = null,
    canPrevStep: Boolean = currentPageIndex > 0,
    canNextStep: Boolean = currentPageIndex < pageCount - 1,
    onPrevStep: (() -> Unit)? = null,
    onNextStep: (() -> Unit)? = null
) {
    var isDragging by remember { mutableStateOf(false) }
    var sliderPos by remember { mutableFloatStateOf(currentPageIndex.toFloat()) }
    LaunchedEffect(currentPageIndex, isDragging) { if (!isDragging) sliderPos = currentPageIndex.toFloat() }
    val displayedPage = sliderPos.roundToInt().coerceIn(0, pageCount - 1)

    Surface(color = Color(0xEB1C1C1E), modifier = Modifier.fillMaxWidth()) {
        Row(modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(
                onClick = {
                    if (onPrevStep != null) onPrevStep()
                    else if (currentPageIndex > 0) onJumpToPage(currentPageIndex - 1)
                },
                enabled = canPrevStep
            ) { Text("‹", fontSize = 22.sp) }
            Slider(
                value = sliderPos.coerceIn(0f, (pageCount - 1).toFloat()),
                onValueChange = { isDragging = true; sliderPos = it },
                onValueChangeFinished = { isDragging = false; onJumpToPage(sliderPos.roundToInt().coerceIn(0, pageCount - 1)) },
                valueRange = 0f..(pageCount - 1).toFloat(),
                modifier = Modifier.weight(1f).padding(horizontal = 8.dp)
            )
            Surface(
                color = Color.White.copy(alpha = 0.12f),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.padding(horizontal = 4.dp).clip(RoundedCornerShape(10.dp)).clickable(onClick = onOpenGoToPageDialog)
            ) {
                val pillText = if (!isDragging && pageLabelOverride != null) pageLabelOverride else "${displayedPage + 1}/$pageCount"
                Text(pillText, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp))
            }
            TextButton(
                onClick = {
                    if (onNextStep != null) onNextStep()
                    else if (currentPageIndex < pageCount - 1) onJumpToPage(currentPageIndex + 1)
                },
                enabled = canNextStep
            ) { Text("›", fontSize = 22.sp) }
        }
    }
}

@Composable
private fun ContinuousPdfViewer(
    controller: PdfController,
    annotationState: PdfAnnotationState,
    marginState: PageMarginState,
    stylusTracker: StylusTracker,
    pageLocator: ViewportPageLocator,
    activeTool: DrawingTool,
    drawingConfig: DrawingConfig,
    stylusOnly: Boolean,
    penColorArgb: Int,
    highlighterColorArgb: Int,
    penWidthNorm: Float,
    highlighterWidthNorm: Float,
    selectedOverlayId: Long?,
    revealedTapeIds: Set<Long>,
    overlayCallbacks: OverlayCallbacks,
    initialPageIndex: Int,
    renderWidthPx: Int,
    containerWidthDp: Dp,
    containerHeightDp: Dp,
    containerWidthPx: Float,
    containerHeightPx: Float,
    fitMode: FitMode,
    darkMode: DarkMode,
    pageGapDp: Dp,
    doubleTapZoom: Boolean,
    maxZoom: Float,
    scale: Float,
    offsetX: Float,
    offsetY: Float,
    onTransformUpdate: (scale: Float, offsetX: Float, offsetY: Float) -> Unit,
    onToggleControls: () -> Unit,
    jumpRequests: SharedFlow<Int>,
    scrollRequests: SharedFlow<Float>,
    onPageChanged: (Int) -> Unit
) {
    val safeStart = initialPageIndex.coerceIn(0, controller.pageCount - 1)
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = safeStart)
    val coroutineScope = rememberCoroutineScope()
    var viewerCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }

    val currentScale by rememberUpdatedState(scale)
    val currentOffsetX by rememberUpdatedState(offsetX)
    val currentOffsetY by rememberUpdatedState(offsetY)
    val currentDoubleTapZoom by rememberUpdatedState(doubleTapZoom)
    val currentMaxZoom by rememberUpdatedState(maxZoom)
    val currentOnToggleControls by rememberUpdatedState(onToggleControls)
    val currentActiveTool by rememberUpdatedState(activeTool)
    val currentStylusOnly by rememberUpdatedState(stylusOnly)

    var lastTapTime by remember { mutableLongStateOf(0L) }
    var lastTapPos by remember { mutableStateOf(Offset.Zero) }
    var pendingSingleTapJob by remember { mutableStateOf<Job?>(null) }

    LaunchedEffect(jumpRequests) {
        jumpRequests.collect { target -> listState.scrollToItem(target.coerceIn(0, controller.pageCount - 1)) }
    }

    LaunchedEffect(scrollRequests) {
        scrollRequests.collect { deltaPx ->
            if (deltaPx == 0f) return@collect
            if (currentScale > 1.001f) {
                val minY = -containerHeightPx * (currentScale - 1f)
                val targetY = currentOffsetY - deltaPx
                val clampedY = targetY.coerceIn(minY, 0f)
                val overflowY = targetY - clampedY
                onTransformUpdate(currentScale, currentOffsetX, clampedY)
                if (overflowY != 0f) {
                    listState.animateScrollBy(-overflowY / currentScale, tween(110, easing = FastOutSlowInEasing))
                }
            } else {
                listState.animateScrollBy(deltaPx, tween(130, easing = FastOutSlowInEasing))
            }
        }
    }

    val visiblePage by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            val items = info.visibleItemsInfo
            if (items.isEmpty()) listState.firstVisibleItemIndex
            else {
                val center = (info.viewportStartOffset + info.viewportEndOffset) / 2
                items.minByOrNull { abs((it.offset + it.size / 2) - center) }?.index
                    ?: listState.firstVisibleItemIndex
            }
        }
    }
    LaunchedEffect(visiblePage) { onPageChanged(visiblePage) }

    val fingerBlockedByInk = activeTool.isInkTool && !stylusOnly
    val allowFingerScroll = scale <= 1.001f && !fingerBlockedByInk

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onGloballyPositioned { viewerCoords = it }
            .pointerInput(containerWidthPx, containerHeightPx) {
                awaitPointerEventScope {
                    val wheelStepPx = 96.dp.toPx()
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        if (event.type != PointerEventType.Scroll) continue
                        var scrollX = 0f
                        var scrollY = 0f
                        event.changes.forEach { ch ->
                            scrollX += ch.scrollDelta.x
                            scrollY += ch.scrollDelta.y
                        }
                        if (scrollX == 0f && scrollY == 0f) continue

                        if (event.keyboardModifiers.isCtrlPressed && scrollY != 0f) {
                            val anchor = event.changes.firstOrNull()?.position
                                ?: Offset(containerWidthPx * 0.5f, containerHeightPx * 0.5f)
                            val oldScale = currentScale
                            val zoomFactor = 1.15f.pow(-scrollY.coerceIn(-3f, 3f))
                            val newScale = (oldScale * zoomFactor).coerceIn(1f, currentMaxZoom)
                            if (newScale > 1.001f) {
                                val ratio = newScale / oldScale
                                val rawX = currentOffsetX * ratio + anchor.x * (1f - ratio)
                                val rawY = currentOffsetY * ratio + anchor.y * (1f - ratio)
                                onTransformUpdate(
                                    newScale,
                                    rawX.coerceIn(-containerWidthPx * (newScale - 1f), 0f),
                                    rawY.coerceIn(-containerHeightPx * (newScale - 1f), 0f)
                                )
                            } else {
                                onTransformUpdate(1f, 0f, 0f)
                            }
                            event.changes.forEach { it.consume() }
                            continue
                        }

                        val shift = event.keyboardModifiers.isShiftPressed
                        val deltaX = (if (shift && scrollX == 0f) scrollY else scrollX) * wheelStepPx
                        val deltaY = (if (shift && scrollX == 0f) 0f else scrollY) * wheelStepPx

                        if (currentScale > 1.001f) {
                            val minX = -containerWidthPx * (currentScale - 1f)
                            val minY = -containerHeightPx * (currentScale - 1f)
                            val clampedX = (currentOffsetX - deltaX).coerceIn(minX, 0f)
                            val targetY = currentOffsetY - deltaY
                            val clampedY = targetY.coerceIn(minY, 0f)
                            val overflowY = targetY - clampedY
                            onTransformUpdate(currentScale, clampedX, clampedY)
                            if (overflowY != 0f) listState.dispatchRawDelta(-overflowY / currentScale)
                        } else if (deltaY != 0f) {
                            listState.dispatchRawDelta(deltaY)
                        }
                        event.changes.forEach { it.consume() }
                    }
                }
            }
            .pointerInput(containerWidthPx, containerHeightPx) {
                awaitEachGesture {
                    val firstDown = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    val firstIsStylus = firstDown.type == PointerType.Stylus || firstDown.type == PointerType.Eraser
                    val firstIsMouse = firstDown.type == PointerType.Mouse
                    val firstIsMouseSecondary = firstIsMouse && (
                            currentEvent.buttons.isSecondaryPressed ||
                                    StylusHardwareState.isMouseSecondaryPressed
                            )

                    if (firstIsMouseSecondary) {
                        if (!currentActiveTool.isInkTool) {
                            firstDown.consume()
                            do {
                                val event = awaitPointerEvent(pass = PointerEventPass.Initial)
                                event.changes.forEach { if (it.type == PointerType.Mouse) it.consume() }
                            } while (event.changes.any { it.pressed })
                        }
                        return@awaitEachGesture
                    }

                    if (firstIsStylus) {
                        stylusTracker.lastStylusMs = System.currentTimeMillis()
                        stylusTracker.isStylusDown = true
                        if (currentActiveTool.isInkTool) {
                            do {
                                val event = awaitPointerEvent(pass = PointerEventPass.Initial)
                                val stillDown = event.changes.any { it.pressed && (it.type == PointerType.Stylus || it.type == PointerType.Eraser) }
                                stylusTracker.isStylusDown = stillDown
                                if (stillDown) stylusTracker.lastStylusMs = System.currentTimeMillis()
                                event.changes.forEach { if (it.type == PointerType.Touch) it.consume() }
                            } while (event.changes.any { it.pressed })
                            stylusTracker.isStylusDown = false
                            stylusTracker.lastStylusMs = System.currentTimeMillis()
                            return@awaitEachGesture
                        }
                    }

                    if (currentActiveTool.isInkTool &&
                        currentStylusOnly &&
                        firstDown.type == PointerType.Touch &&
                        (stylusTracker.isStylusDown || (System.currentTimeMillis() - stylusTracker.lastStylusMs) < 450L)
                    ) {
                        firstDown.consume()
                        do {
                            val event = awaitPointerEvent(pass = PointerEventPass.Initial)
                            event.changes.forEach { if (it.type == PointerType.Touch) it.consume() }
                        } while (event.changes.any { it.pressed })
                        return@awaitEachGesture
                    }

                    val downPos = firstDown.position
                    val downTime = System.currentTimeMillis()
                    val wasScrollingOnDown = listState.isScrollInProgress
                    var movedBeyondSlop = false
                    var wasMultiTouch = false
                    var overlayOwnsMultiTouch = false
                    val touchSlop = viewConfiguration.touchSlop

                    do {
                        val event = awaitPointerEvent(pass = PointerEventPass.Initial)
                        val touchChanges = event.changes.filter { it.pressed && it.type == PointerType.Touch }
                        val pressedCount = touchChanges.size
                        val fingerCountChanged = event.changes.any { it.pressed != it.previousPressed }

                        if (pressedCount >= 2) {
                            if (!wasMultiTouch) {
                                val selBounds = OverlayGestureState.selectedItemBoundsInRoot
                                val vc = viewerCoords
                                if (selBounds != null && vc != null &&
                                    touchChanges.any { selBounds.inflate(44f).contains(vc.localToRoot(it.position)) }
                                ) {
                                    overlayOwnsMultiTouch = true
                                }
                            }
                            wasMultiTouch = true
                            movedBeyondSlop = true
                            pendingSingleTapJob?.cancel()
                            if (overlayOwnsMultiTouch) continue

                            if (!fingerCountChanged) {
                                val zoomChange = event.calculateZoom()
                                val panChange = event.calculatePan()
                                val oldCentroid = event.calculateCentroid(useCurrent = false)
                                if (oldCentroid != Offset.Unspecified) {
                                    val oldScale = currentScale
                                    val newScale = (oldScale * zoomChange).coerceIn(1f, currentMaxZoom)
                                    val ratio = newScale / oldScale
                                    val rawX = currentOffsetX * ratio + oldCentroid.x * (1f - ratio) + panChange.x
                                    val rawY = currentOffsetY * ratio + oldCentroid.y * (1f - ratio) + panChange.y
                                    if (newScale > 1.001f) {
                                        onTransformUpdate(
                                            newScale,
                                            rawX.coerceIn(-containerWidthPx * (newScale - 1f), 0f),
                                            rawY.coerceIn(-containerHeightPx * (newScale - 1f), 0f)
                                        )
                                    } else onTransformUpdate(1f, 0f, 0f)
                                }
                            }
                            event.changes.forEach { it.consume() }
                        } else if (pressedCount == 1) {
                            val change = touchChanges[0]
                            if (!movedBeyondSlop && (change.position - downPos).getDistance() > touchSlop) {
                                movedBeyondSlop = true
                                pendingSingleTapJob?.cancel()
                            }
                        } else if (firstIsMouse) {
                            val mouseCh = event.changes.firstOrNull { it.id == firstDown.id && it.pressed }
                            if (mouseCh != null && !movedBeyondSlop && (mouseCh.position - downPos).getDistance() > touchSlop) {
                                movedBeyondSlop = true
                                pendingSingleTapJob?.cancel()
                            }
                        }
                    } while (event.changes.any { it.pressed })

                    if (currentActiveTool == DrawingTool.NONE) {
                        val now = System.currentTimeMillis()
                        if (!wasScrollingOnDown && !wasMultiTouch && !movedBeyondSlop && (now - downTime) < 300L) {
                            if (!currentDoubleTapZoom) {
                                coroutineScope.launch { delay(25L); currentOnToggleControls() }
                            } else if (now - lastTapTime < 280L && (downPos - lastTapPos).getDistance() < 120f) {
                                pendingSingleTapJob?.cancel(); lastTapTime = 0L
                                if (currentScale > 1.05f) onTransformUpdate(1f, 0f, 0f)
                                else {
                                    val targetScale = 2.3f.coerceAtMost(currentMaxZoom)
                                    onTransformUpdate(
                                        targetScale,
                                        (downPos.x * (1f - targetScale)).coerceIn(-containerWidthPx * (targetScale - 1f), 0f),
                                        (downPos.y * (1f - targetScale)).coerceIn(-containerHeightPx * (targetScale - 1f), 0f)
                                    )
                                }
                            } else {
                                lastTapTime = now; lastTapPos = downPos
                                pendingSingleTapJob?.cancel()
                                pendingSingleTapJob = coroutineScope.launch { delay(230L); currentOnToggleControls() }
                            }
                        }
                    }
                }
            }
            .pointerInput(containerWidthPx, containerHeightPx) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = true, pass = PointerEventPass.Final)
                    val isTouch = down.type == PointerType.Touch
                    val isMousePrimary = down.type == PointerType.Mouse &&
                            !currentEvent.buttons.isSecondaryPressed &&
                            !StylusHardwareState.isMouseSecondaryPressed
                    if (!isTouch && !isMousePrimary) return@awaitEachGesture
                    if (currentActiveTool.isInkTool && !currentStylusOnly) return@awaitEachGesture

                    var moved = false
                    val downPos = down.position
                    val touchSlop = viewConfiguration.touchSlop

                    do {
                        val event = awaitPointerEvent(pass = PointerEventPass.Final)
                        val ch = if (isTouch) {
                            val touches = event.changes.filter { it.pressed && it.type == PointerType.Touch }
                            if (touches.size != 1) break
                            touches[0]
                        } else {
                            if (event.buttons.isSecondaryPressed || StylusHardwareState.isMouseSecondaryPressed) break
                            event.changes.firstOrNull { it.id == down.id && it.pressed } ?: break
                        }
                        if (ch.isConsumed) break
                        if (!moved && (ch.position - downPos).getDistance() > touchSlop) moved = true

                        val panChange = ch.position - ch.previousPosition
                        if (currentScale > 1.001f) {
                            if (panChange != Offset.Zero) {
                                val minX = -containerWidthPx * (currentScale - 1f)
                                val minY = -containerHeightPx * (currentScale - 1f)
                                val clampedX = (currentOffsetX + panChange.x).coerceIn(minX, 0f)
                                val targetY = currentOffsetY + panChange.y
                                val clampedY = targetY.coerceIn(minY, 0f)
                                val overflowY = targetY - clampedY
                                onTransformUpdate(currentScale, clampedX, clampedY)
                                if (overflowY != 0f) listState.dispatchRawDelta(-overflowY / currentScale)
                                ch.consume()
                            }
                        } else if (isMousePrimary && moved && panChange.y != 0f) {
                            listState.dispatchRawDelta(-panChange.y)
                            ch.consume()
                        }
                    } while (event.changes.any { it.pressed })

                    if (!moved && currentActiveTool.toOverlayEditMode() != OverlayEditMode.READ_ONLY) {
                        overlayCallbacks.onSelectItem(null)
                    }
                }
            }
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        ) {
            LazyColumn(
                state = listState,
                userScrollEnabled = allowFingerScroll,
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = scale; scaleY = scale; translationX = offsetX; translationY = offsetY
                        transformOrigin = TransformOrigin(0f, 0f)
                    }
                    .onGloballyPositioned { pageLocator.contentCoords = it }
            ) {
                items(controller.pageCount) { pageIndex ->
                    PdfPageItem(
                        controller = controller,
                        annotationState = annotationState,
                        marginState = marginState,
                        pageLocator = pageLocator,
                        pageIndex = pageIndex,
                        crossPageAxis = CrossPageAxis.VERTICAL,
                        activeTool = activeTool,
                        drawingConfig = drawingConfig,
                        stylusOnly = stylusOnly,
                        penColorArgb = penColorArgb,
                        highlighterColorArgb = highlighterColorArgb,
                        penWidthNorm = penWidthNorm,
                        highlighterWidthNorm = highlighterWidthNorm,
                        selectedOverlayId = selectedOverlayId,
                        revealedTapeIds = revealedTapeIds,
                        overlayCallbacks = overlayCallbacks,
                        renderWidthPx = renderWidthPx,
                        containerWidthDp = containerWidthDp,
                        containerHeightDp = containerHeightDp,
                        fitMode = fitMode,
                        darkMode = darkMode,
                        fillFullScreenBox = false,
                        verticalPaddingDp = pageGapDp / 2,
                        zoomScale = scale
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SinglePagePdfViewer(
    controller: PdfController,
    annotationState: PdfAnnotationState,
    marginState: PageMarginState,
    stylusTracker: StylusTracker,
    pageLocator: ViewportPageLocator,
    activeTool: DrawingTool,
    drawingConfig: DrawingConfig,
    stylusOnly: Boolean,
    penColorArgb: Int,
    highlighterColorArgb: Int,
    penWidthNorm: Float,
    highlighterWidthNorm: Float,
    selectedOverlayId: Long?,
    revealedTapeIds: Set<Long>,
    overlayCallbacks: OverlayCallbacks,
    initialPageIndex: Int,
    renderWidthPx: Int,
    containerWidthDp: Dp,
    containerHeightDp: Dp,
    containerWidthPx: Float,
    containerHeightPx: Float,
    darkMode: DarkMode,
    backgroundColor: Color,
    swipeDirection: SwipeDirection,
    doubleTapZoom: Boolean,
    maxZoom: Float,
    scale: Float,
    offsetX: Float,
    offsetY: Float,
    onTransformUpdate: (scale: Float, offsetX: Float, offsetY: Float) -> Unit,
    onToggleControls: () -> Unit,
    jumpRequests: SharedFlow<Int>,
    onPageChanged: (Int) -> Unit
) {
    val safeStart = initialPageIndex.coerceIn(0, controller.pageCount - 1)
    val pagerState = rememberPagerState(initialPage = safeStart, pageCount = { controller.pageCount })
    val coroutineScope = rememberCoroutineScope()
    val density = LocalDensity.current
    val pageStridePx = containerHeightPx + with(density) { 12.dp.toPx() }
    var viewerCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }

    val currentScale by rememberUpdatedState(scale)
    val currentOffsetX by rememberUpdatedState(offsetX)
    val currentOffsetY by rememberUpdatedState(offsetY)
    val currentDoubleTapZoom by rememberUpdatedState(doubleTapZoom)
    val currentMaxZoom by rememberUpdatedState(maxZoom)
    val currentOnToggleControls by rememberUpdatedState(onToggleControls)
    val currentActiveTool by rememberUpdatedState(activeTool)
    val currentStylusOnly by rememberUpdatedState(stylusOnly)

    var isVerticalDragging by remember { mutableStateOf(false) }
    var isVerticalAnimating by remember { mutableStateOf(false) }
    var verticalDragPx by remember { mutableFloatStateOf(0f) }
    var verticalBasePage by remember { mutableIntStateOf(safeStart) }
    var verticalHandoffPage by remember { mutableStateOf<Int?>(null) }
    val verticalAnim = remember { Animatable(0f) }

    val activeVerticalOffset = when {
        isVerticalDragging -> verticalDragPx
        isVerticalAnimating -> verticalAnim.value
        else -> 0f
    }

    var lastTapTime by remember { mutableLongStateOf(0L) }
    var lastTapPos by remember { mutableStateOf(Offset.Zero) }
    var pendingSingleTapJob by remember { mutableStateOf<Job?>(null) }

    LaunchedEffect(jumpRequests) {
        jumpRequests.collect { target ->
            isVerticalDragging = false; isVerticalAnimating = false
            verticalDragPx = 0f; verticalHandoffPage = null; verticalAnim.snapTo(0f)
            pagerState.scrollToPage(target.coerceIn(0, controller.pageCount - 1))
        }
    }

    LaunchedEffect(pagerState.currentPage) {
        onPageChanged(pagerState.currentPage)
        onTransformUpdate(1f, 0f, 0f)
    }

    val preserveImagesDark = darkMode == DarkMode.ANATOMY_PRESERVE
    LaunchedEffect(pagerState.currentPage, renderWidthPx, preserveImagesDark) {
        val cur = pagerState.currentPage
        if (cur + 1 < controller.pageCount) controller.renderPage(cur + 1, renderWidthPx, preserveImagesDark)
        if (cur - 1 >= 0) controller.renderPage(cur - 1, renderWidthPx, preserveImagesDark)
        if (cur + 2 < controller.pageCount) controller.renderPage(cur + 2, renderWidthPx, preserveImagesDark)
    }

    val fingerBlockedByInk = activeTool.isInkTool && !stylusOnly
    val allowFingerPager = scale <= 1.001f && !fingerBlockedByInk
    val pageAxis = if (swipeDirection == SwipeDirection.VERTICAL) CrossPageAxis.VERTICAL else CrossPageAxis.HORIZONTAL

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onGloballyPositioned { viewerCoords = it }
            .pointerInput(containerWidthPx, containerHeightPx) {
                awaitPointerEventScope {
                    val wheelStepPx = 96.dp.toPx()
                    var lastWheelPageTurnMs = 0L
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        if (event.type != PointerEventType.Scroll) continue
                        var scrollX = 0f
                        var scrollY = 0f
                        event.changes.forEach { ch ->
                            scrollX += ch.scrollDelta.x
                            scrollY += ch.scrollDelta.y
                        }
                        if (scrollX == 0f && scrollY == 0f) continue

                        if (event.keyboardModifiers.isCtrlPressed && scrollY != 0f) {
                            val anchor = event.changes.firstOrNull()?.position
                                ?: Offset(containerWidthPx * 0.5f, containerHeightPx * 0.5f)
                            val oldScale = currentScale
                            val zoomFactor = 1.15f.pow(-scrollY.coerceIn(-3f, 3f))
                            val newScale = (oldScale * zoomFactor).coerceIn(1f, currentMaxZoom)
                            if (newScale > 1.001f) {
                                val ratio = newScale / oldScale
                                val rawX = currentOffsetX * ratio + anchor.x * (1f - ratio)
                                val rawY = currentOffsetY * ratio + anchor.y * (1f - ratio)
                                onTransformUpdate(
                                    newScale,
                                    rawX.coerceIn(-containerWidthPx * (newScale - 1f), 0f),
                                    rawY.coerceIn(-containerHeightPx * (newScale - 1f), 0f)
                                )
                            } else {
                                onTransformUpdate(1f, 0f, 0f)
                            }
                            event.changes.forEach { it.consume() }
                            continue
                        }

                        if (currentScale > 1.001f) {
                            val shift = event.keyboardModifiers.isShiftPressed
                            val deltaX = (if (shift && scrollX == 0f) scrollY else scrollX) * wheelStepPx
                            val deltaY = (if (shift && scrollX == 0f) 0f else scrollY) * wheelStepPx
                            val minX = -containerWidthPx * (currentScale - 1f)
                            val minY = -containerHeightPx * (currentScale - 1f)
                            onTransformUpdate(
                                currentScale,
                                (currentOffsetX - deltaX).coerceIn(minX, 0f),
                                (currentOffsetY - deltaY).coerceIn(minY, 0f)
                            )
                        } else if (!isVerticalDragging && !isVerticalAnimating && verticalHandoffPage == null) {
                            val primaryAxis = if (scrollY != 0f) scrollY else scrollX
                            val now = SystemClock.uptimeMillis()
                            if (abs(primaryAxis) >= 0.1f && now - lastWheelPageTurnMs >= 180L) {
                                val target = if (primaryAxis > 0f) {
                                    (pagerState.currentPage + 1).coerceAtMost(controller.pageCount - 1)
                                } else {
                                    (pagerState.currentPage - 1).coerceAtLeast(0)
                                }
                                if (target != pagerState.currentPage) {
                                    lastWheelPageTurnMs = now
                                    coroutineScope.launch { pagerState.animateScrollToPage(target) }
                                }
                            }
                        }
                        event.changes.forEach { it.consume() }
                    }
                }
            }
            .pointerInput(containerWidthPx, containerHeightPx, swipeDirection) {
                awaitEachGesture {
                    val firstDown = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    val firstIsStylus = firstDown.type == PointerType.Stylus || firstDown.type == PointerType.Eraser
                    val firstIsMouse = firstDown.type == PointerType.Mouse
                    val firstIsMouseSecondary = firstIsMouse && (
                            currentEvent.buttons.isSecondaryPressed ||
                                    StylusHardwareState.isMouseSecondaryPressed
                            )

                    if (firstIsMouseSecondary) {
                        if (!currentActiveTool.isInkTool) {
                            firstDown.consume()
                            do {
                                val event = awaitPointerEvent(pass = PointerEventPass.Initial)
                                event.changes.forEach { if (it.type == PointerType.Mouse) it.consume() }
                            } while (event.changes.any { it.pressed })
                        }
                        return@awaitEachGesture
                    }

                    if (firstIsStylus) {
                        stylusTracker.lastStylusMs = System.currentTimeMillis()
                        stylusTracker.isStylusDown = true
                        if (currentActiveTool.isInkTool) {
                            do {
                                val event = awaitPointerEvent(pass = PointerEventPass.Initial)
                                val stillDown = event.changes.any { it.pressed && (it.type == PointerType.Stylus || it.type == PointerType.Eraser) }
                                stylusTracker.isStylusDown = stillDown
                                if (stillDown) stylusTracker.lastStylusMs = System.currentTimeMillis()
                                event.changes.forEach { if (it.type == PointerType.Touch) it.consume() }
                            } while (event.changes.any { it.pressed })
                            stylusTracker.isStylusDown = false
                            stylusTracker.lastStylusMs = System.currentTimeMillis()
                            return@awaitEachGesture
                        }
                    }

                    if (currentActiveTool.isInkTool &&
                        currentStylusOnly &&
                        firstDown.type == PointerType.Touch &&
                        (stylusTracker.isStylusDown || (System.currentTimeMillis() - stylusTracker.lastStylusMs) < 450L)
                    ) {
                        firstDown.consume()
                        do {
                            val event = awaitPointerEvent(pass = PointerEventPass.Initial)
                            event.changes.forEach { if (it.type == PointerType.Touch) it.consume() }
                        } while (event.changes.any { it.pressed })
                        return@awaitEachGesture
                    }

                    if (isVerticalAnimating || verticalHandoffPage != null) {
                        do {
                            val e = awaitPointerEvent(pass = PointerEventPass.Initial)
                            e.changes.forEach { it.consume() }
                        } while (e.changes.any { it.pressed })
                        return@awaitEachGesture
                    }

                    val downPos = firstDown.position
                    val downTime = System.currentTimeMillis()
                    val wasScrollingOnDown = pagerState.isScrollInProgress
                    var movedBeyondSlop = false
                    var wasMultiTouch = false
                    var overlayOwnsMultiTouch = false
                    var isVerticalSwipe = false
                    var lockedHorizontal = false
                    var verticalAccum = 0f
                    var velocityY = 0f
                    var lastMoveTime = downTime
                    val touchSlop = viewConfiguration.touchSlop
                    val allowInitialVerticalSwipe = currentActiveTool == DrawingTool.NONE ||
                            (currentActiveTool.isInkTool && currentStylusOnly)

                    do {
                        val event = awaitPointerEvent(pass = PointerEventPass.Initial)
                        val touchChanges = event.changes.filter { it.pressed && it.type == PointerType.Touch }
                        val pressedCount = touchChanges.size
                        val fingerCountChanged = event.changes.any { it.pressed != it.previousPressed }
                        val singleDragChange = when {
                            pressedCount == 1 -> touchChanges[0]
                            pressedCount == 0 && firstIsMouse &&
                                    !event.buttons.isSecondaryPressed &&
                                    !StylusHardwareState.isMouseSecondaryPressed ->
                                event.changes.firstOrNull { it.id == firstDown.id && it.pressed }
                            else -> null
                        }

                        if (pressedCount >= 2) {
                            if (!wasMultiTouch) {
                                val selBounds = OverlayGestureState.selectedItemBoundsInRoot
                                val vc = viewerCoords
                                if (selBounds != null && vc != null &&
                                    touchChanges.any { selBounds.inflate(44f).contains(vc.localToRoot(it.position)) }
                                ) {
                                    overlayOwnsMultiTouch = true
                                }
                            }
                            wasMultiTouch = true
                            movedBeyondSlop = true
                            pendingSingleTapJob?.cancel()
                            if (isVerticalSwipe) {
                                isVerticalSwipe = false; isVerticalDragging = false; verticalDragPx = 0f
                                coroutineScope.launch { verticalAnim.snapTo(0f) }
                            }
                            if (overlayOwnsMultiTouch) continue

                            if (!fingerCountChanged) {
                                val zoomChange = event.calculateZoom()
                                val panChange = event.calculatePan()
                                val oldCentroid = event.calculateCentroid(useCurrent = false)
                                if (oldCentroid != Offset.Unspecified) {
                                    val oldScale = currentScale
                                    val newScale = (oldScale * zoomChange).coerceIn(1f, currentMaxZoom)
                                    val ratio = newScale / oldScale
                                    val rawX = currentOffsetX * ratio + oldCentroid.x * (1f - ratio) + panChange.x
                                    val rawY = currentOffsetY * ratio + oldCentroid.y * (1f - ratio) + panChange.y
                                    if (newScale > 1.001f) {
                                        onTransformUpdate(
                                            newScale,
                                            rawX.coerceIn(-containerWidthPx * (newScale - 1f), 0f),
                                            rawY.coerceIn(-containerHeightPx * (newScale - 1f), 0f)
                                        )
                                    } else onTransformUpdate(1f, 0f, 0f)
                                }
                            }
                            event.changes.forEach { it.consume() }
                        } else if (singleDragChange != null) {
                            val deltaFromDown = singleDragChange.position - downPos
                            if (!movedBeyondSlop && deltaFromDown.getDistance() > touchSlop) {
                                movedBeyondSlop = true
                                pendingSingleTapJob?.cancel()
                                if (allowInitialVerticalSwipe &&
                                    swipeDirection == SwipeDirection.BOTH &&
                                    currentScale <= 1.001f &&
                                    !wasMultiTouch &&
                                    !pagerState.isScrollInProgress
                                ) {
                                    if (abs(deltaFromDown.y) > abs(deltaFromDown.x) * 1.1f) {
                                        isVerticalSwipe = true; verticalBasePage = pagerState.currentPage; isVerticalDragging = true
                                    } else lockedHorizontal = true
                                }
                            }

                            if (allowInitialVerticalSwipe && isVerticalSwipe && !lockedHorizontal && currentScale <= 1.001f) {
                                if (!fingerCountChanged) {
                                    val nowMove = System.currentTimeMillis()
                                    val dt = (nowMove - lastMoveTime).coerceAtLeast(1L)
                                    val dy = singleDragChange.position.y - singleDragChange.previousPosition.y
                                    if (dy != 0f) {
                                        velocityY = velocityY * 0.35f + (dy * 1000f / dt) * 0.65f
                                        lastMoveTime = nowMove
                                    }
                                    verticalAccum += dy
                                    val atBoundary = (verticalBasePage == 0 && verticalAccum > 0f) ||
                                            (verticalBasePage == controller.pageCount - 1 && verticalAccum < 0f)
                                    verticalDragPx = if (atBoundary) verticalAccum * 0.25f else verticalAccum.coerceIn(-pageStridePx, pageStridePx)
                                }
                                singleDragChange.consume()
                            }
                        }
                    } while (event.changes.any { it.pressed })

                    if (isVerticalSwipe) {
                        val distanceThreshold = (containerHeightPx * 0.16f).coerceIn(90f, 220f)
                        val basePage = verticalBasePage
                        val startDrag = verticalDragPx
                        val goNext = basePage < controller.pageCount - 1 && (startDrag < -distanceThreshold || (velocityY < -700f && startDrag < -24f))
                        val goPrev = basePage > 0 && (startDrag > distanceThreshold || (velocityY > 700f && startDrag > 24f))
                        val targetPage = when { goNext -> basePage + 1; goPrev -> basePage - 1; else -> basePage }
                        val targetOffset = when { goNext -> -pageStridePx; goPrev -> pageStridePx; else -> 0f }
                        val durationMs = (240f * (abs(targetOffset - startDrag) / pageStridePx).coerceIn(0.15f, 1f)).roundToInt().coerceIn(130, 260)

                        coroutineScope.launch(start = CoroutineStart.UNDISPATCHED) {
                            verticalAnim.snapTo(startDrag); isVerticalAnimating = true; isVerticalDragging = false; verticalDragPx = 0f
                            verticalAnim.animateTo(targetOffset, tween(durationMs, easing = FastOutSlowInEasing))
                            if (targetPage != basePage) {
                                verticalHandoffPage = targetPage; verticalAnim.snapTo(0f); isVerticalAnimating = false
                                pagerState.scrollToPage(targetPage); withFrameNanos { }; verticalHandoffPage = null
                            } else {
                                verticalAnim.snapTo(0f); isVerticalAnimating = false
                            }
                        }
                    } else if (currentActiveTool == DrawingTool.NONE) {
                        val now = System.currentTimeMillis()
                        if (!wasScrollingOnDown && !wasMultiTouch && !movedBeyondSlop && (now - downTime) < 300L) {
                            if (!currentDoubleTapZoom) {
                                coroutineScope.launch { delay(25L); currentOnToggleControls() }
                            } else if (now - lastTapTime < 280L && (downPos - lastTapPos).getDistance() < 120f) {
                                pendingSingleTapJob?.cancel(); lastTapTime = 0L
                                if (currentScale > 1.05f) onTransformUpdate(1f, 0f, 0f)
                                else {
                                    val targetScale = 2.3f.coerceAtMost(currentMaxZoom)
                                    onTransformUpdate(
                                        targetScale,
                                        (downPos.x * (1f - targetScale)).coerceIn(-containerWidthPx * (targetScale - 1f), 0f),
                                        (downPos.y * (1f - targetScale)).coerceIn(-containerHeightPx * (targetScale - 1f), 0f)
                                    )
                                }
                            } else {
                                lastTapTime = now; lastTapPos = downPos
                                pendingSingleTapJob?.cancel()
                                pendingSingleTapJob = coroutineScope.launch { delay(230L); currentOnToggleControls() }
                            }
                        }
                    }
                }
            }
            .pointerInput(containerWidthPx, containerHeightPx) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = true, pass = PointerEventPass.Final)
                    val isTouch = down.type == PointerType.Touch
                    val isMousePrimary = down.type == PointerType.Mouse &&
                            !currentEvent.buttons.isSecondaryPressed &&
                            !StylusHardwareState.isMouseSecondaryPressed
                    if (!isTouch && !isMousePrimary) return@awaitEachGesture
                    if (currentActiveTool.isInkTool && !currentStylusOnly) return@awaitEachGesture

                    var moved = false
                    val downPos = down.position
                    val touchSlop = viewConfiguration.touchSlop

                    do {
                        val event = awaitPointerEvent(pass = PointerEventPass.Final)
                        val ch = if (isTouch) {
                            val touches = event.changes.filter { it.pressed && it.type == PointerType.Touch }
                            if (touches.size != 1) break
                            touches[0]
                        } else {
                            if (event.buttons.isSecondaryPressed || StylusHardwareState.isMouseSecondaryPressed) break
                            event.changes.firstOrNull { it.id == down.id && it.pressed } ?: break
                        }
                        if (ch.isConsumed) break
                        if (!moved && (ch.position - downPos).getDistance() > touchSlop) moved = true

                        if (currentScale > 1.001f) {
                            val panChange = ch.position - ch.previousPosition
                            if (panChange != Offset.Zero) {
                                onTransformUpdate(
                                    currentScale,
                                    (currentOffsetX + panChange.x).coerceIn(-containerWidthPx * (currentScale - 1f), 0f),
                                    (currentOffsetY + panChange.y).coerceIn(-containerHeightPx * (currentScale - 1f), 0f)
                                )
                                ch.consume()
                            }
                        }
                    } while (event.changes.any { it.pressed })

                    if (!moved && currentActiveTool.toOverlayEditMode() != OverlayEditMode.READ_ONLY) {
                        overlayCallbacks.onSelectItem(null)
                    }
                }
            }
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        ) {
            if (swipeDirection == SwipeDirection.VERTICAL) {
                VerticalPager(
                    state = pagerState,
                    userScrollEnabled = allowFingerPager,
                    pageSpacing = 12.dp,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            scaleX = scale; scaleY = scale; translationX = offsetX; translationY = offsetY
                            transformOrigin = TransformOrigin(0f, 0f)
                        }
                        .onGloballyPositioned { pageLocator.contentCoords = it }
                ) { pageIndex ->
                    PdfPageItem(
                        controller, annotationState, marginState, pageLocator, pageIndex, pageAxis, activeTool, drawingConfig, stylusOnly,
                        penColorArgb, highlighterColorArgb, penWidthNorm, highlighterWidthNorm,
                        selectedOverlayId, revealedTapeIds, overlayCallbacks, renderWidthPx, containerWidthDp, containerHeightDp,
                        FitMode.FIT_PAGE, darkMode, fillFullScreenBox = true, zoomScale = scale
                    )
                }
            } else {
                HorizontalPager(
                    state = pagerState,
                    userScrollEnabled = allowFingerPager && !isVerticalDragging && !isVerticalAnimating,
                    pageSpacing = 12.dp,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            scaleX = scale; scaleY = scale; translationX = offsetX; translationY = offsetY + activeVerticalOffset
                            transformOrigin = TransformOrigin(0f, 0f)
                        }
                        .onGloballyPositioned { pageLocator.contentCoords = it }
                ) { pageIndex ->
                    PdfPageItem(
                        controller, annotationState, marginState, pageLocator, pageIndex, pageAxis, activeTool, drawingConfig, stylusOnly,
                        penColorArgb, highlighterColorArgb, penWidthNorm, highlighterWidthNorm,
                        selectedOverlayId, revealedTapeIds, overlayCallbacks, renderWidthPx, containerWidthDp, containerHeightDp,
                        FitMode.FIT_PAGE, darkMode, fillFullScreenBox = true, zoomScale = scale
                    )
                }

                if (swipeDirection == SwipeDirection.BOTH && (isVerticalDragging || isVerticalAnimating) && activeVerticalOffset != 0f) {
                    val incomingPage = if (activeVerticalOffset < 0f) verticalBasePage + 1 else verticalBasePage - 1
                    if (incomingPage in 0 until controller.pageCount) {
                        val incomingOffsetY = if (activeVerticalOffset < 0f) activeVerticalOffset + pageStridePx else activeVerticalOffset - pageStridePx
                        Box(modifier = Modifier.fillMaxSize().graphicsLayer { translationY = incomingOffsetY }) {
                            PdfPageItem(
                                controller, annotationState, marginState, null, incomingPage, pageAxis, DrawingTool.NONE, drawingConfig, stylusOnly,
                                penColorArgb, highlighterColorArgb, penWidthNorm, highlighterWidthNorm,
                                null, revealedTapeIds, overlayCallbacks, renderWidthPx, containerWidthDp, containerHeightDp,
                                FitMode.FIT_PAGE, darkMode, fillFullScreenBox = true, zoomScale = 1f
                            )
                        }
                    }
                }

                val handoffPage = verticalHandoffPage
                if (handoffPage != null && handoffPage in 0 until controller.pageCount) {
                    Box(modifier = Modifier.fillMaxSize().background(backgroundColor)) {
                        PdfPageItem(
                            controller, annotationState, marginState, null, handoffPage, pageAxis, DrawingTool.NONE, drawingConfig, stylusOnly,
                            penColorArgb, highlighterColorArgb, penWidthNorm, highlighterWidthNorm,
                            null, revealedTapeIds, overlayCallbacks, renderWidthPx, containerWidthDp, containerHeightDp,
                            FitMode.FIT_PAGE, darkMode, fillFullScreenBox = true, zoomScale = 1f
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MultiPageFitViewer(
    controller: PdfController,
    annotationState: PdfAnnotationState,
    marginState: PageMarginState,
    stylusTracker: StylusTracker,
    pageLocator: ViewportPageLocator,
    activeTool: DrawingTool,
    drawingConfig: DrawingConfig,
    stylusOnly: Boolean,
    penColorArgb: Int,
    highlighterColorArgb: Int,
    penWidthNorm: Float,
    highlighterWidthNorm: Float,
    selectedOverlayId: Long?,
    revealedTapeIds: Set<Long>,
    overlayCallbacks: OverlayCallbacks,
    initialPageIndex: Int,
    containerWidthDp: Dp,
    containerHeightDp: Dp,
    containerWidthPx: Float,
    containerHeightPx: Float,
    darkMode: DarkMode,
    layout: MultiPageLayout,
    separateCoverPage: Boolean,
    doubleTapZoom: Boolean,
    maxZoom: Float,
    scale: Float,
    offsetX: Float,
    offsetY: Float,
    onTransformUpdate: (scale: Float, offsetX: Float, offsetY: Float) -> Unit,
    onToggleControls: () -> Unit,
    jumpRequests: SharedFlow<Int>,
    onPageChanged: (Int) -> Unit
) {
    val groups = remember(controller.pageCount, layout, separateCoverPage) {
        buildMultiPageGroups(controller.pageCount, layout, separateCoverPage)
    }
    val safeGroupStart = findMultiPageGroupIndex(groups, initialPageIndex.coerceIn(0, (controller.pageCount - 1).coerceAtLeast(0)))
    val pagerState = rememberPagerState(initialPage = safeGroupStart, pageCount = { groups.size.coerceAtLeast(1) })
    val coroutineScope = rememberCoroutineScope()
    val density = LocalDensity.current
    var viewerCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }

    val currentScale by rememberUpdatedState(scale)
    val currentOffsetX by rememberUpdatedState(offsetX)
    val currentOffsetY by rememberUpdatedState(offsetY)
    val currentDoubleTapZoom by rememberUpdatedState(doubleTapZoom)
    val currentMaxZoom by rememberUpdatedState(maxZoom)
    val currentOnToggleControls by rememberUpdatedState(onToggleControls)
    val currentActiveTool by rememberUpdatedState(activeTool)
    val currentStylusOnly by rememberUpdatedState(stylusOnly)
    val currentGroups by rememberUpdatedState(groups)

    var lastTapTime by remember { mutableLongStateOf(0L) }
    var lastTapPos by remember { mutableStateOf(Offset.Zero) }
    var pendingSingleTapJob by remember { mutableStateOf<Job?>(null) }

    val outerPad = 6.dp
    val slotGap = 7.dp
    val cols = layout.cols
    val rows = layout.rows
    val cellWidthDp = ((containerWidthDp - outerPad * 2 - slotGap * (cols - 1)) / cols).coerceAtLeast(80.dp)
    val cellHeightDp = ((containerHeightDp - outerPad * 2 - slotGap * (rows - 1)) / rows).coerceAtLeast(80.dp)
    val cellWidthPx = with(density) { cellWidthDp.toPx() }
    val slotRenderWidthPx = if (layout == MultiPageLayout.GRID_2X2) {
        (cellWidthPx * 1.9f).roundToInt().coerceIn(820, 1440)
    } else {
        (cellWidthPx * 1.85f).roundToInt().coerceIn(960, 1800)
    }

    LaunchedEffect(jumpRequests) {
        jumpRequests.collect { targetPage ->
            val targetGroup = findMultiPageGroupIndex(currentGroups, targetPage.coerceIn(0, controller.pageCount - 1))
            pagerState.scrollToPage(targetGroup)
        }
    }

    LaunchedEffect(pagerState.currentPage, groups) {
        val firstPage = groups.getOrNull(pagerState.currentPage)?.firstOrNull() ?: 0
        onPageChanged(firstPage)
        onTransformUpdate(1f, 0f, 0f)
    }

    val preserveImagesDark = darkMode == DarkMode.ANATOMY_PRESERVE
    LaunchedEffect(pagerState.currentPage, groups, slotRenderWidthPx, preserveImagesDark) {
        val cur = pagerState.currentPage
        groups.getOrNull(cur + 1)?.forEach { pIdx ->
            controller.renderPage(pIdx, slotRenderWidthPx, preserveImagesDark)
        }
        if (layout != MultiPageLayout.GRID_2X2) {
            groups.getOrNull(cur - 1)?.forEach { pIdx ->
                controller.renderPage(pIdx, slotRenderWidthPx, preserveImagesDark)
            }
        }
    }

    val allowPagerSwipe = activeTool == DrawingTool.NONE && scale <= 1.01f
    val pageAxis = if (layout == MultiPageLayout.STACKED_2) CrossPageAxis.VERTICAL else CrossPageAxis.HORIZONTAL

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onGloballyPositioned { viewerCoords = it }
            .pointerInput(containerWidthPx, containerHeightPx) {
                awaitPointerEventScope {
                    val wheelStepPx = 96.dp.toPx()
                    var lastWheelGroupTurnMs = 0L
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        if (event.type != PointerEventType.Scroll) continue
                        var scrollX = 0f
                        var scrollY = 0f
                        event.changes.forEach { ch ->
                            scrollX += ch.scrollDelta.x
                            scrollY += ch.scrollDelta.y
                        }
                        if (scrollX == 0f && scrollY == 0f) continue

                        if (event.keyboardModifiers.isCtrlPressed && scrollY != 0f) {
                            val anchor = event.changes.firstOrNull()?.position
                                ?: Offset(containerWidthPx * 0.5f, containerHeightPx * 0.5f)
                            val oldScale = currentScale
                            val zoomFactor = 1.15f.pow(-scrollY.coerceIn(-3f, 3f))
                            val newScale = (oldScale * zoomFactor).coerceIn(1f, currentMaxZoom)
                            if (newScale > 1.001f) {
                                val ratio = newScale / oldScale
                                val rawX = currentOffsetX * ratio + anchor.x * (1f - ratio)
                                val rawY = currentOffsetY * ratio + anchor.y * (1f - ratio)
                                onTransformUpdate(
                                    newScale,
                                    rawX.coerceIn(-containerWidthPx * (newScale - 1f), 0f),
                                    rawY.coerceIn(-containerHeightPx * (newScale - 1f), 0f)
                                )
                            } else {
                                onTransformUpdate(1f, 0f, 0f)
                            }
                            event.changes.forEach { it.consume() }
                            continue
                        }

                        if (currentScale > 1.001f) {
                            val shift = event.keyboardModifiers.isShiftPressed
                            val deltaX = (if (shift && scrollX == 0f) scrollY else scrollX) * wheelStepPx
                            val deltaY = (if (shift && scrollX == 0f) 0f else scrollY) * wheelStepPx
                            val minX = -containerWidthPx * (currentScale - 1f)
                            val minY = -containerHeightPx * (currentScale - 1f)
                            onTransformUpdate(
                                currentScale,
                                (currentOffsetX - deltaX).coerceIn(minX, 0f),
                                (currentOffsetY - deltaY).coerceIn(minY, 0f)
                            )
                        } else {
                            val primaryAxis = if (scrollY != 0f) scrollY else scrollX
                            val now = SystemClock.uptimeMillis()
                            val lastGroup = (currentGroups.size - 1).coerceAtLeast(0)
                            if (abs(primaryAxis) >= 0.1f && now - lastWheelGroupTurnMs >= 180L) {
                                val targetGroup = if (primaryAxis > 0f) {
                                    (pagerState.currentPage + 1).coerceAtMost(lastGroup)
                                } else {
                                    (pagerState.currentPage - 1).coerceAtLeast(0)
                                }
                                if (targetGroup != pagerState.currentPage) {
                                    lastWheelGroupTurnMs = now
                                    coroutineScope.launch { pagerState.animateScrollToPage(targetGroup) }
                                }
                            }
                        }
                        event.changes.forEach { it.consume() }
                    }
                }
            }
            .pointerInput(containerWidthPx, containerHeightPx) {
                awaitEachGesture {
                    val firstDown = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    val firstIsStylus = firstDown.type == PointerType.Stylus || firstDown.type == PointerType.Eraser
                    val firstIsMouse = firstDown.type == PointerType.Mouse
                    val firstIsMouseSecondary = firstIsMouse && (
                            currentEvent.buttons.isSecondaryPressed ||
                                    StylusHardwareState.isMouseSecondaryPressed
                            )

                    if (firstIsMouseSecondary) {
                        if (!currentActiveTool.isInkTool) {
                            firstDown.consume()
                            do {
                                val event = awaitPointerEvent(pass = PointerEventPass.Initial)
                                event.changes.forEach { if (it.type == PointerType.Mouse) it.consume() }
                            } while (event.changes.any { it.pressed })
                        }
                        return@awaitEachGesture
                    }

                    if (firstIsStylus) {
                        stylusTracker.lastStylusMs = System.currentTimeMillis()
                        stylusTracker.isStylusDown = true
                        if (currentActiveTool.isInkTool) {
                            do {
                                val event = awaitPointerEvent(pass = PointerEventPass.Initial)
                                val stillDown = event.changes.any { it.pressed && (it.type == PointerType.Stylus || it.type == PointerType.Eraser) }
                                stylusTracker.isStylusDown = stillDown
                                if (stillDown) stylusTracker.lastStylusMs = System.currentTimeMillis()
                                event.changes.forEach { if (it.type == PointerType.Touch) it.consume() }
                            } while (event.changes.any { it.pressed })
                            stylusTracker.isStylusDown = false
                            stylusTracker.lastStylusMs = System.currentTimeMillis()
                            return@awaitEachGesture
                        }
                    }

                    if (currentActiveTool.isInkTool &&
                        currentStylusOnly &&
                        firstDown.type == PointerType.Touch &&
                        (stylusTracker.isStylusDown || (System.currentTimeMillis() - stylusTracker.lastStylusMs) < 450L)
                    ) {
                        firstDown.consume()
                        do {
                            val event = awaitPointerEvent(pass = PointerEventPass.Initial)
                            event.changes.forEach { if (it.type == PointerType.Touch) it.consume() }
                        } while (event.changes.any { it.pressed })
                        return@awaitEachGesture
                    }

                    val downPos = firstDown.position
                    val downTime = System.currentTimeMillis()
                    val wasScrollingOnDown = pagerState.isScrollInProgress
                    var movedBeyondSlop = false
                    var wasMultiTouch = false
                    var overlayOwnsMultiTouch = false
                    val touchSlop = viewConfiguration.touchSlop

                    do {
                        val event = awaitPointerEvent(pass = PointerEventPass.Initial)
                        val touchChanges = event.changes.filter { it.pressed && it.type == PointerType.Touch }
                        val pressedCount = touchChanges.size
                        val fingerCountChanged = event.changes.any { it.pressed != it.previousPressed }

                        if (pressedCount >= 2) {
                            if (!wasMultiTouch) {
                                val selBounds = OverlayGestureState.selectedItemBoundsInRoot
                                val vc = viewerCoords
                                if (selBounds != null && vc != null &&
                                    touchChanges.any { selBounds.inflate(44f).contains(vc.localToRoot(it.position)) }
                                ) {
                                    overlayOwnsMultiTouch = true
                                }
                            }
                            wasMultiTouch = true
                            movedBeyondSlop = true
                            pendingSingleTapJob?.cancel()
                            if (overlayOwnsMultiTouch) continue

                            if (!fingerCountChanged) {
                                val zoomChange = event.calculateZoom()
                                val panChange = event.calculatePan()
                                val oldCentroid = event.calculateCentroid(useCurrent = false)
                                if (oldCentroid != Offset.Unspecified) {
                                    val oldScale = currentScale
                                    val newScale = (oldScale * zoomChange).coerceIn(1f, currentMaxZoom)
                                    val ratio = newScale / oldScale
                                    val rawX = currentOffsetX * ratio + oldCentroid.x * (1f - ratio) + panChange.x
                                    val rawY = currentOffsetY * ratio + oldCentroid.y * (1f - ratio) + panChange.y
                                    if (newScale > 1.001f) {
                                        onTransformUpdate(
                                            newScale,
                                            rawX.coerceIn(-containerWidthPx * (newScale - 1f), 0f),
                                            rawY.coerceIn(-containerHeightPx * (newScale - 1f), 0f)
                                        )
                                    } else onTransformUpdate(1f, 0f, 0f)
                                }
                            }
                            event.changes.forEach { it.consume() }
                        } else if (pressedCount == 1) {
                            val change = touchChanges[0]
                            if (!movedBeyondSlop && (change.position - downPos).getDistance() > touchSlop) {
                                movedBeyondSlop = true
                                pendingSingleTapJob?.cancel()
                            }
                        } else if (firstIsMouse) {
                            val mouseCh = event.changes.firstOrNull { it.id == firstDown.id && it.pressed }
                            if (mouseCh != null && !movedBeyondSlop && (mouseCh.position - downPos).getDistance() > touchSlop) {
                                movedBeyondSlop = true
                                pendingSingleTapJob?.cancel()
                            }
                        }
                    } while (event.changes.any { it.pressed })

                    if (currentActiveTool == DrawingTool.NONE) {
                        val now = System.currentTimeMillis()
                        if (!wasScrollingOnDown && !wasMultiTouch && !movedBeyondSlop && (now - downTime) < 300L) {
                            if (!currentDoubleTapZoom) {
                                coroutineScope.launch { delay(25L); currentOnToggleControls() }
                            } else if (now - lastTapTime < 280L && (downPos - lastTapPos).getDistance() < 120f) {
                                pendingSingleTapJob?.cancel(); lastTapTime = 0L
                                if (currentScale > 1.05f) onTransformUpdate(1f, 0f, 0f)
                                else {
                                    val targetScale = 2.3f.coerceAtMost(currentMaxZoom)
                                    onTransformUpdate(
                                        targetScale,
                                        (downPos.x * (1f - targetScale)).coerceIn(-containerWidthPx * (targetScale - 1f), 0f),
                                        (downPos.y * (1f - targetScale)).coerceIn(-containerHeightPx * (targetScale - 1f), 0f)
                                    )
                                }
                            } else {
                                lastTapTime = now; lastTapPos = downPos
                                pendingSingleTapJob?.cancel()
                                pendingSingleTapJob = coroutineScope.launch { delay(230L); currentOnToggleControls() }
                            }
                        }
                    }
                }
            }
            .pointerInput(containerWidthPx, containerHeightPx) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = true, pass = PointerEventPass.Final)
                    val isTouch = down.type == PointerType.Touch
                    val isMousePrimaryInReadMode = down.type == PointerType.Mouse &&
                            currentActiveTool == DrawingTool.NONE &&
                            !currentEvent.buttons.isSecondaryPressed &&
                            !StylusHardwareState.isMouseSecondaryPressed
                    if (!isTouch && !isMousePrimaryInReadMode) return@awaitEachGesture
                    if (isTouch && currentActiveTool.isInkTool && !currentStylusOnly) return@awaitEachGesture

                    var moved = false
                    val downPos = down.position
                    val touchSlop = viewConfiguration.touchSlop

                    do {
                        val event = awaitPointerEvent(pass = PointerEventPass.Final)
                        val ch = if (isTouch) {
                            val touches = event.changes.filter { it.pressed && it.type == PointerType.Touch }
                            if (touches.size != 1) break
                            touches[0]
                        } else {
                            if (event.buttons.isSecondaryPressed || StylusHardwareState.isMouseSecondaryPressed) break
                            event.changes.firstOrNull { it.id == down.id && it.pressed } ?: break
                        }
                        if (ch.isConsumed) break
                        if (!moved && (ch.position - downPos).getDistance() > touchSlop) moved = true

                        if (currentScale > 1.001f) {
                            val panChange = ch.position - ch.previousPosition
                            if (panChange != Offset.Zero) {
                                onTransformUpdate(
                                    currentScale,
                                    (currentOffsetX + panChange.x).coerceIn(-containerWidthPx * (currentScale - 1f), 0f),
                                    (currentOffsetY + panChange.y).coerceIn(-containerHeightPx * (currentScale - 1f), 0f)
                                )
                                ch.consume()
                            }
                        }
                    } while (event.changes.any { it.pressed })

                    if (!moved && currentActiveTool.toOverlayEditMode() != OverlayEditMode.READ_ONLY) {
                        overlayCallbacks.onSelectItem(null)
                    }
                }
            }
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        ) {
            HorizontalPager(
                state = pagerState,
                userScrollEnabled = allowPagerSwipe,
                pageSpacing = 12.dp,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = scale; scaleY = scale; translationX = offsetX; translationY = offsetY
                        transformOrigin = TransformOrigin(0f, 0f)
                    }
                    .onGloballyPositioned { pageLocator.contentCoords = it }
            ) { groupIndex ->
                val groupPages = groups.getOrNull(groupIndex).orEmpty()
                val isStandaloneCover = layout == MultiPageLayout.SIDE_BY_SIDE_2 &&
                        separateCoverPage &&
                        groupPages.size == 1 &&
                        groupPages[0] == 0

                if (isStandaloneCover) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(outerPad),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .width(cellWidthDp)
                                .height(cellHeightDp),
                            contentAlignment = Alignment.Center
                        ) {
                            PdfPageItem(
                                controller = controller,
                                annotationState = annotationState,
                                marginState = marginState,
                                pageLocator = pageLocator,
                                pageIndex = 0,
                                crossPageAxis = pageAxis,
                                activeTool = activeTool,
                                drawingConfig = drawingConfig,
                                stylusOnly = stylusOnly,
                                penColorArgb = penColorArgb,
                                highlighterColorArgb = highlighterColorArgb,
                                penWidthNorm = penWidthNorm,
                                highlighterWidthNorm = highlighterWidthNorm,
                                selectedOverlayId = selectedOverlayId,
                                revealedTapeIds = revealedTapeIds,
                                overlayCallbacks = overlayCallbacks,
                                renderWidthPx = slotRenderWidthPx,
                                containerWidthDp = cellWidthDp,
                                containerHeightDp = cellHeightDp,
                                fitMode = FitMode.FIT_PAGE,
                                darkMode = darkMode,
                                fillFullScreenBox = true,
                                innerPaddingDp = 0.dp,
                                zoomScale = scale
                            )
                        }
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(outerPad),
                        verticalArrangement = Arrangement.spacedBy(slotGap, Alignment.CenterVertically),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        for (r in 0 until rows) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(slotGap, Alignment.CenterHorizontally),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                for (c in 0 until cols) {
                                    val slotIdx = r * cols + c
                                    val pageIdx = groupPages.getOrNull(slotIdx)
                                    Box(
                                        modifier = Modifier
                                            .width(cellWidthDp)
                                            .height(cellHeightDp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        if (pageIdx != null) {
                                            PdfPageItem(
                                                controller = controller,
                                                annotationState = annotationState,
                                                marginState = marginState,
                                                pageLocator = pageLocator,
                                                pageIndex = pageIdx,
                                                crossPageAxis = pageAxis,
                                                activeTool = activeTool,
                                                drawingConfig = drawingConfig,
                                                stylusOnly = stylusOnly,
                                                penColorArgb = penColorArgb,
                                                highlighterColorArgb = highlighterColorArgb,
                                                penWidthNorm = penWidthNorm,
                                                highlighterWidthNorm = highlighterWidthNorm,
                                                selectedOverlayId = selectedOverlayId,
                                                revealedTapeIds = revealedTapeIds,
                                                overlayCallbacks = overlayCallbacks,
                                                renderWidthPx = slotRenderWidthPx,
                                                containerWidthDp = cellWidthDp,
                                                containerHeightDp = cellHeightDp,
                                                fitMode = FitMode.FIT_PAGE,
                                                darkMode = darkMode,
                                                fillFullScreenBox = true,
                                                innerPaddingDp = 0.dp,
                                                zoomScale = scale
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

@Composable
private fun PdfPageItem(
    controller: PdfController,
    annotationState: PdfAnnotationState,
    marginState: PageMarginState,
    pageLocator: ViewportPageLocator?,
    pageIndex: Int,
    crossPageAxis: CrossPageAxis,
    activeTool: DrawingTool,
    drawingConfig: DrawingConfig,
    stylusOnly: Boolean,
    penColorArgb: Int,
    highlighterColorArgb: Int,
    penWidthNorm: Float,
    highlighterWidthNorm: Float,
    selectedOverlayId: Long?,
    revealedTapeIds: Set<Long>,
    overlayCallbacks: OverlayCallbacks,
    renderWidthPx: Int,
    containerWidthDp: Dp,
    containerHeightDp: Dp,
    fitMode: FitMode,
    darkMode: DarkMode,
    fillFullScreenBox: Boolean,
    verticalPaddingDp: Dp = 6.dp,
    innerPaddingDp: Dp? = null,
    zoomScale: Float = 1f
) {
    val preserveImagesDark = darkMode == DarkMode.ANATOMY_PRESERVE
    var bitmap by remember(controller, pageIndex, preserveImagesDark) {
        mutableStateOf(controller.getCachedPage(pageIndex, preserveImagesDark))
    }

    LaunchedEffect(controller, pageIndex, renderWidthPx, preserveImagesDark) {
        bitmap = controller.renderPage(pageIndex, renderWidthPx, preserveImagesDark)
    }

    val colorFilter = remember(darkMode) {
        if (darkMode == DarkMode.SMART_HUE) {
            ColorFilter.colorMatrix(
                ColorMatrix(
                    floatArrayOf(
                        0.517f, -1.287f, -0.130f, 0f, 245f,
                        -0.383f, -0.387f, -0.130f, 0f, 245f,
                        -0.383f, -1.287f, 0.770f, 0f, 245f,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
            )
        } else null
    }

    val currentBitmap = bitmap
    val pdfAspectRatio = remember(currentBitmap, controller) {
        if (currentBitmap != null && currentBitmap.height > 0) currentBitmap.width.toFloat() / currentBitmap.height
        else controller.defaultAspectRatio
    }
    val pageMargin = marginState.effectiveMargin(pageIndex)
    val expandedAspectRatio = pageMargin.expandedAspectRatio(pdfAspectRatio)

    DisposableEffect(pageLocator, pageIndex) {
        onDispose {
            pageLocator?.pageCoords?.remove(pageIndex)
            pageLocator?.pageMargins?.remove(pageIndex)
        }
    }

    val paddingH = innerPaddingDp ?: if (fillFullScreenBox) 8.dp else 16.dp
    val paddingV = innerPaddingDp ?: if (fillFullScreenBox) 8.dp else 12.dp
    val maxPageWidth = (containerWidthDp - paddingH).coerceAtLeast(100.dp)
    val maxPageHeight = (containerHeightDp - paddingV).coerceAtLeast(100.dp)

    val (pageWidthDp, pageHeightDp) = if (fitMode == FitMode.FIT_PAGE) {
        val widthLimitedHeight = maxPageWidth / expandedAspectRatio
        if (widthLimitedHeight <= maxPageHeight) maxPageWidth to widthLimitedHeight
        else (maxPageHeight * expandedAspectRatio) to maxPageHeight
    } else maxPageWidth to (maxPageWidth / expandedAspectRatio)

    val pageBgColor = Color(resolveMarginPalette(darkMode, pageMargin.paperTone).bgArgb)

    Box(
        modifier = if (fillFullScreenBox) Modifier.fillMaxSize() else Modifier.fillMaxWidth().padding(vertical = verticalPaddingDp),
        contentAlignment = Alignment.Center
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .width(pageWidthDp)
                .height(pageHeightDp)
                .onGloballyPositioned { coords ->
                    if (pageLocator != null) {
                        pageLocator.pageCoords[pageIndex] = coords
                        pageLocator.pageAspects[pageIndex] = pdfAspectRatio
                        pageLocator.pageMargins[pageIndex] = pageMargin
                    }
                }
                .background(pageBgColor),
            contentAlignment = Alignment.TopStart
        ) {
            if (currentBitmap != null) {
                val density = LocalDensity.current
                val expW = with(density) { maxWidth.toPx().coerceAtLeast(1f) }
                val expH = with(density) { maxHeight.toPx().coerceAtLeast(1f) }
                val metrics = PageMarginTransform.canvasMetrics(expW, expH, pageMargin)

                if (pageMargin.hasExpansion) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        drawMarginPaperBackground(pageMargin, metrics, darkMode)
                    }
                }

                Image(
                    bitmap = currentBitmap.asImageBitmap(),
                    contentDescription = "Sayfa ${pageIndex + 1}",
                    contentScale = ContentScale.FillBounds,
                    colorFilter = colorFilter,
                    modifier = if (pageMargin.hasExpansion) {
                        Modifier
                            .offset {
                                IntOffset(
                                    metrics.pdfOriginX.roundToInt(),
                                    metrics.pdfOriginY.roundToInt()
                                )
                            }
                            .unboundedExactSize(metrics.pdfW, metrics.pdfH)
                    } else {
                        Modifier.fillMaxSize()
                    }
                )

                if (pageMargin.hasExpansion) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        drawMarginPdfBoundaryDivider(pageMargin, metrics, darkMode)
                    }
                }

                drawingConfig.layerOrder.forEach { layer ->
                    when (layer) {
                        ContentLayer.IMAGE -> {
                            PageImageOverlayLayer(
                                pageIndex = pageIndex,
                                pageCount = controller.pageCount,
                                crossPageAxis = crossPageAxis,
                                editable = activeTool == DrawingTool.IMAGE,
                                imageNotes = annotationState.pageImageNotes(pageIndex),
                                selectedItemId = selectedOverlayId,
                                onSelectItem = overlayCallbacks.onSelectItem,
                                onEditImageCrop = overlayCallbacks.onEditImageCrop,
                                onDuplicateImage = overlayCallbacks.onDuplicateImage,
                                onUpdateImageNote = { p, item -> annotationState.updateImageNote(p, item) },
                                onMoveImageToPage = overlayCallbacks.onMoveImageToPage,
                                onDeleteImageNote = { p, id -> annotationState.removeImageNote(p, id) },
                                pageMargin = pageMargin,
                                modifier = Modifier.fillMaxSize()
                            )
                        }

                        ContentLayer.INK -> {
                            PageAnnotationCanvas(
                                pageIndex = pageIndex,
                                strokes = annotationState.pageStrokes(pageIndex),
                                isDarkPage = darkMode != DarkMode.LIGHT,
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
                                onStrokeFinished = { pIdx, stroke -> annotationState.addStroke(pIdx, stroke) },
                                onEraseAt = { pIdx, normPos, aspect, sessionId ->
                                    annotationState.eraseAt(
                                        pageIndex = pIdx,
                                        normPos = normPos,
                                        pageAspectRatio = aspect,
                                        eraserMode = drawingConfig.eraserMode,
                                        eraserRadiusNorm = drawingConfig.eraserRadiusNorm,
                                        sessionId = sessionId
                                    )
                                },
                                zoomScale = zoomScale,
                                pageMargin = pageMargin,
                                modifier = Modifier.fillMaxSize()
                            )
                        }

                        ContentLayer.TEXT -> {
                            PageTextOverlayLayer(
                                pageIndex = pageIndex,
                                pageCount = controller.pageCount,
                                crossPageAxis = crossPageAxis,
                                editable = activeTool == DrawingTool.TEXT,
                                textNotes = annotationState.pageTextNotes(pageIndex),
                                selectedItemId = selectedOverlayId,
                                onSelectItem = overlayCallbacks.onSelectItem,
                                onEditTextNote = overlayCallbacks.onEditTextNote,
                                onDuplicateText = overlayCallbacks.onDuplicateText,
                                onUpdateTextNote = { p, item -> annotationState.updateTextNote(p, item) },
                                onMoveTextToPage = overlayCallbacks.onMoveTextToPage,
                                onDeleteTextNote = { p, id -> annotationState.removeTextNote(p, id) },
                                pageMargin = pageMargin,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    }
                }

                PageTapeOverlayLayer(
                    pageIndex = pageIndex,
                    pageCount = controller.pageCount,
                    crossPageAxis = crossPageAxis,
                    editMode = activeTool.toOverlayEditMode(),
                    studyTapes = annotationState.pageStudyTapes(pageIndex),
                    selectedItemId = selectedOverlayId,
                    revealedTapeIds = revealedTapeIds,
                    onToggleTapeReveal = overlayCallbacks.onToggleTapeReveal,
                    onSelectItem = overlayCallbacks.onSelectItem,
                    onDuplicateTape = overlayCallbacks.onDuplicateTape,
                    onUpdateStudyTape = { p, item -> annotationState.updateStudyTape(p, item) },
                    onMoveTapeToPage = overlayCallbacks.onMoveTapeToPage,
                    onDeleteStudyTape = { p, id -> annotationState.removeStudyTape(p, id) },
                    pageMargin = pageMargin,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }
        }
    }
}