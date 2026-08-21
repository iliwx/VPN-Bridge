package com.techube.vpnbridge.core

/**
 * Converts the proxy's cumulative byte counters into a rolling per-second series that the
 * UI can draw. Kept deliberately allocation-light: it is sampled once per second forever
 * while sharing is on.
 */
class Throughput(val capacity: Int = 60) {

    private val down = ArrayDeque<Float>()
    private val up = ArrayDeque<Float>()
    private var lastDownTotal = 0L
    private var lastUpTotal = 0L
    private var lastStamp = 0L

    var downRate: Float = 0f; private set   // bytes/second
    var upRate: Float = 0f; private set
    var peak: Float = 16 * 1024f; private set

    fun sample(downTotal: Long, upTotal: Long, nowMillis: Long = System.currentTimeMillis()) {
        if (lastStamp == 0L) {
            lastStamp = nowMillis; lastDownTotal = downTotal; lastUpTotal = upTotal
            return
        }
        val seconds = ((nowMillis - lastStamp).coerceAtLeast(1)) / 1000f
        downRate = ((downTotal - lastDownTotal).coerceAtLeast(0) / seconds)
        upRate = ((upTotal - lastUpTotal).coerceAtLeast(0) / seconds)
        lastStamp = nowMillis; lastDownTotal = downTotal; lastUpTotal = upTotal

        push(down, downRate)
        push(up, upRate)
        peak = maxOf(16 * 1024f, (down + up).maxOrNull() ?: 0f)
    }

    fun reset() {
        down.clear(); up.clear()
        lastDownTotal = 0; lastUpTotal = 0; lastStamp = 0
        downRate = 0f; upRate = 0f; peak = 16 * 1024f
    }

    fun downSeries(): List<Float> = down.toList()
    fun upSeries(): List<Float> = up.toList()

    private fun push(target: ArrayDeque<Float>, value: Float) {
        target.addLast(value)
        while (target.size > capacity) target.removeFirst()
    }

    companion object {
        fun format(bytesPerSecond: Float): String = when {
            bytesPerSecond >= 1024 * 1024 -> String.format("%.1f MB/s", bytesPerSecond / (1024 * 1024))
            bytesPerSecond >= 1024 -> String.format("%.0f KB/s", bytesPerSecond / 1024)
            else -> String.format("%.0f B/s", bytesPerSecond)
        }
    }
}
