package com.example.tippdf

import android.content.ClipData
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

// =========================================================================
// 1. Paket Sabitleri ve Veri Modelleri
// =========================================================================

internal const val NOTE_PACKAGE_FORMAT = "updf-note-package"
internal const val NOTE_PACKAGE_VERSION = 1
internal const val NOTE_PACKAGE_EXTENSION = ".updfpkg.zip"
internal const val NOTE_PACKAGE_MIME_TYPE = "application/zip"
internal const val IMPORTED_PDFS_DIR_NAME = "imported_pdfs"

internal val NOTE_PACKAGE_PICKER_MIME_TYPES = arrayOf(
    "application/zip",
    "application/x-zip-compressed",
    "application/octet-stream",
    "*/*"
)

internal const val PKG_ENTRY_MANIFEST = "manifest.json"
internal const val PKG_ENTRY_ANNOTATIONS = "annotations.json"
internal const val PKG_ENTRY_GHOST_SHEETS = "ghost_sheets.json"
internal const val PKG_ENTRY_BOOKMARKS = "bookmarks.json"
internal const val PKG_ENTRY_MARGINS = "margins.json"
internal const val PKG_ENTRY_SOURCE_PDF = "source.pdf"
internal const val PKG_IMAGES_PREFIX = "images/"

data class NotePackageLimits(
    val maxEntries: Int = 500,
    val maxJsonBytes: Long = 25L * 1024L * 1024L,
    val maxImageBytes: Long = 25L * 1024L * 1024L,
    val maxSourcePdfBytes: Long = 250L * 1024L * 1024L,
    val maxTotalUncompressedBytes: Long = 350L * 1024L * 1024L
)

enum class NotePackageImportMode(val label: String, val description: String) {
    MERGE(
        label = "Mevcut Notlarla Birleştir",
        description = "Mevcut notların, yer imlerin ve ayarların korunur; paketteki notlar yeni kimliklerle eklenir."
    ),
    REPLACE(
        label = "Mevcut Notların Üzerine Yaz",
        description = "Bu PDF üzerindeki tüm mevcut notlar, hayalet yapraklar, yer imleri ve kenar boşlukları silinip pakettekiler yüklenir."
    )
}

enum class PackageCompatibilityStatus {
    EXACT_SHA256_MATCH,
    PAGE_COUNT_MATCH_DIFFERENT_HASH,
    PAGE_COUNT_MATCH_NO_HASH,
    PAGE_COUNT_MISMATCH,
    UNKNOWN_TARGET
}

data class NotePackageSummary(
    val strokeCount: Int = 0,
    val textNoteCount: Int = 0,
    val imageNoteCount: Int = 0,
    val studyTapeCount: Int = 0,
    val annotatedPageCount: Int = 0,
    val ghostSheetPageCount: Int = 0,
    val bookmarkCount: Int = 0,
    val hasPageMargins: Boolean = false,
    val marginOverridePageCount: Int = 0,
    val bundledImageCount: Int = 0,
    val missingImageCount: Int = 0
) {
    val totalAnnotationItems: Int
        get() = strokeCount + textNoteCount + imageNoteCount + studyTapeCount

    val hasAnyLayerContent: Boolean
        get() = totalAnnotationItems > 0 || ghostSheetPageCount > 0 || bookmarkCount > 0 || hasPageMargins
}

data class NotePackageManifest(
    val format: String = NOTE_PACKAGE_FORMAT,
    val version: Int = NOTE_PACKAGE_VERSION,
    val appVersion: String = "2.0",
    val createdAtMs: Long = System.currentTimeMillis(),
    val documentTitle: String = "",
    val pageCount: Int = 0,
    val sourcePdfSha256: String? = null,
    val sourcePdfSizeBytes: Long = 0L,
    val includesSourcePdf: Boolean = false,
    val sourcePdfEntry: String? = null,
    val hasAnnotations: Boolean = false,
    val hasGhostSheets: Boolean = false,
    val hasBookmarks: Boolean = false,
    val hasMargins: Boolean = false,
    val summary: NotePackageSummary = NotePackageSummary()
)

data class NotePackageCompatibility(
    val status: PackageCompatibilityStatus,
    val packagePageCount: Int,
    val targetPageCount: Int?,
    val outOfRangePageCount: Int,
    val message: String
)

data class NotePackageInspection(
    val manifest: NotePackageManifest,
    val actualSummary: NotePackageSummary,
    val compatibility: NotePackageCompatibility,
    val maxReferencedPageIndex: Int,
    val referencedPageIndices: Set<Int>,
    val hasSourcePdfEntry: Boolean,
    val sourcePdfEntrySizeBytes: Long
)

data class NotePackageExportResult(
    val uri: Uri?,
    val fallbackFile: File?,
    val displayLocation: String,
    val fileName: String,
    val sizeBytes: Long,
    val manifest: NotePackageManifest
)

data class NotePackageImportResult(
    val targetUriString: String,
    val finalAnnotations: DocumentAnnotations,
    val finalGhostSheets: DocumentGhostSheets,
    val finalBookmarks: DocumentBookmarks,
    val finalMargins: DocumentPageMargins,
    val copiedImagePaths: List<String>,
    val skippedOutOfRangePages: Int,
    val missingImageRefs: Int,
    val importedSourcePdfFile: File?,
    val manifest: NotePackageManifest
)

data class PdfSourceIdentity(
    val sha256: String,
    val sizeBytes: Long,
    val pageCount: Int
)

private data class DecodedPackagePayload(
    val manifest: NotePackageManifest,
    val annotations: DocumentAnnotations,
    val ghostSheets: DocumentGhostSheets,
    val bookmarks: DocumentBookmarks,
    val margins: DocumentPageMargins,
    val stagedImages: Map<String, File>,
    val stagedSourcePdf: File?
)

// =========================================================================
// 2. Paket Motoru (Saf JVM Birim Testi + Android Çalışma Zamanı Uyumlu)
// =========================================================================

object PdfNotePackageEngine {
    private const val STREAM_BUFFER_SIZE = 32 * 1024

    // --- Yardımcı Hash & Güvenlik Kontrolleri ---

    fun computeStreamSha256(input: InputStream): Pair<String, Long> {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(STREAM_BUFFER_SIZE)
        var total = 0L
        while (true) {
            val read = input.read(buffer)
            if (read <= 0) break
            digest.update(buffer, 0, read)
            total += read
        }
        val hex = digest.digest().joinToString("") { "%02x".format(it) }
        return hex to total
    }

    fun computeFileSha256(file: File): Pair<String, Long> =
        FileInputStream(file).use { computeStreamSha256(it) }

    internal fun validateZipEntryName(rawName: String): String {
        val trimmed = rawName.trim()
        if (trimmed.isEmpty()) {
            throw IllegalArgumentException("Arşivde boş dosya adı bulundu.")
        }
        if (trimmed.contains('\\') || trimmed.contains('\u0000') || trimmed.contains(':')) {
            throw IllegalArgumentException("Güvenlik hatası: geçersiz arşiv yolu ($trimmed)")
        }
        if (trimmed.startsWith('/')) {
            throw IllegalArgumentException("Güvenlik hatası: mutlak arşiv yolu reddedildi ($trimmed)")
        }
        val segments = trimmed.split('/')
        for (seg in segments) {
            if (seg == ".." || seg == ".") {
                throw IllegalArgumentException("Güvenlik hatası: üst dizine kaçış (Zip Slip) reddedildi ($trimmed)")
            }
        }
        return trimmed
    }

    internal fun resolveSafeStagingFile(stagingRoot: File, entryName: String): File {
        val validated = validateZipEntryName(entryName)
        val rootCanonical = stagingRoot.canonicalFile
        val target = File(rootCanonical, validated).canonicalFile
        val rootPrefix = rootCanonical.path.let { if (it.endsWith(File.separator)) it else it + File.separator }
        if (!target.path.startsWith(rootPrefix)) {
            throw IllegalArgumentException("Güvenlik hatası: Zip Slip tespit edildi ($validated)")
        }
        return target
    }

    private fun isAllowedPackageEntry(entryName: String): Boolean {
        return when (entryName) {
            PKG_ENTRY_MANIFEST,
            PKG_ENTRY_ANNOTATIONS,
            PKG_ENTRY_GHOST_SHEETS,
            PKG_ENTRY_BOOKMARKS,
            PKG_ENTRY_MARGINS,
            PKG_ENTRY_SOURCE_PDF -> true
            else -> {
                if (!entryName.startsWith(PKG_IMAGES_PREFIX)) return false
                val imageFileName = entryName.removePrefix(PKG_IMAGES_PREFIX)
                imageFileName.isNotEmpty() && !imageFileName.contains('/')
            }
        }
    }

    private fun entrySizeLimitFor(entryName: String, limits: NotePackageLimits): Long =
        when {
            entryName == PKG_ENTRY_SOURCE_PDF -> limits.maxSourcePdfBytes
            entryName.startsWith(PKG_IMAGES_PREFIX) -> limits.maxImageBytes
            else -> limits.maxJsonBytes
        }

    private fun sanitizeImageExtension(pathOrName: String): String {
        val ext = File(pathOrName).extension.lowercase(Locale.ROOT)
        return when (ext) {
            "png", "jpg", "jpeg", "webp" -> ext
            else -> "png"
        }
    }

    internal fun buildPackageFileName(baseTitle: String): String {
        val cleaned = baseTitle
            .removeSuffix(".pdf")
            .removeSuffix(".PDF")
            .removeSuffix(NOTE_PACKAGE_EXTENSION)
            .removeSuffix(".zip")
            .replace(Regex("[\\\\/:*?\"<>|]"), "_")
            .trim()
            .take(56)
            .ifBlank { "uPDF_NotPaketi" }
        val suffix = if (cleaned.endsWith("_NotPaketi", ignoreCase = true)) "" else "_NotPaketi"
        return "$cleaned$suffix$NOTE_PACKAGE_EXTENSION"
    }

    // --- Manifest Serileştirme / Ayrıştırma ---

    fun serializeManifest(manifest: NotePackageManifest): String {
        val docMap = LinkedHashMap<String, Any?>().apply {
            put("title", manifest.documentTitle)
            put("pageCount", manifest.pageCount)
            if (!manifest.sourcePdfSha256.isNullOrBlank()) {
                put("sourcePdfSha256", manifest.sourcePdfSha256)
            }
            if (manifest.sourcePdfSizeBytes > 0L) {
                put("sourcePdfSizeBytes", manifest.sourcePdfSizeBytes)
            }
            put("includesSourcePdf", manifest.includesSourcePdf)
            if (manifest.includesSourcePdf && !manifest.sourcePdfEntry.isNullOrBlank()) {
                put("sourcePdfEntry", manifest.sourcePdfEntry)
            }
        }
        val layersMap = LinkedHashMap<String, Any?>().apply {
            put("annotations", manifest.hasAnnotations)
            put("ghostSheets", manifest.hasGhostSheets)
            put("bookmarks", manifest.hasBookmarks)
            put("margins", manifest.hasMargins)
        }
        val sum = manifest.summary
        val summaryMap = LinkedHashMap<String, Any?>().apply {
            put("strokeCount", sum.strokeCount)
            put("textNoteCount", sum.textNoteCount)
            put("imageNoteCount", sum.imageNoteCount)
            put("studyTapeCount", sum.studyTapeCount)
            put("annotatedPageCount", sum.annotatedPageCount)
            put("ghostSheetPageCount", sum.ghostSheetPageCount)
            put("bookmarkCount", sum.bookmarkCount)
            put("hasPageMargins", sum.hasPageMargins)
            put("marginOverridePageCount", sum.marginOverridePageCount)
            put("bundledImageCount", sum.bundledImageCount)
            put("missingImageCount", sum.missingImageCount)
        }
        val root = LinkedHashMap<String, Any?>().apply {
            put("format", manifest.format)
            put("v", manifest.version)
            put("appVersion", manifest.appVersion)
            put("createdAtMs", manifest.createdAtMs)
            put("document", docMap)
            put("layers", layersMap)
            put("summary", summaryMap)
        }
        return SimpleJsonCodec.encode(root)
    }

