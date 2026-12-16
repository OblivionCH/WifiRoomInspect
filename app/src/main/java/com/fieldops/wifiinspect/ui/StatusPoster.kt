package com.fieldops.wifiinspect.ui

import android.app.Dialog
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.ColorDrawable
import android.view.Choreographer
import android.view.View
import android.view.Window
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.fieldops.wifiinspect.data.RoomInfo
import com.fieldops.wifiinspect.data.RoomRecord
import com.fieldops.wifiinspect.data.StatusImageError
import com.fieldops.wifiinspect.data.StatusImageException
import com.fieldops.wifiinspect.data.StatusReport
import com.fieldops.wifiinspect.ui.theme.WifiInspectTheme
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/**
 * 班级列表的状态图：把「这一周每个班是绿是黄是白」画成一张**可以脱离 App 独立成立**的图，
 * 发到微信群给学校看进度。
 *
 * ## 为什么不截屏
 *
 * 48 个格子在小屏上要滚两三屏，而 Compose 的 `LazyVerticalGrid` 会把滚出屏幕的 item
 * **回收掉** —— 连像素都不存在，`view.draw()` 只能拿到当前可见的那一块，拼不出整页。
 * 所以这里不复用详情页那套 `captureRegion`（那个是"截屏幕上已经画好的一块"），
 * 而是**离屏渲染一整张**：
 *
 * 1. 用一个**铺得开、不用 Lazy** 的版式（[StatusPosterContent]），一次把 48 个格子全组合出来
 * 2. 把这份内容塞进 `ComposeView`，挂在一个**透明 Dialog** 上拿到窗口（composition 只在
 *    attach 到 window 之后才创建，未 attach 的 ComposeView measure 出来是 0×0）
 * 3. 手动 `measure(1080px 宽, 高度不限)` → `layout` → `draw(Canvas(bitmap))`
 *
 * 走 Compose 而不是手写 `android.graphics.Canvas`，是为了**配色和界面天然一致**：
 * 格子三态用的是同一个 [tileColors]，副标题用的是同一个 [TileLabeling]。
 * 手绘一千行排版的代价是"以后改了格子颜色，图还是旧的"——1.8.4 刚因为
 * 「两处各写一遍」出过这种问题。
 *
 * ## 两个必须记住的约束
 *
 * - **必须在主线程**（composition 和 measure 都要求）。调用方 `withContext` 都别包 IO。
 * - **必须传 Activity 的 Context**。Application 的 context 建不出 Dialog
 *   （`token null is not valid`）。
 */
internal object StatusPoster {

    /** 版式宽度（dp）。乘上 [DENSITY] 是 1080px —— 微信群会再压一次，再大只是文件更大。 */
    const val WIDTH_DP = 360

    /**
     * 固定 3 倍密度，把 360dp 映射成 1080px。
     *
     * 不跟手机走：同一份数据在 2 倍屏和 3 倍屏上生成的图应该**一模一样**，
     * 否则"我发的图比你的糊"会被当成 bug 报上来。
     */
    private const val DENSITY = 3f

    /** 等 composition 落定的最大帧数。正常 2 帧内就够，给到 30 帧是防慢机器。 */
    private const val MAX_WAIT_FRAMES = 30

