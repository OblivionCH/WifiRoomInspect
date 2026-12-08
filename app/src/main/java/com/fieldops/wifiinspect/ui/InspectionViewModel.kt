package com.fieldops.wifiinspect.ui

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.fieldops.wifiinspect.data.ClassRepository
import com.fieldops.wifiinspect.data.InspectionStore
import com.fieldops.wifiinspect.data.NetProbe
import com.fieldops.wifiinspect.data.ProbeStage
import com.fieldops.wifiinspect.data.RoomInfo
import com.fieldops.wifiinspect.data.RoomMetaStore
import com.fieldops.wifiinspect.data.RoomRecord
import com.fieldops.wifiinspect.data.RoomStatus
import com.fieldops.wifiinspect.data.ShotRecord
import com.fieldops.wifiinspect.data.WeekManifest
import com.fieldops.wifiinspect.data.WifiConnector
import com.fieldops.wifiinspect.data.WifiState
import com.fieldops.wifiinspect.data.WifiStateHelper
import com.fieldops.wifiinspect.data.ZipExporter
import com.fieldops.wifiinspect.util.WeekUtil
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** 整个 App 的 UI 状态。 */
data class InspectionUiState(
    val loading: Boolean = true,
    val week: String = "",
    /** 界面上一律显示这个日期（2026-12-01），周次只作为落盘的目录名，不露面。 */
    val dateKey: String = "",
    val classes: List<RoomInfo> = emptyList(),
    /** 学校名，来自 classes.json 的根节点，会出现在归档截图的标题行里。 */
    val school: String = ClassRepository.DEFAULT_SCHOOL,
    val manifest: WeekManifest = WeekManifest.empty(""),
    /**
     * 班级 id → 该班应该连的 WiFi 名。
     *
     * 1.7.0 起从 `RoomRecord` 提到班级级（见 [RoomMetaStore]）：
     * SSID 是班级的固有属性，跟哪一周、哪一天无关。放在周期记录里，
     * 改成按天落盘后每天都会重写一遍，翻历史周还会读到那一周的旧值。
     */
    val ssidMap: Map<String, String> = emptyMap(),
    val busy: Boolean = false,
    val message: String? = null,
    val loadError: String? = null,
    val wifi: WifiState = WifiState(),
    /**
     * 由本 App 通过 [WifiConnector] 建立的那条 WiFi 连接对应的 SSID，没连时为 null。
     *
     * 为什么要和 [wifi] 分开记：specifier 连接是一条**绑定到 App 的临时网络**，
     * 系统默认路由未必立刻切过去，[WifiStateHelper.read] 读 activeNetwork 那一瞬间
     * 可能还是上一个网络的名字。这个值来自连接回调，是"我确实连上了谁"的权威答案。
     */
    val linkedSsid: String? = null,
    /** 正在发起 WiFi 连接（系统确认框还没落定）。 */
    val wifiConnecting: Boolean = false,
    /** 正在连的目标 SSID，用于按钮上显示「正在连接 X…」。 */
    val wifiConnectingSsid: String? = null,
    val netRunning: Boolean = false,
    val netStage: ProbeStage? = null,
    /**
     * 刚导出完的文件。UI 拿到它就去拉微信分享，处理完必须调
     * [InspectionViewModel.clearExported] 清掉，否则每次重组都会再弹一次。
     */
    val exported: ZipExporter.Result? = null
) {
    val totalCount: Int get() = classes.size
    val doneCount: Int get() = classes.count { manifest.rooms[it.id]?.done == true }

    /** 年级顺序，用于分组展示。 */
    val grades: List<String> get() = classes.map { it.grade }.distinct()

    fun recordOf(room: RoomInfo): RoomRecord? = manifest.rooms[room.id]

    /** 这个班应该连的 WiFi；没记过时为 null。 */
    fun ssidOf(room: RoomInfo): String? = ssidMap[room.id]

    fun classesOf(grade: String): List<RoomInfo> = classes.filter { it.grade == grade }

    fun doneCountOf(grade: String): Int =
        classesOf(grade).count { manifest.rooms[it.id]?.done == true }
}

