package com.example.tippdf

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class PhotoPageMode(val label: String) {
    FIT_PHOTO("Fotoğrafa Uydur"),
    A4_PORTRAIT("A4 Dikey")
}

enum class ExportQuality(val label: String, val maxDimPx: Int, val jpegQuality: Int) {
    HIGH("Yüksek", 2000, 92),
    COMPACT("Ekonomik", 1300, 82)
}

enum class ImageExportFormat(val label: String, val ext: String, val mime: String) {
    JPG("JPG", "jpg", "image/jpeg"),
    PNG("PNG", "png", "image/png")
}

enum class ConvertToolTab(val label: String, val description: String) {
    PDF_TO_IMAGES("PDF → Galeri", "Slayt sayfalarını JPG/PNG olarak galeriye aktar"),
    PDF_TO_ZIP("PDF → ZIP", "Seçili sayfaları tek bir görsel arşivi yap"),
    MERGE_PDF("Birleştir", "Birden fazla PDF dosyasını tek PDF yap"),
    SPLIT_PDF("Sayfa Ayır", "Belirli sayfaları seçip yeni PDF oluştur"),
    TEXT_TO_PDF("Metin → PDF", "Notları veya .txt dosyasını A4 PDF yap")
}

data class ToolResult(
    val uri: Uri?,
    val title: String,
    val displayLocation: String,
    val mimeType: String,
    val isPdf: Boolean,
    val summary: String
)

internal fun sanitizeFileName(raw: String, fallback: String): String {
    val cleaned = raw.trim()
        .replace(Regex("[\\\\/:*?\"<>|]"), "_")
        .replace(Regex("\\s+"), " ")
        .trim('.')
    return cleaned.ifBlank { fallback }
}

internal fun defaultTimestampName(prefix: String): String {
    val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())
    return "${prefix}_$stamp"
}

private fun parsePageRange(rawInput: String, pageCount: Int): List<Int>? {
    if (pageCount <= 0) return emptyList()
    val trimmed = rawInput.trim()
    if (trimmed.isEmpty()) return (0 until pageCount).toList()

    val result = LinkedHashSet<Int>()
    val tokens = trimmed.split(",", ";").map { it.trim() }.filter { it.isNotEmpty() }
    if (tokens.isEmpty()) return null

    for (token in tokens) {
        if (token.contains("-")) {
            val parts = token.split("-").map { it.trim() }
            if (parts.size != 2) return null
            val start = parts[0].toIntOrNull() ?: return null
            val end = parts[1].toIntOrNull() ?: return null
            val low = min(start, end)
            val high = max(start, end)
            if (high < 1 || low > pageCount) return null
            for (p in low.coerceIn(1, pageCount)..high.coerceIn(1, pageCount)) {
                result.add(p - 1)
            }
        } else {
            val single = token.toIntOrNull() ?: return null
            if (single !in 1..pageCount) return null
            result.add(single - 1)
        }
    }
    return if (result.isEmpty()) null else result.toList()
}

private fun decodeScaledBitmap(
    context: Context,
    uri: Uri,
    maxDimensionPx: Int
): Bitmap? {
    return runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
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
            var sampleSize = 1
            val maxSide = max(bounds.outWidth, bounds.outHeight)
            while (maxSide / (sampleSize * 2) >= maxDimensionPx) {
                sampleSize *= 2
            }
            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, decodeOpts)
            }
        }
    }.getOrNull()
}

internal fun writeToDownloads(
    context: Context,
    fileNameWithExt: String,
    mimeType: String,
    writer: (OutputStream) -> Unit
): Pair<Uri, String> {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, fileNameWithExt)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/uPDF")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw IllegalStateException("Dosya oluşturulamadı.")
        try {
            resolver.openOutputStream(uri)?.use { out ->
                writer(out)
                out.flush()
            } ?: throw IllegalStateException("Dosya akışı açılamadı.")

            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            return uri to "İndirilenler/uPDF/$fileNameWithExt"
        } catch (e: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            throw e
        }
    } else {
        val dir = File(
            context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS),
            "uPDF"
        ).apply { mkdirs() }
        val file = File(dir, fileNameWithExt)
        FileOutputStream(file).use { out ->
            writer(out)
            out.flush()
        }
        return Uri.fromFile(file) to file.absolutePath
    }
}

private fun saveBitmapToGallery(
    context: Context,
    bitmap: Bitmap,
    subFolder: String,
    fileNameWithExt: String,
    format: ImageExportFormat,
    jpegQuality: Int
) {
    val compressFmt = if (format == ImageExportFormat.PNG) {
        Bitmap.CompressFormat.PNG
    } else {
        Bitmap.CompressFormat.JPEG
    }
    val quality = if (format == ImageExportFormat.PNG) 100 else jpegQuality

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, fileNameWithExt)
            put(MediaStore.MediaColumns.MIME_TYPE, format.mime)
            put(
                MediaStore.MediaColumns.RELATIVE_PATH,
                "${Environment.DIRECTORY_PICTURES}/uPDF/$subFolder"
            )
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IllegalStateException("Galeriye kaydedilemedi.")
        try {
            resolver.openOutputStream(uri)?.use { out ->
                bitmap.compress(compressFmt, quality, out)
                out.flush()
            } ?: throw IllegalStateException("Görsel yazılamadı.")
            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        } catch (e: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            throw e
        }
    } else {
        val dir = File(
            context.getExternalFilesDir(Environment.DIRECTORY_PICTURES),
            "uPDF/$subFolder"
        ).apply { mkdirs() }
        FileOutputStream(File(dir, fileNameWithExt)).use { out ->
            bitmap.compress(compressFmt, quality, out)
            out.flush()
        }
    }
}

private fun shareUri(context: Context, uri: Uri, mimeType: String, title: String) {
    if (uri.scheme != "content") return
    runCatching {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, title)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "Paylaş"))
    }
}

