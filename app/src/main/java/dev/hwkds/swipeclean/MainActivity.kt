package dev.hwkds.swipeclean

import android.Manifest
import android.app.Activity
import android.app.RecoverableSecurityException
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.image.Image
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawIntoCanvas
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.res.paintResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import dev.hwkds.swipeclean.data.GalleryFilter
import dev.hwkds.swipeclean.data.GalleryMedia
import dev.hwkds.swipeclean.data.MediaType
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date
import java.util.Locale

private val Bg = Color(0xFF101114)
private val SurfaceDark = Color(0xFF1B1D22)
private val Green = Color(0xFF5BE39B)
private val Red = Color(0xFFFF6675)

private class ConsentHolder {
    var deferred: CompletableDeferred<Boolean>? = null
}

/** Programmatic SwipeClean logo: camera shutter circle with swipe arrow, green on dark navy. */
@Composable
private fun SwipeCleanLogo(size: Dp = 32.dp) {
    Image(
        painter = paintResource(id = R.drawable.ic_swipeclean_logo),
        contentDescription = "SwipeClean logo",
        modifier = Modifier.size(size),
        contentScale = ContentScale.Fit
    )
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = android.graphics.Color.rgb(16, 17, 20)
        window.navigationBarColor = android.graphics.Color.rgb(16, 17, 20)
        setContent { SwipeCleanApp() }
    }
}

