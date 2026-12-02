package com.byedpi.smart.adaptive

import android.content.Context
import android.util.AtomicFile
import android.util.Log
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileNotFoundException

/**
 * Local store of per-network profiles. JSON file in the private files dir,
 * nothing ever leaves the device.
 */
object ProfileStore {

    private const val FILE = "network_profiles.json"
    private const val HISTORY_LIMIT = 5

    private val gson = Gson()
    private val mutex = Mutex()
    private val state = MutableStateFlow<Map<String, NetworkProfile>>(emptyMap())
    private var loaded = false

    val profiles: StateFlow<Map<String, NetworkProfile>> = state.asStateFlow()

    suspend fun ensureLoaded(context: Context) {
        mutex.withLock {
            if (loaded) return@withLock
            val app = context.applicationContext
            val map: Map<String, NetworkProfile> = withContext(Dispatchers.IO) {
                try {
                    val file = AtomicFile(File(app.filesDir, FILE))
                    val type = object : TypeToken<Map<String, NetworkProfile>>() {}.type
                    file.openRead().bufferedReader(Charsets.UTF_8).use {
                        gson.fromJson<Map<String, NetworkProfile>>(it, type) ?: emptyMap()
                    }
                } catch (_: FileNotFoundException) {
                    emptyMap()
                } catch (e: Exception) {
                    Log.w("ProfileStore", "Failed to load profiles", e)
                    emptyMap()
                }
            }
            state.value = map
            loaded = true
        }
    }

    suspend fun get(key: String): NetworkProfile? {
        return state.value[key]
    }

    fun getSnapshot(key: String): NetworkProfile? = state.value[key]

    suspend fun delete(context: Context, key: String) {
        mutate(context) { map -> map.remove(key) }
    }

    /** Records an optimization winner as the profile's current configuration. */
    suspend fun recordOptimization(
        context: Context,
        info: NetInfo,
        args: String,
        score: Int,
        successRate: Double,
        now: Long,
    ) {
        mutate(context) { map ->
            val existing = map[info.profileKey]
            val oldCurrent = existing?.let { currentAsHistory(it) }
            val newHistory = (listOfNotNull(oldCurrent) + (existing?.history ?: emptyList()))
                .filter { it.args != args }
                .distinctBy { it.args }
                .sortedByDescending { it.score }
                .take(HISTORY_LIMIT)

            map[info.profileKey] = NetworkProfile(
                key = info.profileKey,
                type = info.type,
                label = NetworkMonitor.labelFor(info),
                currentArgs = args,
                currentScore = score,
                currentSuccessRate = successRate,
                currentVerifiedAt = now,
                history = newHistory,
                lastOptimizedAt = now,
                cooldownUntil = existing?.cooldownUntil,
            )
        }
    }

    /** Manual switch (fallback or user apply) to a known configuration. */
    suspend fun recordSwitch(
        context: Context,
        info: NetInfo,
        args: String,
        score: Int?,
        now: Long,
    ) {
        mutate(context) { map ->
            val existing = map[info.profileKey]
            val known = existing?.history?.firstOrNull { it.args == args }
            val oldCurrent = existing?.let { currentAsHistory(it) }
            val newHistory = (listOfNotNull(oldCurrent) + (existing?.history ?: emptyList()))
                .filter { it.args != args }
                .distinctBy { it.args }
                .sortedByDescending { it.score }
                .take(HISTORY_LIMIT)

            map[info.profileKey] = NetworkProfile(
                key = info.profileKey,
                type = info.type,
                label = NetworkMonitor.labelFor(info),
                currentArgs = args,
                currentScore = score ?: known?.score ?: existing?.takeIf { it.currentArgs == args }?.currentScore,
                currentSuccessRate = known?.successRate ?: existing?.takeIf { it.currentArgs == args }?.currentSuccessRate,
                currentVerifiedAt = now,
                history = newHistory,
                lastOptimizedAt = existing?.lastOptimizedAt,
                cooldownUntil = existing?.cooldownUntil,
            )
        }
    }

    suspend fun noteVerified(context: Context, key: String, ok: Boolean, now: Long) {
        mutate(context) { map ->
            map[key]?.let { profile ->
                map[key] = profile.copy(
                    currentVerifiedAt = if (ok) now else profile.currentVerifiedAt,
                )
            }
        }
    }

    suspend fun setCooldown(context: Context, key: String, until: Long) {
        mutate(context) { map ->
            map[key]?.let { profile ->
                map[key] = profile.copy(cooldownUntil = until)
            }
        }
    }

    private fun currentAsHistory(profile: NetworkProfile): ProfileHistoryEntry? =
        profile.currentArgs?.let { args ->
            ProfileHistoryEntry(
                args = args,
                score = profile.currentScore ?: 0,
                successRate = profile.currentSuccessRate ?: 0.0,
                lastVerifiedAt = profile.currentVerifiedAt ?: 0L,
                uses = 0,
            )
        }

    private suspend fun mutate(
        context: Context,
        change: (MutableMap<String, NetworkProfile>) -> Unit,
    ) {
        val app = context.applicationContext
        ensureLoaded(app)
        mutex.withLock {
            val map = state.value.toMutableMap()
            change(map)
            withContext(Dispatchers.IO) {
                try {
                    val file = AtomicFile(File(app.filesDir, FILE))
                    val output = file.startWrite()
                    try {
                        output.write(gson.toJson(map).toByteArray(Charsets.UTF_8))
                        file.finishWrite(output)
                        state.value = map
                    } catch (e: Exception) {
                        file.failWrite(output)
                        throw e
                    }
                } catch (e: Exception) {
                    Log.e("ProfileStore", "Failed to save profiles", e)
                }
            }
        }
    }
}
