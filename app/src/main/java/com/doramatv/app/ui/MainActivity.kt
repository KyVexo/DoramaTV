package com.doramatv.app.ui

import android.content.Intent
import android.content.res.ColorStateList
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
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
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private enum class Screen { HOME, SEARCH, MOVIES, DORAMAS, GENRES, SETTINGS, DETAIL }

    private data class NavEntry(val screen: Screen, val label: String, val iconRes: Int)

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

    private val navViews = ArrayList<View>()
    private val navLabels = ArrayList<TextView>()
    private var currentScreen = Screen.HOME
    private var prevScreen = Screen.HOME
    private var homeRowsCache: List<RowSection>? = null
    private var currentDetail: SeriesDetail? = null
    private var activeDetailSeason = 1
    private var searchQuery = ""
    private var loadJob: Job? = null
    private var railExpanded = false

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
                    currentScreen == Screen.DETAIL -> navigate(prevScreen)
                    currentScreen != Screen.HOME -> navigate(Screen.HOME)
                    else -> finish()
                }
            }
        })

        navigate(Screen.HOME)
    }

    override fun onResume() {
        super.onResume()
        updateHudBadges()
        handler.removeCallbacks(clockTick)
        handler.post(clockTick)
        if (currentScreen == Screen.HOME && homeRowsCache != null) {
            showHome(useCache = true)
        }
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(clockTick)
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
        if (screen != Screen.DETAIL) {
            prevScreen = currentScreen.takeIf { it != Screen.DETAIL } ?: Screen.HOME
        }
        currentScreen = screen
        updateNavSelection()
        when (screen) {
            Screen.HOME -> showHome(useCache = homeRowsCache != null)
            Screen.SEARCH -> showSearch()
            Screen.MOVIES -> showGrid("Películas", "Catálogo asiático HD · doramasia.com") {
                app.api.loadMovies(1)
            }
            Screen.DORAMAS -> showGrid("Doramas", "Series coreanas, chinas, japonesas y tailandesas") {
                app.api.loadDoramas(1)
            }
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

            // Pick hero from airing or popular with backdrop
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

            // Local Continue Watching shelf (16:9 wide cards)
            val cont = app.prefs.getContinueWatching()
            val progressMap = HashMap<String, Int>()
            cont.forEach { progressMap[it.slug] = it.progressPercent }
            val allRows = ArrayList<RowSection>()
            if (cont.isNotEmpty()) {
                allRows.add(
                    RowSection(
                        id = "continue",
                        title = getString(R.string.continue_watching),
                        subtitle = getString(R.string.saved_local),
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
            allRows.addAll(rows)

            val inflater = LayoutInflater.from(this)
            for (row in allRows) {
                val rowView = inflater.inflate(R.layout.item_row, rowsContainer, false)
                rowView.findViewById<TextView>(R.id.rowTitle).text = row.title
                rowView.findViewById<TextView>(R.id.rowSubtitle).text = row.subtitle
                val rv = rowView.findViewById<RecyclerView>(R.id.rowRecycler)
                rv.layoutManager = LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
                if (row.isWide) {
                    val adapter = WideCardAdapter(app.imageLoader, app.prefs, progressMap) { item ->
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
        val btnBack = root.findViewById<TextView>(R.id.btnDetailBack)
        val seasonsBox = root.findViewById<LinearLayout>(R.id.detailSeasonsContainer)
        val status = root.findViewById<TextView>(R.id.detailStatus)
        val epRecycler = root.findViewById<RecyclerView>(R.id.detailEpisodesRecycler)

        epRecycler.layoutManager = GridLayoutManager(this, 4)

        titleView.text = item.title
        kindBadge.text = if (item.isMovie) "PELÍCULA" else "DORAMA"
        yearView.text = item.year.ifEmpty { "HD" }
        metaExtra.text = item.country
        overviewView.text = item.overview
        btnLang.text = "Audio: ${app.prefs.idiomaShort()}"
        app.imageLoader.load(item.poster, poster, 260, 380)
        app.imageLoader.load(item.backdrop ?: item.poster, backdrop, 960, 540)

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
        btnBack.onFocusChangeListener = revealHeader

        btnBack.setOnClickListener { navigate(prevScreen) }
        btnLang.setOnClickListener {
            app.prefs.cycleIdioma()
            updateHudBadges()
            btnLang.text = "Audio: ${app.prefs.idiomaShort()}"
            showToast("Idioma: ${app.prefs.idiomaLabel()}")
        }

        status.visibility = View.VISIBLE
        status.text = getString(R.string.loading)

        fun renderEpisodes(detail: SeriesDetail, episodes: List<EpisodeItem>) {
            status.visibility = View.GONE
            val adapter = EpisodeAdapter(app.imageLoader, app.prefs, detail.slug) { ep ->
                val epNums = episodes.map { it.episodeNumber }
                openPlayer(
                    detail.id, detail.slug, detail.title, detail.isMovie,
                    detail.poster, detail.backdrop, ep.seasonNumber, ep.episodeNumber, ep.slug, epNums
                )
            }
            epRecycler.adapter = adapter
            adapter.submit(episodes)
            btnPlay.text = if (detail.isMovie) "▶  Reproducir Película" else "▶  Ver T$activeDetailSeason · Cap ${episodes.firstOrNull()?.episodeNumber ?: 1}"
            btnPlay.setOnClickListener {
                val first = episodes.firstOrNull()
                openPlayer(
                    detail.id, detail.slug, detail.title, detail.isMovie, detail.poster, detail.backdrop,
                    first?.seasonNumber ?: activeDetailSeason, first?.episodeNumber ?: 1, first?.slug,
                    episodes.map { it.episodeNumber }
                )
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
                    val lp = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    )
                    lp.marginStart = dp(8)
                    layoutParams = lp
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
            } catch (e: Exception) {
                if (currentScreen == Screen.DETAIL) {
                    status.visibility = View.VISIBLE
                    status.text = e.message ?: "No se pudo cargar el detalle"
                    btnBack.requestFocus()
                }
            }
        }
    }

    private fun showGrid(
        title: String,
        subtitle: String,
        showBackToGenres: Boolean = false,
        loader: suspend () -> List<MediaItem>
    ) {
        val root = setStageView(R.layout.view_grid)
        root.findViewById<TextView>(R.id.gridTitle).text = title
        root.findViewById<TextView>(R.id.gridSubtitle).text = subtitle
        val btnBack = root.findViewById<TextView>(R.id.btnGridBack)
        val status = root.findViewById<TextView>(R.id.gridStatus)
        val rv = root.findViewById<RecyclerView>(R.id.gridRecycler)

        if (showBackToGenres) {
            btnBack.visibility = View.VISIBLE
            applyTvFocusScale(btnBack, app.prefs.lowRamMode)
            btnBack.setOnClickListener { navigate(Screen.GENRES) }
        }

        rv.layoutManager = GridLayoutManager(this, 5)
        val adapter = PosterAdapter(app.imageLoader, app.prefs, fillGridWidth = true) { item ->
            openDetail(item)
        }
        rv.adapter = adapter
        status.visibility = View.VISIBLE
        status.text = getString(R.string.loading)

        loadJob = lifecycleScope.launch {
            try {
                val items = loader()
                if (items.isEmpty()) {
                    status.text = getString(R.string.no_results)
                } else {
                    status.visibility = View.GONE
                    adapter.submit(items)
                    rv.post {
                        val first = rv.findViewHolderForAdapterPosition(0)?.itemView
                        val target = first?.findViewById<View>(R.id.cardSurface) ?: first
                        target?.requestFocus()
                    }
                }
            } catch (e: Exception) {
                status.text = e.message ?: "Error al cargar el catálogo"
            }
        }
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
                genre.name,
                "Doramas y películas · /generos/${genre.slug}",
                showBackToGenres = true
            ) {
                app.api.loadGenre(genre.slug)
            }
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
                    // Keep mood-color fallback silently if network fails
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

        fun executeSearch() {
            val q = searchQuery.trim()
            if (q.length < 2) {
                status.visibility = View.VISIBLE
                status.text = "Escribe al menos 2 letras"
                return
            }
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
                        status.visibility = View.GONE
                        adapter.submit(items)
                    }
                } catch (e: Exception) {
                    status.visibility = View.VISIBLE
                    status.text = e.message ?: "Error al buscar"
                }
            }
        }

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
        btnGo.setOnClickListener { executeSearch() }
        if (searchQuery.length >= 2) executeSearch()
        kbdRv.post { kbdRv.getChildAt(0)?.requestFocus() }
    }

    private fun showSettings() {
        val root = setStageView(R.layout.view_settings)
        val rowIdioma = root.findViewById<View>(R.id.rowIdioma)
        val rowServidor = root.findViewById<View>(R.id.rowServidor)
        val rowLowRam = root.findViewById<View>(R.id.rowLowRam)
        val rowCache = root.findViewById<View>(R.id.rowCache)
        val valIdioma = root.findViewById<TextView>(R.id.valIdioma)
        val valServidor = root.findViewById<TextView>(R.id.valServidor)
        val valLowRam = root.findViewById<TextView>(R.id.valLowRam)
        val valCache = root.findViewById<TextView>(R.id.valCache)
        val detailTitle = root.findViewById<TextView>(R.id.settingsDetailTitle)
        val detailBody = root.findViewById<TextView>(R.id.settingsDetailBody)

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
            "Prioriza Mixdrop (MP4 directo verificado en vivo). Si el servidor falla o la TV no soporta su códec, salta automáticamente al siguiente disponible."
        )
        bindDetailOnFocus(
            rowLowRam,
            "Modo ultra ligero (≤ 1 GB RAM)",
            "Decodifica portadas de TMDB en RGB_565 (50% menos RAM), desactiva escalas animadas y reduce los buffers de Media3/ExoPlayer para TV Boxes antiguos."
        )
        bindDetailOnFocus(
            rowCache,
            "Caché de portadas en disco",
            "Evita llenar el almacenamiento interno en Android TV / Fire TV limitando automáticamente el caché de portadas a 15, 25 o 50 MB."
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

        refresh()
        rowIdioma.requestFocus()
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