    @Suppress("UNCHECKED_CAST")
    fun deserializeManifest(rawJson: String): NotePackageManifest {
        val root = SimpleJsonCodec.decodeStrict(rawJson) as? Map<String, Any?>
            ?: throw IllegalArgumentException("manifest.json geçersiz.")
        val format = root.jsonStr("format", "")
        if (format != NOTE_PACKAGE_FORMAT) {
            throw IllegalArgumentException("Bu dosya geçerli bir uPDF Not Paketi değil.")
        }
        val version = root.jsonInt("v", 0)
        if (version != NOTE_PACKAGE_VERSION) {
            throw IllegalArgumentException("Desteklenmeyen not paketi sürümü (v$version).")
        }
        val docMap = root["document"] as? Map<String, Any?> ?: emptyMap()
        val layersMap = root["layers"] as? Map<String, Any?> ?: emptyMap()
        val summaryMap = root["summary"] as? Map<String, Any?> ?: emptyMap()

        val summary = NotePackageSummary(
            strokeCount = summaryMap.jsonInt("strokeCount", 0).coerceAtLeast(0),
            textNoteCount = summaryMap.jsonInt("textNoteCount", 0).coerceAtLeast(0),
            imageNoteCount = summaryMap.jsonInt("imageNoteCount", 0).coerceAtLeast(0),
            studyTapeCount = summaryMap.jsonInt("studyTapeCount", 0).coerceAtLeast(0),
            annotatedPageCount = summaryMap.jsonInt("annotatedPageCount", 0).coerceAtLeast(0),
            ghostSheetPageCount = summaryMap.jsonInt("ghostSheetPageCount", 0).coerceAtLeast(0),
            bookmarkCount = summaryMap.jsonInt("bookmarkCount", 0).coerceAtLeast(0),
            hasPageMargins = summaryMap.jsonBool("hasPageMargins", false),
            marginOverridePageCount = summaryMap.jsonInt("marginOverridePageCount", 0).coerceAtLeast(0),
            bundledImageCount = summaryMap.jsonInt("bundledImageCount", 0).coerceAtLeast(0),
            missingImageCount = summaryMap.jsonInt("missingImageCount", 0).coerceAtLeast(0)
        )

        return NotePackageManifest(
            format = format,
            version = version,
            appVersion = root.jsonStr("appVersion", "2.0"),
            createdAtMs = root.jsonLong("createdAtMs", 0L).coerceAtLeast(0L),
            documentTitle = docMap.jsonStr("title", ""),
            pageCount = docMap.jsonInt("pageCount", 0).coerceAtLeast(0),
            sourcePdfSha256 = docMap.jsonStr("sourcePdfSha256", "").ifBlank { null },
            sourcePdfSizeBytes = docMap.jsonLong("sourcePdfSizeBytes", 0L).coerceAtLeast(0L),
            includesSourcePdf = docMap.jsonBool("includesSourcePdf", false),
            sourcePdfEntry = docMap.jsonStr("sourcePdfEntry", "").ifBlank { null },
            hasAnnotations = layersMap.jsonBool("annotations", false),
            hasGhostSheets = layersMap.jsonBool("ghostSheets", false),
            hasBookmarks = layersMap.jsonBool("bookmarks", false),
            hasMargins = layersMap.jsonBool("margins", false),
            summary = summary
        )
    }

    // --- Özet, Sayfa İndeksleri ve Uyumluluk Hesabı ---

    fun computeSummary(
        annotations: DocumentAnnotations,
        ghostSheets: DocumentGhostSheets,
        bookmarks: DocumentBookmarks,
        margins: DocumentPageMargins,
        bundledImageCount: Int,
        missingImageCount: Int = 0
    ): NotePackageSummary {
        val annotatedPages = HashSet<Int>()
        var strokeCount = 0
        var textCount = 0
        var imageCount = 0
        var tapeCount = 0

        annotations.strokesByPage.forEach { (p, list) ->
            if (list.isNotEmpty()) {
                annotatedPages.add(p)
                strokeCount += list.size
            }
        }
        annotations.textNotesByPage.forEach { (p, list) ->
            if (list.isNotEmpty()) {
                annotatedPages.add(p)
                textCount += list.size
            }
        }
        annotations.imageNotesByPage.forEach { (p, list) ->
            if (list.isNotEmpty()) {
                annotatedPages.add(p)
                imageCount += list.size
            }
        }
        annotations.studyTapesByPage.forEach { (p, list) ->
            if (list.isNotEmpty()) {
                annotatedPages.add(p)
                tapeCount += list.size
            }
        }

        val normMargins = margins.normalized()
        return NotePackageSummary(
            strokeCount = strokeCount,
            textNoteCount = textCount,
            imageNoteCount = imageCount,
            studyTapeCount = tapeCount,
            annotatedPageCount = annotatedPages.size,
            ghostSheetPageCount = ghostSheets.populatedPageIndicesSorted().size,
            bookmarkCount = bookmarks.count,
            hasPageMargins = !normMargins.isEmpty(),
            marginOverridePageCount = normMargins.overridePageCount,
            bundledImageCount = bundledImageCount,
            missingImageCount = missingImageCount
        )
    }

    private fun collectReferencedPages(
        annotations: DocumentAnnotations,
        ghostSheets: DocumentGhostSheets,
        bookmarks: DocumentBookmarks,
        margins: DocumentPageMargins
    ): Set<Int> {
        val pages = HashSet<Int>()
        annotations.strokesByPage.forEach { (p, l) -> if (l.isNotEmpty() && p >= 0) pages.add(p) }
        annotations.textNotesByPage.forEach { (p, l) -> if (l.isNotEmpty() && p >= 0) pages.add(p) }
        annotations.imageNotesByPage.forEach { (p, l) -> if (l.isNotEmpty() && p >= 0) pages.add(p) }
        annotations.studyTapesByPage.forEach { (p, l) -> if (l.isNotEmpty() && p >= 0) pages.add(p) }
        ghostSheets.sheetsByPage.forEach { (p, s) -> if (s.hasContent && p >= 0) pages.add(p) }
        bookmarks.bookmarksByPage.keys.forEach { p -> if (p >= 0) pages.add(p) }
        margins.normalized().pageOverrides.keys.forEach { p -> if (p >= 0) pages.add(p) }
        return pages
    }

    fun evaluateCompatibility(
        manifest: NotePackageManifest,
        referencedPages: Set<Int>,
        targetPageCount: Int?,
        targetPdfSha256: String?
    ): NotePackageCompatibility {
        if (targetPageCount == null || targetPageCount <= 0) {
            return NotePackageCompatibility(
                status = PackageCompatibilityStatus.UNKNOWN_TARGET,
                packagePageCount = manifest.pageCount,
                targetPageCount = targetPageCount,
                outOfRangePageCount = 0,
                message = if (manifest.pageCount > 0) {
                    "Paket ${manifest.pageCount} sayfalık bir PDF'ten oluşturuldu."
                } else {
                    "Paket önizlemeye hazır."
                }
            )
        }

        val outOfRangeCount = referencedPages.count { it >= targetPageCount }
        val pkgHash = manifest.sourcePdfSha256?.lowercase(Locale.ROOT)
        val tgtHash = targetPdfSha256?.lowercase(Locale.ROOT)

        if (pkgHash != null && tgtHash != null && pkgHash == tgtHash && outOfRangeCount == 0) {
            return NotePackageCompatibility(
                status = PackageCompatibilityStatus.EXACT_SHA256_MATCH,
                packagePageCount = manifest.pageCount,
                targetPageCount = targetPageCount,
                outOfRangePageCount = 0,
                message = "Tam eşleşme: Paket bu PDF dosyasıyla birebir aynı (SHA-256 doğrulandı)."
            )
        }

        if (outOfRangeCount > 0 || (manifest.pageCount > 0 && manifest.pageCount != targetPageCount)) {
            val detail = buildString {
                if (manifest.pageCount > 0 && manifest.pageCount != targetPageCount) {
                    append("Sayfa sayısı farklı (paket: ${manifest.pageCount}, açık PDF: $targetPageCount).")
                } else {
                    append("Pakette açık PDF'in sayfa sınırını aşan notlar var.")
                }
                if (outOfRangeCount > 0) {
                    append(" Sınır dışındaki $outOfRangeCount sayfanın notları atlanacak.")
                }
            }
            return NotePackageCompatibility(
                status = PackageCompatibilityStatus.PAGE_COUNT_MISMATCH,
                packagePageCount = manifest.pageCount,
                targetPageCount = targetPageCount,
                outOfRangePageCount = outOfRangeCount,
                message = detail
            )
        }

        if (pkgHash != null && tgtHash != null && pkgHash != tgtHash) {
            return NotePackageCompatibility(
                status = PackageCompatibilityStatus.PAGE_COUNT_MATCH_DIFFERENT_HASH,
                packagePageCount = manifest.pageCount,
                targetPageCount = targetPageCount,
                outOfRangePageCount = 0,
                message = "Sayfa sayısı aynı ($targetPageCount), ancak PDF dosya parmak izi farklı (farklı kopya olabilir)."
            )
        }

        return NotePackageCompatibility(
            status = PackageCompatibilityStatus.PAGE_COUNT_MATCH_NO_HASH,
            packagePageCount = manifest.pageCount,
            targetPageCount = targetPageCount,
            outOfRangePageCount = 0,
            message = "Sayfa sayısı uyumlu ($targetPageCount sayfa)."
        )
    }

    // --- Paket Yazma (Dışa Aktarma — Saf JVM) ---

