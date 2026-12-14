package com.fieldops.wifiinspect.data

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 「哪几个班的哪一周变了，还没写进飞书」。
 *
 * 为什么要有这一层：现场经常没网（教室 AP 刚切、走廊没信号），归档那一下
 * **不能**因为上不了飞书就失败 —— 数据先落本地，联网了再补。
 *
 * 为什么按「周 + 班」去重而不是记一串流水事件：刷新的单位是**整行**（见
 * [FeishuSheet.buildRow]），同一个班同一周变十次，最终只写一次就够。
 * 一条流水账会让队列在一天内涨到几百条，而信息量和一条完全一样。
 *
 * 落盘：`files/schools/s1/inspection/feishu-queue.json`
 * ```json
 * { "schemaVersion": 1, "items": [ { "week": 15, "id": "G1-01", "at": 1734... } ] }
 * ```
 * 用 JSON 而不是 jsonl：要能原地改（同一个班刷新时间），jsonl 只能追加。
 * 文件本身也不会大 —— 上限就是「班数 × 未同步周数」。
 */
class FeishuQueue(private val file: File) {

    /**
     * 一条待同步记录。
     *
     * [at] 只用于排序和「最老的一条等了多久」，不参与判定。
     *
     * [mondayKey] 是**入队时**那一周的周一（`2026-12-07`）。存它是因为队列里只有
     * 教学周号 —— 而"第 15 周是哪几天"是**可以变的**：老师发现"这周其实是第 16 周"
     * 然后校正锚点，同一个「第 15 周」就落到了上一周。不存日期的话，队列里那条
     * 待同步会被写进**另一周**那一行，而且完全没有痕迹。
     *
     * 空串表示这条是 1.10.x 之前留下的老记录（那时还没这个字段），不做日期校验。
     */
    data class Item(
        val weekNo: Int,
        val classId: String,
        val at: Long,
        val mondayKey: String = ""
    )

    /**
     * 入队，返回**入队后的全量**。
     *
     * 返回全量而不是计数：调用方拿到就直接更新 UI 状态（「待同步 N 条」），
     * 不用再读一次盘 —— 再读一次就可能读到别的线程刚写的东西，前后矛盾。
     */
    @Synchronized
    fun append(
        weekNo: Int,
        classId: String,
        at: Long = System.currentTimeMillis(),
        mondayKey: String = ""
    ): List<Item> {
        // 教学周没设置（weekNo < 1）或班级 id 为空，说明调用链上游有问题。
        // 这里静默忽略而不是抛异常：归档已经成功了，不该为了同步把主流程炸掉
        if (weekNo < 1 || classId.isBlank()) return load()

        val items = load().toMutableList()
        val index = items.indexOfFirst { it.weekNo == weekNo && it.classId == classId }
        if (index >= 0) {
            val old = items[index]
            items[index] = old.copy(
                at = maxOf(old.at, at),
                // 后写的日期优先，但不许把已知日期冲成空
                mondayKey = mondayKey.ifEmpty { old.mondayKey }
            )
        } else {
            items += Item(weekNo, classId, at, mondayKey)
        }
        val trimmed = if (items.size > MAX_ITEMS) {
            items.sortedBy { it.at }.takeLast(MAX_ITEMS)
        } else {
            items
        }
        save(trimmed)
        return trimmed
    }

    /** 待同步的教学周号，升序。刷新的最小单位是行，所以按周去重。 */
    @Synchronized
    fun pendingWeeks(): List<Int> = load().map { it.weekNo }.distinct().sorted()

    @Synchronized
    fun pendingCount(): Int = load().size

    @Synchronized
    fun itemsOf(weekNo: Int): List<Item> = load().filter { it.weekNo == weekNo }

    /** 某一周写成功后调用，返回剩下的全量。 */
    @Synchronized
    fun removeWeek(weekNo: Int): List<Item> {
        val rest = load().filterNot { it.weekNo == weekNo }
        save(rest)
        return rest
    }

    /** 清空全部。用户换表、或者队列里全是脏数据时用。 */
    @Synchronized
    fun clear(): List<Item> {
        save(emptyList())
        return emptyList()
    }

    @Synchronized
    fun load(): List<Item> {
        val text = runCatching { file.readText(Charsets.UTF_8) }.getOrNull() ?: return emptyList()
        val root = runCatching { JSONObject(text) }.getOrNull() ?: return emptyList()
        val array = root.optJSONArray("items") ?: return emptyList()
        val list = ArrayList<Item>(array.length())
        for (i in 0 until array.length()) {
            val json = array.optJSONObject(i) ?: continue
            val week = json.optInt("week", 0)
            val id = json.optString("id").trim()
            // 读的时候就把坏行丢掉：一条 week=0 的记录会让 flush 永远写不成功，
            // 卡在队列里，界面上「待同步 1 条」永远不清零
            if (week >= 1 && id.isNotEmpty()) {
                list += Item(week, id, json.optLong("at", 0L), json.optString("monday").trim())
            }
        }
        return list
    }

