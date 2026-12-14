package com.fieldops.wifiinspect.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.Locale

/** 注册表里的一所学校。[id] 同时是它在 `files/schools/` 下的目录名。 */
data class SchoolEntry(
    val id: String,
    val name: String,
    /** 建校时选的模板 key，只用来说明"这所学校是怎么铺出来的"，不参与逻辑。 */
    val template: String,
    val createdAt: Long
) {
    /** `s1` → `S1`，调试和日志里用，界面上不显示。 */
    val shortId: String get() = id.uppercase(Locale.US)
}

/** 学校列表页一行用的汇总：[entry] 之外带上"有几个年级、几个班"。 */
data class SchoolSummary(
    val entry: SchoolEntry,
    val grades: Int,
    val classes: Int
)

/**
 * 学校清单（注册表）与每所学校数据目录的管理。
 *
 * 目录结构：
 * ```
 * files/
 *   schools.json                 ← 注册表：有哪些学校、各叫什么
 *   schools/
 *     s1/
 *       classes.json             ← 这所学校的年级 / 班级清单
 *       inspection/              ← 这所学校的巡检数据（periods / room-meta.json / term.json …）
 *     s2/ …
 * ```
 *
 * 为什么学校一层要单独开目录、而不是在一个 classes.json 里塞多个学校：
 * **巡检数据是按班级 id 找图的**（`periods/{天}/{班级id}/images`）。两所学校都叫
 * 「高一1班」时，如果共用一层目录，id 一撞就互相覆盖截图 —— 而这正是"换个学校
 * 接着用"最常见的场景（同一个老师带两个校区、隔壁学校来借设备）。一户一个目录，
 * 撞了也只是各自目录里的同名文件，互不影响。
 *
 * **1.9.0 之前的数据怎么上来**：老版本只有 `files/classes.json` + `files/inspection/`，
 * 没有学校的概念。首次启动时 [load] 会把它们**复制**成 `s1`（校名从老
 * `classes.json` 的 `school` 字段读，读不到就是弘益）。原有的两份**一个字节都不动** ——
 * 万一迁移有 bug，原始数据还在，能重来；确认没问题了再手动删。
 */
class SchoolStore(private val context: Context) {

    private val registry: File get() = File(context.filesDir, REGISTRY_FILE)
    private val schoolsRoot: File get() = File(context.filesDir, SCHOOLS_DIR_NAME)

    /** 某所学校的数据目录（`files/schools/s1`）。 */
    fun dirOf(id: String): File = File(schoolsRoot, id)

    fun classesFileOf(id: String): File = File(dirOf(id), CLASSES_FILE)

    fun inspectionDirOf(id: String): File = File(dirOf(id), InspectionStore.ROOT_DIR_NAME)

    // ------------------------------------------------------------------ 读

    /**
     * 读出全部学校。**首次调用会顺手做老数据迁移**（见类注释）。
     *
     * 迁移复制失败时返回空清单且**不写注册表** —— 下次启动会重试。
     * 反过来先写注册表再复制，一旦中途失败，用户就永远看不到自己原来的数据了。
     */
    @Synchronized
    fun load(): List<SchoolEntry> {
        val file = registry
        if (file.isFile) {
            val text = runCatching { file.readText(Charsets.UTF_8) }.getOrNull()
            return parseRegistry(text) ?: brokenRegistryFallback(file)
        }
        return importLegacy()
    }

    /** 单所学校。找不到返回 null（学校被删掉了、id 是手改的）。 */
    @Synchronized
    fun find(id: String): SchoolEntry? = load().firstOrNull { it.id == id }

    /**
     * 学校列表页要的完整数据：清单 + 每所学校的年级数、班级数。
     *
     * 顺手把"有几个班"读出来，是因为卡片上不显示这个的话，用户在两所名字相近的
     * 学校之间只能靠猜 —— 而"3 个年级 · 48 个班"一眼就能确认是自己那所。
     * 每个 classes.json 只有几 KB，两三所学校一次读十几个毫秒。
     */
    @Synchronized
    fun loadAll(): List<SchoolSummary> = load().map { entry ->
        val rooms = runCatching { ClassRepository(classesFileOf(entry.id)).load() }
            .getOrDefault(emptyList())
        SchoolSummary(
            entry = entry,
            grades = rooms.map { it.grade }.distinct().size,
            classes = rooms.size
        )
    }

