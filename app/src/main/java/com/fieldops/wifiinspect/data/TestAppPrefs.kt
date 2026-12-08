package com.fieldops.wifiinspect.data

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build

/**
 * 用户选定的「第三方测试 App」。
 *
 * [activityName] 非空表示精确到 App 内部的某个界面。
 * 典型场景：手机管家里的「网络测速」不是独立 App、没有桌面图标，
 * 只能通过显式组件名（包名 + Activity）启动。
 */
data class TestApp(
    val packageName: String,
    val label: String,
    val activityName: String? = null,
    val activityLabel: String? = null
) {
    /** 展示用主标题，例如「手机管家 · 网络测速」。 */
    val displayName: String
        get() = if (!activityName.isNullOrBlank() && !activityLabel.isNullOrBlank()) {
            "$label · $activityLabel"
        } else {
            label
        }

    /** 展示用副标题，例如 com.huawei.systemmanager/.speedtest.SpeedTestActivity。 */
    val subtitle: String
        get() = if (!activityName.isNullOrBlank()) "$packageName/$activityName" else packageName
}

/**
 * 记住用户选择的第三方测试 App / 界面。
 *
 * 两级选择：
 * 1. [loadLaunchableApps] 列出有桌面图标的 App
 * 2. [loadActivities] 列出某个 App 内部所有可启动的界面
 */
class TestAppPrefs(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(): TestApp? {
        val pkg = prefs.getString(KEY_PACKAGE, null)?.takeIf { it.isNotBlank() } ?: return null
        val label = prefs.getString(KEY_LABEL, null)?.takeIf { it.isNotBlank() } ?: pkg
        return TestApp(
            packageName = pkg,
            label = label,
            activityName = prefs.getString(KEY_ACTIVITY, null)?.takeIf { it.isNotBlank() },
            activityLabel = prefs.getString(KEY_ACTIVITY_LABEL, null)?.takeIf { it.isNotBlank() }
        )
    }

    fun save(app: TestApp) {
        prefs.edit()
            .putString(KEY_PACKAGE, app.packageName)
            .putString(KEY_LABEL, app.label)
            .putString(KEY_ACTIVITY, app.activityName)
            .putString(KEY_ACTIVITY_LABEL, app.activityLabel)
            .apply()
    }

    fun clear() {
        prefs.edit()
            .remove(KEY_PACKAGE)
            .remove(KEY_LABEL)
            .remove(KEY_ACTIVITY)
            .remove(KEY_ACTIVITY_LABEL)
            .apply()
    }

    companion object {
        private const val PREFS_NAME = "wifi_inspect_prefs"
        private const val KEY_PACKAGE = "test_app_package"
        private const val KEY_LABEL = "test_app_label"
        private const val KEY_ACTIVITY = "test_app_activity"
        private const val KEY_ACTIVITY_LABEL = "test_app_activity_label"

        /** 列出手机上所有带启动图标的 App（已排除自己）。 */
        fun loadLaunchableApps(context: Context): List<TestApp> {
            val pm = context.packageManager
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(intent, 0)
            }
            return resolved.asSequence()
                .mapNotNull { info ->
                    val activityInfo = info.activityInfo ?: return@mapNotNull null
                    val pkg = activityInfo.packageName ?: return@mapNotNull null
                    TestApp(packageName = pkg, label = info.loadLabel(pm).toString())
                }
                .filter { it.packageName != context.packageName }
                .distinctBy { it.packageName }
                .sortedBy { it.label.lowercase() }
                .toList()
        }

        /**
         * 列出某个 App 内部所有「可被外部启动」的界面。
         *
         * 只保留 exported = true 的 Activity —— 未导出的界面即使枚举出来也启动不了，
         * 会抛 SecurityException，不如不展示。
         * 排序上把测速 / 网络 / 诊断相关的界面往前放，省得在几百个界面里翻。
         */
        fun loadActivities(context: Context, packageName: String): List<TestApp> {
            val pm = context.packageManager
            val info = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.getPackageInfo(
                        packageName,
                        PackageManager.PackageInfoFlags.of(PackageManager.GET_ACTIVITIES.toLong())
                    )
                } else {
                    @Suppress("DEPRECATION")
                    pm.getPackageInfo(packageName, PackageManager.GET_ACTIVITIES)
                }
            }.getOrNull() ?: return emptyList()

            val appLabel = runCatching {
                val appInfo = info.applicationInfo ?: return@runCatching packageName
                pm.getApplicationLabel(appInfo).toString()
            }.getOrDefault(packageName)

            return info.activities.orEmpty()
                .asSequence()
                .filter { it.exported }
                .map { activity ->
                    val label = runCatching { activity.loadLabel(pm).toString() }.getOrNull()
                        ?.takeIf { it.isNotBlank() && it != packageName }
                    TestApp(
                        packageName = packageName,
                        label = appLabel,
                        activityName = activity.name,
                        activityLabel = label
                    )
                }
                .distinctBy { it.activityName }
                .sortedWith(
                    compareBy(
                        { relevance(it) },
                        { (it.activityLabel ?: it.activityName ?: "").lowercase() }
                    )
                )
                .toList()
        }

        /** 0 = 测速相关，1 = 网络/诊断相关，2 = 其它。 */
        private fun relevance(app: TestApp): Int {
            val hay = ((app.activityLabel ?: "") + " " + (app.activityName ?: "")).lowercase()
            return when {
                hay.contains("测速") || hay.contains("speed") -> 0
                hay.contains("网络") || hay.contains("net") || hay.contains("wifi") ||
                    hay.contains("diag") || hay.contains("test") -> 1
                else -> 2
            }
        }

        /** 启动选定的 App 或界面；返回 false 表示未安装、界面不可启动或被系统拦截。 */
        fun launch(context: Context, app: TestApp): Boolean {
            val intent = if (!app.activityName.isNullOrBlank()) {
                Intent().setComponent(ComponentName(app.packageName, app.activityName))
            } else {
                context.packageManager.getLaunchIntentForPackage(app.packageName)
            } ?: return false
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            return runCatching { context.startActivity(intent) }.isSuccess
        }

        /**
         * 解析手动输入的组件，支持三种写法：
         * - `com.huawei.systemmanager`（只到 App）
         * - `com.huawei.systemmanager/.speedtest.SpeedTestActivity`（. 开头自动补包名）
         * - `com.huawei.systemmanager/com.huawei.systemmanager.speedtest.SpeedTestActivity`（全限定）
         */
        fun parseComponent(input: String): TestApp? {
            val text = input.trim()
            if (text.isEmpty()) return null
            val pkg: String
            val activity: String?
            if (text.contains('/')) {
                pkg = text.substringBefore('/').trim()
                val raw = text.substringAfter('/').trim()
                activity = when {
                    raw.isEmpty() -> null
                    raw.startsWith('.') -> pkg + raw
                    else -> raw
                }
            } else {
                pkg = text
                activity = null
            }
            if (!pkg.contains('.') || pkg.contains(' ')) return null
            return TestApp(
                packageName = pkg,
                label = pkg,
                activityName = activity,
                activityLabel = null
            )
        }
    }
}
