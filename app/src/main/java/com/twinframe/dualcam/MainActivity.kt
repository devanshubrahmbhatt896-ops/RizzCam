package com.twinframe.dualcam

import android.content.pm.ApplicationInfo
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.lifecycleScope
import com.twinframe.dualcam.core.render.FilmImageProcessor
import com.twinframe.dualcam.core.ui.PermissionGateScreen
import com.twinframe.dualcam.core.ui.RizzCamHost
import com.twinframe.dualcam.ui.theme.RizzCamTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if ((applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            lifecycleScope.launch {
                FilmImageProcessor.runSmokeCheck()
            }
        }
        enableEdgeToEdge()
        setContent {
            RizzCamTheme {
                PermissionGateScreen {
                    RizzCamHost()
                }
            }
        }
    }
}
