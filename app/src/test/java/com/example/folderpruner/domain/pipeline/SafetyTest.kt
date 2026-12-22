package com.example.folderpruner.domain.pipeline

import com.example.folderpruner.domain.model.FileEntry
import com.example.folderpruner.domain.model.GroupType
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class SafetyTest {
    private fun file(name: String) = FileEntry(name, name, "d", name.substringAfterLast('.'), 10, Instant.EPOCH)

    @Test
    fun `numbered camera and dated files are not versions`() {
        val normalize = NameNormalizerStage.Companion::normalize
        assertNotEquals(normalize("IMG_1234.jpg"), normalize("IMG_1235.jpg"))
        assertNotEquals(normalize("IMG_20240101.jpg"), normalize("IMG_20240202.jpg"))
        assertNotEquals(normalize("invoice_2024-01-05.pdf"), normalize("invoice_2024-02-05.pdf"))
    }

    @Test
    fun `a whole group can never be selected and the clean name is kept`() {
        val engine = DuplicateEngine.defaultPipeline({ "same" }, { null })
        val groups = engine.scan(listOf(file("a (1).txt"), file("a.txt")), "d").groups
        assertEquals(listOf(GroupType.EXACT_DUPLICATE), groups.map { it.groupType })
        assertEquals("a.txt", groups[0].rankedFiles[0].entry.displayName)
        val one = toggleSelection(emptySet(), "a (1).txt", groups)
        assertEquals(one, toggleSelection(one, "a.txt", groups))
    }

    @Test
    fun `app bundles group by package and keep the highest version code`() {
        val old = file("com_truecaller_26_45_5.apkm").copy(sizeBytes = 20)
        val new = file("com_truecaller_26_46_7.apkm").copy(sizeBytes = 30)
        val codes = mapOf(old.uri to 2645005L, new.uri to 2646007L)
        val engine = DuplicateEngine.defaultPipeline({ null }, { "com.truecaller" to codes.getValue(it.uri) })
        val group = engine.scan(listOf(old, new), "d").groups.single()
        assertEquals(new.uri, group.rankedFiles[0].entry.uri)
    }

    @Test
    fun `release names group by version but keep platforms apart`() {
        val n = NameNormalizerStage.Companion::normalize
        assertEquals(n("tool-1.2.3-x64.exe"), n("tool-1.10.0-x64.exe"))
        assertNotEquals(n("tool-1.2.3-x64.exe"), n("tool-1.2.3-arm64.exe"))
        assertEquals(n("lib-1.2.tar.gz"), n("lib-1.3.tar.gz"))
        assertEquals(10, NameNormalizerStage.extractVersion("tool-1.10.0-x64.exe")!!.minor)
    }

    @Test
    fun `categories cover common types`() {
        assertEquals(FileCategory.APPS, FileCategory.of("APKM"))
        assertEquals(FileCategory.IMAGES, FileCategory.of("heic"))
        assertEquals(FileCategory.OTHER, FileCategory.of(""))
    }
}