    fun writePackageToStream(
        outputStream: OutputStream,
        title: String,
        pageCount: Int,
        annotations: DocumentAnnotations,
        ghostSheets: DocumentGhostSheets,
        bookmarks: DocumentBookmarks,
        margins: DocumentPageMargins,
        sourcePdfSha256: String? = null,
        sourcePdfSizeBytes: Long = 0L,
        sourcePdfStreamProvider: (() -> InputStream?)? = null,
        appVersion: String = "2.0",
        createdAtMs: Long = System.currentTimeMillis()
    ): NotePackageManifest {
        // 1. Görselleri içerik SHA-256'sına göre tekilleştir ve göreli yola eşle
        val pathToRelZipPath = HashMap<String, String>()
        val relZipPathToSourceFile = LinkedHashMap<String, File>()
        var missingImageCount = 0

        fun registerImage(rawPath: String): String? {
            if (rawPath.isBlank()) {
                missingImageCount++
                return null
            }
            pathToRelZipPath[rawPath]?.let { return it }
            val file = File(rawPath)
            if (!file.exists() || !file.isFile || file.length() <= 0L) {
                missingImageCount++
                return null
            }
            val (imgHash, _) = computeFileSha256(file)
            val ext = sanitizeImageExtension(file.name)
            val relPath = "${PKG_IMAGES_PREFIX}img_${imgHash.take(16)}.$ext"
            pathToRelZipPath[rawPath] = relPath
            relZipPathToSourceFile.putIfAbsent(relPath, file)
            return relPath
        }

        val portableAnnotationImages = LinkedHashMap<Int, List<ImageNoteItem>>()
        annotations.imageNotesByPage.entries.sortedBy { it.key }.forEach { (pIdx, list) ->
            val mapped = list.mapNotNull { img ->
                val rel = registerImage(img.filePath) ?: return@mapNotNull null
                img.copy(filePath = rel)
            }
            if (mapped.isNotEmpty()) portableAnnotationImages[pIdx] = mapped
        }
        val portableAnnotations = annotations.copy(imageNotesByPage = portableAnnotationImages)

        val portableGhostSheetsMap = LinkedHashMap<Int, PageGhostSheet>()
        ghostSheets.sheetsByPage.entries.sortedBy { it.key }.forEach { (pIdx, sheet) ->
            if (!sheet.hasContent) return@forEach
            val mappedImages = sheet.imageNotes.mapNotNull { img ->
                val rel = registerImage(img.filePath) ?: return@mapNotNull null
                img.copy(filePath = rel)
            }
            val updated = sheet.copy(imageNotes = mappedImages)
            if (updated.hasContent) portableGhostSheetsMap[pIdx] = updated
        }
        val portableGhostSheets = DocumentGhostSheets(portableGhostSheetsMap)

        val normMargins = margins.normalized()
        val hasAnnotations = portableAnnotations.strokesByPage.values.any { it.isNotEmpty() } ||
                portableAnnotations.textNotesByPage.values.any { it.isNotEmpty() } ||
                portableAnnotations.imageNotesByPage.values.any { it.isNotEmpty() } ||
                portableAnnotations.studyTapesByPage.values.any { it.isNotEmpty() }
        val hasGhostSheets = portableGhostSheets.hasAnyContent()
        val hasBookmarks = !bookmarks.isEmpty()
        val hasMargins = !normMargins.isEmpty()

        val includePdf = sourcePdfStreamProvider != null

        val summary = computeSummary(
            annotations = portableAnnotations,
            ghostSheets = portableGhostSheets,
            bookmarks = bookmarks,
            margins = normMargins,
            bundledImageCount = relZipPathToSourceFile.size,
            missingImageCount = missingImageCount
        )

        val manifest = NotePackageManifest(
            format = NOTE_PACKAGE_FORMAT,
            version = NOTE_PACKAGE_VERSION,
            appVersion = appVersion,
            createdAtMs = createdAtMs,
            documentTitle = title.ifBlank { "Adsız Belge" },
            pageCount = pageCount.coerceAtLeast(0),
            sourcePdfSha256 = sourcePdfSha256?.ifBlank { null },
            sourcePdfSizeBytes = sourcePdfSizeBytes.coerceAtLeast(0L),
            includesSourcePdf = includePdf,
            sourcePdfEntry = if (includePdf) PKG_ENTRY_SOURCE_PDF else null,
            hasAnnotations = hasAnnotations,
            hasGhostSheets = hasGhostSheets,
            hasBookmarks = hasBookmarks,
            hasMargins = hasMargins,
            summary = summary
        )

        // 2. ZIP akışına sırayla yaz (streaming)
        val zipOut = ZipOutputStream(BufferedOutputStream(outputStream))
        fun putTextEntry(name: String, content: String) {
            zipOut.putNextEntry(ZipEntry(name))
            zipOut.write(content.toByteArray(Charsets.UTF_8))
            zipOut.closeEntry()
        }

        putTextEntry(PKG_ENTRY_MANIFEST, serializeManifest(manifest))
        if (hasAnnotations) {
            putTextEntry(PKG_ENTRY_ANNOTATIONS, AnnotationStore.serializeToJsonString(portableAnnotations))
        }
        if (hasGhostSheets) {
            putTextEntry(PKG_ENTRY_GHOST_SHEETS, PdfGhostSheetStore.serializeToJsonString(portableGhostSheets))
        }
        if (hasBookmarks) {
            putTextEntry(PKG_ENTRY_BOOKMARKS, PageBookmarkStore.serializeToJsonString(bookmarks))
        }
        if (hasMargins) {
            putTextEntry(PKG_ENTRY_MARGINS, PageMarginStore.serializeToJsonString(normMargins))
        }

        val buffer = ByteArray(STREAM_BUFFER_SIZE)
        relZipPathToSourceFile.forEach { (relPath, imgFile) ->
            zipOut.putNextEntry(ZipEntry(relPath))
            FileInputStream(imgFile).use { fis ->
                while (true) {
                    val read = fis.read(buffer)
                    if (read <= 0) break
                    zipOut.write(buffer, 0, read)
                }
            }
            zipOut.closeEntry()
        }

        if (sourcePdfStreamProvider != null) {
            val pdfStream = sourcePdfStreamProvider()
                ?: throw IllegalStateException("Kaynak PDF dosyası okunamadı.")
            pdfStream.use { src ->
                zipOut.putNextEntry(ZipEntry(PKG_ENTRY_SOURCE_PDF))
                while (true) {
                    val read = src.read(buffer)
                    if (read <= 0) break
                    zipOut.write(buffer, 0, read)
                }
                zipOut.closeEntry()
            }
        }

        zipOut.finish()
        zipOut.flush()
        return manifest
    }

    /**
     * Saf JVM testleri ve diskten okuma senaryoları (ör. kütüphane kartından paketleme) için
     * 4 katmanı `filesDir` altından yükleyip doğrudan ZIP olarak yazar.
     */
    fun exportFromFilesDir(
        filesDir: File,
        uriString: String,
        outputFile: File,
        title: String,
        pageCount: Int,
        sourcePdfFile: File? = null,
        includeSourcePdf: Boolean = false,
        annotationsOverride: DocumentAnnotations? = null,
        ghostSheetsOverride: DocumentGhostSheets? = null,
        bookmarksOverride: DocumentBookmarks? = null,
        marginsOverride: DocumentPageMargins? = null
    ): NotePackageManifest {
        val annotations = annotationsOverride ?: AnnotationStore.loadFromDir(
            dir = File(filesDir, AnnotationStore.STORAGE_DIR_NAME),
            uriString = uriString,
            verifyImageFilesExist = false
        )
        val ghostSheets = ghostSheetsOverride ?: PdfGhostSheetStore.loadFromFile(
            file = File(
                File(filesDir, PdfGhostSheetStore.STORAGE_DIR_NAME),
                PdfGhostSheetStore.storageFileName(uriString)
            ),
            verifyImageFilesExist = false
        )
        val bookmarks = bookmarksOverride ?: PageBookmarkStore.loadFromFile(
            file = File(
                File(filesDir, PageBookmarkStore.STORAGE_DIR_NAME),
                PageBookmarkStore.storageFileName(uriString)
            )
        )
        val margins = marginsOverride ?: PageMarginStore.loadFromFile(
            file = File(
                File(filesDir, PageMarginStore.STORAGE_DIR_NAME),
                PageMarginStore.storageFileName(uriString)
            )
        )

        val pdfIdentity = if (sourcePdfFile != null && sourcePdfFile.exists() && sourcePdfFile.isFile) {
            computeFileSha256(sourcePdfFile)
        } else null

        outputFile.parentFile?.mkdirs()
        return FileOutputStream(outputFile).use { fos ->
            writePackageToStream(
                outputStream = fos,
                title = title,
                pageCount = pageCount,
                annotations = annotations,
                ghostSheets = ghostSheets,
                bookmarks = bookmarks,
                margins = margins,
                sourcePdfSha256 = pdfIdentity?.first,
                sourcePdfSizeBytes = pdfIdentity?.second ?: 0L,
                sourcePdfStreamProvider = if (includeSourcePdf && sourcePdfFile != null && sourcePdfFile.exists()) {
                    { FileInputStream(sourcePdfFile) }
                } else null
            )
        }
    }

    // --- Güvenli Staging Açma ve Doğrulama (Zip Slip + Zip Bomb + Cleanup) ---

