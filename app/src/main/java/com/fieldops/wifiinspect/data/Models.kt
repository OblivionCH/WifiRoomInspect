package com.fieldops.wifiinspect.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * 一个班级。
 *
 * 三个字段各有分工，不能合并：
 * - [grade]：年级显示名，高一 / 高二 / 高三，用于分组
 * - [label]：班级显示名，1班 / 2班，用于格子上的大字
 * - [id]：稳定标识，G1-01，只用于文件名和 manifest 的键
 *
 * 为什么要单独的 id：班级名是中文，塞进文件名会在 zip 里乱码，
 * 而且「高一1班」和「高二1班」经过同一套清洗规则会被压成同样的名字。
 * id 是纯 ASCII 且全局唯一，删除后也不复用。
 */
data class RoomInfo(
    val grade: String,
    val label: String,
    val id: String
) {
    /**
     * 显示用的班级名。
     *
     * 只影响显示，[label] 本身和落盘的数据都不动 —— 名字里的空格要是进了
     * 文件名或 JSON 键，以后想按班号排序、按班号匹配就得先清洗一遍。
     *
     * 1.10.0 起班号可能是编码（`2601`）：三位的纯数字是**完整写法**，
     * 再加「班」会变成「2601 班」。所以只有一到两位的序号（`1`）才补成「1 班」，
     * 非数字的班名（「实验班」）原样返回。
     */
    val labelDisplay: String
        get() {
            val core = label.removeSuffix("班").trim()
            if (core.isEmpty() || core.any { !it.isDigit() }) return label
            return if (core.length >= 3) label else "$core 班"
        }

    /** 完整显示名，例如「高一 1 班」。 */
    val fullName: String get() = "$grade $labelDisplay"
}

/**
 * 单个班级的巡检结论。
 *
 * 从 1.3.0 起只保留两档：网络测试自动给出结论，不再需要人工细分
 * 「弱信号 / 有丢包 / 速率不达标 / BSSID 不匹配」。旧数据里那四种值
 * 在读取时统一折算成 [ABNORMAL]，不会丢记录。
 */
enum class RoomStatus(val label: String) {
    NORMAL("正常"),
    ABNORMAL("不正常");

    companion object {
        /** 1.2.x 及更早版本用过的细分结论，读到时一律归为「不正常」。 */
        private val LEGACY = setOf("WEAK_SIGNAL", "PACKET_LOSS", "LOW_SPEED", "BSSID_MISMATCH")

        fun fromName(value: String?): RoomStatus? {
            if (value.isNullOrBlank()) return null
            return entries.firstOrNull { it.name == value } ?: if (value in LEGACY) ABNORMAL else null
        }
    }
}

/** 一张已归档的截图。每班只保留一张，所以没有类型、没有序号。 */
data class ShotRecord(
    val fileName: String,
    val createdAt: Long,
    val sizeBytes: Long
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("file", fileName)
        put("createdAt", createdAt)
        put("sizeBytes", sizeBytes)
    }

    companion object {
        fun fromJson(json: JSONObject) = ShotRecord(
            fileName = json.optString("file"),
            createdAt = json.optLong("createdAt", 0L),
            sizeBytes = json.optLong("sizeBytes", 0L)
        )
    }
}

/**
 * 一次网络测试的结果快照，落盘到 manifest。
 * 存下来是为了再次进入这个班时能直接看到上次的结果，不用重测。
 *
 * 1.4.0 去掉了上传速度：国内的公开测速端点里，愿意收数据的基本只有境外节点，
 * 测出来的是学校国际出口的带宽，跟这个班 WiFi 好不好没关系，留着只会误导。
 * 旧数据里的 upMbps 读出来直接忽略，不报错。
 *
 * 1.10.0 加了 [rssi]（信号强度）：连上 AP 时顺手就有，不额外花时间，
 * 排障时"测出来慢"和"信号只有 -85dBm"是完全两回事。旧数据里没有这个字段，
 * 读出来是 null，不参与判定。
 *
 * 1.11.0 加了 [ssid]（这次测速实际连的 AP 名）。在这之前，"串网"只能靠
 * **当场**读一次系统 WiFi 状态来判断，翻历史数据、或者把结果写进飞书时，
 * 就说不清"当时到底连的是谁"了。存下来才有可追溯性 —— 这条记录的
 * 一切判断（尤其是指控它连错班）都必须能从文件里复现。
 */
