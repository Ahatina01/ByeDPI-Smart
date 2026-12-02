package com.byedpi.smart.measure

/** Fixed-capacity ring buffer with O(1) add and cheap snapshotting. */
class RollingStats<T>(private val capacity: Int) {

    private val items = ArrayDeque<T>(capacity)

    val size: Int get() = items.size

    fun add(item: T) {
        if (items.size == capacity) {
            items.removeFirst()
        }
        items.addLast(item)
    }

    fun snapshot(): List<T> = items.toList()

    fun clear() = items.clear()

    companion object {
        fun medianOf(values: List<Long>): Long? {
            if (values.isEmpty()) return null
            val sorted = values.sorted()
            val mid = sorted.size / 2
            return if (sorted.size % 2 == 1) sorted[mid] else (sorted[mid - 1] + sorted[mid]) / 2
        }

        /** Interquartile range - a robust jitter measure. */
        fun iqrOf(values: List<Long>): Long? {
            if (values.isEmpty()) return null
            if (values.size < 4) return 0L
            val sorted = values.sorted()
            val q1 = sorted[sorted.size / 4]
            val q3 = sorted[sorted.size * 3 / 4]
            return q3 - q1
        }
    }
}
