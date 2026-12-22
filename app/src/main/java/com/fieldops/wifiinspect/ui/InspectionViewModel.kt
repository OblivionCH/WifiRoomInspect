package com.fieldops.wifiinspect.ui

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.fieldops.wifiinspect.data.ClassMigration
import com.fieldops.wifiinspect.data.ClassRepository
import com.fieldops.wifiinspect.data.AutoInspectPolicy
import com.fieldops.wifiinspect.data.AutoWifiPolicy
import com.fieldops.wifiinspect.data.GradeRules
import com.fieldops.wifiinspect.data.InspectionStore
import com.fieldops.wifiinspect.data.FeishuClient
import com.fieldops.wifiinspect.data.FeishuConfig
import com.fieldops.wifiinspect.data.FeishuCredentials
import com.fieldops.wifiinspect.data.FeishuLink
import com.fieldops.wifiinspect.data.FeishuLinkResult
import com.fieldops.wifiinspect.data.FeishuQueue
import com.fieldops.wifiinspect.data.FeishuRowIndex
import com.fieldops.wifiinspect.data.FeishuSync
import com.fieldops.wifiinspect.data.FeishuWeekInput
import com.fieldops.wifiinspect.data.SharedPrefsStore
import com.fieldops.wifiinspect.data.ImageExporter
import com.fieldops.wifiinspect.data.NetProbe
import com.fieldops.wifiinspect.data.PeriodAggregator
import com.fieldops.wifiinspect.data.PeriodMigrator
import com.fieldops.wifiinspect.data.PeriodSnapshot
import com.fieldops.wifiinspect.data.ProbeStage
import com.fieldops.wifiinspect.data.RoomGroups
import com.fieldops.wifiinspect.data.RoomInfo
import com.fieldops.wifiinspect.data.RoomMetaStore
import com.fieldops.wifiinspect.data.SchoolPresetRules
import com.fieldops.wifiinspect.data.SchoolPresetStore
import com.fieldops.wifiinspect.data.SchoolPresets
import com.fieldops.wifiinspect.data.RoomMarks
import com.fieldops.wifiinspect.data.RoomRecord
import com.fieldops.wifiinspect.data.RoomStatus
import com.fieldops.wifiinspect.data.SchoolEntry
import com.fieldops.wifiinspect.data.SchoolStore
import com.fieldops.wifiinspect.data.ShotRecord
import com.fieldops.wifiinspect.data.SsidAuto
import com.fieldops.wifiinspect.data.SsidRules
import com.fieldops.wifiinspect.data.StatusImageError
import com.fieldops.wifiinspect.data.StatusReport
import com.fieldops.wifiinspect.data.TermAnchor
import com.fieldops.wifiinspect.data.TermCalendar
import com.fieldops.wifiinspect.data.TermWeek
import com.fieldops.wifiinspect.data.WeekManifest
import com.fieldops.wifiinspect.data.WifiConnector
import com.fieldops.wifiinspect.data.WifiState
import com.fieldops.wifiinspect.data.WifiStateHelper
import com.fieldops.wifiinspect.data.ZipExporter
import com.fieldops.wifiinspect.util.FlushGuard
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
import java.time.LocalDate
import java.util.Locale

