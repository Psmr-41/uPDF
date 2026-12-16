package com.example.tippdf

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas as ComposeCanvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.Typeface as ComposeTypeface
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.Locale

// =========================================================================
// 1. Font Yönetimi (Varsayılan + Dışarıdan .ttf / .otf Font Yükleme)
// =========================================================================

data class FontOption(
    val id: String,
    val label: String,
    val isCustom: Boolean = false,
    val filePath: String? = null
)

object CustomFontStore {
    const val FONT_SANS = "builtin:sans"
    const val FONT_SERIF = "builtin:serif"
    const val FONT_MONO = "builtin:mono"
    const val FONT_CURSIVE = "builtin:cursive"

    private val typefaceCache = HashMap<String, Typeface>()
    private val fontFamilyCache = HashMap<String, FontFamily>()

    private fun fontsDir(context: Context): File =
        File(context.filesDir, "custom_fonts").apply { mkdirs() }

    fun builtInFonts(): List<FontOption> = listOf(
        FontOption(FONT_SANS, "Modern"),
        FontOption(FONT_SERIF, "Klasik"),
        FontOption(FONT_MONO, "Daktilo"),
        FontOption(FONT_CURSIVE, "El Yazısı")
    )

    fun loadAll(context: Context): List<FontOption> {
        val custom = fontsDir(context)
            .listFiles()
            ?.filter { it.isFile && (it.extension.equals("ttf", true) || it.extension.equals("otf", true)) }
            ?.sortedBy { it.name.lowercase(Locale.getDefault()) }
            ?.map { file ->
                val cleanLabel = file.nameWithoutExtension
                    .replace('_', ' ')
                    .replace('-', ' ')
                    .trim()
                    .ifBlank { file.name }
                FontOption(
                    id = "custom:${file.name}",
                    label = cleanLabel,
                    isCustom = true,
                    filePath = file.absolutePath
                )
            }.orEmpty()
        return builtInFonts() + custom
    }

    suspend fun importFont(context: Context, uri: Uri): Result<FontOption> =
        withContext(Dispatchers.IO) {
            runCatching {
                val rawName = resolveDisplayName(context, uri)
                val ext = when {
                    rawName.endsWith(".otf", true) -> "otf"
                    rawName.endsWith(".ttf", true) -> "ttf"
                    else -> "ttf"
                }
                val baseName = sanitizeFileName(
                    rawName.removeSuffix(".ttf").removeSuffix(".TTF")
                        .removeSuffix(".otf").removeSuffix(".OTF"),
                    "OzelFont_${System.currentTimeMillis() % 10000}"
                )
                val dir = fontsDir(context)
                val destFile = File(dir, "$baseName.$ext")
                val tmpFile = File(dir, "${baseName}_check.$ext")

                context.contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(tmpFile).use { output -> input.copyTo(output) }
                } ?: throw IllegalStateException("Font dosyası okunamadı.")

                val header = ByteArray(4)
                val read = tmpFile.inputStream().use { it.read(header) }
                val validMagic = read == 4 && (
                        // TrueType: 00 01 00 00 veya "true"
                        (header[0] == 0.toByte() && header[1] == 1.toByte() && header[2] == 0.toByte() && header[3] == 0.toByte()) ||
                                String(header, Charsets.US_ASCII) == "true" ||
                                // OpenType: "OTTO" veya TrueType Collection: "ttcf"
                                String(header, Charsets.US_ASCII) == "OTTO" ||
                                String(header, Charsets.US_ASCII) == "ttcf"
                        )
                if (!validMagic) {
                    tmpFile.delete()
                    throw IllegalArgumentException("Lütfen geçerli bir .ttf veya .otf font dosyası seç.")
                }

                // Android Typeface doğrulaması
                val testTf = runCatching { Typeface.createFromFile(tmpFile) }.getOrNull()
                if (testTf == null) {
                    tmpFile.delete()
                    throw IllegalArgumentException("Bu font dosyası bozuk veya desteklenmiyor.")
                }

                if (destFile.exists()) destFile.delete()
                tmpFile.renameTo(destFile)

                val id = "custom:${destFile.name}"
                typefaceCache[id] = testTf
                fontFamilyCache[id] = FontFamily(ComposeTypeface(testTf))

                FontOption(
                    id = id,
                    label = baseName.replace('_', ' '),
                    isCustom = true,
                    filePath = destFile.absolutePath
                )
            }
        }

    fun deleteCustomFont(context: Context, fontId: String) {
        if (!fontId.startsWith("custom:")) return
        val fileName = fontId.removePrefix("custom:")
        val file = File(fontsDir(context), fileName)
        if (file.exists()) file.delete()
        typefaceCache.remove(fontId)
        fontFamilyCache.remove(fontId)
    }

    fun resolveAndroidTypeface(
        context: Context,
        fontId: String,
        bold: Boolean,
        italic: Boolean
    ): Typeface {
        val style = when {
            bold && italic -> Typeface.BOLD_ITALIC
            bold -> Typeface.BOLD
            italic -> Typeface.ITALIC
            else -> Typeface.NORMAL
        }
        val base = when {
            fontId == FONT_SERIF -> Typeface.SERIF
            fontId == FONT_MONO -> Typeface.MONOSPACE
            fontId == FONT_CURSIVE -> Typeface.create("cursive", Typeface.NORMAL)
            fontId.startsWith("custom:") -> {
                typefaceCache.getOrPut(fontId) {
                    val file = File(fontsDir(context), fontId.removePrefix("custom:"))
                    if (file.exists()) {
                        runCatching { Typeface.createFromFile(file) }.getOrDefault(Typeface.SANS_SERIF)
                    } else {
                        Typeface.SANS_SERIF
                    }
                }
            }
            else -> Typeface.SANS_SERIF
        }
        return Typeface.create(base, style)
    }

    fun resolveComposeFontFamily(context: Context, fontId: String): FontFamily {
        return when {
            fontId == FONT_SERIF -> FontFamily.Serif
            fontId == FONT_MONO -> FontFamily.Monospace
            fontId == FONT_CURSIVE -> FontFamily.Cursive
            fontId.startsWith("custom:") -> {
                fontFamilyCache.getOrPut(fontId) {
                    val tf = resolveAndroidTypeface(context, fontId, bold = false, italic = false)
                    FontFamily(ComposeTypeface(tf))
                }
            }
            else -> FontFamily.SansSerif
        }
    }
}

