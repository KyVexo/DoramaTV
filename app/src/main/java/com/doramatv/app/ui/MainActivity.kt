package com.doramatv.app.ui

import android.content.ContentValues
import android.content.Intent
import android.content.res.ColorStateList
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import java.io.File
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.widget.NestedScrollView
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.doramatv.app.DoramaApp
import com.doramatv.app.R
import com.doramatv.app.data.DoramasiaApi
import com.doramatv.app.data.EpisodeItem
import com.doramatv.app.data.MediaItem
import com.doramatv.app.data.RowSection
import com.doramatv.app.data.SeriesDetail
import com.doramatv.app.util.AppUpdater
import com.doramatv.app.util.UpdateInfo
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private enum class Screen { HOME, SEARCH, MOVIES, DORAMAS, GENRES, SETTINGS, DETAIL }

    private data class NavEntry(val screen: Screen, val label: String, val iconRes: Int)

    private data class GridFilter(
        val key: String,
        val label: String,
        val sort: String = "POPULARITY_DESC",
        val isFinish: Boolean? = null,
        val country: String? = null
    )

    private val navEntries = listOf(
        NavEntry(Screen.HOME, "Inicio", R.drawable.ic_home),
        NavEntry(Screen.SEARCH, "Buscar", R.drawable.ic_search),
        NavEntry(Screen.MOVIES, "Películas", R.drawable.ic_movies),
        NavEntry(Screen.DORAMAS, "Doramas", R.drawable.ic_series),
        NavEntry(Screen.GENRES, "Géneros", R.drawable.ic_genres),
        NavEntry(Screen.SETTINGS, "Ajustes", R.drawable.ic_settings)
    )

    private lateinit var app: DoramaApp
    private lateinit var leftRail: LinearLayout
    private lateinit var brandText: View
    private lateinit var railSrvText: TextView
    private lateinit var navContainer: LinearLayout
    private lateinit var stage: FrameLayout
    private lateinit var langBadge: TextView
    private lateinit var serverBadge: TextView
    private lateinit var clockView: TextView
    private lateinit var toastView: TextView
    private lateinit var updateOverlay: View
    private lateinit var updateMeta: TextView
    private lateinit var updateNotes: TextView
    private lateinit var updateProgress: ProgressBar
    private lateinit var updateStatus: TextView
    private lateinit var btnUpdateLater: TextView
    private lateinit var btnUpdateNow: TextView
    private lateinit var exitOverlay: View
    private lateinit var btnExitCancel: TextView
    private lateinit var btnExitConfirm: TextView

    private val navViews = ArrayList<View>()
    private val navLabels = ArrayList<TextView>()
    private var currentScreen = Screen.HOME
    private var prevScreen = Screen.HOME
    private var homeRowsCache: List<RowSection>? = null
    private var currentDetail: SeriesDetail? = null
    private var activeDetailSeason = 1
    private var searchQuery = ""
    private var loadJob: Job? = null
    private var pageJob: Job? = null
    private var railExpanded = false
    private var pendingApkFile: java.io.File? = null
    private var isDownloadingUpdate = false
    private var lastFocusedBeforeExit: View? = null

    private val handler = Handler(Looper.getMainLooper())
    private val hideToast = Runnable { toastView.visibility = View.GONE }
    private val clockTick = object : Runnable {
        override fun run() {
            clockView.text = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
            handler.postDelayed(this, 30_000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        app = DoramaApp.instance

        leftRail = findViewById(R.id.leftRail)
        brandText = findViewById(R.id.brandText)
        railSrvText = findViewById(R.id.railSrvText)
        navContainer = findViewById(R.id.navContainer)
        stage = findViewById(R.id.stageContainer)
        langBadge = findViewById(R.id.tvLangBadge)
        serverBadge = findViewById(R.id.tvServerBadge)
        clockView = findViewById(R.id.tvClock)
        toastView = findViewById(R.id.tvToast)
        updateOverlay = findViewById(R.id.updateOverlay)
        updateMeta = findViewById(R.id.updateMeta)
        updateNotes = findViewById(R.id.updateNotes)
        updateProgress = findViewById(R.id.updateProgress)
        updateStatus = findViewById(R.id.updateStatus)
        btnUpdateLater = findViewById(R.id.btnUpdateLater)
        btnUpdateNow = findViewById(R.id.btnUpdateNow)
        exitOverlay = findViewById(R.id.exitOverlay)
        btnExitCancel = findViewById(R.id.btnExitCancel)
        btnExitConfirm = findViewById(R.id.btnExitConfirm)

        btnUpdateNow.setOnFocusChangeListener { _, hasFocus ->
            btnUpdateNow.setTextColor(
                ContextCompat.getColor(this, if (hasFocus) R.color.white else R.color.tv_dark_text)
            )
        }
        btnUpdateLater.setOnClickListener {
            if (!isDownloadingUpdate) updateOverlay.visibility = View.GONE
        }

        btnExitConfirm.setOnFocusChangeListener { _, hasFocus ->
            btnExitConfirm.setTextColor(
                ContextCompat.getColor(this, if (hasFocus) R.color.white else R.color.tv_dark_text)
            )
        }
        btnExitCancel.setOnClickListener { hideExitDialog() }
        btnExitConfirm.setOnClickListener { finish() }
        exitOverlay.setOnClickListener { hideExitDialog() }

        buildNavRail()
        updateHudBadges()

        langBadge.setOnClickListener {
            app.prefs.cycleIdioma()
            updateHudBadges()
            showToast("Idioma: ${app.prefs.idiomaLabel()}")
            if (currentScreen == Screen.SETTINGS) showSettings()
        }
        serverBadge.setOnClickListener {
            app.prefs.cycleServidor()
            updateHudBadges()
            showToast("Servidor: ${app.prefs.serverDisplayName()}")
            if (currentScreen == Screen.SETTINGS) showSettings()
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    updateOverlay.visibility == View.VISIBLE -> {
                        if (!isDownloadingUpdate) updateOverlay.visibility = View.GONE
                    }
                    exitOverlay.visibility == View.VISIBLE -> hideExitDialog()
                    currentScreen == Screen.DETAIL -> navigate(prevScreen)
                    currentScreen != Screen.HOME -> navigate(Screen.HOME)
                    else -> showExitDialog()
                }
            }
        })

        navigate(Screen.HOME)

        // Block 1: Reclaim ~2.5 MB on TV Box by removing old downloaded update APKs
        AppUpdater.cleanupOldApks(this)

        // Silent auto-check at most once every 12 hours
        val now = System.currentTimeMillis()
        if (now - app.prefs.lastUpdateCheckMs > 12L * 60L * 60L * 1000L) {
            checkForUpdates(manual = false)
        }
    }

    override fun onResume() {
        super.onResume()
        updateHudBadges()
        handler.removeCallbacks(clockTick)
        handler.post(clockTick)
        // Resume installation if user just granted "unknown sources" permission
        val apk = pendingApkFile
        if (apk != null && apk.exists() && AppUpdater.canInstallPackages(this)) {
            pendingApkFile = null
            updateOverlay.visibility = View.GONE
            AppUpdater.installApk(this, apk)
            return
        }
        if (currentScreen == Screen.HOME && homeRowsCache != null) {
            showHome(useCache = true)
        }
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(clockTick)
    }

    // Phase 4: Free bitmap RAM aggressively when handing foreground to PlayerActivity on low-RAM TVs
    override fun onStop() {
        super.onStop()
        if (app.prefs.lowRamMode) {
            app.imageLoader.clearMemory()
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun setRailExpanded(expanded: Boolean) {
        if (railExpanded == expanded) return
        railExpanded = expanded
        leftRail.post {
            val lp = leftRail.layoutParams
            lp.width = dp(if (expanded) 196 else 68)
            leftRail.layoutParams = lp
            val vis = if (expanded) View.VISIBLE else View.GONE
            brandText.visibility = vis
            railSrvText.visibility = vis
            navLabels.forEach { it.visibility = vis }
        }
    }

    private fun buildNavRail() {
        navContainer.removeAllViews()
        navViews.clear()
        navLabels.clear()
        val inflater = LayoutInflater.from(this)
        for (entry in navEntries) {
            val v = inflater.inflate(R.layout.item_nav, navContainer, false)
            val icon = v.findViewById<ImageView>(R.id.navIcon)
            val label = v.findViewById<TextView>(R.id.navLabel)
            icon.setImageResource(entry.iconRes)
            label.text = entry.label
            v.setOnFocusChangeListener { _, hasFocus ->
                if (hasFocus) {
                    setRailExpanded(true)
                } else {
                    handler.postDelayed({
                        if (navViews.none { it.hasFocus() }) setRailExpanded(false)
                    }, 60L)
                }
            }
            v.setOnClickListener {
                setRailExpanded(false)
                navigate(entry.screen)
            }
            navContainer.addView(v)
            navViews.add(v)
            navLabels.add(label)
        }
    }

    private fun updateNavSelection() {
        val activeScreen = if (currentScreen == Screen.DETAIL) prevScreen else currentScreen
        navEntries.forEachIndexed { idx, entry ->
            val v = navViews.getOrNull(idx) ?: return@forEachIndexed
            val selected = entry.screen == activeScreen
            v.isSelected = selected
            val icon = v.findViewById<ImageView>(R.id.navIcon)
            val tint = ContextCompat.getColor(
                this,
                if (selected) R.color.white else R.color.tv_text_secondary
            )
            icon.imageTintList = ColorStateList.valueOf(tint)
        }
    }

    private fun updateHudBadges() {
        langBadge.text = app.prefs.idiomaShort()
        val srv = app.prefs.serverShortName()
        serverBadge.text = "● $srv"
        railSrvText.text = srv
        val colorRes = when (app.prefs.servidor) {
            "voe" -> R.color.tv_warn
            else -> R.color.tv_ok
        }
        serverBadge.setTextColor(ContextCompat.getColor(this, colorRes))
        railSrvText.setTextColor(ContextCompat.getColor(this, colorRes))
    }

    private fun showToast(msg: String) {
        toastView.text = msg
        toastView.visibility = View.VISIBLE
        handler.removeCallbacks(hideToast)
        handler.postDelayed(hideToast, 2_400L)
    }

    private fun navigate(screen: Screen) {
        loadJob?.cancel()
        pageJob?.cancel()
        if (screen != Screen.DETAIL) {
            prevScreen = currentScreen.takeIf { it != Screen.DETAIL } ?: Screen.HOME
        }
        currentScreen = screen
        updateNavSelection()
        when (screen) {
            Screen.HOME -> showHome(useCache = homeRowsCache != null)
            Screen.SEARCH -> showSearch()
            Screen.MOVIES -> showGrid(
                title = "Películas",
                subtitle = "Catálogo asiático HD · doramasia.com",
                isMovie = true,
                genreSlug = null
            )
            Screen.DORAMAS -> showGrid(
                title = "Doramas",
                subtitle = "Series coreanas, chinas, japonesas y tailandesas",
                isMovie = false,
                genreSlug = null
            )
            Screen.GENRES -> showGenres()
            Screen.SETTINGS -> showSettings()
            Screen.DETAIL -> Unit
        }
    }

    private fun setStageView(layoutRes: Int): View {
        stage.removeAllViews()
        val v = LayoutInflater.from(this).inflate(layoutRes, stage, false)
        stage.addView(v)
        return v
    }

    private fun showHome(useCache: Boolean) {
        val root = setStageView(R.layout.view_home)
        val scroll = root.findViewById<NestedScrollView>(R.id.homeScroll)
        val heroBackdrop = root.findViewById<ImageView>(R.id.heroBackdrop)
        val heroBadge = root.findViewById<TextView>(R.id.heroBadge)
        val heroMeta = root.findViewById<TextView>(R.id.heroMeta)
        val heroTitle = root.findViewById<TextView>(R.id.heroTitle)
        val heroOverview = root.findViewById<TextView>(R.id.heroOverview)
        val btnPlay = root.findViewById<TextView>(R.id.btnHeroPlay)
        val btnEps = root.findViewById<TextView>(R.id.btnHeroEpisodes)
        val statusBox = root.findViewById<View>(R.id.homeStatus)
        val statusText = root.findViewById<TextView>(R.id.homeStatusText)
        val btnRetry = root.findViewById<TextView>(R.id.btnHomeRetry)
        val rowsContainer = root.findViewById<LinearLayout>(R.id.homeRowsContainer)

        val revealHero = View.OnFocusChangeListener { v, hasFocus ->
            if (hasFocus) {
                if (app.prefs.lowRamMode) scroll.scrollTo(0, 0) else scroll.smoothScrollTo(0, 0)
            }
            if (v === btnPlay) {
                btnPlay.setTextColor(ContextCompat.getColor(this, if (hasFocus) R.color.white else R.color.tv_dark_text))
            }
            if (app.prefs.lowRamMode) {
                v.scaleX = 1f; v.scaleY = 1f
            } else {
                val scale = if (hasFocus) 1.05f else 1f
                v.animate().scaleX(scale).scaleY(scale).setDuration(110L).start()
            }
            v.elevation = if (hasFocus && !app.prefs.lowRamMode) 8f else 0f
        }
        btnPlay.onFocusChangeListener = revealHero
        btnEps.onFocusChangeListener = revealHero

        fun bindRows(rows: List<RowSection>) {
            statusBox.visibility = View.GONE
            rowsContainer.removeAllViews()

            val hero = rows.flatMap { it.items }.firstOrNull { !it.isMovie && !it.backdrop.isNullOrBlank() }
                ?: rows.firstOrNull()?.items?.firstOrNull()
            if (hero != null) {
                heroTitle.text = hero.title
                heroBadge.text = if (hero.isMovie) "PELÍCULA" else "EN EMISIÓN"
                heroMeta.text = listOfNotNull(
                    hero.country.takeIf { it.isNotEmpty() },
                    hero.year.takeIf { it.isNotEmpty() },
                    hero.episodesOnline.takeIf { it > 0 }?.let { "$it episodios" }
                ).joinToString(" · ")
                heroOverview.text = hero.overview.ifEmpty { "Disponible en HD en Doramasia." }
                app.imageLoader.load(hero.backdrop ?: hero.poster, heroBackdrop, 960, 540)
                btnPlay.setOnClickListener {
                    openPlayer(hero.id, hero.slug, hero.title, hero.isMovie, hero.poster, hero.backdrop, 1, 1, null, emptyList())
                }
                btnEps.setOnClickListener { openDetail(hero) }
            }

            val cont = app.prefs.getContinueWatching()
            val progressMap = HashMap<String, Int>()
            cont.forEach { progressMap[it.slug] = it.progressPercent }
            val allRows = ArrayList<RowSection>()
            if (cont.isNotEmpty()) {
                allRows.add(
                    RowSection(
                        id = "continue",
                        title = getString(R.string.continue_watching),
                        subtitle = "Mantén OK para quitar",
                        isWide = true,
                        items = cont.map {
                            MediaItem(
                                id = it.id,
                                slug = it.slug,
                                title = it.title,
                                isMovie = it.isMovie,
                                poster = it.poster,
                                backdrop = it.backdrop,
                                badge = if (it.isMovie) "PELÍCULA" else "${it.seasonNumber}x${it.episodeNumber}",
                                seasonNumber = it.seasonNumber,
                                episodeNumber = it.episodeNumber,
                                episodeSlug = it.episodeSlug
                            )
                        }
                    )
                )
            }

            // Phase 2: Local Favorites ("Mi Lista")
            val favs = app.prefs.getFavorites()
            if (favs.isNotEmpty()) {
                allRows.add(
                    RowSection(
                        id = "favorites",
                        title = "Mi Lista",
                        subtitle = "Guardado local",
                        isWide = false,
                        items = favs
                    )
                )
            }

            allRows.addAll(rows)

            val inflater = LayoutInflater.from(this)
            for (row in allRows) {
                val rowView = inflater.inflate(R.layout.item_row, rowsContainer, false)
                rowView.findViewById<TextView>(R.id.rowTitle).text = row.title
                rowView.findViewById<TextView>(R.id.rowSubtitle).text = row.subtitle
                val rv = rowView.findViewById<RecyclerView>(R.id.rowRecycler)
                rv.layoutManager = LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
                if (row.isWide) {
                    val onLong: ((MediaItem) -> Unit)? = if (row.id == "continue") {
                        { removed ->
                            app.prefs.removeFromContinueWatching(removed.slug)
                            showToast("Quitado de Continuar viendo")
                            showHome(useCache = true)
                        }
                    } else null
                    val adapter = WideCardAdapter(app.imageLoader, app.prefs, progressMap, onLong) { item ->
                        if (row.id == "continue") {
                            openPlayer(
                                item.id, item.slug, item.title, item.isMovie, item.poster, item.backdrop,
                                item.seasonNumber, item.episodeNumber, item.episodeSlug, emptyList()
                            )
                        } else {
                            openDetail(item)
                        }
                    }
                    rv.adapter = adapter
                    adapter.submit(row.items)
                } else {
                    val adapter = PosterAdapter(app.imageLoader, app.prefs, false, progressMap) { item ->
                        openDetail(item)
                    }
                    rv.adapter = adapter
                    adapter.submit(row.items)
                }
                rowsContainer.addView(rowView)
            }
            btnPlay.requestFocus()
        }

        if (useCache && homeRowsCache != null) {
            bindRows(homeRowsCache!!)
            return
        }

        statusBox.visibility = View.VISIBLE
        statusText.text = getString(R.string.loading)
        btnRetry.visibility = View.GONE
        btnRetry.setOnClickListener { showHome(useCache = false) }

        loadJob = lifecycleScope.launch {
            try {
                val rows = app.api.loadHome()
                homeRowsCache = rows
                if (currentScreen == Screen.HOME) bindRows(rows)
            } catch (e: Exception) {
                if (currentScreen == Screen.HOME) {
                    statusText.text = e.message ?: "Error al conectar con Doramasia"
                    btnRetry.visibility = View.VISIBLE
                    btnRetry.requestFocus()
                }
            }
        }
    }

    private fun openDetail(item: MediaItem) {
        if (currentScreen != Screen.DETAIL) prevScreen = currentScreen
        currentScreen = Screen.DETAIL
        updateNavSelection()
        loadJob?.cancel()
        pageJob?.cancel()

        val root = setStageView(R.layout.view_detail)
        val scroll = root.findViewById<NestedScrollView>(R.id.detailScroll)
        val backdrop = root.findViewById<ImageView>(R.id.detailBackdrop)
        val poster = root.findViewById<ImageView>(R.id.detailPoster)
        val kindBadge = root.findViewById<TextView>(R.id.detailKindBadge)
        val yearView = root.findViewById<TextView>(R.id.detailYear)
        val metaExtra = root.findViewById<TextView>(R.id.detailMetaExtra)
        val titleView = root.findViewById<TextView>(R.id.detailTitle)
        val overviewView = root.findViewById<TextView>(R.id.detailOverview)
        val btnPlay = root.findViewById<TextView>(R.id.btnDetailPlay)
        val btnLang = root.findViewById<TextView>(R.id.btnDetailLang)
        val btnFav = root.findViewById<TextView>(R.id.btnDetailFav)
        val btnBack = root.findViewById<TextView>(R.id.btnDetailBack)
        val btnMarkSeason = root.findViewById<TextView>(R.id.btnDetailMarkSeason)
        val seasonsBox = root.findViewById<LinearLayout>(R.id.detailSeasonsContainer)
        val status = root.findViewById<TextView>(R.id.detailStatus)
        val epRecycler = root.findViewById<RecyclerView>(R.id.detailEpisodesRecycler)
        val simHeader = root.findViewById<TextView>(R.id.detailSimilarHeader)
        val simRecycler = root.findViewById<RecyclerView>(R.id.detailSimilarRecycler)

        epRecycler.layoutManager = GridLayoutManager(this, 4)
        simRecycler.layoutManager = LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)

        titleView.text = item.title
        kindBadge.text = if (item.isMovie) "PELÍCULA" else "DORAMA"
        yearView.text = item.year.ifEmpty { "HD" }
        metaExtra.text = item.country
        overviewView.text = item.overview
        btnLang.text = "Audio: ${app.prefs.idiomaShort()}"
        app.imageLoader.load(item.poster, poster, 260, 380)
        app.imageLoader.load(item.backdrop ?: item.poster, backdrop, 960, 540)

        fun refreshFavButton(media: MediaItem) {
            val isFav = app.prefs.isFavorite(media.slug)
            btnFav.text = if (isFav) "✓ En Mi Lista" else "+ Mi Lista"
            btnFav.setTextColor(
                ContextCompat.getColor(this, if (isFav) R.color.tv_ok else R.color.white)
            )
        }
        refreshFavButton(item)

        val revealHeader = View.OnFocusChangeListener { v, hasFocus ->
            if (hasFocus) {
                if (app.prefs.lowRamMode) scroll.scrollTo(0, 0) else scroll.smoothScrollTo(0, 0)
            }
            if (v === btnPlay) {
                btnPlay.setTextColor(ContextCompat.getColor(this, if (hasFocus) R.color.white else R.color.tv_dark_text))
            }
            if (app.prefs.lowRamMode) {
                v.scaleX = 1f; v.scaleY = 1f
            } else {
                val sc = if (hasFocus) 1.05f else 1f
                v.animate().scaleX(sc).scaleY(sc).setDuration(110L).start()
            }
            v.elevation = if (hasFocus && !app.prefs.lowRamMode) 8f else 0f
        }
        btnPlay.onFocusChangeListener = revealHeader
        btnLang.onFocusChangeListener = revealHeader
        btnFav.onFocusChangeListener = revealHeader
        btnBack.onFocusChangeListener = revealHeader

        btnBack.setOnClickListener { navigate(prevScreen) }
        btnLang.setOnClickListener {
            app.prefs.cycleIdioma()
            updateHudBadges()
            btnLang.text = "Audio: ${app.prefs.idiomaShort()}"
            showToast("Idioma: ${app.prefs.idiomaLabel()}")
        }
        btnFav.setOnClickListener {
            val cur = currentDetail?.let {
                MediaItem(
                    id = it.id, slug = it.slug, title = it.title, originalTitle = it.originalTitle,
                    isMovie = it.isMovie, poster = it.poster, backdrop = it.backdrop,
                    overview = it.overview, year = it.year, country = it.country
                )
            } ?: item
            val added = app.prefs.toggleFavorite(cur)
            refreshFavButton(cur)
            showToast(if (added) "Guardado en Mi Lista" else "Quitado de Mi Lista")
        }

        status.visibility = View.VISIBLE
        status.text = getString(R.string.loading)

        fun renderEpisodes(detail: SeriesDetail, episodes: List<EpisodeItem>) {
            status.visibility = View.GONE
            val adapter = EpisodeAdapter(
                imageLoader = app.imageLoader,
                prefs = app.prefs,
                seriesSlug = detail.slug,
                onLongClick = { ep ->
                    val watched = app.prefs.toggleEpisodeWatched(detail.slug, ep.seasonNumber, ep.episodeNumber)
                    showToast(if (watched) "Cap ${ep.episodeNumber} marcado como visto" else "Cap ${ep.episodeNumber} marcado como no visto")
                }
            ) { ep ->
                openPlayer(
                    detail.id, detail.slug, detail.title, detail.isMovie,
                    detail.poster, detail.backdrop, ep.seasonNumber, ep.episodeNumber, ep.slug,
                    episodes.map { it.episodeNumber }
                )
            }
            epRecycler.adapter = adapter
            adapter.submit(episodes)

            // Block 4: Toggle entire active season watched/unwatched
            if (!detail.isMovie && episodes.isNotEmpty()) {
                val epNums = episodes.map { it.episodeNumber }
                val seasonNum = episodes.first().seasonNumber
                fun refreshMarkSeasonBtn() {
                    val allDone = app.prefs.areAllEpisodesWatched(detail.slug, seasonNum, epNums)
                    btnMarkSeason.text = if (allDone) "↺ Desmarcar T$seasonNum" else "✓ Marcar T$seasonNum vista"
                    btnMarkSeason.setTextColor(
                        ContextCompat.getColor(this, if (allDone) R.color.tv_ok else R.color.tv_highlight)
                    )
                }
                btnMarkSeason.visibility = View.VISIBLE
                refreshMarkSeasonBtn()
                btnMarkSeason.setOnClickListener {
                    val allDone = app.prefs.areAllEpisodesWatched(detail.slug, seasonNum, epNums)
                    app.prefs.markSeasonWatched(detail.slug, seasonNum, epNums, watched = !allDone)
                    adapter.notifyDataSetChanged()
                    refreshMarkSeasonBtn()
                    showToast(if (!allDone) "Temporada $seasonNum marcada como vista" else "Temporada $seasonNum desmarcada")
                }
            } else {
                btnMarkSeason.visibility = View.GONE
            }

            // Phase 2: Smart "Continuar T·Cap" button
            val last = app.prefs.getLastContinueForSlug(detail.slug)
            if (detail.isMovie) {
                btnPlay.text = if (last != null && last.positionMs > 10_000L) "▶  Continuar Película" else "▶  Reproducir Película"
                btnPlay.setOnClickListener {
                    openPlayer(detail.id, detail.slug, detail.title, true, detail.poster, detail.backdrop, 1, 1, null, emptyList())
                }
            } else if (last != null) {
                val epState = app.prefs.getEpisodeProgress(detail.slug, last.seasonNumber, last.episodeNumber)
                val targetS = last.seasonNumber
                val targetE = if (epState?.watched == true) last.episodeNumber + 1 else last.episodeNumber
                btnPlay.text = "▶  Continuar T$targetS · Cap $targetE"
                btnPlay.setOnClickListener {
                    openPlayer(
                        detail.id, detail.slug, detail.title, false, detail.poster, detail.backdrop,
                        targetS, targetE, "${detail.slug}-${targetS}x$targetE", episodes.map { it.episodeNumber }
                    )
                }
            } else {
                val first = episodes.firstOrNull()
                btnPlay.text = "▶  Ver T$activeDetailSeason · Cap ${first?.episodeNumber ?: 1}"
                btnPlay.setOnClickListener {
                    openPlayer(
                        detail.id, detail.slug, detail.title, false, detail.poster, detail.backdrop,
                        first?.seasonNumber ?: activeDetailSeason, first?.episodeNumber ?: 1, first?.slug,
                        episodes.map { it.episodeNumber }
                    )
                }
            }
        }

        fun renderSeasons(detail: SeriesDetail) {
            seasonsBox.removeAllViews()
            if (detail.isMovie || detail.seasons.size <= 1) return
            for (sNum in detail.seasons) {
                val tab = TextView(this).apply {
                    text = "Temporada $sNum"
                    textSize = 12f
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                    setTextColor(ContextCompat.getColor(this@MainActivity, R.color.white))
                    setBackgroundResource(R.drawable.bg_season_tab)
                    isFocusable = true
                    isClickable = true
                    isSelected = (sNum == activeDetailSeason)
                    setPadding(dp(14), dp(7), dp(14), dp(7))
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { marginStart = dp(8) }
                    setOnClickListener {
                        if (activeDetailSeason == sNum) return@setOnClickListener
                        activeDetailSeason = sNum
                        renderSeasons(detail)
                        status.visibility = View.VISIBLE
                        status.text = "Cargando temporada $sNum…"
                        lifecycleScope.launch {
                            try {
                                val eps = app.api.loadSeasonEpisodes(
                                    detail.slug, sNum, detail.backdrop ?: detail.poster
                                )
                                if (currentScreen == Screen.DETAIL && activeDetailSeason == sNum) {
                                    renderEpisodes(detail, eps)
                                }
                            } catch (e: Exception) {
                                status.text = e.message ?: "Error al cargar episodios"
                            }
                        }
                    }
                }
                seasonsBox.addView(tab)
            }
        }

        loadJob = lifecycleScope.launch {
            try {
                val detail = app.api.loadDetail(item.slug, item.isMovie)
                currentDetail = detail
                activeDetailSeason = detail.seasons.firstOrNull() ?: 1
                if (currentScreen != Screen.DETAIL) return@launch
                titleView.text = detail.title
                yearView.text = detail.year.ifEmpty { "HD" }
                metaExtra.text = listOfNotNull(
                    detail.country.takeIf { it.isNotEmpty() },
                    if (!detail.isMovie) "${detail.seasons.size} temp." else null
                ).joinToString(" · ")
                overviewView.text = detail.overview.ifEmpty { "Disponible en Doramasia." }
                app.imageLoader.load(detail.poster, poster, 260, 380)
                app.imageLoader.load(detail.backdrop ?: detail.poster, backdrop, 960, 540)
                renderSeasons(detail)
                renderEpisodes(detail, detail.episodes)
                btnPlay.requestFocus()

                // Phase 3: Load "Recomendados" asynchronously
                val similars = app.api.loadSimilar(detail.id, detail.isMovie, 12)
                if (currentScreen == Screen.DETAIL && similars.isNotEmpty()) {
                    simHeader.visibility = View.VISIBLE
                    simRecycler.visibility = View.VISIBLE
                    val simAdapter = PosterAdapter(app.imageLoader, app.prefs) { rec ->
                        openDetail(rec)
                    }
                    simRecycler.adapter = simAdapter
                    simAdapter.submit(similars)
                }
            } catch (e: Exception) {
                if (currentScreen == Screen.DETAIL) {
                    status.visibility = View.VISIBLE
                    status.text = e.message ?: "No se pudo cargar el detalle"
                    btnBack.requestFocus()
                }
            }
        }
    }

    // Phase 3: Infinite pagination + quick filter chips (Populares, En emisión, Recientes, País)
    private fun showGrid(
        title: String,
        subtitle: String,
        isMovie: Boolean? = null,
        genreSlug: String? = null,
        showBackToGenres: Boolean = false
    ) {
        val root = setStageView(R.layout.view_grid)
        root.findViewById<TextView>(R.id.gridTitle).text = title
        root.findViewById<TextView>(R.id.gridSubtitle).text = subtitle
        val btnBack = root.findViewById<TextView>(R.id.btnGridBack)
        val filtersScroll = root.findViewById<View>(R.id.gridFiltersScroll)
        val filtersBox = root.findViewById<LinearLayout>(R.id.gridFiltersContainer)
        val status = root.findViewById<TextView>(R.id.gridStatus)
        val rv = root.findViewById<RecyclerView>(R.id.gridRecycler)
        val loadingMore = root.findViewById<TextView>(R.id.gridLoadingMore)

        if (showBackToGenres) {
            btnBack.visibility = View.VISIBLE
            applyTvFocusScale(btnBack, app.prefs.lowRamMode)
            btnBack.setOnClickListener { navigate(Screen.GENRES) }
        }

        val filters = when {
            genreSlug != null -> listOf(
                GridFilter("all", "Todos"),
                GridFilter("kr", "Corea", country = "corea"),
                GridFilter("cn", "China", country = "china"),
                GridFilter("jp", "Japón", country = "japon"),
                GridFilter("th", "Tailandia", country = "tailandia")
            )
            isMovie == true -> listOf(
                GridFilter("pop", "Populares", sort = "POPULARITY_DESC"),
                GridFilter("new", "Recientes", sort = "CREATEDAT_DESC"),
                GridFilter("kr", "Corea", country = "corea"),
                GridFilter("cn", "China", country = "china"),
                GridFilter("jp", "Japón", country = "japon"),
                GridFilter("th", "Tailandia", country = "tailandia")
            )
            else -> listOf(
                GridFilter("pop", "Populares", sort = "POPULARITY_DESC"),
                GridFilter("air", "En emisión", sort = "CREATEDAT_DESC", isFinish = false),
                GridFilter("new", "Recientes", sort = "CREATEDAT_DESC"),
                GridFilter("kr", "Corea", country = "corea"),
                GridFilter("cn", "China", country = "china"),
                GridFilter("jp", "Japón", country = "japon"),
                GridFilter("th", "Tailandia", country = "tailandia")
            )
        }

        var activeFilter = filters.first()
        var currentPage = 1
        var isLoadingPage = false
        var hasMore = true

        val lm = GridLayoutManager(this, 5)
        rv.layoutManager = lm
        val adapter = PosterAdapter(app.imageLoader, app.prefs, fillGridWidth = true) { item ->
            openDetail(item)
        }
        rv.adapter = adapter

        suspend fun fetchPage(page: Int): List<MediaItem> = when {
            genreSlug != null -> app.api.loadGenre(genreSlug, page, country = activeFilter.country)
            isMovie == true -> app.api.loadMovies(page, sort = activeFilter.sort, country = activeFilter.country)
            else -> app.api.loadDoramas(
                page, sort = activeFilter.sort, isFinish = activeFilter.isFinish, country = activeFilter.country
            )
        }

        fun loadInitial(focusFirstCard: Boolean) {
            loadJob?.cancel()
            pageJob?.cancel()
            currentPage = 1
            isLoadingPage = false
            hasMore = true
            loadingMore.visibility = View.GONE
            status.visibility = View.VISIBLE
            status.text = getString(R.string.loading)
            adapter.submit(emptyList())

            loadJob = lifecycleScope.launch {
                try {
                    val items = fetchPage(1)
                    if (items.isEmpty()) {
                        hasMore = false
                        status.text = getString(R.string.no_results)
                    } else {
                        hasMore = items.size >= 15
                        status.visibility = View.GONE
                        adapter.submit(items)
                        if (focusFirstCard) {
                            rv.post {
                                val first = rv.findViewHolderForAdapterPosition(0)?.itemView
                                (first?.findViewById<View>(R.id.cardSurface) ?: first)?.requestFocus()
                            }
                        }
                    }
                } catch (e: Exception) {
                    status.text = e.message ?: "Error al cargar el catálogo"
                }
            }
        }

        fun loadNextPage() {
            if (isLoadingPage || !hasMore) return
            isLoadingPage = true
            loadingMore.visibility = View.VISIBLE
            val nextPage = currentPage + 1
            pageJob = lifecycleScope.launch {
                try {
                    val more = fetchPage(nextPage)
                    val added = adapter.appendItems(more)
                    if (added > 0) currentPage = nextPage
                    hasMore = more.size >= 15 && added > 0
                } catch (_: Exception) {
                    hasMore = false
                } finally {
                    isLoadingPage = false
                    loadingMore.visibility = View.GONE
                }
            }
        }

        rv.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                if (dy <= 0) return
                val lastVisible = lm.findLastVisibleItemPosition()
                if (lastVisible >= adapter.itemCount - 10) {
                    loadNextPage()
                }
            }
        })

        fun renderChips() {
            filtersScroll.visibility = View.VISIBLE
            filtersBox.removeAllViews()
            for (f in filters) {
                val chip = TextView(this).apply {
                    text = f.label
                    textSize = 12f
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                    setTextColor(ContextCompat.getColor(this@MainActivity, R.color.white))
                    setBackgroundResource(R.drawable.bg_season_tab)
                    isFocusable = true
                    isClickable = true
                    isSelected = (f.key == activeFilter.key)
                    setPadding(dp(14), dp(6), dp(14), dp(6))
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { marginEnd = dp(8) }
                    setOnClickListener {
                        if (activeFilter.key == f.key) return@setOnClickListener
                        activeFilter = f
                        renderChips()
                        loadInitial(focusFirstCard = false)
                    }
                }
                filtersBox.addView(chip)
            }
        }

        renderChips()
        loadInitial(focusFirstCard = true)
    }

    private fun showGenres() {
        val root = setStageView(R.layout.view_genres)
        val rv = root.findViewById<RecyclerView>(R.id.genresRecycler)
        rv.layoutManager = GridLayoutManager(this, 4)
        rv.setHasFixedSize(false)

        val savedCovers = app.prefs.getGenreCovers()
        val adapter = GenreAdapter(
            DoramasiaApi.GENEROS,
            app.imageLoader,
            app.prefs,
            savedCovers
        ) { genre ->
            showGrid(
                title = genre.name,
                subtitle = "Doramas y películas · /generos/${genre.slug}",
                isMovie = null,
                genreSlug = genre.slug,
                showBackToGenres = true
            )
        }
        rv.adapter = adapter
        rv.post {
            rv.findViewHolderForAdapterPosition(0)?.itemView?.requestFocus()
                ?: rv.getChildAt(0)?.requestFocus()
        }

        if (savedCovers.size < DoramasiaApi.GENEROS.size) {
            loadJob = lifecycleScope.launch {
                try {
                    val fresh = app.api.loadGenreCovers()
                    if (fresh.isNotEmpty()) {
                        val merged = LinkedHashMap(savedCovers)
                        merged.putAll(fresh)
                        app.prefs.saveGenreCovers(merged)
                        if (currentScreen == Screen.GENRES) {
                            adapter.updateCovers(merged)
                        }
                    }
                } catch (_: Exception) {
                    // Keep mood-color fallback silently
                }
            }
        }
    }

    private fun showSearch() {
        val root = setStageView(R.layout.view_search)
        val queryView = root.findViewById<TextView>(R.id.searchQueryText)
        val btnClear = root.findViewById<TextView>(R.id.btnSearchClear)
        val btnSpace = root.findViewById<TextView>(R.id.btnSearchSpace)
        val btnBksp = root.findViewById<TextView>(R.id.btnSearchBksp)
        val btnGo = root.findViewById<TextView>(R.id.btnSearchGo)
        val historyScroll = root.findViewById<View>(R.id.searchHistoryScroll)
        val historyBox = root.findViewById<LinearLayout>(R.id.searchHistoryContainer)
        val status = root.findViewById<TextView>(R.id.searchStatus)
        val kbdRv = root.findViewById<RecyclerView>(R.id.keyboardRecycler)
        val resultsRv = root.findViewById<RecyclerView>(R.id.searchResultsRecycler)

        queryView.text = searchQuery
        val keys = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789".map { it.toString() }
        kbdRv.layoutManager = GridLayoutManager(this, 6)
        kbdRv.adapter = KeyboardAdapter(keys, app.prefs) { k ->
            searchQuery += k
            queryView.text = searchQuery
        }

        resultsRv.layoutManager = GridLayoutManager(this, 3)
        val adapter = PosterAdapter(app.imageLoader, app.prefs, fillGridWidth = true) { item ->
            openDetail(item)
        }
        resultsRv.adapter = adapter

        fun renderHistory(runSearch: (String) -> Unit) {
            val hist = app.prefs.getSearchHistory()
            if (hist.isEmpty()) {
                historyScroll.visibility = View.GONE
                return
            }
            historyScroll.visibility = View.VISIBLE
            historyBox.removeAllViews()
            for (h in hist) {
                val chip = TextView(this).apply {
                    text = h
                    textSize = 11f
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                    setTextColor(ContextCompat.getColor(this@MainActivity, R.color.tv_highlight))
                    setBackgroundResource(R.drawable.bg_season_tab)
                    isFocusable = true
                    isClickable = true
                    setPadding(dp(10), dp(4), dp(10), dp(4))
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { marginEnd = dp(6) }
                    setOnClickListener {
                        searchQuery = h
                        queryView.text = h
                        runSearch(h)
                    }
                }
                historyBox.addView(chip)
            }
        }

        lateinit var executeSearch: (String) -> Unit
        executeSearch = { rawQ ->
            val q = rawQ.trim()
            if (q.length < 2) {
                status.visibility = View.VISIBLE
                status.text = "Escribe al menos 2 letras"
            } else {
                status.visibility = View.VISIBLE
                status.text = "Buscando \"$q\"…"
                loadJob?.cancel()
                loadJob = lifecycleScope.launch {
                    try {
                        val items = app.api.search(q)
                        if (items.isEmpty()) {
                            adapter.submit(emptyList())
                            status.visibility = View.VISIBLE
                            status.text = getString(R.string.no_results)
                        } else {
                            app.prefs.addSearchHistory(q)
                            renderHistory(executeSearch)
                            status.visibility = View.GONE
                            adapter.submit(items)
                        }
                    } catch (e: Exception) {
                        status.visibility = View.VISIBLE
                        status.text = e.message ?: "Error al buscar"
                    }
                }
            }
        }

        renderHistory(executeSearch)
        btnSpace.setOnClickListener { searchQuery += " "; queryView.text = searchQuery }
        btnBksp.setOnClickListener {
            if (searchQuery.isNotEmpty()) searchQuery = searchQuery.dropLast(1)
            queryView.text = searchQuery
        }
        btnClear.setOnClickListener {
            searchQuery = ""
            queryView.text = ""
            adapter.submit(emptyList())
            status.visibility = View.VISIBLE
            status.text = "Escribe un título para buscar en Doramasia"
        }
        btnGo.setOnFocusChangeListener { _, hasFocus ->
            btnGo.setTextColor(ContextCompat.getColor(this, if (hasFocus) R.color.white else R.color.tv_dark_text))
        }
        btnGo.setOnClickListener { executeSearch(searchQuery) }
        if (searchQuery.length >= 2) executeSearch(searchQuery)
        kbdRv.post { kbdRv.getChildAt(0)?.requestFocus() }
    }

    private fun showSettings() {
        val root = setStageView(R.layout.view_settings)
        val rowIdioma = root.findViewById<View>(R.id.rowIdioma)
        val rowServidor = root.findViewById<View>(R.id.rowServidor)
        val rowLowRam = root.findViewById<View>(R.id.rowLowRam)
        val rowCache = root.findViewById<View>(R.id.rowCache)
        val rowClearCache = root.findViewById<View>(R.id.rowClearCache)
        val rowCheckUpdate = root.findViewById<View>(R.id.rowCheckUpdate)
        val rowExportBackup = root.findViewById<View>(R.id.rowExportBackup)
        val rowImportBackup = root.findViewById<View>(R.id.rowImportBackup)
        val valIdioma = root.findViewById<TextView>(R.id.valIdioma)
        val valServidor = root.findViewById<TextView>(R.id.valServidor)
        val valLowRam = root.findViewById<TextView>(R.id.valLowRam)
        val valCache = root.findViewById<TextView>(R.id.valCache)
        val valClearCache = root.findViewById<TextView>(R.id.valClearCache)
        val valVersion = root.findViewById<TextView>(R.id.valVersion)
        val detailTitle = root.findViewById<TextView>(R.id.settingsDetailTitle)
        val detailBody = root.findViewById<TextView>(R.id.settingsDetailBody)

        fun formatMb(bytes: Long): String = String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))

        fun refresh() {
            valIdioma.text = app.prefs.idiomaShort()
            valServidor.text = app.prefs.serverShortName()
            valServidor.setTextColor(
                ContextCompat.getColor(this, if (app.prefs.servidor == "voe") R.color.tv_warn else R.color.tv_ok)
            )
            valLowRam.text = if (app.prefs.lowRamMode) "ON" else "OFF"
            valLowRam.setTextColor(
                ContextCompat.getColor(this, if (app.prefs.lowRamMode) R.color.tv_ok else R.color.tv_muted)
            )
            valCache.text = "${app.prefs.cacheMb} MB"
            valClearCache.text = formatMb(app.imageLoader.getDiskCacheBytes())
            valVersion.text = "v${AppUpdater.currentVersion(this)}"
            updateHudBadges()
        }

        fun bindDetailOnFocus(view: View, title: String, body: String) {
            view.setOnFocusChangeListener { _, hasFocus ->
                if (hasFocus) {
                    detailTitle.text = title
                    detailBody.text = body
                }
            }
        }

        bindDetailOnFocus(
            rowIdioma,
            "Idioma preferido",
            "Define el orden de audio y subtítulos que DoramaTV solicitará primero a doramasia.com (Automático, Coreano Sub ES, Latino, Castellano o Japonés)."
        )
        bindDetailOnFocus(
            rowServidor,
            "Servidor preferido",
            "Prioriza Mixdrop, Ok.ru, Streamwish y VidHide (nativos sin WebView). Además recuerda el último servidor estable para ahorrar espera al cambiar de capítulo."
        )
        bindDetailOnFocus(
            rowLowRam,
            "Modo ultra ligero (≤ 1 GB RAM)",
            "Se activa automáticamente en TV Boxes de poca RAM. Usa bitmaps RGB_565 (50% menos RAM), libera memoria al reproducir y reduce buffers de ExoPlayer."
        )
        bindDetailOnFocus(
            rowCache,
            "Caché de portadas en disco",
            "Evita llenar el almacenamiento interno en Android TV / Fire TV limitando automáticamente el caché de portadas a 15, 25 o 50 MB."
        )
        bindDetailOnFocus(
            rowClearCache,
            "Limpiar caché ahora",
            "Elimina de inmediato todas las portadas cacheadas en disco y memoria RAM para recuperar espacio en TV Boxes."
        )
        bindDetailOnFocus(
            rowCheckUpdate,
            "Buscar actualizaciones",
            "Consulta la última versión firmada en el repositorio público KyVexo/DoramaTV y valida la integridad del APK antes de instalarlo."
        )
        bindDetailOnFocus(
            rowExportBackup,
            "Exportar respaldo",
            "Guarda Mi Lista, progreso de episodios, historial de búsqueda y preferencias en doramatv-backup.json dentro de Descargas/DoramaTV."
        )
        bindDetailOnFocus(
            rowImportBackup,
            "Restaurar respaldo",
            "Lee doramatv-backup.json desde Descargas/DoramaTV (o carpeta de la app) y restaura tus datos sin necesidad de cuentas ni servidor."
        )

        rowIdioma.setOnClickListener { app.prefs.cycleIdioma(); refresh() }
        rowServidor.setOnClickListener { app.prefs.cycleServidor(); refresh() }
        rowLowRam.setOnClickListener {
            app.prefs.lowRamMode = !app.prefs.lowRamMode
            if (app.prefs.lowRamMode) app.imageLoader.clearMemory()
            refresh()
            showToast(if (app.prefs.lowRamMode) "Modo ultra ligero activado" else "Modo normal activado")
        }
        rowCache.setOnClickListener {
            app.prefs.cycleCacheMb()
            app.imageLoader.trimDiskCacheIfNeeded()
            refresh()
        }
        rowClearCache.setOnClickListener {
            val freed = app.imageLoader.clearAllCache()
            refresh()
            showToast("Caché liberada (${formatMb(freed)})")
        }
        rowCheckUpdate.setOnClickListener {
            checkForUpdates(manual = true)
        }
        rowExportBackup.setOnClickListener {
            exportBackupFile()
        }
        rowImportBackup.setOnClickListener {
            importBackupFile()
            homeRowsCache = null
            refresh()
        }

        refresh()
        rowIdioma.requestFocus()
    }

    private fun backupAppFile(): File {
        val dir = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: filesDir
        if (!dir.exists()) dir.mkdirs()
        return File(dir, "doramatv-backup.json")
    }

    private fun exportBackupFile() {
        try {
            val payload = app.prefs.exportBackupJson()
            val localFile = backupAppFile()
            localFile.writeText(payload, Charsets.UTF_8)

            var label = localFile.name
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                try {
                    val resolver = contentResolver
                    // Remove existing entry with same display name so we don't accumulate (1), (2)
                    resolver.delete(
                        MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                        "${MediaStore.Downloads.DISPLAY_NAME}=? AND ${MediaStore.Downloads.RELATIVE_PATH}=?",
                        arrayOf("doramatv-backup.json", "${Environment.DIRECTORY_DOWNLOADS}/DoramaTV/")
                    )
                    val values = ContentValues().apply {
                        put(MediaStore.Downloads.DISPLAY_NAME, "doramatv-backup.json")
                        put(MediaStore.Downloads.MIME_TYPE, "application/json")
                        put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/DoramaTV")
                    }
                    val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    if (uri != null) {
                        resolver.openOutputStream(uri)?.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
                        label = "Descargas/DoramaTV/doramatv-backup.json"
                    }
                } catch (_: Exception) {
                    // Fallback copy already saved in localFile
                }
            } else {
                label = localFile.absolutePath
            }
            showToast("Respaldo guardado en $label")
        } catch (e: Exception) {
            showToast("Error al exportar respaldo: ${e.message ?: "error"}")
        }
    }

    private fun importBackupFile() {
        try {
            var jsonText: String? = null
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                try {
                    val projection = arrayOf(MediaStore.Downloads._ID)
                    val sel = "${MediaStore.Downloads.DISPLAY_NAME}=?"
                    contentResolver.query(
                        MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                        projection,
                        sel,
                        arrayOf("doramatv-backup.json"),
                        "${MediaStore.Downloads.DATE_MODIFIED} DESC"
                    )?.use { cursor ->
                        if (cursor.moveToFirst()) {
                            val id = cursor.getLong(0)
                            val uri = android.content.ContentUris.withAppendedId(
                                MediaStore.Downloads.EXTERNAL_CONTENT_URI, id
                            )
                            jsonText = contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                        }
                    }
                } catch (_: Exception) {
                    // Try app-specific backup file below
                }
            }
            if (jsonText.isNullOrBlank()) {
                val localFile = backupAppFile()
                if (localFile.exists()) {
                    jsonText = localFile.readText(Charsets.UTF_8)
                }
            }
            if (jsonText.isNullOrBlank()) {
                showToast("No se encontró doramatv-backup.json")
                return
            }
            val count = app.prefs.importBackupJson(jsonText!!)
            showToast("Respaldo restaurado ($count registros)")
        } catch (e: Exception) {
            showToast("Respaldo inválido: ${e.message ?: "error"}")
        }
    }

    private fun checkForUpdates(manual: Boolean) {
        if (manual) showToast("Buscando actualizaciones…")
        lifecycleScope.launch {
            try {
                val info = AppUpdater.checkForUpdate(this@MainActivity)
                app.prefs.lastUpdateCheckMs = System.currentTimeMillis()
                if (info != null) {
                    showUpdateDialog(info)
                } else if (manual) {
                    showToast("Ya tienes la última versión (v${AppUpdater.currentVersion(this@MainActivity)})")
                }
            } catch (e: Exception) {
                if (manual) showToast("No se pudo comprobar actualizaciones")
            }
        }
    }

    private fun showExitDialog() {
        if (isFinishing || isDestroyed || exitOverlay.visibility == View.VISIBLE) return
        lastFocusedBeforeExit = currentFocus
        setRailExpanded(false)
        exitOverlay.visibility = View.VISIBLE
        btnExitCancel.post { btnExitCancel.requestFocus() }
    }

    private fun hideExitDialog() {
        if (exitOverlay.visibility != View.VISIBLE) return
        exitOverlay.visibility = View.GONE
        val prev = lastFocusedBeforeExit
        lastFocusedBeforeExit = null
        if (prev != null && prev.isAttachedToWindow && prev.isFocusable && prev.visibility == View.VISIBLE) {
            prev.post { prev.requestFocus() }
        } else {
            navViews.firstOrNull()?.post { navViews.firstOrNull()?.requestFocus() }
        }
    }

    private fun showUpdateDialog(info: UpdateInfo) {
        if (isFinishing || isDestroyed || exitOverlay.visibility == View.VISIBLE) return
        val localVer = AppUpdater.currentVersion(this)
        val sizeMb = if (info.apkSizeBytes > 0L) {
            " · ${String.format(Locale.US, "%.1f MB", info.apkSizeBytes / (1024.0 * 1024.0))}"
        } else ""
        updateMeta.text = "v$localVer → ${info.tag}$sizeMb"
        updateNotes.text = info.notes
        updateProgress.visibility = View.GONE
        updateProgress.progress = 0
        updateStatus.visibility = View.GONE
        btnUpdateNow.isEnabled = true
        btnUpdateLater.isEnabled = true
        btnUpdateNow.text = "Actualizar ahora"

        btnUpdateNow.setOnClickListener {
            if (isDownloadingUpdate) return@setOnClickListener
            isDownloadingUpdate = true
            btnUpdateNow.isEnabled = false
            btnUpdateLater.isEnabled = false
            updateProgress.visibility = View.VISIBLE
            updateStatus.visibility = View.VISIBLE
            updateStatus.text = "Descargando… 0%"

            lifecycleScope.launch {
                try {
                    val apkFile = AppUpdater.downloadApk(
                        this@MainActivity,
                        info.apkUrl,
                        expectedSizeBytes = info.apkSizeBytes
                    ) { pct ->
                        runOnUiThread {
                            updateProgress.progress = pct
                            updateStatus.text = "Descargando… $pct%"
                        }
                    }
                    isDownloadingUpdate = false
                    if (AppUpdater.canInstallPackages(this@MainActivity)) {
                        updateOverlay.visibility = View.GONE
                        AppUpdater.installApk(this@MainActivity, apkFile)
                    } else {
                        pendingApkFile = apkFile
                        updateStatus.text = "Permite instalar apps desconocidas para continuar"
                        btnUpdateLater.isEnabled = true
                        btnUpdateNow.isEnabled = true
                        btnUpdateNow.text = "Abrir permisos"
                        btnUpdateNow.setOnClickListener {
                            AppUpdater.openUnknownSourcesSettings(this@MainActivity)
                        }
                        AppUpdater.openUnknownSourcesSettings(this@MainActivity)
                    }
                } catch (e: Exception) {
                    isDownloadingUpdate = false
                    btnUpdateNow.isEnabled = true
                    btnUpdateLater.isEnabled = true
                    updateStatus.text = "Error: ${e.message ?: "falló la descarga"}"
                }
            }
        }

        updateOverlay.visibility = View.VISIBLE
        btnUpdateNow.requestFocus()
    }

    private fun openPlayer(
        mediaId: String,
        slug: String,
        title: String,
        isMovie: Boolean,
        poster: String,
        backdrop: String?,
        seasonNumber: Int,
        episodeNumber: Int,
        episodeSlug: String?,
        episodes: List<Int>
    ) {
        val intent = Intent(this, PlayerActivity::class.java).apply {
            putExtra(PlayerActivity.EXTRA_ID, mediaId)
            putExtra(PlayerActivity.EXTRA_SLUG, slug)
            putExtra(PlayerActivity.EXTRA_TITLE, title)
            putExtra(PlayerActivity.EXTRA_IS_MOVIE, isMovie)
            putExtra(PlayerActivity.EXTRA_POSTER, poster)
            putExtra(PlayerActivity.EXTRA_BACKDROP, backdrop ?: "")
            putExtra(PlayerActivity.EXTRA_SEASON, seasonNumber)
            putExtra(PlayerActivity.EXTRA_EPISODE, episodeNumber)
            putExtra(PlayerActivity.EXTRA_EPISODE_SLUG, episodeSlug ?: "")
            putExtra(PlayerActivity.EXTRA_EPISODES, episodes.toIntArray())
        }
        startActivity(intent)
    }
}
