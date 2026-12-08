package com.fieldops.wifiinspect.data

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.Locale

/**
 * 巡检数据的本地存储。
 *
 * 目录结构（全部在 App 私有目录下，卸载即清理，不会污染相册）：
 * ```
 * files/inspection/
 *   periods/2026-12-08/                    ← 一个「天」一个目录
 *       manifest.json
 *       G1-01/images/2026-12-08_G1-01.png
 *   weeks/2026-W49/                        ← 1.7.0 之前的老结构，只读、只给迁移用
 *   room-meta.json                         ← 班级级元数据（每个班该连哪个 WiFi）
 *   migration.json                         ← 迁移标记
 * ```
 *
 * 为什么 1.7.0 从「周」改成「天」：测速结果是**某一天产生的**，图片文件名也带日期。
 * 按周存的话，"周三补测了两个班"和"周一测的"混在一个文件里，没法还原哪天做了什么。
 * 代价是多一层聚合 —— 见 [PeriodAggregator]：**只有「天」可写，周是投影**。
 *
 * 命名规则：一个班一天只留一张图，文件名是「归档日期 + 班级ID」，
 * 例如 2026-12-01_G1-01.png。日期在前，同一批导出后在文件管理器里
 * 天然按时间排好；班级 ID 是纯 ASCII，解压后不会乱码。
 *
 * 设计要点：
 * - manifest.json 是那一天状态的唯一数据源；图片文件名里的信息可以被反向解析出来，
 *   因此 [reconcileRoom] 能在两者不一致时（比如复制中断）自愈。
 * - 所有方法都是同步阻塞的，调用方必须放到 IO 线程（ViewModel 里已用 Dispatchers.IO 包裹）。
 * - 写方法是 `@Synchronized` 的：`updateRoom` 是「读-改-写」，归档、删图、测速结束
 *   三条路径都会调它，不串行化就会互相覆盖（后写的把先写的状态抹掉）。
 */
class InspectionStore(private val context: Context) {

    private val rootDir: File get() = File(context.filesDir, ROOT_DIR_NAME)
    private val periodsRoot: File get() = File(rootDir, PERIODS_DIR_NAME)
    private val legacyWeeksRoot: File get() = File(rootDir, LEGACY_WEEKS_DIR_NAME)

    /** 一个周期（天）的目录。1.7.0 起写入只用天 key，形如 `2026-12-08`。 */
    fun periodDir(period: String): File = File(periodsRoot, period)

    /** 1.7.0 之前的老目录（`weeks/2026-W49`）。只给迁移和老数据兼容读用。 */
    fun legacyWeekDir(week: String): File = File(legacyWeeksRoot, week)

    fun manifestFile(period: String): File = File(periodDir(period), FILE_MANIFEST)

    fun classDir(period: String, id: String): File = File(periodDir(period), sanitize(id))

    fun imageDir(period: String, id: String): File = File(classDir(period, id), "images")

    fun imageFile(period: String, id: String, fileName: String): File =
        File(imageDir(period, id), fileName)

    /** 老结构里的图片目录（`weeks/{周次}/{班级}/images`）。只给迁移用。 */
    fun legacyImageDir(week: String, id: String): File =
        File(File(legacyWeekDir(week), sanitize(id)), "images")

    /**
     * 磁盘上已有的所有**天**目录名。
     *
     * 以后做「日历标记」时用：扫一遍目录名就知道哪些天有数据，
     * 不用把每个 manifest 都读出来。
     */
    fun existingPeriods(): List<String> {
        if (!periodsRoot.isDirectory) return emptyList()
        return periodsRoot.listFiles()
            ?.filter { it.isDirectory }
            ?.map { it.name }
            ?: emptyList()
    }

    /** 老结构里已有的周目录。只剩迁移在用。 */
    fun legacyWeeks(): List<String> {
        if (!legacyWeeksRoot.isDirectory) return emptyList()
        return legacyWeeksRoot.listFiles()
            ?.filter { it.isDirectory }
            ?.map { it.name }
            ?: emptyList()
    }

    /**
     * 真正有数据的那些天 —— 判据是目录里有 `manifest.json`。
     *
     * 给日历画标记用。只看文件在不在，**不读内容**：48 个班 × N 天，
     * 每个 manifest 都解析一遍会在打开日历时卡一下。写了 manifest 就说明
     * 那天动过，空目录（迁移残留之类）不算。
     */
    fun daysWithManifest(): Set<String> {
        if (!periodsRoot.isDirectory) return emptySet()
        return periodsRoot.listFiles()
            ?.filter { it.isDirectory && File(it, FILE_MANIFEST).isFile }
            ?.map { it.name }
            ?.toSet()
            ?: emptySet()
    }

    // ---------------------------------------------------------------- manifest

