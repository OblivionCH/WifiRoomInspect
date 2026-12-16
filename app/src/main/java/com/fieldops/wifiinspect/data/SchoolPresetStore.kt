package com.fieldops.wifiinspect.data

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException

/**
 * 学校级预设落盘（1.16.0）：`files/schools/s1/school-meta.json`。
 *
 * ```json
 * { "version": 1,
 *   "buildings": ["1号楼", "2号楼", "实验楼"],
 *   "ssidPrefixes": ["HYZ-"] }
 * ```
 *
 * 为什么单独一个文件、不塞进 `room-meta.json` / `classes.json`：
 * - 预设是「学校怎么命名」的配置，和班级清单、每班绑的 WiFi 都不是一回事；
 * - 学校和它同目录，删学校时跟着目录一起挪进 `_trash`，不会留下孤儿文件；
 * - 老版本没有这个文件 → 读成空预设，界面退回纯手输，零迁移成本。
 *
 * 写入仍是 tmp + rename 原子替换；**先校验再写**，不合法抛
 * [IllegalArgumentException]（消息可直接显示），原文件一个字节不动。
 */
class SchoolPresetStore(private val schoolDir: File) {

    private val file: File get() = File(schoolDir, FILE_NAME)

    /** 读预设。文件不存在 / 坏了都返回空预设（预设只是输入辅助，读不出来不能拦路）。 */
    @Synchronized
    fun load(): SchoolPresets {
        if (!file.isFile) return SchoolPresets()
        val text = runCatching { file.readText(Charsets.UTF_8) }.getOrNull() ?: return SchoolPresets()
        val json = runCatching { JSONObject(text) }.getOrNull() ?: return SchoolPresets()
        return SchoolPresets(
            buildings = readArray(json.optJSONArray("buildings")),
            ssidPrefixes = readArray(json.optJSONArray("ssidPrefixes"))
        )
    }

    /**
     * 保存整份预设（替换），返回清洗后真正落盘的那份。
     *
     * 空列表是合法的：把预设全部删掉保存 = 清空（之后退回纯手输），不是错误。
     */
    @Synchronized
    fun save(presets: SchoolPresets): SchoolPresets {
        // 先按原样校验（重复项也要报错，而不是被 clean 悄悄吞掉），再清洗落盘
        SchoolPresetRules.validate(presets)?.let { throw IllegalArgumentException(it) }
        val cleaned = SchoolPresetRules.clean(presets)

        val json = JSONObject().apply {
            put("version", VERSION)
            put("buildings", toArray(cleaned.buildings))
            put("ssidPrefixes", toArray(cleaned.ssidPrefixes))
        }
        val text = json.toString(2)
        if (!schoolDir.exists() && !schoolDir.mkdirs()) {
            throw IOException("无法创建目录：${schoolDir.absolutePath}")
        }
        val tmp = File(schoolDir, "$FILE_NAME.tmp")
        try {
            tmp.writeText(text, Charsets.UTF_8)
            if (file.exists() && !file.delete()) {
                file.writeText(text, Charsets.UTF_8)
                tmp.delete()
            } else if (!tmp.renameTo(file)) {
                file.writeText(text, Charsets.UTF_8)
                tmp.delete()
            }
        } catch (e: IOException) {
            runCatching { tmp.delete() }
            throw e
        }
        return cleaned
    }

    private fun readArray(array: JSONArray?): List<String> {
        if (array == null) return emptyList()
        val out = ArrayList<String>(array.length())
        for (i in 0 until array.length()) {
            val value = array.optString(i).trim()
            if (value.isNotEmpty()) out += value
        }
        return out
    }

    private fun toArray(items: List<String>): JSONArray {
        val array = JSONArray()
        items.forEach { array.put(it) }
        return array
    }

    companion object {
        const val FILE_NAME = "school-meta.json"
        const val VERSION = 1
    }
}