    // ------------------------------------------------------------------ 写

    /**
     * 新建一所学校，铺好班级清单，返回新条目。
     *
     * 校名不合规时抛 [IllegalArgumentException]（消息可直接进 Snackbar）；
     * 建目录失败抛 [IOException]。
     */
    @Synchronized
    fun add(rawName: String, template: SchoolTemplate): SchoolEntry {
        val schools = load().toMutableList()
        SchoolRules.checkName(rawName, schools.map { it.name })?.let {
            throw IllegalArgumentException(it)
        }

        val id = SchoolRules.nextId(schools.map { it.id } + existingDirIds())
        val dir = dirOf(id)
        if (!dir.exists() && !dir.mkdirs()) {
            throw IOException("无法创建目录：${dir.absolutePath}")
        }

        // 先写 classes.json 再进注册表：反过来的话，用户可能在
        // 「学校已存在、清单还没写」的瞬间点进去，看到空列表还以为学校建坏了
        writeSeedClasses(classesFileOf(id), SchoolRules.gradesOf(template))

        val entry = SchoolEntry(
            id = id,
            name = SchoolRules.normalizeName(rawName),
            template = template.key,
            createdAt = System.currentTimeMillis()
        )
        schools += entry
        writeRegistry(schools)
        return entry
    }

    /** 改名。只改注册表，目录名（= id）不变 —— 改目录会让所有已归档的绝对路径失效。 */
    @Synchronized
    fun rename(id: String, rawName: String): SchoolEntry {
        val schools = load().toMutableList()
        val index = schools.indexOfFirst { it.id == id }
        if (index < 0) throw IOException("找不到这所学校")
        val self = schools[index]
        SchoolRules.checkName(rawName, schools.map { it.name }, self = self.name)?.let {
            throw IllegalArgumentException(it)
        }
        val updated = self.copy(name = SchoolRules.normalizeName(rawName))
        schools[index] = updated
        writeRegistry(schools)
        return updated
    }

    /**
     * 删掉一所学校：先出注册表，目录**挪进 `schools/_trash/`，不删**。
     *
     * 界面上的确认框已经说清「截图会一起移出」，但删还是要留后路：
     * 老师一整个学期的巡检截图，误删之后没有第二次机会。
     */
    @Synchronized
    fun remove(id: String): SchoolEntry {
        val schools = load().toMutableList()
        val entry = schools.firstOrNull { it.id == id } ?: throw IOException("找不到这所学校")
        writeRegistry(schools.filterNot { it.id == id })

        val dir = dirOf(id)
        if (dir.exists()) {
            val trash = File(schoolsRoot, TRASH_DIR_NAME)
            runCatching { trash.mkdirs() }
            val target = File(trash, "$id-${System.currentTimeMillis()}")
            // 挪不动也不报错：注册表里已经没有了，用户看到的就是"删掉了"；
            // 目录留在原地只是多占点空间，下次同 id 也不会被复用（nextId 只看 max）
            runCatching { dir.renameTo(target) }
        }
        return entry
    }

    // ---------------------------------------------------------------- 老数据迁移

