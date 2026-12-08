package com.fieldops.wifiinspect.data

import android.net.Network
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.util.Locale
import kotlin.coroutines.coroutineContext
import kotlin.math.roundToLong

/** 探测阶段，UI 用来显示"正在测什么"。 */
enum class ProbeStage(val label: String) {
    LATENCY("正在测网络延时…"),
    CONNECT("正在测公网连通…"),
    DOWNLOAD("正在测下载速度…"),
    DONE("测试完成")
}

/**
 * 一次网络测试的完整结果。
 *
 * 两个数值互相独立：任何一项失败都不影响另一项继续测。现场排障时
 * "哪一项断了"比"整体失败"有用得多，所以宁可某一格是 null 也不整体放弃。
 */
data class NetProbeResult(
    val latencyMs: Long? = null,
    val online: Boolean = false,
    val onlineNote: String? = null,
    val httpCode: Int? = null,
    val downMbps: Double? = null,
    val downBytes: Long = 0L,
    val totalMs: Long = 0L
) {
    /** 只有「连通 + 延时 + 下载」三项参与判定。 */
    val normal: Boolean
        get() = online &&
            latencyMs != null && latencyMs <= LATENCY_LIMIT_MS &&
            downMbps != null && downMbps >= DOWNLOAD_LIMIT_MBPS

    /** 异常时的一句话原因，正常时为 null。 */
    val verdictNote: String?
        get() = when {
            !online -> onlineNote ?: "连不上公网"
            latencyMs == null -> "延时测不出来"
            latencyMs > LATENCY_LIMIT_MS -> "延时过高 ${latencyMs}ms"
            downMbps == null -> "下载测不出来"
            downMbps < DOWNLOAD_LIMIT_MBPS -> "下载过慢 ${fmt(downMbps)}Mbps"
            else -> null
        }

    fun toSnapshot(): NetSnapshot = NetSnapshot(
        latencyMs = latencyMs,
        downMbps = downMbps,
        online = online,
        normal = normal,
        testedAt = System.currentTimeMillis()
    )

    companion object {
        /**
         * 延时门槛 400ms。
         *
         * 1.4.0 起延时是纯 TCP 握手 RTT（不含 HTTP 请求/响应），正常情况下
         * 到国内商用 CDN 是 5~60ms。定 400ms 是"明显不正常"的界线：低于它的
         * 抖动属于现场正常波动，超过它基本就是链路拥塞或者绕了远路。
         * 旧的 800ms 是按 HTTP 往返定的，换成 TCP 之后太松，等于不设门槛。
         */
        const val LATENCY_LIMIT_MS = 400L

        const val DOWNLOAD_LIMIT_MBPS = 0.5

        fun fmt(value: Double): String = String.format(Locale.US, "%.1f", value)
    }
}

/**
 * 网络探测。
 *
 * 全部走商业基础设施，不依赖任何高校公益节点 —— 那些站点随时可能停，
 * 而巡检工具最怕的是"节点悄悄挂了，我还拿着错误数据做判断"。
 *
 * 顺序是刻意的：先测延时，再测连通，最后测速。
 * 延时用裸 TCP 握手，不受 HTTP 层任何东西干扰，是这三项里最接近
 * "这条路通不通、有多远"的指标；一旦它异常，后面的数字都不必看。
 *
 * | 指标 | 通道 | 为什么选它 |
 * |---|---|---|
 * | 延时 | 直连 204 端点主机的 80 端口，裸 TCP 三次握手 | 不含 HTTP 开销，4 次取平均 |
 * | 连通 | 小米 / 华为 / vivo 的 204 端点 | 大厂连通性检测服务，永不停服 |
 * | 下载 | 腾讯云 / 阿里云镜像的 Range 请求 | 商用 CDN，按流量计费，不差这点 |
 */
object NetProbe {

    /**
     * 204 端点，国内优先。
     * 判据是「状态码 204 且 body 为空」—— 被认证页劫持时返回的是 200 + 一大段 HTML，
     * 光看"能不能连上"是分不出来的。
     *
     * 小米那条同时留了 https：有些企业网/校园网只放行 443、封掉 80，
     * 只有明文版本的话会误判成"连不上公网"，但实际下载（走 443）是好的。
     */
    private val CHECK_URLS = listOf(
        "http://connect.rom.miui.com/generate_204",
        "https://connect.rom.miui.com/generate_204",
        "http://connectivitycheck.platform.hicloud.com/generate_204",
        "http://wifi.vivo.com.cn/generate_204"
    )