data class NetSnapshot(
    val latencyMs: Long? = null,
    val downMbps: Double? = null,
    val online: Boolean = false,
    val normal: Boolean = false,
    val testedAt: Long = 0L,
    /** 测速那一刻的信号强度（dBm）。负值，越接近 0 越强。 */
    val rssi: Int? = null,
    /** 测速那一刻实际连着的 SSID。旧数据为 null，不能用它反推。 */
    val ssid: String? = null
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("latencyMs", latencyMs ?: JSONObject.NULL)
        put("downMbps", downMbps ?: JSONObject.NULL)
        put("online", online)
        put("normal", normal)
        put("testedAt", testedAt)
        put("rssi", rssi ?: JSONObject.NULL)
        put("ssid", ssid ?: JSONObject.NULL)
    }

    companion object {
        fun fromJson(json: JSONObject?): NetSnapshot? {
            if (json == null) return null
            return NetSnapshot(
                latencyMs = if (json.isNull("latencyMs")) null else json.optLong("latencyMs"),
                downMbps = if (json.isNull("downMbps")) null else json.optDouble("downMbps"),
                online = json.optBoolean("online", false),
                normal = json.optBoolean("normal", false),
                testedAt = json.optLong("testedAt", 0L),
                rssi = if (json.isNull("rssi")) null else json.optInt("rssi"),
                ssid = if (json.isNull("ssid")) {
                    null
                } else {
                    json.optString("ssid").ifEmpty { null }
                }
            )
        }
    }
}

/** 某个班级在某一周内的巡检记录。 */
data class RoomRecord(
    val grade: String = "",
    val id: String = "",
    val status: String? = null,
    val updatedAt: Long = 0L,
    val shots: List<ShotRecord> = emptyList(),
    val net: NetSnapshot? = null,
    /**
     * **已废弃：只读兼容，不要再写。** 见 [RoomMetaStore]。
     *
     * 1.6.0~1.6.2 把「这个班该连的 WiFi」存在这里，当时只有「周」一维看不出问题。
     * 1.7.0 起存储改成按天落盘，同一个班每天都是新记录，周期级的 SSID 会错位
     * （每天重写一遍、翻历史周读到那一周的旧值）。
     *
     * 现在挪到了 `files/inspection/room-meta.json`（班级级）。这个字段只留给
     * [RoomMetaStore.loadWithMigration] 把老数据搬过去，之后一律为 null。
     *
     * 没有标 `@Deprecated`：那会给 fromJson / toJson / 迁移读取都刷一遍警告，
     * 把真正的编译错误盖掉。靠这段注释和「没有写入点」来约束。
     */
    val expectedSsid: String? = null,
    /**
     * 人工标记，取值见 [RoomMarks]。和 [status] **分两个字段**存。
     *
     * [status] 是测速写的（正常 / 不正常），这里是用户点的（无信号）。
     * 合用一个字段的话，测一次就会把「无信号」冲成「正常」——
     * 而"连不上 AP、压根没测成"这件事恰恰是测速写不出来的。
     */
    val mark: String? = null
) {
    val statusEnum: RoomStatus? get() = RoomStatus.fromName(status)
    val shotCount: Int get() = shots.size

    /**
     * 完成 = 归档了截图。
     *
     * 1.4.2 起不再单独存 done 字段。以前「点完成」和「有截图」是两个独立状态，
     * 会出现「勾了完成但没图」「有图但没勾完成」这种自相矛盾的记录，还得靠人工纠偏。
     * 现在只认截图：归档一张就算完成，删掉就自动回到未完成。
     */
    val done: Boolean get() = shots.isNotEmpty()

    fun toJson(): JSONObject = JSONObject().apply {
        put("grade", grade)
        put("id", id)
        put("status", status ?: JSONObject.NULL)
        put("updatedAt", updatedAt)
        put("shots", JSONArray().apply { shots.forEach { put(it.toJson()) } })
        put("net", net?.toJson() ?: JSONObject.NULL)
        put("expectedSsid", expectedSsid ?: JSONObject.NULL)
        put("mark", mark ?: JSONObject.NULL)
    }

    companion object {
        fun fromJson(json: JSONObject): RoomRecord {
            val shots = ArrayList<ShotRecord>()
            val array = json.optJSONArray("shots")
            if (array != null) {
                for (i in 0 until array.length()) {
                    array.optJSONObject(i)?.let { shots += ShotRecord.fromJson(it) }
                }
            }
            return RoomRecord(
                grade = json.optString("grade", ""),
                id = json.optString("id", ""),
                status = if (json.isNull("status")) null else json.optString("status").ifEmpty { null },
                updatedAt = json.optLong("updatedAt", 0L),
                shots = shots,
                net = NetSnapshot.fromJson(json.optJSONObject("net")),
                expectedSsid = if (json.isNull("expectedSsid")) {
                    null
                } else {
                    json.optString("expectedSsid").ifEmpty { null }
                },
                mark = if (json.isNull("mark")) {
                    null
                } else {
                    json.optString("mark").ifEmpty { null }
                }
            )
        }
    }
}

