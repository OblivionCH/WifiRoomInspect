package com.fieldops.wifiinspect.data

/**
 * 文件名片段的清洗。
 *
 * 抽出来是因为它有两个用户，而且两处要求**不一样**：
 * - [InspectionStore] 把班级 ID 拼成磁盘目录名，要把非 ASCII 全换成 `-`（跨文件管理器/解压工具都不出问题）
 * - 导出 zip、状态图的名字是给**人**看的，中文必须留住（「弘益高级中学_第15周_….zip」）
 *
 * 所以这里只管"文件名非法字符"，不管是不是中文。想清洗成纯 ASCII 的，另行处理。
 */
internal object FileNames {

    /**
     * Windows / Android 共用的一套文件名非法字符。
     *
     * `\ / : * ? " < > |` 加控制字符。**斜杠一定要挡**：学校名里写「高一/高二」，
     * 不挡的话会拼出一个不存在的子目录，写盘直接失败。
     */
    private val ILLEGAL = Regex("[\\\\/:*?\"<>|\\p{Cntrl}]")

    /** 清洗失败（空、只剩符号）时返回 null，由调用方决定怎么兜底。 */
    fun part(raw: String?): String? {
        val cleaned = raw?.trim()
            ?.replace(ILLEGAL, "-")
            ?.trim('-', ' ', '.')
        return cleaned?.takeIf { it.isNotEmpty() }
    }
}
