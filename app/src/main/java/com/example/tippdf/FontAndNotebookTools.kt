package com.example.tippdf

import android.content.Context
import android.graphics.Typeface
import android.net.Uri
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.Typeface as ComposeTypeface
import kotlinx.coroutines.Dispatchers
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
// 2. Defter ve Hayalet Yaprak Kağıt Şablonları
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