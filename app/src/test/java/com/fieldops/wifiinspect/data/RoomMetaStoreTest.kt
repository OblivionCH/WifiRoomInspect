package com.fieldops.wifiinspect.data

import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 班级级元数据落盘（1.15.0）：SSID 和楼层分组同文件读写，v1 老文件照读。
 *
 * 这个文件读写错一次的后果是**全班的 WiFi 配置被覆盖掉**，所以逐条钉住：
 * 加分组不冲掉 SSID、清一个班不动别的班、非法 SSID 写不进去也不破坏原文件。
 */
class RoomMetaStoreTest {

    private val dir: File = Files.createTempDirectory("room-meta-test").toFile()

    @After
    fun cleanup() {
        dir.deleteRecursively()
    }

    private fun file() = File(dir, "room-meta.json")

    @Test
    fun `空目录读出来是空的`() {
        val meta = RoomMetaStore(dir).loadMeta()
        assertTrue(meta.ssids.isEmpty())
        assertTrue(meta.groups.isEmpty())
    }

    @Test
    fun `写SSID和分组_重新打开还在`() {
        val store = RoomMetaStore(dir)
        val meta = store.update(
            setSsids = mapOf("G1-01" to " HYZ-2601 ", "G1-02" to "HYZ-2602"),
            setGroups = mapOf("G1-01" to " 3F ", "G1-02" to "3F")
        )
        assertEquals("HYZ-2601", meta.ssids["G1-01"])
        assertEquals("3F", meta.groups["G1-01"])

        val again = RoomMetaStore(dir).loadMeta()
        assertEquals(meta, again)
        assertTrue(file().readText().contains("\"schemaVersion\": 2"))
    }

    @Test
    fun `v1老文件没有groups_照读_加分组时不冲掉SSID`() {
        file().writeText(
            """{ "schemaVersion": 1, "rooms": { "G1-01": "HYZ-2601", "G1-02": "HYZ-2602" } }"""
        )
        val store = RoomMetaStore(dir)
        val before = store.loadMeta()
        assertEquals("HYZ-2601", before.ssids["G1-01"])
        assertTrue(before.groups.isEmpty())

        val after = store.update(setGroups = mapOf("G1-01" to "3F"))
        assertEquals(before.ssids, after.ssids)
        assertEquals("3F", after.groups["G1-01"])
    }

    @Test
    fun `setExpectedSsid只改那一个班_不动别的班和分组`() {
        val store = RoomMetaStore(dir)
        store.update(
            setSsids = mapOf("G1-01" to "HYZ-2601", "G1-02" to "HYZ-2602"),
            setGroups = mapOf("G1-02" to "2F")
        )
        val ssids = store.setExpectedSsid("G1-01", "HYZ-NEW")
        assertEquals(mapOf("G1-01" to "HYZ-NEW", "G1-02" to "HYZ-2602"), ssids)
        assertEquals(mapOf("G1-02" to "2F"), store.loadMeta().groups)
    }

    @Test
    fun `清空某个班_别的班不受影响`() {
        val store = RoomMetaStore(dir)
        store.update(
            setSsids = mapOf("G1-01" to "A", "G1-02" to "B"),
            setGroups = mapOf("G1-01" to "3F", "G1-02" to "3F")
        )
        val meta = store.update(clearSsids = setOf("G1-01"), clearGroups = setOf("G1-01"))
        assertEquals(mapOf("G1-02" to "B"), meta.ssids)
        assertEquals(mapOf("G1-02" to "3F"), meta.groups)
    }

    @Test
    fun `写入空串等于清除`() {
        val store = RoomMetaStore(dir)
        store.update(setSsids = mapOf("G1-01" to "A"), setGroups = mapOf("G1-01" to "3F"))
        val meta = store.update(setSsids = mapOf("G1-01" to "  "), setGroups = mapOf("G1-01" to " "))
        assertTrue(meta.ssids.isEmpty())
        assertTrue(meta.groups.isEmpty())
    }

    @Test
    fun `非法SSID抛错且原文件不被破坏`() {
        val store = RoomMetaStore(dir)
        store.update(setSsids = mapOf("G1-01" to "HYZ-2601"))
        val before = file().readText()

        val failed = runCatching {
            store.update(setSsids = mapOf("G1-01" to "HYZ-2601", "G1-02" to "A".repeat(33)))
        }
        assertTrue(failed.isFailure)
        assertEquals(before, file().readText())
        assertEquals("HYZ-2601", store.load().getValue("G1-01"))
        assertNull(store.load()["G1-02"])
    }

    @Test
    fun `load兼容老调用_只返回SSID映射`() {
        val store = RoomMetaStore(dir)
        store.update(setSsids = mapOf("G1-01" to "A"), setGroups = mapOf("G1-01" to "3F"))
        assertEquals(mapOf("G1-01" to "A"), store.load())
    }
}
