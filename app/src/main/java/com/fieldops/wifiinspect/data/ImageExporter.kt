package com.fieldops.wifiinspect.data

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * 把一张 Bitmap 存成 PNG 落到**相册**目录（`Pictures/WiFiInspect/`）。
 *
 * 为什么是相册不是下载目录：状态图生成之后的第一件事就是"发到微信群"，
 * 发漏了、或者群里有人问"再发一遍"，用户会去相册找 —— 没人会想到去
 * `Download/` 里翻。落相册还顺带让微信「从相册选图」这条路也能用。
 *
 * 和 [ZipExporter] 同一套双分支：
 * - Android 10+ 走 MediaStore.Images，**全程免权限**，不需要 FileProvider
 * - Android 9 及以下写公共 Pictures 目录，需要 WRITE_EXTERNAL_STORAGE（UI 层已申请）
 *
 * 为什么**不用** `FileProvider` + 临时文件：那要配 `<provider>` 和 `file_paths.xml`，
 * 而且文件是临时的、分享完就没，用户在相册里找不到。写进 MediaStore 拿到的
 * `content://` Uri 微信能直接读，也不占额外空间。
 */
object ImageExporter {

    /** 和 zip 用同一个子目录名，文件管理器里一眼能找到这一批。 */
    private const val SUB_DIR = "WiFiInspect"

    data class Result(
        val displayPath: String,
        val uri: Uri?,
        val sizeBytes: Long
    )

    /**
     * 落盘。失败抛 [StatusImageException]，**消息是固定中文、可以直接进 Snackbar** ——
     * 不把 EACCES / ENOSPC 这些英文原文拼进去。
     */
    fun savePng(context: Context, bitmap: Bitmap, displayName: String): Result {
        val name = FileNames.part(displayName.substringBeforeLast('.'))
            ?.let { "$it.png" } ?: "状态图.png"
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            saveViaMediaStore(context, bitmap, name)
        } else {
            saveToLegacyPictures(context, bitmap, name)
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun saveViaMediaStore(context: Context, bitmap: Bitmap, fileName: String): Result {
        val resolver = context.contentResolver
        val relativePath = Environment.DIRECTORY_PICTURES + "/" + SUB_DIR
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
            put(MediaStore.Images.Media.MIME_TYPE, StatusReport.MIME)
            put(MediaStore.Images.Media.RELATIVE_PATH, relativePath)
            // 先标 pending，写完再放行：否则相册/微信可能在文件只写了一半时
            // 读到一张残缺的图（大图 png 压缩要几百毫秒，这个窗口真会发生）
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val uri = try {
            resolver.insert(collection, values)
        } catch (e: Exception) {
            throw StatusImageException(writeErrorOf(e))
        } ?: throw StatusImageException("无法在相册里创建文件，请检查剩余存储空间")

        try {
            val output = resolver.openOutputStream(uri)
                ?: throw StatusImageException("无法写入相册文件，请检查剩余存储空间")
            output.use { out ->
                if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                    throw StatusImageException("图片编码失败，请重试")
                }
            }
        } catch (e: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            throw StatusImageException(writeErrorOf(e))
        }

        values.clear()
        values.put(MediaStore.Images.Media.IS_PENDING, 0)
        resolver.update(uri, values, null, null)

        // MediaStore 自己会处理重名（加 (1)），但返回值里不带最终文件名，
        // 所以提示路径用请求名；用户到相册里看到的是 (1) 那份，能认出来
        return Result(
            displayPath = "Pictures/$SUB_DIR/$fileName",
            uri = uri,
            sizeBytes = -1L
        )
    }

    /** Android 9 及以下：直接写公共 Pictures 目录，然后通知相册扫一下。 */
    private fun saveToLegacyPictures(context: Context, bitmap: Bitmap, fileName: String): Result {
        // 先查权限再写：不查的话 FileOutputStream 抛的是
        // 「open failed: EACCES (Permission denied)」，用户看不懂是权限问题
        if (context.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            throw StatusImageException("没有存储权限，请在系统设置里允许本应用访问存储后再试")
        }
        val dir = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
            SUB_DIR
        )
        if (!dir.exists() && !dir.mkdirs()) {
            throw StatusImageException("无法创建相册目录，请检查存储权限和剩余空间")
        }

        // 这里没有 MediaStore 帮忙去重，同名会直接覆盖上一张 —— 手动让开
        val target = uniqueFile(dir, fileName)
        try {
            FileOutputStream(target).use { out ->
                if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                    throw StatusImageException("图片编码失败，请重试")
                }
            }
        } catch (e: Exception) {
            target.delete()
            throw StatusImageException(writeErrorOf(e))
        }
        if (target.length() <= 0L) {
            target.delete()
            throw StatusImageException("生成的图片是空文件，请重试")
        }

        // 不扫的话，相册和微信的「最近照片」都看不到这张图
        runCatching {
            MediaScannerConnection.scanFile(context, arrayOf(target.absolutePath), arrayOf(StatusReport.MIME), null)
        }

        return Result(
            displayPath = target.absolutePath,
            uri = null,
            sizeBytes = target.length()
        )
    }

    /**
     * 写盘失败 → 固定中文。绝不把 `e.message` 拼进去（FileNotFoundException 的原文
     * 就是 `open failed: EACCES (Permission denied)` 这种英文）。
     */
    private fun writeErrorOf(e: Exception): String = when (e) {
        is StatusImageException -> e.message ?: StatusImageError.FALLBACK
        is SecurityException -> "没有存储权限，请在系统设置里允许本应用访问存储后再试"
        is IOException -> "写入相册失败，请检查剩余存储空间"
        else -> StatusImageError.FALLBACK
    }

    private fun uniqueFile(dir: File, fileName: String): File {
        val base = fileName.substringBeforeLast('.', fileName)
        val ext = fileName.substringAfterLast('.', "png")
        var candidate = File(dir, fileName)
        var index = 2
        while (candidate.exists()) {
            candidate = File(dir, "${base}_$index.$ext")
            index++
        }
        return candidate
    }
}
