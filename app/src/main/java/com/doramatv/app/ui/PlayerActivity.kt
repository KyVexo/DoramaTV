package com.doramatv.app.ui

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.annotation.OptIn
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.doramatv.app.DoramaApp
import com.doramatv.app.R
import com.doramatv.app.data.StreamSource
import com.doramatv.app.data.WatchProgress
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

@OptIn(UnstableApi::class)
class PlayerActivity : AppCompatActivity() {

    private data class ServerOption(val key: String, val name: String, val tag: String)

    private val serverOptions = listOf(
        ServerOption("mixdrop", "Mixdrop", "MP4 directo · Verificado"),
        ServerOption("ok", "Ok", "MP4 · Ok.ru"),
        ServerOption("streamwish", "Streamwish", "HLS · Adaptativo"),
        ServerOption("vidhide", "VidHide", "HLS · Adaptativo"),
        ServerOption("voe", "Voe", "720p · H.264 HLS"),
        ServerOption("streamtape", "StreamTape", "MP4 · Respaldo"),
        ServerOption("uqload", "Uqload", "MP4 · Respaldo"),
        ServerOption("mp4upload", "MP4Upload", "AV1 · MP4")
    )

    private val speedOptions = floatArrayOf(1.0f, 1.25f, 1.5f)
    // 0=Off, 15/30/60=minutes, -1=end of episode
    private val sleepOptions = intArrayOf(0, 15, 30, 60, -1)

    private lateinit var app: DoramaApp
    private lateinit var playerView: PlayerView
    private lateinit var loadingBox: LinearLayout
    private lateinit var loadingText: TextView
    private lateinit var seekFeedbackBadge: TextView
    private lateinit var osd: FrameLayout
    private lateinit var titleView: TextView
    private lateinit var subtitleView: TextView
    private lateinit var codecBadge: TextView
    private lateinit var posView: TextView
    private lateinit var durView: TextView
    private lateinit var seekBar: SeekBar
    private lateinit var btnBack: TextView
    private lateinit var btnPlayPause: TextView
    private lateinit var btnSeekBack: TextView
    private lateinit var btnSeekFwd: TextView
    private lateinit var btnSkipIntro: TextView
    private lateinit var btnNext: TextView
    private lateinit var btnQuality: TextView
    private lateinit var btnSpeed: TextView
    private lateinit var btnSleep: TextView
    private lateinit var btnResize: TextView
    private lateinit var btnLang: TextView
    private lateinit var btnServer: TextView
    private lateinit var serverPickerPanel: LinearLayout
    private lateinit var serverPickerList: LinearLayout
    private lateinit var nextEpisodeCard: LinearLayout
    private lateinit var nextEpTitle: TextView
    private lateinit var nextEpCountdown: TextView
    private lateinit var btnNextEpNow: TextView
    private lateinit var btnNextEpCancel: TextView

    private var player: ExoPlayer? = null
    private var resolveJob: Job? = null
    private var preResolveJob: Job? = null
    private var preResolvedEpNum: Int = -1
    private var preResolvedSource: StreamSource? = null

    private var mediaId: String = ""
    private var slug: String = ""
    private var title: String = ""
    private var seasonNumber: Int = 1
    private var episodeNumber: Int = 1
    private var episodeSlug: String? = null
    private var isMovie: Boolean = false
    private var poster: String = ""
    private var backdrop: String? = null
    private var episodeNumbers: IntArray = IntArray(0)

    private var currentLangOverride: String? = null
    private var currentServerOverride: String? = null
    private var currentServerName: String = ""
    private var currentResolvedLang: String = ""
    private var lastStreamUrl: String? = null
    private var lastStreamMime: String = "video/mp4"
    private var lastStreamHeaders: Map<String, String> = emptyMap()
    private val failedServers = LinkedHashSet<String>()
    private var fallbackInProgress: Boolean = false
    private var networkRetryDone: Boolean = false
    private var serverPickerVisible: Boolean = false
    private var osdVisible: Boolean = true
    private var userSeeking: Boolean = false
    private var resizeModeIndex: Int = 0
    private var speedIndex: Int = 0
    private var sleepIndex: Int = 0
    private var availableHeights: List<Int> = emptyList()
    private var selectedMaxHeight: Int = 0 // 0 = Auto
    private var nextPromptDismissed: Boolean = false
    private var nextCountdownSec: Int = 15
    private var lastProgressSaveMs: Long = 0L