/**
 * 一周的清单，落盘为 files/inspection/weeks/{周次}/manifest.json。
 * 这是本周所有班级状态的唯一数据源，键是班级 id。
 */
data class WeekManifest(
    val week: String,
    val rooms: Map<String, RoomRecord> = emptyMap(),
    val updatedAt: Long = 0L
) {
    val doneCount: Int get() = rooms.values.count { it.done }
    val shotCount: Int get() = rooms.values.sumOf { it.shots.size }

    fun record(id: String): RoomRecord? = rooms[id]

    fun withRoom(record: RoomRecord): WeekManifest =
        copy(rooms = rooms + (record.id to record), updatedAt = System.currentTimeMillis())

    fun toJson(): JSONObject {
        val roomObj = JSONObject()
        rooms.forEach { (key, value) -> roomObj.put(key, value.toJson()) }
        return JSONObject().apply {
            put("schemaVersion", SCHEMA_VERSION)
            put("week", week)
            put("updatedAt", updatedAt)
            put("rooms", roomObj)
        }
    }

    companion object {
        /**
         * 5：落盘粒度从「周」改成「天」，`week` 字段的取值变成 `2026-12-08` 这种形式。
         *    结构没变，只是这个清单代表的范围从一周变成一天 —— 周视图由
         *    [PeriodAggregator] 现场聚合，不落盘。
         * 4：完成状态改为由「有没有归档截图」推导，不再存 done 字段。
         * 3：RoomStatus 收成两档、ShotRecord 去掉 type、RoomRecord 增加 net。
         * 2 及更早的旧数据仍能读 —— 多余字段忽略，缺失字段走默认值。
         */
        const val SCHEMA_VERSION = 5

        fun empty(week: String) = WeekManifest(week = week)

        fun fromJson(text: String): WeekManifest? = runCatching {
            val json = JSONObject(text)
            val roomObj = json.optJSONObject("rooms") ?: JSONObject()
            val map = LinkedHashMap<String, RoomRecord>()
            val keys = roomObj.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                roomObj.optJSONObject(key)?.let { map[key] = RoomRecord.fromJson(it) }
            }
            WeekManifest(
                week = json.optString("week"),
                rooms = map,
                updatedAt = json.optLong("updatedAt", 0L)
            )
        }.getOrNull()
    }
}
