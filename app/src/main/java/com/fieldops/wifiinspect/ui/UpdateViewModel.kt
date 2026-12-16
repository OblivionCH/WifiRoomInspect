package com.fieldops.wifiinspect.ui

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.fieldops.wifiinspect.data.SharedPrefsStore
import com.fieldops.wifiinspect.data.UpdateClient
import com.fieldops.wifiinspect.data.UpdateConfig
import com.fieldops.wifiinspect.data.UpdateError
import com.fieldops.wifiinspect.data.UpdateMirror
import com.fieldops.wifiinspect.data.UpdateRelease
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** 在线升级的当前阶段。对话框长什么样、按钮是什么，全看它。 */
enum class UpdateStage {
    /** 没有任何弹窗。 */
    IDLE,

    /** 正在查版本清单。 */
    CHECKING,

    /** 手动检查，已经是最新。 */
    LATEST,

    /** 有新版本，等用户决定要不要下。 */
    AVAILABLE,

    /** 正在下载安装包。 */
    DOWNLOADING,

    /** 下完并校验通过，等用户点「安装」。 */
    READY,

    /** 检查失败（release == null）或下载失败（release != null），文案在 message。 */
    ERROR
}

/**
 * 在线升级的界面状态。
 *
 * 单独一个 StateFlow（挂在 AppRoot 级的 [UpdateViewModel] 上），不并进
 * `InspectionUiState`：升级是「整个 App」的事，不属于某所学校，换学校也不该重来。
 */
data class UpdateUiState(
    val stage: UpdateStage = UpdateStage.IDLE,
    /** 发现 / 正在处理的新版本。ERROR 时保留：release != null 表示是下载阶段失败。 */
    val release: UpdateRelease? = null,
    /** 下载进度 0..1；null = 总大小未知（转圈）。 */
    val progress: Float? = null,
    val downloaded: Long = 0L,
    val total: Long = 0L,
    /** 固定中文：失败原因 / 安装权限引导（见 [UpdateError]）。 */
    val message: String? = null,
    /** 已下载并校验通过的文件对应的 `content://` URI。 */
    val installUri: String? = null,
    /** 本机版本号（弹窗里显示「当前 v1.16.1」）。 */
    val localVersionName: String = "",
    /** 自定义清单地址回显；空 = 默认 GitHub Releases。 */
    val customUrl: String = "",
    /** 自定义下载镜像前缀回显；空 = 先走内置镜像、直连兜底。 */
    val customMirror: String = "",
    /** 已跳到系统「安装未知应用」页，等用户回来后再试安装。 */
    val awaitingPermission: Boolean = false
) {
    val busy: Boolean get() = stage == UpdateStage.CHECKING || stage == UpdateStage.DOWNLOADING

    val showDialog: Boolean get() = stage != UpdateStage.IDLE
}

/**
 * 应用内在线升级：检查 → 下载 → 校验 → 拉起系统安装。
 *
 * 几条硬规则（都是现场踩出来的）：
 * 1. **能不能装看 versionCode**，不看 versionName（见 [UpdateRelease.isNewerThan]）。
 * 2. 下载走自己这一路（不依赖 DownloadManager）：要边下边算 SHA-256、要显示进度、
 *    要能在取消时立刻停，而且 DownloadManager 下载完成后给的 URI 在不同 ROM 上
 *    还要再查一次表，反而多一层不可控。
 * 3. 装之前必须校验大小与 SHA-256；校验不过的文件不留盘。
 * 4. 失败只弹固定中文（[UpdateError]），英文异常原文一概不显示。
 * 5. 自动检查静默：没更新 / 失败都不打扰；手动检查才弹「已是最新」或失败原因。
 */
class UpdateViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application

    private val config = UpdateConfig(
        SharedPrefsStore(
            application.getSharedPreferences(UpdateConfig.PREFS_NAME, Context.MODE_PRIVATE)
        )
    )

    private val client = UpdateClient()

    private val localVersion: Pair<Int, String>? = readLocalVersion()

    private val _state = MutableStateFlow(
        UpdateUiState(
            localVersionName = localVersion?.second.orEmpty(),
            customUrl = config.manifestUrl(),
            customMirror = config.mirrorPrefix()
        )
    )
    val state: StateFlow<UpdateUiState> = _state.asStateFlow()

    private var job: Job? = null

    private var autoChecked = false

    // ---------------------------------------------------------------- 检查

    /**
     * 冷启动自动检查一次（每次进程只查一次）。
     *
     * 查到新版本会弹窗；没查到、网络不通都**不打扰** —— 自动检查失败还弹框，
     * 在教室没网的场景下每次开 App 都要点一次「关闭」，很快就被当成垃圾提示。
     */
    fun autoCheck() {
        if (autoChecked) return
        autoChecked = true
        check(manual = false)
    }

    /** 手动点「检查更新」：一定给结果（有新版本 / 已是最新 / 失败原因）。 */
    fun checkNow() {
        check(manual = true)
    }

    private fun check(manual: Boolean) {
        val current = _state.value
        // 正在下载就别打断了：重新检查会把下载进度和包一起丢掉
        if (current.stage == UpdateStage.DOWNLOADING) return
        job?.cancel()
        val local = localVersion
        if (local == null) {
            if (manual) {
                _state.update {
                    it.copy(stage = UpdateStage.ERROR, release = null, message = UpdateError.FALLBACK)
                }
            }
            return
        }
        _state.update {
            it.copy(
                stage = UpdateStage.CHECKING,
                release = null,
                message = null,
                progress = null,
                downloaded = 0L,
                total = 0L,
                installUri = null,
                awaitingPermission = false
            )
        }
        job = viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { fetchLatest() }
            }
            result.onSuccess { release ->
                if (release.isNewerThan(local.first, local.second)) {
                    _state.update { it.copy(stage = UpdateStage.AVAILABLE, release = release) }
                } else if (manual) {
                    _state.update { it.copy(stage = UpdateStage.LATEST, release = release) }
                } else {
                    _state.update { it.copy(stage = UpdateStage.IDLE, release = null) }
                }
            }.onFailure { error ->
                if (error is CancellationException) throw error
                if (manual) {
                    _state.update {
                        it.copy(
                            stage = UpdateStage.ERROR,
                            release = null,
                            message = UpdateError.messageOf(error)
                        )
                    }
                } else {
                    _state.update { it.copy(stage = UpdateStage.IDLE, release = null) }
                }
            }
        }
    }

    private fun fetchLatest(): UpdateRelease {
        val custom = config.manifestUrl()
        val mirror = config.mirrorPrefix()
        return if (custom.isNotEmpty()) client.fetchManifest(custom, mirror)
        else client.fetchLatestGitHub(mirror)
    }

    // ---------------------------------------------------------------- 下载

    /** 开始（或重试）下载当前发现的新版本。 */
    fun download() {
        val release = _state.value.release ?: return
        if (_state.value.stage == UpdateStage.DOWNLOADING) return
        job?.cancel()
        _state.update {
            it.copy(
                stage = UpdateStage.DOWNLOADING,
                message = null,
                progress = if (release.sizeBytes > 0) 0f else null,
                downloaded = 0L,
                total = release.sizeBytes,
                installUri = null,
                awaitingPermission = false
            )
        }
        job = viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val dir = File(app.filesDir, UPDATE_DIR).apply { mkdirs() }
                    val target = File(dir, fileNameOf(release))
                    // 只留当前要装的这一个包，旧版本安装包删掉，免得越积越多
                    runCatching {
                        dir.listFiles()
                            ?.filter { it.absolutePath != target.absolutePath }
                            ?.forEach { it.delete() }
                    }
                    var lastPercent = -1
                    var lastAt = 0L
                    client.download(
                        release = release,
                        target = target,
                        onProgress = { done, total ->
                            val now = System.currentTimeMillis()
                            val percent = if (total > 0) (done * 100 / total).toInt() else -1
                            // 每块都刷 StateFlow 会让整页重组得很频繁，按 1% 或 200ms 节流
                            if (percent != lastPercent || now - lastAt >= PROGRESS_INTERVAL_MS) {
                                lastPercent = percent
                                lastAt = now
                                _state.update { st ->
                                    st.copy(
                                        progress = if (total > 0) {
                                            (done.toFloat() / total).coerceIn(0f, 1f)
                                        } else {
                                            null
                                        },
                                        downloaded = done,
                                        total = if (total > 0) total else release.sizeBytes
                                    )
                                }
                            }
                        },
                        cancelled = { !isActive },
                        mirrorPrefix = config.mirrorPrefix(),
                        onAttempt = { index, route ->
                            // 换线路时把进度归零并提示；第 1 条（通常是自定义 / 内置镜像）不提示
                            _state.update { st ->
                                if (st.stage != UpdateStage.DOWNLOADING) {
                                    st
                                } else {
                                    st.copy(
                                        message = if (index == 0) {
                                            null
                                        } else if (route.mirror) {
                                            "当前线路不通，正在通过${route.label}重试…"
                                        } else {
                                            "镜像线路都不通，正在改走直连下载…"
                                        },
                                        progress = if (index == 0) {
                                            st.progress
                                        } else if (release.sizeBytes > 0) {
                                            0f
                                        } else {
                                            null
                                        },
                                        downloaded = if (index == 0) st.downloaded else 0L,
                                        total = if (index == 0) st.total else release.sizeBytes
                                    )
                                }
                            }
                        }
                    )
                    target
                }
            }
            result.onSuccess { file ->
                val uri = runCatching {
                    FileProvider.getUriForFile(app, app.packageName + FILE_PROVIDER_SUFFIX, file)
                }.getOrNull()
                if (uri == null) {
                    _state.update {
                        it.copy(
                            stage = UpdateStage.ERROR,
                            message = UpdateError.FILE_PROVIDER,
                            progress = null
                        )
                    }
                } else {
                    _state.update {
                        it.copy(
                            stage = UpdateStage.READY,
                            progress = 1f,
                            downloaded = it.total.takeIf { t -> t > 0 } ?: it.downloaded,
                            installUri = uri.toString(),
                            message = null,
                            awaitingPermission = false
                        )
                    }
                }
            }.onFailure { error ->
                if (error is CancellationException) throw error
                _state.update {
                    it.copy(
                        stage = UpdateStage.ERROR,
                        message = UpdateError.messageOf(error),
                        progress = null
                    )
                }
            }
        }
    }

    // ---------------------------------------------------------------- 安装

    /**
     * 拉起系统安装器。
     *
     * Android 8+ 装第三方 APK 要「安装未知应用」授权（`REQUEST_INSTALL_PACKAGES`）。
     * 没给就先跳到本应用的授权页，返回后由 [onResumed] 自动接着装 ——
     * 不让用户自己找「设置 → 应用 → 特殊权限」。
     */
    fun install() {
        val current = _state.value
        val uriText = current.installUri ?: return
        if (current.stage != UpdateStage.READY) return

        val granted = canInstallPackages()
        if (!granted) {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.fromParts("package", app.packageName, null)
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val opened = runCatching { app.startActivity(intent) }.isSuccess
            _state.update {
                it.copy(
                    awaitingPermission = opened,
                    message = if (opened) UpdateError.ALLOW_INSTALL else UpdateError.OPEN_SETTINGS_FAILED
                )
            }
            return
        }

        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(Uri.parse(uriText), APK_MIME)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val launched = runCatching { app.startActivity(intent) }.isSuccess
        _state.update {
            it.copy(
                awaitingPermission = false,
                message = if (launched) null else UpdateError.NO_INSTALLER
            )
        }
    }

    /**
     * 回到前台时调：刚从「安装未知应用」设置页回来且已授权，就直接接着拉起安装器。
     * 没授权就什么都不做，弹窗上的引导文字还在。
     */
    fun onResumed() {
        val current = _state.value
        if (current.stage != UpdateStage.READY || !current.awaitingPermission) return
        val granted = canInstallPackages()
        if (!granted) return
        _state.update { it.copy(awaitingPermission = false, message = null) }
        install()
    }

    // ---------------------------------------------------------------- 弹窗 / 更新源

    /** 关掉弹窗（下载中点「取消」也走这里：中止下载、清状态、半截包由网络层删掉）。 */
    fun dismiss() {
        job?.cancel()
        job = null
        _state.update {
            it.copy(
                stage = UpdateStage.IDLE,
                message = null,
                progress = null,
                downloaded = 0L,
                total = 0L,
                installUri = null,
                awaitingPermission = false
            )
        }
    }

    /**
     * 保存自定义清单地址（空串 = 恢复默认 GitHub 发布源）与下载镜像前缀（空串 = 先内置镜像、直连兜底）。
     * @return null = 保存成功；否则是固定中文校验错误，显示在输入框下面。
     */
    fun saveSource(inputUrl: String, inputMirror: String): String? {
        val urlError = UpdateConfig.validateUrl(inputUrl)
        if (urlError != null) return urlError
        val mirrorError = UpdateMirror.validatePrefix(inputMirror)
        if (mirrorError != null) return mirrorError
        config.saveManifestUrl(inputUrl)
        config.saveMirrorPrefix(inputMirror)
        _state.update {
            it.copy(customUrl = config.manifestUrl(), customMirror = config.mirrorPrefix())
        }
        return null
    }

    private fun canInstallPackages(): Boolean =
        runCatching { app.packageManager.canRequestPackageInstalls() }.getOrDefault(false)

    private fun readLocalVersion(): Pair<Int, String>? = runCatching {
        @Suppress("DEPRECATION")
        val info = app.packageManager.getPackageInfo(app.packageName, 0)
        PackageInfoCompat.getLongVersionCode(info).toInt() to info.versionName.orEmpty()
    }.getOrNull()

    /** 安装包文件名只保留 `[A-Za-z0-9._-]`，防止自定义 versionName 里带路径分隔符。 */
    private fun fileNameOf(release: UpdateRelease): String {
        val safe = release.versionName.replace(Regex("[^A-Za-z0-9._-]"), "_").take(40)
        return "ClassroomInspect-${safe.ifEmpty { "update" }}.apk"
    }

    companion object {
        /** 安装包落盘目录：`filesDir/updates/`，和 `res/xml/file_paths.xml` 里的 `files-path` 对应。 */
        private const val UPDATE_DIR = "updates"

        /** 和 AndroidManifest 里 FileProvider 的 `${applicationId}.fileprovider` 对应。 */
        private const val FILE_PROVIDER_SUFFIX = ".fileprovider"

        private const val APK_MIME = "application/vnd.android.package-archive"

        private const val PROGRESS_INTERVAL_MS = 200L
    }
}
