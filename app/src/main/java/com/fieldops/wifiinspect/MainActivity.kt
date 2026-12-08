package com.fieldops.wifiinspect

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.fieldops.wifiinspect.ui.AppRoot
import com.fieldops.wifiinspect.ui.theme.WifiInspectTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            WifiInspectTheme {
                AppRoot()
            }
        }
    }
}