    private val handler = Handler(Looper.getMainLooper())
    private val hideOsdRunnable = Runnable { setOsdVisible(false) }
    private val hideFeedbackRunnable = Runnable { seekFeedbackBadge.visibility = View.GONE }
    private val sleepTimerRunnable = Runnable {
        saveProgressSnapshot(force = true)
        player?.pause()
        showFeedback("Temporizador finalizado")
        finish()
    }
    private val progressTicker = object : Runnable {
        override fun run() {
            updateProgressUi()
            saveProgressSnapshot(force = false)
            checkNextEpisodePrompt()
            handler.postDelayed(this, 1_000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_player)
        app = DoramaApp.instance

        mediaId = intent.getStringExtra(EXTRA_ID).orEmpty()
        slug = intent.getStringExtra(EXTRA_SLUG).orEmpty()
        title = intent.getStringExtra(EXTRA_TITLE).orEmpty()
        seasonNumber = intent.getIntExtra(EXTRA_SEASON, 1).coerceAtLeast(1)
        episodeNumber = intent.getIntExtra(EXTRA_EPISODE, 1).coerceAtLeast(1)
        episodeSlug = intent.getStringExtra(EXTRA_EPISODE_SLUG)?.takeIf { it.isNotEmpty() }
        isMovie = intent.getBooleanExtra(EXTRA_IS_MOVIE, false)
        poster = intent.getStringExtra(EXTRA_POSTER).orEmpty()
        backdrop = intent.getStringExtra(EXTRA_BACKDROP)?.takeIf { it.isNotEmpty() }
        episodeNumbers = intent.getIntArrayExtra(EXTRA_EPISODES) ?: IntArray(0)

        currentLangOverride = app.prefs.idioma
        currentServerOverride = app.prefs.servidor

        bindViews()
        setupControls()
        resolveAndPlay()
    }

    private fun bindViews() {
        playerView = findViewById(R.id.playerView)
        loadingBox = findViewById(R.id.playerLoading)
        loadingText = findViewById(R.id.playerLoadingText)
        seekFeedbackBadge = findViewById(R.id.seekFeedbackBadge)
        osd = findViewById(R.id.playerOsd)
        titleView = findViewById(R.id.playerTitle)
        subtitleView = findViewById(R.id.playerSubtitle)
        codecBadge = findViewById(R.id.playerCodecBadge)
        posView = findViewById(R.id.playerPos)
        durView = findViewById(R.id.playerDur)
        seekBar = findViewById(R.id.playerSeekBar)
        btnBack = findViewById(R.id.btnPlayerBack)
        btnPlayPause = findViewById(R.id.btnPlayerPlayPause)
        btnSeekBack = findViewById(R.id.btnPlayerSeekBack)
        btnSeekFwd = findViewById(R.id.btnPlayerSeekFwd)
        btnSkipIntro = findViewById(R.id.btnPlayerSkipIntro)
        btnNext = findViewById(R.id.btnPlayerNext)
        btnQuality = findViewById(R.id.btnPlayerQuality)
        btnSpeed = findViewById(R.id.btnPlayerSpeed)
        btnSleep = findViewById(R.id.btnPlayerSleep)
        btnResize = findViewById(R.id.btnPlayerResize)
        btnLang = findViewById(R.id.btnPlayerLang)
        btnServer = findViewById(R.id.btnPlayerServer)
        serverPickerPanel = findViewById(R.id.serverPickerPanel)
        serverPickerList = findViewById(R.id.serverPickerList)
        nextEpisodeCard = findViewById(R.id.nextEpisodeCard)
        nextEpTitle = findViewById(R.id.nextEpTitle)
        nextEpCountdown = findViewById(R.id.nextEpCountdown)
        btnNextEpNow = findViewById(R.id.btnNextEpNow)
        btnNextEpCancel = findViewById(R.id.btnNextEpCancel)
    }

    private fun showFeedback(msg: String) {
        seekFeedbackBadge.text = msg
        seekFeedbackBadge.visibility = View.VISIBLE
        handler.removeCallbacks(hideFeedbackRunnable)
        handler.postDelayed(hideFeedbackRunnable, 1_400L)
    }

    private fun setupControls() {
        updateHeaderText()
        btnBack.setOnClickListener { finish() }
        btnPlayPause.setOnFocusChangeListener { _, hasFocus ->
            btnPlayPause.setTextColor(
                ContextCompat.getColor(this, if (hasFocus) R.color.white else R.color.tv_dark_text)
            )
        }
        btnNextEpNow.setOnFocusChangeListener { _, hasFocus ->
            btnNextEpNow.setTextColor(
                ContextCompat.getColor(this, if (hasFocus) R.color.white else R.color.tv_dark_text)
            )
        }
        btnPlayPause.setOnClickListener { togglePlayPause(); scheduleOsdHide() }
        btnSeekBack.setOnClickListener { seekBy(-10_000L, "↺ -10s"); scheduleOsdHide() }
        btnSeekFwd.setOnClickListener { seekBy(10_000L, "+10s ↻"); scheduleOsdHide() }
        btnSkipIntro.visibility = if (isMovie) View.GONE else View.VISIBLE
        btnSkipIntro.setOnClickListener { seekBy(85_000L, "+85s Intro"); scheduleOsdHide() }
        btnNext.visibility = if (isMovie) View.GONE else View.VISIBLE
        btnNext.setOnClickListener { playNextEpisode() }
        btnQuality.setOnClickListener { cycleQuality(); scheduleOsdHide() }
        btnSpeed.setOnClickListener { cycleSpeed(); scheduleOsdHide() }
        btnSleep.setOnClickListener { cycleSleepTimer(); scheduleOsdHide() }
        btnResize.setOnClickListener { cycleResizeMode(); scheduleOsdHide() }
        btnLang.setOnClickListener {
            setServerPickerVisible(false)
            failedServers.clear()
            currentLangOverride = app.prefs.cycleIdioma()
            updateHeaderText()
            clearPreResolve()
            resolveAndPlay(keepPosition = true)
        }
        btnServer.setOnClickListener { setServerPickerVisible(!serverPickerVisible) }
        btnNextEpNow.setOnClickListener { playNextEpisode() }
        btnNextEpCancel.setOnClickListener {
            nextPromptDismissed = true
            nextEpisodeCard.visibility = View.GONE
        }

        seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onStartTrackingTouch(sb: SeekBar?) {
                userSeeking = true
                handler.removeCallbacks(hideOsdRunnable)
            }

            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    val dur = player?.duration?.takeIf { it > 0L } ?: 0L
                    posView.text = formatTime((dur * progress) / 1000L)
                }
            }