    /**
     * 1.9.0 之前装的 App：只有 `files/classes.json` + `files/inspection/`。
     * 复制成 `s1`，原文件不动。
     */
    private fun importLegacy(): List<SchoolEntry> {
        val legacyClasses = File(context.filesDir, LEGACY_CLASSES_FILE)
        val legacyInspection = File(context.filesDir, InspectionStore.ROOT_DIR_NAME)
        if (!legacyClasses.isFile && !legacyInspection.isDirectory) {
            // 全新安装：什么都没铺，注册表写成空清单，界面直接进「添加学校」。
            // 写空文件和"文件不存在"必须区分开，否则每次冷启动都往这儿跑一遍
            writeRegistry(emptyList())
            return emptyList()
        }

        // 注意用 firstId 而不是 nextId：这次是接管老数据，必须是 s1，
        // 这样用户升级后看到的还是原来那所学校，只是名字下面多了个学校列表
        val id = "s1"
        try {
            val classes = classesFileOf(id)
            classes.parentFile?.mkdirs()
            if (legacyClasses.isFile) copyFile(legacyClasses, classes)
            if (legacyInspection.isDirectory) copyTree(legacyInspection, inspectionDirOf(id))
        } catch (e: IOException) {
            // 复制失败：不写注册表，下次启动重试。原数据还在，什么也没丢
            return emptyList()
        }

        val entry = SchoolEntry(
            id = id,
            name = legacySchoolName(legacyClasses) ?: DEFAULT_SCHOOL,
            template = TEMPLATE_LEGACY,
            createdAt = System.currentTimeMillis()
        )
        writeRegistry(listOf(entry))
        return listOf(entry)
    }

    /** 老 `classes.json` 根节点上的 `school` 字段。没有就用默认校名。 */
    private fun legacySchoolName(file: File): String? = runCatching {
        JSONObject(file.readText(Charsets.UTF_8)).optString("school").trim()
    }.getOrNull()?.takeIf { it.isNotEmpty() }

    /**
     * 递归复制。目标已存在且长度一致就跳过 —— 复制一半被杀进程之后，
     * 下次启动能接着复制，不会因为"目标已存在"而漏文件。
     */
    private fun copyTree(src: File, dst: File) {
        if (src.isFile) {
            copyFile(src, dst)
            return
        }
        if (!dst.exists() && !dst.mkdirs()) throw IOException("无法创建目录：${dst.absolutePath}")
        src.listFiles()?.forEach { child ->
            val target = File(dst, child.name)
            if (child.isDirectory) {
                copyTree(child, target)
            } else if (!target.isFile || target.length() != child.length()) {
                copyFile(child, target)
            }
        }
    }

    private fun copyFile(src: File, dst: File) {
        dst.parentFile?.mkdirs()
        val tmp = File(dst.parentFile, "${dst.name}.tmp")
        try {
            src.inputStream().use { ins ->
                tmp.outputStream().use { outs -> ins.copyTo(outs, BUFFER_SIZE) }
            }
            if (dst.exists()) dst.delete()
            if (!tmp.renameTo(dst)) {
                tmp.copyTo(dst, overwrite = true)
                tmp.delete()
            }
        } catch (e: Exception) {
            tmp.delete()
            throw IOException("复制 ${src.name} 失败：${e.message}", e)
        }
    }

    // ---------------------------------------------------------------- 注册表读写

