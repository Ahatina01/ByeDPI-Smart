package com.byedpi.smart.adaptive

import android.content.Context
import android.util.AtomicFile
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File

/**
 * In-memory rolling health samples (for the Statistics screen) plus a small
 * on-disk journal of configuration switches. The journal stores only
 * strategy strings and timings - no browsing history, ever.
 */
object StatsStore {

    private const val JOURNAL_FILE = "switch_journal.json"
    private const val JOURNAL_LIMIT = 50
    private const val HEALTH_LIMIT = 240

    data class SwitchEntry(
        val at: Long,
        val reason: String,
        val fromArgs: String?,
        val toArgs: String?,
        val score: Int?,
    )

    data class HealthEntry(
        val at: Long,
        val ok: Boolean,
        val ttfbMs: Long?,
        val kbps: Long? = null,
        val error: String? = null,
        val httpStatus: Int? = null,
        val bodyBytes: Long = 0,
        val phase: String? = null,
        val hops: Int = 0,
        val session: Long = 0,
        val sampledAtElapsed: Long = 0,
        val configDigest: String? = null,
    )

    private val gson = Gson()

    private val healthState = MutableStateFlow<List<HealthEntry>>(emptyList())
    private var latestNativeSession = 0L
    val health: StateFlow<List<HealthEntry>> = healthState.asStateFlow()

    private val journalState = MutableStateFlow<List<SwitchEntry>>(emptyList())
    val journal: StateFlow<List<SwitchEntry>> = journalState.asStateFlow()

    /** UID traffic at VPN session start; used for the session counters. */
    var sessionStart: Pair<Long, Long>? = null
        private set
    var sessionStartedAt: Long = 0L
        private set

    fun startSession(rxBytes: Long, txBytes: Long) {
        clearHealth()
        sessionStart = rxBytes to txBytes
        sessionStartedAt = System.currentTimeMillis()
    }

    fun addHealthSample(entry: HealthEntry) {
        if (entry.session < latestNativeSession) return
        val current = if (entry.session > latestNativeSession) mutableListOf() else healthState.value.toMutableList()
        latestNativeSession = entry.session
        current.add(entry)
        while (current.size > HEALTH_LIMIT) current.removeAt(0)
        healthState.value = current
    }

    fun clearHealth() {
        healthState.value = emptyList()
    }

    fun loadJournal(context: Context) {
        val app = context.applicationContext
        val entries: List<SwitchEntry> = try {
            val file = File(app.filesDir, JOURNAL_FILE)
            if (file.exists()) {
                val type = object : TypeToken<List<SwitchEntry>>() {}.type
                gson.fromJson<List<SwitchEntry>>(file.readText(), type) ?: emptyList()
            } else {
                emptyList()
            }
        } catch (_: Exception) {
            emptyList()
        }
        journalState.value = entries.sortedByDescending { it.at }
    }

    suspend fun addSwitch(context: Context, entry: SwitchEntry) {
        val app = context.applicationContext
        val entries = (journalState.value + entry)
            .sortedByDescending { it.at }
            .take(JOURNAL_LIMIT)
        journalState.value = entries
        withContext(Dispatchers.IO) {
            try {
                val file = AtomicFile(File(app.filesDir, JOURNAL_FILE))
                val output = file.startWrite()
                try {
                    output.write(gson.toJson(entries).toByteArray(Charsets.UTF_8))
                    file.finishWrite(output)
                } catch (e: Exception) {
                    file.failWrite(output)
                    throw e
                }
            } catch (_: Exception) {
                // best-effort persistence
            }
        }
    }
}
