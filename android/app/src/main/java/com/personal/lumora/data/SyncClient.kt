package com.personal.lumora.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL
import java.text.DateFormat
import java.util.Date

/**
 * Syncs completed marks with the Lumora desktop app on the same Wi-Fi. The PC is the main database:
 * the phone sends only its unsynced local changes, then adopts the PC's state for every course.
 * Discovery: UDP broadcast "LUMORA_DISCOVER" on port 47801; desktop answers "LUMORA_HERE <port> <name>".
 * Sync: POST http://<pc>:47800/lumora/sync
 */
object SyncClient {
    private const val HTTP_PORT = 47800
    private const val UDP_PORT = 47801

    sealed interface Status {
        data object Idle : Status
        data object Working : Status
        data class Ok(val pc: String, val at: Long) : Status
        data class Failed(val reason: String) : Status
    }

    val status = MutableStateFlow<Status>(Status.Idle)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private var pending: Job? = null

    /** Debounced sync after a local change. */
    fun requestSync(delayMs: Long = 1500) {
        pending?.cancel()
        pending = scope.launch { delay(delayMs); syncNow() }
    }

    suspend fun discover(): Pair<String, String>? = withContext(Dispatchers.IO) {
        runCatching {
            DatagramSocket().use { s ->
                s.broadcast = true
                s.soTimeout = 2000
                val msg = "LUMORA_DISCOVER".toByteArray()
                s.send(DatagramPacket(msg, msg.size, InetAddress.getByName("255.255.255.255"), UDP_PORT))
                val buf = ByteArray(512)
                val p = DatagramPacket(buf, buf.size)
                s.receive(p)
                val parts = String(p.data, 0, p.length).trim().split(" ", limit = 3)
                if (parts.firstOrNull() != "LUMORA_HERE") return@use null
                p.address.hostAddress!! to (parts.getOrNull(2) ?: p.address.hostAddress!!)
            }
        }.getOrNull()
    }

    /** Sync with the saved PC, rediscovering it if needed. Returns true on success. */
    suspend fun syncNow(): Boolean = mutex.withLock {
        status.value = Status.Working
        val saved = Store.data.syncHost
        if (saved != null && trySync(saved)) return true
        val found = discover()
        if (found == null) {
            status.value = Status.Failed("PC not found. Open Lumora on your PC (same Wi-Fi) or enter its IP.")
            return false
        }
        Store.data.syncHost = found.first
        Store.data.syncName = found.second
        Store.save()
        if (trySync(found.first)) return true
        status.value = Status.Failed("Could not reach ${found.second}")
        false
    }

    suspend fun useHost(host: String): Boolean = mutex.withLock {
        status.value = Status.Working
        val ok = trySync(host.trim())
        if (ok) { Store.data.syncHost = host.trim(); Store.save() }
        else status.value = Status.Failed("No Lumora desktop at $host:$HTTP_PORT")
        ok
    }

    private suspend fun trySync(host: String): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            // 1. Send only what changed on the phone since the last successful sync.
            val sent = mutableMapOf<String, Map<String, Long>>()   // root -> (id -> changedAt sent)
            val body = synchronized(Store) {
                buildJsonObject {
                    putJsonObject("courses") {
                        for ((root, st) in Store.data.courses) {
                            if (st.dirty.isEmpty()) continue
                            val ids = st.dirty.toList()
                            sent[root] = ids.associateWith { st.changedAt[it] ?: 0L }
                            putJsonObject(courseKey(root)) {
                                for (id in ids) putJsonObject(id) {
                                    put("done", st.completed[id] == true)
                                    put("t", st.changedAt[id] ?: System.currentTimeMillis())
                                }
                            }
                        }
                    }
                }.toString()
            }

            val conn = URL("http://$host:$HTTP_PORT/lumora/sync").openConnection() as HttpURLConnection
            conn.connectTimeout = 2500
            conn.readTimeout = 8000
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            conn.outputStream.use { it.write(body.toByteArray()) }
            if (conn.responseCode != 200) return@runCatching false
            val reply = Json.parseToJsonElement(conn.inputStream.bufferedReader().readText()).jsonObject
            val pcName = reply["name"]?.jsonPrimitive?.content ?: host
            val courses = reply["courses"]?.jsonObject ?: JsonObject(emptyMap())

            // 2. Adopt the PC's state (main database) for every course it knows.
            var changed = false
            synchronized(Store) {
                for ((root, st) in Store.data.courses) {
                    // Changes made on the phone while this request was in flight stay dirty.
                    sent[root]?.forEach { (id, t) -> if (st.changedAt[id] == t) st.dirty.remove(id) }
                    val marks = courses[courseKey(root)]?.jsonObject ?: continue
                    val pcDone = mutableMapOf<String, Boolean>()
                    val pcAt = mutableMapOf<String, Long>()
                    for ((id, m) in marks) {
                        val o = m.jsonObject
                        pcAt[id] = o["t"]?.jsonPrimitive?.long ?: 1L
                        if (o["done"]?.jsonPrimitive?.boolean == true) pcDone[id] = true
                    }
                    for (id in st.dirty) {   // keep still-unsynced local edits on top
                        pcAt[id] = st.changedAt[id] ?: 0L
                        if (st.completed[id] == true) pcDone[id] = true else pcDone.remove(id)
                    }
                    if (pcDone != st.completed) changed = true
                    st.completed.clear(); st.completed.putAll(pcDone)
                    st.changedAt.clear(); st.changedAt.putAll(pcAt)
                }
                Store.data.syncName = pcName
            }
            withContext(Dispatchers.Main) { if (changed) Store.changed() else Store.save() }
            status.value = Status.Ok(pcName, System.currentTimeMillis())
            true
        }.getOrDefault(false)
    }

    fun describe(s: Status): String = when (s) {
        Status.Idle -> "Not synced yet"
        Status.Working -> "Syncing…"
        is Status.Ok -> "Synced with ${s.pc} · ${DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(s.at))}"
        is Status.Failed -> s.reason
    }
}
