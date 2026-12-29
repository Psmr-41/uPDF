package com.example.tippdf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.io.path.createTempDirectory

class AnnotationStoreMigrationTest {

    @Test
    fun storageFileName_usesDeterministicSha256AndMatchesGhostSheetHash() {
        val uriA = "content://com.android.providers.downloads.documents/document/42"
        val uriB = "content://com.android.providers.downloads.documents/document/43"

        val shaA = AnnotationStore.storageFileName(uriA)
        val shaB = AnnotationStore.storageFileName(uriB)
        val legacyA = AnnotationStore.legacyStorageFileName(uriA)

        assertEquals(shaA, AnnotationStore.storageFileName(uriA))
        assertNotEquals(shaA, shaB)
        assertNotEquals(shaA, legacyA)

        assertTrue(shaA.startsWith("ink_"))
        assertTrue(shaA.endsWith(".json"))
        // "ink_" (4) + 64 hex + ".json" (5) = 73
        assertEquals(73, shaA.length)
        assertEquals(
            PdfGhostSheetStore.sha256Hex(uriA),
            shaA.removePrefix("ink_").removeSuffix(".json")
        )
    }

    @Test
    fun simpleJsonCodec_handlesScientificNumbersEscapesAndNonFiniteFloats() {
        val raw = """
            {
              "sciNeg": 1.2E-4,
              "sciLower": 5e-5,
              "sciPos": 1E+2,
              "negSci": -3.5e+1,
              "zero": 0,
              "escaped": "satir1\nsatir2\t\"tirnak\"\\slash\/bs\bff\fcr\r unicode:\u0041\u0131\u015f"
            }
        """.trimIndent()

        @Suppress("UNCHECKED_CAST")
        val decoded = SimpleJsonCodec.decodeStrict(raw) as Map<String, Any?>
        assertEquals(1.2e-4, (decoded["sciNeg"] as Number).toDouble(), 1e-12)
        assertEquals(5e-5, (decoded["sciLower"] as Number).toDouble(), 1e-12)
        assertEquals(100.0, (decoded["sciPos"] as Number).toDouble(), 1e-9)
        assertEquals(-35.0, (decoded["negSci"] as Number).toDouble(), 1e-9)
        assertEquals(0L, (decoded["zero"] as Number).toLong())
        assertEquals(
            "satir1\nsatir2\t\"tirnak\"\\slash/bs\bff\u000Ccr\r unicode:Aış",
            decoded["escaped"]
        )

        // NaN ve Infinity degerleri gecerli JSON olarak 0.0 yazilmali
        val nonFinitePayload = mapOf(
            "fNan" to Float.NaN,
            "fInf" to Float.POSITIVE_INFINITY,
            "fNegInf" to Float.NEGATIVE_INFINITY,
            "dNan" to Double.NaN,
            "dInf" to Double.POSITIVE_INFINITY
        )
        val encoded = SimpleJsonCodec.encode(nonFinitePayload)
        @Suppress("UNCHECKED_CAST")
        val reparsed = SimpleJsonCodec.decodeStrict(encoded) as Map<String, Any?>
        assertEquals(0.0, (reparsed["fNan"] as Number).toDouble(), 1e-9)
        assertEquals(0.0, (reparsed["fInf"] as Number).toDouble(), 1e-9)
        assertEquals(0.0, (reparsed["fNegInf"] as Number).toDouble(), 1e-9)
        assertEquals(0.0, (reparsed["dNan"] as Number).toDouble(), 1e-9)
        assertEquals(0.0, (reparsed["dInf"] as Number).toDouble(), 1e-9)
    }

    @Test
    fun simpleJsonCodec_decodeStrictRejectsMalformedJson() {
        val invalidInputs = listOf(
            "",
            "   ",
            "{",
            "{\"a\":1,}",
            "[1,2,]",
            "{\"a\":1} trailing",
            "{\"a\":\"unterminated}",
            "{\"a\":\"\\x\"}",
            "{\"a\":\"\\u123\"}",
            "{\"a\":1e+}",
            "{\"a\":01}",
            "{\"a\":1.}",
            "tru"
        )
        for (bad in invalidInputs) {
            val threw = try {
                SimpleJsonCodec.decodeStrict(bad)
                false
            } catch (_: IllegalArgumentException) {
                true
            }
            assertTrue("Bozuk JSON hata firlatmaliydi: $bad", threw)
        }
    }