    private fun extractAndDecodeToStaging(
        zipInputStream: InputStream,
        stagingRoot: File,
        extractBinaries: Boolean,
        limits: NotePackageLimits
    ): DecodedPackagePayload {
        var entryCount = 0
        var totalUncompressedBytes = 0L
        var manifestRaw: String? = null
        var annotationsRaw: String? = null
        var ghostSheetsRaw: String? = null
        var bookmarksRaw: String? = null
        var marginsRaw: String? = null
        val stagedImages = LinkedHashMap<String, File>()
        var stagedSourcePdf: File? = null
        var inspectedSourcePdfBytes = 0L

        val buffer = ByteArray(STREAM_BUFFER_SIZE)

        ZipInputStream(BufferedInputStream(zipInputStream)).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                entryCount++
                if (entryCount > limits.maxEntries) {
                    throw IllegalArgumentException("Güvenlik sınırı aşıldı: arşivde çok fazla dosya var (>${limits.maxEntries}).")
                }

                val rawName = entry.name ?: continue
                if (entry.isDirectory) {
                    // Klasör girdilerinde de Zip Slip kontrolü yap
                    val trimmedDir = rawName.trimEnd('/')
                    if (trimmedDir.isNotEmpty()) {
                        resolveSafeStagingFile(stagingRoot, trimmedDir)
                    }
                    zis.closeEntry()
                    continue
                }

                val validatedName = validateZipEntryName(rawName)
                val targetFile = resolveSafeStagingFile(stagingRoot, validatedName)

                if (!isAllowedPackageEntry(validatedName)) {
                    // Bilinmeyen/izin verilmeyen girişler reddedilmeden önce sınır kontrolünden geçer;
                    // güvenlik için yalnızca beklenen dosya şeması kabul edilir.
                    throw IllegalArgumentException("Arşivde beklenmeyen dosya bulundu: $validatedName")
                }

                val entryMaxBytes = entrySizeLimitFor(validatedName, limits)

                fun copyBounded(dest: OutputStream): Long {
                    var entryBytes = 0L
                    while (true) {
                        val read = zis.read(buffer)
                        if (read <= 0) break
                        entryBytes += read
                        totalUncompressedBytes += read
                        if (entryBytes > entryMaxBytes) {
                            throw IllegalArgumentException("Güvenlik sınırı aşıldı: '$validatedName' dosya boyutu çok büyük.")
                        }
                        if (totalUncompressedBytes > limits.maxTotalUncompressedBytes) {
                            throw IllegalArgumentException("Güvenlik sınırı aşıldı: toplam arşiv boyutu limiti aşıldı.")
                        }
                        dest.write(buffer, 0, read)
                    }
                    return entryBytes
                }

                when {
                    validatedName == PKG_ENTRY_MANIFEST ||
                            validatedName == PKG_ENTRY_ANNOTATIONS ||
                            validatedName == PKG_ENTRY_GHOST_SHEETS ||
                            validatedName == PKG_ENTRY_BOOKMARKS ||
                            validatedName == PKG_ENTRY_MARGINS -> {
                        val baos = java.io.ByteArrayOutputStream()
                        copyBounded(baos)
                        val text = baos.toString(Charsets.UTF_8.name())
                        when (validatedName) {
                            PKG_ENTRY_MANIFEST -> manifestRaw = text
                            PKG_ENTRY_ANNOTATIONS -> annotationsRaw = text
                            PKG_ENTRY_GHOST_SHEETS -> ghostSheetsRaw = text
                            PKG_ENTRY_BOOKMARKS -> bookmarksRaw = text
                            PKG_ENTRY_MARGINS -> marginsRaw = text
                        }
                    }

                    validatedName.startsWith(PKG_IMAGES_PREFIX) -> {
                        if (extractBinaries) {
                            targetFile.parentFile?.mkdirs()
                            FileOutputStream(targetFile).use { fos -> copyBounded(fos) }
                            stagedImages[validatedName] = targetFile
                        } else {
                            // Önizleme modunda sadece boyut/bütünlük taraması yap
                            val nullOut = object : OutputStream() {
                                override fun write(b: Int) {}
                                override fun write(b: ByteArray, off: Int, len: Int) {}
                            }
                            copyBounded(nullOut)
                            stagedImages[validatedName] = targetFile
                        }
                    }

                    validatedName == PKG_ENTRY_SOURCE_PDF -> {
                        if (extractBinaries) {
                            targetFile.parentFile?.mkdirs()
                            inspectedSourcePdfBytes = FileOutputStream(targetFile).use { fos -> copyBounded(fos) }
                            stagedSourcePdf = targetFile
                        } else {
                            val nullOut = object : OutputStream() {
                                override fun write(b: Int) {}
                                override fun write(b: ByteArray, off: Int, len: Int) {}
                            }
                            inspectedSourcePdfBytes = copyBounded(nullOut)
                            stagedSourcePdf = targetFile
                        }
                    }
                }
                zis.closeEntry()
            }
        }

        val manifestJson = manifestRaw
            ?: throw IllegalArgumentException("Arşivde manifest.json bulunamadı. Geçerli bir uPDF Not Paketi seçin.")
        val baseManifest = deserializeManifest(manifestJson)

        val annotations = annotationsRaw?.let {
            AnnotationStore.deserializeFromJsonString(it, verifyImageFilesExist = false)
        } ?: DocumentAnnotations()

        val ghostSheets = ghostSheetsRaw?.let {
            PdfGhostSheetStore.deserializeFromJsonString(it, verifyImageFilesExist = false)
        } ?: DocumentGhostSheets()

        val bookmarks = bookmarksRaw?.let {
            PageBookmarkStore.deserializeFromJsonString(it)
        } ?: DocumentBookmarks()

        val margins = marginsRaw?.let {
            PageMarginStore.deserializeFromJsonString(it)
        } ?: DocumentPageMargins.EMPTY

        val enrichedManifest = if (stagedSourcePdf != null && baseManifest.sourcePdfSizeBytes <= 0L) {
            baseManifest.copy(
                includesSourcePdf = true,
                sourcePdfEntry = PKG_ENTRY_SOURCE_PDF,
                sourcePdfSizeBytes = inspectedSourcePdfBytes
            )
        } else {
            baseManifest
        }

        return DecodedPackagePayload(
            manifest = enrichedManifest,
            annotations = annotations,
            ghostSheets = ghostSheets,
            bookmarks = bookmarks,
            margins = margins,
            stagedImages = stagedImages,
            stagedSourcePdf = stagedSourcePdf
        )
    }

    // --- Önizleme (Inspect — Geçici Alan Garantili Temizlenir) ---

    fun inspectPackageStream(
        inputStream: InputStream,
        targetPageCount: Int? = null,
        targetPdfSha256: String? = null,
        limits: NotePackageLimits = NotePackageLimits()
    ): NotePackageInspection {
        val stagingRoot = Files.createTempDirectory("updf_pkg_inspect_").toFile()
        try {
            val payload = extractAndDecodeToStaging(
                zipInputStream = inputStream,
                stagingRoot = stagingRoot,
                extractBinaries = false,
                limits = limits
            )
            val referencedPages = collectReferencedPages(
                annotations = payload.annotations,
                ghostSheets = payload.ghostSheets,
                bookmarks = payload.bookmarks,
                margins = payload.margins
            )
            val actualSummary = computeSummary(
                annotations = payload.annotations,
                ghostSheets = payload.ghostSheets,
                bookmarks = payload.bookmarks,
                margins = payload.margins,
                bundledImageCount = payload.stagedImages.size,
                missingImageCount = payload.manifest.summary.missingImageCount
            )
            val compatibility = evaluateCompatibility(
                manifest = payload.manifest,
                referencedPages = referencedPages,
                targetPageCount = targetPageCount,
                targetPdfSha256 = targetPdfSha256
            )
            return NotePackageInspection(
                manifest = payload.manifest,
                actualSummary = actualSummary,
                compatibility = compatibility,
                maxReferencedPageIndex = referencedPages.maxOrNull() ?: -1,
                referencedPageIndices = referencedPages,
                hasSourcePdfEntry = payload.stagedSourcePdf != null,
                sourcePdfEntrySizeBytes = payload.manifest.sourcePdfSizeBytes
            )
        } finally {
            runCatching { stagingRoot.deleteRecursively() }
        }
    }

    fun inspectPackageFile(
        packageFile: File,
        targetPageCount: Int? = null,
        targetPdfSha256: String? = null,
        limits: NotePackageLimits = NotePackageLimits()
    ): NotePackageInspection =
        FileInputStream(packageFile).use { fis ->
            inspectPackageStream(fis, targetPageCount, targetPdfSha256, limits)
        }

    // --- İçe Aktarma (Import — Saf JVM, Merge/Replace, Rollback + Staging Cleanup) ---

    fun importPackageToFilesDir(
        zipInputStream: InputStream,
        filesDir: File,
        targetUriString: String,
        targetPageCount: Int?,
        mode: NotePackageImportMode,
        existingAnnotationsOverride: DocumentAnnotations? = null,
        existingGhostSheetsOverride: DocumentGhostSheets? = null,
        existingBookmarksOverride: DocumentBookmarks? = null,
        existingMarginsOverride: DocumentPageMargins? = null,
        limits: NotePackageLimits = NotePackageLimits()
    ): NotePackageImportResult {
        val stagingRoot = Files.createTempDirectory("updf_pkg_import_").toFile()
        val copiedImagesForRollback = ArrayList<File>()
        try {
            val payload = extractAndDecodeToStaging(
                zipInputStream = zipInputStream,
                stagingRoot = stagingRoot,
                extractBinaries = true,
                limits = limits
            )

            return applyPayloadToTarget(
                payload = payload,
                filesDir = filesDir,
                targetUriString = targetUriString,
                targetPageCount = targetPageCount,
                mode = mode,
                existingAnnotationsOverride = existingAnnotationsOverride,
                existingGhostSheetsOverride = existingGhostSheetsOverride,
                existingBookmarksOverride = existingBookmarksOverride,
                existingMarginsOverride = existingMarginsOverride,
                copiedImagesOut = copiedImagesForRollback,
                importedSourcePdfFile = null
            )
        } catch (t: Throwable) {
            // Hata durumunda yeni kopyalanan görselleri temizle (fail-closed)
            copiedImagesForRollback.forEach { runCatching { it.delete() } }
            throw t
        } finally {
            runCatching { stagingRoot.deleteRecursively() }
        }
    }

    /**
     * Paket içinde `source.pdf` varsa onu `filesDir/imported_pdfs/<sha256>.pdf` altına
     * deterministik şekilde çıkarır ve 4 katmanı bu PDF'e bağlı olarak içeri alır.
     */
    fun importStandalonePackageToFilesDir(
        zipInputStream: InputStream,
        filesDir: File,
        mode: NotePackageImportMode,
        pageCountResolver: ((File) -> Int)? = null,
        limits: NotePackageLimits = NotePackageLimits()
    ): NotePackageImportResult {
        val stagingRoot = Files.createTempDirectory("updf_pkg_standalone_").toFile()
        val copiedImagesForRollback = ArrayList<File>()
        try {
            val payload = extractAndDecodeToStaging(
                zipInputStream = zipInputStream,
                stagingRoot = stagingRoot,
                extractBinaries = true,
                limits = limits
            )
            val stagedPdf = payload.stagedSourcePdf
                ?: throw IllegalArgumentException("Bu paket kaynak PDF dosyasını içermiyor.")
            if (!stagedPdf.exists() || stagedPdf.length() <= 0L) {
                throw IllegalArgumentException("Paketteki kaynak PDF dosyası boş veya bozuk.")
            }

            val (pdfSha256, pdfSize) = computeFileSha256(stagedPdf)
            val importedDir = File(filesDir, IMPORTED_PDFS_DIR_NAME).apply { mkdirs() }
            val targetPdfFile = File(importedDir, "$pdfSha256.pdf")
            if (!targetPdfFile.exists() || targetPdfFile.length() != pdfSize) {
                val tmpPdf = File(importedDir, "tmp_${System.nanoTime()}.pdf")
                try {
                    stagedPdf.copyTo(tmpPdf, overwrite = true)
                    if (targetPdfFile.exists()) targetPdfFile.delete()
                    if (!tmpPdf.renameTo(targetPdfFile)) {
                        tmpPdf.copyTo(targetPdfFile, overwrite = true)
                        tmpPdf.delete()
                    }
                } catch (e: Throwable) {
                    runCatching { tmpPdf.delete() }
                    throw e
                }
            }

            val resolvedPageCount = pageCountResolver?.invoke(targetPdfFile)
                ?.takeIf { it > 0 }
                ?: payload.manifest.pageCount.takeIf { it > 0 }
            val targetUriString = "file://${targetPdfFile.absolutePath}"

            return applyPayloadToTarget(
                payload = payload,
                filesDir = filesDir,
                targetUriString = targetUriString,
                targetPageCount = resolvedPageCount,
                mode = mode,
                existingAnnotationsOverride = null,
                existingGhostSheetsOverride = null,
                existingBookmarksOverride = null,
                existingMarginsOverride = null,
                copiedImagesOut = copiedImagesForRollback,
                importedSourcePdfFile = targetPdfFile
            )
        } catch (t: Throwable) {
            copiedImagesForRollback.forEach { runCatching { it.delete() } }
            throw t
        } finally {
            runCatching { stagingRoot.deleteRecursively() }
        }
    }

    private fun applyPayloadToTarget(
        payload: DecodedPackagePayload,
        filesDir: File,
        targetUriString: String,
        targetPageCount: Int?,
        mode: NotePackageImportMode,
        existingAnnotationsOverride: DocumentAnnotations?,
        existingGhostSheetsOverride: DocumentGhostSheets?,
        existingBookmarksOverride: DocumentBookmarks?,
        existingMarginsOverride: DocumentPageMargins?,
        copiedImagesOut: MutableList<File>,
        importedSourcePdfFile: File?
    ): NotePackageImportResult {
        val maxValidPageExclusive = targetPageCount?.takeIf { it > 0 }
        val skippedPages = HashSet<Int>()

        fun isPageValid(pageIdx: Int): Boolean {
            if (pageIdx < 0) return false
            if (maxValidPageExclusive != null && pageIdx >= maxValidPageExclusive) {
                skippedPages.add(pageIdx)
                return false
            }
            return true
        }

        // 1. Görselleri `pdf_overlay_images/` altına mevcut dosyaları ezmeden benzersiz adla kopyala
        val overlayImagesDir = File(filesDir, OverlayImageGarbageCollector.OVERLAY_IMAGES_DIR_NAME).apply { mkdirs() }
        val relPathToDestAbsPath = HashMap<String, String>()
        var missingImageRefs = 0

        fun resolveImportedImagePath(relPath: String): String? {
            relPathToDestAbsPath[relPath]?.let { return it }
            val stagedFile = payload.stagedImages[relPath]
            if (stagedFile == null || !stagedFile.exists() || stagedFile.length() <= 0L) {
                missingImageRefs++
                return null
            }
            val ext = sanitizeImageExtension(stagedFile.name)
            var destFile: File
            do {
                destFile = File(
                    overlayImagesDir,
                    "pkgimg_${System.currentTimeMillis()}_${nextUniqueId().toUInt().toString(16)}.$ext"
                )
            } while (destFile.exists())
            stagedFile.copyTo(destFile, overwrite = false)
            copiedImagesOut.add(destFile)
            relPathToDestAbsPath[relPath] = destFile.absolutePath
            return destFile.absolutePath
        }

        // 2. Paketteki ana notları taze ID'ler ve yeni görsel yollarıyla hazırla
        val incomingStrokes = LinkedHashMap<Int, List<InkStroke>>()
        payload.annotations.strokesByPage.forEach { (pIdx, list) ->
            if (isPageValid(pIdx) && list.isNotEmpty()) {
                incomingStrokes[pIdx] = list.map { it.copy(id = nextUniqueId()) }
            }
        }
        val incomingTexts = LinkedHashMap<Int, List<TextNoteItem>>()
        payload.annotations.textNotesByPage.forEach { (pIdx, list) ->
            if (isPageValid(pIdx) && list.isNotEmpty()) {
                incomingTexts[pIdx] = list.map { it.copy(id = nextUniqueId()) }
            }
        }
        val incomingImages = LinkedHashMap<Int, List<ImageNoteItem>>()
        payload.annotations.imageNotesByPage.forEach { (pIdx, list) ->
            if (isPageValid(pIdx) && list.isNotEmpty()) {
                val mapped = list.mapNotNull { img ->
                    val absPath = resolveImportedImagePath(img.filePath) ?: return@mapNotNull null
                    img.copy(id = nextUniqueId(), filePath = absPath)
                }
                if (mapped.isNotEmpty()) incomingImages[pIdx] = mapped
            }
        }
        val incomingTapes = LinkedHashMap<Int, List<StudyTapeItem>>()
        payload.annotations.studyTapesByPage.forEach { (pIdx, list) ->
            if (isPageValid(pIdx) && list.isNotEmpty()) {
                incomingTapes[pIdx] = list.map { it.copy(id = nextUniqueId()) }
            }
        }
        val incomingAnnotations = DocumentAnnotations(
            strokesByPage = incomingStrokes,
            textNotesByPage = incomingTexts,
            imageNotesByPage = incomingImages,
            studyTapesByPage = incomingTapes
        )

        // 3. Paketteki hayalet yaprakları taze ID'ler ve yeni görsel yollarıyla hazırla
        val incomingGhostMap = LinkedHashMap<Int, PageGhostSheet>()
        payload.ghostSheets.sheetsByPage.forEach { (pIdx, sheet) ->
            if (!isPageValid(pIdx) || !sheet.hasContent) return@forEach
            val newStrokes = sheet.strokes.map { it.copy(id = nextUniqueId()) }
            val newTexts = sheet.textNotes.map { it.copy(id = nextUniqueId()) }
            val newImages = sheet.imageNotes.mapNotNull { img ->
                val absPath = resolveImportedImagePath(img.filePath) ?: return@mapNotNull null
                img.copy(id = nextUniqueId(), filePath = absPath)
            }
            val cleaned = PageGhostSheet(
                strokes = newStrokes,
                textNotes = newTexts,
                imageNotes = newImages,
                settings = sheet.settings
            )
            if (cleaned.hasContent) incomingGhostMap[pIdx] = cleaned
        }
        val incomingGhostSheets = DocumentGhostSheets(incomingGhostMap)

        // 4. Paketteki yer imlerini hazırla
        val incomingBookmarksMap = LinkedHashMap<Int, PageBookmark>()
        payload.bookmarks.bookmarksByPage.forEach { (pIdx, bm) ->
            if (isPageValid(pIdx)) {
                incomingBookmarksMap[pIdx] = bm.copy(pageIndex = pIdx)
            }
        }
        val incomingBookmarks = DocumentBookmarks(incomingBookmarksMap)

        // 5. Paketteki kenar boşluklarını hazırla
        val normIncomingMargins = payload.margins.normalized()
        val filteredOverrides = LinkedHashMap<Int, PageMarginConfig>()
        normIncomingMargins.pageOverrides.forEach { (pIdx, cfg) ->
            if (isPageValid(pIdx)) {
                filteredOverrides[pIdx] = cfg
            }
        }
        val incomingMargins = DocumentPageMargins(
            defaultMargin = normIncomingMargins.defaultMargin,
            pageOverrides = filteredOverrides
        ).normalized()

        // 6. Merge veya Replace uygula
        val annotationsDir = File(filesDir, AnnotationStore.STORAGE_DIR_NAME)
        val ghostFile = File(
            File(filesDir, PdfGhostSheetStore.STORAGE_DIR_NAME),
            PdfGhostSheetStore.storageFileName(targetUriString)
        )
        val bookmarkFile = File(
            File(filesDir, PageBookmarkStore.STORAGE_DIR_NAME),
            PageBookmarkStore.storageFileName(targetUriString)
        )
        val marginFile = File(
            File(filesDir, PageMarginStore.STORAGE_DIR_NAME),
            PageMarginStore.storageFileName(targetUriString)
        )

        val finalAnnotations: DocumentAnnotations
        val finalGhostSheets: DocumentGhostSheets
        val finalBookmarks: DocumentBookmarks
        val finalMargins: DocumentPageMargins

        if (mode == NotePackageImportMode.REPLACE) {
            finalAnnotations = incomingAnnotations
            finalGhostSheets = incomingGhostSheets
            finalBookmarks = incomingBookmarks
            finalMargins = incomingMargins
        } else {
            val baseAnnotations = existingAnnotationsOverride
                ?: AnnotationStore.loadFromDir(annotationsDir, targetUriString, verifyImageFilesExist = false)
            val baseGhostSheets = existingGhostSheetsOverride
                ?: PdfGhostSheetStore.loadFromFile(ghostFile, verifyImageFilesExist = false)
            val baseBookmarks = existingBookmarksOverride
                ?: PageBookmarkStore.loadFromFile(bookmarkFile)
            val baseMargins = existingMarginsOverride
                ?: PageMarginStore.loadFromFile(marginFile)

            finalAnnotations = mergeAnnotations(baseAnnotations, incomingAnnotations)
            finalGhostSheets = mergeGhostSheets(baseGhostSheets, incomingGhostSheets)
            finalBookmarks = mergeBookmarks(baseBookmarks, incomingBookmarks)
            finalMargins = mergeMargins(baseMargins, incomingMargins)
        }

        // 7. 4 depoya atomik olarak yaz
        val savedAnn = AnnotationStore.saveToDir(annotationsDir, targetUriString, finalAnnotations)
        if (!savedAnn) {
            throw IllegalStateException("Ana notlar diske kaydedilemedi.")
        }
        PdfGhostSheetStore.saveToFile(ghostFile, finalGhostSheets)
        PageBookmarkStore.saveToFile(bookmarkFile, finalBookmarks)
        PageMarginStore.saveToFile(marginFile, finalMargins)

        return NotePackageImportResult(
            targetUriString = targetUriString,
            finalAnnotations = finalAnnotations,
            finalGhostSheets = finalGhostSheets,
            finalBookmarks = finalBookmarks,
            finalMargins = finalMargins,
            copiedImagePaths = copiedImagesOut.map { it.absolutePath },
            skippedOutOfRangePages = skippedPages.size,
            missingImageRefs = missingImageRefs,
            importedSourcePdfFile = importedSourcePdfFile,
            manifest = payload.manifest
        )
    }

    private fun mergeAnnotations(
        base: DocumentAnnotations,
        incoming: DocumentAnnotations
    ): DocumentAnnotations {
        val strokes = HashMap(base.strokesByPage)
        incoming.strokesByPage.forEach { (p, list) ->
            if (list.isNotEmpty()) strokes[p] = strokes[p].orEmpty() + list
        }
        val texts = HashMap(base.textNotesByPage)
        incoming.textNotesByPage.forEach { (p, list) ->
            if (list.isNotEmpty()) texts[p] = texts[p].orEmpty() + list
        }
        val images = HashMap(base.imageNotesByPage)
        incoming.imageNotesByPage.forEach { (p, list) ->
            if (list.isNotEmpty()) images[p] = images[p].orEmpty() + list
        }
        val tapes = HashMap(base.studyTapesByPage)
        incoming.studyTapesByPage.forEach { (p, list) ->
            if (list.isNotEmpty()) tapes[p] = tapes[p].orEmpty() + list
        }
        return DocumentAnnotations(strokes, texts, images, tapes)
    }

    private fun mergeGhostSheets(
        base: DocumentGhostSheets,
        incoming: DocumentGhostSheets
    ): DocumentGhostSheets {
        val merged = HashMap(base.sheetsByPage)
        incoming.sheetsByPage.forEach { (p, inc) ->
            val cur = merged[p]
            if (cur == null || !cur.hasContent) {
                merged[p] = inc
            } else {
                merged[p] = PageGhostSheet(
                    strokes = cur.strokes + inc.strokes,
                    textNotes = cur.textNotes + inc.textNotes,
                    imageNotes = cur.imageNotes + inc.imageNotes,
                    settings = cur.settings
                )
            }
        }
        return DocumentGhostSheets(merged)
    }

    private fun mergeBookmarks(
        base: DocumentBookmarks,
        incoming: DocumentBookmarks
    ): DocumentBookmarks {
        val merged = LinkedHashMap(base.bookmarksByPage)
        incoming.bookmarksByPage.forEach { (p, bm) ->
            if (!merged.containsKey(p)) {
                merged[p] = bm
            }
        }
        return DocumentBookmarks(merged)
    }

    private fun mergeMargins(
        base: DocumentPageMargins,
        incoming: DocumentPageMargins
    ): DocumentPageMargins {
        val normBase = base.normalized()
        val normInc = incoming.normalized()
        val finalDefault = if (normBase.defaultMargin.hasExpansion) {
            normBase.defaultMargin
        } else {
            normInc.defaultMargin
        }
        val mergedOverrides = LinkedHashMap(normBase.pageOverrides)
        normInc.pageOverrides.forEach { (p, cfg) ->
            if (!mergedOverrides.containsKey(p)) {
                mergedOverrides[p] = cfg
            }
        }
        return DocumentPageMargins(
            defaultMargin = finalDefault,
            pageOverrides = mergedOverrides
        ).normalized()
    }

    // --- Android Yüksek Seviye Yardımcıları ---

    internal fun openUriInputStream(context: Context, uri: Uri): InputStream? {
        if (uri.scheme.equals(ContentResolver.SCHEME_FILE, ignoreCase = true)) {
            val path = uri.path ?: return null
            val f = File(path)
            return if (f.exists() && f.isFile) FileInputStream(f) else null
        }
        return context.contentResolver.openInputStream(uri)
    }

    suspend fun computePdfSourceIdentity(
        context: Context,
        pdfUri: Uri,
        knownPageCount: Int = 0
    ): PdfSourceIdentity? = withContext(Dispatchers.IO) {
        runCatching {
            val (sha, size) = openUriInputStream(context, pdfUri)?.use { computeStreamSha256(it) }
                ?: return@runCatching null
            val pageCount = if (knownPageCount > 0) {
                knownPageCount
            } else {
                runCatching {
                    openPdfFileDescriptor(context, pdfUri).use { pfd ->
                        PdfRenderer(pfd).use { it.pageCount }
                    }
                }.getOrDefault(0)
            }
            PdfSourceIdentity(sha256 = sha, sizeBytes = size, pageCount = pageCount)
        }.getOrNull()
    }

    suspend fun loadDiskSummaryForUri(
        context: Context,
        uriString: String
    ): NotePackageSummary = withContext(Dispatchers.IO) {
        val ann = AnnotationStore.load(context, uriString)
        val ghost = PdfGhostSheetStore.load(context, uriString)
        val bm = PageBookmarkStore.load(context, uriString)
        val margin = PageMarginStore.load(context, uriString)
        val uniqueImgs = HashSet<String>()
        ann.imageNotesByPage.values.flatten().forEach { if (it.filePath.isNotBlank()) uniqueImgs.add(it.filePath) }
        ghost.sheetsByPage.values.flatMap { it.imageNotes }.forEach { if (it.filePath.isNotBlank()) uniqueImgs.add(it.filePath) }
        computeSummary(ann, ghost, bm, margin, bundledImageCount = uniqueImgs.size)
    }

    suspend fun exportPackageToDownloads(
        context: Context,
        sourceUri: Uri,
        sourceTitle: String,
        knownPageCount: Int,
        includeSourcePdf: Boolean,
        customBaseName: String? = null,
        annotationsOverride: DocumentAnnotations? = null,
        ghostSheetsOverride: DocumentGhostSheets? = null,
        bookmarksOverride: DocumentBookmarks? = null,
        marginsOverride: DocumentPageMargins? = null
    ): NotePackageExportResult = withContext(Dispatchers.IO) {
        val uriString = sourceUri.toString()
        val annotations = annotationsOverride ?: AnnotationStore.load(context, uriString)
        val ghostSheets = ghostSheetsOverride ?: PdfGhostSheetStore.load(context, uriString)
        val bookmarks = bookmarksOverride ?: PageBookmarkStore.load(context, uriString)
        val margins = marginsOverride ?: PageMarginStore.load(context, uriString)

        val identity = computePdfSourceIdentity(context, sourceUri, knownPageCount)
        val resolvedPageCount = identity?.pageCount?.takeIf { it > 0 } ?: knownPageCount.coerceAtLeast(0)
        val fileName = buildPackageFileName(customBaseName?.takeIf { it.isNotBlank() } ?: sourceTitle)

        var manifestOut: NotePackageManifest? = null
        var writtenBytes = 0L

        val (outUri, displayLoc) = writeToDownloads(
            context = context,
            fileNameWithExt = fileName,
            mimeType = NOTE_PACKAGE_MIME_TYPE
        ) { rawOut ->
            val countingOut = object : OutputStream() {
                override fun write(b: Int) {
                    rawOut.write(b)
                    writtenBytes++
                }
                override fun write(b: ByteArray, off: Int, len: Int) {
                    rawOut.write(b, off, len)
                    writtenBytes += len
                }
                override fun flush() = rawOut.flush()
            }
            manifestOut = writePackageToStream(
                outputStream = countingOut,
                title = sourceTitle,
                pageCount = resolvedPageCount,
                annotations = annotations,
                ghostSheets = ghostSheets,
                bookmarks = bookmarks,
                margins = margins,
                sourcePdfSha256 = identity?.sha256,
                sourcePdfSizeBytes = identity?.sizeBytes ?: 0L,
                sourcePdfStreamProvider = if (includeSourcePdf) {
                    { openUriInputStream(context, sourceUri) }
                } else null
            )
            countingOut.flush()
        }

        val fallbackFile = if (outUri.scheme.equals(ContentResolver.SCHEME_FILE, ignoreCase = true)) {
            outUri.path?.let { File(it) }
        } else null

        NotePackageExportResult(
            uri = outUri,
            fallbackFile = fallbackFile,
            displayLocation = displayLoc,
            fileName = fileName,
            sizeBytes = writtenBytes,
            manifest = manifestOut ?: NotePackageManifest(documentTitle = sourceTitle, pageCount = resolvedPageCount)
        )
    }

    suspend fun inspectPackageUri(
        context: Context,
        packageUri: Uri,
        targetPageCount: Int? = null,
        targetPdfSha256: String? = null
    ): NotePackageInspection = withContext(Dispatchers.IO) {
        val input = openUriInputStream(context, packageUri)
            ?: throw IllegalStateException("Seçilen paket dosyası okunamadı.")
        input.use { stream ->
            inspectPackageStream(
                inputStream = stream,
                targetPageCount = targetPageCount,
                targetPdfSha256 = targetPdfSha256
            )
        }
    }

    suspend fun importPackageUri(
        context: Context,
        packageUri: Uri,
        targetUriString: String,
        targetPageCount: Int?,
        mode: NotePackageImportMode,
        existingAnnotationsOverride: DocumentAnnotations? = null,
        existingGhostSheetsOverride: DocumentGhostSheets? = null,
        existingBookmarksOverride: DocumentBookmarks? = null,
        existingMarginsOverride: DocumentPageMargins? = null
    ): NotePackageImportResult = withContext(Dispatchers.IO) {
        val input = openUriInputStream(context, packageUri)
            ?: throw IllegalStateException("Seçilen paket dosyası okunamadı.")
        input.use { stream ->
            importPackageToFilesDir(
                zipInputStream = stream,
                filesDir = context.applicationContext.filesDir,
                targetUriString = targetUriString,
                targetPageCount = targetPageCount,
                mode = mode,
                existingAnnotationsOverride = existingAnnotationsOverride,
                existingGhostSheetsOverride = existingGhostSheetsOverride,
                existingBookmarksOverride = existingBookmarksOverride,
                existingMarginsOverride = existingMarginsOverride
            )
        }
    }

    suspend fun importStandalonePackageUri(
        context: Context,
        packageUri: Uri,
        mode: NotePackageImportMode
    ): NotePackageImportResult = withContext(Dispatchers.IO) {
        val input = openUriInputStream(context, packageUri)
            ?: throw IllegalStateException("Seçilen paket dosyası okunamadı.")
        input.use { stream ->
            importStandalonePackageToFilesDir(
                zipInputStream = stream,
                filesDir = context.applicationContext.filesDir,
                mode = mode,
                pageCountResolver = { pdfFile ->
                    runCatching {
                        openPdfFileDescriptor(context, Uri.fromFile(pdfFile)).use { pfd ->
                            PdfRenderer(pfd).use { it.pageCount }
                        }
                    }.getOrDefault(0)
                }
            )
        }
    }

    /**
     * Paket URI'sini Android 8–15 arasında güvenli şekilde paylaşır:
     * - `file://` URI'lerini `${context.packageName}.fileprovider` üzerinden `content://` URI'sine sarar.
     * - `Intent.ACTION_SEND` üzerinde hem `FLAG_GRANT_READ_URI_PERMISSION` hem `ClipData.newRawUri` ayarlar.
     */
    fun sharePackageUri(
        context: Context,
        uri: Uri?,
        fallbackFile: File? = null,
        title: String = "uPDF Not Paketi"
    ): Boolean {
        val authority = "${context.packageName}.fileprovider"
        val shareableUri: Uri = when {
            uri != null && uri.scheme.equals(ContentResolver.SCHEME_CONTENT, ignoreCase = true) -> uri
            else -> {
                val file = fallbackFile
                    ?: uri?.takeIf { it.scheme.equals(ContentResolver.SCHEME_FILE, ignoreCase = true) }
                        ?.path?.let { File(it) }
                    ?: return false
                if (!file.exists() || !file.isFile) return false
                runCatching {
                    FileProvider.getUriForFile(context, authority, file)
                }.getOrElse {
                    // FileProvider path kapsamı dışındaysa cacheDir/shared_packages/ altına kopyalayıp paylaş
                    val shareDir = File(context.cacheDir, "shared_packages").apply { mkdirs() }
                    val staged = File(shareDir, file.name)
                    runCatching {
                        file.copyTo(staged, overwrite = true)
                        FileProvider.getUriForFile(context, authority, staged)
                    }.getOrNull() ?: return false
                }
            }
        }

        return runCatching {
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = NOTE_PACKAGE_MIME_TYPE
                putExtra(Intent.EXTRA_STREAM, shareableUri)
                putExtra(Intent.EXTRA_SUBJECT, title)
                clipData = ClipData.newRawUri(title, shareableUri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooser = Intent.createChooser(intent, "Not Paketini Paylaş").apply {
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(chooser)
            true
        }.getOrDefault(false)
    }

    internal fun formatByteSize(bytes: Long): String {
        if (bytes <= 0L) return "0 B"
        val kb = 1024.0
        val mb = kb * 1024.0
        return when {
            bytes < 1024L -> "$bytes B"
            bytes < 1024L * 1024L -> String.format(Locale.getDefault(), "%.1f KB", bytes / kb)
            else -> String.format(Locale.getDefault(), "%.2f MB", bytes / mb)
        }
    }

    internal fun formatDateShort(epochMs: Long): String {
        if (epochMs <= 0L) return ""
        return runCatching {
            SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault()).format(Date(epochMs))
        }.getOrDefault("")
    }
}

