package com.personal.lumora.ui

import android.content.res.Configuration
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.media3.common.C as MC
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.personal.lumora.MainActivity
import com.personal.lumora.data.Course
import com.personal.lumora.data.Lecture
import com.personal.lumora.data.Scanner
import com.personal.lumora.data.Store
import com.personal.lumora.data.SyncClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val SPEEDS = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)

@Composable
fun CourseScreen(root: String, onBack: () -> Unit) {
    val course by produceState<Course?>(null, root) {
        value = withContext(Dispatchers.IO) { Scanner.scan(root) }
    }
    val c = course
    if (c == null) {
        Box(Modifier.fillMaxSize().background(C.Bg), Alignment.Center) { CircularProgressIndicator(color = C.Lavender) }
        return
    }
    if (c.lectures.isEmpty()) {
        Box(Modifier.fillMaxSize().background(C.Bg), Alignment.Center) { Text("No videos in this folder", color = Color.White) }
        return
    }
    CoursePlayer(c, onBack)
}

private fun fmt(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

private fun durText(ms: Long?): String = if (ms == null || ms <= 0) "Video" else "Video - %02d:%02d mins".format(ms / 60000, ms / 1000 % 60)

private fun totalText(ms: Long): String {
    val m = (ms / 60000).toInt()
    return if (m >= 60) "${m / 60}hr ${m % 60}min" else "${m}min"
}

@OptIn(UnstableApi::class)
@Composable
private fun CoursePlayer(course: Course, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val activity = ctx as MainActivity
    val scope = rememberCoroutineScope()
    val state = remember { Store.stateFor(course.root) }
    val rev by Store.rev   // recompose on progress / sync changes

    val player = remember {
        ExoPlayer.Builder(ctx).setSeekBackIncrementMs(15_000).setSeekForwardIncrementMs(15_000).build()
    }

    var current by remember {
        mutableStateOf(
            course.lectures.firstOrNull { it.id == state.last }
                ?: course.lectures.firstOrNull { state.completed[it.id] != true }
                ?: course.lectures.first()
        )
    }
    var isPlaying by remember { mutableStateOf(false) }
    var position by remember { mutableLongStateOf(0L) }
    var duration by remember { mutableLongStateOf(0L) }
    var buffered by remember { mutableLongStateOf(0L) }
    var controlsVisible by remember { mutableStateOf(true) }
    var interaction by remember { mutableIntStateOf(0) }    // bump to reset auto-hide
    var fullscreen by rememberSaveable { mutableStateOf(false) }
    var speed by remember { mutableFloatStateOf(Store.data.speed) }
    var autoplay by remember { mutableStateOf(Store.data.autoplay) }
    var captions by remember { mutableStateOf(Store.data.captions) }
    var showSpeed by remember { mutableStateOf(false) }
    var upNext by remember { mutableStateOf<Lecture?>(null) }
    var countdown by remember { mutableIntStateOf(5) }
    val inPip by activity.inPip

    fun savePosition() {
        val p = player.currentPosition
        if (p > 0) state.positions[current.id] = p
        Store.save()
    }

    fun load(lecture: Lecture, play: Boolean) {
        if (lecture !== current) savePosition()
        upNext = null
        current = lecture
        state.last = lecture.id
        Store.save()

        val builder = MediaItem.Builder().setUri(android.net.Uri.fromFile(lecture.file))
        lecture.subtitle?.let { sub ->
            val mime = if (sub.extension.equals("vtt", true)) MimeTypes.TEXT_VTT else MimeTypes.APPLICATION_SUBRIP
            builder.setSubtitleConfigurations(
                listOf(
                    MediaItem.SubtitleConfiguration.Builder(android.net.Uri.fromFile(sub))
                        .setMimeType(mime).setLanguage("en").setSelectionFlags(MC.SELECTION_FLAG_DEFAULT).build()
                )
            )
        }
        val saved = state.positions[lecture.id] ?: 0L
        val known = state.durations[lecture.id] ?: 0L
        val start = if (saved > 3000 && (known == 0L || saved < known - 5000)) saved else 0L
        player.setMediaItem(builder.build(), start)
        player.prepare()
        player.playWhenReady = play
    }

    fun neighbour(delta: Int): Lecture? = course.lectures.getOrNull(course.lectures.indexOf(current) + delta)

    fun setCompleted(l: Lecture, done: Boolean) {
        if ((state.completed[l.id] == true) != done) Store.setCompleted(course.root, l.id, done)
    }

    // ----- player setup / teardown -----
    DisposableEffect(player) {
        player.playbackParameters = PlaybackParameters(speed)
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(MC.TRACK_TYPE_TEXT, !captions).build()
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) { isPlaying = playing }
            override fun onPlaybackStateChanged(st: Int) {
                if (st == Player.STATE_READY) {
                    duration = player.duration.coerceAtLeast(0)
                    if (duration > 0 && state.durations[current.id] != duration) state.durations[current.id] = duration
                }
                if (st == Player.STATE_ENDED) {
                    setCompleted(current, true)
                    state.positions[current.id] = 0
                    Store.save()
                    val next = neighbour(1)
                    if (autoplay && next != null) { countdown = 5; upNext = next }
                }
            }
        }
        player.addListener(listener)
        load(current, play = false)
        activity.autoPip = { player.isPlaying }
        onDispose {
            savePosition()
            activity.autoPip = { false }
            activity.setFullscreen(false)
            activity.setSystemBarsHidden(false)
            player.removeListener(listener)
            player.release()
        }
    }

    // Pause when the app goes to background (but keep playing in picture-in-picture).
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_STOP) { player.pause(); savePosition() }
        }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs) }
    }

    // Progress ticker: position, auto-complete at 95%, periodic save.
    LaunchedEffect(player) {
        var lastSave = 0L
        while (isActive) {
            position = player.currentPosition
            buffered = player.bufferedPosition
            if (player.duration > 0) duration = player.duration
            if (duration > 0 && position.toFloat() / duration > 0.95f && state.completed[current.id] != true) setCompleted(current, true)
            if (isPlaying && System.currentTimeMillis() - lastSave > 5000) {
                state.positions[current.id] = position
                Store.save()
                lastSave = System.currentTimeMillis()
            }
            delay(250)
        }
    }

    // Auto-hide controls while playing.
    LaunchedEffect(controlsVisible, isPlaying, interaction) {
        if (controlsVisible && isPlaying) { delay(3500); controlsVisible = false }
    }

    // Up-next countdown.
    LaunchedEffect(upNext) {
        val n = upNext ?: return@LaunchedEffect
        while (countdown > 0) { delay(1000); countdown-- }
        if (upNext === n) load(n, play = true)
    }

    // Read all video durations in the background (cached).
    LaunchedEffect(course) {
        withContext(Dispatchers.IO) {
            var n = 0
            for (l in course.lectures) {
                if ((state.durations[l.id] ?: 0) > 0) continue
                val d = Scanner.durationMs(l.file)
                if (d > 0) state.durations[l.id] = d
                if (++n % 8 == 0) withContext(Dispatchers.Main) { Store.changed() }
            }
        }
        Store.changed()
    }

    // Sync with the PC when a course opens, then every 30s while it is open.
    LaunchedEffect(Unit) {
        while (isActive) { SyncClient.syncNow(); delay(30_000) }
    }

    // ----- layout -----
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val immersive = fullscreen || landscape
    LaunchedEffect(immersive, inPip) { activity.setSystemBarsHidden(immersive || inPip) }

    val video: @Composable (Modifier) -> Unit = { mod ->
        VideoSurface(
            player = player,
            modifier = mod,
            showControls = controlsVisible && !inPip,
            onTap = { controlsVisible = !controlsVisible; interaction++ },
            always = {
                upNext?.let { n ->
                    UpNextOverlay(n, countdown, onCancel = { upNext = null }, onPlay = { load(n, true) })
                }
            },
        ) {
            PlayerControls(
                title = "${current.index}. ${current.title}",
                isPlaying = isPlaying, position = position, duration = duration, buffered = buffered,
                speed = speed, autoplay = autoplay, captions = captions, hasCaptions = current.subtitle != null,
                fullscreen = immersive, hasPrev = neighbour(-1) != null, hasNext = neighbour(1) != null,
                onInteract = { interaction++ },
                onBack = { if (immersive) { fullscreen = false; activity.setFullscreen(false) } else onBack() },
                onPlayPause = { if (player.playbackState == Player.STATE_ENDED) player.seekTo(0); if (isPlaying) player.pause() else player.play() },
                onPrev = { neighbour(-1)?.let { load(it, true) } },
                onNext = { neighbour(1)?.let { load(it, true) } },
                onRewind = { player.seekBack() },
                onForward = { player.seekForward() },
                onSeek = { player.seekTo(it); position = it },
                onSpeed = { showSpeed = true },
                onAutoplay = { autoplay = !autoplay; Store.data.autoplay = autoplay; Store.save() },
                onCaptions = {
                    captions = !captions; Store.data.captions = captions; Store.save()
                    player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                        .setTrackTypeDisabled(MC.TRACK_TYPE_TEXT, !captions).build()
                },
                onFullscreen = {
                    fullscreen = !immersive
                    activity.setFullscreen(fullscreen)
                },
                onPip = { activity.enterPip() },
            )
        }
    }

    if (inPip || immersive) {
        androidx.activity.compose.BackHandler(enabled = immersive && !inPip) { fullscreen = false; activity.setFullscreen(false) }
        Box(Modifier.fillMaxSize().background(Color.Black)) { video(Modifier.fillMaxSize()) }
    } else {
        Column(Modifier.fillMaxSize().background(C.Bg).statusBarsPadding().navigationBarsPadding()) {
            video(Modifier.fillMaxWidth().aspectRatio(16f / 9f))
            CourseTabs(course, current, rev, onPlay = { load(it, true) }, onToggle = { l -> setCompleted(l, state.completed[l.id] != true) })
        }
    }

    if (showSpeed) {
        AlertDialog(
            onDismissRequest = { showSpeed = false },
            containerColor = C.Surface,
            title = { Text("Playback speed") },
            text = {
                Column {
                    SPEEDS.forEach { s ->
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).clickable {
                                speed = s; Store.data.speed = s; Store.save()
                                player.playbackParameters = PlaybackParameters(s)
                                showSpeed = false
                            }.padding(vertical = 12.dp, horizontal = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(speedLabel(s), color = if (s == speed) C.Lavender else Color.White, fontWeight = if (s == speed) FontWeight.Bold else FontWeight.Normal, modifier = Modifier.weight(1f))
                            if (s == speed) Icon(Icons.Default.Check, null, tint = C.Lavender)
                        }
                    }
                }
            },
            confirmButton = {},
        )
    }
}

