package com.fieldops.wifiinspect.data

import java.io.File
import java.nio.file.Files
import java.time.LocalDate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * 班级清单的落盘格式。
 *
 * 这是整个 App 最不能出错的一块：清单读错一次，用户看到的就是"我的班全没了"。
 * 而它恰恰**长期没有单元测试** —— 因为 `android.jar` 里的 `org.json` 是空壳，
 * 每个方法都抛 "not mocked"。1.10.0 加了真的 `org.json` 依赖（只在测试期）之后，
 * 这一层终于能在本机验证。
 *
 * 重点盯三件事：
 * 1. 1.9.x 的老格式（按年级分块）能不能**原样读出来** —— 老用户升级不该看到任何变化
 * 2. 老格式写一次之后变成 v2，但班级 id 一个不许变
 * 3. 班号编码的年级随日期推演，而不是存下来的
 */
class ClassRepositoryTest {

    private lateinit var dir: File
    private lateinit var file: File

    private val senior = listOf("高一", "高二", "高三")

    @Before
    fun setUp() {
        dir = Files.createTempDirectory("wifiinspect-classes").toFile()
        file = File(dir, "classes.json")
    }

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    // ---------------------------------------------------------------- 老格式兼容

    @Test
    fun `1_9 的老格式按年级原样读出来`() {
        // 1.9.x 老用户手机上的真实结构：按年级分块、班名是「1班」、id 是 G1-01
        file.writeText(
            """
            {
              "version": 1,
              "grades": [
                { "name": "高一", "prefix": "G1", "nextSeq": 3,
                  "classes": [
                    { "seq": 1, "label": "1班", "id": "G1-01" },
                    { "seq": 2, "label": "2班", "id": "G1-02" }
                  ] },
                { "name": "高二", "prefix": "G2", "nextSeq": 2,
                  "classes": [ { "seq": 1, "label": "1班", "id": "G2-01" } ] }
              ]
            }
            """.trimIndent(),
            Charsets.UTF_8
        )

        val rooms = ClassRepository(file).load(LocalDate.of(2026, 12, 14))
        assertEquals(listOf("高一", "高一", "高二"), rooms.map { it.grade })
        assertEquals(listOf("1班", "2班", "1班"), rooms.map { it.label })
        // id 是永久键，读一万次也不能变
        assertEquals(listOf("G1-01", "G1-02", "G2-01"), rooms.map { it.id })
    }

    @Test
    fun `老格式里的年级不会随学年滚动`() {
        // 年级是存下来的值 —— 老数据没有编码可用，只能照原样显示。
        // 这条用例的作用是钉住"没迁移之前行为不变"，别让编码逻辑偷改老数据
        file.writeText(legacy(grade = "高一", label = "1班", id = "G1-01"), Charsets.UTF_8)
        val repo = ClassRepository(file)
        assertEquals("高一", repo.load(LocalDate.of(2026, 12, 14)).single().grade)
        assertEquals("高一", repo.load(LocalDate.of(2030, 12, 14)).single().grade)
    }

    @Test
    fun `老格式在加班之后才落成新格式`() {
        file.writeText(legacy(grade = "高一", label = "1班", id = "G1-01"), Charsets.UTF_8)
        val repo = ClassRepository(file)
        repo.addClass("高一", "2班", LocalDate.of(2026, 12, 14))

        val text = file.readText(Charsets.UTF_8)
        assertTrue("写回时应该升级成 v2", text.contains("\"version\": 2"))
        assertTrue("老 id 必须保留", text.contains("G1-01"))
        // 老清单里没有编码班号，新加的也保持「2班」风格，不突然冒出 2602
        assertTrue(text.contains("\"code\": \"2班\""))
    }

    // ---------------------------------------------------------------- 编码

    @Test
    fun `编码班号的年级按日期推演`() {
        file.writeText(
            """
            { "version": 2, "template": "senior", "nextSeq": 3,
              "classes": [
                { "seq": 1, "code": "2601", "id": "C-01", "grade": null },
                { "seq": 2, "code": "2501", "id": "C-02", "grade": null }
              ] }
            """.trimIndent(),
            Charsets.UTF_8
        )
        val repo = ClassRepository(file)
        // 2026 年 12 月：26 级高一、25 级高二
        assertEquals(
            listOf("高一", "高二"),
            repo.load(LocalDate.of(2026, 12, 14)).map { it.grade }
        )
        // 2027 年 9 月整体上移一级，一个数字都没改
        assertEquals(
            listOf("高二", "高三"),
            repo.load(LocalDate.of(2027, 9, 1)).map { it.grade }
        )
    }

