package com.twinframe.dualcam.core.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.twinframe.dualcam.core.camera.FlashModeOption
import com.twinframe.dualcam.core.camera.TimerOption
import com.twinframe.dualcam.ui.theme.RizzCamColors
import java.util.Locale
import kotlin.math.abs

private val ToolsSheetSurface = Color(0xFF18181A)
private val ToolsCardSurface = Color(0xFF1C1C1E).copy(alpha = 0.85f)
private val ToolsHairline = Color.White.copy(alpha = 0.10f)

/**
 * Minimalist shooting controls & accessories sheet for RizzCam film/CCD/instant cameras.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FilmToolsSheet(
    flashMode: FlashModeOption,
    timerOption: TimerOption,
    doubleExposureEnabled: Boolean,
    warmthOffset: Float,
    softGlowEnabled: Boolean,
    dateStampEnabled: Boolean,
    lightLeakEnabled: Boolean,
    saveOriginalEnabled: Boolean,
    onFlashModeChange: (FlashModeOption) -> Unit,
    onTimerOptionChange: (TimerOption) -> Unit,
    onDoubleExposureChange: (Boolean) -> Unit,
    onWarmthOffsetChange: (Float) -> Unit,
    onSoftGlowChange: (Boolean) -> Unit,
    onDateStampChange: (Boolean) -> Unit,
    onLightLeakChange: (Boolean) -> Unit,
    onSaveOriginalChange: (Boolean) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        modifier = modifier,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = ToolsSheetSurface,
        contentColor = RizzCamColors.PrimaryText,
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(top = 12.dp, bottom = 8.dp)
                    .width(36.dp)
                    .height(4.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.22f)),
            )
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                text = "Controls",
                style = MaterialTheme.typography.titleLarge.copy(fontSize = 19.sp),
                color = RizzCamColors.PrimaryText,
            )

            // Flash
            LabeledSegmentedRow(
                label = "Flash",
                options = FlashModeOption.entries.map { it to it.label },
                selected = flashMode,
                onSelect = onFlashModeChange,
            )

            // Timer
            LabeledSegmentedRow(
                label = "Timer",
                options = TimerOption.entries.map { it to it.label },
                selected = timerOption,
                onSelect = onTimerOptionChange,
            )

            // Warmth / Temp Slider
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = ToolsCardSurface,
                border = BorderStroke(1.dp, ToolsHairline),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Warmth",
                            style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.5.sp),
                            color = RizzCamColors.PrimaryText,
                        )
                        val warmthLabel = if (abs(warmthOffset) < 0.005f) {
                            "0.00"
                        } else {
                            String.format(Locale.US, "%+.2f", warmthOffset)
                        }
                        Text(
                            text = warmthLabel,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFeatureSettings = "tnum",
                            ),
                            color = RizzCamColors.SecondaryText,
                        )
                    }
                    Slider(
                        value = warmthOffset,
                        onValueChange = onWarmthOffsetChange,
                        valueRange = -0.12f..0.12f,
                        colors = SliderDefaults.colors(
                            thumbColor = RizzCamColors.PrimaryText,
                            activeTrackColor = RizzCamColors.PrimaryText.copy(alpha = 0.85f),
                            inactiveTrackColor = Color.White.copy(alpha = 0.16f),
                        ),
                    )
                }
            }

            // Toggle grid
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = ToolsCardSurface,
                border = BorderStroke(1.dp, ToolsHairline),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    ToggleRow(
                        label = "Double Exposure",
                        checked = doubleExposureEnabled,
                        onCheckedChange = onDoubleExposureChange,
                    )
                    ToggleRow(
                        label = "Soft Glow / Mist",
                        checked = softGlowEnabled,
                        onCheckedChange = onSoftGlowChange,
                    )
                    ToggleRow(
                        label = "Date Stamp",
                        checked = dateStampEnabled,
                        onCheckedChange = onDateStampChange,
                    )
                    ToggleRow(
                        label = "Light Leak",
                        checked = lightLeakEnabled,
                        onCheckedChange = onLightLeakChange,
                    )
                    ToggleRow(
                        label = "Save Original",
                        checked = saveOriginalEnabled,
                        onCheckedChange = onSaveOriginalChange,
                    )
                }
            }
        }
    }
}

@Composable
private fun <T> LabeledSegmentedRow(
    label: String,
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = ToolsCardSurface,
        border = BorderStroke(1.dp, ToolsHairline),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.5.sp),
                color = RizzCamColors.PrimaryText,
            )

            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                options.forEach { (value, text) ->
                    val isSelected = value == selected
                    val bg by animateColorAsState(
                        targetValue = if (isSelected) {
                            RizzCamColors.PrimaryText
                        } else {
                            Color.White.copy(alpha = 0.08f)
                        },
                        animationSpec = tween(durationMillis = 140),
                        label = "toolSegBg",
                    )
                    val fg by animateColorAsState(
                        targetValue = if (isSelected) {
                            RizzCamColors.Background
                        } else {
                            RizzCamColors.PrimaryText.copy(alpha = 0.85f)
                        },
                        animationSpec = tween(durationMillis = 140),
                        label = "toolSegFg",
                    )
                    Box(
                        modifier = Modifier
                            .height(30.dp)
                            .clip(CircleShape)
                            .background(bg)
                            .clickable(role = Role.RadioButton) { onSelect(value) }
                            .padding(horizontal = 12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = text,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = 12.sp,
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                            ),
                            color = fg,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ToggleRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val bg by animateColorAsState(
        targetValue = if (checked) RizzCamColors.PrimaryText else Color.White.copy(alpha = 0.10f),
        animationSpec = tween(durationMillis = 140),
        label = "toolToggleBg",
    )
    val fg by animateColorAsState(
        targetValue = if (checked) RizzCamColors.Background else RizzCamColors.SecondaryText,
        animationSpec = tween(durationMillis = 140),
        label = "toolToggleFg",
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(34.dp)
            .clickable(role = Role.Switch) { onCheckedChange(!checked) },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp),
            color = RizzCamColors.PrimaryText,
        )
        Box(
            modifier = Modifier
                .height(26.dp)
                .clip(CircleShape)
                .background(bg)
                .padding(horizontal = 12.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = if (checked) "ON" else "OFF",
                style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                ),
                color = fg,
            )
        }
    }
}
