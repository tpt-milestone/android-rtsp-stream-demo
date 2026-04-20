package com.example.rtspapplication

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.TrafficStats
import android.os.BatteryManager
import android.os.Debug
import android.os.Handler
import android.os.Looper
import android.os.Process
import java.io.RandomAccessFile

/**
 * Periodically samples system-level performance metrics:
 * CPU usage %, memory (PSS in MB), network throughput (KB/s).
 */
class PerformanceTracker(private val context: Context) {

    data class SystemMetrics(
        val cpuPercent: Double,
        val memoryMb: Double,
        val memoryDeltaMb: Double,
        val networkKbps: Double,
        val batteryPercent: Int,
        val batteryDrainPercent: Int
    )

    interface Listener {
        fun onSystemMetricsUpdated(metrics: SystemMetrics)
    }

    var listener: Listener? = null

    private val handler = Handler(Looper.getMainLooper())
    private val intervalMs = 1000L

    private var prevCpuTime = 0L
    private var prevWallTime = 0L
    private var prevRxBytes = 0L
    private var prevTxBytes = 0L
    private var prevTimestamp = 0L
    private var baselineMemoryMb = -1.0
    private var baselineBattery = -1

    // Rolling averages (5-second window) for smoother stats
    private val cpuHistory = ArrayDeque<Double>(5)
    private val netHistory = ArrayDeque<Double>(5)
    private val memHistory = ArrayDeque<Double>(5)
    private val rollingWindowSize = 5

    private val sampleRunnable = object : Runnable {
        override fun run() {
            sample()
            handler.postDelayed(this, intervalMs)
        }
    }

    fun start() {
        // Initialize baselines
        prevCpuTime = getProcessCpuTime()
        prevWallTime = System.nanoTime()
        prevRxBytes = TrafficStats.getUidRxBytes(Process.myUid()).coerceAtLeast(0)
        prevTxBytes = TrafficStats.getUidTxBytes(Process.myUid()).coerceAtLeast(0)
        prevTimestamp = System.currentTimeMillis()

        if (baselineMemoryMb < 0) {
            baselineMemoryMb = getMemoryPssMb()
        }

        if (baselineBattery < 0) {
            baselineBattery = getBatteryPercent()
        }

        handler.postDelayed(sampleRunnable, intervalMs)
    }

    fun stop() {
        handler.removeCallbacks(sampleRunnable)
    }

    private fun sample() {
        val now = System.nanoTime()
        val nowMs = System.currentTimeMillis()

        // CPU %
        val currentCpuTime = getProcessCpuTime()
        val cpuDelta = currentCpuTime - prevCpuTime
        val wallDelta = now - prevWallTime
        val cpuRaw = if (wallDelta > 0) {
            (cpuDelta.toDouble() / wallDelta.toDouble()) * 100.0
        } else 0.0
        prevCpuTime = currentCpuTime
        prevWallTime = now

        // Smooth CPU with rolling average
        cpuHistory.addLast(cpuRaw)
        if (cpuHistory.size > rollingWindowSize) cpuHistory.removeFirst()
        val cpuPercent = cpuHistory.average()

        // Memory
        val memRaw = getMemoryPssMb()
        memHistory.addLast(memRaw)
        if (memHistory.size > rollingWindowSize) memHistory.removeFirst()
        val memoryMb = memHistory.average()
        val memoryDelta = memoryMb - baselineMemoryMb

        // Network
        val currentRx = TrafficStats.getUidRxBytes(Process.myUid()).coerceAtLeast(0)
        val currentTx = TrafficStats.getUidTxBytes(Process.myUid()).coerceAtLeast(0)
        val timeDeltaMs = nowMs - prevTimestamp
        val bytesTransferred = (currentRx - prevRxBytes) + (currentTx - prevTxBytes)
        val netRaw = if (timeDeltaMs > 0) {
            (bytesTransferred.toDouble() / 1024.0) / (timeDeltaMs.toDouble() / 1000.0)
        } else 0.0
        prevRxBytes = currentRx
        prevTxBytes = currentTx
        prevTimestamp = nowMs

        // Smooth network with rolling average
        netHistory.addLast(netRaw)
        if (netHistory.size > rollingWindowSize) netHistory.removeFirst()
        val networkKbps = netHistory.average()

        // Battery
        val batteryPercent = getBatteryPercent()
        val batteryDrain = if (baselineBattery >= 0) baselineBattery - batteryPercent else 0

        listener?.onSystemMetricsUpdated(
            SystemMetrics(
                cpuPercent = cpuPercent,
                memoryMb = memoryMb,
                memoryDeltaMb = memoryDelta,
                networkKbps = networkKbps,
                batteryPercent = batteryPercent,
                batteryDrainPercent = batteryDrain
            )
        )
    }

    private fun getProcessCpuTime(): Long {
        return try {
            RandomAccessFile("/proc/self/stat", "r").use { reader ->
                val line = reader.readLine()
                val fields = line.substringAfter(") ").split(" ")
                // fields[11] = utime, fields[12] = stime (0-indexed after the split)
                val utime = fields[11].toLongOrNull() ?: 0L
                val stime = fields[12].toLongOrNull() ?: 0L
                // Convert jiffies to nanoseconds (1 jiffy = 10ms typically)
                (utime + stime) * 10_000_000L
            }
        } catch (e: Exception) {
            0L
        }
    }

    private fun getMemoryPssMb(): Double {
        val memInfo = Debug.MemoryInfo()
        Debug.getMemoryInfo(memInfo)
        return memInfo.totalPss / 1024.0
    }

    private fun getBatteryPercent(): Int {
        val batteryStatus = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = batteryStatus?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batteryStatus?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        return if (level >= 0) (level * 100 / scale) else -1
    }
}
