package com.openauto.dash.companion

import android.content.Intent
import android.net.Uri
import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Traffic
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Home's way into Road watch while the car is linked: the camera one tap
 * away, and whether the vehicle finder is there; the rest is on its tab.
 */
@Composable
internal fun RoadWatchStartCard() {
    val context = LocalContext.current
    val model by RoadModel.state.collectAsState()
    LaunchedEffect(Unit) { RoadModel.check(context) }
    val ready = model == ModelDownload.State.Ready
    Panel {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            CardHeading(Icons.Filled.Traffic, stringResource(R.string.road_title), stringResource(R.string.road_home_detail), CompanionColors.Teal)
            ExperimentalMark()
            Button(onClick = { RoadWatchActivity.open(context) }, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                Icon(Icons.Filled.Videocam, contentDescription = null, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.road_start))
            }
            Text(
                stringResource(if (ready) R.string.road_finder_ready else R.string.road_model_none),
                style = MaterialTheme.typography.bodySmall, color = if (ready) CompanionColors.Teal else CompanionColors.Muted
            )
        }
    }
}

/**
 * Road watch on its tab: what it does, the vehicle finder to fetch once
 * ([RoadModel]), the road recorder's switch ([RoadClips]), and the button
 * that opens the camera ([RoadWatchActivity]). Both are experimental, and
 * say so.
 */
