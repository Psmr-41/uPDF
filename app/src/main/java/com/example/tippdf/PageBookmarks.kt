package com.example.tippdf

import android.content.Context
import android.view.KeyEvent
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
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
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

// =========================================================================
// 1. Sayfa Yer İmi Veri Modeli ve Sabitler
// =========================================================================

internal const val BOOKMARK_MAX_LABEL_LENGTH = 36

enum class BookmarkColor(val label: String, val argb: Int) {
    AMBER("Altın", 0xFFFFB300.toInt()),
    RED("Kırmızı", 0xFFEF5350.toInt()),
    BLUE("Mavi", 0xFF42A5F5.toInt()),
    GREEN("Yeşil", 0xFF66BB6A.toInt()),
    PURPLE("Mor", 0xFFAB47BC.toInt()),
    TEAL("Turkuaz", 0xFF26C6DA.toInt());

    companion object {
        fun fromName(name: String?): BookmarkColor =
            entries.firstOrNull { it.name == name } ?: AMBER
    }
}

object BookmarkLabelPresets {
    val quickLabels: List<String> = listOf(
        "Sınavda çıkar",
        "Mekanizma",
        "Tekrar",
        "Önemli Şekil",
        "Tablo",
        "Zor Konu"
    )
}

fun normalizeBookmarkLabel(raw: String): String =
    raw.replace('\n', ' ')
        .replace('\r', ' ')
        .trim()
        .take(BOOKMARK_MAX_LABEL_LENGTH)

data class PageBookmark(
    val pageIndex: Int,
    val label: String = "",
    val color: BookmarkColor = BookmarkColor.AMBER,
    val updatedAtMs: Long = 0L
) {
    val normalizedLabel: String
        get() = normalizeBookmarkLabel(label)
}

data class DocumentBookmarks(
    val bookmarksByPage: Map<Int, PageBookmark> = emptyMap()
) {
    val count: Int get() = bookmarksByPage.size

    fun isEmpty(): Boolean = bookmarksByPage.isEmpty()

    fun isBookmarked(pageIndex: Int): Boolean = bookmarksByPage.containsKey(pageIndex)

    fun get(pageIndex: Int): PageBookmark? = bookmarksByPage[pageIndex]

    fun sortedPageIndices(): List<Int> = bookmarksByPage.keys.sorted()

    fun distinctLabelsWithCounts(): List<Pair<String, Int>> {
        val counts = LinkedHashMap<String, Int>()
        bookmarksByPage.values
            .sortedBy { it.pageIndex }
            .forEach { bm ->
                val lbl = bm.normalizedLabel
                if (lbl.isNotEmpty()) {
                    counts[lbl] = (counts[lbl] ?: 0) + 1
                }
            }
        return counts.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key.lowercase() })
            .map { it.key to it.value }
    }

    fun nextBookmarkedPage(fromPage: Int): Int? {
        val sorted = sortedPageIndices()
        if (sorted.isEmpty()) return null
        return sorted.firstOrNull { it > fromPage }
    }

    fun prevBookmarkedPage(fromPage: Int): Int? {
        val sorted = sortedPageIndices()
        if (sorted.isEmpty()) return null
        return sorted.lastOrNull { it < fromPage }
    }
}

// =========================================================================
// 2. İzole ve SHA-256 Tabanlı Depolama (pdf_bookmarks/bm_<sha256>.json)
// =========================================================================

object PageBookmarkStore {
    const val STORAGE_DIR_NAME = "pdf_bookmarks"

    fun storageFileName(uriString: String): String = "bm_${sha256Hex(uriString)}.json"

    internal fun fileForUri(context: Context, uriString: String): File {
        val dir = File(context.filesDir, STORAGE_DIR_NAME).apply { mkdirs() }
        return File(dir, storageFileName(uriString))
    }

    fun serializeToJsonString(doc: DocumentBookmarks): String {
        val bookmarksMap = LinkedHashMap<String, Any?>()
        doc.bookmarksByPage.entries
            .filter { it.key >= 0 }
            .sortedBy { it.key }
            .forEach { (pageIdx, bm) ->
                val entry = LinkedHashMap<String, Any?>().apply {
                    put("l", bm.normalizedLabel)
                    put("c", bm.color.name)
                    if (bm.updatedAtMs > 0L) {
                        put("t", bm.updatedAtMs)
                    }
                }
                bookmarksMap[pageIdx.toString()] = entry
            }
        val root = LinkedHashMap<String, Any?>().apply {
            put("v", 1)
            put("bookmarks", bookmarksMap)
        }
        return SimpleJsonCodec.encode(root)
    }