    /**
     * 渲染成 Bitmap。**调用方负责 recycle**（存完就回收，一张 1080×N 的图约 6 MB）。
     *
     * @param host 必须是 Activity context
     */
    suspend fun render(host: Context, state: InspectionUiState): Bitmap =
        withContext(Dispatchers.Main) {
            val stamp = StatusReport.stamp(System.currentTimeMillis())
            val owner = findOwner(host)
                ?: throw StatusImageException("无法在界面上生成状态图，请回到 App 主界面后再点「状态图」")
            val view = ComposeView(host).apply {
                setViewCompositionStrategy(
                    ViewCompositionStrategy.DisposeOnDetachedFromWindowOrReleasedFromPool
                )
                attachViewTreeOwners(this, owner)
                setContent {
                    CompositionLocalProvider(LocalDensity provides Density(DENSITY, 1f)) {
                        // 强制浅色：这张图要进微信群、可能被转发或打印。
                        // 跟着系统走的话，开了深色模式的手机发出去是一张黑底图，
                        // 群里没人愿意看，打印出来更是满纸黑
                        WifiInspectTheme(darkTheme = false) {
                            StatusPosterContent(state = state, stampText = stamp)
                        }
                    }
                }
            }

            // Theme_Translucent_NoTitleBar：这个窗口纯粹是"让 composition 活起来"的，
            // 不需要标题栏、不需要背景、也不该带系统的浮窗装饰
            val dialog = try {
                Dialog(host, android.R.style.Theme_Translucent_NoTitleBar).apply {
                    requestWindowFeature(Window.FEATURE_NO_TITLE)
                    setContentView(view)
                    setCancelable(false)
                    window?.setBackgroundDrawable(ColorDrawable(android.graphics.Color.TRANSPARENT))
                }
            } catch (e: Exception) {
                throw StatusImageException("无法在界面上生成状态图，请回到 App 主界面后再点「状态图」")
            }
            try {
                dialog.show()
            } catch (e: Exception) {
                throw StatusImageException("无法在界面上生成状态图，请回到 App 主界面后再点「状态图」")
            }
            // 一次性把"不许看见、不许摸、不许抢焦点"设全：
            // - alpha = 0：这张图绝不能让人看见闪一下
            // - NOT_TOUCHABLE / NOT_FOCUSABLE：它在屏幕上占了几帧，不能让这几帧里的
            //   点击落到空处、也不能把输入法/焦点抢走
            dialog.window?.let { window ->
                val block = WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                window.setFlags(block, block)
                val attrs = window.attributes
                attrs.alpha = 0f
                attrs.dimAmount = 0f
                window.attributes = attrs
            }

            try {
                awaitLayout(view)

                val widthPx = (WIDTH_DP * DENSITY).toInt()
                // 宽度钉死，高度不限：整张图多高由内容决定，不做分页
                view.measure(
                    View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
                )
                val heightPx = view.measuredHeight
                if (heightPx <= 0) throw StatusImageException("状态图排版失败，请回到本周列表后再试一次")
                view.layout(0, 0, widthPx, heightPx)

                val bitmap = try {
                    Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
                } catch (e: OutOfMemoryError) {
                    throw StatusImageException(StatusImageError.OUT_OF_MEMORY)
                } catch (e: IllegalArgumentException) {
                    throw StatusImageException("状态图尺寸异常，请减少显示的班级后再试")
                }
                val canvas = Canvas(bitmap)
                // 先铺白底：PNG 带透明通道的话，微信里透明处会变黑
                canvas.drawColor(android.graphics.Color.WHITE)
                view.draw(canvas)
                bitmap
            } catch (e: StatusImageException) {
                throw e
            } catch (e: CancellationException) {
                throw e
            } catch (e: OutOfMemoryError) {
                throw StatusImageException(StatusImageError.OUT_OF_MEMORY)
            } catch (e: Exception) {
                // 原本这里会把异常原文（英文）一路拼进「生成状态图失败：…」
                throw StatusImageException("绘制状态图时出错，请再试一次")
            } finally {
                // 一定要收掉：这个 Dialog 在屏幕上是不可见的，漏了没人会发现，
                // 但会一直吃掉一份 composition 和 window
                runCatching { dialog.dismiss() }
            }
        }

    /**
     * 挂上 ViewTree 的三个 owner —— **这一步是必须的，不是可选装饰**。
     *
     * 裸 `android.app.Dialog` 的 window 不会像 Compose 自己的 `Dialog` 那样自动给
     * decor 挂 `ViewTreeLifecycleOwner`。没有它，`ComposeView.setContent` 在第一次
     * attach 时就抛 `IllegalStateException: ViewTreeLifecycleOwner not found from …`
     * —— 整张状态图从来出不来，用户只看到一串英文。三个 owner 全部取自传进来的
     * Activity（`host`），不新建生命周期，也不缓存，不会泄漏。
     */
    private fun attachViewTreeOwners(view: View, owner: Context) {
        val lifecycleOwner = owner as? LifecycleOwner
            ?: throw StatusImageException("无法在界面上生成状态图，请回到 App 主界面后再点「状态图」")
        view.setViewTreeLifecycleOwner(lifecycleOwner)
        (owner as? ViewModelStoreOwner)?.let { view.setViewTreeViewModelStoreOwner(it) }
        (owner as? SavedStateRegistryOwner)?.let { view.setViewTreeSavedStateRegistryOwner(it) }
    }

    /** 从 Context / ContextWrapper 链上找带生命周期的那个（Activity）。 */
    private fun findOwner(context: Context): Context? {
        var current: Context? = context
        var depth = 0
        while (current != null && depth < 10) {
            if (current is LifecycleOwner) return current
            current = (current as? ContextWrapper)?.baseContext
            depth++
        }
        return null
    }