// =========================================================================
// 2. Boş Sayfa / Not Defteri Oluşturucu (Düz, Çizgili, Kareli, Noktalı, Cornell)
// =========================================================================

enum class NotebookTemplate(val label: String) {
    BLANK("Düz Boş"),
    LINED("Çizgili"),
    GRID("Kareli"),
    DOTTED("Noktalı"),
    CORNELL("Cornell Not")
}

enum class NotebookPaperTheme(
    val label: String,
    val bgArgb: Int,
    val lineArgb: Int,
    val accentArgb: Int
) {
    WHITE("Beyaz", 0xFFFFFFFF.toInt(), 0xFFD0D7E2.toInt(), 0xFFE57373.toInt()),
    CREAM("Krem", 0xFFFAF4E4.toInt(), 0xFFDBD0B8.toInt(), 0xFFD48872.toInt()),
    DARK("Koyu", 0xFF1A1B20.toInt(), 0xFF333744.toInt(), 0xFF5C6BC0.toInt())
}

enum class NotebookOrientation(val label: String, val widthPt: Int, val heightPt: Int) {
    PORTRAIT("Dikey A4", 595, 842),
    LANDSCAPE("Yatay A4", 842, 595)
}

object NotebookPdfEngine {
    suspend fun createNotebookPdf(
        context: Context,
        title: String,
        template: NotebookTemplate,
        paperTheme: NotebookPaperTheme,
        orientation: NotebookOrientation,
        pageCount: Int,
        onProgress: (done: Int, total: Int) -> Unit
    ): ToolResult = withContext(Dispatchers.IO) {
        val safePages = pageCount.coerceIn(1, 100)
        val safeTitle = sanitizeFileName(title, defaultTimestampName("NotDefteri"))
        val fileName = "$safeTitle.pdf"

        val w = orientation.widthPt
        val h = orientation.heightPt
        val document = PdfDocument()

        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = paperTheme.lineArgb
            strokeWidth = 0.75f
            style = Paint.Style.STROKE
        }
        val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = paperTheme.lineArgb
            style = Paint.Style.FILL
        }
        val accentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = paperTheme.accentArgb
            strokeWidth = 1.15f
            style = Paint.Style.STROKE
        }
        val headerTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = paperTheme.lineArgb
            textSize = 9.5f
        }

        try {
            for (p in 1..safePages) {
                onProgress(p - 1, safePages)
                val info = PdfDocument.PageInfo.Builder(w, h, p).create()
                val page = document.startPage(info)
                val canvas = page.canvas
                canvas.drawColor(paperTheme.bgArgb)

                drawNotebookTemplate(
                    canvas = canvas,
                    w = w.toFloat(),
                    h = h.toFloat(),
                    template = template,
                    linePaint = linePaint,
                    dotPaint = dotPaint,
                    accentPaint = accentPaint,
                    labelPaint = headerTextPaint
                )

                document.finishPage(page)
            }

            onProgress(safePages, safePages)
            val (uri, pathLabel) = writeToDownloads(context, fileName, "application/pdf") { out ->
                document.writeTo(out)
            }
            ToolResult(
                uri = uri,
                title = safeTitle,
                displayLocation = pathLabel,
                mimeType = "application/pdf",
                isPdf = true,
                summary = "$safePages sayfalık ${template.label} (${paperTheme.label}) not defteri oluşturuldu."
            )
        } finally {
            document.close()
        }
    }

    private fun drawNotebookTemplate(
        canvas: Canvas,
        w: Float,
        h: Float,
        template: NotebookTemplate,
        linePaint: Paint,
        dotPaint: Paint,
        accentPaint: Paint,
        labelPaint: Paint
    ) {
        when (template) {
            NotebookTemplate.BLANK -> Unit

            NotebookTemplate.LINED -> {
                val topStart = 58f
                val bottomEnd = h - 38f
                val spacing = 24f
                var y = topStart
                while (y <= bottomEnd) {
                    canvas.drawLine(36f, y, w - 36f, y, linePaint)
                    y += spacing
                }
                canvas.drawLine(72f, 28f, 72f, h - 28f, accentPaint)
            }

            NotebookTemplate.GRID -> {
                val step = 20f
                val margin = 24f
                var x = margin
                while (x <= w - margin) {
                    canvas.drawLine(x, margin, x, h - margin, linePaint)
                    x += step
                }
                var y = margin
                while (y <= h - margin) {
                    canvas.drawLine(margin, y, w - margin, y, linePaint)
                    y += step
                }
            }

            NotebookTemplate.DOTTED -> {
                val step = 20f
                val margin = 28f
                var y = margin
                while (y <= h - margin) {
                    var x = margin
                    while (x <= w - margin) {
                        canvas.drawCircle(x, y, 1.15f, dotPaint)
                        x += step
                    }
                    y += step
                }
            }

            NotebookTemplate.CORNELL -> {
                val margin = 32f
                val headerY = 74f
                val summaryY = h - 120f
                val cueX = w * 0.29f

                // Dış çerçeve ve ana bölücüler
                canvas.drawLine(margin, headerY, w - margin, headerY, accentPaint)
                canvas.drawLine(margin, summaryY, w - margin, summaryY, accentPaint)
                canvas.drawLine(cueX, headerY, cueX, summaryY, accentPaint)

                // Ana not sütunu yatay çizgileri
                var y = headerY + 24f
                while (y < summaryY - 8f) {
                    canvas.drawLine(cueX + 8f, y, w - margin, y, linePaint)
                    y += 22f
                }

                // Özet alanı çizgileri
                var sy = summaryY + 26f
                while (sy < h - 24f) {
                    canvas.drawLine(margin, sy, w - margin, sy, linePaint)
                    sy += 22f
                }

                canvas.drawText("KONU / DERS:", margin, headerY - 30f, labelPaint)
                canvas.drawText("TARİH:", w - margin - 110f, headerY - 30f, labelPaint)
                canvas.drawText("ANAHTAR KELİMELER", margin + 4f, headerY + 14f, labelPaint)
                canvas.drawText("DERS NOTLARI", cueX + 10f, headerY + 14f, labelPaint)
                canvas.drawText("ÖZET", margin + 4f, summaryY + 14f, labelPaint)
            }
        }
    }
}

