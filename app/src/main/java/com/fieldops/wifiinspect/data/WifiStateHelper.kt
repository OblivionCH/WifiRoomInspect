package com.fieldops.wifiinspect.data

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat

/**
 * 当前 WiFi 连接状态。
 *
 * [ssid] 为 null 有四种情况，UI 上要分开提示，否则用户不知道该点哪里：
 * - [needsPermission] = true：没给定位权限
 * - [locationOff] = true：给了权限，但系统定位总开关关着（Android 要求两者同时满足）
 * - [connected] = false：压根没连 WiFi
 * - 以上都不是仍为 null：ROM 屏蔽了 SSID，只能显示占位
 */
data class WifiState(
    val connected: Boolean = false,
    val ssid: String? = null,
    val needsPermission: Boolean = false,
    val locationOff: Boolean = false,
    /**
     * 信号强度（dBm，负值，越接近 0 越强）。
     *
     * 1.10.0 加的：只用来**打标记**（低于 -80 提示"信号弱"），不参与"正常/不正常"
     * 的判定 —— 能测出合格的速度就说明这个信号够用，按 dBm 判红只会让一堆
     * 实际没问题的班标黄。读不到就是 null（没有定位权限时读不到）。
     */
    val rssi: Int? = null
)

/**
 * 读 WiFi 状态。
 *
 * 为什么读个 WiFi 名字还要定位权限：Android 从 8.1 起就把 SSID 当成位置信息了
 * （因为扫描到的 AP 列表可以用来定位），13 引入的 NEARBY_WIFI_DEVICES 也没能免掉这一条。
 * 而且**光有权限还不够**，系统的定位总开关必须同时打开，否则一样返回
 * `<unknown ssid>` —— 这是最容易踩的坑：权限给了、名字还是没有。
 */
object WifiStateHelper {

    fun read(context: Context): WifiState {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val network = cm?.activeNetwork
        val caps = network?.let { cm.getNetworkCapabilities(it) }
        val onWifi = caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true

        if (!onWifi) return WifiState(connected = false)

        val granted = hasLocationPermission(context)
        val locationOff = !isLocationEnabled(context)

        if (!granted) {
            return WifiState(
                connected = true,
                ssid = null,
                needsPermission = true,
                locationOff = locationOff
            )
        }

        val ssid = runCatching { readSsid(context, caps) }.getOrNull()
        return WifiState(
            connected = true,
            ssid = ssid,
            needsPermission = false,
            locationOff = locationOff,
            rssi = runCatching { readRssi(context, caps) }.getOrNull()
        )
    }

    fun hasLocationPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED

    /**
     * Android 13+ 的「附近的设备」权限。
     *
     * 从 targetSdk 33 起，管理 WiFi 连接（包括 `requestNetwork` + `WifiNetworkSpecifier`）
     * 要这个运行时权限，没有就抛 SecurityException。**它和定位权限是两件事**：
     * - 定位：读 SSID 用（系统把 SSID 当位置信息）
     * - 附近设备：连 WiFi 用
     * 两个都得有。13 以下没有这个权限，一律当成"已授予"。
     */
    fun hasNearbyWifiPermission(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.NEARBY_WIFI_DEVICES
        ) == PackageManager.PERMISSION_GRANTED
    }

    /**
     * 定位总开关是否打开。
     *
     * 有定位权限但这里是关的时候，`WifiInfo.getSSID()` 依然返回 `<unknown ssid>`，
     * 光看权限判断会误以为"权限都给了怎么还读不到"。
     */
    fun isLocationEnabled(context: Context): Boolean {
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            ?: return true
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching { lm.isLocationEnabled }.getOrDefault(true)
        } else {
            @Suppress("DEPRECATION")
            runCatching {
                lm.isProviderEnabled(LocationManager.GPS_PROVIDER) ||
                    lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
            }.getOrDefault(true)
        }
    }

    /**
     * 两条路取 SSID，谁先给结果用谁。
     *
     * 路径一（ConnectivityManager 的网络能力对象）是 Android 10 起的做法；
     * 路径二（WifiManager.getConnectionInfo）是老接口，在部分 ROM 上已经被限制成
     * 只返回 `<unknown ssid>`。两条都试，能读到的概率明显更高。
     */
    @Suppress("DEPRECATION")
    private fun readSsid(context: Context, caps: NetworkCapabilities?): String? {
        // getTransportInfo 是 API 29 才有的。以前这里直接调，靠外层 runCatching
        // 兜住 NoSuchMethodError —— 不崩，但 lint 会按"调用了不存在的 API"报错，
        // 而且真出问题时是静默降级到老接口，看不出原因。显式判版本更老实
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ssidFromCapabilities(caps)?.let { return it }
        }

        val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        return normalize(wm?.connectionInfo?.ssid)
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun ssidFromCapabilities(caps: NetworkCapabilities?): String? =
        runCatching { normalize((caps?.transportInfo as? WifiInfo)?.ssid) }.getOrNull()

    /**
     * 信号强度。和 SSID 一样走两条路：网络能力对象优先，老接口兜底。
     *
     * [WifiInfo.getRssi] 在 API 31 起被标成 deprecated（官方建议用
     * `calculateSignalLevel` 换算格子数），但**原始 dBm 值只有它给** ——
     * 换算成 0~4 格之后就没法判断"到底 -70 还是 -90"了，而排障要的正是这个数。
     */
    @Suppress("DEPRECATION")
    private fun readRssi(context: Context, caps: NetworkCapabilities?): Int? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            (caps?.transportInfo as? WifiInfo)?.rssi?.let { return it }
        }
        val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        return wm?.connectionInfo?.rssi
    }

    /** 系统在没权限 / 定位关闭 / 没连上时统一返回 `<unknown ssid>`，当成读不到处理。 */
    private fun normalize(raw: String?): String? {
        if (raw == null) return null
        val value = raw.trim().trim('"')
        if (value.isEmpty()) return null
        if (value.equals("<unknown ssid>", ignoreCase = true)) return null
        if (value.equals("0x", ignoreCase = true)) return null
        return value
    }
}