    @Test
    fun loadFromDir_readsLegacyHashFileWithoutDeletingIt() {
        val tempDir = createTempDirectory("annotation_legacy_read_test").toFile()
        try {
            val uri = "file:///storage/emulated/0/Download/anatomi_ders1.pdf"
            val legacyFile = File(tempDir, AnnotationStore.legacyStorageFileName(uri))
            val shaFile = File(tempDir, AnnotationStore.storageFileName(uri))

            // Eski org.json formatinda, bilimsel gosterimli sayi ve kacisli metin iceren kayit
            legacyFile.writeText(
                """
                {
                  "v": 5,
                  "pages": {
                    "0": [
                      {"id": 101, "t": "PEN", "ps": "FOUNTAIN", "c": -16777216, "w": 5e-3, "p": [1.2E-1, 2.5E-1, 5.0e-1, 7.5e-1], "pr": [0.4, 0.85]}
                    ]
                  },
                  "texts": {
                    "0": [
                      {"id": 201, "x": 0.1, "y": 0.2, "w": 0.4, "txt": "N. medianus\n\"C6-T1\" \/ dal", "f": "builtin:serif", "fs": 0.025, "c": -1, "bg": -14474460, "b": true, "i": false, "u": true, "al": "CENTER", "rot": 5.5}
                    ]
                  },
                  "images": {
                    "0": [
                      {"id": 301, "x": 0.3, "y": 0.3, "w": 0.25, "h": 0.2, "rot": -4.0, "fp": "/tmp/sample.png", "cl": 0.05, "ct": 0.1, "cr": 0.9, "cb": 0.85, "op": 0.8}
                    ]
                  },
                  "tapes": {
                    "0": [
                      {"id": 401, "x": 0.5, "y": 0.5, "w": 0.2, "h": 0.05, "c": -256, "rot": 1.5, "op": 0.75}
                    ]
                  }
                }
                """.trimIndent(),
                Charsets.UTF_8
            )

            val loaded = AnnotationStore.loadFromDir(tempDir, uri, verifyImageFilesExist = false)
            assertEquals(1, loaded.strokesByPage[0]?.size)
            assertEquals(PenStyle.FOUNTAIN, loaded.strokesByPage[0]?.first()?.penStyle)
            assertEquals(0.005f, loaded.strokesByPage[0]!!.first().widthNorm, 1e-6f)
            assertEquals(0.12f, loaded.strokesByPage[0]!!.first().points[0].x, 1e-5f)
            assertEquals(0.85f, loaded.strokesByPage[0]!!.first().points[1].pressure, 1e-3f)

            val txt = loaded.textNotesByPage[0]!!.single()
            assertEquals("N. medianus\n\"C6-T1\" / dal", txt.text)
            assertEquals(CustomFontStore.FONT_SERIF, txt.fontId)
            assertTrue(txt.bold)
            assertTrue(txt.underline)
            assertEquals(TextAlignOption.CENTER, txt.alignment)

            val img = loaded.imageNotesByPage[0]!!.single()
            assertEquals("/tmp/sample.png", img.filePath)
            assertEquals(0.8f, img.opacity, 1e-4f)

            val tape = loaded.studyTapesByPage[0]!!.single()
            assertEquals(0.75f, tape.opacity, 1e-4f)

            // Salt okuma sirasinda eski dosya silinmemeli ve yeni dosya olusturulmamali
            assertTrue(legacyFile.exists())
            assertFalse(shaFile.exists())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun saveToDir_migratesToSha256AndDeletesLegacyAfterVerification() {
        val tempDir = createTempDirectory("annotation_migrate_save_test").toFile()
        try {
            val uri = "content://com.android.externalstorage.documents/document/primary:Dersler/Fizyoloji.pdf"
            val legacyFile = File(tempDir, AnnotationStore.legacyStorageFileName(uri))
            val shaFile = File(tempDir, AnnotationStore.storageFileName(uri))

            legacyFile.writeText("""{"v":5,"pages":{},"texts":{},"images":{},"tapes":{}}""", Charsets.UTF_8)
            assertTrue(legacyFile.exists())

            val snapshot = DocumentAnnotations(
                strokesByPage = mapOf(
                    1 to listOf(
                        InkStroke(
                            id = 11L,
                            tool = StrokeToolType.PEN,
                            penStyle = PenStyle.PENCIL,
                            colorArgb = 0xFF212121.toInt(),
                            widthNorm = 0.004f,
                            points = listOf(NormPoint(0.1f, 0.2f, 0.3f), NormPoint(0.4f, 0.5f, 0.9f))
                        )
                    )
                ),
                textNotesByPage = mapOf(
                    1 to listOf(
                        TextNoteItem(
                            id = 22L,
                            xNorm = 0.15f,
                            yNorm = 0.30f,
                            text = "Aksiyon potansiyeli"
                        )
                    )
                ),
                imageNotesByPage = mapOf(
                    1 to listOf(
                        ImageNoteItem(
                            id = 33L,
                            xNorm = 0.4f,
                            yNorm = 0.4f,
                            widthNorm = 0.3f,
                            heightNorm = 0.2f,
                            filePath = "/fake/ecg.png"
                        )
                    )
                ),
                studyTapesByPage = mapOf(
                    1 to listOf(
                        StudyTapeItem(
                            id = 44L,
                            xNorm = 0.6f,
                            yNorm = 0.6f,
                            widthNorm = 0.2f,
                            heightNorm = 0.05f,
                            colorArgb = 0xFFFFD54F.toInt()
                        )
                    )
                )
            )

            val saved = AnnotationStore.saveToDir(tempDir, uri, snapshot)
            assertTrue(saved)
            assertTrue(shaFile.exists())
            assertFalse("Yeni dosya dogrulandiktan sonra eski dosya temizlenmeli", legacyFile.exists())
            assertFalse(File(tempDir, "${shaFile.name}.tmp").exists())

            val reloaded = AnnotationStore.loadFromDir(tempDir, uri, verifyImageFilesExist = false)
            assertEquals(1, reloaded.strokesByPage[1]?.size)
            assertEquals("Aksiyon potansiyeli", reloaded.textNotesByPage[1]?.single()?.text)
            assertEquals("/fake/ecg.png", reloaded.imageNotesByPage[1]?.single()?.filePath)
            assertEquals(44L, reloaded.studyTapesByPage[1]?.single()?.id)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun saveToDir_withEmptyAnnotationsDeletesBothShaAndLegacyFiles() {
        val tempDir = createTempDirectory("annotation_empty_cleanup_test").toFile()
        try {
            val uri = "file:///test/silinecek_notlar.pdf"
            val legacyFile = File(tempDir, AnnotationStore.legacyStorageFileName(uri))
            val shaFile = File(tempDir, AnnotationStore.storageFileName(uri))

            val nonEmpty = DocumentAnnotations(
                textNotesByPage = mapOf(0 to listOf(TextNoteItem(id = 1L, xNorm = 0.1f, yNorm = 0.1f, text = "Gecici")))
            )
            legacyFile.writeText(AnnotationStore.serializeToJsonString(nonEmpty), Charsets.UTF_8)
            shaFile.writeText(AnnotationStore.serializeToJsonString(nonEmpty), Charsets.UTF_8)

            val result = AnnotationStore.saveToDir(tempDir, uri, DocumentAnnotations())
            assertTrue(result)
            assertFalse(shaFile.exists())
            assertFalse(legacyFile.exists())

            val loaded = AnnotationStore.loadFromDir(tempDir, uri, verifyImageFilesExist = false)
            assertTrue(loaded.textNotesByPage.isEmpty())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun loadFromDir_fallsBackToLegacyWhenShaFileIsCorrupted() {
        val tempDir = createTempDirectory("annotation_fallback_test").toFile()
        try {
            val uri = "file:///test/bozuk_sha.pdf"
            val legacyFile = File(tempDir, AnnotationStore.legacyStorageFileName(uri))
            val shaFile = File(tempDir, AnnotationStore.storageFileName(uri))

            val legacyDoc = DocumentAnnotations(
                textNotesByPage = mapOf(2 to listOf(TextNoteItem(id = 77L, xNorm = 0.2f, yNorm = 0.2f, text = "Eski saglam not")))
            )
            legacyFile.writeText(AnnotationStore.serializeToJsonString(legacyDoc), Charsets.UTF_8)
            shaFile.writeText("{bozuk json", Charsets.UTF_8)

            val loaded = AnnotationStore.loadFromDir(tempDir, uri, verifyImageFilesExist = false)
            assertEquals("Eski saglam not", loaded.textNotesByPage[2]?.single()?.text)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun saveToDir_preservesLegacyFileWhenTargetPathCannotBeWritten() {
        val tempDir = createTempDirectory("annotation_failed_write_test").toFile()
        try {
            val uri = "file:///test/yazma_hatasi.pdf"
            val legacyFile = File(tempDir, AnnotationStore.legacyStorageFileName(uri))
            val shaPathAsDir = File(tempDir, AnnotationStore.storageFileName(uri))

            val doc = DocumentAnnotations(
                textNotesByPage = mapOf(0 to listOf(TextNoteItem(id = 5L, xNorm = 0.1f, yNorm = 0.1f, text = "Korunmali")))
            )
            legacyFile.writeText(AnnotationStore.serializeToJsonString(doc), Charsets.UTF_8)
            // Hedef SHA dosya adini dolu bir dizin yaparak rename/copy adimini basarisizliga zorla
            shaPathAsDir.mkdirs()
            File(shaPathAsDir, "blocker.txt").writeText("block", Charsets.UTF_8)

            val saved = AnnotationStore.saveToDir(tempDir, uri, doc)
            assertFalse(saved)
            assertTrue("Yazma dogrulanamadiginda eski dosya kesinlikle korunmali", legacyFile.exists())
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
