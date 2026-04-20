package com.example.rtspapplication

import android.annotation.SuppressLint
import android.os.Handler
import android.os.Looper
import androidx.media3.common.Format
import androidx.media3.common.Player
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import kotlin.math.sqrt

/**
 * Collects per-player video metrics from ExoPlayer:
 * FPS (rendered frames/sec), dropped frames, and time-to-first-frame latency.
 */
@SuppressLint("UnsafeOptInUsageError")
class ExoPlayerMetricsCollector {

    data class PlayerMetrics(
        val playerIndex: Int,
        val fps: Double,
        val droppedFrames: Int,
        val totalDroppedFrames: Long,
        val latencyMs: Long,
        val isFrozen: Boolean,
        val frozenForMs: Long,
        val playbackState: String,
        val jitterMs: Double,
        val stutterCount: Int,
        val totalStutterCount: Long,
        val decoderName: String,
        val isHardwareDecoder: Boolean,
        val resolutionWidth: Int,
        val resolutionHeight: Int
    )

    data class AggregateMetrics(
        val perPlayer: List<PlayerMetrics>,
        val avgFps: Double,
        val totalDroppedFrames: Long,
        val anyFrozen: Boolean
    )

    interface Listener {
        fun onExoMetricsUpdated(metrics: AggregateMetrics)
    }

    var listener: Listener? = null

    private val handler = Handler(Looper.getMainLooper())
    private val intervalMs = 1000L
    private val trackers = mutableListOf<SinglePlayerTracker>()

    private val sampleRunnable = object : Runnable {
        override fun run() {
            sample()
            handler.postDelayed(this, intervalMs)
        }
    }

    fun attach(players: List<ExoPlayer>) {
        trackers.clear()
        players.forEachIndexed { index, player ->
            val tracker = SinglePlayerTracker(index, player)
            player.addAnalyticsListener(tracker)
            trackers.add(tracker)
        }
    }

    fun start() {
        trackers.forEach { it.resetDeltas() }
        handler.postDelayed(sampleRunnable, intervalMs)
    }

    fun stop() {
        handler.removeCallbacks(sampleRunnable)
    }

    private fun sample() {
        val perPlayer = trackers.map { it.snapshot() }
        val avgFps = if (perPlayer.isNotEmpty()) perPlayer.map { it.fps }.average() else 0.0
        val totalDropped = perPlayer.sumOf { it.totalDroppedFrames }
        val anyFrozen = perPlayer.any { it.isFrozen }

        listener?.onExoMetricsUpdated(
            AggregateMetrics(
                perPlayer = perPlayer,
                avgFps = avgFps,
                totalDroppedFrames = totalDropped,
                anyFrozen = anyFrozen
            )
        )
    }