    /**
     * 测延时的目标（主机 + 端口）。
     *
     * 同一台主机的 80 和 443 都试：封 80 的网络里，80 会超时 1.5 秒才换到 443，
     * 这点代价换来的是"只放行 443 也能测出延时"。正常网络第一个就成功，不会多花时间。
     */
    private val LATENCY_TARGETS = listOf(
        "connect.rom.miui.com" to 80,
        "connect.rom.miui.com" to 443,
        "connectivitycheck.platform.hicloud.com" to 80,
        "connectivitycheck.platform.hicloud.com" to 443,
        "wifi.vivo.com.cn" to 80
    )

    /** 下载源。实测腾讯云比阿里云快一个数量级，所以排前面。 */
    private val DOWNLOAD_URLS = listOf(
        "https://mirrors.cloud.tencent.com/ubuntu/ls-lR.gz",
        "https://mirrors.aliyun.com/ubuntu/ls-lR.gz"
    )

    private const val CONNECT_TIMEOUT = 5_000
    private const val READ_TIMEOUT = 10_000

    /**
     * 每个端点试几次。
     *
     * 1.4.x 是 3 次，那时延时还靠这条路径顺带测，需要多采样取最小值。
     * 现在延时由独立的 TCP 探测负责，这里只判断"通不通"，多试的代价却是：
     * 完全没网时每个端点都要等满 5 秒超时，4 个端点 × 3 次 = 60 秒，
     * 现场会以为 App 卡死。所以只试 1 次，失败立刻换下一个端点。
     */
    private const val PROBE_SAMPLES = 1

    /**
     * 延时探测的连接超时，比 [CONNECT_TIMEOUT] 短得多。
     *
     * 一次握手 1.5 秒还没完成，这条链路已经远超 400ms 的判定线了，继续等没有意义。
     * 卡住的话只浪费 1.5 秒就换下一个主机，三个主机最坏 4.5 秒 —— 用 5 秒超时
     * 乘以 4 次采样是 20 秒起，会把整个测试拖到一分钟，现场会以为 App 卡死。
     */
    private const val LATENCY_CONNECT_TIMEOUT = 1_500

    /** 延时采样次数。取平均而不是最小：最小会把偶发的排队掩盖掉。 */
    private const val LATENCY_SAMPLES = 4

    /** 下载上限 20 MB，同时受 [SPEED_TIME_LIMIT_MS] 约束，先到先停。 */
    private const val DOWNLOAD_BYTES = 20L * 1024 * 1024

    /** 单项测速最长 10 秒。网速只有几百 KB/s 时硬跑满 20MB 会让人以为卡死。 */
    private const val SPEED_TIME_LIMIT_MS = 10_000L

    private const val CHUNK = 64 * 1024

    /**
     * 判断"200 响应里是不是一个页面"时最多读这么多个字符。
     *
     * 认证页/广告页可能有几百 KB，读完它既不下结论也不影响判断，
     * 只是把整个测试拖慢几秒 —— 现场会以为 App 卡住。
     */
    private const val BODY_SNIFF_CHARS = 8 * 1024