    @Suppress("UNCHECKED_CAST")
    fun deserializeFromJsonString(rawJson: String): DocumentBookmarks {
        val root = SimpleJsonCodec.decodeStrict(rawJson) as? Map<String, Any?>
            ?: return DocumentBookmarks()
        val rawMap = root["bookmarks"] as? Map<String, Any?>
            ?: return DocumentBookmarks()
        val result = LinkedHashMap<Int, PageBookmark>()
        for ((key, rawEntry) in rawMap) {
            val pageIdx = key.toIntOrNull() ?: continue
            if (pageIdx < 0) continue
            val obj = rawEntry as? Map<String, Any?> ?: continue
            val label = normalizeBookmarkLabel(obj.jsonStr("l", ""))
            val color = BookmarkColor.fromName(obj.jsonStr("c", BookmarkColor.AMBER.name))
            val updatedAt = obj.jsonLong("t", 0L).coerceAtLeast(0L)
            result[pageIdx] = PageBookmark(
                pageIndex = pageIdx,
                label = label,
                color = color,
                updatedAtMs = updatedAt
            )
        }
        return DocumentBookmarks(result)
    }

    /**
     * Atomik kayıt: hedef dosya önce silinmeden doğrudan `tmpFile.renameTo(file)` denenir;
     * yalnızca `false` dönerse `copyTo(file, overwrite = true)` + `tmpFile.delete()` fallback'i kullanılır.
     * Belge boşsa mevcut dosya diskten temizlenir.
     */
    fun saveToFile(file: File, snapshot: DocumentBookmarks) {
        if (snapshot.isEmpty()) {
            if (file.exists()) file.delete()
            return
        }
        file.parentFile?.mkdirs()
        val jsonText = serializeToJsonString(snapshot)
        val tmpFile = File(file.parentFile, "${file.name}.tmp")
        tmpFile.writeText(jsonText, Charsets.UTF_8)
        if (!tmpFile.renameTo(file)) {
            tmpFile.copyTo(file, overwrite = true)
            tmpFile.delete()
        }
    }

    fun loadFromFile(file: File): DocumentBookmarks {
        if (!file.exists() || file.length() == 0L) return DocumentBookmarks()
        return runCatching {
            deserializeFromJsonString(file.readText(Charsets.UTF_8))
        }.getOrDefault(DocumentBookmarks())
    }

    suspend fun load(context: Context, uriString: String): DocumentBookmarks =
        withContext(Dispatchers.IO) {
            loadFromFile(fileForUri(context, uriString))
        }

    suspend fun save(context: Context, uriString: String, snapshot: DocumentBookmarks) =
        withContext(Dispatchers.IO) {
            runCatching {
                saveToFile(fileForUri(context, uriString), snapshot)
            }
        }
}

// =========================================================================
// 3. Sayfa Izgarası Filtreleme Mantığı (Saf Kotlin — Birim Test Uyumlu)
// =========================================================================

enum class PageGridFilter(val label: String) {
    ALL("Tümü"),
    BOOKMARKED("Yer İmleri"),
    ANNOTATED("Notlu"),
    GHOST_SHEET("Hayalet Yaprak")
}

fun filterGridPages(
    pageCount: Int,
    filter: PageGridFilter,
    bookmarks: DocumentBookmarks,
    annotatedPages: Set<Int> = emptySet(),
    ghostSheetPages: Set<Int> = emptySet(),
    selectedBookmarkLabel: String? = null
): List<Int> {
    if (pageCount <= 0) return emptyList()
    val normalizedTargetLabel = selectedBookmarkLabel?.let { normalizeBookmarkLabel(it) }
        ?.takeIf { it.isNotEmpty() }

    return when (filter) {
        PageGridFilter.ALL -> (0 until pageCount).toList()
        PageGridFilter.BOOKMARKED -> (0 until pageCount).filter { idx ->
            val bm = bookmarks.get(idx) ?: return@filter false
            normalizedTargetLabel == null || bm.normalizedLabel.equals(normalizedTargetLabel, ignoreCase = true)
        }
        PageGridFilter.ANNOTATED -> (0 until pageCount).filter { it in annotatedPages }
        PageGridFilter.GHOST_SHEET -> (0 until pageCount).filter { it in ghostSheetPages }
    }
}