private fun speedLabel(s: Float) = (if (s % 1f == 0f) "${s.toInt()}" else "$s") + "X"

@OptIn(UnstableApi::class)
@Composable
private fun VideoSurface(
    player: ExoPlayer,
    modifier: Modifier,
    showControls: Boolean,
    onTap: () -> Unit,
    always: @Composable BoxScope.() -> Unit,
    controls: @Composable BoxScope.() -> Unit,
) {
    Box(modifier.background(Color.Black)) {
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    useController = false
                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                    keepScreenOn = true
                    setShutterBackgroundColor(android.graphics.Color.BLACK)
                    this.player = player
                }
            },
            modifier = Modifier.fillMaxSize(),
        )
        Box(
            Modifier.fillMaxSize().clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onTap)
        )
        AnimatedVisibility(showControls, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f))) { controls() }
        }
        always()
    }
}

@Composable
private fun BoxScope.PlayerControls(
    title: String,
    isPlaying: Boolean, position: Long, duration: Long, buffered: Long,
    speed: Float, autoplay: Boolean, captions: Boolean, hasCaptions: Boolean,
    fullscreen: Boolean, hasPrev: Boolean, hasNext: Boolean,
    onInteract: () -> Unit,
    onBack: () -> Unit, onPlayPause: () -> Unit, onPrev: () -> Unit, onNext: () -> Unit,
    onRewind: () -> Unit, onForward: () -> Unit, onSeek: (Long) -> Unit,
    onSpeed: () -> Unit, onAutoplay: () -> Unit, onCaptions: () -> Unit,
    onFullscreen: () -> Unit, onPip: () -> Unit,
) {
    fun act(f: () -> Unit): () -> Unit = { onInteract(); f() }

    // Top row
    Row(Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = act(onBack)) { Icon(Icons.Default.KeyboardArrowDown, "Back", tint = Color.White, modifier = Modifier.size(30.dp)) }
        if (fullscreen) Text(title, color = Color.White, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        else Spacer(Modifier.weight(1f))
        TopTextButton("AUTO", active = autoplay, onClick = act(onAutoplay))
        if (hasCaptions) TopTextButton("CC", active = captions, onClick = act(onCaptions))
        TopTextButton(speedLabel(speed), active = true, onClick = act(onSpeed))
        Spacer(Modifier.width(4.dp))
    }

    // Center row
    Row(Modifier.align(Alignment.Center), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        CtrlIcon(Ico.SkipPrev, "Previous", 34.dp, enabled = hasPrev, onClick = act(onPrev))
        SeekIcon(Ico.Replay, "Rewind 15 seconds", act(onRewind))
        IconButton(onClick = act(onPlayPause), modifier = Modifier.size(64.dp)) {
            Icon(if (isPlaying) Ico.Pause else Ico.Play, if (isPlaying) "Pause" else "Play", tint = Color.White, modifier = Modifier.size(52.dp))
        }
        SeekIcon(Ico.Forward, "Forward 15 seconds", act(onForward))
        CtrlIcon(Ico.SkipNext, "Next", 34.dp, enabled = hasNext, onClick = act(onNext))
    }

    // Bottom row
    var dragging by remember { mutableStateOf<Float?>(null) }
    val frac = if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f
    Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(start = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(fmt(if (dragging != null) (dragging!! * duration).toLong() else position), color = Color.White, fontSize = 13.sp)
        Slider(
            value = dragging ?: frac,
            onValueChange = { onInteract(); dragging = it },
            onValueChangeFinished = { dragging?.let { onSeek((it * duration).toLong()) }; dragging = null },
            modifier = Modifier.weight(1f).padding(horizontal = 8.dp).height(32.dp),
            colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = C.Lavender, inactiveTrackColor = Color.White.copy(alpha = 0.3f)),
        )
        Text(fmt(duration), color = Color.White, fontSize = 13.sp)
        CtrlIcon(if (fullscreen) Ico.FullscreenExit else Ico.Fullscreen, "Fullscreen", 24.dp, onClick = act(onFullscreen))
        CtrlIcon(Ico.Pip, "Picture in picture", 22.dp, onClick = act(onPip))
    }
}

