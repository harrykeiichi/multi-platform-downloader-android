package com.local.multiplatformdownloader.feature.tasks

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil.compose.SubcomposeAsyncImage
import com.local.multiplatformdownloader.core.download.mediaCategory
import com.local.multiplatformdownloader.core.download.mediaMimeType
import java.io.File
import kotlinx.coroutines.delay

// 對外只分享 Android content URI，唔直接公開 file URI。
internal fun localExternalUri(context: Context, uri: Uri): Uri =
    if (uri.scheme == "file") FileProvider.getUriForFile(context, "${context.packageName}.share-files",
        File(requireNotNull(uri.path))) else uri

internal fun openLocalFileExternally(context: Context, item: ManagedFileItem): Boolean = runCatching {
    val uri = localExternalUri(context, item.uri)
    context.startActivity(Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, mediaMimeType(item.output.displayName, item.output.mimeType))
        clipData = ClipData.newRawUri("Local file", uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    })
}.isSuccess

internal fun shareLocalFiles(context: Context, items: List<ManagedFileItem>): Boolean = runCatching {
    val files = items.map {
        ShareableFile(localExternalUri(context, it.uri), it.output.displayName,
            mediaMimeType(it.output.displayName, it.output.mimeType), it.output.sizeBytes)
    }
    val intent = buildFileShareIntent(files) ?: error("Cannot share these files together")
    context.startActivity(buildFileShareChooser(intent))
}.isSuccess

// 預覽用全屏對話框，關閉後原本清單、資料夾及捲動位置都保留。
@Composable
internal fun LocalFilePreview(item: ManagedFileItem, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val category = mediaCategory(mediaMimeType(item.output.displayName, item.output.mimeType))
    var externalError by remember(item.uri) { mutableStateOf(false) }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().systemBarsPadding()) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onDismiss) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                    Text(item.output.displayName, modifier = Modifier.weight(1f), maxLines = 1,
                        overflow = TextOverflow.Ellipsis)
                    TextButton(onClick = { externalError = !openLocalFileExternally(context, item) }) {
                        Text("Open with")
                    }
                }
                if (externalError) Text("No app could open this file.", Modifier.padding(12.dp))
                when (category) {
                    "image" -> SubcomposeAsyncImage(
                        model = item.uri,
                        contentDescription = item.output.displayName,
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        contentScale = ContentScale.Fit,
                        loading = { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() } },
                        error = { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("Image could not be opened.") } },
                    )
                    "video", "audio" -> LocalMediaPlayer(item.uri, category == "video", Modifier.weight(1f))
                    else -> Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                        Text("Use Open with to view this file.")
                    }
                }
            }
        }
    }
}

@Composable
private fun LocalMediaPlayer(uri: Uri, video: Boolean, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val player = remember(uri) { ExoPlayer.Builder(context.applicationContext).build() }
    var playing by remember(uri) { mutableStateOf(false) }
    var position by remember(uri) { mutableStateOf(0L) }
    var duration by remember(uri) { mutableStateOf(0L) }
    var failed by remember(uri) { mutableStateOf(false) }
    // 離開畫面或 App 進入背景時停止播放；釋放播放器資源。
    DisposableEffect(player, lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) player.pause()
        }
        lifecycle.addObserver(observer)
        player.setMediaItem(MediaItem.fromUri(uri))
        player.prepare()
        onDispose {
            lifecycle.removeObserver(observer)
            player.release()
        }
    }
    LaunchedEffect(player) {
        while (true) {
            playing = player.isPlaying
            position = player.currentPosition.coerceAtLeast(0L)
            duration = player.duration.coerceAtLeast(0L)
            failed = player.playerError != null
            delay(300)
        }
    }
    Column(modifier.fillMaxWidth().padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        if (video) Box(Modifier.fillMaxWidth().weight(1f)) { VideoPlayerSurface(player) }
        else Spacer(Modifier.weight(1f))
        if (failed) Text("Media could not be played.")
        Slider(
            value = if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f,
            onValueChange = { player.seekTo((duration * it).toLong()) },
            enabled = duration > 0 && !failed,
        )
        Text("${formatPlaybackTime(position)} / ${formatPlaybackTime(duration)}")
        Button(onClick = {
            if (playing) player.pause() else {
                if (player.playbackState == Player.STATE_ENDED) player.seekTo(0)
                player.play()
            }
        }, enabled = !failed) { Text(if (playing) "Pause" else "Play") }
    }
}