@Composable
private fun SwipeCleanApp(vm: ReviewViewModel = viewModel()) {
    val context = LocalContext.current
    val activity = context as? Activity
    val state by vm.state.collectAsState()
    var hasImagePermission by remember { mutableStateOf(hasImagePermission(context)) }
    var hasVideoPermission by remember { mutableStateOf(hasVideoPermission(context)) }
    var hasPermission by remember { mutableStateOf(hasImagePermission(context)) }
    var showSettings by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var showAbout by remember { mutableStateOf(false) }
    var showExitPrompt by remember { mutableStateOf(false) }
    var deleteOutcome by remember { mutableStateOf<DeletionOutcome?>(null) }
    var deleteUris by remember { mutableStateOf<List<String>>(emptyList()) }
    var activeDeleteUris by rememberSaveable { mutableStateOf(ArrayList<String>()) }
    var hapticsEnabled by remember { mutableStateOf(true) }
    var newest by remember { mutableStateOf(true) }
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val consentHolder = remember { ConsentHolder() }

    // Recompute combined permission whenever either changes
    var combined by remember { mutableStateOf(false) }
    LaunchedEffect(hasImagePermission, hasVideoPermission) {
        combined = hasImagePermission(context) && hasVideoPermission(context)
        hasPermission = combined
    }

    fun openDeleteFlow() {
        scope.launch {
            val uris = vm.getPendingDeletes()
            if (uris.isNotEmpty()) {
                deleteUris = uris
                showDeleteConfirm = true
            }
        }
    }

    val finishDeletion: suspend (List<String>) -> Unit = { requested ->
        val outcome = vm.reconcileDeletion(requested)
        vm.refreshAfterDeletion()
        deleteOutcome = outcome
    }

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        hasImagePermission = hasImagePermission(context)
        hasVideoPermission = hasVideoPermission(context)
        if (combined) vm.load()
    }

    val deletionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val approved = result.resultCode == Activity.RESULT_OK
        val deferred = consentHolder.deferred
        if (deferred != null) {
            consentHolder.deferred = null
            deferred.complete(approved)
        } else if (approved && activeDeleteUris.isNotEmpty()) {
            val requested = activeDeleteUris.toList()
            activeDeleteUris = ArrayList()
            scope.launch { finishDeletion(requested) }
        } else {
            activeDeleteUris = ArrayList()
        }
    }

    suspend fun deleteLegacy(uris: List<String>) {
        val resolver = context.contentResolver
        for (uriString in uris) {
            val uri = Uri.parse(uriString)
            try {
                resolver.delete(uri, null, null)
            } catch (e: RecoverableSecurityException) {
                val deferred = CompletableDeferred<Boolean>()
                consentHolder.deferred = deferred
                deletionLauncher.launch(IntentSenderRequest.Builder(e.userAction.actionIntent.intentSender).build())
                val granted = deferred.await()
                if (granted) {
                    try { resolver.delete(uri, null, null) } catch (_: Exception) { }
                }
            } catch (_: Exception) { }
        }
    }

    LaunchedEffect(Unit) { if (combined) vm.load() }

    // Back press with queued media: offer to delete them before closing.
    BackHandler(enabled = combined && state.pendingCount > 0 && !showDeleteConfirm && deleteOutcome == null && !showAbout && !showExitPrompt) {
        showExitPrompt = true
    }

    MaterialTheme(colorScheme = darkColorScheme(background = Bg, surface = SurfaceDark, primary = Green)) {
        Surface(Modifier.fillMaxSize(), color = Bg) {
            Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
                Row(Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            SwipeCleanLogo(size = 24.dp)
                            Spacer(Modifier.width(8.dp))
                            Column {
                                Text("SwipeClean", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = Color.White)
                                Text(
                                    if (combined) "${state.reviewed} reviewed · ${state.remaining} remaining" else "Private gallery cleanup",
                                    color = Color.Gray,
                                    style = MaterialTheme.typography.labelMedium
                                )
                            }
                        }
                    }
                    if (combined && state.pendingCount > 0) {
                        TextButton(
                            onClick = { openDeleteFlow() },
                            colors = ButtonDefaults.textButtonColors(contentColor = Red),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Icon(Icons.Default.DeleteSweep, contentDescription = "Delete queued items", tint = Red, modifier = Modifier.size(22.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("${state.pendingCount}", color = Red, fontWeight = FontWeight.Bold)
                        }
                    }
                    Box {
                        IconButton(onClick = { showSettings = true }) { Icon(Icons.Default.Tune, "Settings", tint = Color.White) }
                        DropdownMenu(expanded = showSettings, onDismissRequest = { showSettings = false }) {
                            DropdownMenuItem(text = { Text("All media") }, onClick = { showSettings = false; vm.setFilter(GalleryFilter.ALL) })
                            DropdownMenuItem(text = { Text("Photos only") }, onClick = { showSettings = false; vm.setFilter(GalleryFilter.PHOTOS) })
                            DropdownMenuItem(text = { Text("Videos only") }, onClick = { showSettings = false; vm.setFilter(GalleryFilter.VIDEOS) })
                            DropdownMenuItem(text = { Text("Screenshots") }, onClick = { showSettings = false; vm.setFilter(GalleryFilter.SCREENSHOTS) })
                            DropdownMenuItem(text = { Text("Camera") }, onClick = { showSettings = false; vm.setFilter(GalleryFilter.CAMERA) })
                            DropdownMenuItem(text = { Text("Downloads") }, onClick = { showSettings = false; vm.setFilter(GalleryFilter.DOWNLOADS) })
                            HorizontalDivider()
                            DropdownMenuItem(text = { Text(if (newest) "Sort: newest first" else "Sort: oldest first") }, onClick = { newest = !newest; vm.setSort(newest); showSettings = false })
                            DropdownMenuItem(text = { Text(if (hapticsEnabled) "Haptics: on" else "Haptics: off") }, onClick = { hapticsEnabled = !hapticsEnabled; showSettings = false })
                            DropdownMenuItem(text = { Text("Reset review progress") }, onClick = { vm.reset(); showSettings = false })
                            DropdownMenuItem(text = { Text("About & privacy") }, onClick = { showSettings = false; showAbout = true })
                        }
                    }
                }
                if (!combined) {
                    Spacer(Modifier.weight(1f))
                    Text("Your media stays on this device.", color = Color.White, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(12.dp))
                    Text("SwipeClean needs access to your photos and videos to show them for review. It never uploads or shares them.", color = Color.Gray, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(24.dp))
                    Button(onClick = {
                        val permissions = when {
                            Build.VERSION.SDK_INT >= 34 -> arrayOf(
                                Manifest.permission.READ_MEDIA_IMAGES,
                                Manifest.permission.READ_MEDIA_VIDEO,
                                Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
                            )
                            Build.VERSION.SDK_INT >= 33 -> arrayOf(
                                Manifest.permission.READ_MEDIA_IMAGES,
                                Manifest.permission.READ_MEDIA_VIDEO
                            )
                            else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
                        }
                        permissionLauncher.launch(permissions)
                    }, modifier = Modifier.fillMaxWidth()) { Text("Allow gallery access") }
                    Spacer(Modifier.weight(1f))
                } else if (state.loading) {
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Green) }
                } else if (state.error != null) {
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { Text(state.error ?: "Error", color = Red) }
                } else if (state.index >= state.media.size) {
                    if (state.media.isEmpty()) {
                        EmptyGalleryScreen(onRefresh = { vm.load() }, modifier = Modifier.weight(1f))
                    } else {
                        SummaryScreen(
                            kept = state.kept,
                            toDelete = state.pendingCount,
                            total = state.reviewed,
                            pendingBytes = state.pendingBytes,
                            onDelete = { openDeleteFlow() },
                            onContinue = { vm.load() },
                            modifier = Modifier.weight(1f)
                        )
                    }
                } else {
                    val item = state.media[state.index]
                    Text(
                        "MEDIA ${state.index + 1} / ${state.media.size}",
                        color = Color.Gray,
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(top = 8.dp, bottom = 10.dp)
                    )
                    var dragX by remember(item.uri) { mutableFloatStateOf(0f) }
                    var dragY by remember(item.uri) { mutableFloatStateOf(0f) }
                    val animatedX by animateFloatAsState(dragX, label = "card-x")
                    val animatedY by animateFloatAsState(dragY, label = "card-y")
                    var imageScale by remember(item.uri) { mutableFloatStateOf(1f) }
                    var imageOffset by remember(item.uri) { mutableStateOf(Offset.Zero) }
                    val zoomState = rememberTransformableState { zoomChange, panChange, _ ->
                        imageScale = (imageScale * zoomChange).coerceIn(1f, 5f)
                        imageOffset = if (imageScale > 1f) imageOffset + panChange else Offset.Zero
                    }
                    val displayUri = if (item.mediaType == MediaType.VIDEO && item.thumbnailUri != null) item.thumbnailUri else item.uri
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Box(Modifier.fillMaxSize().clip(RoundedCornerShape(26.dp)).background(SurfaceDark)
                            .graphicsLayer { translationX = animatedX; translationY = animatedY; rotationZ = animatedX / 35f }
                            .pointerInput(item.uri) {
                                detectDragGestures(onDragEnd = {
                                    when {
                                        dragX > size.width * .22f -> { if (hapticsEnabled) haptic.performHapticFeedback(HapticFeedbackType.LongPress); vm.decide(true) }
                                        dragX < -size.width * .22f -> { if (hapticsEnabled) haptic.performHapticFeedback(HapticFeedbackType.LongPress); vm.decide(false) }
                                    }
                                    dragX = 0f; dragY = 0f
                                }, onDragCancel = { dragX = 0f; dragY = 0f }) { change, amount -> change.consume(); dragX += amount.x; dragY += amount.y }
                            }) {
                            AsyncImage(
                                model = displayUri,
                                contentDescription = item.displayName,
                                modifier = Modifier.fillMaxSize()
                                    .graphicsLayer { scaleX = imageScale; scaleY = imageScale; translationX = imageOffset.x; translationY = imageOffset.y }
                                    .transformable(zoomState)
                                    .pointerInput(item.uri) { detectTapGestures(onDoubleTap = {
                                        imageScale = if (imageScale > 1f) 1f else 2f
                                        if (imageScale == 1f) imageOffset = Offset.Zero
                                    }) },
                                contentScale = androidx.compose.ui.layout.ContentScale.Fit
                            )
                            // Video badge overlay
                            if (item.mediaType == MediaType.VIDEO) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.BottomEnd)
                                        .padding(12.dp)
                                        .background(Color(0xCC000000), RoundedCornerShape(8.dp))
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                    ) {
                                        Icon(Icons.Default.Videocam, null, tint = Color.White, modifier = Modifier.size(14.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text(
                                            formatDuration(item.durationMs),
                                            color = Color.White,
                                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold)
                                        )
                                    }
                                }
                            }
                            if (dragX > 35f) SwipeStamp("KEEP", Green, Modifier.align(Alignment.TopStart).padding(18.dp))
                            if (dragX < -35f) SwipeStamp("DELETE", Red, Modifier.align(Alignment.TopEnd).padding(18.dp))
                            Surface(color = Color(0x99000000), shape = RoundedCornerShape(bottomStart = 26.dp, bottomEnd = 26.dp), modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth()) {
                                Text(
                                    "${item.displayName}  ·  ${DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(item.dateAdded * 1000))}",
                                    color = Color.White,
                                    style = MaterialTheme.typography.labelMedium,
                                    modifier = Modifier.padding(14.dp),
                                    maxLines = 1
                                )
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth().padding(vertical = 18.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                        FilledIconButton(onClick = { vm.undo() }, enabled = state.kept + state.deleted > 0, colors = IconButtonDefaults.filledIconButtonColors(containerColor = SurfaceDark)) { Icon(Icons.Default.Undo, "Undo", tint = Color.White) }
                        FilledIconButton(onClick = { if (hapticsEnabled) haptic.performHapticFeedback(HapticFeedbackType.LongPress); vm.decide(false) }, colors = IconButtonDefaults.filledIconButtonColors(containerColor = Red.copy(alpha = .16f)), modifier = Modifier.size(64.dp)) { Icon(Icons.Default.Close, "Delete", tint = Red) }
                        FilledIconButton(onClick = { if (hapticsEnabled) haptic.performHapticFeedback(HapticFeedbackType.LongPress); vm.decide(true) }, colors = IconButtonDefaults.filledIconButtonColors(containerColor = Green.copy(alpha = .16f)), modifier = Modifier.size(64.dp)) { Icon(Icons.Default.Favorite, "Keep", tint = Green) }
                    }
                }
            }
        }
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("Delete ${deleteUris.size} item${if (deleteUris.size > 1) "s" else ""}?") },
            text = { Text("Android will ask you to confirm. Items are removed from your phone only after you approve the system prompt.") },
            confirmButton = {
                TextButton(onClick = {
                    showDeleteConfirm = false
                    val uris = deleteUris
                    if (uris.isEmpty()) return@TextButton
                    if (Build.VERSION.SDK_INT >= 30) {
                        try {
                            val batch = ArrayList(uris.take(2000))
                            activeDeleteUris = batch
                            val request = MediaStore.createDeleteRequest(context.contentResolver, batch.map { Uri.parse(it) })
                            deletionLauncher.launch(IntentSenderRequest.Builder(request.intentSender).build())
                        } catch (_: Exception) {
                            activeDeleteUris = ArrayList()
                            deleteOutcome = DeletionOutcome(0, 0, uris.size)
                        }
                    } else {
                        scope.launch {
                            deleteLegacy(uris)
                            finishDeletion(uris)
                        }
                    }
                }) { Text("Continue") }
            },
            dismissButton = { TextButton(onClick = { showDeleteConfirm = false }) { Text("Cancel") } }
        )
    }

    deleteOutcome?.let { outcome ->
        AlertDialog(
            onDismissRequest = { deleteOutcome = null },
            title = {
                Text(
                    when {
                        outcome.deletedCount > 0 -> "Deleted ${outcome.deletedCount} item${if (outcome.deletedCount > 1) "s" else ""}"
                        else -> "Nothing was deleted"
                    }
                )
            },
            text = {
                val lines = buildList {
                    if (outcome.deletedCount > 0) add("Android confirmed deletion. ${formatBytes(outcome.deletedBytes)} freed.")
                    if (outcome.failedCount > 0) add("${outcome.failedCount} item${if (outcome.failedCount > 1) "s" else ""} could not be deleted and stay in your queue.")
                }
                Text(lines.joinToString("\n"))
            },
            confirmButton = { TextButton(onClick = { deleteOutcome = null }) { Text("OK") } }
        )
    }

    if (showExitPrompt) {
        AlertDialog(
            onDismissRequest = { showExitPrompt = false },
            title = { Text("Delete ${state.pendingCount} queued item${if (state.pendingCount > 1) "s" else ""} before closing?") },
            text = { Text("These items are still on your phone. SwipeClean can ask Android to delete them now; otherwise they stay queued for next time.") },
            confirmButton = { TextButton(onClick = { showExitPrompt = false; openDeleteFlow() }) { Text("Delete now") } },
            dismissButton = {
                Row {
                    TextButton(onClick = { showExitPrompt = false }) { Text("Cancel") }
                    TextButton(onClick = { showExitPrompt = false; activity?.finish() }) { Text("Close app") }
                }
            }
        )
    }

    if (showAbout) {
        AlertDialog(
            onDismissRequest = { showAbout = false },
            title = { Text("SwipeClean") },
            text = { Text("Your review decisions and deletion queue are stored locally. Media is never uploaded. Android controls final deletion approval.") },
            confirmButton = { TextButton(onClick = { showAbout = false }) { Text("OK") } }
        )
    }
}

