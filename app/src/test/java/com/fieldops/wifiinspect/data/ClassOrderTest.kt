package com.fieldops.wifiinspect.data

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 班序。
 *
 * 用户报过的问题：删掉 5 班，再加一个「5班」，它会跑到最后一行末尾。
 * 原因是排序用了只增不减的 `seq`（新班拿到 seq=17）。
 * 这里锁定"按班名里的数字排"这条规则。
 */
class ClassOrderTest {

    @Test
    fun `数字班按班号排`() {
        val sorted = listOf("10班", "2班", "1班", "17班").sortedWith(ClassOrder.comparator())
        assertEquals(listOf("1班", "2班", "10班", "17班"), sorted)
    }

    @Test
    fun `字典序会把 10 排到 2 前面_这里不会`() {
        // 这是关键：字符串排序 "10班" < "2班"，按班号排就必须反过来
        assertEquals(listOf("2班", "10班"), listOf("10班", "2班").sortedWith(ClassOrder.comparator()))
    }

    @Test
    fun `带年级前缀的班名也能排`() {
        assertEquals(17, ClassOrder.keyOf("高一17班").second)
        assertEquals(0, ClassOrder.keyOf("高一17班").first)
        assertEquals(listOf("高一1班", "高一2班", "高一17班"),
            listOf("高一17班", "高一1班", "高一2班").sortedWith(ClassOrder.comparator()))
    }

    @Test
    fun `非数字班名排在数字班之后`() {
        val sorted = listOf("实验班", "3班", "1班").sortedWith(ClassOrder.comparator())
        assertEquals(listOf("1班", "3班", "实验班"), sorted)
        assertEquals(1, ClassOrder.keyOf("实验班").first)
    }

    @Test
    fun `删掉再加回来的班落回原来的位置`() {
        // 5 班那条记录的 seq 是 17（重新加的），但班名仍是「5班」，
        // 所以它必须回到第 5 位
        val labels = listOf("1班", "2班", "3班", "4班", "6班", "17班", "5班")
        val sorted = labels.sortedWith(ClassOrder.comparator())
        assertEquals(listOf("1班", "2班", "3班", "4班", "5班", "6班", "17班"), sorted)
    }

    @Test
    fun `空名和怪名不崩`() {
        val sorted = listOf("", "  ", "1班").sortedWith(ClassOrder.comparator())
        assertEquals("1班", sorted.first())
        assertEquals(3, sorted.size)
    }
}
