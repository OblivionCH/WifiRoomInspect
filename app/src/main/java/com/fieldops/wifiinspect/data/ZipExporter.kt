package com.fieldops.wifiinspect.data

import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * 把某一周的巡检数据打包成 zip 并放到系统「下载」目录。
 *
 * zip 内部是**平铺**的，不建班级子目录：
 *   manifest.json
 *   2026-12-01_G1-01.png
 *   2026-12-03_G2-03.png
 *
 * 为什么不按班级分目录：每班一周只有一张图，文件名里已经带班级 ID
 * （`G1-01`），解压后一眼能区分。分成 `G1-01/images/xxx.png` 只会让人
 * 多点两层才能看到图。
 *
 * 导出的内容以**当前班级清单**为准（[rooms] 参数）：磁盘上可能还留着
 * 已经删掉的班级目录 —— 比如 1.2.0 之前用「楼层+教室号」命名的 `J101`，
 * 那是历史残留，不该混进这一周的报告里。manifest 同样按当前清单过滤。
 *
 * Android 10+ 走 MediaStore，不需要存储权限；
 * Android 9 及以下写公共下载目录，需要 WRITE_EXTERNAL_STORAGE（UI 层已处理申请）。
 */
object ZipExporter {

    /**
     * 导出结果，[displayPath] 用于提示用户去哪儿找文件。
     *
     * [replaced] = 同一周已经导过，这次覆盖了旧文件（1.14.0 起文件名按周固定，
     * 下载目录里一周只留一份，不会越导越多）。
     */
    data class Result(
        val displayPath: String,
        val uri: Uri?,
        val sizeBytes: Long,
        val replaced: Boolean = false
    )

