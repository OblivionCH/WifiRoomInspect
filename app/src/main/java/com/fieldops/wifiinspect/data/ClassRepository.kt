package com.fieldops.wifiinspect.data

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.Locale

/**
 * 年级 / 班级清单的读写。**一所学校一份**，文件路径由调用方给（[SchoolStore.classesFileOf]）。
 *
 * 1.9.0 之前这里写死 "读 assets/classes.json 铺 高一/高二/高三"、还把学校名塞在
 * 同一个文件的根节点上。改成多学校之后两件事都搬走了：
 * - 初始结构由建校时选的模板决定，写文件的是 [SchoolStore]（这里只负责读写已有清单）
 * - 学校名有了自己的注册表，不再跟着班级清单走 —— 加个班把校名冲掉这种事不会再发生
 *
 * id 生成规则：年级前缀 + 递增序号，如 G1-01。
 * 序号只增不减（[GradeBlock.nextSeq] 单独存），所以删掉 16 班再新增不会复用 G1-16，
 * 避免新班级意外继承旧班级已经归档的截图。
 */
class ClassRepository(private val file: File) {

    private data class ClassItem(val seq: Int, val label: String, val id: String)

    private data class GradeBlock(
        val name: String,
        val prefix: String,
        var nextSeq: Int,
        val classes: MutableList<ClassItem>
    )

    // ------------------------------------------------------------------ 读

    /**
     * 展平成按年级、班级顺序排好的列表。
     *
     * **按班名里的数字排，不按 [ClassItem.seq] 排。** `seq` 只增不减（见文件头注释），
     * 删掉 5 班再加一个「5班」拿到的是 seq=17，按 seq 排它会跑到最后一行末尾 ——
     * 用户看到的是一堆「1 2 3 4 6 7 … 16 5」。
     * 班名不是数字的（「实验班」）排在数字班之后，组内按班名字典序。
     */
    @Synchronized
    fun load(): List<RoomInfo> = readBlocks().flatMap { block ->
        block.classes
            .sortedWith(
                compareBy(
                    { ClassOrder.keyOf(it.label).first },
                    { ClassOrder.keyOf(it.label).second },
                    { it.label },
                    { it.seq }
                )
            )
            .map { RoomInfo(block.name, it.label, it.id) }
    }

    fun labelExists(grade: String, label: String): Boolean {
        val block = readBlocks().firstOrNull { it.name == grade } ?: return false
        return block.classes.any { it.label == label.trim() }
    }

    // ------------------------------------------------------------------ 写

    /** 往指定年级加一个班，返回最新的完整列表。 */
    @Synchronized
    fun addClass(grade: String, label: String): List<RoomInfo> {
        val blocks = readBlocks()
        val block = blocks.firstOrNull { it.name == grade }
            ?: throw IOException("找不到年级「$grade」")
        val seq = block.nextSeq
        val id = String.format(Locale.US, "%s-%02d", block.prefix, seq)
        val finalLabel = label.trim().ifEmpty { "${seq}班" }
        block.classes += ClassItem(seq, finalLabel, id)
        block.nextSeq = seq + 1
        writeBlocks(blocks)
        return load()
    }

    /**
     * 从清单里移除一个班。
     * 只改清单，**不删**已经归档的截图和清单记录 —— 数据比列表重要，
     * 误删了还能从磁盘找回来。
     */
    @Synchronized
    fun removeClass(id: String): List<RoomInfo> {
        val blocks = readBlocks()
        var removed = false
        blocks.forEach { block ->
            if (block.classes.removeAll { it.id == id }) removed = true
        }
        if (removed) writeBlocks(blocks)
        return load()
    }

    // ------------------------------------------------------------------ 内部

    private fun readBlocks(): List<GradeBlock> {
        val f = file
        if (!f.exists()) {
            val seeded = fallbackBlocks()
            writeBlocks(seeded)
            return seeded
        }
        val text = runCatching { f.readText(Charsets.UTF_8) }.getOrNull()
            ?: return fallbackBlocks()
        // 解析失败**不落盘**：文件坏了还能找人把 JSON 抠出来，
        // 拿默认结构覆盖一遍就真没了
        return parse(text) ?: fallbackBlocks()
    }