    @Synchronized
    fun loadManifest(period: String): WeekManifest {
        val file = manifestFile(period)
        if (!file.exists()) return WeekManifest.empty(period)
        val text = runCatching { file.readText(Charsets.UTF_8) }.getOrNull()
            ?: return WeekManifest.empty(period)
        return WeekManifest.fromJson(text) ?: WeekManifest.empty(period)
    }

    /** 读 1.7.0 之前 `weeks/{周次}/manifest.json`。只给迁移和老数据兜底用。 */
    @Synchronized
    fun loadLegacyManifest(week: String): WeekManifest {
        val file = File(legacyWeekDir(week), FILE_MANIFEST)
        if (!file.exists()) return WeekManifest.empty(week)
        val text = runCatching { file.readText(Charsets.UTF_8) }.getOrNull()
            ?: return WeekManifest.empty(week)
        return WeekManifest.fromJson(text) ?: WeekManifest.empty(week)
    }

    @Synchronized
    fun saveManifest(manifest: WeekManifest) {
        val file = manifestFile(manifest.week)
        file.parentFile?.mkdirs()
        // 先写临时文件再改名，避免写一半断电导致清单损坏
        val tmp = File(file.parentFile, "$FILE_MANIFEST.tmp")
        tmp.writeText(manifest.toJson().toString(2), Charsets.UTF_8)
        if (file.exists() && !file.delete()) {
            // 极少见：删不掉就直接覆盖
            file.writeText(manifest.toJson().toString(2), Charsets.UTF_8)
            tmp.delete()
            return
        }
        if (!tmp.renameTo(file)) {
            file.writeText(manifest.toJson().toString(2), Charsets.UTF_8)
            tmp.delete()
        }
    }

    // ---------------------------------------------------------------- 导入截图

    /**
     * 把用户通过系统 Photo Picker 选中的图片复制进私有目录，按日期重命名。
     * 返回新生成的截图记录，调用方负责用 [replaceShot] 落盘。
     */
    fun importImage(period: String, id: String, dateKey: String, uri: Uri): ShotRecord {
        val dir = ensureImageDir(period, id)
        val ext = resolveExtension(uri)
        val fileName = buildFileName(id, dateKey, ext)
        val target = File(dir, fileName)

        val input = context.contentResolver.openInputStream(uri)
            ?: throw IOException("无法读取所选图片，请重新选择")
        try {
            input.use { ins ->
                FileOutputStream(target).use { outs -> ins.copyTo(outs, BUFFER_SIZE) }
            }
        } catch (e: Exception) {
            target.delete() // 复制失败不留半张图
            throw IOException("图片复制失败：${e.message}", e)
        }

        if (target.length() <= 0L) {
            target.delete()
            throw IOException("图片内容为空，可能已被其他 App 删除")
        }
        return ShotRecord(
            fileName = fileName,
            createdAt = System.currentTimeMillis(),
            sizeBytes = target.length()
        )
    }