@Composable private fun SwipeStamp(label: String, color: Color, modifier: Modifier = Modifier) {
    Surface(modifier, color = color.copy(alpha = .18f), shape = RoundedCornerShape(10.dp), border = androidx.compose.foundation.BorderStroke(2.dp, color)) {
        Text(label, color = color, fontWeight = FontWeight.ExtraBold, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp))
    }
}

@Composable private fun SummaryScreen(
    kept: Int,
    toDelete: Int,
    total: Int,
    pendingBytes: Long,
    onDelete: () -> Unit,
    onContinue: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(Icons.Default.CheckCircle, null, tint = Green, modifier = Modifier.size(56.dp))
        Spacer(Modifier.height(18.dp))
        Text("Review complete", color = Color.White, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Text("You reviewed $total items", color = Color.Gray, modifier = Modifier.padding(top = 8.dp))
        Spacer(Modifier.height(28.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            SummaryTile("KEPT", kept.toString(), Green, Modifier.weight(1f))
            SummaryTile("TO DELETE", toDelete.toString(), Red, Modifier.weight(1f))
        }
        Text("Potential space: ${formatBytes(pendingBytes)}", color = Color.Gray, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 14.dp))
        Spacer(Modifier.height(24.dp))
        Button(onClick = onDelete, enabled = toDelete > 0, modifier = Modifier.fillMaxWidth()) { Icon(Icons.Default.Delete, null); Spacer(Modifier.width(8.dp)); Text("Delete $toDelete item${if (toDelete > 1) "s" else ""}") }
        OutlinedButton(onClick = onContinue, modifier = Modifier.fillMaxWidth()) { Text("Refresh gallery") }
        Text("Items are only deleted after you approve Android's confirmation.", color = Color.Gray, style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 10.dp))
    }
}

