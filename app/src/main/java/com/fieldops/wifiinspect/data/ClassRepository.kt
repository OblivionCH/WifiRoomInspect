package com.fieldops.wifiinspect.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.Locale

/**
 * 年级 / 班级清单的读写。
 *
 * 首次启动时从 assets/classes.json 生成默认结构（高一/高二/高三 各 16 个班），
 * 写进 App 私有目录的 classes.json；之后一切以这个文件为准，用户增删班级改的都是它。
 * assets 只当初始模板，不会被改。
 *
 * id 生成规则：年级前缀 + 递增序号，如 G1-01。
 * 序号只增不减（[GradeBlock.nextSeq] 单独存），所以删掉 16 班再新增不会复用 G1-16，
 * 避免新班级意外继承旧班级已经归档的截图。
 */
class ClassRepository(private val context: Context) {

    private val file: File get() = File(context.filesDir, FILE_NAME)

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

    /**
     * 学校名。会出现在归档截图的标题行里，作为「这张图是哪个学校」的标识。
     *
     * 存在 classes.json 的根节点上，和年级清单放同一个文件。**改校名要改
     * `assets/classes.json` 再重新编译** —— 手机上那份是 App 私有目录里的，
     * 用户改不到（和班级增删不一样，那个有界面）。
     * 读不到时（老版本生成的清单里没有这个字段）用 [DEFAULT_SCHOOL] 兜底。
     */
    @Synchronized
    fun schoolName(): String {
        val text = runCatching { file.readText(Charsets.UTF_8) }.getOrNull()
        val raw = text?.let { runCatching { JSONObject(it).optString("school") }.getOrNull() }
        return raw?.trim()?.takeIf { it.isNotEmpty() } ?: DEFAULT_SCHOOL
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
            val seeded = seedFromAssets()
            writeBlocks(seeded)
            return seeded
        }
        val text = runCatching { f.readText(Charsets.UTF_8) }.getOrNull()
            ?: return seedFromAssets()
        return parse(text) ?: seedFromAssets()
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
        // 学校名不在 GradeBlock 里，是根节点的一个标量。重写文件时必须先把它捞出来
        // 再塞回去，否则用户加一个班，「弘益高级中学」就被抹掉了
        val school = resolveSchoolForWrite()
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
            put("school", school)
            put("grades", gradesArray)
        }
        val target = file
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, "$FILE_NAME.tmp")
        tmp.writeText(root.toString(2), Charsets.UTF_8)
        if (!tmp.renameTo(target)) {
            target.writeText(root.toString(2), Charsets.UTF_8)
            tmp.delete()
        }
    }

    /**
     * 重写清单时要保留的学校名：优先沿用已经在手机上的那份，
     * 还没有落盘文件（首次 seed）就去 assets 里取，最后才用常量兜底。
     */
    private fun resolveSchoolForWrite(): String {
        val f = file
        if (f.exists()) {
            runCatching { JSONObject(f.readText(Charsets.UTF_8)).optString("school") }
                .getOrNull()?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        }
        val fromAsset = runCatching {
            context.assets.open(ASSET_NAME).bufferedReader(Charsets.UTF_8).use { it.readText() }
        }.getOrNull()?.let { runCatching { JSONObject(it).optString("school") }.getOrNull() }
        return fromAsset?.trim()?.takeIf { it.isNotEmpty() } ?: DEFAULT_SCHOOL
    }

    /** 从 assets/classes.json 生成默认结构：每个年级按 count 铺班级。 */
    private fun seedFromAssets(): List<GradeBlock> {
        val raw = runCatching {
            context.assets.open(ASSET_NAME).bufferedReader(Charsets.UTF_8).use { it.readText() }
        }.getOrNull() ?: DEFAULT_ASSET

        return runCatching {
            val array = JSONObject(raw).optJSONArray("grades") ?: JSONArray()
            val blocks = ArrayList<GradeBlock>(array.length())
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val name = obj.optString("name").trim().ifEmpty { "年级${i + 1}" }
                val prefix = obj.optString("prefix").trim().ifEmpty { "G${i + 1}" }
                val count = obj.optInt("count", 16).coerceIn(1, 99)
                val classes = ArrayList<ClassItem>(count)
                for (seq in 1..count) {
                    classes += ClassItem(
                        seq = seq,
                        label = "${seq}班",
                        id = String.format(Locale.US, "%s-%02d", prefix, seq)
                    )
                }
                blocks += GradeBlock(name, prefix, count + 1, classes)
            }
            if (blocks.isEmpty()) fallbackBlocks() else blocks
        }.getOrDefault(fallbackBlocks())
    }

    private fun fallbackBlocks(): List<GradeBlock> = listOf("高一" to "G1", "高二" to "G2", "高三" to "G3")
        .mapIndexed { index, (name, prefix) ->
            GradeBlock(
                name = name,
                prefix = prefix,
                nextSeq = 17,
                classes = (1..16).mapTo(ArrayList()) { seq ->
                    ClassItem(seq, "${seq}班", String.format(Locale.US, "%s-%02d", prefix, seq))
                }
            )
        }

    companion object {
        private const val FILE_NAME = "classes.json"
        private const val ASSET_NAME = "classes.json"

        /** classes.json 里没写 school 时用这个。换学校改这里或改 assets 都行。 */
        const val DEFAULT_SCHOOL = "弘益高级中学"

        private val DEFAULT_ASSET = """
            {
              "version": 1,
              "school": "$DEFAULT_SCHOOL",
              "grades": [
                { "name": "高一", "prefix": "G1", "count": 16 },
                { "name": "高二", "prefix": "G2", "count": 16 },
                { "name": "高三", "prefix": "G3", "count": 16 }
              ]
            }
        """.trimIndent()
    }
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