    private class SinglePlayerTracker(
        private val index: Int,
        private val player: ExoPlayer
    ) : AnalyticsListener {

        private var prepareTimeMs = System.currentTimeMillis()
        private var firstFrameLatencyMs = -1L

        private var prevRenderedFrames = 0L
        private var currentRenderedFrames = 0L
        private var droppedFramesDelta = 0
        private var totalDroppedFrames = 0L

        // Freeze detection
        private var frozenSinceMs = 0L
        private var isFrozen = false
        private var hasRenderedFirstFrame = false

        // Jitter: track inter-frame intervals
        private var lastFrameTimeNs = 0L
        private val frameIntervals = mutableListOf<Long>() // nanoseconds between frames
        private var jitterMs = 0.0

        // Stutter: frame interval > 2× expected
        private var stutterCountDelta = 0
        private var totalStutterCount = 0L
        private var expectedFrameIntervalNs = 33_333_333L // default ~30fps, updated from format

        // Decoder info
        private var decoderName = "unknown"
        private var isHardwareDecoder = false

        // Resolution
        private var videoWidth = 0
        private var videoHeight = 0

        init {
            prepareTimeMs = System.currentTimeMillis()
        }


        override fun onDroppedVideoFrames(
            eventTime: AnalyticsListener.EventTime,
            droppedFrames: Int,
            elapsedMs: Long
        ) {
            droppedFramesDelta += droppedFrames
            totalDroppedFrames += droppedFrames
        }

        override fun onVideoDecoderInitialized(
            eventTime: AnalyticsListener.EventTime,
            decoderName: String,
            initializedTimestampMs: Long,
            initializationDurationMs: Long
        ) {
            this.decoderName = decoderName
            // Hardware decoders typically start with "OMX." or "c2." prefixes
            this.isHardwareDecoder = decoderName.startsWith("OMX.", ignoreCase = true)
                    || decoderName.startsWith("c2.", ignoreCase = true)
        }

        override fun onVideoInputFormatChanged(
            eventTime: AnalyticsListener.EventTime,
            format: Format,
            decoderReuseEvaluation: DecoderReuseEvaluation?
        ) {
            // Update expected frame interval from the stream's actual frame rate
            val frameRate = format.frameRate
            if (frameRate > 0) {
                expectedFrameIntervalNs = (1_000_000_000L / frameRate.toLong())
            }
            if (format.width > 0) videoWidth = format.width
            if (format.height > 0) videoHeight = format.height
        }

        override fun onRenderedFirstFrame(
            eventTime: AnalyticsListener.EventTime,
            output: Any,
            renderTimeMs: Long
        ) {
            hasRenderedFirstFrame = true
            lastFrameTimeNs = System.nanoTime()
            if (firstFrameLatencyMs < 0) {
                firstFrameLatencyMs = System.currentTimeMillis() - prepareTimeMs
            }
        }

        /**
         * Called for each rendered video frame. We use this to measure
         * inter-frame intervals for jitter and stutter detection.
         */
        override fun onVideoFrameProcessingOffset(
            eventTime: AnalyticsListener.EventTime,
            totalProcessingOffsetUs: Long,
            frameCount: Int
        ) {
            val now = System.nanoTime()
            if (lastFrameTimeNs > 0) {
                val intervalNs = now - lastFrameTimeNs
                frameIntervals.add(intervalNs)

                // Stutter: frame took more than 2× the expected interval
                if (intervalNs > expectedFrameIntervalNs * 2) {
                    stutterCountDelta++
                    totalStutterCount++
                }
            }
            lastFrameTimeNs = now
        }

        fun resetDeltas() {
            val counters = player.videoDecoderCounters
            prevRenderedFrames = counters?.renderedOutputBufferCount?.toLong() ?: 0L
            droppedFramesDelta = 0
            stutterCountDelta = 0
            frameIntervals.clear()
        }

        fun snapshot(): PlayerMetrics {
            val counters = player.videoDecoderCounters
            currentRenderedFrames = counters?.renderedOutputBufferCount?.toLong() ?: 0L
            val framesDelta = currentRenderedFrames - prevRenderedFrames
            val fps = framesDelta.toDouble() // per 1-second interval
            prevRenderedFrames = currentRenderedFrames

            val dropped = droppedFramesDelta
            droppedFramesDelta = 0

            // Jitter: standard deviation of inter-frame intervals
            if (frameIntervals.size >= 2) {
                val meanNs = frameIntervals.average()
                val variance = frameIntervals.map { (it - meanNs) * (it - meanNs) }.average()
                jitterMs = sqrt(variance) / 1_000_000.0
            }
            frameIntervals.clear()

            // Stutter
            val stutters = stutterCountDelta
            stutterCountDelta = 0

            // Freeze detection: frozen if first frame was rendered but no new frames in this interval
            val now = System.currentTimeMillis()
            if (hasRenderedFirstFrame && framesDelta == 0L) {
                if (!isFrozen) {
                    isFrozen = true
                    frozenSinceMs = now
                }
            } else {
                isFrozen = false
                frozenSinceMs = 0L
            }
            val frozenForMs = if (isFrozen) now - frozenSinceMs else 0L

            // Playback state
            val stateStr = when (player.playbackState) {
                Player.STATE_IDLE -> "IDLE"
                Player.STATE_BUFFERING -> "BUFFERING"
                Player.STATE_READY -> "READY"
                Player.STATE_ENDED -> "ENDED"
                else -> "UNKNOWN"
            }

            return PlayerMetrics(
                playerIndex = index,
                fps = fps,
                droppedFrames = dropped,
                totalDroppedFrames = totalDroppedFrames,
                latencyMs = firstFrameLatencyMs,
                isFrozen = isFrozen,
                frozenForMs = frozenForMs,
                playbackState = stateStr,
                jitterMs = jitterMs,
                stutterCount = stutters,
                totalStutterCount = totalStutterCount,
                decoderName = decoderName,
                isHardwareDecoder = isHardwareDecoder,
                resolutionWidth = videoWidth,
                resolutionHeight = videoHeight
            )
        }
    }
}