    /**
     * 等 composition 建完并完成首次 layout。
     *
     * 判据是 `width > 0 && height > 0`：Dialog.show() 之后 ViewRootImpl 会在下一帧
     * traversal 里测量布局，而 Compose 子节点必须先组合完才有尺寸。
     *
     * **不要用 `withFrameNanos` 等帧**：它要从 CoroutineContext 里取 `MonotonicFrameClock`，
     * 而这里跑在 `viewModelScope`（`Dispatchers.Main`）上，根本拿不到 Compose 的帧时钟，
     * 会直接抛 `IllegalStateException: A MonotonicFrameClock is not available in this
     * CoroutineContext` —— 1.17.0 真机上就是它把状态图拦在「绘制状态图时出错」。
     * 这里改用 View 自己的 `Choreographer`，只依赖主线程 Looper，与协程调度器无关。
     */
    private suspend fun awaitLayout(view: View) {
        repeat(MAX_WAIT_FRAMES) {
            if (view.width > 0 && view.height > 0) {
                // 再多等一帧：让首次组合 / 绘制落定，避免量到尺寸却画出半截空内容
                awaitNextFrame()
                return
            }
            awaitNextFrame()
        }
    }

    /** 挂起一帧（主线程 Choreographer 回调），不依赖 CoroutineContext 里的帧时钟。 */
    private suspend fun awaitNextFrame() {
        suspendCancellableCoroutine<Unit> { cont ->
            Choreographer.getInstance().postFrameCallback {
                if (cont.isActive) cont.resume(Unit)
            }
        }
    }
}

/**
 * 状态图的版式。**这里不能用 Lazy**：`LazyVerticalGrid` 在"高度不限"的测量下会直接抛异常，
 * 而且它本来就会回收不可见的 item —— 离屏渲染的全部意义就是一次全画出来。
 *
 * 48 个格子全组合成普通 View，量级上完全没负担（列表页用 Lazy 是为了滚动流畅，
 * 这里只画一次）。
 */
@Composable
private fun StatusPosterContent(state: InspectionUiState, stampText: String) {
    val scheme = MaterialTheme.colorScheme
    val total = state.totalCount
    val done = state.doneCount
    val doneIds = state.manifest.rooms.entries.filter { it.value.done }.map { it.key }.toSet()
    val undone = StatusReport.undone(state.classes, doneIds)
    val allDone = total > 0 && undone.isEmpty()

    Column(
        Modifier
            .width(StatusPoster.WIDTH_DP.dp)
            .background(scheme.background)
            .padding(horizontal = 16.dp, vertical = 16.dp)
    ) {
        // ---- 头部：谁、哪一周、什么区间
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                text = state.school.ifBlank { "班级巡检" },
                fontSize = 19.sp,
                fontWeight = FontWeight.Bold,
                color = scheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false)
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = state.termWeekNo?.let { "第 $it 周" } ?: "未设教学周",
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = scheme.primary
            )
        }
        Spacer(Modifier.height(3.dp))
        Text(
            text = if (state.weekStart.isEmpty()) {
                state.dateKey
            } else {
                "${state.weekStart} ~ ${state.weekEnd}"
            },
            fontSize = 11.sp,
            color = scheme.onSurfaceVariant
        )

        Spacer(Modifier.height(10.dp))
        // 进度条比数字更快被读出来 —— 群里看这张图的人第一眼要的是"整不整齐"
        Box(
            Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(RoundedCornerShape(50))
                .background(scheme.surfaceVariant)
        ) {
            if (total > 0) {
                Box(
                    Modifier
                        .fillMaxWidth(done.toFloat() / total)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(50))
                        .background(scheme.primary)
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("已完成", fontSize = 10.sp, color = scheme.onSurfaceVariant)
            Spacer(Modifier.weight(1f))
            Text(
                text = "$done / $total",
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = scheme.onBackground
            )
        }

        Spacer(Modifier.height(14.dp))

        if (total == 0) {
            Text(
                text = "这所学校还没有班级",
                fontSize = 12.sp,
                color = scheme.onSurfaceVariant
            )
            Spacer(Modifier.height(12.dp))
        } else {
            state.grades.forEach { grade ->
                GradeSection(
                    grade = grade,
                    rooms = state.classesOf(grade),
                    doneIds = doneIds,
                    recordOf = state::recordOf,
                    ssidOf = state::ssidOf
                )
            }
        }

        HorizontalDivider(color = scheme.outlineVariant)
        Spacer(Modifier.height(10.dp))
        // 这张图真正要回答的问题是"还差哪几个"，不是"共几个"
        Text(
            text = StatusReport.undoneText(undone),
            fontSize = 11.sp,
            lineHeight = 17.sp,
            fontWeight = if (allDone) FontWeight.Medium else FontWeight.Normal,
            color = if (allDone) scheme.primary else scheme.onSurfaceVariant
        )
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "生成于 $stampText",
                fontSize = 9.sp,
                color = scheme.outline
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = "班级巡检",
                fontSize = 9.sp,
                color = scheme.outline
            )
        }
    }
}