    /** 把测速结果卡片直接写成 PNG，不经过相册。 */
    fun saveBitmap(period: String, id: String, dateKey: String, bitmap: Bitmap): ShotRecord {
        val dir = ensureImageDir(period, id)
        val fileName = buildFileName(id, dateKey, "png")
        val target = File(dir, fileName)
        try {
            FileOutputStream(target).use { out ->
                if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                    throw IOException("图片编码失败")
                }
            }
        } catch (e: Exception) {
            target.delete()
            throw IOException("保存截图失败：${e.message}", e)
        }
        if (target.length() <= 0L) {
            target.delete()
            throw IOException("生成的截图为空")
        }
        return ShotRecord(
            fileName = fileName,
            createdAt = System.currentTimeMillis(),
            sizeBytes = target.length()
        )
    }

    /**
     * 写入新截图并把该班**当天**的旧图全部删掉 —— 一个班一天只留一张。
     *
     * 顺序是「先更新清单、再删旧文件」：万一删到一半出错，清单里指向的仍是新图。
     */
    @Synchronized
    fun replaceShot(period: String, id: String, grade: String, shot: ShotRecord): WeekManifest {
        val manifest = updateRoom(period, id, grade) { it.copy(shots = listOf(shot)) }

        val dir = imageDir(period, id)
        dir.listFiles()?.forEach { file ->
            if (file.isFile && file.name != shot.fileName) {
                runCatching { file.delete() }
            }
        }
        return manifest
    }

    /**
     * 删掉某班当天的归档截图，同时把它从清单里摘掉。
     *
     * 顺序是「先删文件、再更新清单」：万一更新清单失败，磁盘上已经没有这张图，
     * 下次进页面 [reconcileRoom] 会把清单纠正成空的，状态最终仍然一致。
     * 反过来先更新清单再删文件，中途失败就会留下一张"看不见但占空间"的孤儿图。
     *
     * 删完 shots 为空，[RoomRecord.done] 自动变 false —— 这个班回到未完成。
     */
    @Synchronized
    fun deleteShot(period: String, id: String, grade: String, fileName: String): WeekManifest {
        val file = imageFile(period, id, fileName)
        // 文件可能已经被别处清掉了（比如用户手动删过），这时不该报错挡住清单更新
        if (file.exists() && !file.delete()) {
            throw IOException("删除失败，文件可能正被占用")
        }
        return updateRoom(period, id, grade) { record ->
            record.copy(shots = record.shots.filterNot { it.fileName == fileName })
        }
    }

    /**
     * 以磁盘为准校正某个班级的截图列表。
     * 场景：复制成功但写 manifest 前被杀进程、用户手动删了文件、历史数据迁移。
     *
     * 每班每天只留一张，所以磁盘上若有多个（旧版本遗留），只认最新的那个；
     * 旧文件不主动删 —— 那是用户的历史数据，等下次归档时由 [replaceShot] 清理。
     */
    @Synchronized
    fun reconcileRoom(period: String, id: String, grade: String): WeekManifest {
        val manifest = loadManifest(period)
        val existing = manifest.rooms[id] ?: RoomRecord(grade = grade, id = id)
        val latest = imageDir(period, id).listFiles()
            ?.filter { it.isFile }
            ?.maxByOrNull { it.lastModified() }

        val merged = if (latest == null) {
            emptyList()
        } else {
            listOf(
                existing.shots.firstOrNull { it.fileName == latest.name }
                    ?: ShotRecord(
                        fileName = latest.name,
                        createdAt = latest.lastModified(),
                        sizeBytes = latest.length()
                    )
            )
        }
        if (merged.map { it.fileName } == existing.shots.map { it.fileName }) return manifest

        val updated = manifest.withRoom(existing.copy(shots = merged))
        saveManifest(updated)
        return updated
    }

    // ---------------------------------------------------------------- 更新状态

    /**
     * 读取-修改-写回某个班级的记录。[transform] 拿到当前记录（不存在则新建），返回修改后的记录。
     */
    @Synchronized
    fun updateRoom(
        period: String,
        id: String,
        grade: String,
        transform: (RoomRecord) -> RoomRecord
    ): WeekManifest {
        val manifest = loadManifest(period)
        val current = manifest.rooms[id] ?: RoomRecord(grade = grade, id = id)
        val updated = transform(current).copy(
            grade = grade.ifEmpty { current.grade },
            id = id,
            updatedAt = System.currentTimeMillis()
        )
        val newManifest = manifest.withRoom(updated)
        saveManifest(newManifest)
        return newManifest
    }

    // ---------------------------------------------------------------- 统计

    /** 某个周期目录的总大小（字节），导出前展示用。 */
    fun periodSizeBytes(period: String): Long {
        val dir = periodDir(period)
        if (!dir.exists()) return 0L
        return dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    // ---------------------------------------------------------------- 内部工具

    private fun ensureImageDir(period: String, id: String): File {
        val dir = imageDir(period, id)
        if (!dir.exists() && !dir.mkdirs()) throw IOException("无法创建图片目录：${dir.absolutePath}")
        return dir
    }

    /** 2026-12-01_G1-01.png */
    private fun buildFileName(id: String, dateKey: String, ext: String): String =
        "${sanitize(dateKey)}_${sanitize(id)}.$ext"

    /** 文件名只保留字母数字和 - _，中文班级名也能安全落盘。 */
    private fun sanitize(value: String): String =
        value.trim().replace(Regex("[^A-Za-z0-9\\-_]"), "-").ifEmpty { "unnamed" }

    /** 保留原始图片格式，避免把 JPEG 硬改名成 png 导致个别看图软件打不开。 */
    private fun resolveExtension(uri: Uri): String {
        val mime = runCatching { context.contentResolver.getType(uri) }.getOrNull()?.lowercase(Locale.US)
        return when (mime) {
            "image/png" -> "png"
            "image/jpeg", "image/jpg" -> "jpg"
            "image/webp" -> "webp"
            "image/gif" -> "gif"
            "image/heic", "image/heif" -> "heic"
            else -> {
                val fromPath = uri.lastPathSegment?.substringAfterLast('.', "")?.lowercase(Locale.US)
                if (fromPath != null && fromPath in KNOWN_EXTENSIONS) fromPath else "png"
            }
        }
    }

    companion object {
        /** 数据根目录名。RoomMetaStore / PeriodMigrator 也落在它下面，所以不私有。 */
        const val ROOT_DIR_NAME = "inspection"
        const val PERIODS_DIR_NAME = "periods"
        const val LEGACY_WEEKS_DIR_NAME = "weeks"
        const val FILE_MANIFEST = "manifest.json"

        private const val BUFFER_SIZE = 64 * 1024
        private val KNOWN_EXTENSIONS = setOf("png", "jpg", "jpeg", "webp", "gif", "heic")
    }
}