@Composable
internal fun RoadWatchCard(connected: Boolean) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val model by RoadModel.state.collectAsState()
    val recording by RoadClips.enabled.collectAsState()
    val fetching by ClipServer.on.collectAsState()
    val upload by ClipUpload.server.collectAsState()
    val uploadError by ClipUpload.error.collectAsState()
    // Road watch tried on a video file, at a desk: the same screen, the video in place of the camera.
    val pickVideo = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) RoadWatchActivity.open(context, uri)
    }
    LaunchedEffect(Unit) {
        RoadModel.check(context)
        // Reads every clip's notes: not on the main thread.
        withContext(Dispatchers.IO) { RoadClips.load(context) }
        RoadModel.upgrade(context)
        ClipServer.load(context)
        ClipUpload.load(context)
    }
    val clips by RoadClips.clips.collectAsState()
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // Starting it: what it does and the one button that matters, with nothing else around it.
        Panel {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                ExperimentalMark()
                Text(stringResource(R.string.road_detail), style = MaterialTheme.typography.bodyMedium, color = CompanionColors.Muted)
                Button(onClick = { RoadWatchActivity.open(context) }, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                    Icon(Icons.Filled.Videocam, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.road_start))
                }
                when (val m = model) {
                    ModelDownload.State.Ready -> Unit
                    is ModelDownload.State.Getting -> LinearProgressIndicator(progress = { m.done }, modifier = Modifier.fillMaxWidth())
                    ModelDownload.State.Failed -> Text(stringResource(R.string.road_model_failed), style = MaterialTheme.typography.bodySmall, color = CompanionColors.Amber)
                    ModelDownload.State.Missing -> Text(stringResource(R.string.road_model_none), style = MaterialTheme.typography.bodySmall, color = CompanionColors.Muted)
                }
                if (model == ModelDownload.State.Missing || model == ModelDownload.State.Failed) {
                    OutlinedButton(onClick = { scope.launch { RoadModel.get(context) } }, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(if (model == ModelDownload.State.Failed) R.string.road_model_retry else R.string.road_model_get))
                    }
                }
                Text(stringResource(R.string.road_note), style = MaterialTheme.typography.bodySmall, color = CompanionColors.Muted)
            }
        }

        // Trying it with no car: the camera on a road video playing on a screen, or a video file. How, only when asked.
        Panel {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PanelTitle(stringResource(R.string.road_try_title))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { RoadWatchActivity.open(context, test = true) }, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.road_test_desk)) }
                    OutlinedButton(onClick = { pickVideo.launch("video/*") }, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.road_test_video)) }
                }
                var how by rememberSaveable { mutableStateOf(false) }
                TextButton(onClick = { how = !how }, contentPadding = PaddingValues(horizontal = 0.dp)) {
                    Text(stringResource(R.string.status_details), style = MaterialTheme.typography.labelLarge)
                    Icon(if (how) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, contentDescription = null, modifier = Modifier.size(18.dp))
                }
                if (how) Text(stringResource(R.string.road_test_hint), style = MaterialTheme.typography.bodySmall, color = CompanionColors.Muted)
            }
        }

        // A Snapdragon's AI chip: YOLOX-S for it is in the app; the bigger YOLOX-M fetched only if the driver wants it.
        if (android.os.Build.VERSION.SDK_INT >= 31 && android.os.Build.SOC_MANUFACTURER == "QTI") {
            Panel {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    PanelTitle(stringResource(R.string.road_npu_title))
                    Text(stringResource(R.string.road_npu_detail), style = MaterialTheme.typography.bodySmall, color = CompanionColors.Muted)
                    HorizontalDivider(color = CompanionColors.Muted.copy(alpha = 0.2f))
                    NpuFinder(YoloxMModel, stringResource(R.string.road_yolox_m), stringResource(R.string.road_yolox_m_detail))
                }
            }
        }

        // The road recorder: its switch, and what the driver should know before turning it on.
        Panel {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SwitchRow(stringResource(R.string.rec_title), stringResource(R.string.rec_detail), recording) { RoadClips.setEnabled(context, it) }
                Text(stringResource(R.string.rec_legal), style = MaterialTheme.typography.bodySmall, color = CompanionColors.Muted)
            }
        }

        // Where clips go besides this phone: of no use until the recorder is on or has kept one.
        if (recording || clips.isNotEmpty()) Panel {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                // The driver's own computer fetching the clips over Tailscale ([ClipServer]).
                SwitchRow(stringResource(R.string.rec_fetch_title), stringResource(R.string.rec_fetch_detail), fetching) { ClipServer.setOn(context, it) }
                if (fetching) {
                    val address = ClipServer.address()
                    if (address == null) {
                        Text(stringResource(R.string.rec_fetch_no_tailscale), style = MaterialTheme.typography.bodySmall, color = CompanionColors.Amber)
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(address, style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace), color = CompanionColors.Muted, modifier = Modifier.weight(1f))
                            // Handed on as text, to reach the computer by mail, a note or Quick Share.
                            IconButton(onClick = {
                                val send = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, address) }
                                runCatching { context.startActivity(Intent.createChooser(send, null)) }
                            }) {
                                Icon(Icons.Filled.Share, contentDescription = stringResource(R.string.rec_share), tint = CompanionColors.Blue)
                            }
                        }
                    }
                }
                HorizontalDivider(color = CompanionColors.Muted.copy(alpha = 0.2f))

                // Each kept clip sent to the driver's own WebDAV server, like a security camera ([ClipUpload]).
                SwitchRow(stringResource(R.string.rec_upload_title), stringResource(R.string.rec_upload_detail), upload.on) { ClipUpload.save(context, upload.copy(on = it)) }
                if (upload.on) {
                    OutlinedTextField(
                        value = upload.url, onValueChange = { ClipUpload.save(context, upload.copy(url = it)) },
                        label = { Text(stringResource(R.string.rec_upload_url)) }, singleLine = true, modifier = Modifier.fillMaxWidth()
                    )
                    if (upload.url.isNotBlank() && !ClipUpload.allowed(upload.url)) {
                        Text(stringResource(R.string.rec_upload_bad_url), style = MaterialTheme.typography.bodySmall, color = CompanionColors.Amber)
                    }
                    OutlinedTextField(
                        value = upload.user, onValueChange = { ClipUpload.save(context, upload.copy(user = it)) },
                        label = { Text(stringResource(R.string.rec_upload_user)) }, singleLine = true, modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = upload.password, onValueChange = { ClipUpload.save(context, upload.copy(password = it)) },
                        label = { Text(stringResource(R.string.rec_upload_password)) }, singleLine = true,
                        visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth()
                    )
                    uploadError?.let { Text(stringResource(R.string.rec_upload_failed, it), style = MaterialTheme.typography.bodySmall, color = CompanionColors.Amber) }
                }
            }
        }
    }
}

/** The name of one of the tab's cards. */
@Composable
private fun PanelTitle(text: String) = Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)

/** A setting with its switch: what it is, what it does, on or off. The switch is read out by the setting's name. */
@Composable
private fun SwitchRow(title: String, detail: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            PanelTitle(title)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = CompanionColors.Muted)
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onChange, modifier = Modifier.semantics { contentDescription = title })
    }
}

/**
 * Road watch is still a trial: it says "Experimental", and the screen doesn't
 * dim by itself, so the driver sees what it sees. Off once it has proved itself.
 */
internal const val ROAD_WATCH_EXPERIMENTAL = true

/** "Experimental", so nobody takes it for a safety system. */
@Composable
internal fun ExperimentalMark() {
    if (!ROAD_WATCH_EXPERIMENTAL) return
    Text(
        stringResource(R.string.road_experimental),
        color = CompanionColors.Amber, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold,
        modifier = Modifier.background(CompanionColors.Amber.copy(alpha = 0.14f), RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 3.dp)
    )
}