/** 整个 App 的 UI 状态。 */
data class InspectionUiState(
    val loading: Boolean = true,
    /** 正在查看的周（`2026-W50`）。默认本周，可以通过日历切到历史周。 */
    val week: String = "",
    /** 今天所属的周。用来判断 [week] 是不是"本周" —— 是才能写。 */
    val todayWeek: String = "",
    /** 今天的天 key（`2026-12-08`）。**所有写入都落到这一天**，见 [PeriodAggregator] 的说明。 */
    val today: String = "",
    /** 这一周的起止日期，`12-01` 这种短格式，给只读横幅用。 */
    val weekStart: String = "",
    val weekEnd: String = "",
    /** 有数据的天（`2026-12-01`），日历画标记用。 */
    val daysWithData: Set<String> = emptySet(),
    /**
     * 教学周锚点。null = 还没设置过开学日期 —— 这时**界面上不显示任何周号**。
     *
     * 宁可不显示也不猜一个 9 月 1 日：学校要是不在那天开学，显示出来的就是错的周次，
     * 而错的周次比没有周次更难被发现。
     */
    val termAnchor: TermAnchor? = null,
    /** 正在看的这一周是第几教学周。没设置、或这一周在开学前，为 null。 */
    val termWeekNo: Int? = null,
    /** 界面上一律显示这个日期（2026-12-01），周次只作为落盘的目录名，不露面。 */
    val dateKey: String = "",
    val classes: List<RoomInfo> = emptyList(),
    /**
     * 清单里定义的所有年级（含暂时没有班的），顺序即显示顺序。
     *
     * 分组标题按它画，而不是按 [classes] 里出现过的年级反推：把某个年级的班
     * 删光之后它得留在原地（带「＋ 添加」），否则就再也加不回这个年级了。
     */
    val gradeDefs: List<String> = emptyList(),
    /** 校名。来自 `schools.json`（[SchoolStore]），会出现在归档截图的标题行和导出文件名里。 */
    val school: String = "",
    val manifest: WeekManifest = WeekManifest.empty(""),
    /**
     * 班级 id → 这条记录所在的天 key。
     *
     * [manifest] 是聚合结果，记录可能来自本周任何一天；截图散在各自的
     * 天目录里，预览和导出都得靠这个才能把文件找回来。
     */
    val dayOfRoom: Map<String, String> = emptyMap(),
    /**
     * 班级 id → 该班**手动**填的 WiFi 名（1.36.0 起只存手动值）。
     *
     * 1.7.0 起从 `RoomRecord` 提到班级级（见 [RoomMetaStore]）：
     * SSID 是班级的固有属性，跟哪一周、哪一天无关。放在周期记录里，
     * 改成按天落盘后每天都会重写一遍，翻历史周还会读到那一周的旧值。
     *
     * 没手动填的班由 [autoSsidMap] 按预设自动推导；显示 / 判定 / 导出一律用
     * [ssidOf] / [effectiveSsidMap]（手动优先）。
     */
    val ssidMap: Map<String, String> = emptyMap(),
    /**
     * 班级 id → 楼层 / 路线分组名（1.15.0，见 [RoomMetaStore.Meta.groups]）。
     * 列表页按分组显示、按规律批量设 SSID 都读它；没设过的班不在表里。
     */
    val groupMap: Map<String, String> = emptyMap(),
    /**
     * 学校预设（1.16.0；1.20.0 起整份放这里）：存在 `school-meta.json`，学校列表「管理 → 预设」里改。
     * [SchoolPresets.buildings] 是楼栋（其下可挂楼层 / 房间号子项），[SchoolPresets.ssidPrefixes]
     * 是戳一下就能填到 SSID / 模板最前的前缀，两者都可选绑定（一层楼就一个前缀的学校）。
     * 全都只是输入快捷方式，仍然允许手写不在预设里的值。
     */
    val presets: SchoolPresets = SchoolPresets(),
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
    /**
     * 选班自动连：从列表点进一个班时，如果它绑过 SSID 且当前连的不是它，
     * 直接发起连接（系统还会弹一次确认框，那是 Android 的硬约束）。
     * 默认开；关掉之后只能手动点「连接本班 WiFi」。
     */
    val autoConnectWifi: Boolean = true,
    /**
     * 进班自动测速并归档（1.14.0）：连上本班 WiFi 后自动开始测速，测完自动把
     * 网络测试卡截下来归档。默认开；判定见 [AutoInspectPolicy]。
     */
    val autoInspect: Boolean = true,
    /**
     * 自动测速完成后，请详情页把网络测试卡截图归档的请求（值是班级 id）。
     *
     * 为什么要绕回 UI：截图要 view 和卡片的窗口坐标（见 NetTestCard.captureRegion），
     * ViewModel 碰不到。这里只放"该某某班截一张"的事实，截完由 UI 调
     * [InspectionViewModel.clearAutoArchive] 清掉，保证只截一次。
     */
    val autoArchiveRoomId: String? = null,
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
    val exported: ZipExporter.Result? = null,
    /**
     * 刚生成的状态图。和 [exported] 分开是因为 UI 的处理方式不同：
     * zip 走 `shareZip`，图走 `shareImage`（MIME 不一样，微信对两者的处理也不同）。
     */
    val postedImage: ImageExporter.Result? = null,
    /**
     * 班号编码的迁移预览。非空时界面弹一张"哪些班要改、改成什么"的表。
     *
     * 算好放在状态里而不是让界面自己算：一眼看不完四十八行，用户很可能一边看一边
     * 上下滑，中途状态一变（归档了某个班）就重算一次、列表跳动会让人以为点错了。
     */
    val codePlan: ClassMigration.Plan? = null,

    // ---------------------------------------------------------------- 飞书

    /** 凭证齐 + 这所学校绑了表。false 时头部那行显示「未连接」。 */
    val feishuReady: Boolean = false,
    /** 还没写进飞书的（周, 班）条数。 */
    val feishuPending: Int = 0,
    /** 上次同步成功的时间戳，0 = 从没成功过。 */
    val feishuLastSyncAt: Long = 0L,
    val feishuBusy: Boolean = false,
    /** 正在做什么，例如「正在补 3 列…」。同步是串行的，这一步要让人看见。 */
    val feishuStage: String? = null,
    /** 最近一次失败的原因。**和 [message] 分开**：这个是持续显示在设置页里的，不是一闪而过的 Snackbar。 */
    val feishuError: String? = null,
    /** 「测试连接」的结果，同样持续显示。 */
    val feishuReport: String? = null,
    /** 设置页回显用的 App ID（不是 secret）。 */
    val feishuAppId: String = "",
    /** 打码后的 secret，只用于告诉用户「已经存了」，原文永不回显。 */
    val feishuSecretMask: String = "",
    /** 已绑定的表格链接原文。 */
    val feishuLink: String = ""
) {
    val totalCount: Int get() = classes.size
    val doneCount: Int get() = classes.count { manifest.rooms[it.id]?.done == true }

    /** 楼栋 / 路线预设快捷视图（老调用方沿用；数据都在 [presets] 里）。 */
    val buildingPresets: List<String> get() = presets.buildings

    /** SSID 前缀预设快捷视图。 */
    val ssidPrefixes: List<String> get() = presets.ssidPrefixes

    /**
     * 正在看的是不是本周。
     *
     * 只有本周可写 —— 历史周是投影出来的只读快照。这是产品决定，不是技术限制：
     * 补录的测速数据不是当时的真实测量，留在报告里等于假证据。
     */
    val isCurrentWeek: Boolean get() = week.isNotEmpty() && week == todayWeek

    /** 年级顺序，用于分组展示。 */
    val grades: List<String> get() = classes.map { it.grade }.distinct()

    fun recordOf(room: RoomInfo): RoomRecord? = manifest.rooms[room.id]

    /**
     * 自动推导的 SSID（1.36.0，见 [SsidAuto]）：楼栋绑定前缀 + 楼层数字 + 楼层内序号。
     *
     * 只在 [ssidMap] 没有手动值时生效；按班级清单顺序 + 分组 + 预设**实时**算 ——
     * 改分组 / 改楼栋绑定前缀 / 调班级顺序都自动跟随。`lazy`：copy 出新状态才重算。
     */
    val autoSsidMap: Map<String, String> by lazy { SsidAuto.derive(classes, groupMap, presets) }

    /** 生效 SSID 全表：自动值打底、手动值覆盖（导出 / 备份 / 周小结 / 飞书都用它）。 */
    val effectiveSsidMap: Map<String, String> by lazy { autoSsidMap + ssidMap }

    /** 这个班应该连的 WiFi：手动值优先，没手动填过用自动推导值；都没有为 null。 */
    fun ssidOf(room: RoomInfo): String? =
        SsidAuto.effective(ssidMap[room.id], autoSsidMap[room.id])

    /** 这个班所在的楼层 / 路线分组；没设过为 null。 */
    fun groupOf(room: RoomInfo): String? = RoomGroups.normalize(groupMap[room.id])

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
class InspectionViewModel(
    application: Application,
    /**
     * 这一份 ViewModel 服务的学校。**构造时固定，之后不再变**。
     *
     * 为什么不做成"切学校时改一下字段"：这个类里所有东西（班级清单、某天的 manifest、
     * 教学周、WiFi 连接）都绑定在一所学校上，改字段就得记住把十几个 StateFlow
     * 全部重置 —— 漏一个就是"切到新学校，还显示着上一所的周次"。
     * 让 UI 用 `key(school.id) { ... }` 直接重建整个 ViewModel 更省心，
     * 代价只是切学校时重新读一次磁盘（几百毫秒，切学校本来就不是高频操作）。
     */
    val school: SchoolEntry
) : AndroidViewModel(application) {

    private val schoolStore = SchoolStore(application)
    private val inspectionDir = schoolStore.inspectionDirOf(school.id)
    private val store = InspectionStore(application, inspectionDir)
    private val migrator = PeriodMigrator(inspectionDir, store)
    private val classRepository = ClassRepository(schoolStore.classesFileOf(school.id))
    private val roomMeta = RoomMetaStore(inspectionDir)
    private val presetStore = SchoolPresetStore(schoolStore.dirOf(school.id))
    private val termCalendar = TermCalendar(inspectionDir)
    private val wifiConnector = WifiConnector(application)
    private val connectivity: ConnectivityManager? =
        runCatching { application.getSystemService(ConnectivityManager::class.java) }.getOrNull()

    // ---------------------------------------------------------------- 飞书

    /**
     * 凭证走**独立**的 SharedPreferences 文件（`feishu_prefs`），不和
     * `wifi_inspect_prefs` 混：那个文件里的东西是"测试 App 选择"，清缓存时整份清，
     * 把 App Secret 一起清掉还好，把用户辛苦申请的协作者权限配置清掉就烦了。
     */
    private val feishuPrefs = FeishuConfig(
        SharedPrefsStore(
            application.getSharedPreferences(FeishuConfig.PREFS_NAME, Context.MODE_PRIVATE)
        )
    )
    private val feishuQueue = FeishuQueue(FeishuQueue.fileOf(inspectionDir))
    private val feishuRows = FeishuRowIndex(FeishuRowIndex.fileOf(inspectionDir))
    private val feishuClient = FeishuClient(application)
    private val feishuSync = FeishuSync(
        schoolId = school.id,
        config = feishuPrefs,
        client = feishuClient,
        queue = feishuQueue,
        index = feishuRows,
        source = { weekNo -> feishuInputOf(weekNo) }
    )

    /**
     * 和「测试 App」共用一个 SharedPreferences 文件（`wifi_inspect_prefs`）。
     * 目前有「选班自动连 WiFi」「进班自动测速并归档」两个开关。
     */
    private val mainPrefs = application.getSharedPreferences("wifi_inspect_prefs", Context.MODE_PRIVATE)

    /**
     * 已经为哪个班触发过自动连。
     *
     * `onRoomOpened` 在 Activity 旋转屏幕、Compose 重建时会再被调一次（同一个班），
     * 靠它去重 —— 不然转一次屏就再弹一次系统确认框。离开详情（[onRoomClosed]）清掉。
     */
    private var lastOpenedRoomId: String? = null

    /**
     * 连接尝试的代数（1.19.0）。
     *
     * 点一次「连接本班 WiFi」/ 取消 / 放掉连接都会 +1；回调里先比对这个值，
     * 旧请求迟到的结果不会覆盖新一次尝试的状态（比如旧请求的 onUnavailable
     * 把新请求的 wifiConnecting 清掉，或者旧请求的「已连上」盖掉新提示）。
     */
    private var connectAttempt = 0

    /**
     * 这一次进班已经触发过自动测速 / 自动归档的班级 id。
     * `onRoomOpened` 和连接回调可能先后走到 [maybeAutoInspect]，靠它保证同一个班只动手一次。
     */
    private var autoInspectRoomId: String? = null

    // 校名一开始就有（来自注册表，不用读磁盘），直接带进初始状态 ——
    // 否则列表页顶部会先闪一下空白标题
    private val _state = MutableStateFlow(
        InspectionUiState(
            school = school.name,
            autoConnectWifi = mainPrefs.getBoolean(KEY_AUTO_WIFI, true),
            autoInspect = mainPrefs.getBoolean(KEY_AUTO_INSPECT, true)
        )
    )

    val state: StateFlow<InspectionUiState> = _state.asStateFlow()

    private val _liveSpeed = MutableStateFlow(0.0)
    val liveSpeed: StateFlow<Double> = _liveSpeed.asStateFlow()

    private var netJob: Job? = null

    /** 保证同一时刻只有一次飞书同步在跑。见 [flushFeishu] 的说明。 */
    private val flushGuard = FlushGuard()

    /**
     * 网络一恢复就补写队列。
     *
     * 这才是"断网也能干活"真正闭环的地方：教室 AP 不通、手机流量也没开的时候归档，
     * 队列里躺着一条；走出教学楼连上网，系统回调把这条推出去 —— 用户不需要
     * 记得"回办公室点一下同步"。
     *
     * 用 `registerDefaultNetworkCallback` 而不是监听 WiFi 状态：这里关心的不是
     * "连的是哪张网"，而是"能不能出去"。
     */
    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            val current = _state.value
            if (current.feishuReady && current.feishuPending > 0 && !current.feishuBusy) {
                flushFeishu(auto = true)
            }
        }
    }

    init {
        reload()
        runCatching { connectivity?.registerDefaultNetworkCallback(networkCallback) }
    }

    fun reload() {
        viewModelScope.launch {
            _state.update { it.copy(loading = true, loadError = null) }
            // 只取一次"现在"：分别调两次 now() 万一正好跨零点，
            // 会算出一个昨天一个今天，写入目标就错位了
            val now = LocalDate.now()
            val week = WeekUtil.currentWeekKey(now)
            val today = WeekUtil.currentDateKey(now)
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    // 一次性把老结构（weeks/）搬到新结构（periods/）。幂等，迁过就直接返回
                    migrator.migrateIfNeeded()
                    val classes = classRepository.load()
                    val gradeDefs = classRepository.gradeDefs()
                    // 读的是**本周聚合**，不是单天 —— 周一测的班周二打开还得在
                    val snapshot = PeriodAggregator.aggregate(store, week)
                    val wifi = WifiStateHelper.read(getApplication())
                    // 首次会顺手把老数据里散在各周 manifest 的 expectedSsid 搬过来
                    val meta = roomMeta.loadWithMigration(store)
                    val presets = presetStore.load()
                    val daysWithData = store.daysWithManifest()
                    val termAnchor = termCalendar.load()
                    Loaded(classes, gradeDefs, snapshot, wifi, meta, presets, daysWithData, termAnchor)
                }
            }
            result.onSuccess { (classes, gradeDefs, snapshot, wifi, meta, presets, daysWithData, termAnchor) ->
                val days = WeekUtil.daysOfWeek(week)
                _state.update {
                    it.copy(
                        loading = false,
                        week = week,
                        todayWeek = WeekUtil.weekKeyOf(now),
                        today = today,
                        dateKey = today,
                        weekStart = days.firstOrNull()?.takeLast(5).orEmpty(),
                        weekEnd = days.lastOrNull()?.takeLast(5).orEmpty(),
                        daysWithData = daysWithData,
                        termAnchor = termAnchor,
                        termWeekNo = termWeekNoOf(week, termAnchor),
                        classes = classes,
                        gradeDefs = gradeDefs,
                        school = school.name,
                        manifest = snapshot.manifest,
                        dayOfRoom = snapshot.dayOfRoom,
                        wifi = mergeWifi(wifi),
                        ssidMap = meta.ssids,
                        groupMap = meta.groups,
                        presets = presets,
                        linkedSsid = wifiConnector.connectedSsid()
                    )
                }
                // 飞书的"待同步 / 上次同步"也在头部显示，和主数据一起刷
                refreshFeishuState()
            }.onFailure { error ->
                _state.update {
                    it.copy(loading = false, loadError = error.message ?: "读取班级清单失败")
                }
            }
        }
    }

    // ---------------------------------------------------------------- 周期切换

    /**
     * 切到某一周查看。传本周等于回到可写状态，传历史周就是只读。
     *
     * 这里不碰 [today] —— 写入目标永远是今天，跟"在看哪一周"无关。
     * 历史周根本不让写（[requireWritable]），所以也不会出现"看到上周、写到上周"。
     */
    fun selectWeek(week: String) {
        val current = _state.value
        if (week == current.week) return
        viewModelScope.launch {
            _state.update { it.copy(loading = true) }
            val snapshot = withContext(Dispatchers.IO) {
                runCatching { PeriodAggregator.aggregate(store, week) }.getOrNull()
            }
            val days = WeekUtil.daysOfWeek(week)
            _state.update {
                if (snapshot == null) {
                    it.copy(loading = false, message = "读取 $week 失败")
                } else {
                    it.copy(
                        loading = false,
                        week = week,
                        weekStart = days.firstOrNull()?.takeLast(5).orEmpty(),
                        weekEnd = days.lastOrNull()?.takeLast(5).orEmpty(),
                        termWeekNo = termWeekNoOf(week, it.termAnchor),
                        manifest = snapshot.manifest,
                        dayOfRoom = snapshot.dayOfRoom
                    )
                }
            }
        }
    }

    /** 从历史周回到本周。 */
    fun backToCurrentWeek() {
        selectWeek(_state.value.todayWeek)
    }

    // ---------------------------------------------------------------- 教学周

    /**
     * 某一周是第几教学周。
     *
     * 传 weekKey 而不是"今天"：翻到历史周时，那一行显示的必须是**那一周**的周号，
     * 不是本周的。日历上每行的周号、主页胶囊上的周号，走的都是这一个函数。
     */
    private fun termWeekNoOf(weekKey: String, anchor: TermAnchor?): Int? {
        if (anchor == null) return null
        val monday = WeekUtil.startOfWeek(weekKey) ?: return null
        return TermWeek.weekNoOf(anchor, monday)
    }

    /** 按「开学日期」设置：那天所在的周一算第 1 周。 */
    fun setTermStart(date: LocalDate) {
        applyAnchor(TermWeek.anchorFromTermStart(date), "已按开学日期 ${date} 设置教学周")
    }

    /** 按「本周是第几周」校正：今天所在的周一算第 [week] 周。 */
    fun setTermCurrentWeek(week: Int) {
        applyAnchor(
            TermWeek.anchorFromCurrentWeek(week, LocalDate.now()),
            "已校正：本周是第 $week 周"
        )
    }

    fun clearTerm() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { runCatching { termCalendar.clear() } }
            _state.update {
                it.copy(termAnchor = null, termWeekNo = null, message = "已清除教学周设置")
            }
        }
    }

    private fun applyAnchor(anchor: TermAnchor, message: String) {
        viewModelScope.launch {
            val saved = withContext(Dispatchers.IO) {
                runCatching { termCalendar.save(anchor) }.isSuccess
            }
            if (!saved) {
                _state.update { it.copy(message = "教学周设置保存失败") }
                return@launch
            }
            _state.update {
                it.copy(
                    termAnchor = anchor,
                    termWeekNo = termWeekNoOf(it.week, anchor),
                    message = message
                )
            }
        }
    }

    /**
     * 写操作闸口。
     *
     * UI 上历史周已经把按钮藏了，这里是第二道 —— 深链、旋转屏幕时状态恢复、
     * 手势误触都可能绕过 UI。更重要的是**语义正确**：补录的测速结果不是当时的
     * 真实测量，写进历史报告等于假证据，这不是"技术上做不到"而是"不应该做"。
     */
    private fun requireWritable(): Boolean {
        if (_state.value.isCurrentWeek) return true
        _state.update { it.copy(message = "历史周是只读的，回到本周才能操作") }
        return false
    }

    /**
     * 写某个班的「今天」，然后把本周重新聚合一遍。
     *
     * 为什么写完还要聚合：`store.updateRoom` 返回的是**那一天**的清单，
     * 直接塞进 state 会让列表页从「本周 43/48」变成「今天 12/48」——
     * 看起来像数据丢了。聚合一次（7 个小 JSON）比这个误解便宜得多。
     */
    private suspend fun writeThenAggregate(week: String, block: () -> Unit): PeriodSnapshot =
        withContext(Dispatchers.IO) {
            // 不在这里 catch：让异常带着原始 message 抛到调用方，
            // 否则「归档失败」只剩三个字，看不出是磁盘满、图片为空还是权限问题
            block()
            // 聚合**用户此刻正在看的那一周**，不是入口参数 [week]。
            // 归档/测速要跑几秒，这几秒里他完全可能翻到历史周去了 ——
            // 那时把本周的数据画在历史周的标题下面，是比"数据丢了"更难发现的错
            PeriodAggregator.aggregate(store, _state.value.week.ifEmpty { week })
        }

    // ---------------------------------------------------------------- 班级管理

    /**
     * 加一个班。[label] 可以直接填班号编码（`2517`）、只填序号（`17`，会按这个年级
     * 当前的入学年补成编码），或者填「实验班」这种非编码名字 —— 翻译规则在
     * [ClassRepository.addClass] 里，判重也是它做（同年级同班号才算重）。
     */
    fun addClass(grade: String, label: String) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { classRepository.addClass(grade, label) }
            }
            result.onSuccess { added ->
                _state.update {
                    it.copy(classes = added.classes, message = "已添加 ${added.room.fullName}")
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

    // ---------------------------------------------------------------- 年级管理

    /**
     * 给年级改名。只改显示名：班级 id、已归档的截图、历史周记录、飞书里的
     * 历史格子都不动；编码班号的年级改完名照样按入学年自动升。
     */
    fun renameGrade(oldName: String, newName: String) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val classes = classRepository.renameGrade(oldName, newName)
                    Triple(true, classes, classRepository.gradeDefs())
                }
            }
            result.onSuccess { (_, classes, defs) ->
                val now = GradeRules.normalizeGradeName(newName)
                _state.update {
                    it.copy(
                        classes = classes,
                        gradeDefs = defs,
                        message = if (now == oldName) "年级名没变" else "「$oldName」已改名为「$now」"
                    )
                }
            }.onFailure { error ->
                _state.update { it.copy(message = error.message ?: "改名失败") }
            }
        }
    }

    /**
     * 在最后新增一个年级。和建校模板铺的年级一样按入学年自动升年级，
     * 里面的班用编码班号（排在最后就对应多出来的那一年）。
     */
    fun addGrade(name: String) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val classes = classRepository.addGrade(name)
                    classes to classRepository.gradeDefs()
                }
            }
            result.onSuccess { (classes, defs) ->
                val now = GradeRules.normalizeGradeName(name)
                _state.update {
                    it.copy(
                        classes = classes,
                        gradeDefs = defs,
                        message = "已新增年级「$now」，点它右边的「＋ 添加」加班"
                    )
                }
            }.onFailure { error ->
                _state.update { it.copy(message = error.message ?: "新增失败") }
            }
        }
    }

    /**
     * 删除任意一个年级（1.22.0 起独立于班数；1.24.0 起不再限制只能删最后一个）：
     * 里面的班不会被删，而是进入「未分组」；删中间 / 前面的年级时，后面年级里靠编码
     * 推演的班固定在当前年级。规则与错误信息在 [ClassRepository.removeGrade] /
     * [GradeRules.gradeRemovalError] 里。
     */
    fun removeGrade(name: String) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val beforeDefs = classRepository.gradeDefs()
                    val moved = classRepository.load().count { it.grade == name }
                    val classes = classRepository.removeGrade(name)
                    val wasLast = beforeDefs.lastOrNull() == name
                    Triple(classes, classRepository.gradeDefs(), moved to wasLast)
                }
            }
            result.onSuccess { (classes, defs, extra) ->
                val (moved, wasLast) = extra
                val tail = buildString {
                    if (moved > 0) append("，$moved 个班进入「未分组」")
                    if (!wasLast) append("，排在后面的年级已固定为当前年级")
                }
                _state.update {
                    it.copy(
                        classes = classes,
                        gradeDefs = defs,
                        message = "已删除年级「$name」$tail"
                    )
                }
            }.onFailure { error ->
                _state.update { it.copy(message = error.message ?: "删除失败") }
            }
        }
    }

    /**
     * 按用户在「批量填入楼层分组」里拖出来的顺序重排楼栋预设（1.24.0），
     * 落盘到 `school-meta.json`，楼层 / 前缀绑定不受影响。
     */
    fun reorderBuildings(ordered: List<String>) {
        viewModelScope.launch {
            val saved = withContext(Dispatchers.IO) {
                runCatching {
                    val current = presetStore.load()
                    val next = SchoolPresetRules.reorderBuildings(current, ordered)
                    presetStore.save(next)
                }.getOrNull()
            }
            if (saved == null) {
                _state.update { it.copy(message = "保存楼栋顺序失败") }
                return@launch
            }
            _state.update { it.copy(presets = saved, message = "已调整楼栋顺序") }
        }
    }

    // ---------------------------------------------------------------- 巡检操作

    /**
     * 标记 / 取消「连不上 WiFi」。
     *
     * 为什么需要人工点这一下：手机连不上这个班的 AP 时，**测速根本开不了**，
     * 也就不会留下任何记录 —— 那一周它在数据里跟"还没测"长得一模一样。
     * 这个标记是唯一能把"没信号"和"没来得及测"分开的东西。
     *
     * 测速成功后会自动撤掉（能测出结论就说明连上了），所以只需要手工加。
     */
    fun toggleNoSignal(room: RoomInfo) {
        val current = _state.value
        if (current.week.isEmpty() || !current.isCurrentWeek) return
        viewModelScope.launch {
            var marking = false
            val result = runCatching {
                writeThenAggregate(current.week) {
                    store.updateRoom(current.today, room.id, room.grade) { rec ->
                        marking = rec.mark != RoomMarks.NO_SIGNAL
                        rec.copy(mark = if (marking) RoomMarks.NO_SIGNAL else null)
                    }
                }
            }
            result.onSuccess { snapshot ->
                _state.update {
                    it.copy(
                        manifest = snapshot.manifest,
                        dayOfRoom = snapshot.dayOfRoom,
                        message = if (marking) {
                            "${room.labelDisplay} 标记为无信号，本周不再提醒"
                        } else {
                            "已取消 ${room.labelDisplay} 的无信号标记"
                        }
                    )
                }
                enqueueFeishu(room.id)
            }.onFailure { error ->
                _state.update { it.copy(message = "标记失败：${error.message}") }
            }
        }
    }

    // ---------------------------------------------------------------- 班号格式互转 / 批量整理

    /**
     * 算一遍班号格式转换方案，摆出来给人看。不改任何东西；确认后走 [applyCodePlan]。
     *
     * [direction]（1.20.0）：[ClassMigration.Direction.TO_CODE] 手写 → 编码（`1班` → `2601`），
     * [ClassMigration.Direction.TO_LABEL] 编码 → 手写（`2601` → `1班`，年级钉在当前推出来的
     * 那个年级上，不会掉进「未分组」）。
     */
    fun previewCodes(direction: ClassMigration.Direction = ClassMigration.Direction.TO_CODE) {
        val toCode = direction != ClassMigration.Direction.TO_LABEL
        viewModelScope.launch {
            val plan = withContext(Dispatchers.IO) {
                runCatching {
                    val rooms = classRepository.entries()
                    val today = LocalDate.now()
                    val names = classRepository.gradeNames()
                    if (toCode) {
                        ClassMigration.plan(rooms, today, names)
                    } else {
                        ClassMigration.planBack(rooms, today, names)
                    }
                }
            }
            plan.onSuccess { p ->
                _state.update { state ->
                    state.copy(
                        codePlan = p,
                        message = when {
                            p.hasWork && toCode -> "${p.convertible} 个班可以转成班号编码"
                            p.hasWork -> "${p.convertible} 个班可以转回手写班名"
                            toCode -> "没有需要转成编码的班了"
                            else -> "没有需要转回手写班名的班了"
                        }
                    )
                }
            }.onFailure { error ->
                _state.update { it.copy(message = "生成预览失败：${error.message}") }
            }
        }
    }

    /** 应用预览里的格式转换。**只改显示名 / 人工年级，班级 id 一个都不动**（截图文件名指着它）。 */
    fun applyCodePlan() {
        val plan = _state.value.codePlan ?: return
        val message = when (plan.direction) {
            ClassMigration.Direction.TO_LABEL -> "${plan.convertible} 个班已转回手写班名，年级保持不变"
            else -> "${plan.convertible} 个班的班号已换成编码"
        }
        applyMigration(plan, message)
    }

    /**
     * 按算好的方案落盘（1.20.0）：班号格式互转、批量移入年级都走这里。
     *
     * 方案是纯函数算出来的（[ClassMigration]），[message] 是成功后 Snackbar 的文案。
     * 班级 id 不变，历史截图 / 记录 / 飞书格子不受影响。
     */
    fun applyMigration(plan: ClassMigration.Plan, message: String) {
        if (!plan.hasWork) {
            _state.update { it.copy(codePlan = null, message = "没有需要改的班") }
            return
        }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { classRepository.applyCodes(plan.changes, plan.grades) }
            }
            result.onSuccess { classes ->
                _state.update {
                    it.copy(
                        classes = classes,
                        codePlan = null,
                        message = message
                    )
                }
            }.onFailure { error ->
                _state.update { it.copy(message = "转换失败：${error.message}") }
            }
        }
    }

    fun dismissCodePlan() {
        _state.update { it.copy(codePlan = null) }
    }

    /** 进入班级详情时以磁盘为准校正一次截图列表。 */
    fun refreshRoom(room: RoomInfo) {
        val current = _state.value
        val week = current.week
        val today = current.today
        if (week.isEmpty()) return
        viewModelScope.launch {
            // 校正失败不该打断用户，静默保持现状即可（下次进来还会再试）
            val snapshot = runCatching {
                // 看历史周时只读：reconcileRoom 的写入目标是**今天**，
                // 跟正在看的这一周无关，纯粹是白写一次盘
                if (current.isCurrentWeek) {
                    writeThenAggregate(week) { store.reconcileRoom(today, room.id, room.grade) }
                } else {
                    withContext(Dispatchers.IO) { PeriodAggregator.aggregate(store, week) }
                }
            }.getOrNull() ?: return@launch
            _state.update {
                it.copy(manifest = snapshot.manifest, dayOfRoom = snapshot.dayOfRoom)
            }
        }
    }

    /**
     * 刷新「哪天有数据」的标记。
     *
     * 打开日历前调一次就够：归档完不重新统计，今天那一格就没有小圆点，
     * 看起来像"今天什么都没做"。做成一次 IO 读（目录 listFiles），
     * 比每次写操作都多查一遍便宜。
     */
    fun refreshDaysWithData() {
        viewModelScope.launch {
            val days = withContext(Dispatchers.IO) {
                runCatching { store.daysWithManifest() }.getOrDefault(emptySet())
            }
            _state.update { it.copy(daysWithData = days) }
        }
    }

    /**
     * 检查是否跨天/跨周。
     *
     * week / today 只在 [reload] 时算一次，App 挂着过夜就会出现
     * 「界面显示昨天、归档文件名是今天」；跨周还会把数据写进上一周的目录。
     * 1.7.0 起按天落盘，**跨天也必须重载** —— 否则写入目标是昨天，
     * 今天测的班会被塞进昨天的目录里。
     */
    fun checkDateRollover() {
        if (_state.value.loading || _state.value.netRunning) return
        // 拿"时钟现在处于哪个周/哪一天"和 state 里记着的比，
        // **不要拿 state.week 比** —— 那是我正在翻看的历史周，不是"今天在哪一周"。
        // 否则每按一次 home 键回来都会被踢回本周，历史周根本看不完
        val now = LocalDate.now()
        if (WeekUtil.weekKeyOf(now) != _state.value.todayWeek ||
            WeekUtil.currentDateKey(now) != _state.value.today
        ) {
            reload()
        }
    }

    // ---------------------------------------------------------------- 网络测试

    /**
     * 跑一次网络测试，完成后自动把结论写进巡检记录。
     *
     * 结论仍可手动改 —— 自动测的是"此刻这条链路"，而巡检员可能知道
     * 这个班本来就有已知问题，需要人工覆盖。
     */
    fun runNetTest(room: RoomInfo, autoArchive: Boolean = false) {
        if (_state.value.netRunning) return
        if (!requireWritable()) return
        val week = _state.value.week
        val today = _state.value.today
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
                // 1.36.0：按**生效** SSID 判断（手动值 ?: 自动推导值）—— 已经能自动推导的班
                // 不能再把实测值写成手动锁，否则改分组 / 改前缀就不跟随了。
                //
                // 以连接回调里的 SSID 为准 —— 那才是这次测速真正走的链路
                val observedSsid = wifiConnector.connectedSsid() ?: _state.value.wifi.ssid
                // 信号强度顺手记下来：测出"慢"的时候，-55dBm 和 -88dBm 是两种完全
                // 不同的病因（一个查负载、一个查覆盖），事后没有这个数值就只能重跑一趟
                val observedRssi = _state.value.wifi.rssi
                val (rememberedSsidMap, snapshot) = withContext(Dispatchers.IO) {
                    val map = if (observedSsid != null && _state.value.ssidOf(room) == null) {
                        runCatching { roomMeta.setExpectedSsid(room.id, observedSsid) }.getOrNull()
                    } else {
                        null
                    }
                    // 结论写到**今天**，读回来的是"他正在看的那一周"的聚合
                    // —— 测速跑了十几秒，中途切到历史周也不能串数据
                    val snap = runCatching {
                        store.updateRoom(today, room.id, room.grade) { rec ->
                            rec.copy(
                                // ssid 必须在这里落下：飞书格子里的「串网 · 实测X≠Y」
                                // 靠的就是它。漏写的话字段永远是 null，
                                // 串网在表里永远判不出来，而且不报任何错
                                net = r.toSnapshot().copy(rssi = observedRssi, ssid = observedSsid),
                                status = if (r.normal) RoomStatus.NORMAL.name else RoomStatus.ABNORMAL.name,
                                // 能测出结果就说明连得上 AP，「无信号」这个人工标记
                                // 必须自动撤掉 —— 留着会盖过刚测出来的真实结论
                                mark = null
                            )
                        }
                        PeriodAggregator.aggregate(store, _state.value.week.ifEmpty { week })
                    }.getOrNull()
                    map to snap
                }
                _liveSpeed.value = 0.0
                // 自动归档只在测完这一刻仍然开着、而且人还停在这个班时才发起：
                // 测速要十几秒，中途关开关或切走就不该再替用户覆盖/新增截图
                val wantArchive = autoArchive &&
                    _state.value.autoInspect &&
                    lastOpenedRoomId == room.id
                _state.update {
                    it.copy(
                        netRunning = false,
                        netStage = null,
                        manifest = snapshot?.manifest ?: it.manifest,
                        dayOfRoom = snapshot?.dayOfRoom ?: it.dayOfRoom,
                        ssidMap = rememberedSsidMap ?: it.ssidMap,
                        autoArchiveRoomId = if (wantArchive) room.id else it.autoArchiveRoomId,
                        message = if (r.normal) "网络正常" else "网络异常：${r.verdictNote ?: "未知原因"}"
                    )
                }
                enqueueFeishu(room.id)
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

    // ---------------------------------------------------------------- 班级级 WiFi / 分组设置（1.15.0）

    /**
     * 一次写入一批班级级设置（SSID / 楼层分组），供「WiFi 对应表」「按规律设 WiFi」调。
     *
     * 和历史周无关：这是班级配置，不是某一周的数据，所以不拦只读。
     * 校验在 [RoomMetaStore.update] 里还有一道（非法 SSID 抛错、整批不写）。
     */
    fun applyRoomMeta(patch: RoomMetaPatch, note: String? = null) {
        if (patch.isEmpty) return
        viewModelScope.launch {
            val meta = withContext(Dispatchers.IO) {
                runCatching {
                    roomMeta.update(
                        setSsids = patch.setSsids,
                        clearSsids = patch.clearSsids,
                        setGroups = patch.setGroups,
                        clearGroups = patch.clearGroups
                    )
                }.getOrNull()
            }
            if (meta == null) {
                _state.update { it.copy(message = "保存 WiFi / 分组设置失败") }
                return@launch
            }
            val touched = buildSet {
                addAll(patch.setSsids.keys)
                addAll(patch.clearSsids)
                addAll(patch.setGroups.keys)
                addAll(patch.clearGroups)
            }.size
            _state.update {
                it.copy(
                    ssidMap = meta.ssids,
                    groupMap = meta.groups,
                    message = note ?: "已保存：更新了 $touched 个班的 WiFi 设置"
                )
            }
        }
    }

    /**
     * 详情页「手动设置」：保存单个班的 SSID 和楼层 / 路线分组。
     *
     * 留空表示清除手动值 —— 1.36.0 起有自动推导值的班会**回到自动**（楼层 / 前缀推导），
     * 推导不出来的班才是真的没 SSID（进班不会自动连、也不会自动测速，只能手动点）。
     * 和「按当前重记」的区别：那个只能记**当前连着的**，这里可以填表上正确、但现场还没连到的值。
     */
    fun saveRoomMeta(room: RoomInfo, ssidRaw: String, groupRaw: String) {
        val ssid = SsidRules.normalize(ssidRaw)
        if (ssid.isNotEmpty()) {
            SsidRules.validate(ssid)?.let { reason ->
                _state.update { it.copy(message = reason) }
                return
            }
        }
        RoomGroups.validate(groupRaw)?.let { reason ->
            _state.update { it.copy(message = reason) }
            return
        }
        val group = RoomGroups.normalize(groupRaw)
        val current = _state.value
        val oldSsid = current.ssidMap[room.id].orEmpty()
        val oldGroup = current.groupOf(room).orEmpty()
        val patch = RoomMetaPatch(
            setSsids = if (ssid.isNotEmpty() && ssid != oldSsid) mapOf(room.id to ssid) else emptyMap(),
            clearSsids = if (ssid.isEmpty() && oldSsid.isNotEmpty()) setOf(room.id) else emptySet(),
            setGroups = if (group != null && group != oldGroup) mapOf(room.id to group) else emptyMap(),
            clearGroups = if (group == null && oldGroup.isNotEmpty()) setOf(room.id) else emptySet()
        )
        if (patch.isEmpty) {
            _state.update { it.copy(message = "${room.fullName} 的 WiFi 设置没有变化") }
            return
        }
        applyRoomMeta(patch, note = "已保存 ${room.fullName} 的 WiFi 设置")
    }

    /**
     * 重新读学校预设（1.16.0）。
     *
     * 预设是在学校列表「管理 → 预设」里改的，而那个页面不在 [SchoolApp] 里；
     * ViewModel 按学校缓存着，回到这所学校 / 从后台回来时调一次，免得继续拿旧预设。
     * 读盘只是几 KB 的小文件，失败就当空预设（预设只是输入辅助，不能拦路）。
     */
    fun reloadPresets() {
        viewModelScope.launch {
            val presets = withContext(Dispatchers.IO) {
                runCatching { presetStore.load() }.getOrDefault(SchoolPresets())
            }
            _state.update { it.copy(presets = presets) }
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

    // ---------------------------------------------------------------- 选班自动连 WiFi

    /** 开关持久化在 `wifi_inspect_prefs`，默认开。 */
    fun setAutoConnectWifi(enabled: Boolean) {
        mainPrefs.edit().putBoolean(KEY_AUTO_WIFI, enabled).apply()
        _state.update {
            it.copy(
                autoConnectWifi = enabled,
                message = if (enabled) {
                    "已开启：进班级时自动连本班 WiFi"
                } else {
                    "已关闭：进班级时不再自动连 WiFi，可在卡片里手动连"
                }
            )
        }
    }

    /** 进班自动测速并归档的开关持久化在 `wifi_inspect_prefs`，默认开。 */
    fun setAutoInspect(enabled: Boolean) {
        mainPrefs.edit().putBoolean(KEY_AUTO_INSPECT, enabled).apply()
        _state.update {
            it.copy(
                autoInspect = enabled,
                // 关掉时把还没截的自动归档请求一起撤回，别关完了又弹一次归档
                autoArchiveRoomId = if (enabled) it.autoArchiveRoomId else null,
                message = if (enabled) {
                    "已开启：进班连上本班 WiFi 后自动测速并归档"
                } else {
                    "已关闭：进班后需手动点「开始测试」"
                }
            )
        }
    }

    /** 离开班级详情时调一次，下次再进同一个班要能重新自动连 / 自动测。 */
    fun onRoomClosed() {
        lastOpenedRoomId = null
        autoInspectRoomId = null
        if (_state.value.autoArchiveRoomId != null) {
            _state.update { it.copy(autoArchiveRoomId = null) }
        }
    }

    /**
     * 从列表（或详情页的切换弹层）选中一个班进入详情时调。
     *
     * 交互顺序是「先连上本班 WiFi，再自动测速并归档」：
     * 1. 该不该连由 [AutoWifiPolicy] 判：开关开着、系统支持、本周视图、记过 SSID、
     *    并且**当前连的不是它**才发起。进入页面时先重读一次系统 WiFi 状态再判 ——
     *    状态可能是几分钟前缓存的，用缓存的比会误判成"还没连"或"已经连了"。
     * 2. 不用连（已经连着本班 / 关掉自动连 / 没绑 SSID / 只读…）时，仍然看一眼
     *    [maybeAutoInspect]：已经连着本班网的话，自动测速照样该起。
     * 3. 需要连时，连上之后由 [connectRoomWifi] 的成功回调接着调 [maybeAutoInspect]。
     *
     * 缺权限（Android 13+ 的「附近的设备」）时不自动连也不自动测 —— 进班瞬间反复弹
     * 系统框/报错很烦，卡片上的「连接本班 WiFi」按钮会走权限申请流程。
     */
    fun onRoomOpened(room: RoomInfo) {
        if (lastOpenedRoomId == room.id) return
        lastOpenedRoomId = room.id
        autoInspectRoomId = null
        if (_state.value.autoArchiveRoomId != null) {
            _state.update { it.copy(autoArchiveRoomId = null) }
        }

        viewModelScope.launch {
            val wifi = withContext(Dispatchers.IO) {
                runCatching { WifiStateHelper.read(getApplication()) }.getOrDefault(WifiState())
            }
            _state.update {
                it.copy(wifi = mergeWifi(wifi), linkedSsid = wifiConnector.connectedSsid())
            }
            // 自愈（1.19.0）：UI 上的「正在连接」和连接器真实状态对不上（回调丢了 /
            // 超时没清）就先清掉 —— 否则进班后点「连接本班 WiFi」会被旧标志吞掉，
            // 表现为点击毫无反应
            val before = _state.value
            if (before.wifiConnecting && !wifiConnector.isConnecting()) {
                _state.update { it.copy(wifiConnecting = false, wifiConnectingSsid = null) }
            }
            val now = _state.value
            val expected = now.ssidOf(room)
            val linked = wifiConnector.connectedSsid()
            val decision = AutoWifiPolicy.decide(
                enabled = now.autoConnectWifi,
                supported = wifiConnector.isSupported,
                currentWeek = now.isCurrentWeek,
                connecting = now.wifiConnecting || wifiConnector.isConnecting(),
                expectedSsid = expected,
                currentSsid = now.wifi.ssid,
                appLinkedSsid = linked
            )
            when (decision) {
                AutoWifiPolicy.Decision.RELEASE -> {
                    // 1.19.0：这个班没绑 SSID（或没绑却还挂着 App 的连接 / 请求）——
                    // 断开 App 自己建的 specifier 连接，把 WiFi 选择权交回系统和用户，
                    // 不然用户在系统列表里点其他网络会被这条请求压住
                    releaseRoomWifi(
                        note = if (expected.isNullOrBlank()) {
                            "本班还没绑定 WiFi，已断开 App 之前的连接，请在系统列表手动连接"
                        } else {
                            null
                        }
                    )
                    maybeAutoInspect(room)
                }

                AutoWifiPolicy.Decision.CONNECT -> {
                    if (WifiStateHelper.hasNearbyWifiPermission(getApplication())) {
                        connectRoomWifi(room)
                    } else {
                        // 没权限连不了新网：但 App 若还攥着一条别的网络（连错/上次没放掉），
                        // 也要先放掉，用户才能去系统列表手动连新网络
                        if (linked != null && !linked.equals(expected?.trim(), ignoreCase = true)) {
                            releaseRoomWifi()
                        }
                        maybeAutoInspect(room)
                    }
                }

                else -> {
                    // 绑了别的网、但 App 自己还攥着一条不相符的连接（连错 / 上次没放掉）：
                    // 即使这次不自动连也要放掉，否则系统列表里点新网络会没反应
                    if (linked != null && !linked.equals(expected?.trim(), ignoreCase = true)) {
                        releaseRoomWifi()
                    }
                    maybeAutoInspect(room)
                }
            }
        }
    }

    /**
     * 看一眼这个班是否该自动测速 / 自动归档，并按 [AutoInspectPolicy] 的结论动手。
     *
     * 只在「人还停在这个班（[lastOpenedRoomId]）+ 连的是本班 WiFi + 开关开着 +
     * 本周」时才动；同一趟进班只动一次（[autoInspectRoomId] 去重）。
     * 归档那一步要 view 坐标，这里只挂请求（[InspectionUiState.autoArchiveRoomId]），
     * 由详情页的 [NetTestCard] 截完再回调清掉。
     */
    private fun maybeAutoInspect(room: RoomInfo) {
        if (lastOpenedRoomId != room.id) return
        if (autoInspectRoomId == room.id) return
        val current = _state.value
        val record = current.manifest.rooms[room.id]
        val connected = wifiConnector.connectedSsid() ?: current.wifi.ssid
        val decision = AutoInspectPolicy.decide(
            enabled = current.autoInspect,
            currentWeek = current.isCurrentWeek,
            busy = current.busy,
            running = current.netRunning,
            expectedSsid = current.ssidOf(room),
            connectedSsid = connected,
            hasNet = record?.net != null,
            hasShot = record?.shots?.isNotEmpty() == true
        )
        when (decision) {
            AutoInspectPolicy.Decision.TEST_AND_ARCHIVE -> {
                autoInspectRoomId = room.id
                runNetTest(room, autoArchive = true)
            }
            AutoInspectPolicy.Decision.TEST_ONLY -> {
                autoInspectRoomId = room.id
                runNetTest(room, autoArchive = false)
            }
            AutoInspectPolicy.Decision.ARCHIVE_ONLY -> {
                autoInspectRoomId = room.id
                _state.update { it.copy(autoArchiveRoomId = room.id) }
            }
            else -> Unit
        }
    }

    /** UI 截完（或截失败）后清掉自动归档请求，避免重复截。 */
    fun clearAutoArchive(roomId: String) {
        if (_state.value.autoArchiveRoomId == roomId) {
            _state.update { it.copy(autoArchiveRoomId = null) }
        }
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

        // 1.19.0：不再因为「上一次还在连」直接 return —— 那会让连接失败 / 回调丢失后
        // 整个按钮点了没反应。每次点击都取消旧的、重新发起；token 让旧回调的迟到结果失效
        connectAttempt++
        val attempt = connectAttempt
        wifiConnector.disconnect()
        _state.update { it.copy(wifiConnecting = true, wifiConnectingSsid = ssid) }

        wifiConnector.connect(ssid) { result ->
            if (attempt != connectAttempt) return@connect
            result.onSuccess {
                _state.update {
                    it.copy(
                        wifiConnecting = false,
                        wifiConnectingSsid = null,
                        message = "已连上「$ssid」"
                    )
                }
                // 连上了就接着看要不要自动测速（手动点「连接本班 WiFi」连上也走这里）
                maybeAutoInspect(room)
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

    /** 取消正在进行的连接（「正在连接…」旁给一个取消入口，别让人干等系统框）。 */
    fun cancelWifiConnect() {
        connectAttempt++
        wifiConnector.disconnect()
        _state.update {
            it.copy(
                wifiConnecting = false,
                wifiConnectingSsid = null,
                linkedSsid = null,
                message = "已取消连接"
            )
        }
        refreshWifi()
    }

    /**
     * 放掉本 App 建的 WiFi 连接（`WifiNetworkSpecifier`），把选网交回用户手动。
     *
     * 1.19.0：点「系统列表」去手动选网之前必须先走这里。只要 App 还挂着
     * specifier 请求 / 连接，系统 WiFi 列表里点别的网络可能被这条请求压住 ——
     * 现场表现就是「点了没反应」。
     */
    fun releaseWifiConnection() {
        releaseRoomWifi()
    }

    /**
     * 断掉 App 自己的连接并清 UI 上的连接态（不改系统里用户自己连的网络）。
     * [note] 非空时作为 Snackbar 提示；为空保留当前提示不动。
     */
    private fun releaseRoomWifi(note: String? = null) {
        connectAttempt++
        wifiConnector.disconnect()
        _state.update {
            it.copy(
                wifiConnecting = false,
                wifiConnectingSsid = null,
                linkedSsid = null,
                message = note ?: it.message
            )
        }
        refreshWifi()
    }

    // ---------------------------------------------------------------- 归档

    /** 从相册选一张第三方 App 的截图归档。每班只留一张，旧的会被替换。 */
    fun archiveFromPicker(room: RoomInfo, uri: Uri) {
        if (!requireWritable()) return
        val week = _state.value.week
        val today = _state.value.today
        if (week.isEmpty()) return
        viewModelScope.launch {
            _state.update { it.copy(busy = true) }
            // 文件名里的日期、落盘的目录，都用同一个 today —— 不能各自去调
            // currentDateKey()，跨零点时会一个算成昨天一个算成今天
            val result = runCatching {
                writeThenAggregate(week) {
                    val shot = store.importImage(today, room.id, today, uri)
                    store.replaceShot(today, room.id, room.grade, shot)
                }
            }
            result.onSuccess { snapshot ->
                _state.update {
                    it.copy(
                        busy = false,
                        manifest = snapshot.manifest,
                        dayOfRoom = snapshot.dayOfRoom,
                        message = "已归档截图，${room.fullName} 完成"
                    )
                }
                // 归档改了格子也改了统计数 → 记一笔待同步
                enqueueFeishu(room.id)
            }.onFailure { error ->
                _state.update { it.copy(busy = false, message = "归档失败：${error.message}") }
            }
        }
    }

    /** 把测速卡片渲染出的 Bitmap 直接归档，不经过相册。 */
    fun archiveNetBitmap(room: RoomInfo, bitmap: Bitmap) {
        if (!requireWritable()) return
        val week = _state.value.week
        val today = _state.value.today
        if (week.isEmpty()) return
        viewModelScope.launch {
            _state.update { it.copy(busy = true) }
            val result = runCatching {
                writeThenAggregate(week) {
                    val shot = store.saveBitmap(today, room.id, today, bitmap)
                    store.replaceShot(today, room.id, room.grade, shot)
                }
            }
            result.onSuccess { snapshot ->
                _state.update {
                    it.copy(
                        busy = false,
                        manifest = snapshot.manifest,
                        dayOfRoom = snapshot.dayOfRoom,
                        message = "已归档测速结果，${room.fullName} 完成"
                    )
                }
                enqueueFeishu(room.id)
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
        if (!requireWritable()) return
        val week = _state.value.week
        // 截图可能存在本周任何一天（周一测的、周三删的），得按聚合结果找它那天
        val day = _state.value.dayOfRoom[room.id] ?: _state.value.today
        if (week.isEmpty()) return
        viewModelScope.launch {
            _state.update { it.copy(busy = true) }
            val result = runCatching {
                writeThenAggregate(week) {
                    store.deleteShot(day, room.id, room.grade, shot.fileName)
                }
            }
            result.onSuccess { snapshot ->
                _state.update {
                    it.copy(
                        busy = false,
                        manifest = snapshot.manifest,
                        dayOfRoom = snapshot.dayOfRoom,
                        message = "已删除截图，${room.fullName} 回到未完成"
                    )
                }
                enqueueFeishu(room.id)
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
                        // 聚合结果 + 每个班来自哪天，导出靠它定位图片文件
                        PeriodSnapshot(week, snapshot.manifest, snapshot.dayOfRoom),
                        snapshot.classes,
                        // 文件名带上教学周号 —— 学校拿到 zip 第一眼要的是"第几周"，
                        // 不是"哪一天导的"；再带上校名，管多所学校时才分得清
                        snapshot.termWeekNo,
                        snapshot.school
                    )
                }
            }
            result.onSuccess { export ->
                val mb = export.sizeBytes / 1024.0 / 1024.0
                val size = String.format(Locale.US, "%.1f", mb)
                val text = if (export.replaced) {
                    "已覆盖本周的导出包 ${export.displayPath}（$size MB）"
                } else {
                    "已导出到 ${export.displayPath}（$size MB）"
                }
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

    // ---------------------------------------------------------------- 状态图

    /**
     * 生成这一周的状态图 → 存进相册 → 交给 UI 去拉起微信。
     *
     * **用 Compose 离屏渲染而不是截屏**：48 个格子在列表里是 Lazy 的，滚出屏幕的
     * 会被回收，`view.draw()` 只能拿到可见的那一块。细节见 [StatusPoster]。
     *
     * @param host **必须是 Activity 的 context**（`LocalContext.current` 那个），
     *   Application context 建不出 Dialog —— 而 composition 必须先挂到 window 上才能渲染。
     *   这里只当参数用一次，不缓存，不会泄漏 Activity。
     */
    fun postStatusImage(host: Context) {
        val snapshot = _state.value
        if (snapshot.week.isEmpty()) return
        viewModelScope.launch {
            _state.update { it.copy(busy = true) }
            val result = runCatching {
                // 渲染自己会切到主线程；落盘切到 IO。中间只传一个 Bitmap
                val bitmap = StatusPoster.render(host, snapshot)
                val name = StatusReport.fileName(
                    schoolName = snapshot.school,
                    termWeekNo = snapshot.termWeekNo,
                    dateKey = snapshot.today
                )
                try {
                    withContext(Dispatchers.IO) {
                        ImageExporter.savePng(getApplication(), bitmap, name)
                    }
                } finally {
                    // 1080×N 的图一张 6 MB 上下，不回收的话连点几次就把堆吃掉了
                    bitmap.recycle()
                }
            }
            result.onSuccess { saved ->
                val mb = saved.sizeBytes / 1024.0 / 1024.0
                val size = if (saved.sizeBytes > 0) {
                    "（" + String.format(Locale.US, "%.1f", mb) + " MB）"
                } else {
                    ""
                }
                _state.update {
                    it.copy(
                        busy = false,
                        message = "状态图已存到 ${saved.displayPath}$size",
                        postedImage = saved
                    )
                }
            }.onFailure { error ->
                // 固定中文提示语：异常原文可能是英文（ViewTreeLifecycleOwner not found /
                // open failed: EACCES …），用户看不懂。分类与文案见 StatusImageError
                _state.update {
                    it.copy(
                        busy = false,
                        message = "生成状态图失败：${StatusImageError.messageOf(error)}"
                    )
                }
            }
        }
    }

    /** UI 拉起微信之后清掉，避免每次重组重复弹。 */
    fun clearPostedImage() {
        _state.update { it.copy(postedImage = null) }
    }

    // ---------------------------------------------------------------- 飞书同步

    /**
     * 某个班的数据变了 → 记一笔「这一周要重写」。
     *
     * 为什么不在写成功的地方直接联网：现场经常没网，归档那一下不能因为
     * 上不了飞书就失败。先落盘（一条 JSON）、再异步 flush，断网时也只是
     * 队列里多一条，恢复网络后自动补上。
     */
    private fun enqueueFeishu(roomId: String) {
        // 教学周没设置就定位不到表里那一行。静默跳过 —— 这是"还没配置"，
        // 不是错误，不该弹提示打断正在巡检的人
        val weekNo = _state.value.termWeekNo ?: return
        // 把"当时那一周是哪几天"一起记下来。老师事后校正教学周（"这周其实是第 16 周"）时，
        // 队列里这条会因此**对不上号**，同步层据此丢弃它而不是往隔壁那行写
        val mondayKey = _state.value.termAnchor
            ?.let { TermWeek.mondayOf(it, weekNo) }
            ?.toString()
            .orEmpty()
        viewModelScope.launch {
            val items = withContext(Dispatchers.IO) {
                runCatching { feishuQueue.append(weekNo, roomId, mondayKey = mondayKey) }.getOrNull()
            } ?: return@launch
            _state.update { it.copy(feishuPending = items.size) }
            if (_state.value.feishuReady) flushFeishu(auto = true)
        }
    }

    /** 重新读一遍飞书的配置和队列状态（进页面、设置完、同步完都调）。 */
    fun refreshFeishuState() {
        viewModelScope.launch {
            val snapshot = withContext(Dispatchers.IO) {
                val credentials = feishuPrefs.credentials()
                FeishuSnapshot(
                    ready = feishuPrefs.readyFor(school.id),
                    pending = feishuQueue.pendingCount(),
                    lastSyncAt = feishuPrefs.lastSyncAt(),
                    appId = credentials?.appId.orEmpty(),
                    secretMask = credentials?.maskedSecret.orEmpty(),
                    link = feishuPrefs.bindingOf(school.id)?.linkText.orEmpty()
                )
            }
            _state.update {
                it.copy(
                    feishuReady = snapshot.ready,
                    feishuPending = snapshot.pending,
                    feishuLastSyncAt = snapshot.lastSyncAt,
                    feishuAppId = snapshot.appId,
                    feishuSecretMask = snapshot.secretMask,
                    feishuLink = snapshot.link
                )
            }
            // 上次在教室没网、留在队列里的那几条，一进页面就补写。
            // 不做这一步的话，「联网自动补」实际不成立 —— 只有再归档一次才会触发
            if (snapshot.ready && snapshot.pending > 0 && !_state.value.feishuBusy) {
                flushFeishu(auto = true)
            }
        }
    }

    /**
     * 保存凭证和表格链接，**顺手测一次连接**。
     *
     * 保存和测试合在一个动作里：分两步的话，用户填完看到「已保存」就走了，
     * 直到第一次归档才发现权限没配 —— 而那时候人在走廊上，改不了飞书设置。
     */
    fun saveFeishuSettings(appId: String, appSecret: String, link: String) {
        // Secret 留空表示"不修改"：存进去之后界面上只剩打码，没理由让人重打一遍
        val secret = appSecret.trim().ifEmpty { feishuPrefs.credentials()?.appSecret.orEmpty() }
        val invalid = FeishuConfig.validate(appId, secret)
        if (invalid != null) {
            _state.update { it.copy(feishuError = invalid) }
            return
        }
        val parsed = FeishuLink.parse(link)
        if (parsed is FeishuLinkResult.Invalid) {
            _state.update { it.copy(feishuError = parsed.reason) }
            return
        }
        viewModelScope.launch {
            _state.update {
                it.copy(feishuBusy = true, feishuStage = "正在保存…", feishuError = null, feishuReport = null)
            }
            val connection = withContext(Dispatchers.IO) {
                runCatching {
                    feishuPrefs.saveCredentials(FeishuCredentials(appId.trim(), secret))
                    // /base/ 链接直接就是目标；/wiki/ 链接（表建在知识库里）的节点 token
                    // 不是 app_token，得先联网换一次 —— 换不出来就别存绑定，
                    // 否则后面每次同步都撞同一个错
                    val target = when (parsed) {
                        is FeishuLinkResult.Ok -> parsed.target
                        is FeishuLinkResult.Wiki -> {
                            _state.update { it.copy(feishuStage = "正在解析知识库链接…") }
                            feishuSync.resolveWikiTarget(parsed.nodeToken, parsed.tableId)
                        }
                        else -> throw IllegalStateException("链接解析结果异常")
                    }
                    feishuPrefs.saveBinding(school.id, target, link.trim())
                    feishuSync.test { stage ->
                        _state.update { it.copy(feishuStage = stage) }
                    }
                }.getOrElse {
                    FeishuSync.Connection(false, it.message ?: "保存失败")
                }
            }
            _state.update {
                it.copy(
                    feishuBusy = false,
                    feishuStage = null,
                    feishuReady = feishuPrefs.readyFor(school.id),
                    feishuAppId = appId.trim(),
                    feishuSecretMask = FeishuLink.mask(secret),
                    feishuLink = link.trim(),
                    feishuReport = connection.message,
                    feishuError = if (connection.ok) null else connection.message
                )
            }
        }
    }

    /** 只测试、不改配置。用于「飞书里改完协作者，回来验一下」。 */
    fun testFeishu() {
        if (_state.value.feishuBusy) return
        viewModelScope.launch {
            _state.update { it.copy(feishuBusy = true, feishuStage = "正在测试…", feishuReport = null) }
            val connection = withContext(Dispatchers.IO) {
                runCatching {
                    feishuSync.test { stage -> _state.update { it.copy(feishuStage = stage) } }
                }.getOrElse { FeishuSync.Connection(false, it.message ?: "测试失败") }
            }
            _state.update {
                it.copy(
                    feishuBusy = false,
                    feishuStage = null,
                    feishuReport = connection.message,
                    feishuError = if (connection.ok) null else connection.message
                )
            }
        }
    }

    /**
     * 把队列里的脏周写进飞书。
     *
     * [auto] = 归档后自动触发：失败只记在头部那行小字里，不弹 Snackbar ——
     * 否则在走廊里边走边归档，每没网失败一次就弹一次，人就不看提示了。
     */
    fun flushFeishu(auto: Boolean = false) {
        // 三个触发源（归档后、网络恢复、进页面补写）可能同时到，`feishuBusy`
        // 的"检查"和"置位"之间有竞态，两边都读到 false 就会并发跑两次 flush。
        // 用一把锁把这一段做成原子的：拿不到就说明已经有人在同步了
        if (!flushGuard.tryAcquire()) return
        if (!_state.value.feishuReady) {
            flushGuard.release()
            if (!auto) {
                _state.update { it.copy(feishuError = "还没配置飞书：先把 App ID / Secret / 表格链接填上") }
            }
            return
        }
        viewModelScope.launch {
            // finally 放锁：ViewModel 被销毁时协程会被取消，
            // 只在正常路径放锁的话这把锁会一直占着，界面看起来像"永远在同步"
            try {
                _state.update { it.copy(feishuBusy = true, feishuStage = "正在同步…", feishuError = null) }
                val report = withContext(Dispatchers.IO) {
                    runCatching {
                        feishuSync.flush { stage ->
                            _state.update { it.copy(feishuStage = stage) }
                        }
                    }.getOrElse {
                        FeishuSync.Report(pending = feishuQueue.pendingCount(), error = it.message ?: "同步失败")
                    }
                }
                val latestSync = withContext(Dispatchers.IO) { feishuPrefs.lastSyncAt() }
                _state.update {
                    it.copy(
                        feishuBusy = false,
                        feishuStage = null,
                        feishuPending = report.pending,
                        feishuLastSyncAt = latestSync,
                        // 真失败优先；只有"跳过某几周"时也要在这一行说出原因，
                        // 否则界面上只会显示"已同步"，用户以为全写进去了
                        feishuError = report.error ?: dropNoteOf(report),
                        feishuReport = if (report.ok) syncSummary(report) else it.feishuReport,
                        message = if (!auto && (report.synced.isNotEmpty() || report.dropped.isNotEmpty())) {
                            syncSummary(report)
                        } else {
                            it.message
                        }
                    )
                }
            } finally {
                flushGuard.release()
            }
        }
    }

    private fun syncSummary(report: FeishuSync.Report): String {
        val drop = dropNoteOf(report)
        if (report.synced.isEmpty()) return drop ?: "飞书已是最新"
        val weeks = report.synced.sorted().joinToString("、") { "第${it}周" }
        val columns = if (report.createdColumns.isEmpty()) {
            ""
        } else {
            "，补了 ${report.createdColumns.size} 列"
        }
        return "已同步 $weeks$columns" + if (drop == null) "" else "；$drop"
    }

    /**
     * 「有几周因为教学周设置变过而被跳过」这一句。
     *
     * 单列出来是因为它**不是失败**：网络通、权限够、表也没坏，只是那几周的
     * 待同步项属于另一个学期的「第 N 周」。写成错误会让人去查网络，
     * 而真正的动作是「核对教学周，然后重新归档一次」。
     */
    private fun dropNoteOf(report: FeishuSync.Report): String? =
        if (report.dropped.isEmpty()) {
            null
        } else {
            "第 ${report.dropped.sorted().joinToString("、")} 周没写进飞书：教学周设置变过，" +
                "这几周的数据已不是现在的「第 N 周」，核对后重新归档即可补上"
        }

    /** 预建整学期的周行。已经存在的那几行不动格子。 */
    fun initFeishuWeeks() {
        if (_state.value.feishuBusy) return
        if (!_state.value.feishuReady) {
            _state.update { it.copy(feishuError = "还没配置飞书：先把 App ID / Secret / 表格链接填上") }
            return
        }
        if (_state.value.termAnchor == null) {
            _state.update { it.copy(feishuError = "先设置开学日期（第 1 周从哪天开始），否则算不出每一周是哪几天") }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(feishuBusy = true, feishuStage = "正在初始化周行…", feishuError = null) }
            val report = withContext(Dispatchers.IO) {
                runCatching {
                    feishuSync.initWeeks(FeishuSync.DEFAULT_WEEKS) { stage ->
                        _state.update { it.copy(feishuStage = stage) }
                    }
                }.getOrElse {
                    FeishuSync.Report(pending = feishuQueue.pendingCount(), error = it.message ?: "初始化失败")
                }
            }
            _state.update {
                it.copy(
                    feishuBusy = false,
                    feishuStage = null,
                    feishuError = report.error,
                    feishuReport = when {
                        report.error != null -> report.error
                        report.synced.isEmpty() -> "20 行都已经在了，没有新建"
                        else -> "已建 ${report.synced.size} 行（第 ${report.synced.min()} ~ ${report.synced.max()} 周）"
                    }
                )
            }
        }
    }

    /** 解绑这所学校的表。**不动凭证** —— 换表不该让用户重填一次 Secret。 */
    fun unbindFeishu() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                feishuPrefs.clearBinding(school.id)
                // 行号缓存属于旧表，留着会把第 15 周写到别的表的那一行上
                feishuRows.clear()
                feishuQueue.clear()
            }
            _state.update {
                it.copy(
                    feishuReady = false,
                    feishuPending = 0,
                    feishuLink = "",
                    feishuReport = null,
                    feishuError = null,
                    message = "已解绑飞书表格"
                )
            }
        }
    }

    fun clearFeishuNotice() {
        _state.update { it.copy(feishuError = null, feishuReport = null) }
    }

    /**
     * 给同步层算「第 N 周那一行」要用的输入。
     *
     * 这里回到磁盘重新聚合，而不是直接用界面上的 `manifest`：队列里的脏周
     * 可能是上周的（上周五归档，周一才联网），界面此刻显示的是本周。
     */
    private fun feishuInputOf(weekNo: Int): FeishuWeekInput? {
        val anchor = _state.value.termAnchor ?: return null
        val monday = TermWeek.mondayOf(anchor, weekNo) ?: return null
        val snapshot = runCatching {
            PeriodAggregator.aggregate(store, WeekUtil.weekKeyOf(monday))
        }.getOrNull() ?: return null
        return FeishuWeekInput(
            weekNo = weekNo,
            monday = monday,
            classes = _state.value.classes,
            records = snapshot.manifest.rooms,
            expectedSsids = _state.value.effectiveSsidMap
        )
    }

    fun clearMessage() {
        _state.update { it.copy(message = null) }
    }

    /**
     * 取截图文件，供 UI 预览。
     *
     * 1.7.0 起图散在各天目录里，得按聚合结果找到它那天 ——
     * 用 `today` 去拼会找不到周一归档的那张。
     */
    fun imageFile(room: RoomInfo, fileName: String): File {
        val state = _state.value
        val day = state.dayOfRoom[room.id] ?: state.today
        return store.imageFile(day, room.id, fileName)
    }

    /**
     * ViewModel 销毁时一定要断开 specifier 连接。
     *
     * 不解绑的话这条网络会一直挂在那儿占着 WiFi 射频，用户回到桌面发现
     * 手机连着一个自己不认识的学校 WiFi，还以为中了什么。
     */
    override fun onCleared() {
        wifiConnector.disconnect()
        // 不注销的话，切学校后旧 VM 还挂着回调，会在新 VM 之外又触发一次同步
        runCatching { connectivity?.unregisterNetworkCallback(networkCallback) }
        super.onCleared()
    }

    companion object {
        /** 开关在 `wifi_inspect_prefs` 里的键。 */
        private const val KEY_AUTO_WIFI = "auto_connect_wifi"
        private const val KEY_AUTO_INSPECT = "auto_inspect"

        /**
         * 带学校参数的工厂。给 `viewModel(factory = InspectionViewModel.factory(school))` 用。
         *
         * 外面必须套 `key(school.id) { ... }`——**工厂本身不会让 Compose 重建 ViewModel**，
         * ViewModelStore 认的是 key。不套的话切学校是"参数换了、对象没换"，
         * 界面还连着上一所学校的数据。
         */
        fun factory(school: SchoolEntry): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = requireNotNull(
                    this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY]
                ) { "缺少 Application，无法创建 InspectionViewModel" }
                InspectionViewModel(app, school)
            }
        }
    }
}

/**
 * 一次对班级级元数据（SSID / 楼层分组）的批量修改。
 *
 * 空映射 / 空集合 = 那一项不动；`set*` 是写入（SSID 为空串也等于清除），`clear*` 是显式清除。
 * 界面（对应表、按规律生成）自己把草稿和原值比出 diff 再交给 [InspectionViewModel.applyRoomMeta]。
 */
data class RoomMetaPatch(
    val setSsids: Map<String, String> = emptyMap(),
    val clearSsids: Set<String> = emptySet(),
    val setGroups: Map<String, String> = emptyMap(),
    val clearGroups: Set<String> = emptySet()
) {
    val isEmpty: Boolean
        get() = setSsids.isEmpty() && clearSsids.isEmpty() && setGroups.isEmpty() && clearGroups.isEmpty()
}

/** reload() 一次 IO 读回来的东西，省得拆成多次 withContext。 */
private data class Loaded(
    val classes: List<RoomInfo>,
    val gradeDefs: List<String>,
    val snapshot: PeriodSnapshot,
    val wifi: WifiState,
    val meta: RoomMetaStore.Meta,
    val presets: SchoolPresets,
    val daysWithData: Set<String>,
    val termAnchor: TermAnchor?
)

/**
 * 飞书的配置 + 队列状态，一次 IO 读回来。 */
private data class FeishuSnapshot(
    val ready: Boolean,
    val pending: Int,
    val lastSyncAt: Long,
    val appId: String,
    val secretMask: String,
    val link: String
)
