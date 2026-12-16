package com.fieldops.wifiinspect.data

import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 学校预设落盘（1.16.0）：`school-meta.json`（楼栋 / 楼层预设 + SSID 前缀预设）。
 *
 * 预设只是输入辅助，所以读不出来（不存在 / 写坏了）都当空，绝不拦路；
 * 但写入必须「先校验、整批替换、非法不动原文件」—— 不能因为加错一个前缀
 * 把整份预设写坏。
 */
class SchoolPresetStoreTest {

    private val dir: File = Files.createTempDirectory("school-preset-test").toFile()

    @After
    fun cleanup() {
        dir.deleteRecursively()
    }

    private fun file() = File(dir, SchoolPresetStore.FILE_NAME)

    @Test
    fun `空目录读出来是空的`() {
        val presets = SchoolPresetStore(dir).load()
        assertTrue(presets.isEmpty)
        assertTrue(presets.buildings.isEmpty())
        assertTrue(presets.ssidPrefixes.isEmpty())
    }

    @Test
    fun `保存后重新打开两样都还在_顺序不变`() {
        val store = SchoolPresetStore(dir)
        val saved = store.save(
            SchoolPresets(
                buildings = listOf("1号楼", "2号楼", "实验楼"),
                ssidPrefixes = listOf("HYZ-", "HY-")
            )
        )
        assertEquals(listOf("1号楼", "2号楼", "实验楼"), saved.buildings)
        assertEquals(listOf("HYZ-", "HY-"), saved.ssidPrefixes)

        val loaded = SchoolPresetStore(dir).load()
        assertEquals(saved, loaded)
        assertTrue(file().readText(Charsets.UTF_8).contains("\"version\": 1"))
    }

    @Test
    fun `保存会清洗首尾空白`() {
        val saved = SchoolPresetStore(dir).save(
            SchoolPresets(
                buildings = listOf("  1 号楼  "),
                ssidPrefixes = listOf(" HYZ- ")
            )
        )
        assertEquals(listOf("1 号楼"), saved.buildings)
        assertEquals(listOf("HYZ-"), saved.ssidPrefixes)
        assertEquals(saved, SchoolPresetStore(dir).load())
    }

    @Test
    fun `文件写坏当空预设_不崩`() {
        file().writeText("{ this is not json")
        val presets = SchoolPresetStore(dir).load()
        assertTrue(presets.isEmpty)
    }

    @Test
    fun `缺字段或只有一半字段照读`() {
        file().writeText("""{ "version": 1, "buildings": ["1号楼", ""] }""")
        val presets = SchoolPresetStore(dir).load()
        assertEquals(listOf("1号楼"), presets.buildings)
        assertTrue(presets.ssidPrefixes.isEmpty())
    }

    @Test
    fun `非法楼栋抛错且原文件不被破坏`() {
        val store = SchoolPresetStore(dir)
        store.save(SchoolPresets(buildings = listOf("1号楼")))
        val before = file().readText(Charsets.UTF_8)

        val result = runCatching {
            store.save(SchoolPresets(buildings = listOf("一二三四五六七八九十一二三四五六七")))
        }
        assertTrue(result.exceptionOrNull() is IllegalArgumentException)
        assertEquals("楼栋 / 楼层名最长 16 个字", result.exceptionOrNull()?.message)
        assertEquals(before, file().readText(Charsets.UTF_8))
        assertEquals(listOf("1号楼"), store.load().buildings)
    }

    @Test
    fun `非法前缀抛错且原文件不被破坏`() {
        val store = SchoolPresetStore(dir)
        store.save(SchoolPresets(ssidPrefixes = listOf("HYZ-")))
        val before = file().readText(Charsets.UTF_8)

        val result = runCatching {
            store.save(SchoolPresets(ssidPrefixes = listOf("HY\nZ")))
        }
        assertTrue(result.exceptionOrNull() is IllegalArgumentException)
        assertEquals("前缀里不能有控制字符", result.exceptionOrNull()?.message)
        assertEquals(before, file().readText(Charsets.UTF_8))
    }

    @Test
    fun `重复项保存被挡_不是悄悄去重`() {
        val store = SchoolPresetStore(dir)
        val result = runCatching {
            store.save(SchoolPresets(buildings = listOf("1号楼", " 1号楼 ")))
        }
        assertTrue(result.exceptionOrNull() is IllegalArgumentException)
        assertEquals("楼栋 / 楼层预设里有重复的「1号楼」", result.exceptionOrNull()?.message)
        assertFalse(file().exists())
    }

    @Test
    fun `清空预设保存_覆盖成空列表`() {
        val store = SchoolPresetStore(dir)
        store.save(SchoolPresets(buildings = listOf("1号楼"), ssidPrefixes = listOf("HYZ-")))
        val saved = store.save(SchoolPresets())
        assertTrue(saved.isEmpty)
        assertTrue(store.load().isEmpty)
        assertTrue(file().exists())
    }
}
