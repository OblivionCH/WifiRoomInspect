package com.fieldops.wifiinspect

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.fieldops.wifiinspect.data.CrashLog
import com.fieldops.wifiinspect.ui.AppRoot
import com.fieldops.wifiinspect.ui.theme.WifiInspectTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 1.24.0：闪退时把堆栈记到 filesDir/last_crash.txt，下次打开弹窗可复制
        CrashLog.install(filesDir)
        enableEdgeToEdge()
        setContent {
            WifiInspectTheme {
                AppRoot()
            }
        }
    }
}
