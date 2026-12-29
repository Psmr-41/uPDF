package com.example.tippdf

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean

// =========================================================================
// 1. Ortak SHA-256 Yardımcı Fonksiyonu
// =========================================================================

internal fun sha256Hex(input: String): String {
    val digest = MessageDigest.getInstance("SHA-256")
        .digest(input.toByteArray(Charsets.UTF_8))
    val sb = StringBuilder(digest.size * 2)
    for (b in digest) {
        sb.append(String.format("%02x", b))
    }
    return sb.toString()
}

// =========================================================================
// 2. Saf Kotlin, Sıkı Doğrulamalı JSON Codec (Android & JVM Birim Test Uyumlu)
// =========================================================================

internal object SimpleJsonCodec {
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
                if (value.isFinite()) sb.append(value.toString()) else sb.append("0.0")
            }
            is Double -> {
                if (value.isFinite()) sb.append(value.toString()) else sb.append("0.0")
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

    /**
     * Sıkı RFC 8259 uyumlu JSON ayrıştırıcı.
     * Geçersiz sözdizimi, kapanmamış dize/nesne/dizi, geçersiz kaçış dizisi,
     * bozuk sayı veya kök değer sonrası artık karakterlerde [IllegalArgumentException] fırlatır.
     */
    fun decodeStrict(raw: String): Any? = StrictParser(raw).parseRoot()

    fun decode(raw: String): Any? = decodeStrict(raw)

    private class StrictParser(private val src: String) {
        private var pos = 0

        fun parseRoot(): Any? {
            skipWs()
            if (pos >= src.length) {
                throw IllegalArgumentException("Boş JSON girdisi")
            }
            val result = parseValue()
            skipWs()
            if (pos != src.length) {
                throw IllegalArgumentException("JSON kök değerinden sonra beklenmeyen karakter (konum=$pos)")
            }
            return result
        }

        private fun skipWs() {
            while (pos < src.length) {
                when (src[pos]) {
                    ' ', '\t', '\r', '\n' -> pos++
                    else -> return
                }
            }
        }

        private fun parseValue(): Any? {
            skipWs()
            if (pos >= src.length) {
                throw IllegalArgumentException("Beklenmeyen JSON sonu (konum=$pos)")
            }
            return when (src[pos]) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> parseString()
                't' -> parseLiteral("true", true)
                'f' -> parseLiteral("false", false)
                'n' -> parseLiteral("null", null)
                '-', in '0'..'9' -> parseNumber()
                else -> throw IllegalArgumentException("Beklenmeyen karakter '${src[pos]}' (konum=$pos)")
            }
        }

        private fun parseObject(): Map<String, Any?> {
            pos++ // '{'
            val map = LinkedHashMap<String, Any?>()
            skipWs()
            if (pos >= src.length) {
                throw IllegalArgumentException("Kapanmamış JSON nesnesi")
            }
            if (src[pos] == '}') {
                pos++
                return map
            }
            while (true) {
                skipWs()
                if (pos >= src.length || src[pos] != '"') {
                    throw IllegalArgumentException("JSON nesne anahtarı bekleniyordu (konum=$pos)")
                }
                val key = parseString()
                skipWs()
                if (pos >= src.length || src[pos] != ':') {
                    throw IllegalArgumentException("JSON nesne anahtarı sonrası ':' bekleniyordu (konum=$pos)")
                }
                pos++
                val value = parseValue()
                map[key] = value
                skipWs()
                if (pos >= src.length) {
                    throw IllegalArgumentException("Kapanmamış JSON nesnesi")
                }
                when (src[pos]) {
                    ',' -> pos++
                    '}' -> {
                        pos++
                        return map
                    }
                    else -> throw IllegalArgumentException("JSON nesnesinde ',' veya '}' bekleniyordu (konum=$pos)")
                }
            }
        }

        private fun parseArray(): List<Any?> {
            pos++ // '['
            val list = ArrayList<Any?>()
            skipWs()
            if (pos >= src.length) {
                throw IllegalArgumentException("Kapanmamış JSON dizisi")
            }
            if (src[pos] == ']') {
                pos++
                return list
            }
            while (true) {
                list.add(parseValue())
                skipWs()
                if (pos >= src.length) {
                    throw IllegalArgumentException("Kapanmamış JSON dizisi")
                }
                when (src[pos]) {
                    ',' -> pos++
                    ']' -> {
                        pos++
                        return list
                    }
                    else -> throw IllegalArgumentException("JSON dizisinde ',' veya ']' bekleniyordu (konum=$pos)")
                }
            }
        }

        private fun parseString(): String {
            pos++ // opening '"'
            val sb = StringBuilder()
            while (pos < src.length) {
                val ch = src[pos++]
                when {
                    ch == '"' -> return sb.toString()
                    ch == '\\' -> {
                        if (pos >= src.length) {
                            throw IllegalArgumentException("Eksik kaçış dizisi")
                        }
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
                                if (pos + 4 > src.length) {
                                    throw IllegalArgumentException("Eksik \\uXXXX kaçış dizisi")
                                }
                                val hex = src.substring(pos, pos + 4)
                                if (!hex.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) {
                                    throw IllegalArgumentException("Geçersiz \\uXXXX kaçış dizisi: $hex")
                                }
                                val code = hex.toInt(16)
                                sb.append(code.toChar())
                                pos += 4
                            }
                            else -> throw IllegalArgumentException("Desteklenmeyen kaçış dizisi '\\$esc'")
                        }
                    }
                    ch.code < 0x20 -> {
                        throw IllegalArgumentException("JSON dizesinde kaçırılmamış kontrol karakteri (kod=${ch.code})")
                    }
                    else -> sb.append(ch)
                }
            }
            throw IllegalArgumentException("Kapanmamış JSON dizesi")
        }

        private fun parseLiteral(expected: String, value: Any?): Any? {
            if (src.startsWith(expected, pos)) {
                pos += expected.length
                return value
            }
            throw IllegalArgumentException("Geçersiz JSON sabiti (konum=$pos)")
        }

        private fun parseNumber(): Number {
            val start = pos
            var isFloat = false

            if (pos < src.length && src[pos] == '-') pos++
            if (pos >= src.length) {
                throw IllegalArgumentException("Eksik sayı (konum=$start)")
            }

            if (src[pos] == '0') {
                pos++
                if (pos < src.length && src[pos].isDigit()) {
                    throw IllegalArgumentException("Sayıda geçersiz baştaki sıfır (konum=$start)")
                }
            } else if (src[pos] in '1'..'9') {
                while (pos < src.length && src[pos].isDigit()) pos++
            } else {
                throw IllegalArgumentException("Geçersiz sayı başlangıcı (konum=$start)")
            }

            if (pos < src.length && src[pos] == '.') {
                isFloat = true
                pos++
                val fracStart = pos
                while (pos < src.length && src[pos].isDigit()) pos++
                if (pos == fracStart) {
                    throw IllegalArgumentException("Ondalık noktadan sonra rakam bekleniyordu (konum=$start)")
                }
            }

            if (pos < src.length && (src[pos] == 'e' || src[pos] == 'E')) {
                isFloat = true
                pos++
                if (pos < src.length && (src[pos] == '+' || src[pos] == '-')) pos++
                val expStart = pos
                while (pos < src.length && src[pos].isDigit()) pos++
                if (pos == expStart) {
                    throw IllegalArgumentException("Üs işaretinden sonra rakam bekleniyordu (konum=$start)")
                }
            }

            val token = src.substring(start, pos)
            return if (isFloat) {
                val d = token.toDoubleOrNull()
                    ?: throw IllegalArgumentException("Geçersiz ondalık sayı: $token")
                if (!d.isFinite()) {
                    throw IllegalArgumentException("Sonlu olmayan sayı: $token")
                }
                d
            } else {
                token.toLongOrNull() ?: run {
                    val d = token.toDoubleOrNull()
                        ?: throw IllegalArgumentException("Geçersiz tam sayı: $token")
                    if (!d.isFinite()) throw IllegalArgumentException("Sonlu olmayan sayı: $token")
                    d
                }
            }
        }
    }
}