@Composable
private fun GradeSection(
    grade: String,
    rooms: List<RoomInfo>,
    doneIds: Set<String>,
    recordOf: (RoomInfo) -> RoomRecord?,
    ssidOf: (RoomInfo) -> String?
) {
    val scheme = MaterialTheme.colorScheme
    val done = rooms.count { it.id in doneIds }

    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = grade,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            color = scheme.onBackground
        )
        Spacer(Modifier.weight(1f))
        Text(
            text = "$done/${rooms.size}",
            fontSize = 10.sp,
            color = if (done == rooms.size) scheme.primary else scheme.onSurfaceVariant
        )
    }
    Spacer(Modifier.height(6.dp))

    rooms.chunked(TILE_COLUMNS).forEach { row ->
        Row(horizontalArrangement = Arrangement.spacedBy(TILE_GAP)) {
            row.forEach { room ->
                PosterTile(
                    room = room,
                    record = recordOf(room),
                    expectedSsid = ssidOf(room),
                    modifier = Modifier.weight(1f)
                )
            }
            // 补齐最后一行的空位：不补的话 3 个格子会被拉成 4 个宽，
            // 同一列的格子对不齐，一眼看着像排版坏了
            repeat(TILE_COLUMNS - row.size) {
                Spacer(Modifier.weight(1f))
            }
        }
        Spacer(Modifier.height(TILE_GAP))
    }
    Spacer(Modifier.height(6.dp))
}

/**
 * 状态图里的一个格子。
 *
 * 和列表页的 `ClassTile` **故意长得一样但不完全一样**：
 * - 一样：底色/描边（[tileColors]）、副标题规则（[TileLabeling]）
 * - 不一样：这里**不标"和当前 WiFi 一致"的主色**。图是静态的、给群里的人看的，
 *   "生成这张图那台手机当时连着哪个网"对看的人没有意义，反而让一个格子的
 *   副标题莫名变绿。要看绑定值，副标题里已经写着 SSID 了
 */
@Composable
private fun PosterTile(
    room: RoomInfo,
    record: RoomRecord?,
    expectedSsid: String?,
    modifier: Modifier = Modifier
) {
    val done = TileLabeling.isDone(record)
    // 结论和屏幕上同一份判定。这里**不传当前 SSID**：图是静态的、给群里人看的，
    // 生成这张图那台手机当时连着哪个网，对看的人没有意义，反而会把每个格子
    // 都标成"串网"。要看绑定值，副标题里已经写着 SSID 了
    val verdict = TileLabeling.verdict(record, expectedSsid, currentSsid = null)
    val colors = tileColors(verdict)
    val subtitle = TileLabeling.subtitleOf(
        expectedSsid = expectedSsid,
        verdict = verdict,
        statusText = TileLabeling.statusTextOf(record, verdict)
    )
    Column(
        modifier = modifier
            .height(TILE_HEIGHT)
            .clip(RoundedCornerShape(8.dp))
            .background(colors.container)
            .border(1.dp, colors.border, RoundedCornerShape(8.dp))
            .padding(horizontal = 4.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = room.labelDisplay,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            color = colors.content,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            // SSID 长的时候截断 —— 图里塞不下完整 SSID，能看出"不是空的、大概是哪个"
            // 就够了；要核对拼写请回 App 里看
            text = subtitle,
            fontSize = 8.sp,
            // 两行之间要有层次：主标题实色，副标题降透明度
            color = colors.content.copy(alpha = 0.72f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/** 一行几个格子。和列表页一致（那里是 `GridCells.Fixed(4)`），不然两边对不上。 */
private const val TILE_COLUMNS = 4
private val TILE_GAP = 6.dp
private val TILE_HEIGHT = 44.dp