            override fun onStopTrackingTouch(sb: SeekBar?) {
                val p = player
                val dur = p?.duration?.takeIf { it > 0L } ?: 0L
                if (p != null && dur > 0L && sb != null) {
                    p.seekTo((dur * sb.progress) / 1000L)
                    saveProgressSnapshot(force = true)
                }
                userSeeking = false
                scheduleOsdHide()
            }
        })

        playerView.setOnClickListener {
            if (serverPickerVisible) setServerPickerVisible(false) else setOsdVisible(!osdVisible)
        }
    }

    private fun cycleResizeMode() {
        resizeModeIndex = (resizeModeIndex + 1) % 3
        when (resizeModeIndex) {
            1 -> {
                playerView.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FILL
                btnResize.text = "Llenar"
                showFeedback("Pantalla: Llenar")
            }
            2 -> {
                playerView.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                btnResize.text = "Zoom"
                showFeedback("Pantalla: Zoom")
            }
            else -> {
                playerView.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                btnResize.text = "Ajustar"
                showFeedback("Pantalla: Ajustar")
            }
        }
    }

    private fun cycleSpeed() {
        speedIndex = (speedIndex + 1) % speedOptions.size
        val spd = speedOptions[speedIndex]
        player?.setPlaybackSpeed(spd)
        val label = if (spd == 1.0f) "1.0x" else if (spd == 1.25f) "1.25x" else "1.5x"
        btnSpeed.text = label
        showFeedback("Velocidad: $label")
    }

    private fun cycleSleepTimer() {
        sleepIndex = (sleepIndex + 1) % sleepOptions.size
        handler.removeCallbacks(sleepTimerRunnable)
        when (val mins = sleepOptions[sleepIndex]) {
            0 -> {
                btnSleep.text = "⏱ Off"
                btnSleep.setTextColor(ContextCompat.getColor(this, R.color.white))
                showFeedback("Temporizador desactivado")
            }
            -1 -> {
                btnSleep.text = "⏱ Fin"
                btnSleep.setTextColor(ContextCompat.getColor(this, R.color.tv_warn))
                showFeedback("Apagar al terminar capítulo")
            }
            else -> {
                btnSleep.text = "⏱ ${mins}m"
                btnSleep.setTextColor(ContextCompat.getColor(this, R.color.tv_warn))
                handler.postDelayed(sleepTimerRunnable, mins * 60_000L)
                showFeedback("Apagar en $mins min")
            }
        }
    }

    private fun cycleQuality() {
        val exo = player ?: return
        if (availableHeights.size < 2) return
        val options = listOf(0) + availableHeights
        val nextIdx = (options.indexOf(selectedMaxHeight) + 1) % options.size
        selectedMaxHeight = options[nextIdx]
        val builder = exo.trackSelectionParameters.buildUpon()
        if (selectedMaxHeight == 0) {
            builder.clearVideoSizeConstraints()
            btnQuality.text = "HD: Auto"
            showFeedback("Calidad: Automática")
        } else {
            builder.setMaxVideoSize(Int.MAX_VALUE, selectedMaxHeight)
            btnQuality.text = "${selectedMaxHeight}p"
            showFeedback("Calidad máx.: ${selectedMaxHeight}p")
        }
        exo.trackSelectionParameters = builder.build()
    }

    private fun clearPreResolve() {
        preResolveJob?.cancel()
        preResolveJob = null
        preResolvedEpNum = -1
        preResolvedSource = null
    }

    private fun maybePreResolveNextEpisode(nextNum: Int) {
        if (isMovie || preResolvedEpNum == nextNum || preResolveJob?.isActive == true) return
        preResolvedEpNum = nextNum
        val nextSlug = "$slug-${seasonNumber}x$nextNum"
        preResolveJob = lifecycleScope.launch {
            try {
                val src = app.api.resolveStream(
                    mediaId = mediaId,
                    slug = slug,
                    isMovie = false,
                    seasonNumber = seasonNumber,
                    episodeNumber = nextNum,
                    episodeSlug = nextSlug,
                    overrideLang = currentLangOverride,
                    overrideServer = currentServerOverride,
                    excludeServers = emptySet(),
                    onStatus = null
                )
                if (preResolvedEpNum == nextNum) {
                    preResolvedSource = src
                }
            } catch (_: Exception) {
                if (preResolvedEpNum == nextNum) {
                    preResolvedSource = null
                }
            }
        }
    }

    private fun serverKeyForName(name: String): String =
        serverOptions.firstOrNull { it.name.equals(name, ignoreCase = true) }?.key ?: ""

    private fun findNextEpisodeNumber(): Int? {
        if (isMovie) return null
        return if (episodeNumbers.isNotEmpty()) {
            val idx = episodeNumbers.indexOf(episodeNumber)
            if (idx in 0 until episodeNumbers.lastIndex) episodeNumbers[idx + 1] else null
        } else {
            episodeNumber + 1
        }
    }

    private fun checkNextEpisodePrompt() {
        if (isMovie || sleepOptions[sleepIndex] == -1) return
        val p = player ?: return
        val dur = p.duration
        val pos = p.currentPosition
        if (dur <= 60_000L || pos <= 0L) return
        val remainingMs = dur - pos
        val nextNum = findNextEpisodeNumber() ?: return
        if (remainingMs in 1..45_000L) {
            maybePreResolveNextEpisode(nextNum)
            if (nextPromptDismissed) return
            if (nextEpisodeCard.visibility != View.VISIBLE) {
                nextCountdownSec = (remainingMs / 1000L).toInt().coerceIn(5, 15)
                nextEpTitle.text = "Siguiente: T$seasonNumber · Cap $nextNum"
                nextEpisodeCard.visibility = View.VISIBLE
                btnNextEpNow.requestFocus()
            } else if (p.isPlaying) {
                nextCountdownSec = (nextCountdownSec - 1).coerceAtLeast(0)
            }
            nextEpCountdown.text = if (nextCountdownSec > 0) "Iniciando en ${nextCountdownSec}s" else "Cargando…"
            if (nextCountdownSec == 0 && p.isPlaying) {
                playNextEpisode()
            }
        } else if (nextEpisodeCard.visibility == View.VISIBLE) {
            nextEpisodeCard.visibility = View.GONE
        }
    }

    private fun renderServerPicker() {
        serverPickerList.removeAllViews()
        val inflater = LayoutInflater.from(this)
        val activeKey = currentServerOverride ?: app.prefs.servidor
        val lastOkKey = app.prefs.lastWorkingServer
        var viewToFocus: View? = null

        for (opt in serverOptions) {
            val row = inflater.inflate(R.layout.item_server_option, serverPickerList, false)
            val nameView = row.findViewById<TextView>(R.id.srvName)
            val tagView = row.findViewById<TextView>(R.id.srvTag)
            val checkView = row.findViewById<TextView>(R.id.srvCheck)

            val isActive = currentServerName.equals(opt.name, ignoreCase = true)
            val isPref = activeKey == opt.key
            val isLastOk = lastOkKey == opt.key
            val hasFailed = failedServers.contains(opt.name)

            nameView.text = when {
                isActive -> "● ${opt.name}"
                hasFailed -> "× ${opt.name}"
                else -> opt.name
            }
            nameView.setTextColor(
                ContextCompat.getColor(
                    this,
                    when {
                        isActive -> R.color.tv_ok
                        hasFailed -> R.color.tv_muted
                        else -> R.color.white
                    }
                )
            )
            tagView.text = when {
                hasFailed -> "falló en este video"
                isActive -> "reproduciendo ahora · ${opt.tag}"
                isLastOk -> "★ último estable · ${opt.tag}"
                else -> opt.tag
            }
            tagView.setTextColor(
                ContextCompat.getColor(
                    this,
                    when {
                        hasFailed -> R.color.tv_error
                        isActive || isLastOk -> R.color.tv_ok
                        else -> R.color.tv_muted
                    }
                )
            )
            checkView.visibility = if (isActive || (currentServerName.isEmpty() && isPref)) View.VISIBLE else View.INVISIBLE

            row.setOnClickListener {
                app.prefs.servidor = opt.key
                currentServerOverride = opt.key
                failedServers.clear()
                clearPreResolve()
                setServerPickerVisible(false)
                updateHeaderText()
                resolveAndPlay(keepPosition = true)
            }
            if (isActive || (viewToFocus == null && isPref)) viewToFocus = row
            serverPickerList.addView(row)
        }
        viewToFocus?.requestFocus()
    }

    private fun setServerPickerVisible(show: Boolean) {
        serverPickerVisible = show
        serverPickerPanel.visibility = if (show) View.VISIBLE else View.GONE
        if (show) {
            setOsdVisible(true)
            handler.removeCallbacks(hideOsdRunnable)
            renderServerPicker()
        } else {
            btnServer.requestFocus()
            scheduleOsdHide()
        }
    }

    private fun updateHeaderText() {
        titleView.text = title
        val epText = if (isMovie) "Película" else "T$seasonNumber · Episodio $episodeNumber"
        val langDisplay = currentResolvedLang.ifEmpty { app.prefs.idiomaShort() }
        val srvDisplay = currentServerName.ifEmpty { app.prefs.serverShortName() }
        subtitleView.text = "$epText · $langDisplay · $srvDisplay"
        btnLang.text = app.prefs.idiomaShort()
        btnServer.text = "$srvDisplay ▾"
    }

    private fun buildLoadControl(): DefaultLoadControl {
        return if (app.prefs.lowRamMode) {
            DefaultLoadControl.Builder()
                .setBufferDurationsMs(10_000, 22_000, 1_500, 3_000)
                .setPrioritizeTimeOverSizeThresholds(false)
                .build()
        } else {
            DefaultLoadControl.Builder()
                .setBufferDurationsMs(15_000, 45_000, 2_000, 4_000)
                .build()
        }
    }

    private fun resolveAndPlay(keepPosition: Boolean = false, preloaded: StreamSource? = null) {
        val resumePos = if (keepPosition) {
            player?.currentPosition ?: 0L
        } else {
            app.prefs.getProgressFor(slug, seasonNumber, episodeNumber)
        }

        fallbackInProgress = false
        networkRetryDone = false
        nextPromptDismissed = false
        availableHeights = emptyList()
        selectedMaxHeight = 0
        btnQuality.visibility = View.GONE
        btnQuality.text = "HD: Auto"
        nextEpisodeCard.visibility = View.GONE
        resolveJob?.cancel()
        releasePlayer()

        if (preloaded != null) {
            currentServerName = preloaded.serverName
            currentResolvedLang = preloaded.language
            lastStreamUrl = preloaded.url
            lastStreamMime = preloaded.mimeType
            lastStreamHeaders = preloaded.headers
            loadingBox.visibility = View.VISIBLE
            loadingText.text = "Iniciando ${preloaded.serverName}…"
            updateHeaderText()
            startExoPlayer(preloaded.url, preloaded.mimeType, preloaded.headers, resumePos)
            return
        }

        loadingBox.visibility = View.VISIBLE
        loadingText.text = getString(R.string.resolving_video)
        updateHeaderText()

        resolveJob = lifecycleScope.launch {
            try {
                val src = app.api.resolveStream(
                    mediaId = mediaId,
                    slug = slug,
                    isMovie = isMovie,
                    seasonNumber = seasonNumber,
                    episodeNumber = episodeNumber,
                    episodeSlug = episodeSlug,
                    overrideLang = currentLangOverride,
                    overrideServer = currentServerOverride,
                    excludeServers = failedServers,
                    onStatus = { msg -> runOnUiThread { loadingText.text = msg } }
                )
                currentServerName = src.serverName
                currentResolvedLang = src.language
                lastStreamUrl = src.url
                lastStreamMime = src.mimeType
                lastStreamHeaders = src.headers
                updateHeaderText()
                startExoPlayer(src.url, src.mimeType, src.headers, resumePos)
            } catch (e: Exception) {
                loadingText.text = e.message ?: "No se pudo reproducir desde Doramasia"
                setOsdVisible(true)
                btnServer.requestFocus()
            }
        }
    }

    private fun tryNextServerFallback(reason: String) {
        if (fallbackInProgress) return
        if (currentServerName.isNotEmpty()) failedServers.add(currentServerName)
        if (failedServers.size >= serverOptions.size) {
            loadingBox.visibility = View.VISIBLE
            loadingText.text = "$reason (sin más servidores disponibles)"
            setOsdVisible(true)
            return
        }
        fallbackInProgress = true
        loadingBox.visibility = View.VISIBLE
        loadingText.text = "$reason — cambiando de servidor…"
        handler.postDelayed({ resolveAndPlay(keepPosition = true) }, 450L)
    }

    private fun startExoPlayer(url: String, mimeType: String, headers: Map<String, String>, resumePosMs: Long) {
        val renderersFactory = DefaultRenderersFactory(this)
            .setEnableDecoderFallback(true)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF)

        val exo = ExoPlayer.Builder(this, renderersFactory)
            .setLoadControl(buildLoadControl())
            .build()
        player = exo
        playerView.player = exo
        exo.setPlaybackSpeed(speedOptions[speedIndex])

        val dsFactory = DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(12_000)
            .setReadTimeoutMs(15_000)
            .setUserAgent(headers["User-Agent"] ?: "Mozilla/5.0")
            .setDefaultRequestProperties(headers)

        val isHls = mimeType.contains("mpegurl", ignoreCase = true) || url.contains(".m3u8", ignoreCase = true)
        val mediaItem = MediaItem.Builder()
            .setUri(url)
            .setMimeType(if (isHls) MimeTypes.APPLICATION_M3U8 else MimeTypes.VIDEO_MP4)
            .build()

        val source = if (isHls) {
            HlsMediaSource.Factory(dsFactory).createMediaSource(mediaItem)
        } else {
            ProgressiveMediaSource.Factory(dsFactory).createMediaSource(mediaItem)
        }

        exo.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                when (state) {
                    Player.STATE_BUFFERING -> loadingBox.visibility = View.VISIBLE
                    Player.STATE_READY -> {
                        loadingBox.visibility = View.GONE
                        networkRetryDone = false
                        val key = serverKeyForName(currentServerName)
                        if (key.isNotEmpty() && app.prefs.lastWorkingServer != key) {
                            app.prefs.lastWorkingServer = key
                        }
                        updateProgressUi()
                        scheduleOsdHide()
                    }
                    Player.STATE_ENDED -> {
                        app.prefs.markEpisodeWatched(slug, seasonNumber, episodeNumber)
                        saveProgressSnapshot(force = true)
                        if (sleepOptions[sleepIndex] == -1) {
                            showFeedback("Capítulo terminado · Cerrando")
                            finish()
                        } else if (!isMovie && findNextEpisodeNumber() != null) {
                            playNextEpisode()
                        } else {
                            finish()
                        }
                    }
                    else -> Unit
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                btnPlayPause.text = if (isPlaying) "⏸ Pausa" else "▶ Reanudar"
            }

            override fun onTracksChanged(tracks: Tracks) {
                var hasVideoTrack = false
                var hasSupportedVideo = false
                var codecLabel = "VIDEO"
                var height = 0
                val heights = LinkedHashSet<Int>()

                for (group in tracks.groups) {
                    if (group.type == C.TRACK_TYPE_VIDEO) {
                        for (i in 0 until group.length) {
                            hasVideoTrack = true
                            val fmt = group.getTrackFormat(i)
                            val mime = fmt.sampleMimeType.orEmpty()
                            if (group.isTrackSupported(i)) {
                                hasSupportedVideo = true
                                if (fmt.height > 0) heights.add(fmt.height)
                                if (fmt.height >= height) {
                                    height = fmt.height
                                    codecLabel = when {
                                        mime.contains("av01") -> "AV1"
                                        mime.contains("hevc") -> "HEVC"
                                        mime.contains("avc") -> "H.264"
                                        else -> "HW"
                                    }
                                }
                            }
                        }
                    }
                }
                if (hasVideoTrack && !hasSupportedVideo) {
                    codecBadge.text = "SIN CÓDEC"
                    codecBadge.setTextColor(ContextCompat.getColor(this@PlayerActivity, R.color.tv_error))
                    tryNextServerFallback("Códec no soportado en esta TV")
                    return
                }
                if (hasSupportedVideo) {
                    val res = if (height > 0) " · ${height}p" else ""
                    codecBadge.text = "$codecLabel$res HW"
                    codecBadge.setTextColor(ContextCompat.getColor(this@PlayerActivity, R.color.tv_ok))
                }
                availableHeights = heights.sortedDescending()
                btnQuality.visibility = if (availableHeights.size >= 2) View.VISIBLE else View.GONE
            }

            override fun onPlayerError(error: PlaybackException) {
                // Phase 1: single auto-reconnect on transient Wi-Fi / IO drop before changing server
                val isIo = error.errorCode in setOf(
                    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
                    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
                    PlaybackException.ERROR_CODE_IO_UNSPECIFIED
                )
                val cachedUrl = lastStreamUrl
                if (isIo && !networkRetryDone && !cachedUrl.isNullOrEmpty()) {
                    networkRetryDone = true
                    val pos = player?.currentPosition ?: resumePosMs
                    loadingBox.visibility = View.VISIBLE
                    loadingText.text = "Reconectando con $currentServerName…"
                    handler.postDelayed({
                        if (!isFinishing && !isDestroyed) {
                            releasePlayer()
                            startExoPlayer(cachedUrl, lastStreamMime, lastStreamHeaders, pos)
                        }
                    }, 1_500L)
                    return
                }
                tryNextServerFallback("Error en ${currentServerName.ifEmpty { "servidor" }}")
            }
        })

        exo.setMediaSource(source)
        exo.prepare()
        if (resumePosMs > 5_000L) exo.seekTo(resumePosMs)
        exo.playWhenReady = true
        setOsdVisible(true)
        btnPlayPause.requestFocus()
        handler.removeCallbacks(progressTicker)
        handler.post(progressTicker)
    }

    private fun togglePlayPause() {
        val p = player ?: return
        p.playWhenReady = !p.playWhenReady
    }

    private fun seekBy(deltaMs: Long, label: String? = null) {
        val p = player ?: return
        val dur = p.duration.takeIf { it > 0L } ?: Long.MAX_VALUE
        val target = (p.currentPosition + deltaMs).coerceIn(0L, dur)
        p.seekTo(target)
        updateProgressUi()
        saveProgressSnapshot(force = true)
        if (label != null) showFeedback(label)
    }

    private fun playNextEpisode() {
        val nextEp = findNextEpisodeNumber() ?: return
        saveProgressSnapshot(force = true)
        val cached = if (preResolvedEpNum == nextEp) preResolvedSource else null
        clearPreResolve()
        episodeNumber = nextEp
        episodeSlug = "$slug-${seasonNumber}x$episodeNumber"
        failedServers.clear()
        nextEpisodeCard.visibility = View.GONE
        resolveAndPlay(keepPosition = false, preloaded = cached)
    }

    private fun updateProgressUi() {
        if (userSeeking) return
        val p = player ?: return
        val pos = p.currentPosition.coerceAtLeast(0L)
        val dur = p.duration.takeIf { it > 0L } ?: 0L
        posView.text = formatTime(pos)
        durView.text = formatTime(dur)
        if (dur > 0L) seekBar.progress = ((pos * 1000L) / dur).toInt().coerceIn(0, 1000)
    }

    private fun saveProgressSnapshot(force: Boolean) {
        val now = SystemClock.elapsedRealtime()
        if (!force && now - lastProgressSaveMs < PROGRESS_SAVE_INTERVAL_MS) return
        val p = player ?: return
        val pos = p.currentPosition.coerceAtLeast(0L)
        val dur = p.duration.takeIf { it > 0L } ?: 0L
        if (pos < 5_000L) return
        lastProgressSaveMs = now
        app.prefs.saveWatchProgress(
            WatchProgress(
                id = mediaId,
                slug = slug,
                title = title,
                isMovie = isMovie,
                poster = poster,
                backdrop = backdrop,
                seasonNumber = seasonNumber,
                episodeNumber = episodeNumber,
                episodeSlug = episodeSlug,
                positionMs = pos,
                durationMs = dur,
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    private fun setOsdVisible(show: Boolean) {
        osdVisible = show
        osd.visibility = if (show) View.VISIBLE else View.GONE
        if (show) scheduleOsdHide()
    }

    private fun scheduleOsdHide() {
        handler.removeCallbacks(hideOsdRunnable)
        if (!serverPickerVisible && player?.isPlaying == true) {
            handler.postDelayed(hideOsdRunnable, 4_500L)
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) {
            if (event.keyCode == KeyEvent.KEYCODE_BACK && serverPickerVisible) {
                setServerPickerVisible(false)
                return true
            }
            if (event.keyCode == KeyEvent.KEYCODE_BACK && nextEpisodeCard.visibility == View.VISIBLE) {
                nextPromptDismissed = true
                nextEpisodeCard.visibility = View.GONE
                return true
            }
            if (!osdVisible && nextEpisodeCard.visibility != View.VISIBLE) {
                when (event.keyCode) {
                    KeyEvent.KEYCODE_DPAD_LEFT -> { seekBy(-10_000L, "↺ -10s"); return true }
                    KeyEvent.KEYCODE_DPAD_RIGHT -> { seekBy(10_000L, "+10s ↻"); return true }
                    KeyEvent.KEYCODE_DPAD_CENTER,
                    KeyEvent.KEYCODE_ENTER,
                    KeyEvent.KEYCODE_DPAD_UP,
                    KeyEvent.KEYCODE_DPAD_DOWN -> {
                        setOsdVisible(true)
                        btnPlayPause.requestFocus()
                        return true
                    }
                }
            }
            if (osdVisible) scheduleOsdHide()
            when (event.keyCode) {
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> { togglePlayPause(); return true }
                KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { seekBy(10_000L, "+10s ↻"); return true }
                KeyEvent.KEYCODE_MEDIA_REWIND -> { seekBy(-10_000L, "↺ -10s"); return true }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun releasePlayer() {
        handler.removeCallbacks(progressTicker)
        player?.release()
        player = null
    }

    override fun onPause() {
        super.onPause()
        saveProgressSnapshot(force = true)
        player?.pause()
    }

    override fun onDestroy() {
        super.onDestroy()
        resolveJob?.cancel()
        clearPreResolve()
        handler.removeCallbacksAndMessages(null)
        releasePlayer()
    }

    private fun formatTime(ms: Long): String {
        val total = (ms / 1000L).coerceAtLeast(0L)
        val m = total / 60L
        val s = total % 60L
        return if (m >= 60L) "%d:%02d:%02d".format(m / 60L, m % 60L, s) else "%02d:%02d".format(m, s)
    }

    companion object {
        private const val PROGRESS_SAVE_INTERVAL_MS = 12_000L
        const val EXTRA_ID = "id"
        const val EXTRA_SLUG = "slug"
        const val EXTRA_TITLE = "title"
        const val EXTRA_IS_MOVIE = "is_movie"
        const val EXTRA_POSTER = "poster"
        const val EXTRA_BACKDROP = "backdrop"
        const val EXTRA_SEASON = "season"
        const val EXTRA_EPISODE = "episode"
        const val EXTRA_EPISODE_SLUG = "episode_slug"
        const val EXTRA_EPISODES = "episodes"
    }
}