// =========================================================================
// 3. Compose UI Bileşenleri (Merkez, Dışa Aktarma, İçe Aktarma Diyalogları)
// =========================================================================

@Composable
fun NotePackageHubDialog(
    documentTitle: String,
    summary: NotePackageSummary,
    onExportPackage: () -> Unit,
    onImportPackage: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF1C1D24),
        titleContentColor = Color.White,
        title = {
            Column {
                Text("Not Paketi (.updfpkg.zip)", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                Text(
                    text = documentTitle.ifBlank { "Açık PDF" },
                    fontSize = 12.sp,
                    color = Color(0xFF9E9EA8),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "Çizim, metin, görsel, çalışma bandı, hayalet yaprak, yer imi ve kenar boşluklarını tek bir taşınabilir pakette yedekleyip paylaşabilir veya başka bir paketten geri yükleyebilirsin.",
                    color = Color(0xFFB4B4BE),
                    fontSize = 13.sp
                )
                PackageLayerSummaryChips(summary = summary)
                HorizontalDivider(color = Color.White.copy(alpha = 0.08f))

                Surface(
                    color = Color(0xFF232632),
                    border = BorderStroke(1.dp, Color(0xFF40C4FF).copy(alpha = 0.35f)),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .clickable(onClick = onExportPackage)
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text(
                            text = "📦 Yedekle / Paylaş",
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp
                        )
                        Spacer(modifier = Modifier.height(3.dp))
                        Text(
                            text = "Tüm katmanları İndirilenler/uPDF klasörüne tek paket olarak kaydet ve paylaş",
                            color = Color(0xFFA8A8B6),
                            fontSize = 12.sp
                        )
                    }
                }

                Surface(
                    color = Color(0xFF232632),
                    border = BorderStroke(1.dp, Color(0xFF7CE2A6).copy(alpha = 0.35f)),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .clickable(onClick = onImportPackage)
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text(
                            text = "📥 Not Paketi İçe Aktar",
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp
                        )
                        Spacer(modifier = Modifier.height(3.dp))
                        Text(
                            text = "Bir .updfpkg.zip paketini seç; önizleyip mevcut notlarla birleştir veya üzerine yaz",
                            color = Color(0xFFA8A8B6),
                            fontSize = 12.sp
                        )
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Kapat") }
        }
    )
}

