package com.personal.lumora.data

import android.content.Context
import androidx.compose.runtime.mutableIntStateOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import java.io.File

/** App data persisted as JSON in private storage. [rev] bumps on every change so Compose can react. */
object Store {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var file: File

    lateinit var data: AppData
        private set

    val rev = mutableIntStateOf(0)

    fun init(ctx: Context) {
        if (::file.isInitialized) return
        file = File(ctx.filesDir, "lumora.json")
        data = runCatching { json.decodeFromString<AppData>(file.readText()) }.getOrDefault(AppData())
    }

    @Synchronized
    fun stateFor(root: String): CourseState = data.courses.getOrPut(root) { CourseState() }

    fun addRecent(root: String) {
        synchronized(this) {
            data.recent.remove(root)
            data.recent.add(0, root)
        }
        changed()
    }

    fun remove(root: String) {
        synchronized(this) { data.recent.remove(root) }
        changed()
    }

    fun setCompleted(root: String, id: String, done: Boolean) {
        synchronized(this) {
            val st = stateFor(root)
            if (done) st.completed[id] = true else st.completed.remove(id)
            st.changedAt[id] = System.currentTimeMillis()
            st.dirty.add(id)
        }
        changed()
        SyncClient.requestSync()
    }

    fun setTextProgress(root: String, done: Int, total: Int) {
        val updated = synchronized(this) {
            val st = stateFor(root)
            if (st.textDone == done && st.textTotal == total) false
            else { st.textDone = done; st.textTotal = total; true }
        }
        if (updated) changed()
    }

    /** Persist + notify UI. */
    fun changed() {
        rev.intValue++
        save()
    }

    fun save() {
        val text = synchronized(this) { json.encodeToString(AppData.serializer(), data) }
        io.launch { runCatching { file.writeText(text) } }
    }
}
