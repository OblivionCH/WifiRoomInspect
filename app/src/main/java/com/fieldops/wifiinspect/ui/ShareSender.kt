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
     * 图片的 MIME 列表。**先 `image/png` 再 `*&#47;*`**：
     * 微信对具体图片类型注册得很全，用通配反而可能被系统面板匹配到"发送到网盘"之类的应用。
     */
    private val IMAGE_MIMES = listOf("image/png", "image/*", "*/*")

    /**
     * @return true 表示已经成功拉起某个发送界面（微信或系统面板）
     */
    fun shareZip(context: Context, uri: Uri, displayName: String): Boolean =
        share(context, uri, displayName, MIME_CANDIDATES, chooserTitle = "发送巡检数据")

    /**
     * 把状态图交给微信发出去。
     *
     * 和 [shareZip] 只差 MIME，但有个体验上的差别必须说明：**图片会直接进微信的
     * 图片消息**，收图的人在群里看到的就是一张图，不用点开文件。这也是为什么
     * 状态图这条路比"发 zip"更适合给群里汇报进度。
     *
     * 注意微信会**丢掉 `EXTRA_TEXT`**（它只认图），所以任何文字说明都得画进图里。
     * 这一点在 [StatusPoster] 那边已经落实了：未完成清单和生成时间都在图上。
     */
    fun shareImage(context: Context, uri: Uri, displayName: String): Boolean =
        share(context, uri, displayName, IMAGE_MIMES, chooserTitle = "发送状态图")

    private fun share(
        context: Context,
        uri: Uri,
        displayName: String,
        mimes: List<String>,
        chooserTitle: String
    ): Boolean {
        // 1. 直连微信
        mimes.forEach { mime ->
            val intent = buildSendIntent(uri, displayName, mime).setPackage(WECHAT_PACKAGE)
            if (launch(context, intent)) return true
        }
        // 2. 退回系统分享面板
        mimes.forEach { mime ->
            val chooser = Intent.createChooser(
                buildSendIntent(uri, displayName, mime),
                chooserTitle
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
