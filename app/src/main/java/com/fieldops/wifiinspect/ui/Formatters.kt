package com.fieldops.wifiinspect.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** 1024 字节 -> 1.0 KB 这类展示用格式化。 */
fun formatSize(bytes: Long): String = when {
    bytes >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", bytes / 1024.0 / 1024.0)
    bytes >= 1024L -> String.format(Locale.US, "%.0f KB", bytes / 1024.0)
    else -> "$bytes B"
}

/**
 * 时间格式器做成常量，不用 `SimpleDateFormat`。
 *
 * 原来每次调用都 new 一个 SimpleDateFormat：归档列表里每张图一次、
 * 测速卡片每次重组一次。它内部要建 Calendar + 加载符号表，比格式化本身贵得多。
 * `DateTimeFormatter` 是不可变的、线程安全的，建一次就够。
 *
 * 用 `Locale.US` 而不是 `Locale.getDefault()`：这两个 pattern 全是数字，
 * 跟语言无关；绑死一个具体的 locale 才能安全地做成常量（绑定系统 locale 的话，
 * 用户在系统设置里换语言后这个常量不会跟着变，lint 也会报 ConstantLocale）。
 */
private val TIME_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm", Locale.US)
private val STAMP_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.US)

fun formatTime(millis: Long): String =
    if (millis <= 0L) "" else Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).format(TIME_FMT)

/**
 * 测速时间戳，形如 2026-12-01 17:05。
 *
 * 带完整日期而不是只给时分：归档截图可能几周后才被人翻出来看，
 * 只有「17:05」说不清是哪天测的。
 */
fun formatStamp(millis: Long): String =
    if (millis <= 0L) "" else Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).format(STAMP_FMT)

/**
 * 时间戳 → 本地日期。
 *
 * **必须走系统时区**：东八区凌晨 1 点的事件，用 UTC 会算成前一天，
 * 落在上一周的话教学周号就会少一周。
 */
fun millisToLocalDate(millis: Long): LocalDate =
    Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).toLocalDate()

/**
 * 按需降采样解码，避免预览 4000x3000 的原图时 OOM。
 * 截图一般 1080x2400，降采样后预览足够清晰。
 */
fun decodeSampledBitmap(path: String, maxDimension: Int = 1600): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

    var sample = 1
    while (bounds.outWidth / (sample * 2) >= maxDimension || bounds.outHeight / (sample * 2) >= maxDimension) {
        sample *= 2
    }
    val options = BitmapFactory.Options().apply { inSampleSize = sample }
    return runCatching { BitmapFactory.decodeFile(path, options) }.getOrNull()
}
