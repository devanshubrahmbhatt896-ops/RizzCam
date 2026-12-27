package com.twinframe.dualcam.core.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.twinframe.dualcam.core.model.CameraAspectRatio
import com.twinframe.dualcam.core.model.CameraCategory
import com.twinframe.dualcam.core.model.CameraProfile
import com.twinframe.dualcam.core.model.CameraProfiles
import com.twinframe.dualcam.core.render.FilmShaderParams
import com.twinframe.dualcam.core.render.toShaderParams
import com.twinframe.dualcam.ui.theme.RizzCamColors

private val SwitcherSurface = Color(0xFF18181A)
private val CardSurface = Color(0xFF1C1C1E).copy(alpha = 0.85f)
private val SubtleBorder = Color.White.copy(alpha = 0.10f)

/**
 * Minimalist bottom sheet grouping all RizzCam film/CCD/instant cameras and the TwinFrame module.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CameraSwitcherSheet(
    activeProfile: CameraProfile,
    onSelectProfile: (CameraProfile) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val filmProfiles = CameraProfiles.all.filter { it.category == CameraCategory.FILM_35MM && !it.isModule }
    val ccdProfiles = CameraProfiles.all.filter { it.category == CameraCategory.CCD_DIGITAL && !it.isModule }
    val instantProfiles = CameraProfiles.all.filter { it.category == CameraCategory.INSTANT && !it.isModule }
    val retroVideoProfiles = CameraProfiles.all.filter { it.category == CameraCategory.RETRO_VIDEO && !it.isModule }
    val moduleProfiles = CameraProfiles.all.filter { it.isModule }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        modifier = modifier,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = SwitcherSurface,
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
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            Text(
                text = "Cameras",
                style = MaterialTheme.typography.titleLarge.copy(fontSize = 19.sp),
                color = RizzCamColors.PrimaryText,
            )

            ProfileSection(
                title = "35mm Film",
                profiles = filmProfiles,
                activeProfileId = activeProfile.id,
                onSelectProfile = {
                    onSelectProfile(it)
                    onDismiss()
                },
            )

            ProfileSection(
                title = "Digital CCD",
                profiles = ccdProfiles,
                activeProfileId = activeProfile.id,
                onSelectProfile = {
                    onSelectProfile(it)
                    onDismiss()
                },
            )

            ProfileSection(
                title = "Instant",
                profiles = instantProfiles,
                activeProfileId = activeProfile.id,
                onSelectProfile = {
                    onSelectProfile(it)
                    onDismiss()
                },
            )

            ProfileSection(
                title = "Retro Video",
                profiles = retroVideoProfiles,
                activeProfileId = activeProfile.id,
                onSelectProfile = {
                    onSelectProfile(it)
                    onDismiss()
                },
            )

            ProfileSection(
                title = "Modes",
                profiles = moduleProfiles,
                activeProfileId = activeProfile.id,
                onSelectProfile = {
                    onSelectProfile(it)
                    onDismiss()
                },
            )
        }
    }
}

@Composable
private fun ProfileSection(
    title: String,
    profiles: List<CameraProfile>,
    activeProfileId: String,
    onSelectProfile: (CameraProfile) -> Unit,
) {
    if (profiles.isEmpty()) return

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = title.uppercase(),
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 11.sp,
                letterSpacing = 0.9.sp,
                fontWeight = FontWeight.Medium,
            ),
            color = RizzCamColors.SecondaryText,
            modifier = Modifier.padding(start = 2.dp),
        )

        profiles.forEach { profile ->
            CameraProfileCard(
                profile = profile,
                selected = profile.id == activeProfileId,
                onClick = { onSelectProfile(profile) },
            )
        }
    }
}

@Composable
private fun CameraProfileCard(
    profile: CameraProfile,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val borderColor = if (selected) RizzCamColors.PrimaryText else SubtleBorder
    val borderWidth = if (selected) 1.dp else 1.dp
    val params = profile.toShaderParams()

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .clickable(role = Role.RadioButton, onClick = onClick),
        shape = RoundedCornerShape(18.dp),
        color = CardSurface,
        border = BorderStroke(borderWidth, borderColor),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            TonalSwatchBadge(
                params = params,
                aspectLabel = if (profile.isModule) "4:3" else profile.aspectRatio.toDisplayLabel(),
                isModule = profile.isModule,
            )

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = profile.name,
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontSize = 15.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    ),
                    color = RizzCamColors.PrimaryText,
                )
                Text(
                    text = profile.shortDescription(),
                    style = MaterialTheme.typography.bodyMedium.copy(fontSize = 12.5.sp),
                    color = RizzCamColors.SecondaryText,
                    maxLines = 1,
                )
            }

            if (selected) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(RizzCamColors.PrimaryText),
                )
                Spacer(modifier = Modifier.width(2.dp))
            }
        }
    }
}

@Composable
private fun TonalSwatchBadge(
    params: FilmShaderParams,
    aspectLabel: String,
    isModule: Boolean,
) {
    val brush = if (isModule) {
        Brush.linearGradient(
            listOf(Color(0xFF2B2B2E), Color(0xFF1A1A1D)),
        )
    } else {
        val baseWarm = (params.warmth * 90f).toInt()
        val baseTint = (params.tint * 60f).toInt()
        val lift = (params.shadowLift * 140f).toInt()
        val c1 = Color(
            red = (68 + baseWarm + lift).coerceIn(28, 128),
            green = (64 + baseTint + lift).coerceIn(28, 124),
            blue = (62 - baseWarm + lift).coerceIn(28, 128),
        )
        val c2 = Color(
            red = (34 + baseWarm / 2 + lift).coerceIn(18, 86),
            green = (32 + baseTint / 2 + lift).coerceIn(18, 84),
            blue = (34 - baseWarm / 2 + lift).coerceIn(18, 90),
        )
        Brush.linearGradient(listOf(c1, c2))
    }

    Box(
        modifier = Modifier
            .size(width = 48.dp, height = 42.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(brush)
            .border(1.dp, SubtleBorder, RoundedCornerShape(12.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = aspectLabel,
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                fontFeatureSettings = "tnum",
            ),
            color = RizzCamColors.PrimaryText.copy(alpha = 0.90f),
        )
    }
}

private fun CameraAspectRatio.toDisplayLabel(): String = when (this) {
    CameraAspectRatio.RATIO_3_2 -> "3:2"
    CameraAspectRatio.RATIO_4_3 -> "4:3"
    CameraAspectRatio.RATIO_1_1 -> "1:1"
    CameraAspectRatio.RATIO_16_9 -> "16:9"
}

private fun CameraProfile.shortDescription(): String = when (id) {
    CameraProfiles.RC_35.id -> "Balanced daily 35mm · subtle warmth & fine grain"
    CameraProfiles.FXN_DAILY.id -> "Crisp daylight & cafe film · date stamp ready"
    CameraProfiles.CCD_02.id -> "Y2K compact digital · punchy contrast & cool shadows"
    CameraProfiles.F_1600.id -> "High-ISO night film · faded blacks & warm halation"
    CameraProfiles.POLA_S.id -> "Square instant film · classic matte paper frame"
    CameraProfiles.FILM_8MM.id -> "Warm faded 8mm · halation, grain & gentle flicker"
    CameraProfiles.VHS_DCR.id -> "Late-90s camcorder · RGB shift & CRT scanlines"
    CameraProfiles.TWINFRAME_DUAL.id -> "Dual 4:3 → 16:9 + 9:16 photo & video module"
    else -> category.name
}