object PdfToolEngine {
    suspend fun createPdfFromImages(
        context: Context,
        imageUris: List<Uri>,
        outputTitle: String,
        pageMode: PhotoPageMode,
        quality: ExportQuality,
        onProgress: (done: Int, total: Int, status: String) -> Unit
    ): ToolResult = withContext(Dispatchers.IO) {
        require(imageUris.isNotEmpty()) { "En az bir fotoğraf seçmelisin." }

        val safeTitle = sanitizeFileName(outputTitle, defaultTimestampName("uPDF_Foto"))
        val fileName = "$safeTitle.pdf"
        val document = PdfDocument()
        val drawPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

        try {
            var writtenPages = 0
            imageUris.forEachIndexed { index, uri ->
                onProgress(index, imageUris.size, "Fotoğraf ${index + 1} / ${imageUris.size} işleniyor...")
                val bmp = decodeScaledBitmap(context, uri, quality.maxDimPx) ?: return@forEachIndexed
                try {
                    val pageNumber = writtenPages + 1
                    val pageWidth: Int
                    val pageHeight: Int
                    val destRect: RectF

                    if (pageMode == PhotoPageMode.A4_PORTRAIT) {
                        pageWidth = 595
                        pageHeight = 842
                        val margin = 24f
                        val availW = pageWidth - margin * 2f
                        val availH = pageHeight - margin * 2f
                        val scale = min(availW / bmp.width.toFloat(), availH / bmp.height.toFloat())
                        val drawW = bmp.width * scale
                        val drawH = bmp.height * scale
                        val left = (pageWidth - drawW) / 2f
                        val top = (pageHeight - drawH) / 2f
                        destRect = RectF(left, top, left + drawW, top + drawH)
                    } else {
                        pageWidth = 595
                        pageHeight = (595f * bmp.height.toFloat() / bmp.width.toFloat())
                            .roundToInt()
                            .coerceIn(200, 1400)
                        destRect = RectF(0f, 0f, pageWidth.toFloat(), pageHeight.toFloat())
                    }

                    val pageInfo = PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNumber).create()
                    val page = document.startPage(pageInfo)
                    page.canvas.drawColor(AndroidColor.WHITE)
                    page.canvas.drawBitmap(bmp, null, destRect, drawPaint)
                    document.finishPage(page)
                    writtenPages++
                } finally {
                    bmp.recycle()
                }
            }

            if (writtenPages == 0) {
                throw IllegalStateException("Seçilen fotoğraflar okunamadı.")
            }

            onProgress(imageUris.size, imageUris.size, "PDF kaydediliyor...")
            val (uri, pathLabel) = writeToDownloads(context, fileName, "application/pdf") { out ->
                document.writeTo(out)
            }

            ToolResult(
                uri = uri,
                title = safeTitle,
                displayLocation = pathLabel,
                mimeType = "application/pdf",
                isPdf = true,
                summary = "$writtenPages fotoğraf tek PDF haline getirildi."
            )
        } finally {
            document.close()
        }
    }

    suspend fun exportPdfToGalleryImages(
        context: Context,
        pdfUri: Uri,
        pdfTitle: String,
        pageRangeText: String,
        format: ImageExportFormat,
        quality: ExportQuality,
        onProgress: (done: Int, total: Int, status: String) -> Unit
    ): ToolResult = withContext(Dispatchers.IO) {
        val safeFolder = sanitizeFileName(pdfTitle, defaultTimestampName("uPDF_Sayfalar"))
        val pfd = context.contentResolver.openFileDescriptor(pdfUri, "r")
            ?: throw IllegalStateException("PDF açılamadı.")

        pfd.use { descriptor ->
            PdfRenderer(descriptor).use { renderer ->
                val pageIndices = parsePageRange(pageRangeText, renderer.pageCount)
                    ?: throw IllegalArgumentException("Geçersiz sayfa aralığı. Örnek: 1-5, 8, 12")

                pageIndices.forEachIndexed { idx, pageIndex ->
                    onProgress(
                        idx,
                        pageIndices.size,
                        "Sayfa ${pageIndex + 1} görsele çevriliyor (${idx + 1}/${pageIndices.size})..."
                    )
                    renderer.openPage(pageIndex).use { page ->
                        val aspect = page.height.toFloat() / page.width.toFloat()
                        var w = quality.maxDimPx
                        var h = (w * aspect).roundToInt().coerceAtLeast(1)
                        if (h > quality.maxDimPx + 500) {
                            h = quality.maxDimPx + 500
                            w = (h / aspect).roundToInt().coerceAtLeast(1)
                        }
                        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                        try {
                            bmp.eraseColor(AndroidColor.WHITE)
                            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            val pageFileName = "sayfa_${String.format(Locale.US, "%03d", pageIndex + 1)}.${format.ext}"
                            saveBitmapToGallery(
                                context = context,
                                bitmap = bmp,
                                subFolder = safeFolder,
                                fileNameWithExt = pageFileName,
                                format = format,
                                jpegQuality = quality.jpegQuality
                            )
                        } finally {
                            bmp.recycle()
                        }
                    }
                }

                onProgress(pageIndices.size, pageIndices.size, "Tamamlandı")
                ToolResult(
                    uri = null,
                    title = safeFolder,
                    displayLocation = "Galeri / Resimler / uPDF / $safeFolder",
                    mimeType = format.mime,
                    isPdf = false,
                    summary = "${pageIndices.size} sayfa ${format.label} olarak galeriye kaydedildi."
                )
            }
        }
    }

    suspend fun exportPdfToZip(
        context: Context,
        pdfUri: Uri,
        pdfTitle: String,
        pageRangeText: String,
        format: ImageExportFormat,
        quality: ExportQuality,
        onProgress: (done: Int, total: Int, status: String) -> Unit
    ): ToolResult = withContext(Dispatchers.IO) {
        val safeTitle = sanitizeFileName("${pdfTitle}_sayfalar", defaultTimestampName("uPDF_Arsiv"))
        val zipFileName = "$safeTitle.zip"
        val pfd = context.contentResolver.openFileDescriptor(pdfUri, "r")
            ?: throw IllegalStateException("PDF açılamadı.")

        pfd.use { descriptor ->
            PdfRenderer(descriptor).use { renderer ->
                val pageIndices = parsePageRange(pageRangeText, renderer.pageCount)
                    ?: throw IllegalArgumentException("Geçersiz sayfa aralığı. Örnek: 1-5, 8, 12")

                val compressFmt = if (format == ImageExportFormat.PNG) {
                    Bitmap.CompressFormat.PNG
                } else {
                    Bitmap.CompressFormat.JPEG
                }
                val jpegQ = if (format == ImageExportFormat.PNG) 100 else quality.jpegQuality

                val (zipUri, pathLabel) = writeToDownloads(context, zipFileName, "application/zip") { out ->
                    ZipOutputStream(out).use { zos ->
                        pageIndices.forEachIndexed { idx, pageIndex ->
                            onProgress(
                                idx,
                                pageIndices.size,
                                "Sayfa ${pageIndex + 1} arşive ekleniyor (${idx + 1}/${pageIndices.size})..."
                            )
                            renderer.openPage(pageIndex).use { page ->
                                val aspect = page.height.toFloat() / page.width.toFloat()
                                var w = quality.maxDimPx
                                var h = (w * aspect).roundToInt().coerceAtLeast(1)
                                if (h > quality.maxDimPx + 500) {
                                    h = quality.maxDimPx + 500
                                    w = (h / aspect).roundToInt().coerceAtLeast(1)
                                }
                                val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                                try {
                                    bmp.eraseColor(AndroidColor.WHITE)
                                    page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                    val entryName = "sayfa_${String.format(Locale.US, "%03d", pageIndex + 1)}.${format.ext}"
                                    val bytes = ByteArrayOutputStream().use { baos ->
                                        bmp.compress(compressFmt, jpegQ, baos)
                                        baos.toByteArray()
                                    }
                                    zos.putNextEntry(ZipEntry(entryName))
                                    zos.write(bytes)
                                    zos.closeEntry()
                                } finally {
                                    bmp.recycle()
                                }
                            }
                        }
                    }
                }

                onProgress(pageIndices.size, pageIndices.size, "Tamamlandı")
                ToolResult(
                    uri = zipUri,
                    title = safeTitle,
                    displayLocation = pathLabel,
                    mimeType = "application/zip",
                    isPdf = false,
                    summary = "${pageIndices.size} sayfa ${format.label} olarak ZIP dosyasında toplandı."
                )
            }
        }
    }

    suspend fun extractPagesToNewPdf(
        context: Context,
        pdfUri: Uri,
        outputTitle: String,
        pageRangeText: String,
        quality: ExportQuality,
        onProgress: (done: Int, total: Int, status: String) -> Unit
    ): ToolResult = withContext(Dispatchers.IO) {
        val safeTitle = sanitizeFileName(outputTitle, defaultTimestampName("uPDF_Ayiklanan"))
        val fileName = "$safeTitle.pdf"
        val pfd = context.contentResolver.openFileDescriptor(pdfUri, "r")
            ?: throw IllegalStateException("PDF açılamadı.")

        val document = PdfDocument()
        val drawPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

        try {
            var written = 0
            pfd.use { descriptor ->
                PdfRenderer(descriptor).use { renderer ->
                    val pageIndices = parsePageRange(pageRangeText, renderer.pageCount)
                        ?: throw IllegalArgumentException("Geçersiz sayfa aralığı. Örnek: 1-5, 8, 12")

                    pageIndices.forEachIndexed { idx, pageIndex ->
                        onProgress(
                            idx,
                            pageIndices.size,
                            "Sayfa ${pageIndex + 1} kopyalanıyor (${idx + 1}/${pageIndices.size})..."
                        )
                        renderer.openPage(pageIndex).use { srcPage ->
                            val ptW = srcPage.width.coerceAtLeast(1)
                            val ptH = srcPage.height.coerceAtLeast(1)
                            val scale = (quality.maxDimPx.toFloat() / max(ptW, ptH).toFloat()).coerceIn(1f, 3f)
                            val bmpW = (ptW * scale).roundToInt().coerceAtLeast(1)
                            val bmpH = (ptH * scale).roundToInt().coerceAtLeast(1)

                            val bmp = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
                            try {
                                bmp.eraseColor(AndroidColor.WHITE)
                                srcPage.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                val pageInfo = PdfDocument.PageInfo.Builder(ptW, ptH, written + 1).create()
                                val outPage = document.startPage(pageInfo)
                                outPage.canvas.drawColor(AndroidColor.WHITE)
                                outPage.canvas.drawBitmap(
                                    bmp,
                                    null,
                                    RectF(0f, 0f, ptW.toFloat(), ptH.toFloat()),
                                    drawPaint
                                )
                                document.finishPage(outPage)
                                written++
                            } finally {
                                bmp.recycle()
                            }
                        }
                    }
                }
            }

            onProgress(written, written, "Yeni PDF kaydediliyor...")
            val (outUri, pathLabel) = writeToDownloads(context, fileName, "application/pdf") { out ->
                document.writeTo(out)
            }
            ToolResult(
                uri = outUri,
                title = safeTitle,
                displayLocation = pathLabel,
                mimeType = "application/pdf",
                isPdf = true,
                summary = "$written sayfa ayrı bir PDF olarak kaydedildi."
            )
        } finally {
            document.close()
        }
    }

    suspend fun mergePdfs(
        context: Context,
        pdfUris: List<Uri>,
        outputTitle: String,
        quality: ExportQuality,
        onProgress: (done: Int, total: Int, status: String) -> Unit
    ): ToolResult = withContext(Dispatchers.IO) {
        require(pdfUris.size >= 2) { "Birleştirmek için en az 2 PDF seçmelisin." }

        val safeTitle = sanitizeFileName(outputTitle, defaultTimestampName("uPDF_Birlesik"))
        val fileName = "$safeTitle.pdf"

        var totalPages = 0
        pdfUris.forEach { uri ->
            context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                PdfRenderer(pfd).use { r -> totalPages += r.pageCount }
            }
        }
        if (totalPages == 0) throw IllegalStateException("Seçilen PDF dosyaları okunamadı.")

        val document = PdfDocument()
        val drawPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

        try {
            var written = 0
            pdfUris.forEachIndexed { fileIdx, uri ->
                val pfd = context.contentResolver.openFileDescriptor(uri, "r") ?: return@forEachIndexed
                pfd.use { descriptor ->
                    PdfRenderer(descriptor).use { renderer ->
                        for (pageIdx in 0 until renderer.pageCount) {
                            onProgress(
                                written,
                                totalPages,
                                "Belge ${fileIdx + 1}/${pdfUris.size} • Sayfa ${written + 1}/$totalPages..."
                            )
                            renderer.openPage(pageIdx).use { srcPage ->
                                val ptW = srcPage.width.coerceAtLeast(1)
                                val ptH = srcPage.height.coerceAtLeast(1)
                                val scale = (quality.maxDimPx.toFloat() / max(ptW, ptH).toFloat()).coerceIn(1f, 2.5f)
                                val bmpW = (ptW * scale).roundToInt().coerceAtLeast(1)
                                val bmpH = (ptH * scale).roundToInt().coerceAtLeast(1)

                                val bmp = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
                                try {
                                    bmp.eraseColor(AndroidColor.WHITE)
                                    srcPage.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                    val pageInfo = PdfDocument.PageInfo.Builder(ptW, ptH, written + 1).create()
                                    val outPage = document.startPage(pageInfo)
                                    outPage.canvas.drawColor(AndroidColor.WHITE)
                                    outPage.canvas.drawBitmap(
                                        bmp,
                                        null,
                                        RectF(0f, 0f, ptW.toFloat(), ptH.toFloat()),
                                        drawPaint
                                    )
                                    document.finishPage(outPage)
                                    written++
                                } finally {
                                    bmp.recycle()
                                }
                            }
                        }
                    }
                }
            }

            onProgress(totalPages, totalPages, "Birleştirilmiş PDF kaydediliyor...")
            val (outUri, pathLabel) = writeToDownloads(context, fileName, "application/pdf") { out ->
                document.writeTo(out)
            }
            ToolResult(
                uri = outUri,
                title = safeTitle,
                displayLocation = pathLabel,
                mimeType = "application/pdf",
                isPdf = true,
                summary = "${pdfUris.size} belge ($written sayfa) tek PDF'te birleştirildi."
            )
        } finally {
            document.close()
        }
    }

    suspend fun createPdfFromText(
        context: Context,
        titleText: String,
        bodyText: String,
        outputTitle: String,
        onProgress: (done: Int, total: Int, status: String) -> Unit
    ): ToolResult = withContext(Dispatchers.IO) {
        val fullText = bodyText.trim()
        require(fullText.isNotEmpty()) { "Dönüştürülecek metin boş olamaz." }

        val safeTitle = sanitizeFileName(outputTitle, defaultTimestampName("uPDF_Not"))
        val fileName = "$safeTitle.pdf"

        val pageWidth = 595
        val pageHeight = 842
        val marginX = 46
        val marginTop = 52
        val marginBottom = 56
        val contentWidth = pageWidth - marginX * 2
        val contentBottom = pageHeight - marginBottom

        val bodyPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = AndroidColor.rgb(24, 24, 28)
            textSize = 11.5f
        }
        val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = AndroidColor.rgb(15, 23, 42)
            textSize = 17f
            isFakeBoldText = true
        }
        val footerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = AndroidColor.rgb(120, 120, 130)
            textSize = 9.5f
            textAlign = Paint.Align.CENTER
        }

        val layout = StaticLayout.Builder
            .obtain(fullText, 0, fullText.length, bodyPaint, contentWidth)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(4f, 1.22f)
            .setIncludePad(false)
            .build()

        val document = PdfDocument()
        try {
            val totalLines = layout.lineCount
            var currentLine = 0
            var pageNum = 1

            while (currentLine < totalLines) {
                onProgress(currentLine, totalLines, "Sayfa $pageNum oluşturuluyor...")
                val pageInfo = PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNum).create()
                val page = document.startPage(pageInfo)
                val canvas: Canvas = page.canvas
                canvas.drawColor(AndroidColor.WHITE)

                var cursorY = marginTop.toFloat()

                if (pageNum == 1 && titleText.isNotBlank()) {
                    val titleLayout = StaticLayout.Builder
                        .obtain(titleText.trim(), 0, titleText.trim().length, titlePaint, contentWidth)
                        .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                        .setIncludePad(false)
                        .build()
                    canvas.save()
                    canvas.translate(marginX.toFloat(), cursorY)
                    titleLayout.draw(canvas)
                    canvas.restore()
                    cursorY += titleLayout.height + 16f
                }

                val availableHeight = (contentBottom - cursorY).coerceAtLeast(40f)
                val firstLineTop = layout.getLineTop(currentLine)
                var endLine = currentLine
                while (endLine < totalLines) {
                    val lineBottomRel = layout.getLineBottom(endLine) - firstLineTop
                    if (lineBottomRel > availableHeight && endLine > currentLine) break
                    endLine++
                }

                val sliceHeight = (layout.getLineBottom(endLine - 1) - firstLineTop).toFloat()
                canvas.save()
                canvas.translate(marginX.toFloat(), cursorY)
                canvas.clipRect(0f, 0f, contentWidth.toFloat(), sliceHeight + 2f)
                canvas.translate(0f, -firstLineTop.toFloat())
                layout.draw(canvas)
                canvas.restore()

                canvas.drawText(
                    "Sayfa $pageNum",
                    pageWidth / 2f,
                    (pageHeight - 24).toFloat(),
                    footerPaint
                )

                document.finishPage(page)
                currentLine = endLine
                pageNum++
            }

            onProgress(totalLines, totalLines, "PDF kaydediliyor...")
            val (outUri, pathLabel) = writeToDownloads(context, fileName, "application/pdf") { out ->
                document.writeTo(out)
            }
            ToolResult(
                uri = outUri,
                title = safeTitle,
                displayLocation = pathLabel,
                mimeType = "application/pdf",
                isPdf = true,
                summary = "${pageNum - 1} sayfalık A4 PDF oluşturuldu."
            )
        } finally {
            document.close()
        }
    }
}