    private fun parseRegistry(text: String?): List<SchoolEntry>? {
        if (text.isNullOrBlank()) return null
        return runCatching {
            val array = JSONObject(text).optJSONArray(FIELD_SCHOOLS)
            val list = ArrayList<SchoolEntry>(array?.length() ?: 0)
            if (array != null) {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val id = obj.optString("id").trim()
                    // id 是目录名，格式不对的直接跳过：读了它只会让后面拼出一个不存在的路径
                    if (!SchoolRules.isValidId(id)) continue
                    val name = SchoolRules.normalizeName(obj.optString("name"))
                    list += SchoolEntry(
                        id = id,
                        name = name.ifEmpty { id },
                        template = obj.optString("template").trim().ifEmpty { TEMPLATE_LEGACY },
                        createdAt = obj.optLong("createdAt", 0L)
                    )
                }
            }
            list
        }.getOrNull()
    }

    /**
     * 注册表读不出来（被写坏 / 手改错）。
     *
     * **不静默覆盖**：先改名成 `schools.json.broken-<时间戳>` 留证，
     * 再回退到「扫目录」—— 磁盘上 `schools/sN` 目录还在，就说明数据还在，
     * 至少让用户能点进去把截图导出来，而不是打开 App 看到一片空白。
     */
    private fun brokenRegistryFallback(file: File): List<SchoolEntry> {
        runCatching { file.renameTo(File(file.parentFile, "$REGISTRY_FILE.broken-${System.currentTimeMillis()}")) }
        val recovered = existingDirIds()
            .sortedBy { id -> id.removePrefix("s").toIntOrNull() ?: Int.MAX_VALUE }
            .map { id ->
                SchoolEntry(
                    id = id,
                    name = "恢复的学校 $id",
                    template = TEMPLATE_LEGACY,
                    createdAt = 0L
                )
            }
        if (recovered.isNotEmpty()) writeRegistry(recovered)
        return recovered
    }

    private fun writeRegistry(schools: List<SchoolEntry>) {
        val array = JSONArray()
        schools.forEach { school ->
            array.put(
                JSONObject().apply {
                    put("id", school.id)
                    put("name", school.name)
                    put("template", school.template)
                    put("createdAt", school.createdAt)
                }
            )
        }
        val root = JSONObject().apply {
            put("version", REGISTRY_VERSION)
            put("schools", array)
        }
        val target = registry
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, "$REGISTRY_FILE.tmp")
        tmp.writeText(root.toString(2), Charsets.UTF_8)
        if (target.exists() && !target.delete()) {
            target.writeText(root.toString(2), Charsets.UTF_8)
            tmp.delete()
            return
        }
        if (!tmp.renameTo(target)) {
            target.writeText(root.toString(2), Charsets.UTF_8)
            tmp.delete()
        }
    }

    /** 磁盘上已经存在的学校目录名。用来防止 nextId 撞上"注册表里没有但目录还在"的孤儿目录。 */
    private fun existingDirIds(): List<String> {
        if (!schoolsRoot.isDirectory) return emptyList()
        return schoolsRoot.listFiles()
            ?.filter { it.isDirectory && SchoolRules.isValidId(it.name) }
            ?.map { it.name }
            ?: emptyList()
    }

    /** 按模板铺 classes.json。格式和 [ClassRepository] 读的是同一套。 */
    private fun writeSeedClasses(target: File, plans: List<GradePlan>) {
        val grades = JSONArray()
        plans.forEach { plan ->
            val classes = JSONArray()
            for (seq in 1..plan.count) {
                classes.put(
                    JSONObject().apply {
                        put("seq", seq)
                        put("label", "${seq}班")
                        put("id", String.format(Locale.US, "%s-%02d", plan.prefix, seq))
                    }
                )
            }
            grades.put(
                JSONObject().apply {
                    put("name", plan.name)
                    put("prefix", plan.prefix)
                    put("nextSeq", plan.count + 1)
                    put("classes", classes)
                }
            )
        }
        val root = JSONObject().apply {
            put("version", 1)
            put("grades", grades)
        }
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, "${target.name}.tmp")
        tmp.writeText(root.toString(2), Charsets.UTF_8)
        if (!tmp.renameTo(target)) {
            target.writeText(root.toString(2), Charsets.UTF_8)
            tmp.delete()
        }
    }

    companion object {
        private const val REGISTRY_FILE = "schools.json"
        private const val SCHOOLS_DIR_NAME = "schools"
        private const val CLASSES_FILE = "classes.json"
        private const val TRASH_DIR_NAME = "_trash"
        private const val LEGACY_CLASSES_FILE = "classes.json"
        private const val REGISTRY_VERSION = 1
        private const val BUFFER_SIZE = 64 * 1024

        /** 注册表里学校数组的字段名。 */
        private const val FIELD_SCHOOLS = "schools"

        /** 老版本迁移上来的那所学校的 template 值。不是 [SchoolTemplate]，没有对应的枚举常量。 */
        const val TEMPLATE_LEGACY = "legacy"

        /** 老数据里读不到校名时用它。1.8.x 及以前写死在 ClassRepository 里。 */
        const val DEFAULT_SCHOOL = "弘益高级中学"
    }
}