    private fun parse(text: String): List<GradeBlock>? = runCatching {
        val root = JSONObject(text)
        val array = root.optJSONArray("grades") ?: return null
        val blocks = ArrayList<GradeBlock>(array.length())
        for (i in 0 until array.length()) {
            val gradeObj = array.optJSONObject(i) ?: continue
            val name = gradeObj.optString("name").trim().ifEmpty { "未命名年级" }
            val prefix = gradeObj.optString("prefix").trim().ifEmpty { "G${i + 1}" }
            val classes = ArrayList<ClassItem>()
            val classArray = gradeObj.optJSONArray("classes")
            if (classArray != null) {
                for (j in 0 until classArray.length()) {
                    val item = classArray.optJSONObject(j) ?: continue
                    val id = item.optString("id").trim()
                    if (id.isEmpty()) continue
                    classes += ClassItem(
                        seq = item.optInt("seq", j + 1),
                        label = item.optString("label").trim().ifEmpty { id },
                        id = id
                    )
                }
            }
            val maxSeq = classes.maxOfOrNull { it.seq } ?: 0
            val nextSeq = gradeObj.optInt("nextSeq", maxSeq + 1).coerceAtLeast(maxSeq + 1)
            blocks += GradeBlock(name, prefix, nextSeq, classes)
        }
        blocks
    }.getOrNull()

    private fun writeBlocks(blocks: List<GradeBlock>) {
        val gradesArray = JSONArray()
        blocks.forEach { block ->
            val classArray = JSONArray()
            block.classes.sortedBy { it.seq }.forEach { item ->
                classArray.put(
                    JSONObject().apply {
                        put("seq", item.seq)
                        put("label", item.label)
                        put("id", item.id)
                    }
                )
            }
            gradesArray.put(
                JSONObject().apply {
                    put("name", block.name)
                    put("prefix", block.prefix)
                    put("nextSeq", block.nextSeq)
                    put("classes", classArray)
                }
            )
        }
        val root = JSONObject().apply {
            put("version", 1)
            put("grades", gradesArray)
        }
        val target = file
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, "${target.name}.tmp")
        tmp.writeText(root.toString(2), Charsets.UTF_8)
        if (!tmp.renameTo(target)) {
            target.writeText(root.toString(2), Charsets.UTF_8)
            tmp.delete()
        }
    }

    /**
     * 文件不存在 / 读坏时的兜底：一个年级、一个班。
     *
     * 1.9.0 之前这里铺的是「高一/高二/高三 各 16 个班」，因为 App 只服务一所高中。
     * 现在学段由建校时选的模板决定（[SchoolTemplate]），走到这个兜底说明
     * **建校流程没写成功**（理论上不会发生），此时铺 48 个班的假数据只会让人困惑
     * —— 「这学校怎么凭空多出三个年级」。给最小可用结构，让用户自己加。
     */
    private fun fallbackBlocks(): List<GradeBlock> = listOf(
        GradeBlock(
            name = "班级",
            prefix = "C1",
            nextSeq = 2,
            classes = arrayListOf(
                ClassItem(1, "1班", String.format(Locale.US, "%s-%02d", "C1", 1))
            )
        )
    )
}

/**
 * 班级在列表里的显示顺序。
 *
 * 按**班名里的数字**排，不按 `seq` —— `seq` 只增不减，删掉 5 班再加一个「5班」
 * 拿到的是 seq=17，按 seq 排它会跑到最后一行末尾，用户看到的是
 * 「1 2 3 4 6 7 … 16 5」。而 `seq` / `id` 不复用是故意的：id 一旦复用，
 * 新班就会继承旧班已经归档的截图。
 *
 * 单独抽出来是为了能直接写单元测试 —— 排序规则是纯函数，不该藏在
 * 需要 Context 的 ClassRepository 里面。
 */
internal object ClassOrder {

    /** 班名末尾的连续数字，「高一17班」→ 17。 */
    private val TRAILING_DIGITS = Regex("(\\d+)$")

    /**
     * 排序键：(是否非数字, 班号)。
     *
     * 「17班」→ (0, 17)；「实验班」→ (1, 0)，排在所有数字班之后。
     * 只看末尾的数字，所以「高一17班」这种写法也能排对。
     */
    fun keyOf(label: String): Pair<Int, Int> {
        val core = label.removeSuffix("班").trim()
        val digits = TRAILING_DIGITS.find(core)?.value?.toIntOrNull()
        return if (digits != null) 0 to digits else 1 to 0
    }

    /** 排序比较器，和 [ClassRepository.load] 里用的是同一份规则。 */
    fun comparator(): Comparator<String> =
        compareBy({ keyOf(it).first }, { keyOf(it).second }, { it })
}