@Composable
fun ExportNotePackageDialog(
    sourceUri: Uri,
    sourceTitle: String,
    knownPageCount: Int,
    liveAnnotations: DocumentAnnotations? = null,
    liveGhostSheets: DocumentGhostSheets? = null,
    liveBookmarks: DocumentBookmarks? = null,
    liveMargins: DocumentPageMargins? = null,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var summary by remember { mutableStateOf<NotePackageSummary?>(null) }
    var sourcePdfSizeBytes by remember { mutableStateOf<Long?>(null) }
    var customName by remember(sourceTitle) {
        mutableStateOf(
            sourceTitle
                .removeSuffix(".pdf")
                .removeSuffix(".PDF")
                .trim()
                .ifBlank { "uPDF_Belge" }
        )
    }
    var includeSourcePdf by remember { mutableStateOf(false) }
    var isExporting by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var result by remember { mutableStateOf<NotePackageExportResult?>(null) }

    LaunchedEffect(sourceUri, liveAnnotations, liveGhostSheets, liveBookmarks, liveMargins) {
        summary = if (liveAnnotations != null && liveGhostSheets != null && liveBookmarks != null && liveMargins != null) {
            val uniqueImgs = HashSet<String>()
            liveAnnotations.imageNotesByPage.values.flatten().forEach { if (it.filePath.isNotBlank()) uniqueImgs.add(it.filePath) }
            liveGhostSheets.sheetsByPage.values.flatMap { it.imageNotes }.forEach { if (it.filePath.isNotBlank()) uniqueImgs.add(it.filePath) }
            PdfNotePackageEngine.computeSummary(
                annotations = liveAnnotations,
                ghostSheets = liveGhostSheets,
                bookmarks = liveBookmarks,
                margins = liveMargins,
                bundledImageCount = uniqueImgs.size
            )
        } else {
            PdfNotePackageEngine.loadDiskSummaryForUri(context, sourceUri.toString())
        }

        sourcePdfSizeBytes = withContext(Dispatchers.IO) {
            runCatching {
                if (sourceUri.scheme.equals(ContentResolver.SCHEME_FILE, ignoreCase = true)) {
                    sourceUri.path?.let { File(it).length() }
                } else {
                    context.contentResolver.openAssetFileDescriptor(sourceUri, "r")?.use { it.length }
                        ?.takeIf { it > 0L }
                }
            }.getOrNull()
        }
    }

    AlertDialog(
        onDismissRequest = { if (!isExporting) onDismiss() },
        containerColor = Color(0xFF1C1D24),
        titleContentColor = Color.White,
        title = {
            Text(
                text = "Not Paketi Oluştur",
                fontWeight = FontWeight.Bold,
                fontSize = 18.sp
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                val finished = result
                if (finished != null) {
                    Text(
                        text = "Not paketi başarıyla oluşturuldu!",
                        color = Color(0xFF7CE2A6),
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp
                    )
                    Text(
                        text = "Dosya: ${finished.fileName} (${PdfNotePackageEngine.formatByteSize(finished.sizeBytes)})",
                        color = Color.White,
                        fontSize = 12.sp
                    )
                    Text(
                        text = "Konum: ${finished.displayLocation}",
                        color = Color(0xFFB4B4BE),
                        fontSize = 12.sp
                    )
                    PackageLayerSummaryChips(summary = finished.manifest.summary)
                    if (finished.manifest.summary.missingImageCount > 0) {
                        Text(
                            text = "Not: Diskte bulunamayan ${finished.manifest.summary.missingImageCount} görsel referansı pakete dahil edilmedi.",
                            color = Color(0xFFFFCA28),
                            fontSize = 11.sp
                        )
                    }
                } else {
                    val curSummary = summary
                    if (curSummary == null) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            Text("Katmanlar taranıyor...", color = Color(0xFFB4B4BE), fontSize = 13.sp)
                        }
                    } else {
                        PackageLayerSummaryChips(summary = curSummary)
                        if (!curSummary.hasAnyLayerContent && !includeSourcePdf) {
                            Text(
                                text = "Bu PDF üzerinde henüz kayıtlı not, hayalet yaprak, yer imi veya kenar boşluğu yok. Yine de kaynak PDF'i dahil ederek tam paket oluşturabilirsin.",
                                color = Color(0xFFFFCA28),
                                fontSize = 12.sp
                            )
                        }
                    }

                    OutlinedTextField(
                        value = customName,
                        onValueChange = { customName = it },
                        enabled = !isExporting,
                        singleLine = true,
                        label = { Text("Paket adı") },
                        supportingText = {
                            Text(
                                text = "Çıktı: ${PdfNotePackageEngine.buildPackageFileName(customName)}",
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        modifier = Modifier.fillMaxWidth()
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color.White.copy(alpha = 0.05f))
                            .clickable(enabled = !isExporting) { includeSourcePdf = !includeSourcePdf }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(
                                text = "Kaynak PDF'i de pakete dahil et",
                                color = Color.White,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium
                            )
                            val sizeNote = sourcePdfSizeBytes?.let {
                                " (~${PdfNotePackageEngine.formatByteSize(it)})"
                            } ?: ""
                            Text(
                                text = if (includeSourcePdf) {
                                    "Tek dosyada tam yedek$sizeNote — başka cihazda tek adımda açılır"
                                } else {
                                    "Kapalıyken yalnızca notlar paketlenir (çok hafif)$sizeNote"
                                },
                                color = Color(0xFF9E9EA8),
                                fontSize = 11.sp
                            )
                        }
                        Switch(
                            checked = includeSourcePdf,
                            enabled = !isExporting,
                            onCheckedChange = { includeSourcePdf = it }
                        )
                    }

                    if (errorText != null) {
                        Text(errorText!!, color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
                    }

                    if (isExporting) {
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(5.dp)
                                .clip(RoundedCornerShape(3.dp))
                        )
                        Text(
                            text = if (includeSourcePdf) "Notlar ve kaynak PDF paketleniyor..." else "Not paketi oluşturuluyor...",
                            color = Color(0xFFB4B4BE),
                            fontSize = 12.sp
                        )
                    }
                }
            }
        },
        confirmButton = {
            val finished = result
            if (finished != null) {
                Button(
                    onClick = {
                        val ok = PdfNotePackageEngine.sharePackageUri(
                            context = context,
                            uri = finished.uri,
                            fallbackFile = finished.fallbackFile,
                            title = finished.fileName
                        )
                        if (!ok) {
                            Toast.makeText(context, "Paylaşım uygulaması başlatılamadı.", Toast.LENGTH_SHORT).show()
                        }
                    }
                ) {
                    Text("Paylaş")
                }
            } else {
                val canExport = !isExporting && (includeSourcePdf || summary?.hasAnyLayerContent == true)
                Button(
                    enabled = canExport,
                    onClick = {
                        errorText = null
                        isExporting = true
                        scope.launch {
                            runCatching {
                                PdfNotePackageEngine.exportPackageToDownloads(
                                    context = context,
                                    sourceUri = sourceUri,
                                    sourceTitle = sourceTitle,
                                    knownPageCount = knownPageCount,
                                    includeSourcePdf = includeSourcePdf,
                                    customBaseName = customName,
                                    annotationsOverride = liveAnnotations,
                                    ghostSheetsOverride = liveGhostSheets,
                                    bookmarksOverride = liveBookmarks,
                                    marginsOverride = liveMargins
                                )
                            }.onSuccess { res ->
                                isExporting = false
                                result = res
                            }.onFailure { err ->
                                isExporting = false
                                errorText = err.localizedMessage ?: "Paket oluşturulamadı."
                            }
                        }
                    }
                ) {
                    Text("Paketi Oluştur")
                }
            }
        },
        dismissButton = {
            if (!isExporting) {
                TextButton(onClick = onDismiss) { Text("Kapat") }
            }
        }
    )
}