    /**
     * 跑一次完整测试。
     *
     * @param network 指定要走的网络。用 `WifiNetworkSpecifier` 连上某个班的 WiFi 后，
     *   这个连接是**属于 App 的临时网络**，系统默认路由并不会切过去 —— 不显式绑定的话，
     *   探测量会走原来的默认网络（上一个班的 WiFi 或者移动数据），测出来的数字是错的。
     *   传 null 表示走系统默认。
     * @param onStage 阶段切换回调，在 IO 线程调用
     * @param onLiveSpeed 测速过程中的实时速度（Mbps），用于驱动仪表盘指针
     */
    suspend fun run(
        network: Network? = null,
        onStage: (ProbeStage) -> Unit = {},
        onLiveSpeed: (Double) -> Unit = {}
    ): NetProbeResult = withContext(Dispatchers.IO) {
        val started = System.currentTimeMillis()

        // 1. 延时：独立的 TCP 握手，不依赖任何 HTTP 端点
        onStage(ProbeStage.LATENCY)
        coroutineContext.ensureActive()
        val tcpLatency = measureLatency(network)

        // 2. 连通：204 端点，同时给出"是否被认证页拦截"的判断
        onStage(ProbeStage.CONNECT)
        coroutineContext.ensureActive()
        val probe = probeOnline(network)

        // 连都连不上就没必要再花 20 秒测下载了，直接给结论。
        // 延时这时可能已经测出来了，照样带上 —— "通不了但 RTT 是 8ms"
        // 说明卡在认证，跟"整条路不通"是两回事。
        if (!probe.ok) {
            onStage(ProbeStage.DONE)
            return@withContext NetProbeResult(
                latencyMs = tcpLatency.ms ?: probe.latencyMs,
                online = false,
                onlineNote = probe.note,
                httpCode = probe.code,
                totalMs = System.currentTimeMillis() - started
            )
        }

        // 3. 下载
        onStage(ProbeStage.DOWNLOAD)
        coroutineContext.ensureActive()
        val (down, downBytes) = measureDownload(network, onLiveSpeed)

        onStage(ProbeStage.DONE)
        NetProbeResult(
            latencyMs = tcpLatency.ms ?: probe.latencyMs,
            online = true,
            onlineNote = null,
            httpCode = probe.code,
            downMbps = down,
            downBytes = downBytes,
            totalMs = System.currentTimeMillis() - started
        )
    }

    // ---------------------------------------------------------------- 延时

    private data class LatencyProbe(val ms: Long?, val note: String?)

    /**
     * 纯 TCP 握手测延时，4 次取平均。
     *
     * 为什么不用 ICMP ping：Android 上要 root 才能发 ICMP 包，普通 App 发不出去。
     * TCP 握手同样是一次往返，测得的就是链路的 RTT，而且不经过 HTTP 解析、
     * 不产生请求体，比"请求一个 204 页面然后计时"干净得多。
     *
     * DNS 解析放在循环外只做一次：首次解析可能几十毫秒，混进样本里会把
     * 平均值拉高一截，而它跟链路质量无关。
     */
    private fun measureLatency(network: Network?): LatencyProbe {
        for ((host, port) in LATENCY_TARGETS) {
            // DNS 也要走绑定的网络：默认路由和这条临时连接可能不是同一个，
            // 用系统 DNS 解析在断网的 WiFi 上会直接失败
            val address = runCatching {
                if (network != null) network.getAllByName(host).firstOrNull()
                else InetAddress.getByName(host)
            }.getOrNull() ?: continue
            val samples = ArrayList<Long>(LATENCY_SAMPLES)
            for (i in 0 until LATENCY_SAMPLES) {
                // 一次失败就不再纠缠这个目标：多半是端口不通或者包被丢，
                // 再试三次只是把超时时间乘以三
                val ms = runCatching { tcpConnectOnce(network, address, port) }.getOrNull() ?: break
                samples += ms
            }
            // 4 次里至少成功一半才算数，偶尔丢一次不足以判定链路有问题
            if (samples.size >= LATENCY_SAMPLES / 2) {
                return LatencyProbe(samples.average().roundToLong(), null)
            }
        }
        return LatencyProbe(null, "TCP 连接全部失败")
    }

    /** 建一条 TCP 连接再立刻关掉，返回握手耗时（毫秒）。 */
    private fun tcpConnectOnce(network: Network?, address: InetAddress, port: Int): Long {
        val start = System.nanoTime()
        // network.socketFactory 造出来的 socket 会绑定到那个网络
        val socket = if (network != null) network.socketFactory.createSocket() else Socket()
        socket.use {
            it.connect(InetSocketAddress(address, port), LATENCY_CONNECT_TIMEOUT)
        }
        return (System.nanoTime() - start) / 1_000_000
    }

    // ---------------------------------------------------------------- 连通

    private data class OnlineProbe(
        val ok: Boolean,
        val code: Int?,
        val note: String?,
        val latencyMs: Long?
    )