internal fun Map<String, Any?>.jsonStr(key: String, default: String): String =
    (this[key] as? String) ?: default

internal fun Map<String, Any?>.jsonLong(key: String, default: Long): Long =
    (this[key] as? Number)?.toLong() ?: default

internal fun Map<String, Any?>.jsonInt(key: String, default: Int): Int =
    (this[key] as? Number)?.toInt() ?: default

internal fun Map<String, Any?>.jsonFloat(key: String, default: Float): Float =
    (this[key] as? Number)?.toFloat() ?: default

internal fun Map<String, Any?>.jsonBool(key: String, default: Boolean): Boolean =
    (this[key] as? Boolean) ?: default

// =========================================================================
// 3. pdf_overlay_images/ Yetim Görsel Disk Temizleyici (Fail-Closed GC)
// =========================================================================

data class OverlayImageGcResult(
    val executed: Boolean,
    val abortedReason: String? = null,
    val scannedImageCount: Int = 0,
    val referencedCount: Int = 0,
    val deletedCount: Int = 0,
    val skippedRecentCount: Int = 0,
    val skippedUnknownAgeCount: Int = 0
)

object OverlayImageGarbageCollector {
    const val OVERLAY_IMAGES_DIR_NAME = "pdf_overlay_images"
    const val ANNOTATIONS_DIR_NAME = "pdf_annotations"
    const val NOTEBOOKS_DIR_NAME = "infinite_notebooks"
    const val GHOST_SHEETS_DIR_NAME = "pdf_ghost_sheets"
    const val DEFAULT_MIN_AGE_MS = 10L * 60L * 1000L