@Composable
private fun TopTextButton(text: String, active: Boolean, onClick: () -> Unit) {
    Box(Modifier.clip(RoundedCornerShape(4.dp)).clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 10.dp)) {
        Text(text, color = if (active) Color.White else Color.White.copy(alpha = 0.45f), fontWeight = FontWeight.Bold, fontSize = 15.sp)
    }
}

@Composable
private fun CtrlIcon(icon: ImageVector, desc: String, size: androidx.compose.ui.unit.Dp, enabled: Boolean = true, onClick: () -> Unit) {
    IconButton(onClick = onClick, enabled = enabled) {
        Icon(icon, desc, tint = if (enabled) Color.White else Color.White.copy(alpha = 0.35f), modifier = Modifier.size(size))
    }
}

@Composable
private fun SeekIcon(icon: ImageVector, desc: String, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(48.dp)) {
        Box(contentAlignment = Alignment.Center) {
            Icon(icon, desc, tint = Color.White, modifier = Modifier.size(36.dp))
            Text("15", color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 4.dp))
        }
    }
}

@Composable
private fun BoxScope.UpNextOverlay(next: Lecture, countdown: Int, onCancel: () -> Unit, onPlay: () -> Unit) {
    Column(
        Modifier.matchParentSize().background(Color.Black.copy(alpha = 0.88f)).clickable(enabled = false) {},
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        Text("Up next", color = C.Muted, fontSize = 13.sp)
        Text("${next.index}. ${next.title}", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 17.sp, maxLines = 2,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 32.dp, vertical = 8.dp))
        Box(Modifier.size(48.dp).border(3.dp, C.Lavender, CircleShape), contentAlignment = Alignment.Center) {
            Text("$countdown", color = Color.White, fontSize = 18.sp)
        }
        Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(onClick = onCancel) { Text("Cancel", color = Color.White) }
            Button(onClick = onPlay, colors = ButtonDefaults.buttonColors(containerColor = C.Purple, contentColor = Color.White)) { Text("Play now") }
        }
    }
}

