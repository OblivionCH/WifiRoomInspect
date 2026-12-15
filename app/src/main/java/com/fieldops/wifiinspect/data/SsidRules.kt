package com.fieldops.wifiinspect.data

/**
 * SSID（WiFi 名）的清洗与校验。纯函数（1.15.0）。
 *
 * 手动设置、对应表粘贴导入、按楼层规律生成三条路都往同一个字段写，
 * 校验只此一份 —— 否则会出现「手动填的能存、粘贴进来的超长 SSID 也存了」
 * 这种只在某条入口才坏的问题。
 */
object SsidRules {

    /**
     * 802.11 的 SSID 上限：**32 字节**，按 UTF-8 算 —— 中文一个字 3 字节，
     * 所以 11 个汉字就超了。按字符数判会让中文 SSID 在连接时静默失败。
     */
    const val MAX_BYTES = 32

    /** 只去首尾空白：SSID 中间的空格是名字的一部分，不能动。 */
    fun normalize(raw: String): String = raw.trim()

    /** 通过返回 null；不通过返回一句能直接显示给人看的原因。空串由调用方当「清除」处理。 */
    fun validate(raw: String): String? {
        val value = normalize(raw)
        if (value.isEmpty()) return "SSID 不能为空"
        if (value.any { it.code < 0x20 || it.code == 0x7f }) return "SSID 里不能有控制字符"
        val bytes = value.toByteArray(Charsets.UTF_8).size
        if (bytes > MAX_BYTES) {
            return "SSID 最长 $MAX_BYTES 字节（中文一个字算 3 字节），现在是 $bytes 字节"
        }
        return null
    }
}