@Composable
fun ImportNotePackageDialog(
    packageUri: Uri,
    targetPdfUri: Uri,
    targetPdfPageCount: Int,
    annotationState: PdfAnnotationState,
    ghostSheetState: PdfGhostSheetState,
    bookmarkState: PageBookmarkState,
    marginState: PageMarginState,
    onImported: (NotePackageImportResult) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var inspection by remember { mutableStateOf<NotePackageInspection?>(null) }
    var inspectError by remember { mutableStateOf<String?>(null) }
    var selectedMode by remember { mutableStateOf(NotePackageImportMode.MERGE) }
    var isImporting by remember { mutableStateOf(false) }
    var importError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(packageUri, targetPdfUri, targetPdfPageCount) {
        inspection = null
        inspectError = null
        runCatching {
            val targetId = PdfNotePackageEngine.computePdfSourceIdentity(context, targetPdfUri, targetPdfPageCount)
            PdfNotePackageEngine.inspectPackageUri(
                context = context,
                packageUri = packageUri,
                targetPageCount = targetPdfPageCount.takeIf { it > 0 } ?: targetId?.pageCount,
                targetPdfSha256 = targetId?.sha256
            )
        }.onSuccess {
            inspection = it
        }.onFailure { err ->
            inspectError = err.localizedMessage ?: "Paket dosyası incelenemedi."
        }
    }

    AlertDialog(
        onDismissRequest = { if (!isImporting) onDismiss() },
        containerColor = Color(0xFF1C1D24),
        titleContentColor = Color.White,
        title = {
            Text(
                text = "Not Paketi İçe Aktar",
                fontWeight = FontWeight.Bold,
                fontSize = 18.sp
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                val err = inspectError
                val info = inspection
                when {
                    err != null -> {
                        Text(err, color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
                    }
                    info == null -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                            Text("Paket doğrulanıyor ve önizleniyor...", color = Color(0xFFB4B4BE), fontSize = 13.sp)
                        }
                    }
                    else -> {
                        PackagePreviewHeader(inspection = info)
                        CompatibilityBanner(compatibility = info.compatibility)
                        PackageLayerSummaryChips(summary = info.actualSummary)

                        HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
                        Text(
                            text = "İçe Aktarma Modu",
                            color = Color.White,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 13.sp
                        )
                        ImportModeSelector(
                            selectedMode = selectedMode,
                            enabled = !isImporting,
                            onSelect = { selectedMode = it }
                        )

                        if (selectedMode == NotePackageImportMode.REPLACE) {
                            ReplaceIrreversibleWarningBanner()
                        }

                        if (importError != null) {
                            Text(importError!!, color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
                        }

                        if (isImporting) {
                            LinearProgressIndicator(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(5.dp)
                                    .clip(RoundedCornerShape(3.dp))
                            )
                            Text("Katmanlar ve görseller içe aktarılıyor...", color = Color(0xFFB4B4BE), fontSize = 12.sp)
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (inspection != null && inspectError == null) {
                Button(
                    enabled = !isImporting,
                    colors = if (selectedMode == NotePackageImportMode.REPLACE) {
                        ButtonDefaults.buttonColors(containerColor = Color(0xFFD32F2F))
                    } else {
                        ButtonDefaults.buttonColors()
                    },
                    onClick = {
                        importError = null
                        isImporting = true
                        // Debounce yarışını engellemek için mevcut canlı snapshot'ları al ve bekleyen kayıtları iptal et
                        val curAnn = annotationState.snapshot()
                        val curGhost = ghostSheetState.snapshot()
                        val curBm = bookmarkState.snapshot()
                        val curMargin = marginState.snapshot()
                        annotationState.cancelPendingSave()
                        ghostSheetState.cancelPendingSave()
                        bookmarkState.cancelPendingSave()
                        marginState.cancelPendingSave()

                        scope.launch {
                            runCatching {
                                PdfNotePackageEngine.importPackageUri(
                                    context = context,
                                    packageUri = packageUri,
                                    targetUriString = targetPdfUri.toString(),
                                    targetPageCount = targetPdfPageCount.takeIf { it > 0 },
                                    mode = selectedMode,
                                    existingAnnotationsOverride = curAnn,
                                    existingGhostSheetsOverride = curGhost,
                                    existingBookmarksOverride = curBm,
                                    existingMarginsOverride = curMargin
                                )
                            }.onSuccess { result ->
                                // 4 canlı state'i anında güncelle (undo/redo sıfırlanır)
                                annotationState.applyImportedSnapshot(result.finalAnnotations, persistNow = false)
                                ghostSheetState.applyImportedSnapshot(result.finalGhostSheets, persistNow = false)
                                bookmarkState.applyImportedSnapshot(result.finalBookmarks, alreadyPersisted = true)
                                marginState.applyImportedSnapshot(result.finalMargins, alreadyPersisted = true)
                                isImporting = false
                                onImported(result)
                            }.onFailure { err ->
                                isImporting = false
                                importError = err.localizedMessage ?: "Not paketi içe aktarılamadı."
                            }
                        }
                    }
                ) {
                    Text(
                        text = if (selectedMode == NotePackageImportMode.REPLACE) "Üzerine Yaz" else "Birleştir",
                        color = Color.White
                    )
                }
            }
        },
        dismissButton = {
            if (!isImporting) {
                TextButton(onClick = onDismiss) { Text("İptal") }
            }
        }
    )
}

@Composable
fun StandalonePackageImportDialog(
    recentPdfs: List<RecentPdf>,
    initialPackageUri: Uri? = null,
    onOpenPdfWithNotes: (uri: Uri, title: String) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var packageUri by remember(initialPackageUri) { mutableStateOf(initialPackageUri) }
    var inspection by remember { mutableStateOf<NotePackageInspection?>(null) }
    var inspectError by remember { mutableStateOf<String?>(null) }
    var selectedTargetUri by remember { mutableStateOf<Uri?>(null) }
    var selectedTargetTitle by remember { mutableStateOf("") }
    var targetCompatibility by remember { mutableStateOf<NotePackageCompatibility?>(null) }
    var selectedMode by remember { mutableStateOf(NotePackageImportMode.MERGE) }
    var existingTargetHasNotes by remember { mutableStateOf(false) }
    var isImporting by remember { mutableStateOf(false) }
    var importError by remember { mutableStateOf<String?>(null) }

    val packagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            packageUri = uri
            selectedTargetUri = null
            selectedTargetTitle = ""
            targetCompatibility = null
            importError = null
        }
    }

    val targetPdfPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: SecurityException) {}
            selectedTargetUri = uri
            selectedTargetTitle = resolveDisplayName(context, uri)
            importError = null
        }
    }

    LaunchedEffect(packageUri) {
        val uri = packageUri ?: return@LaunchedEffect
        inspection = null
        inspectError = null
        existingTargetHasNotes = false
        runCatching {
            PdfNotePackageEngine.inspectPackageUri(context, uri)
        }.onSuccess { info ->
            inspection = info
            if (info.hasSourcePdfEntry && !info.manifest.sourcePdfSha256.isNullOrBlank()) {
                val importedFile = File(
                    File(context.applicationContext.filesDir, IMPORTED_PDFS_DIR_NAME),
                    "${info.manifest.sourcePdfSha256}.pdf"
                )
                if (importedFile.exists()) {
                    val diskSummary = PdfNotePackageEngine.loadDiskSummaryForUri(
                        context,
                        Uri.fromFile(importedFile).toString()
                    )
                    existingTargetHasNotes = diskSummary.hasAnyLayerContent
                }
            }
        }.onFailure { err ->
            inspectError = err.localizedMessage ?: "Paket okunamadı."
        }
    }

    LaunchedEffect(inspection, selectedTargetUri) {
        val info = inspection ?: return@LaunchedEffect
        val target = selectedTargetUri ?: return@LaunchedEffect
        if (info.hasSourcePdfEntry) return@LaunchedEffect
        val targetId = PdfNotePackageEngine.computePdfSourceIdentity(context, target)
        targetCompatibility = PdfNotePackageEngine.evaluateCompatibility(
            manifest = info.manifest,
            referencedPages = info.referencedPageIndices,
            targetPageCount = targetId?.pageCount,
            targetPdfSha256 = targetId?.sha256
        )
        val diskSummary = PdfNotePackageEngine.loadDiskSummaryForUri(context, target.toString())
        existingTargetHasNotes = diskSummary.hasAnyLayerContent
    }

    AlertDialog(
        onDismissRequest = { if (!isImporting) onDismiss() },
        containerColor = Color(0xFF1C1D24),
        titleContentColor = Color.White,
        title = {
            Text(
                text = "Not Paketi Aç / İçe Aktar",
                fontWeight = FontWeight.Bold,
                fontSize = 18.sp
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (packageUri == null) {
                    Text(
                        text = "Cihazından bir uPDF Not Paketi (.updfpkg.zip) seç. Paket içinde kaynak PDF varsa doğrudan PDF ve tüm notlarıyla birlikte tek adımda açılır; yalnızca notlar varsa hedef PDF'i seçerek aktarabilirsin.",
                        color = Color(0xFFB4B4BE),
                        fontSize = 13.sp
                    )
                    OutlinedButton(
                        onClick = { packagePicker.launch(NOTE_PACKAGE_PICKER_MIME_TYPES) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("📦 Not Paketi Seç (.updfpkg.zip)")
                    }
                } else {
                    val err = inspectError
                    val info = inspection
                    when {
                        err != null -> {
                            Text(err, color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
                            OutlinedButton(
                                onClick = { packagePicker.launch(NOTE_PACKAGE_PICKER_MIME_TYPES) },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("Başka Paket Seç")
                            }
                        }
                        info == null -> {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                                Text("Paket inceleniyor...", color = Color(0xFFB4B4BE), fontSize = 13.sp)
                            }
                        }
                        else -> {
                            PackagePreviewHeader(inspection = info)
                            PackageLayerSummaryChips(summary = info.actualSummary)

                            if (info.hasSourcePdfEntry) {
                                Surface(
                                    color = Color(0xFF173124),
                                    border = BorderStroke(1.dp, Color(0xFF4CAF50).copy(alpha = 0.5f)),
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = "✓ Bu paket kaynak PDF dosyasını içeriyor (${PdfNotePackageEngine.formatByteSize(info.sourcePdfEntrySizeBytes)}). PDF ve tüm notlar tek adımda içeri alınıp açılacak.",
                                        color = Color(0xFF9BE6B4),
                                        fontSize = 12.sp,
                                        modifier = Modifier.padding(10.dp)
                                    )
                                }
                            } else {
                                Surface(
                                    color = Color(0xFF2B2518),
                                    border = BorderStroke(1.dp, Color(0xFFFFB300).copy(alpha = 0.45f)),
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = "Bu paket yalnızca notları içeriyor (kaynak PDF dahil değil). Notların uygulanacağı hedef PDF'i aşağıdan seç.",
                                        color = Color(0xFFFFE082),
                                        fontSize = 12.sp,
                                        modifier = Modifier.padding(10.dp)
                                    )
                                }

                                OutlinedButton(
                                    enabled = !isImporting,
                                    onClick = { targetPdfPicker.launch(arrayOf("application/pdf")) },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = if (selectedTargetUri != null) {
                                            "Hedef PDF: $selectedTargetTitle"
                                        } else {
                                            "Cihazdan Hedef PDF Seç"
                                        },
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }

                                if (recentPdfs.isNotEmpty()) {
                                    Text(
                                        text = "veya Son Açılan PDF'lerden Seç:",
                                        color = Color(0xFF9E9EA8),
                                        fontSize = 11.sp
                                    )
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(max = 140.dp)
                                            .verticalScroll(rememberScrollState()),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        recentPdfs.take(8).forEach { recent ->
                                            val isSelected = selectedTargetUri?.toString() == recent.uriString
                                            Surface(
                                                color = if (isSelected) Color(0xFF263449) else Color.White.copy(alpha = 0.05f),
                                                border = BorderStroke(
                                                    1.dp,
                                                    if (isSelected) Color(0xFF40C4FF) else Color.White.copy(alpha = 0.08f)
                                                ),
                                                shape = RoundedCornerShape(10.dp),
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clip(RoundedCornerShape(10.dp))
                                                    .clickable(enabled = !isImporting) {
                                                        selectedTargetUri = Uri.parse(recent.uriString)
                                                        selectedTargetTitle = recent.title
                                                    }
                                            ) {
                                                Row(
                                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.SpaceBetween
                                                ) {
                                                    Text(
                                                        text = recent.title,
                                                        color = Color.White,
                                                        fontSize = 12.sp,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                        modifier = Modifier.weight(1f)
                                                    )
                                                    if (recent.pageCount > 0) {
                                                        Spacer(modifier = Modifier.width(8.dp))
                                                        Text(
                                                            text = "${recent.pageCount} s.",
                                                            color = Color(0xFF9E9EA8),
                                                            fontSize = 11.sp
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }

                                targetCompatibility?.let { comp ->
                                    CompatibilityBanner(compatibility = comp)
                                }
                            }

                            if (existingTargetHasNotes || !info.hasSourcePdfEntry) {
                                HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
                                ImportModeSelector(
                                    selectedMode = selectedMode,
                                    enabled = !isImporting,
                                    onSelect = { selectedMode = it }
                                )
                                if (selectedMode == NotePackageImportMode.REPLACE) {
                                    ReplaceIrreversibleWarningBanner()
                                }
                            }

                            if (importError != null) {
                                Text(importError!!, color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
                            }
                            if (isImporting) {
                                LinearProgressIndicator(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(5.dp)
                                        .clip(RoundedCornerShape(3.dp))
                                )
                                Text("İçeri alınıyor...", color = Color(0xFFB4B4BE), fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            val info = inspection
            val pkgUri = packageUri
            if (info != null && pkgUri != null && inspectError == null) {
                val canProceed = !isImporting && (info.hasSourcePdfEntry || selectedTargetUri != null)
                Button(
                    enabled = canProceed,
                    colors = if (selectedMode == NotePackageImportMode.REPLACE && (existingTargetHasNotes || !info.hasSourcePdfEntry)) {
                        ButtonDefaults.buttonColors(containerColor = Color(0xFFD32F2F))
                    } else {
                        ButtonDefaults.buttonColors()
                    },
                    onClick = {
                        importError = null
                        isImporting = true
                        scope.launch {
                            runCatching {
                                if (info.hasSourcePdfEntry) {
                                    val res = PdfNotePackageEngine.importStandalonePackageUri(
                                        context = context,
                                        packageUri = pkgUri,
                                        mode = if (existingTargetHasNotes) selectedMode else NotePackageImportMode.REPLACE
                                    )
                                    val pdfFile = res.importedSourcePdfFile
                                        ?: throw IllegalStateException("Kaynak PDF çıkarılamadı.")
                                    Uri.fromFile(pdfFile) to res.manifest.documentTitle.ifBlank { "İçe Aktarılan Belge" }
                                } else {
                                    val tgt = selectedTargetUri
                                        ?: throw IllegalStateException("Önce hedef PDF seçmelisin.")
                                    val tgtId = PdfNotePackageEngine.computePdfSourceIdentity(context, tgt)
                                    PdfNotePackageEngine.importPackageUri(
                                        context = context,
                                        packageUri = pkgUri,
                                        targetUriString = tgt.toString(),
                                        targetPageCount = tgtId?.pageCount,
                                        mode = selectedMode
                                    )
                                    tgt to selectedTargetTitle.ifBlank { info.manifest.documentTitle }
                                }
                            }.onSuccess { (openUri, openTitle) ->
                                isImporting = false
                                onOpenPdfWithNotes(openUri, openTitle)
                            }.onFailure { err ->
                                isImporting = false
                                importError = err.localizedMessage ?: "Paket içeri alınamadı."
                            }
                        }
                    }
                ) {
                    Text(
                        text = if (info.hasSourcePdfEntry) "İçeri Al ve Aç" else "Notları Aktar ve Aç",
                        color = Color.White
                    )
                }
            }
        },
        dismissButton = {
            if (!isImporting) {
                TextButton(onClick = onDismiss) { Text("Kapat") }
            }
        }
    )
}

@Composable
private fun PackagePreviewHeader(inspection: NotePackageInspection) {
    val manifest = inspection.manifest
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = manifest.documentTitle.ifBlank { "Adsız Belge" },
            color = Color.White,
            fontWeight = FontWeight.Bold,
            fontSize = 15.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        val metaLine = buildString {
            if (manifest.pageCount > 0) append("${manifest.pageCount} sayfa")
            val dateStr = PdfNotePackageEngine.formatDateShort(manifest.createdAtMs)
            if (dateStr.isNotEmpty()) {
                if (isNotEmpty()) append(" • ")
                append(dateStr)
            }
            if (inspection.hasSourcePdfEntry) {
                if (isNotEmpty()) append(" • ")
                append("PDF dahil")
            }
        }
        if (metaLine.isNotEmpty()) {
            Text(metaLine, color = Color(0xFF9E9EA8), fontSize = 12.sp)
        }
    }
}

@Composable
private fun CompatibilityBanner(compatibility: NotePackageCompatibility) {
    val (bg, border, textColor, icon) = when (compatibility.status) {
        PackageCompatibilityStatus.EXACT_SHA256_MATCH ->
            QuadColor(Color(0xFF173124), Color(0xFF4CAF50), Color(0xFF9BE6B4), "✓")
        PackageCompatibilityStatus.PAGE_COUNT_MISMATCH ->
            QuadColor(Color(0xFF3A1D20), Color(0xFFEF5350), Color(0xFFFFB4B4), "⚠")
        PackageCompatibilityStatus.PAGE_COUNT_MATCH_DIFFERENT_HASH,
        PackageCompatibilityStatus.PAGE_COUNT_MATCH_NO_HASH ->
            QuadColor(Color(0xFF2E2718), Color(0xFFFFB300), Color(0xFFFFE082), "ℹ")
        PackageCompatibilityStatus.UNKNOWN_TARGET ->
            QuadColor(Color(0xFF222530), Color(0xFF64B5F6), Color(0xFFBBDEFB), "ℹ")
    }
    Surface(
        color = bg,
        border = BorderStroke(1.dp, border.copy(alpha = 0.55f)),
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.Top
        ) {
            Text(icon, color = textColor, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            Text(compatibility.message, color = textColor, fontSize = 12.sp)
        }
    }
}

private data class QuadColor(
    val bg: Color,
    val border: Color,
    val text: Color,
    val icon: String
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PackageLayerSummaryChips(summary: NotePackageSummary) {
    val badges = buildList {
        if (summary.strokeCount > 0) add("✎ ${summary.strokeCount} çizim")
        if (summary.textNoteCount > 0) add("T ${summary.textNoteCount} metin")
        if (summary.imageNoteCount > 0) add("🖼 ${summary.imageNoteCount} görsel")
        if (summary.studyTapeCount > 0) add("▬ ${summary.studyTapeCount} bant")
        if (summary.ghostSheetPageCount > 0) add("👻 ${summary.ghostSheetPageCount} yaprak")
        if (summary.bookmarkCount > 0) add("🔖 ${summary.bookmarkCount} yer imi")
        if (summary.hasPageMargins) add("⬚ Kenar boşluğu")
    }
    if (badges.isEmpty()) {
        Text(
            text = "Kayıtlı not katmanı bulunamadı.",
            color = Color(0xFF9E9EA8),
            fontSize = 12.sp
        )
        return
    }
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        badges.forEach { label ->
            Surface(
                color = Color.White.copy(alpha = 0.08f),
                shape = RoundedCornerShape(8.dp)
            ) {
                Text(
                    text = label,
                    color = Color(0xFFE2E2EC),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
        }
    }
}

@Composable
private fun ImportModeSelector(
    selectedMode: NotePackageImportMode,
    enabled: Boolean,
    onSelect: (NotePackageImportMode) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        NotePackageImportMode.entries.forEach { mode ->
            val selected = selectedMode == mode
            val borderColor = when {
                selected && mode == NotePackageImportMode.REPLACE -> Color(0xFFEF5350)
                selected -> Color(0xFF40C4FF)
                else -> Color.White.copy(alpha = 0.12f)
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .border(1.dp, borderColor, RoundedCornerShape(12.dp))
                    .background(if (selected) borderColor.copy(alpha = 0.12f) else Color.Transparent)
                    .clickable(enabled = enabled) { onSelect(mode) }
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.Top
            ) {
                RadioButton(
                    selected = selected,
                    enabled = enabled,
                    onClick = { onSelect(mode) }
                )
                Column(modifier = Modifier.padding(top = 6.dp, end = 4.dp)) {
                    Text(
                        text = mode.label,
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp
                    )
                    Text(
                        text = mode.description,
                        color = Color(0xFFA8A8B6),
                        fontSize = 11.sp
                    )
                }
            }
        }
    }
}

@Composable
private fun ReplaceIrreversibleWarningBanner() {
    Surface(
        color = Color(0xFF3E191B),
        border = BorderStroke(1.dp, Color(0xFFEF5350)),
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            text = "⚠ Dikkat: Üzerine Yaz seçildiğinde mevcut tüm çizim, metin, görsel, çalışma bandı, hayalet yaprak, yer imi ve kenar boşlukları kalıcı olarak değiştirilir. Bu işlem Geri Al (Undo) ile geri alınamaz.",
            color = Color(0xFFFFB4B4),
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(10.dp)
        )
    }
}
