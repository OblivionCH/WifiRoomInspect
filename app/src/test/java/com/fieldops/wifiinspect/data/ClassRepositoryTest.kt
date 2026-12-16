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
        file.writeText(
            """
            { "version": 2, "template": "senior", "nextSeq": 2,
              "classes": [ { "seq": 1, "code": "1班", "id": "G1-01", "grade": "高一" } ] }
            """.trimIndent(),
            Charsets.UTF_8
        )
        val repo = ClassRepository(file)
        val today = LocalDate.of(2026, 12, 14)
        repo.addClass("高二", "1班", today)
        assertEquals(2, repo.load(today).size)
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
        val rooms = repo.applyCodes(plan.changes, today = today)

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

    // ---------------------------------------------------------------- 年级管理（1.12.0 / 1.13.0）

    @Test
    fun `改年级名之后编码班照样按入学年推演`() {
        file.writeText(
            """
            { "version": 2, "template": "senior", "nextSeq": 4,
              "classes": [
                { "seq": 1, "code": "2601", "id": "C-01", "grade": null },
                { "seq": 2, "code": "2501", "id": "C-02", "grade": null },
                { "seq": 3, "code": "2401", "id": "C-03", "grade": null }
              ] }
            """.trimIndent(),
            Charsets.UTF_8
        )
        val repo = ClassRepository(file)
        val today = LocalDate.of(2026, 12, 14)
        val rooms = repo.renameGrade("高一", "高一级", today)
        assertEquals(listOf("高一级", "高二", "高三"), rooms.map { it.grade })
        // 位置没变，所以 9 月一到还是整体上移一级 —— 2401 该毕业
        assertEquals(
            listOf("高二", "高三", GradeRules.GRADUATED_LABEL),
            repo.load(LocalDate.of(2027, 9, 1)).map { it.grade }
        )
        // 新名字要落盘：换一个实例读出来还是改过的名字
        assertEquals("高一级", ClassRepository(file).load(today).first().grade)
    }

    @Test
    fun `改名只改显示名_id和班号一个都不动`() {
        writeCodedSenior()
        val repo = ClassRepository(file)
        val today = LocalDate.of(2026, 12, 14)
        val room = repo.renameGrade("高一", " 高一（本部） ", today).single()
        assertEquals("高一（本部）", room.grade)
        assertEquals("2601", room.label)
        assertEquals("C-01", room.id)
        // 编码里怎么算还是按位置 0：2027 年 9 月升成高二
        assertEquals("高二", repo.load(LocalDate.of(2027, 9, 1)).single().grade)
    }

    @Test
    fun `改名会带着人工指定的年级一起走`() {
        // 迁移前的老班（班号「1班」，年级钉在 grade 提示上）：改名时跟着改成新名
        file.writeText(
            """
            { "version": 2, "template": "senior", "nextSeq": 2,
              "classes": [ { "seq": 1, "code": "1班", "id": "G1-01", "grade": "高一" } ] }
            """.trimIndent(),
            Charsets.UTF_8
        )
        val repo = ClassRepository(file)
        val today = LocalDate.of(2026, 12, 14)
        val room = repo.renameGrade("高一", "高一级", today).single()
        assertEquals("高一级", room.grade)
        assertEquals("1班", room.label)
        assertEquals("G1-01", room.id)
    }

    @Test
    fun `新增年级排在最后并且同样按入学年自动升`() {
        writeCodedSenior()
        val repo = ClassRepository(file)
        val today = LocalDate.of(2026, 12, 14)
        repo.addGrade("实验部", today)
        assertEquals(listOf("高一", "高二", "高三", "实验部"), repo.gradeDefs())

        // 第 4 个年级 → 入学年 = 2026 - 3 = 2023，填「1」补成 2301
        val added = repo.addClass("实验部", "1", today)
        assertEquals("2301", added.room.label)
        assertEquals("实验部", added.room.grade)
        // 第二年 9 月：第 4 年级的班也按位置滚出去（变成已毕业），和模板里的年级同一套规则
        assertEquals(
            GradeRules.GRADUATED_LABEL,
            repo.load(LocalDate.of(2027, 9, 1)).single { it.id == added.room.id }.grade
        )
    }

    @Test
    fun `加年级会让已毕业的旧班算进新年级时被挡住`() {
        // 2023 级在 2026 学年已经毕业；把「实验部」加在最后，学制变 4 年，
        // 2301 就会被算成实验部的班 —— 这种"毕业生变新年级"必须先拦住
        file.writeText(
            """
            { "version": 2, "template": "senior", "nextSeq": 3,
              "classes": [
                { "seq": 1, "code": "2601", "id": "C-01", "grade": null },
                { "seq": 2, "code": "2301", "id": "C-02", "grade": null }
              ] }
            """.trimIndent(),
            Charsets.UTF_8
        )
        val repo = ClassRepository(file)
        val error = runCatching { repo.addGrade("实验部", LocalDate.of(2026, 12, 14)) }.exceptionOrNull()
        assertTrue(error?.message.orEmpty().contains("已毕业"))
        assertTrue(error?.message.orEmpty().contains("2301"))
        assertEquals(listOf("高一", "高二", "高三"), repo.gradeDefs())
    }

    @Test
    fun `删最后一个年级_前面的班不受影响_不存在的年级报错`() {
        writeCodedSenior()
        val repo = ClassRepository(file)
        val today = LocalDate.of(2026, 12, 14)
        assertTrue(
            runCatching { repo.removeGrade("高四", today) }.exceptionOrNull()?.message.orEmpty().contains("没有「高四」")
        )
        // 最后一个 → 能删；前面的班不受影响
        repo.removeGrade("高三", today)
        assertEquals(listOf("高一", "高二"), repo.gradeDefs())
        assertEquals("高一", repo.load(today).single().grade)
    }

    @Test
    fun `删中间的年级_里面的班进未分组_排在后面的编码班固定在当前年级`() {
        file.writeText(
            """
            { "version": 2, "template": "senior", "nextSeq": 5,
              "grades": ["高一", "高二", "高三"],
              "classes": [
                { "seq": 1, "code": "2601", "id": "C-01" },
                { "seq": 2, "code": "2501", "id": "C-02" },
                { "seq": 3, "code": "2401", "id": "C-03" },
                { "seq": 4, "code": "实验班", "id": "C-04", "grade": "高三" }
              ] }
            """.trimIndent(),
            Charsets.UTF_8
        )
        val repo = ClassRepository(file)
        val today = LocalDate.of(2026, 12, 14)
        assertEquals(listOf("高一", "高二", "高三", "高三"), repo.load(today).map { it.grade })

        repo.removeGrade("高二", today)
        assertEquals(listOf("高一", "高三"), repo.gradeDefs())
        val after = repo.load(today)
        assertEquals(4, after.size)
        // 2601 还在高一（位置没变，继续按编码推演）；2501 进未分组；2401 与手写班留在高三
        fun gradesOf(list: List<RoomInfo>) = list.associate { it.id to it.grade }
        val expectedAfter = mapOf(
            "C-01" to "高一",
            "C-02" to GradeRules.UNGROUPED_LABEL,
            "C-03" to "高三",
            "C-04" to "高三"
        )
        assertEquals(expectedAfter, gradesOf(after))
        // 落盘后重读一致：2401 的当前年级已经被钉成人工年级
        assertEquals(expectedAfter, gradesOf(ClassRepository(file).load(today)))
        // 明年 9 月：年级表是 [高一, 高三]，2601 按位置自动落到第 2 个「高三」；
        // 2401 被钉在高三，不会滚成「已毕业」
        val nextYear = LocalDate.of(2027, 9, 1)
        assertEquals("高三", repo.load(nextYear).single { it.id == "C-01" }.grade)
        assertEquals("高三", repo.load(nextYear).single { it.id == "C-03" }.grade)
        assertEquals("高三", repo.load(nextYear).single { it.id == "C-04" }.grade)
        // 重建同名「高二」：2501 按 orphanOf 自动归回「高二」
        repo.addGrade("高二", today)
        assertTrue("高二" in repo.gradeDefs())
        assertEquals("高二", repo.load(today).single { it.id == "C-02" }.grade)
    }

    @Test
    fun `删最前面的年级_后面的编码班都固定在当前年级_不串年级也不变已毕业`() {
        file.writeText(
            """
            { "version": 2, "template": "senior", "nextSeq": 4,
              "grades": ["高一", "高二", "高三"],
              "classes": [
                { "seq": 1, "code": "2601", "id": "C-01" },
                { "seq": 2, "code": "2501", "id": "C-02" },
                { "seq": 3, "code": "2401", "id": "C-03" }
              ] }
            """.trimIndent(),
            Charsets.UTF_8
        )
        val repo = ClassRepository(file)
        val today = LocalDate.of(2026, 12, 14)
        repo.removeGrade("高一", today)
        assertEquals(listOf("高二", "高三"), repo.gradeDefs())
        val after = repo.load(today)
        // 2601 进未分组；2501 钉在「高二」、2401 钉在「高三」
        fun gradesOf(list: List<RoomInfo>) = list.associate { it.id to it.grade }
        val expectedAfter = mapOf(
            "C-01" to GradeRules.UNGROUPED_LABEL,
            "C-02" to "高二",
            "C-03" to "高三"
        )
        assertEquals(expectedAfter, gradesOf(after))
        // 重读一样；明年也不会因为位置前移被算成别的年级 / 已毕业
        assertEquals(expectedAfter, gradesOf(ClassRepository(file).load(today)))
        val nextYear = LocalDate.of(2027, 9, 1)
        assertEquals("高二", repo.load(nextYear).single { it.id == "C-02" }.grade)
        assertEquals("高三", repo.load(nextYear).single { it.id == "C-03" }.grade)
    }

    @Test
    fun `最后一个年级删掉后里面班进入未分组_重建同名年级自动归回_编码班继续滚`() {
        file.writeText(
            """
            { "version": 2, "template": "senior", "nextSeq": 5,
              "grades": ["高一", "高二", "高三"],
              "classes": [
                { "seq": 1, "code": "2601", "id": "C-01" },
                { "seq": 2, "code": "2501", "id": "C-02" },
                { "seq": 3, "code": "2401", "id": "C-03" },
                { "seq": 4, "code": "实验班", "id": "C-04", "grade": "高三" }
              ] }
            """.trimIndent(),
            Charsets.UTF_8
        )
        val repo = ClassRepository(file)
        val today = LocalDate.of(2026, 12, 14)
        assertEquals(
            listOf("高一", "高二", "高三", "高三"),
            repo.load(today).map { it.grade }
        )

        // 最后一个年级里有班也能删：班不会被删，而是进入「未分组」
        repo.removeGrade("高三", today)
        assertEquals(listOf("高一", "高二"), repo.gradeDefs())
        val afterRemove = repo.load(today)
        assertEquals(4, afterRemove.size)
        assertEquals(
            listOf("高一", "高二", GradeRules.UNGROUPED_LABEL, GradeRules.UNGROUPED_LABEL),
            afterRemove.map { it.grade }
        )
        // 重新从磁盘读：标记（原年级）也落盘了
        assertEquals(
            listOf("高一", "高二", GradeRules.UNGROUPED_LABEL, GradeRules.UNGROUPED_LABEL),
            ClassRepository(file).load(today).map { it.grade }
        )

        // 新建同名年级 → 原来被放进「未分组」的班自动回到「高三」
        repo.addGrade("高三", today)
        assertEquals(listOf("高一", "高二", "高三"), repo.gradeDefs())
        assertEquals(
            listOf("高一", "高二", "高三", "高三"),
            repo.load(today).map { it.grade }
        )

        // 编码班 2401 恢复成按编码推演（明年自动滚到「已毕业」），手写班名钉在「高三」
        val nextYear = LocalDate.of(2027, 9, 1)
        assertEquals(GradeRules.GRADUATED_LABEL, repo.load(nextYear).single { it.id == "C-03" }.grade)
        assertEquals("高三", repo.load(nextYear).single { it.id == "C-04" }.grade)
    }

    @Test
    fun `删年级后新建的是别的名字的年级_未分组的班不会乱归`() {
        file.writeText(
            """
            { "version": 2, "template": "senior", "nextSeq": 3,
              "grades": ["高一", "高二", "高三"],
              "classes": [
                { "seq": 1, "code": "2601", "id": "C-01" },
                { "seq": 2, "code": "2401", "id": "C-02" }
              ] }
            """.trimIndent(),
            Charsets.UTF_8
        )
        val repo = ClassRepository(file)
        val today = LocalDate.of(2026, 12, 14)
        repo.removeGrade("高三", today)
        assertEquals(GradeRules.UNGROUPED_LABEL, repo.load(today).single { it.id == "C-02" }.grade)

        repo.addGrade("职高部", today)
        // 新建的不是同名年级：2401 留在「未分组」，等以后建「高三」再自动归回
        assertEquals(GradeRules.UNGROUPED_LABEL, repo.load(today).single { it.id == "C-02" }.grade)
        assertEquals("高一", repo.load(today).single { it.id == "C-01" }.grade)
    }

    @Test
    fun `只剩一个年级时删不掉`() {
        file.writeText(
            """
            { "version": 2, "template": "junior", "nextSeq": 2,
              "grades": ["高一"],
              "classes": [ { "seq": 1, "code": "2601", "id": "C-01" } ] }
            """.trimIndent(),
            Charsets.UTF_8
        )
        val repo = ClassRepository(file)
        val error = runCatching { repo.removeGrade("高一", LocalDate.of(2026, 12, 14)) }.exceptionOrNull()
        assertTrue(error?.message.orEmpty().contains("至少要留一个年级"))
        assertEquals(listOf("高一"), repo.gradeDefs())
    }

    @Test
    fun `新增重名或系统分组名会被挡住`() {
        writeCodedSenior()
        val repo = ClassRepository(file)
        assertTrue(
            runCatching { repo.addGrade("高二") }.exceptionOrNull()?.message.orEmpty().contains("已经有")
        )
        assertTrue(
            runCatching { repo.addGrade("已毕业") }.exceptionOrNull()?.message.orEmpty().contains("系统分组")
        )
        // 改名同样要过这一关：不能改成别的年级的名字
        assertTrue(
            runCatching { repo.renameGrade("高一", "高二") }.exceptionOrNull()?.message.orEmpty().contains("已经有")
        )
        // 改成自己（只动了空格）是无操作，不报错
        assertEquals(1, repo.renameGrade("高一", " 高一 ", LocalDate.of(2026, 12, 14)).count { it.grade == "高一" })
    }

    @Test
    fun `改一个不存在的年级会报错而不是悄悄新建`() {
        writeCodedSenior()
        val repo = ClassRepository(file)
        assertTrue(
            runCatching { repo.renameGrade("高四", "高五") }.exceptionOrNull()?.message.orEmpty().contains("没有「高四」这个年级")
        )
        assertTrue("高五" !in repo.gradeDefs())
    }

    @Test
    fun `往不存在的年级加班会被挡住`() {
        writeCodedSenior()
        val repo = ClassRepository(file)
        val error = runCatching { repo.addClass("高四", "1", LocalDate.of(2026, 12, 14)) }.exceptionOrNull()
        assertTrue(error?.message.orEmpty().contains("没有「高四」这个年级"))
    }

    @Test
    fun `班的删空不影响年级定义_年级还在原地`() {
        writeCodedSenior()
        val repo = ClassRepository(file)
        val today = LocalDate.of(2026, 12, 14)
        repo.removeClass("C-01", today)
        assertTrue(repo.load(today).isEmpty())
        // 高一/高二/高三都还在 —— 界面靠它画「＋ 添加」，否则加不回这个年级
        assertEquals(listOf("高一", "高二", "高三"), repo.gradeDefs())
    }

    @Test
    fun `老文件没有 grades 字段时用模板的年级定义`() {
        file.writeText(coded(gradeNames = senior), Charsets.UTF_8)
        assertEquals(senior, ClassRepository(file).gradeDefs())
    }

    @Test
    fun `1_12 的对象写法 grades 也能读出来`() {
        file.writeText(
            """
            { "version": 2, "template": "senior", "nextSeq": 2,
              "grades": [
                { "name": "高一级", "coded": true },
                { "name": "高二级", "coded": true },
                { "name": "高三级", "coded": true }
              ],
              "classes": [ { "seq": 1, "code": "2601", "id": "C-01", "grade": null } ] }
            """.trimIndent(),
            Charsets.UTF_8
        )
        val repo = ClassRepository(file)
        assertEquals(listOf("高一级", "高二级", "高三级"), repo.gradeDefs())
        assertEquals("高一级", repo.load(LocalDate.of(2026, 12, 14)).single().grade)
    }

    @Test
    fun `手填编码班号必须落在点的那个年级里`() {
        writeCodedSenior()
        val repo = ClassRepository(file)
        val today = LocalDate.of(2026, 12, 14)
        repo.addGrade("实验部", today)
        // 在「实验部」里填 2601：那是高一的班号，会被算成高一 → 拦下
        val inNew = runCatching { repo.addClass("实验部", "2601", today) }.exceptionOrNull()
        assertTrue(inNew?.message.orEmpty().contains("是「高一」的班号"))
        // 在「高二」填 26 级（高一）的编码，同样拦下
        val wrongGrade = runCatching { repo.addClass("高二", "2601", today) }.exceptionOrNull()
        assertTrue(wrongGrade?.message.orEmpty().contains("是「高一」的班号"))
        // 填对的照常加
        assertEquals("2602", repo.addClass("高一", "2602", today).room.label)
    }

    // ---------------------------------------------------------------- 1.21.0 存储层修正

    @Test
    fun `清单里没有 grade 字段的编码班按编码推演年级`() {
        // 1.21.0 起写盘不再写 JSON null；没有 grade 字段就是「没有人工年级」
        file.writeText(
            """
            { "version": 2, "template": "senior", "nextSeq": 4,
              "classes": [
                { "seq": 1, "code": "2601", "id": "C-01" },
                { "seq": 2, "code": "2501", "id": "C-02" },
                { "seq": 3, "code": "2401", "id": "C-03" }
              ] }
            """.trimIndent(),
            Charsets.UTF_8
        )
        val rooms = ClassRepository(file).load(LocalDate.of(2026, 12, 14))
        assertEquals(listOf("高一", "高二", "高三"), rooms.map { it.grade })
    }

    @Test
    fun `旧文件里 grade 被写成字符串 null 也当成没有人工年级`() {
        // Android 的 org.json 对 JSON null 调 optString 得到字面量「null」；
        // 读的一侧一律把字符串 "null" 也当没有
        file.writeText(
            """
            { "version": 2, "template": "senior", "nextSeq": 4,
              "classes": [
                { "seq": 1, "code": "2601", "id": "C-01", "grade": "null" },
                { "seq": 2, "code": "2501", "id": "C-02", "grade": "null" },
                { "seq": 3, "code": "1班", "id": "G1-01", "grade": "null" }
              ] }
            """.trimIndent(),
            Charsets.UTF_8
        )
        val rooms = ClassRepository(file).load(LocalDate.of(2026, 12, 14))
        assertTrue(rooms.none { it.grade == "null" })
        // 手写「1班」按 id 前缀 G1 救回高一；2601 高一、2501 高二
        assertEquals(listOf("1班", "2601", "2501"), rooms.map { it.label })
        assertEquals(listOf("高一", "高一", "高二"), rooms.map { it.grade })
    }

    @Test
    fun `手写班名丢了人工年级按 id 前缀救回年级_认不出归未分组`() {
        file.writeText(
            """
            { "version": 2, "template": "senior", "nextSeq": 4,
              "classes": [
                { "seq": 1, "code": "1班", "id": "G2-01" },
                { "seq": 2, "code": "实验班", "id": "C-09" }
              ] }
            """.trimIndent(),
            Charsets.UTF_8
        )
        val rooms = ClassRepository(file).load(LocalDate.of(2026, 12, 14))
        assertEquals(listOf("高二", GradeRules.UNGROUPED_LABEL), rooms.map { it.grade })
    }

    @Test
    fun `写回清单不再写 JSON null 的 grade 字段`() {
        writeCodedSenior()
        val repo = ClassRepository(file)
        val today = LocalDate.of(2026, 12, 14)
        repo.addClass("高一", "2602", today)
        val text = file.readText(Charsets.UTF_8)
        assertTrue(text.contains("\"code\": \"2602\""))
        assertTrue("编码班不该再写出 grade 字段：" + text, !text.contains("\"grade\""))
        // 换实例读回来还是按编码推演出的年级
        assertEquals(listOf("高一", "高一"), ClassRepository(file).load(today).map { it.grade })
    }

    @Test
    fun `转回手写班名之后三个年级的1班互不重复`() {
        file.writeText(
            """
            { "version": 2, "template": "senior", "nextSeq": 4,
              "classes": [
                { "seq": 1, "code": "2601", "id": "C-01", "grade": null },
                { "seq": 2, "code": "2501", "id": "C-02", "grade": null },
                { "seq": 3, "code": "2401", "id": "C-03", "grade": null }
              ] }
            """.trimIndent(),
            Charsets.UTF_8
        )
        val repo = ClassRepository(file)
        val today = LocalDate.of(2026, 12, 14)
        val plan = ClassMigration.planBack(repo.load(today), today, repo.gradeNames())
        assertEquals(mapOf("C-01" to "1班", "C-02" to "1班", "C-03" to "1班"), plan.changes)
        val rooms = repo.applyCodes(plan.changes, plan.grades, today)
        // 三个 1班 各自留在原来的年级，不会挤进同一个「null」组报重复
        assertEquals(listOf("高一", "高二", "高三"), rooms.map { it.grade })
        assertEquals(listOf("1班", "1班", "1班"), rooms.map { it.label })
    }

    private fun writeCodedSenior() {
        file.writeText(
            """
            { "version": 2, "template": "senior", "nextSeq": 3,
              "classes": [ { "seq": 1, "code": "2601", "id": "C-01", "grade": null } ] }
            """.trimIndent(),
            Charsets.UTF_8
        )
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