/**
 * 唯一的状态持有者。所有文件操作和网络请求都在 Dispatchers.IO 上执行，
 * 主线程只做状态更新，避免 ANR。
 *
 * 测速过程中的实时速度单独走 [_liveSpeed]：它每 100ms 变一次，
 * 如果塞进 [InspectionUiState] 会让整页跟着重组，指针卡顿。
 */
class InspectionViewModel(application: Application) : AndroidViewModel(application) {

    private val store = InspectionStore(application)
    private val classRepository = ClassRepository(application)
    private val roomMeta = RoomMetaStore(application)
    private val wifiConnector = WifiConnector(application)

    private val _state = MutableStateFlow(InspectionUiState())
    val state: StateFlow<InspectionUiState> = _state.asStateFlow()

    private val _liveSpeed = MutableStateFlow(0.0)
    val liveSpeed: StateFlow<Double> = _liveSpeed.asStateFlow()

    private var netJob: Job? = null

    init {
        reload()
    }

    fun reload() {
        viewModelScope.launch {
            _state.update { it.copy(loading = true, loadError = null) }
            val week = WeekUtil.currentWeekKey()
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val classes = classRepository.load()
                    val school = classRepository.schoolName()
                    val manifest = store.loadManifest(week)
                    val wifi = WifiStateHelper.read(getApplication())
                    // 首次会顺手把老数据里散在各周 manifest 的 expectedSsid 搬过来
                    val ssidMap = roomMeta.loadWithMigration(store)
                    Loaded(classes, school, manifest, wifi, ssidMap)
                }
            }
            result.onSuccess { (classes, school, manifest, wifi, ssidMap) ->
                _state.update {
                    it.copy(
                        loading = false,
                        week = week,
                        dateKey = WeekUtil.currentDateKey(),
                        classes = classes,
                        school = school,
                        manifest = manifest,
                        wifi = mergeWifi(wifi),
                        ssidMap = ssidMap,
                        linkedSsid = wifiConnector.connectedSsid()
                    )
                }
            }.onFailure { error ->
                _state.update {
                    it.copy(loading = false, loadError = error.message ?: "读取班级清单失败")
                }
            }
        }
    }

    // ---------------------------------------------------------------- 班级管理

    fun addClass(grade: String, label: String) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val finalLabel = label.trim()
                    if (finalLabel.isNotEmpty() && classRepository.labelExists(grade, finalLabel)) {
                        throw IllegalStateException("「$grade $finalLabel」已经在清单里了")
                    }
                    classRepository.addClass(grade, finalLabel) to finalLabel
                }
            }
            result.onSuccess { (classes, finalLabel) ->
                _state.update {
                    it.copy(classes = classes, message = "已添加 $grade ${finalLabel.ifBlank { "新班级" }}")
                }
            }.onFailure { error ->
                _state.update { it.copy(message = "添加失败：${error.message}") }
            }
        }
    }

    fun removeClass(room: RoomInfo) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { classRepository.removeClass(room.id) }
            }
            result.onSuccess { classes ->
                _state.update {
                    it.copy(classes = classes, message = "已从清单移除 ${room.fullName}，已归档的截图保留在手机上")
                }
            }.onFailure { error ->
                _state.update { it.copy(message = "删除失败：${error.message}") }
            }
        }
    }

    // ---------------------------------------------------------------- 巡检操作

    /** 进入班级详情时以磁盘为准校正一次截图列表。 */
    fun refreshRoom(room: RoomInfo) {
        val week = _state.value.week
        if (week.isEmpty()) return
        viewModelScope.launch {
            val manifest = withContext(Dispatchers.IO) {
                runCatching { store.reconcileRoom(week, room.id, room.grade) }.getOrNull()
            }
            if (manifest != null) _state.update { it.copy(manifest = manifest) }
        }
    }

    /**
     * 检查是否跨天/跨周。
     *
     * week 和 dateKey 只在 [reload] 时算一次，App 挂着过夜就会出现
     * 「界面显示昨天、归档文件名是今天」；跨周还会把数据写进上一周的目录。
     * 每次回到前台比一次，变了就重载。
     */
    fun checkDateRollover() {
        if (_state.value.loading || _state.value.netRunning) return
        if (WeekUtil.currentWeekKey() != _state.value.week) reload()
    }

    // ---------------------------------------------------------------- 网络测试

    /**
     * 跑一次网络测试，完成后自动把结论写进巡检记录。
     *
     * 结论仍可手动改 —— 自动测的是"此刻这条链路"，而巡检员可能知道
     * 这个班本来就有已知问题，需要人工覆盖。
     */
    fun runNetTest(room: RoomInfo) {
        if (_state.value.netRunning) return
        val week = _state.value.week
        if (week.isEmpty()) return

        netJob = viewModelScope.launch {
            _liveSpeed.value = 0.0
            _state.update { it.copy(netRunning = true, netStage = ProbeStage.LATENCY) }

            // 不能用 runCatching：它会把协程取消也当成"失败"，弹一句
            // 「测试失败：Job was cancelled」。取消是用户主动的，不该报错
            val result = try {
                Result.success(
                    NetProbe.run(
                        // 走本 App 自己建立的那条连接。传 null 就是系统默认网络。
                        // 不传的话：用 specifier 连上 B 班的 WiFi 后，系统默认路由可能
                        // 还停在 A 班，测出来的数字张冠李戴
                        network = wifiConnector.connectedNetwork(),
                        onStage = { stage -> _state.update { s -> s.copy(netStage = stage) } },
                        onLiveSpeed = { speed -> _liveSpeed.value = speed }
                    )
                )
            } catch (e: CancellationException) {
                // 状态已经在 cancelNetTest() 里收尾了，这里直接退出
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }

            result.onSuccess { r ->
                // 首次测速时把当时的 SSID 记成这个班的「应该连的 WiFi」。
                //
                // 1.7.0 起写进 RoomMetaStore（班级级），不再是周期记录的一部分 ——
                // 否则按天落盘后每天都要重写一遍，翻历史周还会读到那一周的旧值。
                //
                // 仍然「只在没记过时写」：万一这次就是在错的班上测的，
                // 不能把正确值覆盖掉，要改得靠 UI 上的「按当前重记」。
                //
                // 以连接回调里的 SSID 为准 —— 那才是这次测速真正走的链路
                val observedSsid = wifiConnector.connectedSsid() ?: _state.value.wifi.ssid
                val rememberedSsidMap = withContext(Dispatchers.IO) {
                    if (observedSsid != null && _state.value.ssidMap[room.id] == null) {
                        runCatching { roomMeta.setExpectedSsid(room.id, observedSsid) }.getOrNull()
                    } else {
                        null
                    }
                }

                val manifest = withContext(Dispatchers.IO) {
                    runCatching {
                        store.updateRoom(week, room.id, room.grade) { rec ->
                            rec.copy(
                                net = r.toSnapshot(),
                                status = if (r.normal) RoomStatus.NORMAL.name else RoomStatus.ABNORMAL.name
                            )
                        }
                    }.getOrNull()
                }
                _liveSpeed.value = 0.0
                _state.update {
                    it.copy(
                        netRunning = false,
                        netStage = null,
                        manifest = manifest ?: it.manifest,
                        ssidMap = rememberedSsidMap ?: it.ssidMap,
                        message = if (r.normal) "网络正常" else "网络异常：${r.verdictNote ?: "未知原因"}"
                    )
                }
            }.onFailure { error ->
                _liveSpeed.value = 0.0
                _state.update {
                    it.copy(
                        netRunning = false,
                        netStage = null,
                        message = "测试失败：${error.message ?: "未知错误"}"
                    )
                }
            }
        }
    }

    fun cancelNetTest() {
        netJob?.cancel()
        netJob = null
        _liveSpeed.value = 0.0
        _state.update { it.copy(netRunning = false, netStage = null, message = "已取消测试") }
    }

    /**
     * 把当前连着的 WiFi 记成这个班的「应该连的 WiFi」。
     *
     * 用于「第一次就测错了班」的情况：那次测试会把错的 SSID 写成期望值，
     * 之后每次进来都提示不一致。给一个显式的重记入口，比让用户清数据好。
     */
    fun rememberCurrentSsid(room: RoomInfo) {
        val ssid = wifiConnector.connectedSsid() ?: _state.value.wifi.ssid ?: return
        val week = _state.value.week
        if (week.isEmpty()) return
        viewModelScope.launch {
            val map = withContext(Dispatchers.IO) {
                runCatching { roomMeta.setExpectedSsid(room.id, ssid) }.getOrNull()
            }
            _state.update {
                it.copy(
                    ssidMap = map ?: it.ssidMap,
                    message = "已把「$ssid」记为本班 WiFi"
                )
            }
        }
    }

    fun refreshWifi() {
        viewModelScope.launch {
            val wifi = withContext(Dispatchers.IO) {
                runCatching { WifiStateHelper.read(getApplication()) }.getOrDefault(WifiState())
            }
            _state.update {
                it.copy(wifi = mergeWifi(wifi), linkedSsid = wifiConnector.connectedSsid())
            }
        }
    }

    /**
     * 把系统读到的状态和「本 App 自己建的那条连接」合并。
     *
     * specifier 连接建立后，系统要过一会儿才会把 activeNetwork 切过去，
     * 而 [refreshWifi] 是在 onAvailable 之后立刻调的 —— 不合并的话会看到
     * 「连上了却还显示上一个班的名字」，现场第一反应是"这功能没生效"。
     */
    private fun mergeWifi(base: WifiState): WifiState {
        val linked = wifiConnector.connectedSsid() ?: return base
        return base.copy(connected = true, ssid = linked)
    }

    // ---------------------------------------------------------------- WiFi 切换

    /**
     * 连到本班的目标 WiFi（[InspectionUiState.ssidOf]）。
     *
     * 走 [WifiConnector] 的 `WifiNetworkSpecifier`：一条只属于 App 的临时连接。
     * 系统会弹一次确认框（"「班级巡检」想要连接到 XXX"），用户点「连接」才建立 ——
     * 这一步取消不了，是 Android 的硬约束，所以 UI 上要提前讲清楚。
     *
     * 不记住"上次连过"：每个班 SSID 都不同，本来就该走一个断一个。
     */
    fun connectRoomWifi(room: RoomInfo) {
        if (_state.value.wifiConnecting) return

        val ssid = _state.value.ssidOf(room)
        if (ssid.isNullOrBlank()) {
            _state.update {
                it.copy(message = "本班还没记过 WiFi。先用系统列表连一次并测速，之后就能一键连")
            }
            return
        }
        if (!wifiConnector.isSupported) {
            _state.update { it.copy(message = "系统版本过低，请用「系统 WiFi 列表」连接") }
            return
        }

        _state.update { it.copy(wifiConnecting = true, wifiConnectingSsid = ssid) }

        wifiConnector.connect(ssid) { result ->
            result.onSuccess {
                _state.update {
                    it.copy(
                        wifiConnecting = false,
                        wifiConnectingSsid = null,
                        message = "已连上「$ssid」"
                    )
                }
            }.onFailure { error ->
                _state.update {
                    it.copy(
                        wifiConnecting = false,
                        wifiConnectingSsid = null,
                        message = error.message ?: "连接失败"
                    )
                }
            }
            // 成功失败都重读一次：失败时可能反而连到了别处（用户手动改过），
            // 界面上显示的状态必须和真实链路一致
            refreshWifi()
        }
    }

    /** 断开本 App 建立的那条连接，把网络交还给系统。 */
    fun disconnectRoomWifi() {
        val ssid = wifiConnector.connectedSsid()
        wifiConnector.disconnect()
        _state.update {
            it.copy(
                linkedSsid = null,
                wifiConnecting = false,
                wifiConnectingSsid = null,
                message = if (ssid != null) "已断开「$ssid」" else "当前没有由本 App 建立的连接"
            )
        }
        refreshWifi()
    }

    // ---------------------------------------------------------------- 归档

    /** 从相册选一张第三方 App 的截图归档。每班只留一张，旧的会被替换。 */
    fun archiveFromPicker(room: RoomInfo, uri: Uri) {
        val week = _state.value.week
        if (week.isEmpty()) return
        viewModelScope.launch {
            _state.update { it.copy(busy = true) }
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val shot = store.importImage(week, room.id, WeekUtil.currentDateKey(), uri)
                    store.replaceShot(week, room.id, room.grade, shot)
                }
            }
            result.onSuccess { manifest ->
                _state.update {
                    it.copy(busy = false, manifest = manifest, message = "已归档截图，${room.fullName} 完成")
                }
            }.onFailure { error ->
                _state.update { it.copy(busy = false, message = "归档失败：${error.message}") }
            }
        }
    }

    /** 把测速卡片渲染出的 Bitmap 直接归档，不经过相册。 */
    fun archiveNetBitmap(room: RoomInfo, bitmap: Bitmap) {
        val week = _state.value.week
        if (week.isEmpty()) return
        viewModelScope.launch {
            _state.update { it.copy(busy = true) }
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val shot = store.saveBitmap(week, room.id, WeekUtil.currentDateKey(), bitmap)
                    store.replaceShot(week, room.id, room.grade, shot)
                }
            }
            result.onSuccess { manifest ->
                _state.update {
                    it.copy(busy = false, manifest = manifest, message = "已归档测速结果，${room.fullName} 完成")
                }
            }.onFailure { error ->
                _state.update { it.copy(busy = false, message = "归档失败：${error.message}") }
            }
        }
    }

    /**
     * 删掉某班已归档的截图。
     *
     * 删除后这个班的 shots 为空，完成状态自动变回未完成 —— 不需要额外再点一次
     * 「撤销完成」，这是 1.4.2 把完成状态交给截图管理的直接好处。
     */
    fun deleteShot(room: RoomInfo, shot: ShotRecord) {
        val week = _state.value.week
        if (week.isEmpty()) return
        viewModelScope.launch {
            _state.update { it.copy(busy = true) }
            val result = withContext(Dispatchers.IO) {
                runCatching { store.deleteShot(week, room.id, room.grade, shot.fileName) }
            }
            result.onSuccess { manifest ->
                _state.update {
                    it.copy(
                        busy = false,
                        manifest = manifest,
                        message = "已删除截图，${room.fullName} 回到未完成"
                    )
                }
            }.onFailure { error ->
                _state.update { it.copy(busy = false, message = "删除失败：${error.message}") }
            }
        }
    }

    // ---------------------------------------------------------------- 导出

    /** 导出本周数据为 zip，落到系统下载目录。只导出当前清单里的班级。 */
    fun exportWeek() {
        val snapshot = _state.value
        val week = snapshot.week
        if (week.isEmpty()) return
        viewModelScope.launch {
            _state.update { it.copy(busy = true) }
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    ZipExporter.exportWeek(
                        getApplication<Application>(),
                        store,
                        week,
                        snapshot.classes
                    )
                }
            }
            result.onSuccess { export ->
                val mb = export.sizeBytes / 1024.0 / 1024.0
                val text = "已导出到 ${export.displayPath}（" + String.format("%.1f", mb) + " MB）"
                // 带上 exported，UI 收到就直接拉起微信发送
                _state.update { it.copy(busy = false, message = text, exported = export) }
            }.onFailure { error ->
                _state.update { it.copy(busy = false, message = "导出失败：${error.message}") }
            }
        }
    }

    /** UI 处理完分享后清掉，避免重复拉起。 */
    fun clearExported() {
        _state.update { it.copy(exported = null) }
    }

    fun clearMessage() {
        _state.update { it.copy(message = null) }
    }

    /** 手动指定周次（补录上周数据用），传 null 恢复自动计算。 */
    fun switchWeek(week: String?) {
        WeekUtil.setWeekOverride(week)
        reload()
    }

    /** 取截图文件，供 UI 预览。只构造 File 对象，不做 IO。 */
    fun imageFile(room: RoomInfo, fileName: String): File =
        store.imageFile(_state.value.week, room.id, fileName)

    /**
     * ViewModel 销毁时一定要断开 specifier 连接。
     *
     * 不解绑的话这条网络会一直挂在那儿占着 WiFi 射频，用户回到桌面发现
     * 手机连着一个自己不认识的学校 WiFi，还以为中了什么。
     */
    override fun onCleared() {
        wifiConnector.disconnect()
        super.onCleared()
    }
}

/** reload() 一次 IO 读回来的东西，省得拆成多次 withContext。 */
private data class Loaded(
    val classes: List<RoomInfo>,
    val school: String,
    val manifest: WeekManifest,
    val wifi: WifiState,
    val ssidMap: Map<String, String>
)
