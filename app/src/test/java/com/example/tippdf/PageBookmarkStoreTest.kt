package com.example.tippdf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.io.path.createTempDirectory

class PageBookmarkStoreTest {

    @Test
    fun storageFileName_usesDeterministicSha256Hex() {
        assertEquals(
            "bm_ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad.json",
            PageBookmarkStore.storageFileName("abc")
        )

        val uriA = "content://com.android.providers.downloads.documents/document/201"
        val uriB = "content://com.android.providers.downloads.documents/document/202"

        val fileA1 = PageBookmarkStore.storageFileName(uriA)
        val fileA2 = PageBookmarkStore.storageFileName(uriA)
        val fileB = PageBookmarkStore.storageFileName(uriB)

        assertEquals(fileA1, fileA2)
        assertNotEquals(fileA1, fileB)
        assertTrue(fileA1.startsWith("bm_"))
        assertTrue(fileA1.endsWith(".json"))
        // "bm_" (3) + 64 hex + ".json" (5) = 72
        assertEquals(72, fileA1.length)
        val hexPart = fileA1.removePrefix("bm_").removeSuffix(".json")
        assertTrue(hexPart.all { it in '0'..'9' || it in 'a'..'f' })
    }

    @Test
    fun jsonSerializationAndFileRoundTrip_preservesLabelsColorsAndTimestamps() {
        val tempDir = createTempDirectory("page_bookmark_roundtrip").toFile()
        try {
            val target = File(tempDir, PageBookmarkStore.storageFileName("file:///test/farmakoloji.pdf"))

            val original = DocumentBookmarks(
                mapOf(
                    0 to PageBookmark(
                        pageIndex = 0,
                        label = "Sınavda çıkar: \"ACE\" \\ blokör",
                        color = BookmarkColor.RED,
                        updatedAtMs = 1735500001000L
                    ),
                    7 to PageBookmark(
                        pageIndex = 7,
                        label = "",
                        color = BookmarkColor.AMBER,
                        updatedAtMs = 1735500002000L
                    ),
                    19 to PageBookmark(
                        pageIndex = 19,
                        label = "  Mekanizma\nözet  ",
                        color = BookmarkColor.TEAL,
                        updatedAtMs = 1735500003000L
                    )
                )
            )

            PageBookmarkStore.saveToFile(target, original)
            assertTrue(target.exists())
            assertFalse(File(tempDir, "${target.name}.tmp").exists())

            val loaded = PageBookmarkStore.loadFromFile(target)
            assertEquals(3, loaded.count)
            assertEquals(listOf(0, 7, 19), loaded.sortedPageIndices())

            val bm0 = loaded.get(0)!!
            assertEquals("Sınavda çıkar: \"ACE\" \\ blokör", bm0.label)
            assertEquals(BookmarkColor.RED, bm0.color)
            assertEquals(1735500001000L, bm0.updatedAtMs)

            val bm7 = loaded.get(7)!!
            assertEquals("", bm7.label)
            assertEquals(BookmarkColor.AMBER, bm7.color)

            val bm19 = loaded.get(19)!!
            assertEquals("Mekanizma özet", bm19.label)
            assertEquals(BookmarkColor.TEAL, bm19.color)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun updateDeleteAndEmptyCleanup_removesFileWhenNoBookmarksRemain() {
        val tempDir = createTempDirectory("page_bookmark_cleanup").toFile()
        try {
            val target = File(tempDir, PageBookmarkStore.storageFileName("file:///test/histoloji.pdf"))

            // 1. Ekleme
            val v1 = DocumentBookmarks(
                mapOf(
                    2 to PageBookmark(2, "Tekrar", BookmarkColor.BLUE, 100L),
                    5 to PageBookmark(5, "Tablo", BookmarkColor.GREEN, 200L)
                )
            )
            PageBookmarkStore.saveToFile(target, v1)
            assertTrue(target.exists())

            // 2. Güncelleme + tek kayıt silme (atomik üzerine yazma)
            val v2 = DocumentBookmarks(
                mapOf(
                    2 to PageBookmark(2, "Sınavda çıkar", BookmarkColor.PURPLE, 300L)
                )
            )
            PageBookmarkStore.saveToFile(target, v2)
            assertTrue(target.exists())
            assertFalse(File(tempDir, "${target.name}.tmp").exists())

            val reloaded = PageBookmarkStore.loadFromFile(target)
            assertEquals(1, reloaded.count)
            assertNull(reloaded.get(5))
            assertEquals("Sınavda çıkar", reloaded.get(2)?.label)
            assertEquals(BookmarkColor.PURPLE, reloaded.get(2)?.color)

            // 3. Boş belge kaydı dosyayı diskten silmeli
            PageBookmarkStore.saveToFile(target, DocumentBookmarks())
            assertFalse(target.exists())
            assertFalse(File(tempDir, "${target.name}.tmp").exists())
            assertTrue(PageBookmarkStore.loadFromFile(target).isEmpty())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun corruptOrUnknownFields_handledSafely() {
        val tempDir = createTempDirectory("page_bookmark_corrupt").toFile()
        try {
            val emptyFile = File(tempDir, "bm_empty.json").apply { writeText("") }
            assertTrue(PageBookmarkStore.loadFromFile(emptyFile).isEmpty())

            val corruptFile = File(tempDir, "bm_corrupt.json").apply { writeText("{bozuk json") }
            assertTrue(PageBookmarkStore.loadFromFile(corruptFile).isEmpty())

            val longLabel = "A".repeat(BOOKMARK_MAX_LABEL_LENGTH + 20)
            val jsonWithUnknownColor = """
                {"v":1,"bookmarks":{"-2":{"l":"Negatif","c":"RED"},"4":{"l":"$longLabel","c":"NON_EXISTENT","t":-5}}}
            """.trimIndent()
            val parsed = PageBookmarkStore.deserializeFromJsonString(jsonWithUnknownColor)

            assertEquals(1, parsed.count)
            assertNull(parsed.get(-2))
            val bm4 = parsed.get(4)!!
            assertEquals(BOOKMARK_MAX_LABEL_LENGTH, bm4.label.length)
            assertEquals(BookmarkColor.AMBER, bm4.color)
            assertEquals(0L, bm4.updatedAtMs)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun navigationAndDistinctLabels_workCorrectly() {
        val emptyDoc = DocumentBookmarks()
        assertNull(emptyDoc.nextBookmarkedPage(0))
        assertNull(emptyDoc.prevBookmarkedPage(5))
        assertTrue(emptyDoc.distinctLabelsWithCounts().isEmpty())

        val doc = DocumentBookmarks(
            mapOf(
                10 to PageBookmark(10, "Mekanizma", BookmarkColor.BLUE),
                2 to PageBookmark(2, "Sınavda çıkar", BookmarkColor.RED),
                15 to PageBookmark(15, "Sınavda çıkar", BookmarkColor.RED),
                6 to PageBookmark(6, "", BookmarkColor.AMBER)
            )
        )

        assertEquals(2, doc.nextBookmarkedPage(0))
        assertEquals(6, doc.nextBookmarkedPage(2))
        assertEquals(10, doc.nextBookmarkedPage(7))
        assertEquals(15, doc.nextBookmarkedPage(10))
        assertNull(doc.nextBookmarkedPage(15))

        assertNull(doc.prevBookmarkedPage(0))
        assertNull(doc.prevBookmarkedPage(2))
        assertEquals(2, doc.prevBookmarkedPage(6))
        assertEquals(10, doc.prevBookmarkedPage(14))
        assertEquals(15, doc.prevBookmarkedPage(20))

        assertEquals(
            listOf("Sınavda çıkar" to 2, "Mekanizma" to 1),
            doc.distinctLabelsWithCounts()
        )
    }

    @Test
    fun filterGridPages_supportsAllCategoriesAndBookmarkLabels() {
        val bookmarks = DocumentBookmarks(
            mapOf(
                1 to PageBookmark(1, "Sınavda çıkar", BookmarkColor.RED),
                3 to PageBookmark(3, "Mekanizma", BookmarkColor.BLUE),
                4 to PageBookmark(4, "Sınavda çıkar", BookmarkColor.AMBER),
                6 to PageBookmark(6, "", BookmarkColor.GREEN)
            )
        )
        val annotated = setOf(0, 3, 5)
        val ghosts = setOf(2, 3, 6)

        assertEquals(
            listOf(0, 1, 2, 3, 4, 5, 6),
            filterGridPages(7, PageGridFilter.ALL, bookmarks, annotated, ghosts)
        )
        assertEquals(
            listOf(1, 3, 4, 6),
            filterGridPages(7, PageGridFilter.BOOKMARKED, bookmarks, annotated, ghosts)
        )
        assertEquals(
            listOf(1, 4),
            filterGridPages(
                pageCount = 7,
                filter = PageGridFilter.BOOKMARKED,
                bookmarks = bookmarks,
                annotatedPages = annotated,
                ghostSheetPages = ghosts,
                selectedBookmarkLabel = "sınavda çıkar"
            )
        )
        assertEquals(
            listOf(3),
            filterGridPages(
                pageCount = 7,
                filter = PageGridFilter.BOOKMARKED,
                bookmarks = bookmarks,
                selectedBookmarkLabel = "Mekanizma"
            )
        )
        assertEquals(
            listOf(0, 3, 5),
            filterGridPages(7, PageGridFilter.ANNOTATED, bookmarks, annotated, ghosts)
        )
        assertEquals(
            listOf(2, 3, 6),
            filterGridPages(7, PageGridFilter.GHOST_SHEET, bookmarks, annotated, ghosts)
        )
        assertTrue(filterGridPages(0, PageGridFilter.ALL, bookmarks).isEmpty())
    }
}
