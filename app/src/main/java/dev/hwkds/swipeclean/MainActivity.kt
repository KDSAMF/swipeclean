package dev.hwkds.swipeclean

import android.Manifest
import android.app.Activity
import android.app.RecoverableSecurityException
import android.content.pm.PackageManager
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import dev.hwkds.swipeclean.data.GalleryFilter
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

private val Bg = Color(0xFF101114)
private val SurfaceDark = Color(0xFF1B1D22)
private val Green = Color(0xFF5BE39B)
private val Red = Color(0xFFFF6675)

private class ConsentHolder {
    var deferred: CompletableDeferred<Boolean>? = null
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = android.graphics.Color.rgb(16,17,20)
        window.navigationBarColor = android.graphics.Color.rgb(16,17,20)
        setContent { SwipeCleanApp() }
    }
}

@Composable
private fun SwipeCleanApp(vm: ReviewViewModel = viewModel()) {
    val context = LocalContext.current
    val activity = context as? Activity
    val state by vm.state.collectAsState()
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
        hasPermission = hasImagePermission(context)
        if (hasPermission) vm.load()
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

    // Android 10 only: deleting other apps' photos requires a per-photo system consent dialog.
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

    LaunchedEffect(Unit) { if (hasPermission) vm.load() }

    // Back press with queued photos: offer to delete them before closing.
    BackHandler(enabled = hasPermission && state.pendingCount > 0 && !showDeleteConfirm && deleteOutcome == null && !showAbout && !showExitPrompt) {
        showExitPrompt = true
    }

    MaterialTheme(colorScheme = darkColorScheme(background = Bg, surface = SurfaceDark, primary = Green)) {
        Surface(Modifier.fillMaxSize(), color = Bg) {
            Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
                Row(Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("SwipeClean", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = Color.White)
                        Text(if (hasPermission) "${state.reviewed} reviewed · ${state.remaining} remaining" else "Private gallery cleanup", color = Color.Gray, style = MaterialTheme.typography.labelMedium)
                    }
                    if (hasPermission && state.pendingCount > 0) {
                        TextButton(
                            onClick = { openDeleteFlow() },
                            colors = ButtonDefaults.textButtonColors(contentColor = Red),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Icon(Icons.Default.DeleteSweep, contentDescription = "Delete queued photos", tint = Red, modifier = Modifier.size(22.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("${state.pendingCount}", color = Red, fontWeight = FontWeight.Bold)
                        }
                    }
                    Box {
                        IconButton(onClick = { showSettings = true }) { Icon(Icons.Default.Tune, "Settings", tint = Color.White) }
                        DropdownMenu(expanded = showSettings, onDismissRequest = { showSettings = false }) {
                            DropdownMenuItem(text = { Text("All photos") }, onClick = { showSettings = false; vm.setFilter(GalleryFilter.ALL) })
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
                if (!hasPermission) {
                    Spacer(Modifier.weight(1f))
                    Text("Your photos stay on this device.", color = Color.White, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(12.dp))
                    Text("SwipeClean needs access to your gallery to show photos for review. It never uploads or shares them.", color = Color.Gray, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(24.dp))
                    Button(onClick = {
                        val permissions = when {
                            Build.VERSION.SDK_INT >= 34 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
                            Build.VERSION.SDK_INT >= 33 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES)
                            else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
                        }
                        permissionLauncher.launch(permissions)
                    }, modifier = Modifier.fillMaxWidth()) { Text("Allow gallery access") }
                    Spacer(Modifier.weight(1f))
                } else if (state.loading) {
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Green) }
                } else if (state.error != null) {
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { Text(state.error ?: "Error", color = Red) }
                } else if (state.index >= state.photos.size) {
                    if (state.photos.isEmpty()) {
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
                    val photo = state.photos[state.index]
                    Text("PHOTO ${state.index + 1} / ${state.photos.size}", color = Color.Gray, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 8.dp, bottom = 10.dp))
                    var dragX by remember(photo.uri) { mutableFloatStateOf(0f) }
                    var dragY by remember(photo.uri) { mutableFloatStateOf(0f) }
                    val animatedX by animateFloatAsState(dragX, label = "card-x")
                    val animatedY by animateFloatAsState(dragY, label = "card-y")
                    var imageScale by remember(photo.uri) { mutableFloatStateOf(1f) }
                    var imageOffset by remember(photo.uri) { mutableStateOf(Offset.Zero) }
                    val zoomState = rememberTransformableState { zoomChange, panChange, _ ->
                        imageScale = (imageScale * zoomChange).coerceIn(1f, 5f)
                        imageOffset = if (imageScale > 1f) imageOffset + panChange else Offset.Zero
                    }
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Box(Modifier.fillMaxSize().clip(RoundedCornerShape(26.dp)).background(SurfaceDark)
                            .graphicsLayer { translationX = animatedX; translationY = animatedY; rotationZ = animatedX / 35f }
                            .pointerInput(photo.uri) {
                                detectDragGestures(onDragEnd = {
                                    when {
                                        dragX > size.width * .22f -> { if (hapticsEnabled) haptic.performHapticFeedback(HapticFeedbackType.LongPress); vm.decide(true) }
                                        dragX < -size.width * .22f -> { if (hapticsEnabled) haptic.performHapticFeedback(HapticFeedbackType.LongPress); vm.decide(false) }
                                    }
                                    dragX = 0f; dragY = 0f
                                }, onDragCancel = { dragX = 0f; dragY = 0f }) { change, amount -> change.consume(); dragX += amount.x; dragY += amount.y }
                            }) {
                            AsyncImage(model = photo.uri, contentDescription = photo.displayName,
                                modifier = Modifier.fillMaxSize()
                                    .graphicsLayer { scaleX = imageScale; scaleY = imageScale; translationX = imageOffset.x; translationY = imageOffset.y }
                                    .transformable(zoomState)
                                    .pointerInput(photo.uri) { detectTapGestures(onDoubleTap = {
                                        imageScale = if (imageScale > 1f) 1f else 2f
                                        if (imageScale == 1f) imageOffset = Offset.Zero
                                    }) },
                                contentScale = androidx.compose.ui.layout.ContentScale.Fit)
                            if (dragX > 35f) SwipeStamp("KEEP", Green, Modifier.align(Alignment.TopStart).padding(18.dp))
                            if (dragX < -35f) SwipeStamp("DELETE", Red, Modifier.align(Alignment.TopEnd).padding(18.dp))
                            Surface(color = Color(0x99000000), shape = RoundedCornerShape(bottomStart = 26.dp, bottomEnd = 26.dp), modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth()) {
                                Text("${photo.displayName}  ·  ${DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(photo.dateAdded * 1000))}", color = Color.White, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(14.dp), maxLines = 1)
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
            title = { Text("Delete ${deleteUris.size} ${plural(deleteUris.size, "photo")}?") },
            text = { Text("Android will ask you to confirm. Photos are removed from your phone only after you approve the system prompt.") },
            confirmButton = {
                TextButton(onClick = {
                    showDeleteConfirm = false
                    val uris = deleteUris
                    if (uris.isEmpty()) return@TextButton
                    if (Build.VERSION.SDK_INT >= 30) {
                        try {
                            // Android caps one createDeleteRequest call at 2,000 items; the rest stays queued.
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
                        outcome.deletedCount > 0 -> "Deleted ${outcome.deletedCount} ${plural(outcome.deletedCount, "photo")}"
                        else -> "Nothing was deleted"
                    }
                )
            },
            text = {
                val lines = buildList {
                    if (outcome.deletedCount > 0) add("Android confirmed deletion. ${formatBytes(outcome.deletedBytes)} freed.")
                    if (outcome.failedCount > 0) add("${outcome.failedCount} ${plural(outcome.failedCount, "photo")} could not be deleted and ${if (outcome.failedCount == 1) "stays" else "stay"} in your queue.")
                }
                Text(lines.joinToString("\n"))
            },
            confirmButton = { TextButton(onClick = { deleteOutcome = null }) { Text("OK") } }
        )
    }

    if (showExitPrompt) {
        AlertDialog(
            onDismissRequest = { showExitPrompt = false },
            title = { Text("Delete ${state.pendingCount} queued ${plural(state.pendingCount, "photo")} before closing?") },
            text = { Text("These photos are still on your phone. SwipeClean can ask Android to delete them now; otherwise they stay queued for next time.") },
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
            text = { Text("Your review decisions and deletion queue are stored locally. Photos are never uploaded. Android controls final deletion approval.") },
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
        Text("You reviewed $total photos", color = Color.Gray, modifier = Modifier.padding(top = 8.dp))
        Spacer(Modifier.height(28.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            SummaryTile("KEPT", kept.toString(), Green, Modifier.weight(1f))
            SummaryTile("TO DELETE", toDelete.toString(), Red, Modifier.weight(1f))
        }
        Text("Potential space: ${formatBytes(pendingBytes)}", color = Color.Gray, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 14.dp))
        Spacer(Modifier.height(24.dp))
        Button(onClick = onDelete, enabled = toDelete > 0, modifier = Modifier.fillMaxWidth()) { Icon(Icons.Default.Delete, null); Spacer(Modifier.width(8.dp)); Text("Delete $toDelete ${plural(toDelete, "photo")}") }
        OutlinedButton(onClick = onContinue, modifier = Modifier.fillMaxWidth()) { Text("Refresh gallery") }
        Text("Photos are only deleted after you approve Android's confirmation.", color = Color.Gray, style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 10.dp))
    }
}

@Composable private fun EmptyGalleryScreen(onRefresh: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(Icons.Default.PhotoLibrary, null, tint = Green, modifier = Modifier.size(56.dp))
        Spacer(Modifier.height(16.dp))
        Text("No photos found", color = Color.White, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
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

@Composable private fun SummaryTile(label: String, value: String, color: Color, modifier: Modifier = Modifier) {
    Column(modifier.clip(RoundedCornerShape(18.dp)).background(SurfaceDark).padding(18.dp)) {
        Text(label, color = color, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
        Text(value, color = Color.White, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
    }
}

internal fun hasImagePermission(context: android.content.Context): Boolean = when {
    Build.VERSION.SDK_INT >= 34 -> context.checkSelfPermission(Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED || context.checkSelfPermission(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) == PackageManager.PERMISSION_GRANTED
    Build.VERSION.SDK_INT >= 33 -> context.checkSelfPermission(Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED
    else -> context.checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
}
