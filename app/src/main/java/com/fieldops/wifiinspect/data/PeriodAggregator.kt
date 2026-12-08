package com.fieldops.wifiinspect.data

import com.fieldops.wifiinspect.util.WeekUtil

/**
 * 某个周期内的只读快照。
 *
 * 除了合成好的 manifest，还要记住**每个班的记录来自哪一天** ——
 * 聚合之后截图散在不同天目录里，导出和预览都得靠这个把文件找回来。
 */
data class PeriodSnapshot(
    val weekKey: String,
    val manifest: WeekManifest,
    /** 班级 id → 这条记录所在的天 key（形如 2026-12-08） */
    val dayOfRoom: Map<String, String> = emptyMap()
) {
    val doneCount: Int get() = manifest.doneCount
}

/**
 * 周聚合：把某一 ISO 周下的 7 个「天」目录合成一个只读视图。
 *
 * 为什么要有这层：1.7.0 起数据按**天**落盘（`periods/2026-12-08/`），
 * 因为测速结果是"某一天产生的"，图片文件名也带日期。但现场看的是**周** ——
 * 一周跑一轮 48 个班，界面上的进度得是 43/48 而不是"今天测了几个"。
 *
 * 所以：**只有「天」可写，周是投影。** 这样 [InspectionStore] 的写方法完全不用改，
 * 读的时候多一层聚合就行。
 *
 * ISO 周怎么算、某周包含哪 7 天，全部委托给 [WeekUtil] —— 那套算法在整个
 * 工程里只有一份，别处再写一遍就会漂移。
 *
 * 聚合规则（必须定死，否则会出现"同一张图算两次"或"结论和截图对不上"）：
 * 1. 扫本周 7 个天目录的 manifest
 * 2. 每个班只取权重最高的一条
 * 3. 截图跟着那条记录走，**不单独取最新图** —— 否则会出现结论是周一的、
 *    图是周三的，归档证据就对不上了
 */
object PeriodAggregator {

    /**
     * 聚合一周。
     *
     * [store] 的 `loadManifest` 一个天目录都没有时返回空清单，不会抛异常，
     * 所以"这一周还没开始"和"这一周跑完了"走的是同一条路径。
     */
    fun aggregate(store: InspectionStore, weekKey: String): PeriodSnapshot {
        val days = WeekUtil.daysOfWeek(weekKey)
        if (days.isEmpty()) {
            return PeriodSnapshot(weekKey, WeekManifest.empty(weekKey))
        }

        // id -> (day, record)，保留权重最高的那条
        val best = LinkedHashMap<String, Pair<String, RoomRecord>>()
        days.forEach { day ->
            val manifest = store.loadManifest(day)
            manifest.rooms.forEach { (id, record) ->
                val current = best[id]
                if (current == null || weightOf(record) > weightOf(current.second)) {
                    best[id] = day to record
                }
            }
        }

        val rooms = best.mapValues { it.value.second }
        val dayOfRoom = best.mapValues { it.value.first }
        return PeriodSnapshot(
            weekKey = weekKey,
            manifest = WeekManifest(week = weekKey, rooms = rooms),
            dayOfRoom = dayOfRoom
        )
    }

    /**
     * 判断"哪条更新"的依据。
     *
     * 优先用 `net.testedAt`：那是这条记录的**事实时间**，比 `updatedAt` 靠谱 ——
     * `updatedAt` 会被"删了一张图"这种操作刷新，但测速时间没变。
     * 没有测速记录时退回截图时间，再退回 `updatedAt`。
     */
    fun weightOf(record: RoomRecord): Long =
        record.net?.testedAt?.takeIf { it > 0L }
            ?: record.shots.maxOfOrNull { it.createdAt }
            ?: record.updatedAt
}
