package com.twinframe.dualcam.core.ui

import android.content.Intent
import android.graphics.Bitmap
import android.widget.MediaController
import android.widget.VideoView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.viewinterop.AndroidView
import com.twinframe.dualcam.core.media.FilmRollItem
import com.twinframe.dualcam.core.media.FilmRollRepository
import com.twinframe.dualcam.ui.theme.RizzCamColors
import java.util.Locale
import kotlinx.coroutines.launch

private enum class FilmRollFilter(val label: String) {
    ALL("All"),
    PHOTOS("Photos"),
    VIDEOS("Videos"),
}

private val GallerySurface = Color(0xFF1C1C1E).copy(alpha = 0.85f)
private val GalleryHairline = Color.White.copy(alpha = 0.10f)

/**
 * Minimalist in-app Film Roll gallery displaying RizzCam's own MediaStore photos and videos
 * (`Pictures/RizzCam` and `Movies/RizzCam`).
 */
@Composable
fun FilmRollGalleryScreen(
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var allItems by remember { mutableStateOf<List<FilmRollItem>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }
    var activeFilter by remember { mutableStateOf(FilmRollFilter.ALL) }
    var viewerStartIndex by remember { mutableStateOf<Int?>(null) }

    LaunchedEffect(Unit) {
        isLoading = true
        allItems = FilmRollRepository.loadItems(context)
        isLoading = false
    }

    val filteredItems = remember(allItems, activeFilter) {
        when (activeFilter) {
            FilmRollFilter.ALL -> allItems
            FilmRollFilter.PHOTOS -> allItems.filter { !it.isVideo }
            FilmRollFilter.VIDEOS -> allItems.filter { it.isVideo }
        }
    }

    val startIdx = viewerStartIndex
    if (startIdx != null && filteredItems.isNotEmpty()) {
        FilmRollViewer(
            items = filteredItems,
            initialIndex = startIdx.coerceIn(0, filteredItems.lastIndex),
            onClose = { viewerStartIndex = null },
            onDelete = { item ->
                scope.launch {
                    val deleted = FilmRollRepository.deleteItem(context, item)
                    if (deleted) {
                        val updated = allItems.filterNot { it.uri == item.uri }
                        allItems = updated
                        val nextFiltered = when (activeFilter) {
                            FilmRollFilter.ALL -> updated
                            FilmRollFilter.PHOTOS -> updated.filter { !it.isVideo }
                            FilmRollFilter.VIDEOS -> updated.filter { it.isVideo }
                        }
                        if (nextFiltered.isEmpty()) {
                            viewerStartIndex = null
                        }
                    }
                }
            },
            modifier = modifier,
        )
        return
    }

    BackHandler(onBack = onClose)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(RizzCamColors.Background),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            // Top bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Surface(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .clickable(role = Role.Button, onClick = onClose),
                    shape = CircleShape,
                    color = GallerySurface,
                    border = BorderStroke(1.dp, GalleryHairline),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Close gallery",
                            tint = RizzCamColors.PrimaryText,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }

                Text(
                    text = "Film Roll",
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Medium,
                    ),
                    color = RizzCamColors.PrimaryText,
                )

                Text(
                    text = "${filteredItems.size}",
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontFeatureSettings = "tnum",
                    ),
                    color = RizzCamColors.SecondaryText,
                    modifier = Modifier.padding(end = 8.dp),
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Filter pills
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilmRollFilter.entries.forEach { filter ->
                    val selected = filter == activeFilter
                    Surface(
                        modifier = Modifier
                            .height(32.dp)
                            .clip(CircleShape)
                            .clickable(role = Role.RadioButton) { activeFilter = filter },
                        shape = CircleShape,
                        color = if (selected) RizzCamColors.PrimaryText else GallerySurface,
                        border = BorderStroke(1.dp, GalleryHairline),
                    ) {
                        Box(
                            modifier = Modifier.padding(horizontal = 14.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = filter.label,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontSize = 12.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                ),
                                color = if (selected) RizzCamColors.Background else RizzCamColors.PrimaryText,
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            when {
                isLoading -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(26.dp),
                            strokeWidth = 2.dp,
                            color = RizzCamColors.PrimaryText.copy(alpha = 0.85f),
                        )
                    }
                }

                filteredItems.isEmpty() -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "No captures yet",
                            style = MaterialTheme.typography.bodyMedium,
                            color = RizzCamColors.SecondaryText,
                        )
                    }
                }

                else -> {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(3),
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentPadding = PaddingValues(bottom = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        itemsIndexed(
                            items = filteredItems,
                            key = { _, item -> item.uri.toString() },
                        ) { index, item ->
                            FilmRollThumbnailCell(
                                item = item,
                                onClick = { viewerStartIndex = index },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FilmRollThumbnailCell(
    item: FilmRollItem,
    onClick: () -> Unit,
) {
    val context = LocalContext.current
    var bitmap by remember(item.uri) { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(item.uri) {
        bitmap = FilmRollRepository.loadThumbnail(context, item, 360)
    }

    Box(
        modifier = Modifier
            .aspectRatio(1f)
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0xFF1C1C1E))
            .clickable(onClick = onClick),
    ) {
        val bmp = bitmap
        if (bmp != null && !bmp.isRecycled) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = item.displayName,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }

        if (item.isVideo) {
            Row(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(5.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.65f))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.PlayArrow,
                    contentDescription = null,
                    tint = RizzCamColors.PrimaryText,
                    modifier = Modifier.size(11.dp),
                )
                Text(
                    text = formatDuration(item.durationMs),
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 10.sp,
                        fontFeatureSettings = "tnum",
                    ),
                    color = RizzCamColors.PrimaryText,
                )
            }
        }
    }
}

