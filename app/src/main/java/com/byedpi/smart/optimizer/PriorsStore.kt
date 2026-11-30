package com.byedpi.smart.optimizer

import android.content.Context
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import java.io.File

/**
 * Cumulative per-strategy statistics from previous optimization runs on this
 * device. Used only to order the candidate list (best-known first) so the
 * working strategy is usually found in the first stage. Stored locally,
 * nothing ever leaves the device.
 */
class PriorsStore(private val file: File) {

    data class Entry(
        val runs: Int = 0,
        val totalScore: Double = 0.0,
        val successRuns: Int = 0,
    ) {
        val averageScore: Double get() = if (runs == 0) 0.0 else totalScore / runs
        val successRate: Double get() = if (runs == 0) 0.0 else successRuns.toDouble() / runs
    }

    private val gson = Gson()
    private var cache: MutableMap<String, Entry>? = null

    fun priorValue(candidateId: String): Double {
        val entry = load()[candidateId] ?: return 0.0
        // Prefer strategies that both succeeded and scored high.
        // Entries that never worked are ordered strictly below untested ones.
        if (entry.runs > 0 && entry.successRuns == 0) return -1.0
        return entry.averageScore * entry.successRate
    }

    fun record(candidateId: String, score: Int?, success: Boolean) {
        val map = load()
        val previous = map[candidateId] ?: Entry()
        map[candidateId] = Entry(
            runs = previous.runs + 1,
            totalScore = previous.totalScore + (score ?: 0),
            successRuns = previous.successRuns + if (success) 1 else 0,
        )
        cache = map
        persist(map)
    }

    fun clear() {
        cache = mutableMapOf()
        persist(cache!!)
    }

    private fun load(): MutableMap<String, Entry> {
        cache?.let { return it }
        val map: MutableMap<String, Entry> = try {
            if (file.exists()) {
                val type = object : TypeToken<MutableMap<String, Entry>>() {}.type
                gson.fromJson(file.readText(), type) ?: mutableMapOf()
            } else {
                mutableMapOf()
            }
        } catch (_: Exception) {
            mutableMapOf()
        }
        cache = map
        return map
    }

    private fun persist(map: Map<String, Entry>) {
        try {
            file.parentFile?.mkdirs()
            file.writeText(gson.toJson(map))
        } catch (_: Exception) {
            // best-effort cache; losing it costs nothing but ordering
        }
    }

    companion object {
        private const val FILE = "strategy_priors.json"

        fun from(context: Context): PriorsStore =
            PriorsStore(File(context.applicationContext.filesDir, FILE))
    }
}