@Composable private fun EmptyGalleryScreen(onRefresh: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(Icons.Default.PhotoLibrary, null, tint = Green, modifier = Modifier.size(56.dp))
        Spacer(Modifier.height(16.dp))
        Text("No media found", color = Color.White, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Text("Try another gallery category or refresh your library.", color = Color.Gray, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 8.dp))
        Spacer(Modifier.height(20.dp))
        OutlinedButton(onClick = onRefresh) { Text("Refresh gallery") }
    }
}

private fun plural(count: Int, word: String): String = if (count == 1) word else word + "s"

private fun formatBytes(bytes: Long): String = when {
    bytes < 1024L -> "$bytes B"
    bytes < 1024L * 1024L -> "%.1f KB".format(bytes / 1024.0)
    bytes < 1024L * 1024L * 1024L -> "%.1f MB".format(bytes / (1024.0 * 1024.0))
    else -> "%.2f GB".format(bytes / (1024.0 * 1024.0 * 1024.0))
}

private fun formatDuration(ms: Long): String {
    val totalSeconds = ms / 1000
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return String.format(Locale.getDefault(), "%d:%02d", minutes, seconds)
}

@Composable private fun SummaryTile(label: String, value: String, color: Color, modifier: Modifier = Modifier) {
    Column(modifier.clip(RoundedCornerShape(18.dp)).background(SurfaceDark).padding(18.dp)) {
        Text(label, color = color, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
        Text(value, color = Color.White, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
    }
}

internal fun hasImagePermission(context: android.content.Context): Boolean = when {
    Build.VERSION.SDK_INT >= 34 ->
        context.checkSelfPermission(Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED ||
            context.checkSelfPermission(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) == PackageManager.PERMISSION_GRANTED
    Build.VERSION.SDK_INT >= 33 -> context.checkSelfPermission(Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED
    else -> context.checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
}

internal fun hasVideoPermission(context: android.content.Context): Boolean = when {
    Build.VERSION.SDK_INT >= 34 ->
        context.checkSelfPermission(Manifest.permission.READ_MEDIA_VIDEO) == PackageManager.PERMISSION_GRANTED ||
            context.checkSelfPermission(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) == PackageManager.PERMISSION_GRANTED
    Build.VERSION.SDK_INT >= 33 -> context.checkSelfPermission(Manifest.permission.READ_MEDIA_VIDEO) == PackageManager.PERMISSION_GRANTED
    else -> context.checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
}
