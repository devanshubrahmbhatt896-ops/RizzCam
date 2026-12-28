package com.twinframe.dualcam.modules.twinframe

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.twinframe.dualcam.modules.twinframe.media.ExportRequest
import com.twinframe.dualcam.modules.twinframe.media.ExportState
import com.twinframe.dualcam.ui.theme.RizzCamColors

private val SheetSurfaceColor = Color(0xFF1C1C1E)

/**
 * Modal bottom sheet presenting export progress, a share action per saved video,
 * and retry/discard controls on error.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExportSheet(
    state: ExportState,
    onCancel: () -> Unit,
    onRetry: (ExportRequest) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isExporting = state is ExportState.Exporting
    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { target ->
            !(isExporting && target == SheetValue.Hidden)
        },
    )

    ModalBottomSheet(
        onDismissRequest = {
            if (!isExporting) {
                onDismiss()
            }
        },
        sheetState = sheetState,
        modifier = modifier,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = SheetSurfaceColor,
        contentColor = RizzCamColors.PrimaryText,
        dragHandle = null,
        properties = ModalBottomSheetProperties(
            shouldDismissOnBackPress = !isExporting,
        ),
    ) {
        when (state) {
            ExportState.Idle -> Unit
            is ExportState.Exporting -> ExportingContent(
                state = state,
                onCancel = onCancel,
            )
            is ExportState.Success -> SuccessContent(
                state = state,
                onDismiss = onDismiss,
            )
            is ExportState.Error -> ErrorContent(
                state = state,
                onRetry = { onRetry(state.request) },
                onDiscard = onDismiss,
            )
        }
    }
}

@Composable
private fun ExportingContent(
    state: ExportState.Exporting,
    onCancel: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 28.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Step ${state.stepIndex} of ${state.totalSteps}",
                style = MaterialTheme.typography.labelSmall,
                color = RizzCamColors.SecondaryText,
            )
            Text(
                text = "${state.progressPercent}%",
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFeatureSettings = "tnum",
                ),
                color = RizzCamColors.SecondaryText,
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        Text(
            text = state.currentLabel,
            style = MaterialTheme.typography.titleMedium,
            color = RizzCamColors.PrimaryText,
        )

        Spacer(modifier = Modifier.height(18.dp))

        LinearProgressIndicator(
            progress = { (state.progressPercent / 100f).coerceIn(0f, 1f) },
            modifier = Modifier
                .fillMaxWidth()
                .height(3.dp)
                .clip(CircleShape),
            color = RizzCamColors.PrimaryText,
            trackColor = RizzCamColors.HairlineBorder,
            strokeCap = StrokeCap.Round,
            drawStopIndicator = {},
        )

        Spacer(modifier = Modifier.height(20.dp))

        Box(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.CenterEnd,
        ) {
            TextButton(onClick = onCancel) {
                Text(
                    text = "Cancel",
                    style = MaterialTheme.typography.labelLarge,
                    color = RizzCamColors.SecondaryText,
                )
            }
        }
    }
}

@Composable
private fun SuccessContent(
    state: ExportState.Success,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 28.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Surface(
                modifier = Modifier.size(36.dp),
                shape = CircleShape,
                color = RizzCamColors.Background,
                border = BorderStroke(1.dp, RizzCamColors.HairlineBorder),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.Check,
                        contentDescription = null,
                        tint = RizzCamColors.PrimaryText,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = if (state.videos.size > 1) "Both videos saved" else "Video saved",
                    style = MaterialTheme.typography.titleMedium,
                    color = RizzCamColors.PrimaryText,
                )
                Text(
                    text = "Saved to Movies/RizzCam",
                    style = MaterialTheme.typography.bodyMedium,
                    color = RizzCamColors.SecondaryText,
                )
            }
        }

        Spacer(modifier = Modifier.height(20.dp))

        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            state.videos.forEach { video ->
                ExportOutputRow(
                    title = video.format.title,
                    onShare = { shareVideo(context, video.uri, "Share ${video.format.label} Video") },
                )
            }
        }

        Spacer(modifier = Modifier.height(24.dp))

        Button(
            onClick = onDismiss,
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp),
            shape = CircleShape,
            colors = ButtonDefaults.buttonColors(
                containerColor = RizzCamColors.PrimaryText,
                contentColor = RizzCamColors.Background,
            ),
        ) {
            Text(
                text = "Done",
                style = MaterialTheme.typography.labelLarge,
            )
        }
    }
}

@Composable
private fun ExportOutputRow(
    title: String,
    onShare: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = RizzCamColors.Background.copy(alpha = 0.65f),
        border = BorderStroke(1.dp, RizzCamColors.HairlineBorder),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                color = RizzCamColors.PrimaryText,
            )
            OutlinedButton(
                onClick = onShare,
                shape = CircleShape,
                border = BorderStroke(1.dp, RizzCamColors.HairlineBorder),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                modifier = Modifier.height(34.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Share,
                    contentDescription = null,
                    tint = RizzCamColors.PrimaryText,
                    modifier = Modifier.size(15.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "Share",
                    style = MaterialTheme.typography.labelSmall,
                    color = RizzCamColors.PrimaryText,
                )
            }
        }
    }
}

@Composable
private fun ErrorContent(
    state: ExportState.Error,
    onRetry: () -> Unit,
    onDiscard: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 28.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.ErrorOutline,
                contentDescription = null,
                tint = RizzCamColors.RecordingRed,
                modifier = Modifier.size(22.dp),
            )
            Text(
                text = "Export failed",
                style = MaterialTheme.typography.titleMedium,
                color = RizzCamColors.PrimaryText,
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        Text(
            text = state.message,
            style = MaterialTheme.typography.bodyMedium,
            color = RizzCamColors.SecondaryText,
        )

        Spacer(modifier = Modifier.height(24.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedButton(
                onClick = onDiscard,
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp),
                shape = CircleShape,
                border = BorderStroke(1.dp, RizzCamColors.HairlineBorder),
            ) {
                Text(
                    text = "Discard",
                    style = MaterialTheme.typography.labelLarge,
                    color = RizzCamColors.SecondaryText,
                )
            }

            Button(
                onClick = onRetry,
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp),
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = RizzCamColors.PrimaryText,
                    contentColor = RizzCamColors.Background,
                ),
            ) {
                Text(
                    text = "Retry Export",
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }
    }
}

private fun shareVideo(
    context: Context,
    uri: Uri,
    chooserTitle: String,
) {
    val shareIntent = Intent(Intent.ACTION_SEND).apply {
        type = "video/mp4"
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(shareIntent, chooserTitle))
}
