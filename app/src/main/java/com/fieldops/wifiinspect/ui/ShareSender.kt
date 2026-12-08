package com.fieldops.wifiinspect.ui

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri

/**
 * 把导出的 zip 交给微信发出去。
 *
 * 走的是系统标准的 `ACTION_SEND` + `EXTRA_STREAM`：给一个 `content://` 的 Uri
 * （MediaStore 导出的那个），微信收到后弹出它自己的「发送给朋友」选人界面，
 * 选完聊天就能把压缩包发出去 —— 全程不用离开微信，也不用用户自己去文件管理器找。
 *
 * 两级兜底：
 * 1. 先指定 `com.tencent.mm` 直连微信。装了就跳过系统分享面板，少一步选择。
 * 2. 直连失败（没装微信 / 版本不认这个 MIME / 包不可见）就退回系统分享面板，
 *    用户可以在里面挑微信、QQ、邮件、飞书都行。
 *
 * MIME 先用 `application/zip` 试，不行再用 `*&#47;*` —— 部分微信版本只注册了通配类型，
 * 只报具体 MIME 会被判为「没有应用可处理」。
 *
 * 注意：`EXTRA_STREAM` 之外还要给 `ClipData`。只设 EXTRA_STREAM 的话，
 * 读取授权在部分接收方那里不会跟着传过去，对方拿到的是一个空文件。
 */
object ShareSender {

    private const val WECHAT_PACKAGE = "com.tencent.mm"

    /** 先试具体类型，再退通配类型。顺序有讲究：能精确就精确。 */
    private val MIME_CANDIDATES = listOf("application/zip", "*/*")

    /**
     * @return true 表示已经成功拉起某个发送界面（微信或系统面板）
     */
    fun shareZip(context: Context, uri: Uri, displayName: String): Boolean {
        // 1. 直连微信
        MIME_CANDIDATES.forEach { mime ->
            val intent = buildSendIntent(uri, displayName, mime).setPackage(WECHAT_PACKAGE)
            if (launch(context, intent)) return true
        }
        // 2. 退回系统分享面板
        MIME_CANDIDATES.forEach { mime ->
            val chooser = Intent.createChooser(
                buildSendIntent(uri, displayName, mime),
                "发送巡检数据"
            )
            if (launch(context, chooser)) return true
        }
        return false
    }

    private fun buildSendIntent(uri: Uri, displayName: String, mime: String): Intent =
        Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_TITLE, displayName)
            clipData = ClipData.newRawUri(displayName, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }

    private fun launch(context: Context, intent: Intent): Boolean {
        // 从非 Activity 上下文（或 Compose 里拿到的 context）启动必须有这个 flag
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { context.startActivity(intent) }.isSuccess
    }
}
