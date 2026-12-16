package com.fieldops.wifiinspect.data

import org.json.JSONObject
import java.io.File

/**
 * 班级级元数据：每个班该连的 WiFi（SSID）和它所在的楼层 / 路线分组。**一所学校一份**。
 *
 * 为什么**不**放在 `RoomRecord` 里：`RoomRecord` 是「某一周某个班」的记录，
 * 而 SSID、楼层分组是班级的固有属性，跟哪一周、哪一天没关系。
 *
 * 1.6.0 最初把 SSID 塞进了 `RoomRecord.expectedSsid`，当时只有「周」一维，看不出问题。
 * 1.7.0 起存储改成按天落盘，同一个班每天都是一个新记录 —— 再放在周期记录里，
 * 就会出现「每天重新写一遍」「翻历史周时读到的是那一周的值」这种错位。
 * 所以提到这里，生命周期和 `classes.json` 对齐（但不混在一个文件里：
 * 清单是用户维护的，元数据是程序攒的，分开才不会因为加个班把数据冲掉）。
 *
 * 1.15.0 加了 `groups`（楼层 / 路线分组）—— 同样按班级 id 存，和 SSID 一起读写。
 *
 * 落盘：`files/schools/s1/inspection/room-meta.json`（1.9.0 起按学校分目录）
 * ```json
 * { "schemaVersion": 2,
 *   "rooms":  { "G1-01": "HYZ-2501" },
 *   "groups": { "G1-01": "3F" } }
 * ```
 * 为什么 `rooms` 的值还是直接一个 SSID 字符串、不套对象：
 * 1.6.0 起就是这个结构（schemaVersion 1），手机上升级上来的文件里全是它。
 * 新字段 `groups` 只是并列加一张表 —— v1 文件读得到（没有 groups 就是空），
 * 老版本 App 读 v2 文件也照样只读 `rooms`，降级不坏。
 */
class RoomMetaStore(private val inspectionDir: File) {

    /** 全量班级级元数据。两个映射都只保留非空值。 */
    data class Meta(
        val ssids: Map<String, String> = emptyMap(),
        val groups: Map<String, String> = emptyMap()
    )

    private val file: File get() = File(inspectionDir, FILE_NAME)

    /** 只要 SSID 映射（老调用方）。 */
    @Synchronized
    fun load(): Map<String, String> = loadMeta().ssids

    @Synchronized
    fun loadMeta(): Meta {
        if (!file.exists()) return Meta()
        val text = runCatching { file.readText(Charsets.UTF_8) }.getOrNull() ?: return Meta()
        val json = runCatching { JSONObject(text) }.getOrNull() ?: return Meta()
        return Meta(
            ssids = readMap(json.optJSONObject("rooms")),
            groups = readMap(json.optJSONObject("groups"))
        )
    }

    /** 只记某个班的 SSID，返回写入后的全量 SSID 映射，方便调用方直接更新 UI 状态。 */
    @Synchronized
    fun setExpectedSsid(id: String, ssid: String): Map<String, String> =
        update(setSsids = mapOf(id to ssid)).ssids

    /**
     * 一次写入一批修改，返回写入后的全量。
     *
     * 空映射 / 空集合 = 那一项不动。`setSsids` 的值会校验（[SsidRules]，不合法抛
     * [IllegalArgumentException]），空串等于清除；`setGroups` 的值会清洗（空 = 清除）；
     * `clear*` 用于显式把某个班清空（留空输入框时）。
     */
    @Synchronized
    fun update(
        setSsids: Map<String, String> = emptyMap(),
        clearSsids: Set<String> = emptySet(),
        setGroups: Map<String, String> = emptyMap(),
        clearGroups: Set<String> = emptySet()
    ): Meta {
        val current = loadMeta()
        val ssids = current.ssids.toMutableMap()
        clearSsids.forEach { ssids.remove(it) }
        setSsids.forEach { (id, raw) ->
            val value = SsidRules.normalize(raw)
            if (value.isEmpty()) {
                ssids.remove(id)
            } else {
                SsidRules.validate(value)?.let { throw IllegalArgumentException(it) }
                ssids[id] = value
            }
        }
        val groups = current.groups.toMutableMap()
        clearGroups.forEach { groups.remove(it) }
        setGroups.forEach { (id, raw) ->
            RoomGroups.validate(raw)?.let { throw IllegalArgumentException(it) }
            val value = RoomGroups.normalize(raw)
            if (value == null) groups.remove(id) else groups[id] = value
        }
        val next = Meta(ssids, groups)
        save(next)
        return next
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
    fun loadWithMigration(store: InspectionStore): Meta {
        if (file.exists()) return loadMeta()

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
        val next = Meta(ssids = migrated)
        save(next)
        return next
    }

    private fun readMap(obj: JSONObject?): Map<String, String> {
        if (obj == null) return emptyMap()
        val map = LinkedHashMap<String, String>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            // JSON null 在 Android 的 org.json 里会被 optString 读成字面量 "null"（1.21.0 统一挡掉）
            if (obj.isNull(key)) continue
            val value = obj.optString(key).trim()
            if (value.isNotEmpty()) map[key] = value
        }
        return map
    }

    private fun save(meta: Meta) {
        val rooms = JSONObject()
        meta.ssids.forEach { (id, ssid) -> rooms.put(id, ssid) }
        val groups = JSONObject()
        meta.groups.forEach { (id, group) -> groups.put(id, group) }
        val json = JSONObject().apply {
            put("schemaVersion", SCHEMA_VERSION)
            put("rooms", rooms)
            put("groups", groups)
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
        /** 2 = 1.15.0 起加 `groups`。1 的文件照读。 */
        const val SCHEMA_VERSION = 2
        private const val FILE_NAME = "room-meta.json"
    }
}
