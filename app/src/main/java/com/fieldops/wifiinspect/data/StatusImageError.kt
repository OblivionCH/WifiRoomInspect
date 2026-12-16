package com.fieldops.wifiinspect.data

/**
 * 状态图失败时抛给界面层的异常。**message 一定是写好的中文**，不带英文异常原文 ——
 * 界面直接把它拼在「生成状态图失败：」后面，不必再猜异常是什么。
 */
class StatusImageException(message: String) : Exception(message)

/**
 * 状态图失败 → 固定中文提示语。纯函数，便于在 JVM 单测里钉住每条分支。
 *
 * 为什么不能直接拿 `Throwable.message`：Compose 没挂上 window、MediaStore 拒绝写入、
 * 写盘 EACCES 这些抛出来的原文都是英文（如 `ViewTreeLifecycleOwner not found from …`、
 * `open failed: EACCES (Permission denied)`），用户看到「生成状态图失败：xxxxx 一串英文」
 * 完全不知道下一步该做什么。
 */
object StatusImageError {

    /** 保底文案：认不出的异常也不能把英文原文甩给用户。 */
    const val FALLBACK = "图片没能生成，请再试一次；反复失败请重启 App"

    /** 内存不够（一张 1080×N 的 PNG 位图约 6 MB 起）。 */
    const val OUT_OF_MEMORY = "手机内存不足，请关闭其他应用后再试"

    fun messageOf(error: Throwable): String = when (error) {
        is StatusImageException -> error.message?.takeIf { it.isNotBlank() } ?: FALLBACK
        is OutOfMemoryError -> OUT_OF_MEMORY
        else -> FALLBACK
    }
}