    /**
     * 依次试各个 204 端点，第一个通的就用。
     *
     * 这里的 latencyMs 是 HTTP 往返，只在 TCP 延时测不出来时兜底用
     * （比如 80 端口被拦、只有 HTTPS 能出去）。
     */
    private fun probeOnline(network: Network?): OnlineProbe {
        var lastCode: Int? = null
        var lastNote: String? = null

        for (url in CHECK_URLS) {
            val samples = ArrayList<Long>(PROBE_SAMPLES)
            var anyOk = false

            repeat(PROBE_SAMPLES) {
                val r = runCatching { probeOnce(network, url) }.getOrNull() ?: return@repeat
                lastCode = r.code
                if (r.ok) {
                    anyOk = true
                    r.latencyMs?.let { samples += it }
                } else {
                    lastNote = r.note
                }
            }

            if (anyOk) {
                return OnlineProbe(true, lastCode, null, samples.minOrNull())
            }
        }
        return OnlineProbe(false, lastCode, lastNote ?: "所有探测端点都不可达", null)
    }

    private fun probeOnce(network: Network?, url: String): OnlineProbe {
        val start = System.nanoTime()
        val target = URL(url)
        val conn = ((network?.openConnection(target) ?: target.openConnection()) as HttpURLConnection).apply {
            connectTimeout = CONNECT_TIMEOUT
            readTimeout = READ_TIMEOUT
            requestMethod = "GET"
            // 不跟随重定向：被劫持到认证页时，我们要看到的是 302 本身而不是登录页
            instanceFollowRedirects = false
            useCaches = false
        }
        try {
            val code = conn.responseCode
            // 只读前 8KB 就够判断"这是不是一个页面"了。认证页有时会甩出几百 KB 的
            // 登录页/广告页，全读一遍要好几秒，而结论跟只读开头完全一致
            val body = if (code == 200) {
                runCatching {
                    val buf = CharArray(BODY_SNIFF_CHARS)
                    conn.inputStream.reader().use { reader ->
                        val n = reader.read(buf)
                        if (n > 0) String(buf, 0, n) else ""
                    }
                }.getOrDefault("")
            } else {
                ""
            }
            val elapsed = (System.nanoTime() - start) / 1_000_000

            return when {
                code == 204 -> OnlineProbe(true, code, null, elapsed)
                code == 200 && body.isBlank() -> OnlineProbe(true, code, null, elapsed)
                code in 300..399 -> OnlineProbe(false, code, "被重定向，可能需要网页认证", elapsed)
                code == 200 -> OnlineProbe(false, code, "返回了页面内容，疑似被认证页拦截", elapsed)
                else -> OnlineProbe(false, code, "端点返回 $code", elapsed)
            }
        } finally {
            conn.disconnect()
        }
    }

    // ---------------------------------------------------------------- 下载

    private fun measureDownload(network: Network?, onLive: (Double) -> Unit): Pair<Double?, Long> {
        for (url in DOWNLOAD_URLS) {
            val r = runCatching { downloadOnce(network, url, onLive) }.getOrNull()
            if (r != null) return r
        }
        return null to 0L
    }

    private fun downloadOnce(network: Network?, url: String, onLive: (Double) -> Unit): Pair<Double?, Long> {
        val target = URL(url)
        val conn = ((network?.openConnection(target) ?: target.openConnection()) as HttpURLConnection).apply {
            connectTimeout = CONNECT_TIMEOUT
            readTimeout = READ_TIMEOUT
            // 只取前 20MB，别真把几百 MB 的镜像文件拖下来
            setRequestProperty("Range", "bytes=0-${DOWNLOAD_BYTES - 1}")
            useCaches = false
        }
        try {
            val code = conn.responseCode
            if (code != 200 && code != 206) throw IOException("下载源返回 $code")

            val buffer = ByteArray(CHUNK)
            var total = 0L
            val start = System.nanoTime()

            conn.inputStream.use { input ->
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    total += n
                    val elapsed = (System.nanoTime() - start) / 1_000_000.0
                    // 前 200ms 的样本太小，算出来会虚高，跳过
                    if (elapsed > 200) onLive(mbps(total, elapsed))
                    if (elapsed >= SPEED_TIME_LIMIT_MS) break
                }
            }

            val elapsed = (System.nanoTime() - start) / 1_000_000.0
            if (total < 64 * 1024 || elapsed <= 0) throw IOException("下载数据太少，无法计算")
            return mbps(total, elapsed) to total
        } finally {
            conn.disconnect()
        }
    }

    // ---------------------------------------------------------------- 工具

    /** bytes 在 elapsedMs 毫秒内传完，换算成 Mbps。 */
    private fun mbps(bytes: Long, elapsedMs: Double): Double =
        if (elapsedMs <= 0) 0.0 else bytes * 8.0 / elapsedMs / 1000.0
}
