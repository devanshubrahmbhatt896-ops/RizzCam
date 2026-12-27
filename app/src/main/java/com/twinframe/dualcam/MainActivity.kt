package com.twinframe.dualcam

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.twinframe.dualcam.media.DualVideoExporter
import com.twinframe.dualcam.media.ExportState
import com.twinframe.dualcam.ui.CameraScreen
import com.twinframe.dualcam.ui.ExportSheet
import com.twinframe.dualcam.ui.PermissionGateScreen
import com.twinframe.dualcam.ui.theme.TwinFrameTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            TwinFrameTheme {
                PermissionGateScreen {
                    val context = LocalContext.current
                    val exporter = remember(context) {
                        DualVideoExporter(context.applicationContext)
                    }

                    DisposableEffect(exporter) {
                        onDispose {
                            exporter.cancel()
                        }
                    }

                    val exportState by exporter.exportState.collectAsStateWithLifecycle()

                    CameraScreen(
                        isExporting = exportState is ExportState.Exporting,
                        onVideoFinalized = { masterFile ->
                            exporter.exportBoth(masterFile)
                        },
                    )

                    if (exportState !is ExportState.Idle) {
                        ExportSheet(
                            state = exportState,
                            onCancel = { exporter.cancel() },
                            onRetry = { masterFile -> exporter.retryExport(masterFile) },
                            onDismiss = { exporter.resetToIdle() },
                        )
                    }
                }
            }
        }
    }
}