@Composable
private fun FilmRollViewer(
    items: List<FilmRollItem>,
    initialIndex: Int,
    onClose: () -> Unit,
    onDelete: (FilmRollItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val pagerState = rememberPagerState(
        initialPage = initialIndex,
        pageCount = { items.size },
    )
    var pendingDeleteItem by remember { mutableStateOf<FilmRollItem?>(null) }
    val currentItem = items.getOrNull(pagerState.currentPage)

    BackHandler(onBack = onClose)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        HorizontalPager(
            state = pagerState,
            modifier = Modifier.fillMaxSize(),
        ) { page ->
            val item = items[page]
            if (item.isVideo) {
                VideoViewerPage(
                    item = item,
                    isActive = page == pagerState.currentPage,
                )
            } else {
                PhotoViewerPage(item = item)
            }
        }

        // Top close bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .safeDrawingPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp)
                .align(Alignment.TopCenter),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .clickable(role = Role.Button, onClick = onClose),
                shape = CircleShape,
                color = GallerySurface,
                border = BorderStroke(1.dp, GalleryHairline),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Back to grid",
                        tint = RizzCamColors.PrimaryText,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }

            if (currentItem != null) {
                Text(
                    text = "${pagerState.currentPage + 1} / ${items.size}",
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontFeatureSettings = "tnum",
                    ),
                    color = RizzCamColors.PrimaryText.copy(alpha = 0.85f),
                )
            }

            Spacer(modifier = Modifier.size(36.dp))
        }

        // Bottom share/delete bar
        if (currentItem != null) {
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .safeDrawingPadding()
                    .padding(bottom = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Surface(
                    modifier = Modifier
                        .height(42.dp)
                        .clip(CircleShape)
                        .clickable(role = Role.Button) {
                            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                type = if (currentItem.isVideo) "video/mp4" else "image/jpeg"
                                putExtra(Intent.EXTRA_STREAM, currentItem.uri)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            context.startActivity(Intent.createChooser(shareIntent, "Share"))
                        },
                    shape = CircleShape,
                    color = GallerySurface,
                    border = BorderStroke(1.dp, GalleryHairline),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 18.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Share,
                            contentDescription = "Share",
                            tint = RizzCamColors.PrimaryText,
                            modifier = Modifier.size(17.dp),
                        )
                        Text(
                            text = "Share",
                            style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.sp),
                            color = RizzCamColors.PrimaryText,
                        )
                    }
                }

                Surface(
                    modifier = Modifier
                        .height(42.dp)
                        .clip(CircleShape)
                        .clickable(role = Role.Button) { pendingDeleteItem = currentItem },
                    shape = CircleShape,
                    color = GallerySurface,
                    border = BorderStroke(1.dp, GalleryHairline),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 18.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = "Delete",
                            tint = RizzCamColors.RecordingRed,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = "Delete",
                            style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.sp),
                            color = RizzCamColors.RecordingRed,
                        )
                    }
                }
            }
        }
    }

    val toDelete = pendingDeleteItem
    if (toDelete != null) {
        AlertDialog(
            onDismissRequest = { pendingDeleteItem = null },
            containerColor = Color(0xFF1C1C1E),
            title = {
                Text(
                    text = "Delete item?",
                    color = RizzCamColors.PrimaryText,
                )
            },
            text = {
                Text(
                    text = "This will permanently remove ${toDelete.displayName} from your device.",
                    color = RizzCamColors.SecondaryText,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingDeleteItem = null
                        onDelete(toDelete)
                    },
                ) {
                    Text("Delete", color = RizzCamColors.RecordingRed)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteItem = null }) {
                    Text("Cancel", color = RizzCamColors.PrimaryText)
                }
            },
        )
    }
}

@Composable
private fun PhotoViewerPage(item: FilmRollItem) {
    val context = LocalContext.current
    var bitmap by remember(item.uri) { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(item.uri) {
        bitmap = FilmRollRepository.loadFullImage(context, item.uri)
    }

    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        val bmp = bitmap
        if (bmp != null && !bmp.isRecycled) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = item.displayName,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            CircularProgressIndicator(
                modifier = Modifier.size(26.dp),
                strokeWidth = 2.dp,
                color = RizzCamColors.PrimaryText.copy(alpha = 0.85f),
            )
        }
    }
}

@Composable
private fun VideoViewerPage(
    item: FilmRollItem,
    isActive: Boolean,
) {
    val context = LocalContext.current
    val videoView = remember(item.uri) {
        VideoView(context).apply {
            setMediaController(MediaController(context))
            setVideoURI(item.uri)
        }
    }

    DisposableEffect(videoView, isActive) {
        if (isActive) {
            videoView.start()
        } else {
            videoView.pause()
        }
        onDispose {
            videoView.stopPlayback()
        }
    }

    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        AndroidView(
            factory = { videoView },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

private fun formatDuration(durationMs: Long): String {
    val totalSec = (durationMs / 1_000L).coerceAtLeast(0L)
    val mins = totalSec / 60L
    val secs = totalSec % 60L
    return String.format(Locale.US, "%d:%02d", mins, secs)
}
