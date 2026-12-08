package com.fieldops.wifiinspect.data

import android.content.Context
import org.json.JSONObject
import java.io.File

/**
 * 班级级元数据（目前只有「这个班该连哪个 WiFi」）。
 *
 * 为什么**不**放在 `RoomRecord` 里：`RoomRecord` 是「某一周某个班」的记录，
 * 而 SSID 是班级的固有属性，跟哪一周、哪一天没关系。
 *
 * 1.6.0 最初把它塞进了 `RoomRecord.expectedSsid`，当时只有「周」一维，看不出问题。
 * 1.7.0 起存储改成按天落盘，同一个班每天都是一个新记录 —— 再放在周期记录里，
 * 就会出现「每天重新写一遍」「翻历史周时读到的是那一周的值」这种错位。
 * 所以提到这里，生命周期和 `classes.json` 对齐（但不混在一个文件里：
 * 清单是用户维护的，元数据是程序攒的，分开才不会因为加个班把数据冲掉）。
 *
 * 落盘：`files/inspection/room-meta.json`
 * ```json
 * { "schemaVersion": 1, "rooms": { "G1-01": "HY-G1-01" } }
 * ```
 * 值直接是 SSID 字符串，不套对象 —— 只有一个字段，套一层只是让读写都多一次 getJSONObject。
 */
class RoomMetaStore(private val context: Context) {

    private val file: File
        get() = File(File(context.filesDir, InspectionStore.ROOT_DIR_NAME), FILE_NAME)

    @Synchronized
    fun load(): Map<String, String> {
        if (!file.exists()) return emptyMap()
        val text = runCatching { file.readText(Charsets.UTF_8) }.getOrNull() ?: return emptyMap()
        val json = runCatching { JSONObject(text) }.getOrNull() ?: return emptyMap()
        val rooms = json.optJSONObject("rooms") ?: return emptyMap()
        val map = LinkedHashMap<String, String>()
        val keys = rooms.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val value = rooms.optString(key).trim()
            if (value.isNotEmpty()) map[key] = value
        }
        return map
    }

    /** 只记某个班的 SSID，返回写入后的全量映射，方便调用方直接更新 UI 状态。 */
    @Synchronized
    fun setExpectedSsid(id: String, ssid: String): Map<String, String> {
        val current = load().toMutableMap()
        current[id] = ssid
        save(current)
        return current
    }

    /**
     * 首次调用时把老数据里 `RoomRecord.expectedSsid` 搬过来。
     *
     * 只在 `room-meta.json` **不存在**时执行：存在就说明已经迁过（哪怕里面是空的，
     * 也说明用户确实一个班都没记过，不该再拿历史数据把它填回去）。
     *
     * 读的是**老结构**（`weeks/`）：1.7.0 改成按天存之后，SSID 已经不再写进 manifest，
     * 新结构里只有旧版升级时复制过去的那一份，而老目录里的数据最全。
     *
     * 同一个班可能在多个周里都有值，取最近那一周的 —— 周次键 `2026-W49` 的字典序
     * 就是时间序，降序扫一遍，先遇到的优先。
     */
    @Synchronized
    fun loadWithMigration(store: InspectionStore): Map<String, String> {
        if (file.exists()) return load()

        val migrated = LinkedHashMap<String, String>()
        store.legacyWeeks().sortedDescending().forEach { week ->
            val manifest = store.loadLegacyManifest(week)
            manifest.rooms.values.forEach { record ->
                val ssid = record.expectedSsid?.trim()
                if (!ssid.isNullOrEmpty() && !migrated.containsKey(record.id)) {
                    migrated[record.id] = ssid
                }
            }
        }
        // 一个都没有时也写一个空文件：标记「迁移已执行」，否则每次冷启动都要扫一遍所有周
        save(migrated)
        return migrated
    }

    private fun save(map: Map<String, String>) {
        val rooms = JSONObject()
        map.forEach { (id, ssid) -> rooms.put(id, ssid) }
        val json = JSONObject().apply {
            put("schemaVersion", SCHEMA_VERSION)
            put("rooms", rooms)
        }
        val dir = file.parentFile
        if (dir != null && !dir.exists() && !dir.mkdirs()) return
        // 先写临时文件再改名，和 InspectionStore.saveManifest 同一套做法
        val tmp = File(file.parentFile, "$FILE_NAME.tmp")
        runCatching {
            tmp.writeText(json.toString(2), Charsets.UTF_8)
            if (file.exists()) file.delete()
            if (!tmp.renameTo(file)) {
                file.writeText(json.toString(2), Charsets.UTF_8)
                tmp.delete()
            }
        }
    }

    companion object {
        const val SCHEMA_VERSION = 1
        private const val FILE_NAME = "room-meta.json"
    }
}