/** The clips the road recorder kept: when, why, how long; share, its notes, delete. */
@Composable
internal fun ClipsCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val clips by RoadClips.clips.collectAsState()
    val recording by RoadClips.enabled.collectAsState()
    if (clips.isEmpty() && !recording) return
    // A clip is gone for good, and may be the one an insurer wants: asked once before it goes.
    var doomed by remember { mutableStateOf<Long?>(null) }
    clips.firstOrNull { it.at == doomed }?.let { clip ->
        AlertDialog(
            onDismissRequest = { doomed = null },
            title = { Text(DateUtils.formatDateTime(context, clip.at, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH)) },
            text = { Text(stringResource(triggerLabel(clip.trigger)) + " · " + stringResource(R.string.rec_length, (clip.durationMs / 1000).toInt(), (clip.bytes / (1024 * 1024)).toInt())) },
            confirmButton = {
                TextButton(onClick = { doomed = null; scope.launch(Dispatchers.IO) { RoadClips.delete(context, clip) } }) { Text(stringResource(R.string.rec_delete), color = CompanionColors.Red) }
            },
            dismissButton = { TextButton(onClick = { doomed = null }) { Text(stringResource(R.string.cancel)) } }
        )
    }
    Panel {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            PanelTitle(stringResource(R.string.rec_clips_title))
            if (clips.isEmpty()) {
                Text(stringResource(R.string.rec_no_clips), style = MaterialTheme.typography.bodySmall, color = CompanionColors.Muted)
            }
            clips.take(SHOWN).forEach { clip ->
                // A tap plays the clip; Share hands the video and its notes over together.
                Row(Modifier.fillMaxWidth().clickable { play(context, clip.video) }, verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            DateUtils.formatDateTime(context, clip.at, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH),
                            style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            stringResource(triggerLabel(clip.trigger)) + " · " + stringResource(R.string.rec_length, (clip.durationMs / 1000).toInt(), (clip.bytes / (1024 * 1024)).toInt()) +
                                (if (clip.uploaded) " · " + stringResource(R.string.rec_uploaded) else ""),
                            style = MaterialTheme.typography.bodySmall, color = CompanionColors.Muted
                        )
                    }
                    IconButton(onClick = { share(context, listOf(clip.video, clip.notes, clip.road)) }) {
                        Icon(Icons.Filled.Share, contentDescription = stringResource(R.string.rec_share), tint = CompanionColors.Blue)
                    }
                    IconButton(onClick = { doomed = clip.at }) {
                        Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.rec_delete), tint = CompanionColors.Muted)
                    }
                }
            }
        }
    }
}

private const val SHOWN = 10

private fun triggerLabel(trigger: String): Int = when (trigger) {
    "impact" -> R.string.rec_trigger_impact
    "brake" -> R.string.rec_trigger_brake
    "collision" -> R.string.rec_trigger_collision
    "hazard" -> R.string.rec_trigger_hazard
    else -> R.string.rec_trigger_button
}

private fun uriOf(context: android.content.Context, file: File): Uri =
    FileProvider.getUriForFile(context, "${context.packageName}.logs", file)

/** The clip and its notes in one go: what an insurer or a garage wants together. */
private fun share(context: android.content.Context, files: List<File>) {
    val uris = ArrayList(files.filter { it.exists() }.map { uriOf(context, it) })
    if (uris.isEmpty()) return
    val send = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
        type = "*/*"
        putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    runCatching { context.startActivity(Intent.createChooser(send, null)) }
}

private fun play(context: android.content.Context, video: File) {
    if (!video.exists()) return
    val view = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uriOf(context, video), "video/mp4")
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    runCatching { context.startActivity(view) }
}

/** One of the NPU's finders: fetch it, watch it come, or take it off the phone. Road watch uses the best one there. */
@Composable
private fun NpuFinder(model: ModelDownload, label: String, detail: String) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by model.state.collectAsState()
    LaunchedEffect(model) { model.check(context) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f, fill = false))
                // On the phone already: a tick says so, where "Remove" alone left it to be guessed.
                if (state == ModelDownload.State.Ready) Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = CompanionColors.Teal, modifier = Modifier.padding(start = 6.dp).size(16.dp))
            }
            Text(detail, style = MaterialTheme.typography.bodySmall, color = CompanionColors.Muted)
            when (val m = state) {
                is ModelDownload.State.Getting -> LinearProgressIndicator(progress = { m.done }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
                ModelDownload.State.Failed -> Text(stringResource(R.string.road_model_failed), style = MaterialTheme.typography.bodySmall, color = CompanionColors.Amber)
                else -> Unit
            }
        }
        Spacer(Modifier.width(8.dp))
        when (state) {
            ModelDownload.State.Ready -> TextButton(onClick = { model.delete(context) }) { Text(stringResource(R.string.road_npu_remove)) }
            is ModelDownload.State.Getting -> Unit
            else -> OutlinedButton(onClick = { scope.launch { model.get(context) } }) { Text(stringResource(R.string.road_npu_get)) }
        }
    }
}