// =========================================================================
// 4. Klavye Kısayolları Yardımcısı (PDF Okuyucu)
// =========================================================================

internal fun dispatchBookmarkShortcutKey(
    event: KeyEvent,
    onToggleBookmark: () -> Unit,
    onEditBookmark: () -> Unit,
    onPrevBookmark: () -> Unit,
    onNextBookmark: () -> Unit
): Boolean {
    if (event.action != KeyEvent.ACTION_DOWN) return false
    if (event.repeatCount != 0) return false
    if (event.isMetaPressed) return false

    val ctrl = event.isCtrlPressed
    val shift = event.isShiftPressed
    val alt = event.isAltPressed

    // Ctrl+B: ekle/kaldır | Ctrl+Shift+B: etiket & renk düzenle
    if (ctrl && !alt && event.keyCode == KeyEvent.KEYCODE_B) {
        if (shift) onEditBookmark() else onToggleBookmark()
        return true
    }

    // Ctrl+PageUp / Ctrl+PageDown: önceki / sonraki yer imi
    if (ctrl && !alt && !shift) {
        when (event.keyCode) {
            KeyEvent.KEYCODE_PAGE_UP -> {
                onPrevBookmark()
                return true
            }
            KeyEvent.KEYCODE_PAGE_DOWN -> {
                onNextBookmark()
                return true
            }
        }
    }

    // Alt+Sol / Alt+Sağ: önceki / sonraki yer imi
    if (alt && !ctrl && !shift) {
        when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> {
                onPrevBookmark()
                return true
            }
            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                onNextBookmark()
                return true
            }
        }
    }

    return false
}

// =========================================================================
// 5. Compose Durum Yönetimi (120 ms Debounced + Dispose Flush)
// =========================================================================

private val bookmarkFlushScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