    private fun save(items: List<Item>) {
        val array = JSONArray()
        items.forEach { item ->
            array.put(
                JSONObject().apply {
                    put("week", item.weekNo)
                    put("id", item.classId)
                    put("at", item.at)
                    if (item.mondayKey.isNotEmpty()) put("monday", item.mondayKey)
                }
            )
        }
        val root = JSONObject().apply {
            put("schemaVersion", SCHEMA_VERSION)
            put("items", array)
            put("updatedAt", System.currentTimeMillis())
        }
        writeAtomically(file, root.toString())
    }

    companion object {
        const val SCHEMA_VERSION = 1
        const val FILE_NAME = "feishu-queue.json"

        /**
         * 队列最多留这么多条。48 个班 × 20 周也才 960，正常情况下永远碰不到。
         * 设这个上限只为一种情况：表 ID 填错、每次都失败，队列一直涨。
         */
        private const val MAX_ITEMS = 2000

        fun fileOf(inspectionDir: File): File = File(inspectionDir, FILE_NAME)
    }
}

/**
 * 「教学周 → 飞书里的 record_id」。
 *
 * 为什么缓存：写一行之前得先知道那行**在不在**。不缓存就只能每次都按
 * 「教学周 = 第15周」搜一遍 —— 一学期 20 周，每周同步几次，几十次多余请求，
 * 而结果一小时都不会变。
 *
 * 缓存丢了不致命：搜索能重建（见 [FeishuSync]）。所以这个文件是**优化**，
 * 不是数据源 —— 删掉它最多多花一次搜索，不会丢东西。
 *
 * 落盘：`files/schools/s1/inspection/feishu-rows.json`
 */
class FeishuRowIndex(private val file: File) {

    private var cache: MutableMap<Int, String>? = null

    @Synchronized
    fun get(weekNo: Int): String? = loaded()[weekNo]

    @Synchronized
    fun put(weekNo: Int, recordId: String) {
        if (weekNo < 1 || recordId.isBlank()) return
        val map = loaded()
        if (map[weekNo] == recordId) return
        map[weekNo] = recordId
        save(map)
    }

    @Synchronized
    fun remove(weekNo: Int) {
        val map = loaded()
        if (map.remove(weekNo) != null) save(map)
    }

    /** 整份作废。收到 `WrongFieldId` / `record not found` 时用它逼下一次走搜索。 */
    @Synchronized
    fun clear() {
        cache = mutableMapOf()
        save(cache!!)
    }

    @Synchronized
    fun all(): Map<Int, String> = loaded().toMap()

    private fun loaded(): MutableMap<Int, String> {
        cache?.let { return it }
        val map = LinkedHashMap<Int, String>()
        val text = runCatching { file.readText(Charsets.UTF_8) }.getOrNull()
        if (text != null) {
            val rows = runCatching { JSONObject(text).optJSONObject("rows") }.getOrNull()
            if (rows != null) {
                val keys = rows.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val week = key.toIntOrNull() ?: continue
                    val id = rows.optString(key).trim()
                    if (id.isNotEmpty()) map[week] = id
                }
            }
        }
        cache = map
        return map
    }

    private fun save(map: Map<Int, String>) {
        val rows = JSONObject()
        map.forEach { (week, id) -> rows.put(week.toString(), id) }
        val root = JSONObject().apply {
            put("schemaVersion", SCHEMA_VERSION)
            put("rows", rows)
        }
        writeAtomically(file, root.toString())
    }

    companion object {
        const val SCHEMA_VERSION = 1
        const val FILE_NAME = "feishu-rows.json"

        fun fileOf(inspectionDir: File): File = File(inspectionDir, FILE_NAME)
    }
}

/**
 * 先写临时文件再改名。
 *
 * 直接覆盖原文件的风险是**写到一半断电**：留下半截 JSON，下次读出来是空队列，
 * 待同步的班就静静消失了 —— 不报错、不提示，只是飞书上少一格。
 * `renameTo` 在同一分区上是原子的，要么是旧内容，要么是新内容。
 */
internal fun writeAtomically(target: File, text: String) {
    val dir = target.parentFile
    if (dir != null && !dir.exists() && !dir.mkdirs()) return
    val tmp = File(dir, "${target.name}.tmp")
    runCatching {
        tmp.writeText(text, Charsets.UTF_8)
        if (target.exists()) target.delete()
        if (!tmp.renameTo(target)) {
            target.writeText(text, Charsets.UTF_8)
            tmp.delete()
        }
    }
}