    private val coldStartRan = AtomicBoolean(false)

    suspend fun runOnColdStartOnce(context: Context): OverlayImageGcResult {
        if (!coldStartRan.compareAndSet(false, true)) {
            return OverlayImageGcResult(executed = false, abortedReason = "already_ran")
        }
        val filesDir = context.applicationContext.filesDir
        return withContext(Dispatchers.IO) {
            runCatching { collect(filesDir = filesDir) }
                .getOrElse { err ->
                    OverlayImageGcResult(
                        executed = false,
                        abortedReason = "unexpected_error:${err.javaClass.simpleName}"
                    )
                }
        }
    }

    /**
     * Tüm kalıcı kayıt dizinlerini (`pdf_annotations/`, `infinite_notebooks/`, `pdf_ghost_sheets/`)
     * tarayarak hiçbir aktif kayıtta referans edilmeyen ve güvenli yaş eşiğini geçmiş
     * `pdf_overlay_images/` dosyalarını temizler.
     *
     * Fail-closed kuralı: Kaynak dizinlerden herhangi birinde okunamayan/bozuk/0-byte `.json`
     * veya aktif `.tmp` dosyası tespit edilirse hiçbir görsel silinmeden işlem iptal edilir.
     */
    fun collect(
        filesDir: File,
        minAgeMs: Long = DEFAULT_MIN_AGE_MS,
        nowMs: Long = System.currentTimeMillis()
    ): OverlayImageGcResult {
        val imagesDir = File(filesDir, OVERLAY_IMAGES_DIR_NAME)
        if (!imagesDir.exists() || !imagesDir.isDirectory) {
            return OverlayImageGcResult(executed = true)
        }
        val imageFiles = imagesDir.listFiles()?.filter { it.isFile }
            ?: return OverlayImageGcResult(
                executed = false,
                abortedReason = "cannot_list:$OVERLAY_IMAGES_DIR_NAME"
            )
        if (imageFiles.isEmpty()) {
            return OverlayImageGcResult(executed = true)
        }

        val referencedCanonicalPaths = HashSet<String>()
        val referencedFileNames = HashSet<String>()

        fun recordReference(rawPath: String?) {
            if (rawPath.isNullOrBlank()) return
            val refFile = File(rawPath)
            referencedCanonicalPaths.add(safeCanonicalPath(refFile))
            val name = refFile.name
            if (name.isNotBlank()) {
                referencedFileNames.add(name)
            }
        }

        // 1. pdf_annotations/*.json (hem SHA-256 hem legacy hashCode dosyaları)
        scanDirectoryJsonFiles(
            dir = File(filesDir, ANNOTATIONS_DIR_NAME),
            dirLabel = ANNOTATIONS_DIR_NAME
        ) { file, parsed ->
            val root = parsed as? Map<*, *>
                ?: return@scanDirectoryJsonFiles "invalid_root:$ANNOTATIONS_DIR_NAME/${file.name}"
            val imagesRaw = root["images"] ?: return@scanDirectoryJsonFiles null
            val imagesByPage = imagesRaw as? Map<*, *>
                ?: return@scanDirectoryJsonFiles "invalid_images_map:$ANNOTATIONS_DIR_NAME/${file.name}"
            for ((_, pageVal) in imagesByPage) {
                val pageList = pageVal as? List<*>
                    ?: return@scanDirectoryJsonFiles "invalid_images_list:$ANNOTATIONS_DIR_NAME/${file.name}"
                for (entry in pageList) {
                    val obj = entry as? Map<*, *>
                        ?: return@scanDirectoryJsonFiles "invalid_image_entry:$ANNOTATIONS_DIR_NAME/${file.name}"
                    recordReference(obj["fp"] as? String)
                }
            }
            null
        }?.let { reason ->
            return OverlayImageGcResult(
                executed = false,
                abortedReason = reason,
                scannedImageCount = imageFiles.size
            )
        }

        // 2. infinite_notebooks/ (index.json yalnızca geçerli JSON doğrulanır; nb_*.json hem images hem slideCards[].refFp taranır)
        scanDirectoryJsonFiles(
            dir = File(filesDir, NOTEBOOKS_DIR_NAME),
            dirLabel = NOTEBOOKS_DIR_NAME
        ) { file, parsed ->
            if (file.name == "index.json") {
                if (parsed !is List<*> && parsed !is Map<*, *>) {
                    return@scanDirectoryJsonFiles "invalid_index_root:$NOTEBOOKS_DIR_NAME/index.json"
                }
                return@scanDirectoryJsonFiles null
            }

            val root = parsed as? Map<*, *>
                ?: return@scanDirectoryJsonFiles "invalid_root:$NOTEBOOKS_DIR_NAME/${file.name}"

            root["images"]?.let { imagesRaw ->
                val list = imagesRaw as? List<*>
                    ?: return@scanDirectoryJsonFiles "invalid_images_list:$NOTEBOOKS_DIR_NAME/${file.name}"
                for (entry in list) {
                    val obj = entry as? Map<*, *>
                        ?: return@scanDirectoryJsonFiles "invalid_image_entry:$NOTEBOOKS_DIR_NAME/${file.name}"
                    recordReference(obj["fp"] as? String)
                }
            }

            root["slideCards"]?.let { cardsRaw ->
                val list = cardsRaw as? List<*>
                    ?: return@scanDirectoryJsonFiles "invalid_slide_cards_list:$NOTEBOOKS_DIR_NAME/${file.name}"
                for (entry in list) {
                    val obj = entry as? Map<*, *>
                        ?: return@scanDirectoryJsonFiles "invalid_slide_card_entry:$NOTEBOOKS_DIR_NAME/${file.name}"
                    recordReference(obj["refFp"] as? String)
                }
            }
            null
        }?.let { reason ->
            return OverlayImageGcResult(
                executed = false,
                abortedReason = reason,
                scannedImageCount = imageFiles.size
            )
        }

        // 3. pdf_ghost_sheets/ghost_*.json (sheets.<pageIdx>.images[].fp)
        scanDirectoryJsonFiles(
            dir = File(filesDir, GHOST_SHEETS_DIR_NAME),
            dirLabel = GHOST_SHEETS_DIR_NAME
        ) { file, parsed ->
            val root = parsed as? Map<*, *>
                ?: return@scanDirectoryJsonFiles "invalid_root:$GHOST_SHEETS_DIR_NAME/${file.name}"
            val sheetsRaw = root["sheets"] ?: return@scanDirectoryJsonFiles null
            val sheetsByPage = sheetsRaw as? Map<*, *>
                ?: return@scanDirectoryJsonFiles "invalid_sheets_map:$GHOST_SHEETS_DIR_NAME/${file.name}"
            for ((_, rawSheet) in sheetsByPage) {
                val sheetObj = rawSheet as? Map<*, *>
                    ?: return@scanDirectoryJsonFiles "invalid_sheet_entry:$GHOST_SHEETS_DIR_NAME/${file.name}"
                val imagesRaw = sheetObj["images"] ?: continue
                val imgList = imagesRaw as? List<*>
                    ?: return@scanDirectoryJsonFiles "invalid_images_list:$GHOST_SHEETS_DIR_NAME/${file.name}"
                for (entry in imgList) {
                    val obj = entry as? Map<*, *>
                        ?: return@scanDirectoryJsonFiles "invalid_image_entry:$GHOST_SHEETS_DIR_NAME/${file.name}"
                    recordReference(obj["fp"] as? String)
                }
            }
            null
        }?.let { reason ->
            return OverlayImageGcResult(
                executed = false,
                abortedReason = reason,
                scannedImageCount = imageFiles.size
            )
        }

        val safeMinAgeMs = minAgeMs.coerceAtLeast(0L)
        var deletedCount = 0
        var skippedRecentCount = 0
        var skippedUnknownAgeCount = 0

        for (file in imageFiles) {
            val canonical = safeCanonicalPath(file)
            if (canonical in referencedCanonicalPaths || file.name in referencedFileNames) {
                continue
            }
            val lastMod = file.lastModified()
            if (lastMod <= 0L) {
                skippedUnknownAgeCount++
                continue
            }
            val ageMs = nowMs - lastMod
            if (ageMs < safeMinAgeMs) {
                skippedRecentCount++
                continue
            }
            val deleted = runCatching { file.delete() }.getOrDefault(false)
            if (deleted) deletedCount++
        }

        return OverlayImageGcResult(
            executed = true,
            scannedImageCount = imageFiles.size,
            referencedCount = referencedCanonicalPaths.size,
            deletedCount = deletedCount,
            skippedRecentCount = skippedRecentCount,
            skippedUnknownAgeCount = skippedUnknownAgeCount
        )
    }