@Stable
class PageBookmarkState(
    private val appContext: Context,
    private val uriString: String,
    private val scope: CoroutineScope
) {
    private val bookmarksByPage = mutableStateMapOf<Int, PageBookmark>()
    private var saveJob: Job? = null
    private var mutationVersion: Long = 0L
    private var persistedVersion: Long = 0L

    val count: Int get() = bookmarksByPage.size

    fun isBookmarked(pageIndex: Int): Boolean = bookmarksByPage.containsKey(pageIndex)

    fun get(pageIndex: Int): PageBookmark? = bookmarksByPage[pageIndex]

    fun snapshot(): DocumentBookmarks = DocumentBookmarks(HashMap(bookmarksByPage))

    fun nextBookmarkedPage(fromPage: Int): Int? = snapshot().nextBookmarkedPage(fromPage)

    fun prevBookmarkedPage(fromPage: Int): Int? = snapshot().prevBookmarkedPage(fromPage)

    fun distinctLabelsWithCounts(): List<Pair<String, Int>> = snapshot().distinctLabelsWithCounts()

    /**
     * Sayfa yer imliyse kaldırır ve `null` döner; değilse varsayılan renkle ekleyip yeni kaydı döner.
     */
    fun toggleBookmark(pageIndex: Int): PageBookmark? {
        if (pageIndex < 0) return null
        val existing = bookmarksByPage[pageIndex]
        return if (existing != null) {
            bookmarksByPage.remove(pageIndex)
            scheduleSave()
            null
        } else {
            val created = PageBookmark(
                pageIndex = pageIndex,
                label = "",
                color = BookmarkColor.AMBER,
                updatedAtMs = System.currentTimeMillis()
            )
            bookmarksByPage[pageIndex] = created
            scheduleSave()
            created
        }
    }

    fun upsertBookmark(
        pageIndex: Int,
        label: String,
        color: BookmarkColor
    ): PageBookmark? {
        if (pageIndex < 0) return null
        val item = PageBookmark(
            pageIndex = pageIndex,
            label = normalizeBookmarkLabel(label),
            color = color,
            updatedAtMs = System.currentTimeMillis()
        )
        bookmarksByPage[pageIndex] = item
        scheduleSave()
        return item
    }

    fun removeBookmark(pageIndex: Int) {
        if (bookmarksByPage.remove(pageIndex) != null) {
            scheduleSave()
        }
    }

    fun cancelPendingSave() {
        saveJob?.cancel()
        saveJob = null
    }

    /**
     * Paket içe aktarma sonrası yer imlerini canlı state'e uygular ve disk senkronizasyon
     * sürümünü günceller.
     */
    fun applyImportedSnapshot(imported: DocumentBookmarks, alreadyPersisted: Boolean = true) {
        cancelPendingSave()
        bookmarksByPage.clear()
        bookmarksByPage.putAll(imported.bookmarksByPage)
        if (alreadyPersisted) {
            mutationVersion++
            persistedVersion = mutationVersion
        } else {
            scheduleSave()
        }
    }

    suspend fun loadFromDisk() {
        val loaded = PageBookmarkStore.load(appContext, uriString)
        if (mutationVersion == 0L) {
            bookmarksByPage.clear()
            bookmarksByPage.putAll(loaded.bookmarksByPage)
        } else {
            // Yükleme tamamlanmadan önce kullanıcı değişiklik yaptıysa yalnızca çakışmayanları birleştir
            loaded.bookmarksByPage.forEach { (pIdx, bm) ->
                if (!bookmarksByPage.containsKey(pIdx)) {
                    bookmarksByPage[pIdx] = bm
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
            PageBookmarkStore.save(appContext, uriString, snap)
            if (targetVersion > persistedVersion) {
                persistedVersion = targetVersion
            }
        }
    }

    /**
     * Ekran kapanırken veya başka PDF'e geçerken 120 ms debounced bekleyen kayıt varsa
     * uygulama ömrüne bağlı IO scope üzerinde diske güvenle flush eder.
     */
    fun flushPendingSaveOnDispose() {
        saveJob?.cancel()
        saveJob = null
        if (mutationVersion > persistedVersion) {
            val targetVersion = mutationVersion
            val snap = snapshot()
            val ctx = appContext
            val uri = uriString
            bookmarkFlushScope.launch {
                PageBookmarkStore.save(ctx, uri, snap)
                if (targetVersion > persistedVersion) {
                    persistedVersion = targetVersion
                }
            }
        }
    }
}

@Composable
fun rememberPageBookmarkState(uriString: String): PageBookmarkState {
    val appContext = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val state = remember(uriString) { PageBookmarkState(appContext, uriString, scope) }
    LaunchedEffect(state) { state.loadFromDisk() }
    DisposableEffect(state) {
        onDispose { state.flushPendingSaveOnDispose() }
    }
    return state
}

// =========================================================================
// 6. UI Bileşenleri (Yer İmi İkonu, Hızlı Mini Hap, Etiket Düzenleme Diyaloğu)
// =========================================================================

@Composable
fun BookmarkRibbonIcon(
    filled: Boolean,
    color: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val padX = w * 0.19f
        val topY = h * 0.10f
        val bottomY = h * 0.90f
        val notchY = h * 0.67f
        val cx = w * 0.5f

        val path = Path().apply {
            moveTo(padX, topY)
            lineTo(w - padX, topY)
            lineTo(w - padX, bottomY)
            lineTo(cx, notchY)
            lineTo(padX, bottomY)
            close()
        }

        if (filled) {
            drawPath(path = path, color = color, style = Fill)
            drawPath(
                path = path,
                color = Color.White.copy(alpha = 0.25f),
                style = Stroke(width = w * 0.06f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            )
        } else {
            drawPath(
                path = path,
                color = color,
                style = Stroke(width = w * 0.10f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            )
        }
    }
}

@Composable
fun BookmarkQuickAddedBanner(
    pageIndex: Int,
    bookmark: PageBookmark,
    onEditClick: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        color = Color(0xF022252F),
        border = BorderStroke(1.dp, Color(bookmark.color.argb).copy(alpha = 0.55f)),
        shape = RoundedCornerShape(24.dp),
        shadowElevation = 6.dp,
        modifier = modifier
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .clickable(onClick = onEditClick)
                .padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp)
        ) {
            BookmarkRibbonIcon(
                filled = true,
                color = Color(bookmark.color.argb),
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = "Sayfa ${pageIndex + 1} yer imlendi",
                color = Color.White,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Surface(
                color = Color(bookmark.color.argb).copy(alpha = 0.22f),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .clickable(onClick = onEditClick)
            ) {
                Text(
                    text = "Etiket Ekle",
                    color = Color(bookmark.color.argb),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                )
            }
            Text(
                text = "×",
                color = Color(0xFF9E9EA8),
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable(onClick = onDismiss)
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BookmarkEditDialog(
    pageIndex: Int,
    existing: PageBookmark?,
    onDismiss: () -> Unit,
    onSave: (label: String, color: BookmarkColor) -> Unit,
    onRemove: (() -> Unit)? = null
) {
    var labelInput by remember(pageIndex, existing) {
        mutableStateOf(existing?.normalizedLabel.orEmpty())
    }
    var selectedColor by remember(pageIndex, existing) {
        mutableStateOf(existing?.color ?: BookmarkColor.AMBER)
    }

    fun submit() {
        onSave(normalizeBookmarkLabel(labelInput), selectedColor)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF1E2028),
        titleContentColor = Color.White,
        textContentColor = Color.White,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                BookmarkRibbonIcon(
                    filled = true,
                    color = Color(selectedColor.argb),
                    modifier = Modifier.size(20.dp)
                )
                Text(
                    text = "Sayfa ${pageIndex + 1} Yer İmi",
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = "Renk Etiketi",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color(0xFFB4B4BE)
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    BookmarkColor.entries.forEach { swatch ->
                        val isSelected = swatch == selectedColor
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .background(Color(swatch.argb))
                                .border(
                                    width = if (isSelected) 2.5.dp else 1.dp,
                                    color = if (isSelected) Color.White else Color.White.copy(alpha = 0.25f),
                                    shape = CircleShape
                                )
                                .clickable { selectedColor = swatch }
                        ) {
                            if (isSelected) {
                                Text(
                                    text = "✓",
                                    color = Color(0xFF121216),
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.ExtraBold
                                )
                            }
                        }
                    }
                }

                Text(
                    text = "Hızlı Etiketler",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color(0xFFB4B4BE)
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    BookmarkLabelPresets.quickLabels.forEach { preset ->
                        val isSelected = labelInput.trim().equals(preset, ignoreCase = true)
                        Surface(
                            color = if (isSelected) Color(selectedColor.argb).copy(alpha = 0.24f) else Color.White.copy(alpha = 0.07f),
                            border = BorderStroke(
                                1.dp,
                                if (isSelected) Color(selectedColor.argb) else Color.White.copy(alpha = 0.14f)
                            ),
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .clip(RoundedCornerShape(16.dp))
                                .clickable {
                                    labelInput = if (isSelected) "" else preset
                                }
                        ) {
                            Text(
                                text = preset,
                                color = if (isSelected) Color(selectedColor.argb) else Color(0xFFE2E2EA),
                                fontSize = 12.sp,
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                            )
                        }
                    }
                }

                OutlinedTextField(
                    value = labelInput,
                    onValueChange = { raw ->
                        labelInput = raw.replace('\n', ' ').replace('\r', ' ').take(BOOKMARK_MAX_LABEL_LENGTH)
                    },
                    singleLine = true,
                    label = { Text("Kısa etiket (isteğe bağlı)") },
                    placeholder = { Text("Örn. Sınavda çıkar, Mekanizma") },
                    trailingIcon = if (labelInput.isNotEmpty()) {
                        {
                            TextButton(
                                onClick = { labelInput = "" },
                                contentPadding = PaddingValues(0.dp),
                                modifier = Modifier.size(32.dp)
                            ) {
                                Text("×", fontSize = 18.sp, color = Color(0xFFB4B4BE))
                            }
                        }
                    } else null,
                    supportingText = {
                        Text("${labelInput.length}/$BOOKMARK_MAX_LABEL_LENGTH")
                    },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { submit() }),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(onClick = { submit() }) {
                Text("Kaydet")
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (existing != null && onRemove != null) {
                    TextButton(onClick = onRemove) {
                        Text("Kaldır", color = Color(0xFFEF5350))
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text("İptal")
                }
            }
        }
    )
}