@Composable
fun NotebookCreatorDialog(
    onDismiss: () -> Unit,
    onOpenCreatedNotebook: (Uri, String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var title by remember { mutableStateOf(defaultTimestampName("NotDefteri")) }
    var template by remember { mutableStateOf(NotebookTemplate.LINED) }
    var paperTheme by remember { mutableStateOf(NotebookPaperTheme.WHITE) }
    var orientation by remember { mutableStateOf(NotebookOrientation.PORTRAIT) }
    var pageCountInput by remember { mutableStateOf("10") }

    var isCreating by remember { mutableStateOf(false) }
    var progressRatio by remember { mutableFloatStateOf(0f) }
    var errorText by remember { mutableStateOf<String?>(null) }

    Dialog(
        onDismissRequest = { if (!isCreating) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            color = Color(0xFF1A1B20),
            shape = RoundedCornerShape(22.dp),
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .widthIn(max = 540.dp)
                .heightIn(max = 740.dp)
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
                        Text(
                            text = "Yeni Not Defteri Oluştur",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                        Text(
                            text = "Boş, çizgili, kareli, noktalı veya Cornell defter",
                            fontSize = 12.sp,
                            color = Color(0xFF9E9EA8)
                        )
                    }
                    if (!isCreating) {
                        TextButton(onClick = onDismiss) { Text("Kapat") }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                // Canlı mini sayfa önizlemesi
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    NotebookMiniPreview(
                        template = template,
                        paperTheme = paperTheme,
                        orientation = orientation
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        OutlinedTextField(
                            value = title,
                            onValueChange = { title = it },
                            singleLine = true,
                            enabled = !isCreating,
                            label = { Text("Defter Adı") },
                            suffix = { Text(".pdf") },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            NotebookOrientation.entries.forEach { ori ->
                                FilterChip(
                                    selected = orientation == ori,
                                    enabled = !isCreating,
                                    onClick = { orientation = ori },
                                    label = { Text(ori.label, fontSize = 12.sp) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                Text("Sayfa Şablonu", fontSize = 13.sp, color = Color(0xFFB4B4BE))
                Spacer(modifier = Modifier.height(6.dp))
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf(NotebookTemplate.BLANK, NotebookTemplate.LINED, NotebookTemplate.GRID).forEach { t ->
                            FilterChip(
                                selected = template == t,
                                enabled = !isCreating,
                                onClick = { template = t },
                                label = { Text(t.label, fontSize = 12.sp) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf(NotebookTemplate.DOTTED, NotebookTemplate.CORNELL).forEach { t ->
                            FilterChip(
                                selected = template == t,
                                enabled = !isCreating,
                                onClick = { template = t },
                                label = { Text(t.label, fontSize = 12.sp) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                Text("Kağıt Rengi", fontSize = 13.sp, color = Color(0xFFB4B4BE))
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    NotebookPaperTheme.entries.forEach { theme ->
                        val selected = paperTheme == theme
                        Surface(
                            color = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.2f) else Color(0xFF24262E),
                            border = BorderStroke(
                                width = if (selected) 2.dp else 1.dp,
                                color = if (selected) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.1f)
                            ),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(12.dp))
                                .clickable(enabled = !isCreating) { paperTheme = theme }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(16.dp)
                                        .clip(CircleShape)
                                        .background(Color(theme.bgArgb))
                                        .border(1.dp, Color.White.copy(alpha = 0.4f), CircleShape)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(theme.label, color = Color.White, fontSize = 13.sp)
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                Text("Sayfa Sayısı", fontSize = 13.sp, color = Color(0xFFB4B4BE))
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    listOf(1, 5, 10, 20).forEach { count ->
                        val sel = pageCountInput == count.toString()
                        FilterChip(
                            selected = sel,
                            enabled = !isCreating,
                            onClick = { pageCountInput = count.toString() },
                            label = { Text("$count", fontSize = 13.sp) }
                        )
                    }
                    OutlinedTextField(
                        value = pageCountInput,
                        onValueChange = { raw -> pageCountInput = raw.filter { it.isDigit() }.take(3) },
                        singleLine = true,
                        enabled = !isCreating,
                        placeholder = { Text("1-100") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.weight(1f)
                    )
                }

                if (errorText != null) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(errorText!!, color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
                }

                if (isCreating) {
                    Spacer(modifier = Modifier.height(14.dp))
                    LinearProgressIndicator(
                        progress = { progressRatio },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp))
                    )
                } else {
                    Spacer(modifier = Modifier.height(18.dp))
                    Button(
                        onClick = {
                            val pages = pageCountInput.toIntOrNull()
                            if (pages == null || pages !in 1..100) {
                                errorText = "Sayfa sayısı 1 ile 100 arasında olmalı."
                                return@Button
                            }
                            errorText = null
                            isCreating = true
                            progressRatio = 0f
                            scope.launch {
                                runCatching {
                                    NotebookPdfEngine.createNotebookPdf(
                                        context = context,
                                        title = title,
                                        template = template,
                                        paperTheme = paperTheme,
                                        orientation = orientation,
                                        pageCount = pages
                                    ) { done, total ->
                                        progressRatio = if (total > 0) done.toFloat() / total else 0f
                                    }
                                }.onSuccess { res ->
                                    isCreating = false
                                    val outUri = res.uri
                                    if (outUri != null) {
                                        onOpenCreatedNotebook(outUri, res.title)
                                    } else {
                                        onDismiss()
                                    }
                                }.onFailure { err ->
                                    isCreating = false
                                    errorText = err.localizedMessage ?: "Defter oluşturulamadı."
                                }
                            }
                        },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                    ) {
                        Text("Not Defterini Oluştur ve Aç", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

@Composable
private fun NotebookMiniPreview(
    template: NotebookTemplate,
    paperTheme: NotebookPaperTheme,
    orientation: NotebookOrientation
) {
    val wDp = if (orientation == NotebookOrientation.PORTRAIT) 74.dp else 94.dp
    val hDp = if (orientation == NotebookOrientation.PORTRAIT) 100.dp else 72.dp

    Surface(
        color = Color(paperTheme.bgArgb),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.25f)),
        shape = RoundedCornerShape(8.dp),
        modifier = Modifier.size(wDp, hDp)
    ) {
        ComposeCanvas(modifier = Modifier.fillMaxSize()) {
            val lineColor = Color(paperTheme.lineArgb)
            val accentColor = Color(paperTheme.accentArgb)
            val w = size.width
            val h = size.height

            when (template) {
                NotebookTemplate.BLANK -> Unit
                NotebookTemplate.LINED -> {
                    var y = h * 0.16f
                    while (y < h * 0.92f) {
                        drawLine(lineColor, Offset(w * 0.08f, y), Offset(w * 0.92f, y), 1f)
                        y += h * 0.10f
                    }
                    drawLine(accentColor, Offset(w * 0.22f, h * 0.06f), Offset(w * 0.22f, h * 0.94f), 1.3f)
                }
                NotebookTemplate.GRID -> {
                    val step = minOf(w, h) / 7f
                    var x = step
                    while (x < w) {
                        drawLine(lineColor, Offset(x, 4f), Offset(x, h - 4f), 0.9f)
                        x += step
                    }
                    var y = step
                    while (y < h) {
                        drawLine(lineColor, Offset(4f, y), Offset(w - 4f, y), 0.9f)
                        y += step
                    }
                }
                NotebookTemplate.DOTTED -> {
                    val step = minOf(w, h) / 6f
                    var y = step
                    while (y < h - 4f) {
                        var x = step
                        while (x < w - 4f) {
                            drawCircle(lineColor, radius = 1.4f, center = Offset(x, y))
                            x += step
                        }
                        y += step
                    }
                }
                NotebookTemplate.CORNELL -> {
                    drawLine(accentColor, Offset(4f, h * 0.18f), Offset(w - 4f, h * 0.18f), 1.2f)
                    drawLine(accentColor, Offset(4f, h * 0.80f), Offset(w - 4f, h * 0.80f), 1.2f)
                    drawLine(accentColor, Offset(w * 0.30f, h * 0.18f), Offset(w * 0.30f, h * 0.80f), 1.2f)
                    var y = h * 0.28f
                    while (y < h * 0.78f) {
                        drawLine(lineColor, Offset(w * 0.34f, y), Offset(w - 4f, y), 0.9f)
                        y += h * 0.10f
                    }
                }
            }
        }
    }
}