// Panoramica ripresa da Homedroid (GPL-3.0, https://github.com/sudiptacmd/homedroid).
package com.marco.mlcontrol

import android.net.TrafficStats
import android.os.SystemClock
import java.io.File

/** Ultimi campioni di CPU e rete, per i grafici della panoramica. */
object Metrics {
    private const val MAX = 30
    val cpu = ArrayList<Int>()
    val down = ArrayList<Long>()
    val up = ArrayList<Long>()
    private var time = 0L
    private var rx = 0L
    private var tx = 0L

    /** Frequenza media dei core rispetto al massimo: il carico vero Android non lo lascia leggere. */
    private fun frequency(): Int? {
        fun read(f: File) = runCatching { f.readText().trim().toLong() }.getOrNull()
        val values = (0 until Runtime.getRuntime().availableProcessors()).mapNotNull {
            val dir = File("/sys/devices/system/cpu/cpu$it/cpufreq")
            val now = read(File(dir, "scaling_cur_freq")) ?: return@mapNotNull null
            val max = read(File(dir, "cpuinfo_max_freq"))?.takeIf { m -> m > 0 } ?: return@mapNotNull null
            (now * 100 / max).toInt()
        }
        return if (values.isEmpty()) null else values.average().toInt()
    }

    private fun <T> ArrayList<T>.push(value: T) {
        add(value)
        if (size > MAX) removeAt(0)
    }

    @Synchronized
    fun sample() {
        val now = SystemClock.elapsedRealtime()
        if (time != 0L && now - time < 3000) return
        val r = TrafficStats.getTotalRxBytes()
        val t = TrafficStats.getTotalTxBytes()
        if (time != 0L) {
            down.push(((r - rx).coerceAtLeast(0)) * 1000 / (now - time))
            up.push(((t - tx).coerceAtLeast(0)) * 1000 / (now - time))
        }
        frequency()?.let { cpu.push(it) }
        time = now
        rx = r
        tx = t
    }

    @Synchronized fun cpuList() = cpu.toList()
    @Synchronized fun downList() = down.toList()
    @Synchronized fun upList() = up.toList()
}
