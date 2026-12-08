package com.fieldops.wifiinspect.data

import android.content.Context
import com.fieldops.wifiinspect.util.WeekUtil
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * 把 1.7.0 之前的「按周存」搬到「按天存」。
 *
 * 老结构是 `weeks/2026-W49/`，一个目录里混了一周好几天的记录；新结构是
 * `periods/2026-12-08/`。搬迁的唯一难点是**判断每条记录属于哪天**：
 *
 * 1. 优先 `net.testedAt` —— 测速发生的那一刻，最准
 * 2. 没有测速记录就看截图的 `createdAt`
 * 3. 都没有（理论上不会）就归到该 ISO 周的周一
 *
 * **硬约束：copy 不 move。** 老 `weeks/` 目录一个字节都不动。理由是迁移逻辑
 * 一旦有 bug，原始数据还在，能重来；而 move 出去之后再想回滚就难了。
 * 磁盘上会短暂有两份数据，等真机确认新目录齐了再手动删。
 *
 * 幂等性：靠 `migration.json` 的 `periodsMigrated` 标记跳过重复执行；
 * 即使标记没写成（进程被杀），重跑也只是"把已有的图再检查一遍、把同样的
 * manifest 再写一遍"，结果一样。
 */
class PeriodMigrator(
    private val context: Context,
    private val store: InspectionStore
) {

    private val flagFile: File
        get() = File(File(context.filesDir, InspectionStore.ROOT_DIR_NAME), FLAG_FILE)

    /**
     * 需要时执行迁移。返回 true 表示这次真的搬了东西。
     *
     * 调用方必须放在 IO 线程 —— 会复制图片，几十 MB 量级。
     */
    @Synchronized
    fun migrateIfNeeded(): Boolean {
        if (isDone()) return false

        val legacyWeeks = store.legacyWeeks()
        if (legacyWeeks.isEmpty()) {
            // 全新安装，没什么可迁的。标记写上，免得每次冷启动都扫目录
            writeFlag()
            return false
        }

        // day -> (班级 id -> 记录)。同一天收到多个班的记录，最后统一写一次 manifest
        val buckets = LinkedHashMap<String, MutableMap<String, RoomRecord>>()

        legacyWeeks.forEach { week ->
            val manifest = store.loadLegacyManifest(week)
            if (manifest.rooms.isEmpty()) return@forEach

            manifest.rooms.values.forEach { record ->
                val day = resolveDay(record, week)
                val copied = copyImages(week, day, record)
                if (!copied) return@forEach // 图搬不过去就别写记录，免得出现"有记录没图"

                val bucket = buckets.getOrPut(day) { LinkedHashMap() }
                val existing = bucket[record.id]
                // 同一天理论上只会有一条，但老数据可能因重复归档产生多条，取新的
                if (existing == null || weightOf(record) >= weightOf(existing)) {
                    bucket[record.id] = record
                }
            }
        }

        // 逐天落盘。已存在的那天不覆盖 —— 说明用户升级后已经在新结构里测过，
        // 那段数据比老数据新，不能被搬过来的东西盖掉
        buckets.forEach { (day, rooms) ->
            val file = store.manifestFile(day)
            if (file.exists()) return@forEach

            val manifest = WeekManifest(week = day, rooms = rooms)
            store.saveManifest(manifest)
        }

        writeFlag()
        return true
    }

    fun isDone(): Boolean {
        if (!flagFile.exists()) return false
        val text = runCatching { flagFile.readText(Charsets.UTF_8) }.getOrNull() ?: return false
        val json = runCatching { JSONObject(text) }.getOrNull() ?: return false
        return json.optInt(FIELD, 0) == 1
    }

    /**
     * 这条记录属于哪一天。
     *
     * 时间戳转日期必须走系统时区：`2026-12-01 07:30` 在东八区是 1 号，
     * 用 UTC 会算成 11 月 30 号，整批数据错位一天。
     */
    private fun resolveDay(record: RoomRecord, week: String): String {
        record.net?.testedAt?.takeIf { it > 0L }?.let { return dayOf(it) }
        record.shots.maxOfOrNull { it.createdAt }?.takeIf { it > 0L }?.let { return dayOf(it) }
        // 兜底：该 ISO 周的周一
        return WeekUtil.daysOfWeek(week).firstOrNull()
            ?: LocalDate.now().format(DATE)
    }

    private fun dayOf(epochMs: Long): String =
        Instant.ofEpochMilli(epochMs)
            .atZone(ZoneId.systemDefault())
            .toLocalDate()
            .format(DATE)

    /**
     * 把这条记录引用的图片从老目录复制到新目录。
     *
     * 目标已存在就跳过 —— 重跑时不必覆盖，内容本来就一样。
     * 源文件不存在时返回 false：记录里写着有图但磁盘上没有，这条不搬，
     * 免得新结构里出现"清单说有、点开没有"的残缺记录。
     */
    private fun copyImages(week: String, day: String, record: RoomRecord): Boolean {
        if (record.shots.isEmpty()) return true // 只测了速没归档，没有文件要搬
        val srcDir = store.legacyImageDir(week, record.id)
        if (!srcDir.isDirectory) return false

        val dstDir = store.imageDir(day, record.id)
        var allCopied = true

        record.shots.forEach { shot ->
            val src = File(srcDir, shot.fileName)
            if (!src.isFile) {
                allCopied = false
                return@forEach
            }
            val dst = File(dstDir, shot.fileName)
            if (dst.isFile && dst.length() == src.length()) return@forEach // 已经搬过

            if (!dstDir.exists() && !dstDir.mkdirs()) {
                allCopied = false
                return@forEach
            }
            runCatching { src.copyTo(dst, overwrite = true) }
                .onFailure { allCopied = false }
        }
        return allCopied
    }

    private fun weightOf(record: RoomRecord): Long =
        record.net?.testedAt?.takeIf { it > 0L }
            ?: record.shots.maxOfOrNull { it.createdAt }
            ?: record.updatedAt

    private fun writeFlag() {
        runCatching {
            flagFile.parentFile?.mkdirs()
            flagFile.writeText(JSONObject().put(FIELD, 1).toString(2), Charsets.UTF_8)
        }
    }

    private companion object {
        const val FLAG_FILE = "migration.json"
        const val FIELD = "periodsMigrated"
        val DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.US)
    }
}
