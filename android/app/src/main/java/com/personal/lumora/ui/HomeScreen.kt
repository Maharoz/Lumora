package com.personal.lumora.ui

import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.personal.lumora.MainActivity
import com.personal.lumora.R
import com.personal.lumora.data.Scanner
import com.personal.lumora.data.Store
import com.personal.lumora.data.SyncClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private class CourseRow(val root: String, val title: String, val total: Int, val done: Int, val isText: Boolean = false) {
    val progress get() = if (total == 0) 0f else done.toFloat() / total
}

private enum class Filter(val label: String) { All("All"), InProgress("In progress"), Completed("Completed"), NotStarted("Not started") }

@Composable
fun HomeScreen(onOpenCourse: (String) -> Unit) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val activity = LocalContext.current as MainActivity
    val scope = rememberCoroutineScope()
    var askPermission by remember { mutableStateOf(false) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        val path = uri?.let(::treeUriToPath) ?: return@rememberLauncherForActivityResult
        scope.launch {
            val usable = withContext(Dispatchers.IO) { Scanner.countLectures(path) > 0 || Scanner.textPage(path) != null }
            if (!usable) {
                android.widget.Toast.makeText(activity, "No videos or course page (.html) found in that folder", android.widget.Toast.LENGTH_LONG).show()
            } else {
                Store.addRecent(path)
                onOpenCourse(path)
            }
        }
    }
    val addCourse = {
        if (activity.hasFileAccess()) picker.launch(null) else askPermission = true
    }

    Scaffold(
        containerColor = C.Bg,
        bottomBar = {
            NavigationBar(containerColor = C.Bg, tonalElevation = 0.dp) {
                NavItem(tab == 0, Ico.PlayCircle, "My learning") { tab = 0 }
                NavItem(false, Icons.Default.Add, "Add course") { addCourse() }
                NavItem(tab == 1, Ico.Sync, "Sync") { tab = 1 }
            }
        },
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            if (tab == 0) LibraryTab(onOpenCourse, addCourse, onSync = { tab = 1 }) else SyncTab()
        }
    }

    if (askPermission) {
        AlertDialog(
            onDismissRequest = { askPermission = false },
            containerColor = C.Surface,
            title = { Text("Allow file access") },
            text = { Text("Lumora needs \"All files access\" to play your downloaded course videos. Turn on \"Allow access to manage all files\" on the next screen, then come back.") },
            confirmButton = { TextButton(onClick = { askPermission = false; activity.requestFileAccess() }) { Text("Open settings") } },
            dismissButton = { TextButton(onClick = { askPermission = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun RowScope.NavItem(selected: Boolean, icon: ImageVector, label: String, onClick: () -> Unit) {
    NavigationBarItem(
        selected = selected,
        onClick = onClick,
        icon = { Icon(icon, null) },
        label = { Text(label, fontSize = 12.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal) },
        colors = NavigationBarItemDefaults.colors(
            selectedIconColor = Color.White, selectedTextColor = Color.White,
            unselectedIconColor = C.Muted, unselectedTextColor = C.Muted,
            indicatorColor = Color.Transparent,
        ),
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LibraryTab(onOpenCourse: (String) -> Unit, onAdd: () -> Unit, onSync: () -> Unit) {
    val rev by Store.rev
    var filter by rememberSaveable { mutableStateOf(Filter.All) }
    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var removeRoot by remember { mutableStateOf<String?>(null) }
    val syncStatus by SyncClient.status.collectAsState()

    val rows by produceState<List<CourseRow>?>(null, rev) {
        value = withContext(Dispatchers.IO) {
            Store.data.recent.filter { File(it).isDirectory }.map { root ->
                val st = Store.stateFor(root)
                val videos = Scanner.countLectures(root)
                if (videos == 0 && Scanner.textPage(root) != null) CourseRow(root, File(root).name, st.textTotal, st.textDone, isText = true)
                else CourseRow(root, File(root).name, videos, st.completed.size)
            }
        }
    }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        // Header: "My courses" + actions
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Image(painterResource(R.drawable.logo), null, Modifier.size(28.dp).clip(RoundedCornerShape(7.dp)))
            Spacer(Modifier.width(10.dp))
            if (searching) {
                TextField(
                    value = query, onValueChange = { query = it }, singleLine = true,
                    placeholder = { Text("Search my courses") },
                    modifier = Modifier.weight(1f),
                    colors = TextFieldDefaults.colors(focusedContainerColor = C.Surface, unfocusedContainerColor = C.Surface),
                )
                IconButton(onClick = { searching = false; query = "" }) { Icon(Icons.Default.Close, "Close search", tint = Color.White) }
            } else {
                Text("My courses", fontSize = 24.sp, fontWeight = FontWeight.Bold, color = Color.White, modifier = Modifier.weight(1f))
                IconButton(onClick = onSync) {
                    val tint = when (syncStatus) { is SyncClient.Status.Ok -> Color(0xFF22C55E); is SyncClient.Status.Failed -> C.Muted; else -> Color.White }
                    Icon(Ico.Sync, "Sync", tint = tint)
                }
                IconButton(onClick = { searching = true }) { Icon(Icons.Default.Search, "Search", tint = Color.White) }
                IconButton(onClick = onAdd) { Icon(Icons.Default.Add, "Add course", tint = Color.White) }
            }
        }

        // Filter chips
        Row(
            Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Filter.entries.forEach { f ->
                val sel = f == filter
                Box(
                    Modifier.clip(CircleShape)
                        .background(if (sel) Color.White else Color.Transparent)
                        .border(1.5.dp, Color.White, CircleShape)
                        .combinedClickable(onClick = { filter = f })
                        .padding(horizontal = 18.dp, vertical = 9.dp),
                ) { Text(f.label, color = if (sel) Color.Black else Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp) }
            }
        }

        Text("My courses", fontSize = 26.sp, fontWeight = FontWeight.Bold, color = Color.White, modifier = Modifier.padding(start = 16.dp, top = 4.dp, bottom = 8.dp))

        val list = rows
        when {
            list == null -> Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator(color = C.Lavender) }
            list.isEmpty() -> EmptyLibrary(onAdd)
            else -> {
                val shown = list.filter {
                    when (filter) {
                        Filter.All -> true
                        Filter.InProgress -> it.done in 1 until it.total
                        Filter.Completed -> it.total > 0 && it.done >= it.total
                        Filter.NotStarted -> it.done == 0
                    } && (query.isBlank() || it.title.contains(query, ignoreCase = true))
                }
                LazyColumn(Modifier.fillMaxSize()) {
                    items(shown, key = { it.root }) { row ->
                        CourseListItem(row, onClick = { onOpenCourse(row.root) }, onLongClick = { removeRoot = row.root })
                    }
                }
            }
        }
    }

    removeRoot?.let { root ->
        AlertDialog(
            onDismissRequest = { removeRoot = null },
            containerColor = C.Surface,
            title = { Text("Remove course?") },
            text = { Text("\"${File(root).name}\" will be removed from My courses. Your video files are not deleted.") },
            confirmButton = { TextButton(onClick = { Store.remove(root); removeRoot = null }) { Text("Remove") } },
            dismissButton = { TextButton(onClick = { removeRoot = null }) { Text("Cancel") } },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CourseListItem(row: CourseRow, onClick: () -> Unit, onLongClick: () -> Unit) {
    val ctx = LocalContext.current
    val thumb by produceState<android.graphics.Bitmap?>(null, row.root) {
        value = withContext(Dispatchers.IO) {
            Scanner.thumbnail(row.root, ctx.cacheDir)?.let { BitmapFactory.decodeFile(it.absolutePath) }
        }
    }
    Row(
        Modifier.fillMaxWidth().combinedClickable(onClick = onClick, onLongClick = onLongClick).padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        Box(
            Modifier.size(52.dp).clip(RoundedCornerShape(2.dp))
                .background(Brush.linearGradient(listOf(Color(0xFF4C1D95), C.Purple, Color(0xFFF472B6)))),
            contentAlignment = Alignment.Center,
        ) {
            val bmp = thumb
            if (bmp != null) Image(bmp.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            else Text(row.title.take(1).uppercase(), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 22.sp)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(row.title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp, lineHeight = 20.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val count = when {
                !row.isText -> "${row.total} lectures"
                row.total > 0 -> "${row.total} lessons · Text course"
                else -> "Text course"
            }
            Text(count, color = C.Muted, fontSize = 13.sp, maxLines = 1, modifier = Modifier.padding(top = 2.dp))
            Spacer(Modifier.height(6.dp))
            LinearProgressIndicator(
                progress = { row.progress },
                modifier = Modifier.fillMaxWidth().height(3.dp),
                color = C.Lavender, trackColor = C.Divider, gapSize = 0.dp, drawStopIndicator = {},
            )
            Spacer(Modifier.height(10.dp))
            Text(
                if (row.done == 0) "Start course" else "${(row.progress * 100).toInt()}% complete",
                color = C.Muted, fontSize = 15.sp,
            )
        }
    }
}

@Composable
private fun EmptyLibrary(onAdd: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Image(painterResource(R.drawable.logo), null, Modifier.size(88.dp).clip(RoundedCornerShape(20.dp)))
        Spacer(Modifier.height(20.dp))
        Text("No courses yet", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Text(
            "Add a folder with your downloaded course. Sub-folders become sections, videos become lectures. A folder with an HTML course page opens as a text course.",
            color = C.Muted, fontSize = 14.sp, modifier = Modifier.padding(top = 8.dp, bottom = 20.dp),
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
        Button(onClick = onAdd, colors = ButtonDefaults.buttonColors(containerColor = C.Purple, contentColor = Color.White)) {
            Text("Add a course folder", fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun SyncTab() {
    val status by SyncClient.status.collectAsState()
    val scope = rememberCoroutineScope()
    var ip by rememberSaveable { mutableStateOf(Store.data.syncHost ?: "") }

    Column(Modifier.fillMaxSize().statusBarsPadding().padding(16.dp)) {
        Text("Sync with PC", fontSize = 24.sp, fontWeight = FontWeight.Bold, color = Color.White)
        Text(
            "Completed lectures sync with Lumora on your PC over Wi-Fi. The PC keeps the main copy; " +
                "courses are matched by folder name.",
            color = C.Muted, fontSize = 14.sp, modifier = Modifier.padding(top = 8.dp, bottom = 20.dp),
        )

        Surface(color = C.Surface, shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth()) {
            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                val dot = when (status) { is SyncClient.Status.Ok -> Color(0xFF22C55E); is SyncClient.Status.Failed -> Color(0xFFEF4444); else -> C.Lavender }
                Box(Modifier.size(10.dp).clip(CircleShape).background(dot))
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(Store.data.syncName ?: "No PC yet", color = Color.White, fontWeight = FontWeight.Bold)
                    Text(SyncClient.describe(status), color = C.Muted, fontSize = 13.sp)
                }
                if (status == SyncClient.Status.Working) CircularProgressIndicator(Modifier.size(22.dp), color = C.Lavender, strokeWidth = 2.dp)
            }
        }

        Spacer(Modifier.height(16.dp))
        Button(
            onClick = { scope.launch { SyncClient.syncNow() } },
            modifier = Modifier.fillMaxWidth().height(48.dp),
            colors = ButtonDefaults.buttonColors(containerColor = C.Purple, contentColor = Color.White),
            shape = RoundedCornerShape(6.dp),
        ) { Text("Sync now", fontWeight = FontWeight.Bold) }

        Spacer(Modifier.height(28.dp))
        Text("Connect manually", color = Color.White, fontWeight = FontWeight.Bold)
        Text("The PC's address is shown next to \"Sync\" in the top bar of Lumora desktop.", color = C.Muted, fontSize = 13.sp, modifier = Modifier.padding(vertical = 6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = ip, onValueChange = { ip = it }, singleLine = true,
                placeholder = { Text("192.168.1.10") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            OutlinedButton(onClick = { scope.launch { SyncClient.useHost(ip) } }, enabled = ip.isNotBlank()) { Text("Connect") }
        }
    }
}

/** content://…/tree/primary:Download/Course  ->  /storage/emulated/0/Download/Course */
private fun treeUriToPath(uri: Uri): String? {
    val id = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull() ?: return null
    val volume = id.substringBefore(':')
    val rel = id.substringAfter(':', "")
    val base = if (volume.equals("primary", ignoreCase = true)) "/storage/emulated/0" else "/storage/$volume"
    return if (rel.isEmpty()) base else "$base/$rel"
}
