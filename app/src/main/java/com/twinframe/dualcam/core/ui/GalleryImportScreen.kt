package com.twinframe.dualcam.core.ui

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.twinframe.dualcam.core.model.CameraProfile
import com.twinframe.dualcam.core.model.CameraProfiles
import com.twinframe.dualcam.core.render.GalleryFilmEditor
import com.twinframe.dualcam.core.render.toShaderParams
import com.twinframe.dualcam.ui.theme.RizzCamColors
import java.util.Locale
import kotlin.math.abs
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val EditorSurface = Color(0xFF1C1C1E).copy(alpha = 0.80f)
private val EditorHairline = Color.White.copy(alpha = 0.10f)

/**
 * Non-destructive film editor screen for importing an existing gallery photo and saving
 * a processed copy to `Pictures/RizzCam`.
 */
@Composable
fun GalleryImportScreen(
    uri: Uri,
    initialProfile: CameraProfile,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val importableProfiles = remember {
        CameraProfiles.all.filter { !it.isModule }
    }
    var selectedProfile by remember {
        mutableStateOf(if (initialProfile.isModule) CameraProfiles.RC_35 else initialProfile)
    }
    var dateStampEnabled by remember { mutableStateOf(selectedProfile.hasDateStamp) }
    var lightLeakEnabled by remember { mutableStateOf(false) }
    var softGlowEnabled by remember { mutableStateOf(false) }
    var cropToProfile by remember { mutableStateOf(false) }
    var warmthOffset by remember { mutableFloatStateOf(0f) }

    var previewBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var isRenderingPreview by remember { mutableStateOf(false) }
    var isSaving by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var statusId by remember { mutableIntStateOf(0) }

    // Shared by preview and export so the saved date stamp and light leak match the preview.
    val renderTimestampMs = remember(uri) { System.currentTimeMillis() }

    // Consume Back while saving (like the disabled close button) so the export isn't cancelled.
    BackHandler { if (!isSaving) onClose() }

    val effectiveParams = remember(selectedProfile, warmthOffset, softGlowEnabled) {
        val base = selectedProfile.toShaderParams()
        base.copy(
            warmth = base.warmth + warmthOffset,
            halationStrength = base.halationStrength + if (softGlowEnabled) 0.12f else 0f,
        )
    }

    LaunchedEffect(
        uri,
        selectedProfile.id,
        effectiveParams,
        cropToProfile,
        dateStampEnabled,
        lightLeakEnabled,
    ) {
        isRenderingPreview = true
        val rendered = GalleryFilmEditor.renderPreview(
            context = context,
            uri = uri,
            profile = selectedProfile,
            params = effectiveParams,
            cropToProfile = cropToProfile,
            dateStampEnabled = dateStampEnabled,
            lightLeakEnabled = lightLeakEnabled,
            timestampMs = renderTimestampMs,
        )
        val old = previewBitmap
        previewBitmap = rendered
        if (old != null && old !== rendered && !old.isRecycled) {
            old.recycle()
        }
        isRenderingPreview = false
    }

    LaunchedEffect(statusId) {
        if (statusId > 0) {
            delay(2_200L)
            statusMessage = null
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            val bm = previewBitmap
            previewBitmap = null
            if (bm != null && !bm.isRecycled) {
                bm.recycle()
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(RizzCamColors.Background)
            .safeDrawingPadding()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Top Bar
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Surface(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .clickable(enabled = !isSaving, role = Role.Button, onClick = onClose),
                shape = CircleShape,
                color = EditorSurface,
                border = BorderStroke(1.dp, EditorHairline),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Close",
                        tint = RizzCamColors.PrimaryText,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }

            Text(
                text = "Import",
                style = MaterialTheme.typography.titleMedium.copy(
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                ),
                color = RizzCamColors.PrimaryText,
            )

            Surface(
                modifier = Modifier
                    .height(36.dp)
                    .clip(CircleShape)
                    .clickable(enabled = !isSaving, role = Role.Button) {
                        isSaving = true
                        scope.launch {
                            val (_, error) = GalleryFilmEditor.exportToMediaStore(
                                context = context,
                                uri = uri,
                                profile = selectedProfile,
                                params = effectiveParams,
                                cropToProfile = cropToProfile,
                                dateStampEnabled = dateStampEnabled,
                                lightLeakEnabled = lightLeakEnabled,
                                timestampMs = renderTimestampMs,
                            )
                            isSaving = false
                            statusMessage = error ?: "Saved to Pictures/RizzCam"
                            statusId += 1
                        }
                    },
                shape = CircleShape,
                color = RizzCamColors.PrimaryText,
            ) {
                Box(
                    modifier = Modifier.padding(horizontal = 16.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    if (isSaving) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = RizzCamColors.Background,
                        )
                    } else {
                        Text(
                            text = "Save",
                            style = MaterialTheme.typography.labelLarge.copy(
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                            ),
                            color = RizzCamColors.Background,
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        // Preview
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(RoundedCornerShape(24.dp))
                .background(Color(0xFF18181A)),
            contentAlignment = Alignment.Center,
        ) {
            val bm = previewBitmap
            if (bm != null && !bm.isRecycled) {
                Image(
                    bitmap = bm.asImageBitmap(),
                    contentDescription = "Edited photo preview",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                )
            }

            if (isRenderingPreview) {
                CircularProgressIndicator(
                    modifier = Modifier.size(28.dp),
                    strokeWidth = 2.dp,
                    color = RizzCamColors.PrimaryText.copy(alpha = 0.85f),
                )
            }

            androidx.compose.animation.AnimatedVisibility(
                visible = statusMessage != null,
                enter = fadeIn(tween(150)),
                exit = fadeOut(tween(240)),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 14.dp),
            ) {
                Surface(
                    shape = CircleShape,
                    color = Color(0xFF1C1C1E).copy(alpha = 0.90f),
                    border = BorderStroke(1.dp, EditorHairline),
                ) {
                    Text(
                        text = statusMessage.orEmpty(),
                        style = MaterialTheme.typography.labelSmall,
                        color = RizzCamColors.PrimaryText,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        // Bottom Controls
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(24.dp),
            color = EditorSurface,
            border = BorderStroke(1.dp, EditorHairline),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 12.dp, horizontal = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // Camera selector strip
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    importableProfiles.forEach { profile ->
                        val selected = profile.id == selectedProfile.id
                        EditorPill(
                            label = profile.shortLabel,
                            selected = selected,
                            onClick = {
                                selectedProfile = profile
                                dateStampEnabled = profile.hasDateStamp
                            },
                        )
                    }
                }

                // Toggles row
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    EditorPill(
                        label = "Date Stamp",
                        selected = dateStampEnabled,
                        onClick = { dateStampEnabled = !dateStampEnabled },
                    )
                    EditorPill(
                        label = "Light Leak",
                        selected = lightLeakEnabled,
                        onClick = { lightLeakEnabled = !lightLeakEnabled },
                    )
                    EditorPill(
                        label = "Soft Glow",
                        selected = softGlowEnabled,
                        onClick = { softGlowEnabled = !softGlowEnabled },
                    )
                    EditorPill(
                        label = if (cropToProfile) "Crop" else "Original",
                        selected = cropToProfile,
                        onClick = { cropToProfile = !cropToProfile },
                    )
                }

                // Warmth slider
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "Warmth",
                        style = MaterialTheme.typography.labelSmall,
                        color = RizzCamColors.SecondaryText,
                    )
                    Slider(
                        value = warmthOffset,
                        onValueChange = { warmthOffset = it },
                        valueRange = -0.12f..0.12f,
                        modifier = Modifier.weight(1f),
                        colors = SliderDefaults.colors(
                            thumbColor = RizzCamColors.PrimaryText,
                            activeTrackColor = RizzCamColors.PrimaryText.copy(alpha = 0.85f),
                            inactiveTrackColor = Color.White.copy(alpha = 0.16f),
                        ),
                    )
                    Text(
                        text = if (abs(warmthOffset) < 0.005f) {
                            "0.00"
                        } else {
                            String.format(Locale.US, "%+.2f", warmthOffset)
                        },
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        color = RizzCamColors.SecondaryText,
                    )
                }
            }
        }
    }
}

@Composable
private fun EditorPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val bg by animateColorAsState(
        targetValue = if (selected) RizzCamColors.PrimaryText else Color.White.copy(alpha = 0.08f),
        animationSpec = tween(durationMillis = 140),
        label = "editorPillBg",
    )
    val fg by animateColorAsState(
        targetValue = if (selected) RizzCamColors.Background else RizzCamColors.PrimaryText.copy(alpha = 0.85f),
        animationSpec = tween(durationMillis = 140),
        label = "editorPillFg",
    )
    Box(
        modifier = Modifier
            .height(32.dp)
            .clip(CircleShape)
            .background(bg)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 13.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 12.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            ),
            color = fg,
            maxLines = 1,
            softWrap = false,
        )
    }
}