// ---------------- Lectures / More tabs ----------------

@Composable
private fun CourseTabs(course: Course, current: Lecture, rev: Int, onPlay: (Lecture) -> Unit, onToggle: (Lecture) -> Unit) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
        listOf("Lectures", "More").forEachIndexed { i, label ->
            Column(Modifier.clickable { tab = i }.padding(horizontal = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(label, color = if (tab == i) Color.White else C.Muted, fontSize = 17.sp,
                    fontWeight = if (tab == i) FontWeight.Bold else FontWeight.Normal, modifier = Modifier.padding(vertical = 12.dp))
                Box(Modifier.height(2.dp).width(if (tab == i) 72.dp else 0.dp).background(Color.White))
            }
        }
    }
    HorizontalDivider(color = C.Divider)
    if (tab == 0) LectureList(course, current, rev, onPlay, onToggle) else MoreTab(course, rev)
}

@Composable
private fun LectureList(course: Course, current: Lecture, rev: Int, onPlay: (Lecture) -> Unit, onToggle: (Lecture) -> Unit) {
    val state = Store.stateFor(course.root)
    val collapsed = remember { mutableStateMapOf<Int, Boolean>() }
    val listState = rememberLazyListState()

    // Index of the current lecture's row, to scroll to it.
    val targetIndex = remember(current, collapsed.toMap()) {
        var idx = 0
        var found = 0
        course.sections.forEachIndexed { si, s ->
            idx++ // header
            if (collapsed[si] != true) s.lectures.forEach { l -> if (l === current) found = idx; idx++ }
        }
        found
    }
    LaunchedEffect(current) { listState.animateScrollToItem((targetIndex - 1).coerceAtLeast(0)) }

    LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
        course.sections.forEachIndexed { si, section ->
            item(key = "s$si") {
                @Suppress("UNUSED_EXPRESSION") rev
                val done = section.lectures.count { state.completed[it.id] == true }
                val total = section.lectures.sumOf { state.durations[it.id] ?: 0L }
                Row(
                    Modifier.fillMaxWidth().clickable { collapsed[si] = collapsed[si] != true }.padding(start = 16.dp, end = 12.dp, top = 22.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Section ${si + 1} - ${section.title}", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("$done / ${section.lectures.size}" + if (total > 0) " | ${totalText(total)}" else "", color = C.Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp))
                    }
                    Box(Modifier.size(26.dp).border(1.5.dp, Color.White, CircleShape), contentAlignment = Alignment.Center) {
                        Icon(if (collapsed[si] == true) Icons.Default.KeyboardArrowDown else Icons.Default.KeyboardArrowUp, null, tint = Color.White, modifier = Modifier.size(20.dp))
                    }
                }
            }
            if (collapsed[si] != true) {
                section.lectures.forEach { l ->
                    item(key = l.id) {
                        @Suppress("UNUSED_EXPRESSION") rev
                        LectureRow(l, active = l === current, done = state.completed[l.id] == true, durationMs = state.durations[l.id],
                            onClick = { onPlay(l) }, onToggle = { onToggle(l) })
                    }
                }
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

@Composable
private fun LectureRow(l: Lecture, active: Boolean, done: Boolean, durationMs: Long?, onClick: () -> Unit, onToggle: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(if (active) C.Active else Color.Transparent).clickable(onClick = onClick).padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("${l.index}", color = Color.White, fontSize = 20.sp, fontWeight = if (active) FontWeight.Bold else FontWeight.Normal, modifier = Modifier.width(44.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (done) {
                    Box(Modifier.size(17.dp).clip(CircleShape).background(C.Violet), contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.Check, "Completed", tint = Color.White, modifier = Modifier.size(12.dp))
                    }
                    Spacer(Modifier.width(6.dp))
                }
                Text(l.title, color = Color.White, fontSize = 17.sp, fontWeight = if (active) FontWeight.Bold else FontWeight.Normal, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                if (l.subtitle != null) {
                    Box(Modifier.background(C.Divider, RoundedCornerShape(2.dp)).padding(horizontal = 3.dp)) {
                        Text("CC", color = C.Muted, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                    }
                    Spacer(Modifier.width(6.dp))
                }
                Text(durText(durationMs), color = C.Muted, fontSize = 13.sp)
            }
        }
        // Tap to mark complete / incomplete
        IconButton(onClick = onToggle) {
            Box(
                Modifier.size(24.dp).border(1.5.dp, if (done) C.Violet else Color.White, CircleShape).background(if (done) C.Violet else Color.Transparent, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Default.Check, if (done) "Mark incomplete" else "Mark complete", tint = if (done) Color.White else Color.White.copy(alpha = 0.35f), modifier = Modifier.size(16.dp))
            }
        }
    }
}

@Composable
private fun MoreTab(course: Course, rev: Int) {
    @Suppress("UNUSED_EXPRESSION") rev
    val state = Store.stateFor(course.root)
    val done = course.lectures.count { state.completed[it.id] == true }
    val total = course.lectures.sumOf { state.durations[it.id] ?: 0L }
    val status by SyncClient.status.collectAsState()
    val scope = rememberCoroutineScope()

    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Text(course.title, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(12.dp))
        LinearProgressIndicator(
            progress = { if (course.lectures.isEmpty()) 0f else done.toFloat() / course.lectures.size },
            modifier = Modifier.fillMaxWidth().height(4.dp), color = C.Lavender, trackColor = C.Divider, gapSize = 0.dp, drawStopIndicator = {},
        )
        Text("$done of ${course.lectures.size} lectures complete", color = C.Muted, fontSize = 14.sp, modifier = Modifier.padding(top = 8.dp))
        Spacer(Modifier.height(20.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Stat("${course.sections.size}", "Sections")
            Stat("${course.lectures.size}", "Lectures")
            Stat(if (total > 0) totalText(total) else "—", "Total")
            Stat("${if (course.lectures.isEmpty()) 0 else done * 100 / course.lectures.size}%", "Complete")
        }
        Spacer(Modifier.height(24.dp))
        HorizontalDivider(color = C.Divider)
        Row(Modifier.fillMaxWidth().padding(vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Ico.Sync, null, tint = if (status is SyncClient.Status.Ok) Color(0xFF22C55E) else C.Muted)
            Spacer(Modifier.width(12.dp))
            Text(SyncClient.describe(status), color = C.Muted, fontSize = 14.sp, modifier = Modifier.weight(1f))
            TextButton(onClick = { scope.launch { SyncClient.syncNow() } }) { Text("Sync now", color = C.Lavender) }
        }
        HorizontalDivider(color = C.Divider)
        Text(course.root, color = C.Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 16.dp))
    }
}

@Composable
private fun Stat(value: String, label: String) {
    Column {
        Text(value, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        Text(label, color = C.Muted, fontSize = 12.sp)
    }
}