    private fun scanDirectoryJsonFiles(
        dir: File,
        dirLabel: String,
        visitor: (File, Any?) -> String?
    ): String? {
        if (!dir.exists()) return null
        if (!dir.isDirectory) return "not_a_directory:$dirLabel"
        val entries = dir.listFiles() ?: return "cannot_list:$dirLabel"
        for (entry in entries) {
            if (!entry.isFile) continue
            if (entry.name.endsWith(".tmp", ignoreCase = true)) {
                return "active_tmp_file:$dirLabel/${entry.name}"
            }
            if (!entry.name.endsWith(".json", ignoreCase = true)) continue
            if (entry.length() <= 0L) {
                return "empty_json:$dirLabel/${entry.name}"
            }
            val rawText = runCatching { entry.readText(Charsets.UTF_8) }.getOrElse {
                return "read_error:$dirLabel/${entry.name}"
            }
            val parsed = runCatching { SimpleJsonCodec.decodeStrict(rawText) }.getOrElse {
                return "corrupt_json:$dirLabel/${entry.name}"
            }
            val error = visitor(entry, parsed)
            if (error != null) return error
        }
        return null
    }

    private fun safeCanonicalPath(file: File): String =
        runCatching { file.canonicalPath }.getOrElse { file.absolutePath }
}
