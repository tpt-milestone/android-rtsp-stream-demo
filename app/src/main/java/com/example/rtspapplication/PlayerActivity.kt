package com.example.rtspapplication

import android.annotation.SuppressLint
import android.net.http.SslError
import android.os.Bundle
import android.util.Log
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.webkit.SslErrorHandler
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.GridLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.example.rtspapplication.databinding.ActivityPlayerBinding
import androidx.core.view.isVisible

class PlayerActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_IS_NATIVE = "extra_is_native"
        const val EXTRA_STREAM_COUNT = "extra_stream_count"
        const val EXTRA_RTSP_HOST = "extra_rtsp_host"
    }

    private lateinit var binding: ActivityPlayerBinding
    private val exoPlayers = mutableListOf<ExoPlayer>()

    private lateinit var perfTracker: PerformanceTracker
    private var exoMetrics: ExoPlayerMetricsCollector? = null
    private var lastSystemMetrics: PerformanceTracker.SystemMetrics? = null
    private var lastExoMetrics: ExoPlayerMetricsCollector.AggregateMetrics? = null
    private var isNativeMode = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityPlayerBinding.inflate(layoutInflater)
        WindowCompat.setDecorFitsSystemWindows(window, false)

        setContentView(binding.root)

        setSupportActionBar(binding.toolbar)
        binding.toolbar.setNavigationOnClickListener { onBackPressedDispatcher.onBackPressed() }

        ViewCompat.setOnApplyWindowInsetsListener(binding.toolbar) { view, insets ->
            val statusBarHeight = insets.getInsets(WindowInsetsCompat.Type.statusBars()).top
            view.setPadding(view.paddingLeft, statusBarHeight, view.paddingRight, view.paddingBottom)
            insets
        }

        val isNative = intent.getBooleanExtra(EXTRA_IS_NATIVE, true)
        val streamCount = intent.getIntExtra(EXTRA_STREAM_COUNT, 1)
        val rtspHost = intent.getStringExtra(EXTRA_RTSP_HOST) ?: "192.168.1.100"

        isNativeMode = isNative

        // Keep screen on during playback/testing
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        // Initialize system-level tracker
        perfTracker = PerformanceTracker(this)
        perfTracker.listener = object : PerformanceTracker.Listener {
            override fun onSystemMetricsUpdated(metrics: PerformanceTracker.SystemMetrics) {
                lastSystemMetrics = metrics
                updateStatsOverlay()
            }
        }

        if (isNative) {
            binding.toolbar.title = "RTSP in Native Player"
            setupExoPlayers(streamCount, rtspHost)

            // Attach ExoPlayer-specific metrics
            val collector = ExoPlayerMetricsCollector()
            collector.attach(exoPlayers)
            collector.listener = object : ExoPlayerMetricsCollector.Listener {
                override fun onExoMetricsUpdated(metrics: ExoPlayerMetricsCollector.AggregateMetrics) {
                    lastExoMetrics = metrics
                    updateStatsOverlay()
                }
            }
            exoMetrics = collector
        } else {
            binding.toolbar.title = "RTSP in WebView"
            setupWebViews(rtspHost)
        }
    }

    private fun setupExoPlayers(count: Int, rtspHost: String) {
        val container = binding.playerContainer
        val rtspUrl = "rtsp://$rtspHost:8554/stream"

        if (count == 1) {
            val playerView = createPlayerView(rtspUrl + "1")
            container.addView(
                playerView,
                0,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
            )
        } else {
            val gridLayout = createGridLayout(count) { i -> createPlayerView(rtspUrl + (i+1)) }
            container.addView(
                gridLayout,
                0,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
            )
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebViews(rtspHost: String) {
        val container = binding.playerContainer
        val webView = createWebView(rtspHost)
        container.addView(
            webView,
            0,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
    }

    @SuppressLint("UnsafeOptInUsageError")
    private fun createPlayerView(rtspUrl: String): PlayerView {
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                /* minBufferMs = */ 1000,
                /* maxBufferMs = */ 3000,
                /* bufferForPlaybackMs = */ 500,
                /* bufferForPlaybackAfterRebufferMs = */ 1000
            )
            .build()

        val player = ExoPlayer.Builder(this)
            .setLoadControl(loadControl)
            .build()
        val mediaItem = MediaItem.fromUri(rtspUrl)
        player.setMediaItem(mediaItem)
        player.prepare()
        player.playWhenReady = true
        exoPlayers.add(player)

        return PlayerView(this).apply {
            this.player = player
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createWebView(rtspHost: String): WebView {
        return WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.mediaPlaybackRequiresUserGesture = false
            settings.domStorageEnabled = true

            // Hardware acceleration is required for WebGPU
            setLayerType(View.LAYER_TYPE_HARDWARE, null)

            WebView.setWebContentsDebuggingEnabled(true)

            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    // Inject WebGPU diagnostic
                    view?.evaluateJavascript("""
                        (async function() {
                            if (!navigator.gpu) {
                                console.log('[WebGPU Diag] navigator.gpu is UNDEFINED - WebGPU not available in this WebView');
                                return;
                            }
                            console.log('[WebGPU Diag] navigator.gpu EXISTS');
                            try {
                                const adapter = await navigator.gpu.requestAdapter({ powerPreference: 'high-performance' });
                                if (!adapter) {
                                    console.log('[WebGPU Diag] requestAdapter returned null - GPU not on allowlist or not supported');
                                    console.log('[WebGPU Diag] User-Agent: ' + navigator.userAgent);
                                    return;
                                }
                                const info = await adapter.requestAdapterInfo();
                                console.log('[WebGPU Diag] Adapter: ' + JSON.stringify(info));
                                console.log('[WebGPU Diag] Features: ' + [...adapter.features].join(', '));
                            } catch(e) {
                                console.log('[WebGPU Diag] Error: ' + e.message);
                            }
                        })();
                    """.trimIndent(), null)
                }

                @Deprecated("Deprecated in Java")
                override fun onReceivedError(
                    view: WebView, errorCode: Int, description: String, failingUrl: String
                ) {
                    Log.e("WebView", "Error $errorCode: $description, URL: $failingUrl")
                }
                @SuppressLint("WebViewClientOnReceivedSslError")
                override fun onReceivedSslError(
                    view: WebView, handler: SslErrorHandler, error: SslError
                ) {
                    Log.e("WebView", "SSL Error: $error")
                    handler.proceed() // Only for debugging, not for production!
                }
            }

            // Capture console.log from JS
            webChromeClient = object : android.webkit.WebChromeClient() {
                override fun onConsoleMessage(consoleMessage: android.webkit.ConsoleMessage?): Boolean {
                    consoleMessage?.let {
                        Log.d("WebViewJS", "${it.message()} [${it.sourceId()}:${it.lineNumber()}]")
                    }
                    return true
                }
            }

            loadUrl("https://$rtspHost:5173/")
        }
    }

    private fun <T : View> createGridLayout(count: Int, factory: (Int) -> T): GridLayout {
        val isLandscape = resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
        val columns = if (isLandscape && count > 1) 2 else 1
        val rows = (count + columns - 1) / columns

        return GridLayout(this).apply {
            columnCount = columns
            rowCount = rows

            for (i in 0 until count) {
                val row = i / columns
                val col = i % columns

                val child = factory(i)
                val params = GridLayout.LayoutParams().apply {
                    rowSpec = GridLayout.spec(row, 1, 1f)
                    columnSpec = GridLayout.spec(col, 1, 1f)
                    width = 0
                    height = 0
                }
                addView(child, params)
            }
        }
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menu.add(0, 1, 0, "Toggle Stats").apply {
            setIcon(R.drawable.ic_bar_chart)
            setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
        }
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == 1) {
            val overlay = binding.statsOverlay
            overlay.visibility = if (overlay.isVisible) View.GONE else View.VISIBLE
            return true
        }
        return super.onOptionsItemSelected(item)
    }

    @SuppressLint("SetTextI18n")
    private fun updateStatsOverlay() {
        val sys = lastSystemMetrics ?: return
        val sb = StringBuilder()

        sb.appendLine("── System ──────────────")
        sb.appendLine("CPU:     %.1f%%".format(sys.cpuPercent))
        sb.appendLine("Mem:     %.1f MB (+%.1f MB)".format(sys.memoryMb, sys.memoryDeltaMb))
        sb.appendLine("Net:     %.1f KB/s".format(sys.networkKbps))
        sb.appendLine("Batt:    %d%% (-%d%%)".format(sys.batteryPercent, sys.batteryDrainPercent))

        if (isNativeMode) {
            val exo = lastExoMetrics
            if (exo != null) {
                sb.appendLine("── ExoPlayer ───────────")
                if (exo.anyFrozen) {
                    sb.appendLine("⚠️ FROZEN STREAM(S) ⚠️")
                }
                sb.appendLine("Avg FPS:   %.1f".format(exo.avgFps))
                sb.appendLine("Dropped:   %d total".format(exo.totalDroppedFrames))
                for (p in exo.perPlayer) {
                    val latStr = if (p.latencyMs >= 0) "${p.latencyMs}ms" else "..."
                    val freezeStr = if (p.isFrozen) {
                        " ⚠ FROZEN ${p.frozenForMs / 1000}s"
                    } else ""
                    val decoderTag = if (p.isHardwareDecoder) "HW" else "SW"
                    sb.appendLine("  P%d [%s]:%s".format(
                        p.playerIndex + 1, p.playbackState, freezeStr
                    ))
                    sb.appendLine("    fps=%.0f drop=%d stut=%d".format(
                        p.fps, p.droppedFrames, p.stutterCount
                    ))
                    sb.appendLine("    jitter=%.1fms lat=%s".format(
                        p.jitterMs, latStr
                    ))
                    sb.appendLine("    dec=%s (%s)".format(p.decoderName, decoderTag))
                    if (p.resolutionWidth > 0 && p.resolutionHeight > 0) {
                        sb.appendLine("    res=%dx%d".format(p.resolutionWidth, p.resolutionHeight))
                    }
                }
            }
        } else {
            sb.appendLine("── WebView ─────────────")
            sb.appendLine("(system metrics only)")
        }

        binding.statsOverlay.text = sb.toString().trimEnd()
    }

    override fun onStart() {
        super.onStart()
        perfTracker.start()
        exoMetrics?.start()
    }

    override fun onStop() {
        super.onStop()
        perfTracker.stop()
        exoMetrics?.stop()
        exoPlayers.forEach { it.pause() }
    }

    override fun onDestroy() {
        super.onDestroy()
        exoPlayers.forEach { it.release() }
        exoPlayers.clear()
    }
}
