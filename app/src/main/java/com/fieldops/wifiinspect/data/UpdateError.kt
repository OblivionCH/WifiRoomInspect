package com.fieldops.wifiinspect.data

/**
 * 在线升级失败时抛给界面层的异常。**message 一定是写好的中文**，不带英文异常原文 ——
 * 界面直接把它（或 [UpdateError.messageOf] 的结果）显示给用户，不用再猜异常是什么。
 */
class UpdateException(message: String) : Exception(message)

/**
 * 在线升级失败 → 固定中文提示语。纯函数，便于在 JVM 单测里钉住每条分支。
 *
 * 和 [StatusImageError] 同一条规矩：不能直接拿 `Throwable.message` 给用户看 ——
 * `java.net.UnknownHostException: Unable to resolve host "api.github.com"`、
 * `java.io.FileNotFoundException` 这些原文对现场老师毫无帮助，只会让人以为 App 坏了。
 * 每条分支都告诉用户「下一步该做什么」。
 */
object UpdateError {

    /** 保底文案：认不出的异常也不能把英文原文甩给用户。 */
    const val FALLBACK = "更新没能完成，请再试一次；反复失败请稍后手动重装"

    /** DNS 失败、连不上、连接被重置。 */
    const val NETWORK = "连不上更新服务器，检查网络后再试"

    /** 连上了但服务器迟迟不回。 */
    const val TIMEOUT = "更新服务器响应超时，稍后再试"

    /** GitHub 接口未登录时每小时只给 60 次，校园网出口共用 IP 很容易碰上限。 */
    const val RATE_LIMIT = "更新源限流了（请求太频繁），过一会儿再试"

    /** 404：还没发正式版，或者自定义清单地址填错了。 */
    const val NOT_FOUND = "更新源上没有找到版本信息，可能还没发布正式版，或更新源地址填错了"

    /** 清单不是 JSON、缺必填字段、地址不是 http(s)。 */
    const val BAD_MANIFEST = "更新信息格式不对，没认出这是版本清单"

    /** GitHub 发布了 Release，但资产里没有 .apk。 */
    const val NO_APK = "发布页里没找到安装包（.apk），可能还没上传完"

    /** 下载中途断网 / 读超时之外的 IO 错。 */
    const val DOWNLOAD_INTERRUPTED = "下载中断了，检查网络后再试"

    /** 下完的字节数和清单里的 size 对不上。 */
    const val SIZE_MISMATCH = "下载的安装包大小不对，可能没下完，请再试一次"

    /** SHA-256 对不上：包传坏了，或者根本不是同一个包。 */
    const val SHA_MISMATCH = "下载的安装包校验没过，可能传输时损坏了，请再试一次"

    /** 写盘失败（磁盘满 / 没权限）。 */
    const val SAVE_FAILED = "安装包保存失败，检查手机剩余存储空间"

    /** FileProvider 取 URI 失败（配置问题，正常不会发生）。 */
    const val FILE_PROVIDER = "准备安装包时出错，请重启 App 再试"

    /** 没给「安装未知应用」权限，已跳到系统设置页。 */
    const val ALLOW_INSTALL = "请在系统设置里允许本应用「安装未知应用」，返回后会自动继续"

    /** 系统设置页都拉不起来。 */
    const val OPEN_SETTINGS_FAILED = "打不开系统设置的「安装未知应用」页面，请手动到系统设置里允许"

    /** 没有能处理 apk 安装 Intent 的系统安装器。 */
    const val NO_INSTALLER = "没找到系统安装器，没法拉起安装"

    /**
     * 任意异常 → 固定中文。
     *
     * 只有 [UpdateException] 带自己的中文原因；别的异常（`IOException`、`JSONException`、
     * `SecurityException`…）原文都是英文，一律落到 [FALLBACK]，绝不透传。
     */
    fun messageOf(error: Throwable): String = when (error) {
        is UpdateException -> error.message?.takeIf { it.isNotBlank() } ?: FALLBACK
        else -> FALLBACK
    }

    /** HTTP 状态码 → 固定中文（和 [FeishuClient] 的 `mapHttp` 同一套路）。 */
    fun httpMessage(code: Int): String = when (code) {
        404 -> NOT_FOUND
        403, 429 -> RATE_LIMIT
        else -> "更新源返回 HTTP $code，稍后再试"
    }
}
