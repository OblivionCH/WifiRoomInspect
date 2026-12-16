package com.fieldops.wifiinspect.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiNetworkSpecifier
import android.os.Build
import android.os.Handler
import android.os.Looper
import java.io.IOException

/**
 * 连到指定 SSID 的 WiFi。
 *
 * 为什么不用 `WifiManager.addNetwork()` / `enableNetwork()`：Android 10（API 29）
 * 起这两个接口对普通 App 关闭了，调用会直接失败 —— 第三方 App **不能**替用户
 * "选中并连接一个已保存的网络"。
 *
 * 能用的只有 [WifiNetworkSpecifier]：向系统"申请"一条到指定 SSID 的连接。
 * 系统会弹一次确认框（"「班级巡检」想要连接到 XXX"），用户点「连接」才建立。
 * 代价是这个连接**属于 App**：App 退出、或者调 [disconnect]，它就断了，
 * 也不会存进系统的 WiFi 列表。
 *
 * 对巡检场景来说"退出即断"反而是好事：每个班 SSID 不同，本来就该走一个断一个，
 * 不会把系统 WiFi 列表塞进 48 条学校网络的记录。
 *
 * 关键一点：这条连接建立后，**系统默认路由不会自动切过去**。所有要走这条链路
 * 的流量必须显式绑定到返回的 [Network] 上（见 [NetProbe.run] 的 network 参数），
 * 否则测的其实是原来那个网络。
 *
 * 1.19.0 起额外保证一件事：**失败 / 掉线 / 被取消的请求一定释放干净**。
 * 只要 App 还挂着 `WifiNetworkSpecifier` 请求（回调没反注册），系统 WiFi 列表里
 * 用户点其他网络就可能被这条请求压住 —— 现场看到的是"点了没反应"。
 */
class WifiConnector(context: Context) {

    private val appContext = context.applicationContext
    private val cm: ConnectivityManager? =
        appContext.getSystemService(ConnectivityManager::class.java)
    private val main = Handler(Looper.getMainLooper())

    /** Android 10 以下没有 WifiNetworkSpecifier，只能走系统 WiFi 列表。 */
    val isSupported: Boolean
        get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && cm != null

    /** 当前由本 App 建立的连接所对应的网络；断了或没连时为 null。 */
    fun connectedNetwork(): Network? = activeNetwork

    /** 当前由本 App 建立的连接的 SSID。 */
    fun connectedSsid(): String? = activeSsid

    /**
     * 是否有一条 specifier 请求正挂着（已发起、还没落定成 onAvailable / onUnavailable）。
     * 给 ViewModel 自愈用：UI 的 `wifiConnecting` 和真实状态对不上时好清掉。
     */
    fun isConnecting(): Boolean = activeCallback != null && activeSsid == null

    /**
     * 申请连接到 [ssid]。
     *
     * [onResult] 在主线程回调。失败原因分三种，UI 上要分开提示：
     * - 系统版本不支持（Android 10 以下）
     * - 用户点了取消 / 目标不在范围内（onUnavailable）
     * - 缺定位权限（SecurityException）
     */
    fun connect(ssid: String, onResult: (Result<Network>) -> Unit) {
        val manager = cm
        if (!isSupported || manager == null) {
            onResult(Result.failure(IOException("系统版本过低，请用「系统 WiFi 列表」连接")))
            return
        }
        // 先把上一条断掉：单射频设备上同时存在两条 specifier 连接会互相踢
        disconnect()

        val spec = WifiNetworkSpecifier.Builder()
            .setSsid(ssid)
            .build() // 开放网络，不设密码；有密码才需要 setWpa2Passphrase
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .setNetworkSpecifier(spec)
            .build()

        val cb = object : ConnectivityManager.NetworkCallback() {
            // 一个连接只会落定一次，onAvailable 和 onUnavailable 不能都回
            private var settled = false

            override fun onAvailable(network: Network) {
                if (settled) return
                settled = true
                activeNetwork = network
                activeSsid = ssid
                main.post { onResult(Result.success(network)) }
            }

            override fun onUnavailable() {
                if (settled) return
                settled = true
                // 1.19.0：失败就释放请求、清掉 activeCallback。以前只回结果，请求/回调
                // 还挂在 ConnectivityManager 上，会压住用户手动选别的网络
                release(manager, this)
                main.post {
                    onResult(Result.failure(IOException("没连上「$ssid」，可能不在范围内或被取消")))
                }
            }

            override fun onLost(network: Network) {
                // 连上之后网络也会掉（出范围 / 用户手动切走）：只清掉当前连接标记，
                // 并把这条已经没用的 specifier 请求释放掉，别占着系统的 WiFi 选择
                if (activeNetwork == network) {
                    activeNetwork = null
                    activeSsid = null
                }
                release(manager, this)
            }
        }
        activeCallback = cb
        activeNetwork = null
        activeSsid = null

        try {
            // 30 秒：系统确认框可能停留一会儿，太短会在用户点确认前就放弃
            manager.requestNetwork(request, cb, CONNECT_TIMEOUT_MS)
        } catch (e: SecurityException) {
            release(manager, cb)
            // 13+ 是缺「附近的设备」，13 以下是缺定位 —— 提示要说对，否则用户
            // 去权限页找不到该开哪个
            val hint = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                "没有「附近的设备」权限，无法连接 WiFi"
            } else {
                "没有定位权限，无法连接 WiFi"
            }
            onResult(Result.failure(IOException(hint)))
        } catch (e: Exception) {
            release(manager, cb)
            onResult(Result.failure(IOException("连接失败：${e.message}")))
        }
    }

    /**
     * 断开并释放。离开页面、换班、或要把选网交回用户手动时调。
     *
     * 只反注册当前 [activeCallback] 那一条；已经在回调里被 [release] 掉、
     * 或超时被系统释放过的再解一次会抛 IllegalArgumentException，runCatching 吞掉。
     */
    fun disconnect() {
        val cb = activeCallback
        activeCallback = null
        activeNetwork = null
        activeSsid = null
        if (cb != null) {
            runCatching { cm?.unregisterNetworkCallback(cb) }
        }
    }

    /** 只有还是「当前这条请求」时才清状态 + 反注册，迟到的旧回调不会干扰新请求。 */
    private fun release(manager: ConnectivityManager, cb: ConnectivityManager.NetworkCallback) {
        if (activeCallback !== cb) return
        activeCallback = null
        activeNetwork = null
        activeSsid = null
        runCatching { manager.unregisterNetworkCallback(cb) }
    }

    private companion object {
        const val CONNECT_TIMEOUT_MS = 30_000

        /*
         * 「本 App 建立的那条连接」是**进程级**的事实，不属于某个 WifiConnector 对象。
         *
         * 为什么必须做成 static：1.9.0 起可以有多所学校，切学校时 ViewModel 按
         * `key = "school:sN"` 各自留在 Activity 的 ViewModelStore 里（不销毁），
         * 于是同一时刻可能存在好几个 WifiConnector 实例。如果连接状态挂在实例上，
         * 新学校的 connect() 只断得掉自己那条（null），上一所学校那条 specifier
         * 请求就留在系统里 —— 用户看到的现象是"切了学校，手机还连着上一所的网"。
         * 进程里同时只可能有一条这样的连接，那就让所有实例看同一份。
         */
        @Volatile
        private var activeCallback: ConnectivityManager.NetworkCallback? = null

        @Volatile
        private var activeNetwork: Network? = null

        @Volatile
        private var activeSsid: String? = null
    }
}