    @Test
    fun `只填序号时按这个年级的入学年补成编码`() {
        file.writeText(coded(gradeNames = senior), Charsets.UTF_8)
        val repo = ClassRepository(file)
        val today = LocalDate.of(2026, 12, 14)

        // 高二在 2026 学年是 2025 级 → 17 补成 2517
        val added = repo.addClass("高二", "17", today)
        assertEquals("2517", added.room.label)
        assertEquals("高二", added.room.grade)
        assertTrue(added.room.id.startsWith("C-"))
    }

    @Test
    fun `带班字的序号和纯数字结果一样`() {
        file.writeText(coded(gradeNames = senior), Charsets.UTF_8)
        val repo = ClassRepository(file)
        val today = LocalDate.of(2026, 12, 14)
        assertEquals("2518", repo.addClass("高二", "18班", today).room.label)
        assertEquals("2519", repo.addClass("高二", "2519", today).room.label)
    }

    @Test
    fun `同年级重复班号会被挡住`() {
        file.writeText(coded(gradeNames = senior), Charsets.UTF_8)
        val repo = ClassRepository(file)
        val today = LocalDate.of(2026, 12, 14)
        repo.addClass("高二", "17", today)
        val error = runCatching { repo.addClass("高二", "17", today) }.exceptionOrNull()
        assertTrue(error?.message.orEmpty().contains("已经在清单里"))
    }

    @Test
    fun `不同年级同名班号不算重复`() {
        // 老清单里「1班」在高一高二各有一个，全局判重会把正常加班挡掉
        file.writeText(legacy(grade = "高一", label = "1班", id = "G1-01"), Charsets.UTF_8)
        val repo = ClassRepository(file)
        repo.addClass("高二", "1班", LocalDate.of(2026, 12, 14))
        assertEquals(2, repo.load(LocalDate.of(2026, 12, 14)).size)
    }

    @Test
    fun `非数字班号保留人工年级`() {
        file.writeText(legacy(grade = "高一", label = "1班", id = "G1-01"), Charsets.UTF_8)
        val repo = ClassRepository(file)
        val added = repo.addClass("高一", "实验班", LocalDate.of(2026, 12, 14))
        assertEquals("实验班", added.room.label)
        // 「实验班」算不出年级，必须钉在这个年级上，否则会被归到「未分组」
        assertEquals("高一", added.room.grade)
    }

    @Test
    fun `毕业年级排在所有年级之后`() {
        file.writeText(
            """
            { "version": 2, "template": "senior", "nextSeq": 3,
              "classes": [
                { "seq": 1, "code": "2301", "id": "C-01", "grade": null },
                { "seq": 2, "code": "2601", "id": "C-02", "grade": null }
              ] }
            """.trimIndent(),
            Charsets.UTF_8
        )
        val rooms = ClassRepository(file).load(LocalDate.of(2026, 12, 14))
        assertEquals("高一", rooms.first().grade)
        assertEquals(GradeRules.GRADUATED_LABEL, rooms.last().grade)
    }

    @Test
    fun `迁移只改显示名 id 一个都不动`() {
        file.writeText(
            """
            { "version": 1,
              "grades": [
                { "name": "高一", "prefix": "G1", "nextSeq": 2,
                  "classes": [ { "seq": 1, "label": "1班", "id": "G1-01" } ] }
              ] }
            """.trimIndent(),
            Charsets.UTF_8
        )
        val repo = ClassRepository(file)
        val today = LocalDate.of(2026, 12, 14)
        val plan = ClassMigration.plan(repo.entries(), today, repo.gradeNames())
        val rooms = repo.applyCodes(plan.changes, today)

        assertEquals("2601", rooms.single().label)
        assertEquals("G1-01", rooms.single().id)
    }

    // ---------------------------------------------------------------- 兜底

    @Test
    fun `文件坏了给最小可用结构而不是崩掉`() {
        file.writeText("{ 这不是 json", Charsets.UTF_8)
        val rooms = ClassRepository(file).load(LocalDate.of(2026, 12, 14))
        assertEquals(1, rooms.size)
        // 坏文件**不覆盖**：还能找人把 JSON 抠出来
        assertEquals("{ 这不是 json", file.readText(Charsets.UTF_8))
    }

    private fun legacy(grade: String, label: String, id: String): String =
        """
        { "version": 1,
          "grades": [
            { "name": "$grade", "prefix": "G1", "nextSeq": 2,
              "classes": [ { "seq": 1, "label": "$label", "id": "$id" } ] }
          ] }
        """.trimIndent()

    private fun coded(gradeNames: List<String>): String =
        """
        { "version": 2, "template": "senior", "nextSeq": 2,
          "classes": [ { "seq": 1, "code": "2501", "id": "C-01", "grade": null } ] }
        """.trimIndent()
}