    /**
     * 导出某一周。
     *
     * 1.7.0 起数据按天散在 `periods/2026-12-08/`、`periods/2026-12-09/` 里，
     * 所以这里接收的是**聚合后的快照**（[PeriodSnapshot]），而不是一个目录。
     * 每个班的图在哪个天目录，由 [PeriodSnapshot.dayOfRoom] 告诉 —— 不能
     * 拿"导出这天"去凑，那会漏掉周一测的班。
     */
    fun exportWeek(
        context: Context,
        store: InspectionStore,
        snapshot: PeriodSnapshot,
        rooms: List<RoomInfo>,
        /** 这一周是第几教学周。没设置教学周时为 null，文件名就不带前缀。 */
        termWeekNo: Int? = null,
        /**
         * 校名。打进文件名里（`弘益高级中学_第15周_….zip`）。
         *
         * 一台手机管好几所学校时，两个学校导出的 zip 都叫「第15周_12-01至12-05」
         * 落到同一个下载目录，收到的老师根本分不清哪个是自己的；
         * 转发到微信群里更是只能靠点开看截图才认得出。
         */
        schoolName: String? = null
    ): Result {
        val manifest = snapshot.manifest
        if (manifest.rooms.isEmpty()) {
            throw IOException("这一周还没有任何巡检数据，先归档几张截图再导出")
        }

        // 按当前清单筛一遍：不在清单里的班级（历史残留的 J101 之类）直接丢掉
        val keptRooms = LinkedHashMap<String, RoomRecord>()
        val images = ArrayList<Pair<String, File>>() // 平铺后的文件名 → 源文件
        val usedNames = HashSet<String>()

        rooms.forEach roomLoop@ { room ->
            val record = manifest.rooms[room.id] ?: return@roomLoop
            // 既没截图也没测速结果的空记录不用带出去
            if (record.shots.isEmpty() && record.net == null) return@roomLoop
            keptRooms[room.id] = record

            val day = snapshot.dayOfRoom[room.id] ?: return@roomLoop
            record.shots.forEach shotLoop@ { shot ->
                val file = store.imageFile(day, room.id, shot.fileName)
                if (!file.isFile) return@shotLoop
                val entryName = uniqueName(file.name, usedNames)
                images += entryName to file
            }
        }

        if (keptRooms.isEmpty()) {
            throw IOException("这一周还没有可导出的数据，先测一个班并归档截图")
        }

        // 文件名按教学周固定（`校名_第15周_2026-12-14至2026-12-20.zip`）：
        // 同一周不管哪天导都落到同一个名字，重复导出直接覆盖那一份 —— 以前「本周」
        // 用当天日期，周一导一份、周三补导又一份，下载目录里越堆越多，发群里还容易
        // 拿错。规则在 FileNames.exportZipName（有单测钉住"同一周同名"）
        val fileName = FileNames.exportZipName(schoolName, termWeekNo, snapshot.weekKey)
        val tmp = File(context.cacheDir, "export_$fileName")
        // 清单也过滤：否则已经删掉的班级还挂在 manifest.json 的 rooms 里
        val filtered = WeekManifest(
            week = snapshot.weekKey,
            rooms = keptRooms,
            updatedAt = manifest.updatedAt
        )

        try {
            ZipOutputStream(BufferedOutputStream(FileOutputStream(tmp))).use { zos ->
                zos.putNextEntry(ZipEntry("manifest.json"))
                zos.write(filtered.toJson().toString(2).toByteArray(Charsets.UTF_8))
                zos.closeEntry()

                images.forEach { (entryName, file) ->
                    zos.putNextEntry(ZipEntry(entryName))
                    file.inputStream().use { input -> input.copyTo(zos) }
                    zos.closeEntry()
                }
                zos.finish()
            }
            val result = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                writeViaMediaStore(context, tmp, fileName)
            } else {
                writeToLegacyDownloads(tmp, fileName)
            }
            return result.copy(sizeBytes = tmp.length())
        } finally {
            tmp.delete()
        }
    }

    /**
     * 文件名带班级 ID，理论上不会撞；真撞了（比如手动改过文件）加序号，
     * 别让 [ZipEntry] 覆盖前一张。
     */
    private fun uniqueName(raw: String, used: MutableSet<String>): String {
        if (used.add(raw)) return raw
        val base = raw.substringBeforeLast('.', raw)
        val ext = raw.substringAfterLast('.', "")
        val suffix = if (ext.isEmpty()) "" else ".$ext"
        var index = 2
        while (true) {
            val candidate = "${base}_$index$suffix"
            if (used.add(candidate)) return candidate
            index++
        }
    }

    /**
     * Android 10+：通过 MediaStore 落到 Download/WiFiInspect/，全程免权限。
     *
     * 同名文件已存在时**覆盖它**而不是新建：MediaStore 的 `insert` 遇到同名
     * 会自动改名叫 `xxx (1).zip`，那样一周导几次就多几份。这里先按名字找到
     * 旧记录（核对一下目录），找到就复用它的 uri 用 `"wt"` 截断写；新插入的
     * 才走 `IS_PENDING` 的可见性切换。
     */
    @RequiresApi(Build.VERSION_CODES.Q)
    private fun writeViaMediaStore(context: Context, src: File, fileName: String): Result {
        val resolver = context.contentResolver
        val relativePath = Environment.DIRECTORY_DOWNLOADS + "/" + SUB_DIR
        val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)

        val existing = findExisting(resolver, collection, relativePath, fileName)
        val reused = existing.firstOrNull()
        // 旧版本或手动操作留下的同名副本顺手清掉，这个目录里只留一份
        existing.drop(1).forEach { runCatching { resolver.delete(it, null, null) } }

        val uri = reused ?: run {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                put(MediaStore.MediaColumns.MIME_TYPE, "application/zip")
                put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            resolver.insert(collection, values)
                ?: throw IOException("无法在下载目录创建文件，请检查存储空间")
        }

        try {
            // 覆盖旧文件必须截断写：默认 "w" 不清空原文件，新包比旧包小时尾部会留着旧字节
            val output = resolver.openOutputStream(uri, "wt") ?: throw IOException("无法写入下载目录")
            output.use { out -> src.inputStream().use { it.copyTo(out) } }
        } catch (e: Exception) {
            // 新插入的文件写坏了要删掉，别留个半截；被复用的旧文件不动它
            if (reused == null) runCatching { resolver.delete(uri, null, null) }
            throw IOException("写入下载目录失败：${e.message}", e)
        }

        if (reused == null) {
            val values = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
            resolver.update(uri, values, null, null)
        }

        return Result(
            displayPath = "Download/$SUB_DIR/$fileName",
            uri = uri,
            sizeBytes = src.length(),
            replaced = reused != null
        )
    }

    /**
     * 在下载目录里找同名旧文件。
     *
     * 只按 DISPLAY_NAME 查（RELATIVE_PATH 末尾斜杠各家实现不完全一致，直接
     * EQUALS 可能查不到），拿到结果再核对一次目录，免得覆盖掉别的目录里同名的文件。
     */
    private fun findExisting(
        resolver: ContentResolver,
        collection: Uri,
        relativePath: String,
        fileName: String
    ): List<Uri> {
        val found = ArrayList<Uri>()
        runCatching {
            val projection = arrayOf(
                MediaStore.MediaColumns._ID,
                MediaStore.MediaColumns.RELATIVE_PATH
            )
            resolver.query(
                collection,
                projection,
                "${MediaStore.MediaColumns.DISPLAY_NAME} = ?",
                arrayOf(fileName),
                null
            )?.use { cursor ->
                while (cursor.moveToNext()) {
                    val path = cursor.getString(1)?.trimEnd('/') ?: continue
                    if (!path.equals(relativePath, ignoreCase = true)) continue
                    found += ContentUris.withAppendedId(collection, cursor.getLong(0))
                }
            }
        }
        return found
    }

    /** Android 9 及以下：直接写公共下载目录（同名直接覆盖）。 */
    private fun writeToLegacyDownloads(src: File, fileName: String): Result {
        val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val dir = File(downloads, SUB_DIR)
        if (!dir.exists() && !dir.mkdirs()) throw IOException("无法创建下载目录：${dir.absolutePath}")
        val target = File(dir, fileName)
        val replaced = target.isFile
        src.inputStream().use { input ->
            FileOutputStream(target).use { output -> input.copyTo(output) }
        }
        return Result(
            displayPath = target.absolutePath,
            uri = null,
            sizeBytes = target.length(),
            replaced = replaced
        )
    }

    private const val SUB_DIR = "WiFiInspect"
}