@Composable
fun PhotoToPdfDialog(
    initialUris: List<Uri>,
    onDismiss: () -> Unit,
    onOpenGeneratedPdf: (Uri, String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var photoUris by remember(initialUris) { mutableStateOf(initialUris) }
    var fileName by remember { mutableStateOf(defaultTimestampName("uPDF_Foto")) }
    var pageMode by remember { mutableStateOf(PhotoPageMode.FIT_PHOTO) }
    var quality by remember { mutableStateOf(ExportQuality.HIGH) }

    var isProcessing by remember { mutableStateOf(false) }
    var progressRatio by remember { mutableFloatStateOf(0f) }
    var statusText by remember { mutableStateOf("") }
    var errorText by remember { mutableStateOf<String?>(null) }
    var result by remember { mutableStateOf<ToolResult?>(null) }

    val addMoreLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetMultipleContents()
    ) { extra ->
        if (extra.isNotEmpty()) {
            photoUris = (photoUris + extra).distinct()
        }
    }

    Dialog(
        onDismissRequest = { if (!isProcessing) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            color = Color(0xFF1A1B20),
            shape = RoundedCornerShape(22.dp),
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .widthIn(max = 560.dp)
                .heightIn(max = 720.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = "Fotoğraflardan PDF Oluştur",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                        Text(
                            text = "${photoUris.size} fotoğraf seçildi",
                            fontSize = 12.sp,
                            color = Color(0xFF9E9EA8)
                        )
                    }
                    if (!isProcessing) {
                        TextButton(onClick = onDismiss) { Text("Kapat") }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                val finished = result
                if (finished != null) {
                    ToolResultBox(
                        result = finished,
                        onOpenPdf = {
                            finished.uri?.let { onOpenGeneratedPdf(it, finished.title) }
                        },
                        onShare = {
                            finished.uri?.let { shareUri(context, it, finished.mimeType, finished.title) }
                        },
                        onClose = onDismiss
                    )
                } else {
                    OutlinedTextField(
                        value = fileName,
                        onValueChange = { fileName = it },
                        singleLine = true,
                        enabled = !isProcessing,
                        label = { Text("PDF Dosya Adı") },
                        suffix = { Text(".pdf") },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    Text("Sayfa Düzeni", fontSize = 13.sp, color = Color(0xFFB4B4BE))
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        PhotoPageMode.entries.forEach { mode ->
                            FilterChip(
                                selected = pageMode == mode,
                                enabled = !isProcessing,
                                onClick = { pageMode = mode },
                                label = { Text(mode.label, fontSize = 13.sp) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    Text("Görüntü Kalitesi", fontSize = 13.sp, color = Color(0xFFB4B4BE))
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ExportQuality.entries.forEach { q ->
                            FilterChip(
                                selected = quality == q,
                                enabled = !isProcessing,
                                onClick = { quality = q },
                                label = { Text(q.label, fontSize = 13.sp) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Sayfa Sırası",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White
                        )
                        TextButton(
                            enabled = !isProcessing,
                            onClick = { addMoreLauncher.launch("image/*") }
                        ) {
                            Text("+ Foto Ekle")
                        }
                    }

                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                            .heightIn(min = 120.dp, max = 250.dp)
                    ) {
                        itemsIndexed(photoUris, key = { idx, uri -> "${uri}_$idx" }) { index, uri ->
                            PhotoOrderRow(
                                uri = uri,
                                index = index,
                                total = photoUris.size,
                                enabled = !isProcessing,
                                onMoveUp = {
                                    if (index > 0) {
                                        val mutable = photoUris.toMutableList()
                                        val item = mutable.removeAt(index)
                                        mutable.add(index - 1, item)
                                        photoUris = mutable
                                    }
                                },
                                onMoveDown = {
                                    if (index < photoUris.lastIndex) {
                                        val mutable = photoUris.toMutableList()
                                        val item = mutable.removeAt(index)
                                        mutable.add(index + 1, item)
                                        photoUris = mutable
                                    }
                                },
                                onRemove = {
                                    photoUris = photoUris.toMutableList().apply { removeAt(index) }
                                }
                            )
                        }
                    }

                    if (errorText != null) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = errorText!!,
                            color = MaterialTheme.colorScheme.error,
                            fontSize = 13.sp
                        )
                    }

                    if (isProcessing) {
                        Spacer(modifier = Modifier.height(14.dp))
                        LinearProgressIndicator(
                            progress = { progressRatio },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(3.dp))
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(statusText, fontSize = 12.sp, color = Color(0xFFB4B4BE))
                    } else {
                        Spacer(modifier = Modifier.height(16.dp))
                        Button(
                            onClick = {
                                if (photoUris.isEmpty()) {
                                    errorText = "En az bir fotoğraf eklemelisin."
                                    return@Button
                                }
                                errorText = null
                                isProcessing = true
                                progressRatio = 0f
                                scope.launch {
                                    runCatching {
                                        PdfToolEngine.createPdfFromImages(
                                            context = context,
                                            imageUris = photoUris,
                                            outputTitle = fileName,
                                            pageMode = pageMode,
                                            quality = quality
                                        ) { done, total, status ->
                                            progressRatio = if (total > 0) done.toFloat() / total else 0f
                                            statusText = status
                                        }
                                    }.onSuccess { res ->
                                        isProcessing = false
                                        result = res
                                    }.onFailure { err ->
                                        isProcessing = false
                                        errorText = err.localizedMessage ?: "PDF oluşturulurken hata oluştu."
                                    }
                                }
                            },
                            enabled = photoUris.isNotEmpty(),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                        ) {
                            Text("PDF Oluştur (${photoUris.size} sayfa)", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PhotoOrderRow(
    uri: Uri,
    index: Int,
    total: Int,
    enabled: Boolean,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onRemove: () -> Unit
) {
    val context = LocalContext.current
    var thumb by remember(uri) { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(uri) {
        thumb = withContext(Dispatchers.IO) {
            decodeScaledBitmap(context, uri, 180)
        }
    }

    Surface(
        color = Color(0xFF24262E),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(0xFF323540)),
                contentAlignment = Alignment.Center
            ) {
                val bmp = thumb
                if (bmp != null) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Text("${index + 1}", color = Color.White, fontSize = 12.sp)
                }
            }
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Sayfa ${index + 1}",
                    color = Color.White,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.sp
                )
                Text(
                    text = resolveDisplayName(context, uri),
                    color = Color(0xFF9E9EA8),
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            TextButton(
                onClick = onMoveUp,
                enabled = enabled && index > 0,
                contentPadding = PaddingValues(horizontal = 6.dp),
                modifier = Modifier.widthIn(min = 34.dp)
            ) {
                Text("↑", fontSize = 16.sp)
            }
            TextButton(
                onClick = onMoveDown,
                enabled = enabled && index < total - 1,
                contentPadding = PaddingValues(horizontal = 6.dp),
                modifier = Modifier.widthIn(min = 34.dp)
            ) {
                Text("↓", fontSize = 16.sp)
            }
            TextButton(
                onClick = onRemove,
                enabled = enabled,
                contentPadding = PaddingValues(horizontal = 6.dp),
                modifier = Modifier.widthIn(min = 34.dp)
            ) {
                Text("✕", color = Color(0xFFCF7B7B), fontSize = 14.sp)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PdfConverterSheet(
    recentPdfs: List<RecentPdf>,
    onOpenNotePackageImport: (() -> Unit)? = null,
    onDismiss: () -> Unit,
    onOpenGeneratedPdf: (Uri, String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var selectedTab by remember { mutableStateOf(ConvertToolTab.PDF_TO_IMAGES) }

    var selectedPdfUri by remember { mutableStateOf<Uri?>(recentPdfs.firstOrNull()?.uriString?.let(Uri::parse)) }
    var selectedPdfTitle by remember { mutableStateOf(recentPdfs.firstOrNull()?.title ?: "") }
    var pageRangeText by remember { mutableStateOf("") }
    var imageFormat by remember { mutableStateOf(ImageExportFormat.JPG) }
    var quality by remember { mutableStateOf(ExportQuality.HIGH) }
    var outputName by remember { mutableStateOf(defaultTimestampName("uPDF_Yeni")) }

    var mergeUris by remember { mutableStateOf<List<Uri>>(emptyList()) }

    var textDocTitle by remember { mutableStateOf("") }
    var textBody by remember { mutableStateOf("") }

    var isProcessing by remember { mutableStateOf(false) }
    var progressRatio by remember { mutableFloatStateOf(0f) }
    var statusText by remember { mutableStateOf("") }
    var errorText by remember { mutableStateOf<String?>(null) }
    var result by remember { mutableStateOf<ToolResult?>(null) }

    val singlePdfPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            selectedPdfUri = uri
            selectedPdfTitle = resolveDisplayName(context, uri)
            errorText = null
        }
    }

    val multiPdfPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            mergeUris = (mergeUris + uris).distinct()
            errorText = null
        }
    }

    val txtFilePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val loaded = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openInputStream(uri)
                            ?.bufferedReader(Charsets.UTF_8)
                            ?.use { it.readText() }
                    }.getOrNull()
                }
                if (loaded != null) {
                    textBody = loaded
                    val name = resolveDisplayName(context, uri).removeSuffix(".txt").removeSuffix(".TXT")
                    if (textDocTitle.isBlank()) textDocTitle = name
                    outputName = name
                    errorText = null
                } else {
                    errorText = "Metin dosyası okunamadı."
                }
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = { if (!isProcessing) onDismiss() },
        sheetState = sheetState,
        containerColor = Color(0xFF1A1B20),
        contentColor = Color.White
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 30.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "PDF Dönüştürücü",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                    Text(
                        text = selectedTab.description,
                        fontSize = 12.sp,
                        color = Color(0xFF9E9EA8)
                    )
                }
                if (!isProcessing) {
                    TextButton(onClick = onDismiss) { Text("Kapat") }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            if (onOpenNotePackageImport != null) {
                Surface(
                    color = Color(0xFF212634),
                    border = BorderStroke(1.dp, Color(0xFF40C4FF).copy(alpha = 0.40f)),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .clickable(enabled = !isProcessing, onClick = onOpenNotePackageImport)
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
                                text = "📦 Not Paketi Aç / İçe Aktar",
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp
                            )
                            Text(
                                text = ".updfpkg.zip yedek paketini PDF ve tüm notlarıyla geri yükle",
                                color = Color(0xFFA8B0C0),
                                fontSize = 12.sp
                            )
                        }
                        Surface(
                            color = Color(0xFF0288D1),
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
                Spacer(modifier = Modifier.height(12.dp))
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ConvertToolTab.entries.forEach { tab ->
                    FilterChip(
                        selected = selectedTab == tab,
                        enabled = !isProcessing,
                        onClick = {
                            if (selectedTab != tab) {
                                selectedTab = tab
                                errorText = null
                                result = null
                            }
                        },
                        label = { Text(tab.label, fontSize = 13.sp) }
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            val finished = result
            if (finished != null) {
                ToolResultBox(
                    result = finished,
                    onOpenPdf = {
                        finished.uri?.let { onOpenGeneratedPdf(it, finished.title) }
                    },
                    onShare = {
                        finished.uri?.let { shareUri(context, it, finished.mimeType, finished.title) }
                    },
                    onClose = {
                        result = null
                    }
                )
            } else {
                when (selectedTab) {
                    ConvertToolTab.PDF_TO_IMAGES,
                    ConvertToolTab.PDF_TO_ZIP,
                    ConvertToolTab.SPLIT_PDF -> {
                        SourcePdfPickerBlock(
                            selectedTitle = selectedPdfTitle,
                            recentPdfs = recentPdfs,
                            enabled = !isProcessing,
                            onPickFromDevice = { singlePdfPicker.launch(arrayOf("application/pdf")) },
                            onSelectRecent = { item ->
                                selectedPdfUri = Uri.parse(item.uriString)
                                selectedPdfTitle = item.title
                                errorText = null
                            }
                        )

                        Spacer(modifier = Modifier.height(12.dp))

                        OutlinedTextField(
                            value = pageRangeText,
                            onValueChange = { pageRangeText = it },
                            singleLine = true,
                            enabled = !isProcessing,
                            label = { Text("Sayfa Aralığı (Boş = Tüm sayfalar)") },
                            placeholder = { Text("Örn: 1-5, 8, 12-15") },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        )

                        if (selectedTab == ConvertToolTab.SPLIT_PDF) {
                            Spacer(modifier = Modifier.height(10.dp))
                            OutlinedTextField(
                                value = outputName,
                                onValueChange = { outputName = it },
                                singleLine = true,
                                enabled = !isProcessing,
                                label = { Text("Yeni PDF Dosya Adı") },
                                suffix = { Text(".pdf") },
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            )
                        } else {
                            Spacer(modifier = Modifier.height(12.dp))
                            Text("Görsel Formatı", fontSize = 13.sp, color = Color(0xFFB4B4BE))
                            Spacer(modifier = Modifier.height(6.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                ImageExportFormat.entries.forEach { fmt ->
                                    FilterChip(
                                        selected = imageFormat == fmt,
                                        enabled = !isProcessing,
                                        onClick = { imageFormat = fmt },
                                        label = { Text(fmt.label, fontSize = 13.sp) },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))
                        Text("Çözünürlük / Kalite", fontSize = 13.sp, color = Color(0xFFB4B4BE))
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            ExportQuality.entries.forEach { q ->
                                FilterChip(
                                    selected = quality == q,
                                    enabled = !isProcessing,
                                    onClick = { quality = q },
                                    label = { Text(q.label, fontSize = 13.sp) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }

                    ConvertToolTab.MERGE_PDF -> {
                        OutlinedTextField(
                            value = outputName,
                            onValueChange = { outputName = it },
                            singleLine = true,
                            enabled = !isProcessing,
                            label = { Text("Birleştirilecek PDF Adı") },
                            suffix = { Text(".pdf") },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        )

                        Spacer(modifier = Modifier.height(12.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Birleştirilecek Belgeler (${mergeUris.size})",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White
                            )
                            FilledTonalButton(
                                enabled = !isProcessing,
                                onClick = { multiPdfPicker.launch(arrayOf("application/pdf")) }
                            ) {
                                Text("+ PDF Ekle")
                            }
                        }

                        if (recentPdfs.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = "Son açılanlardan hızlı ekle:",
                                fontSize = 11.sp,
                                color = Color(0xFF9E9EA8)
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                recentPdfs.take(6).forEach { item ->
                                    val u = Uri.parse(item.uriString)
                                    AssistChip(
                                        enabled = !isProcessing && u !in mergeUris,
                                        onClick = { mergeUris = mergeUris + u },
                                        label = {
                                            Text(
                                                text = "+ ${item.title}",
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.widthIn(max = 150.dp)
                                            )
                                        }
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        if (mergeUris.isEmpty()) {
                            Surface(
                                color = Color(0xFF23252D),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = "Birleştirmek için en az 2 PDF ekle.",
                                    color = Color(0xFF9E9EA8),
                                    fontSize = 13.sp,
                                    modifier = Modifier.padding(16.dp)
                                )
                            }
                        } else {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                mergeUris.forEachIndexed { index, uri ->
                                    Surface(
                                        color = Color(0xFF24262E),
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 10.dp, vertical = 6.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = "${index + 1}.",
                                                color = MaterialTheme.colorScheme.primary,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(end = 8.dp)
                                            )
                                            Text(
                                                text = resolveDisplayName(context, uri),
                                                color = Color.White,
                                                fontSize = 13.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f)
                                            )
                                            TextButton(
                                                enabled = !isProcessing && index > 0,
                                                onClick = {
                                                    val list = mergeUris.toMutableList()
                                                    val it = list.removeAt(index)
                                                    list.add(index - 1, it)
                                                    mergeUris = list
                                                },
                                                contentPadding = PaddingValues(horizontal = 4.dp),
                                                modifier = Modifier.widthIn(min = 30.dp)
                                            ) { Text("↑") }
                                            TextButton(
                                                enabled = !isProcessing && index < mergeUris.lastIndex,
                                                onClick = {
                                                    val list = mergeUris.toMutableList()
                                                    val it = list.removeAt(index)
                                                    list.add(index + 1, it)
                                                    mergeUris = list
                                                },
                                                contentPadding = PaddingValues(horizontal = 4.dp),
                                                modifier = Modifier.widthIn(min = 30.dp)
                                            ) { Text("↓") }
                                            TextButton(
                                                enabled = !isProcessing,
                                                onClick = {
                                                    mergeUris = mergeUris.toMutableList().apply { removeAt(index) }
                                                },
                                                contentPadding = PaddingValues(horizontal = 4.dp),
                                                modifier = Modifier.widthIn(min = 30.dp)
                                            ) { Text("✕", color = Color(0xFFCF7B7B)) }
                                        }
                                    }
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))
                        Text("Çözünürlük / Kalite", fontSize = 13.sp, color = Color(0xFFB4B4BE))
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            ExportQuality.entries.forEach { q ->
                                FilterChip(
                                    selected = quality == q,
                                    enabled = !isProcessing,
                                    onClick = { quality = q },
                                    label = { Text(q.label, fontSize = 13.sp) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }

                    ConvertToolTab.TEXT_TO_PDF -> {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Ders Notu veya .txt Dosyası",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White
                            )
                            FilledTonalButton(
                                enabled = !isProcessing,
                                onClick = { txtFilePicker.launch(arrayOf("text/plain")) }
                            ) {
                                Text(".txt Yükle")
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        OutlinedTextField(
                            value = textDocTitle,
                            onValueChange = { textDocTitle = it },
                            singleLine = true,
                            enabled = !isProcessing,
                            label = { Text("Belge Başlığı (İsteğe bağlı)") },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        )

                        Spacer(modifier = Modifier.height(10.dp))

                        OutlinedTextField(
                            value = outputName,
                            onValueChange = { outputName = it },
                            singleLine = true,
                            enabled = !isProcessing,
                            label = { Text("PDF Dosya Adı") },
                            suffix = { Text(".pdf") },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        )

                        Spacer(modifier = Modifier.height(10.dp))

                        OutlinedTextField(
                            value = textBody,
                            onValueChange = { textBody = it },
                            enabled = !isProcessing,
                            label = { Text("Metin İçeriği") },
                            placeholder = { Text("Ders notlarını buraya yapıştır veya yukarıdan .txt dosyası seç...") },
                            minLines = 5,
                            maxLines = 9,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }

                if (errorText != null) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = errorText!!,
                        color = MaterialTheme.colorScheme.error,
                        fontSize = 13.sp
                    )
                }

                if (isProcessing) {
                    Spacer(modifier = Modifier.height(16.dp))
                    LinearProgressIndicator(
                        progress = { progressRatio },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp))
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(statusText, fontSize = 12.sp, color = Color(0xFFB4B4BE))
                } else {
                    Spacer(modifier = Modifier.height(18.dp))
                    val actionLabel = when (selectedTab) {
                        ConvertToolTab.PDF_TO_IMAGES -> "Galeriye Görsel Olarak Kaydet"
                        ConvertToolTab.PDF_TO_ZIP -> "ZIP Görsel Arşivi Oluştur"
                        ConvertToolTab.MERGE_PDF -> "PDF'leri Birleştir (${mergeUris.size})"
                        ConvertToolTab.SPLIT_PDF -> "Seçili Sayfalardan PDF Oluştur"
                        ConvertToolTab.TEXT_TO_PDF -> "Metni A4 PDF'e Dönüştür"
                    }
                    Button(
                        onClick = {
                            errorText = null
                            isProcessing = true
                            progressRatio = 0f
                            scope.launch {
                                runCatching {
                                    when (selectedTab) {
                                        ConvertToolTab.PDF_TO_IMAGES -> {
                                            val uri = selectedPdfUri
                                                ?: throw IllegalStateException("Önce bir PDF dosyası seç.")
                                            PdfToolEngine.exportPdfToGalleryImages(
                                                context = context,
                                                pdfUri = uri,
                                                pdfTitle = selectedPdfTitle,
                                                pageRangeText = pageRangeText,
                                                format = imageFormat,
                                                quality = quality
                                            ) { d, t, s ->
                                                progressRatio = if (t > 0) d.toFloat() / t else 0f
                                                statusText = s
                                            }
                                        }

                                        ConvertToolTab.PDF_TO_ZIP -> {
                                            val uri = selectedPdfUri
                                                ?: throw IllegalStateException("Önce bir PDF dosyası seç.")
                                            PdfToolEngine.exportPdfToZip(
                                                context = context,
                                                pdfUri = uri,
                                                pdfTitle = selectedPdfTitle,
                                                pageRangeText = pageRangeText,
                                                format = imageFormat,
                                                quality = quality
                                            ) { d, t, s ->
                                                progressRatio = if (t > 0) d.toFloat() / t else 0f
                                                statusText = s
                                            }
                                        }

                                        ConvertToolTab.SPLIT_PDF -> {
                                            val uri = selectedPdfUri
                                                ?: throw IllegalStateException("Önce bir PDF dosyası seç.")
                                            PdfToolEngine.extractPagesToNewPdf(
                                                context = context,
                                                pdfUri = uri,
                                                outputTitle = outputName.ifBlank { "${selectedPdfTitle}_secili" },
                                                pageRangeText = pageRangeText,
                                                quality = quality
                                            ) { d, t, s ->
                                                progressRatio = if (t > 0) d.toFloat() / t else 0f
                                                statusText = s
                                            }
                                        }

                                        ConvertToolTab.MERGE_PDF -> {
                                            PdfToolEngine.mergePdfs(
                                                context = context,
                                                pdfUris = mergeUris,
                                                outputTitle = outputName,
                                                quality = quality
                                            ) { d, t, s ->
                                                progressRatio = if (t > 0) d.toFloat() / t else 0f
                                                statusText = s
                                            }
                                        }

                                        ConvertToolTab.TEXT_TO_PDF -> {
                                            PdfToolEngine.createPdfFromText(
                                                context = context,
                                                titleText = textDocTitle,
                                                bodyText = textBody,
                                                outputTitle = outputName
                                            ) { d, t, s ->
                                                progressRatio = if (t > 0) d.toFloat() / t else 0f
                                                statusText = s
                                            }
                                        }
                                    }
                                }.onSuccess { res ->
                                    isProcessing = false
                                    result = res
                                }.onFailure { err ->
                                    isProcessing = false
                                    errorText = err.localizedMessage ?: "Dönüştürme sırasında hata oluştu."
                                }
                            }
                        },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                    ) {
                        Text(actionLabel, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

@Composable
private fun SourcePdfPickerBlock(
    selectedTitle: String,
    recentPdfs: List<RecentPdf>,
    enabled: Boolean,
    onPickFromDevice: () -> Unit,
    onSelectRecent: (RecentPdf) -> Unit
) {
    Surface(
        color = Color(0xFF23252D),
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    Text("Kaynak PDF", fontSize = 11.sp, color = Color(0xFF9E9EA8))
                    Text(
                        text = selectedTitle.ifBlank { "Henüz PDF seçilmedi" },
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                FilledTonalButton(
                    enabled = enabled,
                    onClick = onPickFromDevice
                ) {
                    Text("PDF Seç")
                }
            }

            if (recentPdfs.isNotEmpty()) {
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    recentPdfs.take(6).forEach { item ->
                        FilterChip(
                            selected = item.title == selectedTitle,
                            enabled = enabled,
                            onClick = { onSelectRecent(item) },
                            label = {
                                Text(
                                    text = item.title,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.widthIn(max = 150.dp)
                                )
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ToolResultBox(
    result: ToolResult,
    onOpenPdf: () -> Unit,
    onShare: () -> Unit,
    onClose: () -> Unit
) {
    Surface(
        color = Color(0xFF1F2A24),
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, Color(0xFF3E7A58)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            Text(
                text = "İşlem Tamamlandı",
                color = Color(0xFF7CE2A6),
                fontWeight = FontWeight.Bold,
                fontSize = 17.sp
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = result.summary,
                color = Color.White,
                fontSize = 14.sp
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "Konum: ${result.displayLocation}",
                color = Color(0xFFB7C4BD),
                fontSize = 12.sp
            )
            Spacer(modifier = Modifier.height(16.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (result.isPdf && result.uri != null) {
                    Button(
                        onClick = onOpenPdf,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Hemen Aç")
                    }
                }
                if (result.uri != null && result.uri.scheme == "content") {
                    FilledTonalButton(
                        onClick = onShare,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Paylaş")
                    }
                }
                OutlinedButton(onClick = onClose) {
                    Text("Tamam")
                }
            }
        }
    }
}