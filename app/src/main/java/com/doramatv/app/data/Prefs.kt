package com.doramatv.app.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

class Prefs(context: Context) {

    private val sp = context.getSharedPreferences("doramatv_prefs", Context.MODE_PRIVATE)

    @Volatile private var cachedContinue: List<WatchProgress>? = null
    @Volatile private var cachedEpisodes: JSONObject? = null
    @Volatile private var cachedFavorites: List<MediaItem>? = null
    @Volatile private var cachedSearchHistory: List<String>? = null

    var idioma: String
        get() = sp.getString(KEY_IDIOMA, "auto") ?: "auto"
        set(value) = sp.edit().putString(KEY_IDIOMA, value).apply()

    var servidor: String
        get() = sp.getString(KEY_SERVIDOR, "mixdrop") ?: "mixdrop"
        set(value) = sp.edit().putString(KEY_SERVIDOR, value).apply()

    var lastWorkingServer: String
        get() = sp.getString(KEY_LAST_WORKING_SERVER, "") ?: ""
        set(value) = sp.edit().putString(KEY_LAST_WORKING_SERVER, value).apply()

    var lowRamMode: Boolean
        get() = sp.getBoolean(KEY_LOW_RAM, false)
        set(value) = sp.edit().putBoolean(KEY_LOW_RAM, value).apply()

    var lowRamAutoChecked: Boolean
        get() = sp.getBoolean(KEY_LOW_RAM_AUTO, false)
        set(value) = sp.edit().putBoolean(KEY_LOW_RAM_AUTO, value).apply()

    var cacheMb: Int
        get() = sp.getInt(KEY_CACHE_MB, 25)
        set(value) = sp.edit().putInt(KEY_CACHE_MB, value).apply()

    fun idiomaLabel(): String = when (idioma) {
        "ko-sub" -> "Coreano (Sub Español)"
        "lat" -> "Solo Español Latino"
        "cast" -> "Castellano"
        "jp-sub" -> "Japonés (Sub Español)"
        "sub" -> "Subtitulado Español"
        else -> "Automático (LAT / SUB / KO)"
    }

    fun idiomaShort(): String = when (idioma) {
        "ko-sub" -> "KO/SUB"
        "lat" -> "LAT"
        "cast" -> "CAST"
        "jp-sub" -> "JP/SUB"
        "sub" -> "SUB"
        else -> "AUTO"
    }

    fun serverDisplayName(): String = when (servidor) {
        "ok" -> "Ok.ru (MP4)"
        "streamwish" -> "Streamwish (HLS)"
        "vidhide" -> "VidHide (HLS)"
        "voe" -> "Voe (720p · H.264 HLS)"
        "streamtape" -> "StreamTape (MP4)"
        "mp4upload" -> "MP4Upload (AV1 · MP4)"
        "uqload" -> "Uqload (MP4)"
        else -> "Mixdrop (MP4 directo)"
    }

    fun serverShortName(): String = when (servidor) {
        "ok" -> "Ok"
        "streamwish" -> "Streamwish"
        "vidhide" -> "VidHide"
        "voe" -> "Voe"
        "streamtape" -> "StreamTape"
        "mp4upload" -> "MP4Upload"
        "uqload" -> "Uqload"
        else -> "Mixdrop"
    }

    fun cycleIdioma(): String {
        val order = listOf("auto", "ko-sub", "lat", "cast", "jp-sub", "sub")
        val next = order[(order.indexOf(idioma) + 1) % order.size]
        idioma = next
        return next
    }

    fun cycleServidor(): String {
        val order = listOf("mixdrop", "ok", "streamwish", "vidhide", "voe", "streamtape", "uqload", "mp4upload")
        val next = order[(order.indexOf(servidor) + 1) % order.size]
        servidor = next
        return next
    }

    fun cycleCacheMb(): Int {
        val opts = listOf(15, 25, 50)
        val next = opts[(opts.indexOf(cacheMb) + 1) % opts.size]
        cacheMb = next
        return next
    }

    // ------------------------------------------------------------------
    // Continue Watching & Per-Episode Progress (in-memory cached)
    // ------------------------------------------------------------------
    fun getContinueWatching(): List<WatchProgress> {
        cachedContinue?.let { return it }
        val raw = sp.getString(KEY_CONTINUE, null)
        val loaded = if (raw == null) {
            emptyList()
        } else {
            try {
                val arr = JSONArray(raw)
                val list = ArrayList<WatchProgress>(arr.length())
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    list.add(
                        WatchProgress(
                            id = o.getString("id"),
                            slug = o.getString("slug"),
                            title = o.getString("title"),
                            isMovie = o.optBoolean("isMovie", false),
                            poster = o.optString("poster", ""),
                            backdrop = o.optString("backdrop").takeIf { it.isNotEmpty() },
                            seasonNumber = o.optInt("seasonNumber", 1),
                            episodeNumber = o.optInt("episodeNumber", 1),
                            episodeSlug = o.optString("episodeSlug").takeIf { it.isNotEmpty() },
                            positionMs = o.optLong("positionMs", 0L),
                            durationMs = o.optLong("durationMs", 0L),
                            updatedAt = o.optLong("updatedAt", 0L)
                        )
                    )
                }
                list.sortedByDescending { it.updatedAt }.take(15)
            } catch (_: Exception) {
                emptyList()
            }
        }
        cachedContinue = loaded
        return loaded
    }

    fun removeFromContinueWatching(slug: String) {
        val remaining = getContinueWatching().filterNot { it.slug == slug }
        persistContinueList(remaining)
    }

    private fun persistContinueList(list: List<WatchProgress>) {
        val trimmed = list.take(15)
        cachedContinue = trimmed
        val arr = JSONArray()
        trimmed.forEach { p ->
            arr.put(
                JSONObject().apply {
                    put("id", p.id)
                    put("slug", p.slug)
                    put("title", p.title)
                    put("isMovie", p.isMovie)
                    put("poster", p.poster)
                    put("backdrop", p.backdrop ?: "")
                    put("seasonNumber", p.seasonNumber)
                    put("episodeNumber", p.episodeNumber)
                    put("episodeSlug", p.episodeSlug ?: "")
                    put("positionMs", p.positionMs)
                    put("durationMs", p.durationMs)
                    put("updatedAt", p.updatedAt)
                }
            )
        }
        sp.edit().putString(KEY_CONTINUE, arr.toString()).apply()
    }

    data class EpisodeWatchState(
        val positionMs: Long,
        val durationMs: Long,
        val watched: Boolean
    ) {
        val percent: Int
            get() = when {
                watched -> 100
                durationMs > 0L -> ((positionMs * 100L) / durationMs).toInt().coerceIn(0, 100)
                else -> 0
            }
    }

    fun getLastContinueForSlug(slug: String): WatchProgress? =
        getContinueWatching().firstOrNull { it.slug == slug }

    fun saveWatchProgress(entry: WatchProgress) {
        val current = getContinueWatching().filterNot { it.slug == entry.slug }.toMutableList()
        current.add(0, entry)
        persistContinueList(current)
        saveEpisodeProgress(entry.slug, entry.seasonNumber, entry.episodeNumber, entry.positionMs, entry.durationMs)
    }

    fun saveEpisodeProgress(
        slug: String,
        seasonNumber: Int,
        episodeNumber: Int,
        positionMs: Long,
        durationMs: Long
    ) {
        if (positionMs <= 5_000L && durationMs <= 0L) return
        val pct = if (durationMs > 0L) ((positionMs * 100L) / durationMs).toInt() else 0
        val alreadyWatched = getEpisodeProgress(slug, seasonNumber, episodeNumber)?.watched == true
        val watched = alreadyWatched || pct >= WATCHED_THRESHOLD_PCT
        val map = loadEpisodesJson()
        val obj = JSONObject().apply {
            put("pos", positionMs)
            put("dur", durationMs)
            put("w", watched)
            put("t", System.currentTimeMillis())
        }
        map.put(episodeKey(slug, seasonNumber, episodeNumber), obj)
        trimEpisodesJson(map)
        sp.edit().putString(KEY_EPISODES, map.toString()).apply()
    }

    fun markEpisodeWatched(slug: String, seasonNumber: Int, episodeNumber: Int) {
        val map = loadEpisodesJson()
        val prev = map.optJSONObject(episodeKey(slug, seasonNumber, episodeNumber))
        val dur = prev?.optLong("dur", 0L) ?: 0L
        val obj = JSONObject().apply {
            put("pos", dur)
            put("dur", dur)
            put("w", true)
            put("t", System.currentTimeMillis())
        }
        map.put(episodeKey(slug, seasonNumber, episodeNumber), obj)
        trimEpisodesJson(map)
        sp.edit().putString(KEY_EPISODES, map.toString()).apply()
    }

    fun areAllEpisodesWatched(slug: String, seasonNumber: Int, episodeNumbers: List<Int>): Boolean {
        if (episodeNumbers.isEmpty()) return false
        val map = loadEpisodesJson()
        return episodeNumbers.all { ep ->
            map.optJSONObject(episodeKey(slug, seasonNumber, ep))?.optBoolean("w", false) == true
        }
    }

    fun markSeasonWatched(slug: String, seasonNumber: Int, episodeNumbers: List<Int>, watched: Boolean) {
        if (episodeNumbers.isEmpty()) return
        val map = loadEpisodesJson()
        val now = System.currentTimeMillis()
        for (ep in episodeNumbers) {
            val key = episodeKey(slug, seasonNumber, ep)
            if (watched) {
                val prev = map.optJSONObject(key)
                val dur = prev?.optLong("dur", 0L) ?: 0L
                map.put(
                    key,
                    JSONObject().apply {
                        put("pos", dur)
                        put("dur", dur)
                        put("w", true)
                        put("t", now)
                    }
                )
            } else {
                map.remove(key)
            }
        }
        trimEpisodesJson(map)
        sp.edit().putString(KEY_EPISODES, map.toString()).apply()
    }

    fun toggleEpisodeWatched(slug: String, seasonNumber: Int, episodeNumber: Int): Boolean {
        val map = loadEpisodesJson()
        val key = episodeKey(slug, seasonNumber, episodeNumber)
        val prev = map.optJSONObject(key)
        val nowWatched = !(prev?.optBoolean("w", false) ?: false)
        if (nowWatched) {
            val dur = prev?.optLong("dur", 0L) ?: 0L
            map.put(
                key,
                JSONObject().apply {
                    put("pos", dur)
                    put("dur", dur)
                    put("w", true)
                    put("t", System.currentTimeMillis())
                }
            )
            trimEpisodesJson(map)
        } else {
            map.remove(key)
        }
        sp.edit().putString(KEY_EPISODES, map.toString()).apply()
        return nowWatched
    }

    fun getEpisodeProgress(slug: String, seasonNumber: Int, episodeNumber: Int): EpisodeWatchState? {
        val obj = loadEpisodesJson().optJSONObject(episodeKey(slug, seasonNumber, episodeNumber)) ?: return null
        return EpisodeWatchState(
            positionMs = obj.optLong("pos", 0L),
            durationMs = obj.optLong("dur", 0L),
            watched = obj.optBoolean("w", false)
        )
    }

    fun getProgressFor(slug: String, seasonNumber: Int, episodeNumber: Int): Long {
        val state = getEpisodeProgress(slug, seasonNumber, episodeNumber)
        if (state != null) {
            return if (state.watched) 0L else state.positionMs
        }
        return getContinueWatching()
            .firstOrNull { it.slug == slug && it.seasonNumber == seasonNumber && it.episodeNumber == episodeNumber }
            ?.positionMs ?: 0L
    }

    private fun episodeKey(slug: String, season: Int, ep: Int): String = "$slug#${season}x$ep"

    private fun loadEpisodesJson(): JSONObject {
        cachedEpisodes?.let { return it }
        val raw = sp.getString(KEY_EPISODES, null)
        val obj = if (raw == null) {
            JSONObject()
        } else {
            try { JSONObject(raw) } catch (_: Exception) { JSONObject() }
        }
        cachedEpisodes = obj
        return obj
    }

    private fun trimEpisodesJson(map: JSONObject) {
        if (map.length() <= MAX_EPISODE_ENTRIES) return
        val keys = ArrayList<Pair<String, Long>>(map.length())
        val it = map.keys()
        while (it.hasNext()) {
            val k = it.next()
            keys.add(k to (map.optJSONObject(k)?.optLong("t", 0L) ?: 0L))
        }
        keys.sortBy { it.second }
        for (i in 0 until (keys.size - MAX_EPISODE_ENTRIES)) map.remove(keys[i].first)
    }

    // ------------------------------------------------------------------
    // Phase 2: Local Favorites ("Mi Lista")
    // ------------------------------------------------------------------
    fun getFavorites(): List<MediaItem> {
        cachedFavorites?.let { return it }
        val raw = sp.getString(KEY_FAVORITES, null)
        val loaded = if (raw == null) {
            emptyList()
        } else {
            try {
                val arr = JSONArray(raw)
                val list = ArrayList<MediaItem>(arr.length())
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    list.add(
                        MediaItem(
                            id = o.optString("id"),
                            slug = o.optString("slug"),
                            title = o.optString("title"),
                            originalTitle = o.optString("orig"),
                            isMovie = o.optBoolean("isMovie", false),
                            poster = o.optString("poster"),
                            backdrop = o.optString("backdrop").takeIf { it.isNotEmpty() },
                            overview = o.optString("overview"),
                            year = o.optString("year"),
                            country = o.optString("country"),
                            badge = o.optString("badge").takeIf { it.isNotEmpty() }
                        )
                    )
                }
                list
            } catch (_: Exception) {
                emptyList()
            }
        }
        cachedFavorites = loaded
        return loaded
    }

    fun isFavorite(slug: String): Boolean = getFavorites().any { it.slug == slug }

    fun toggleFavorite(item: MediaItem): Boolean {
        val list = getFavorites().toMutableList()
        val existingIdx = list.indexOfFirst { it.slug == item.slug }
        val added = if (existingIdx >= 0) {
            list.removeAt(existingIdx)
            false
        } else {
            list.add(0, item)
            true
        }
        val trimmed = list.take(MAX_FAVORITES)
        cachedFavorites = trimmed
        val arr = JSONArray()
        trimmed.forEach { m ->
            arr.put(
                JSONObject().apply {
                    put("id", m.id)
                    put("slug", m.slug)
                    put("title", m.title)
                    put("orig", m.originalTitle)
                    put("isMovie", m.isMovie)
                    put("poster", m.poster)
                    put("backdrop", m.backdrop ?: "")
                    put("overview", m.overview)
                    put("year", m.year)
                    put("country", m.country)
                    put("badge", m.badge ?: "")
                }
            )
        }
        sp.edit().putString(KEY_FAVORITES, arr.toString()).apply()
        return added
    }

    // ------------------------------------------------------------------
    // Phase 2: Search History (last 6 queries)
    // ------------------------------------------------------------------
    fun getSearchHistory(): List<String> {
        cachedSearchHistory?.let { return it }
        val raw = sp.getString(KEY_SEARCH_HISTORY, null)
        val loaded = if (raw == null) {
            emptyList()
        } else {
            try {
                val arr = JSONArray(raw)
                (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } }
            } catch (_: Exception) {
                emptyList()
            }
        }
        cachedSearchHistory = loaded
        return loaded
    }

    fun addSearchHistory(query: String) {
        val q = query.trim().uppercase()
        if (q.length < 2) return
        val next = (listOf(q) + getSearchHistory().filterNot { it.equals(q, ignoreCase = true) }).take(6)
        cachedSearchHistory = next
        val arr = JSONArray()
        next.forEach { arr.put(it) }
        sp.edit().putString(KEY_SEARCH_HISTORY, arr.toString()).apply()
    }

    // ------------------------------------------------------------------
    // Genre Covers Cache
    // ------------------------------------------------------------------
    fun getGenreCovers(): Map<String, String> {
        val raw = sp.getString(KEY_GENRE_COVERS, null) ?: return emptyMap()
        return try {
            val obj = JSONObject(raw)
            val out = LinkedHashMap<String, String>()
            val it = obj.keys()
            while (it.hasNext()) {
                val k = it.next()
                val v = obj.optString(k, "")
                if (v.isNotEmpty()) out[k] = v
            }
            out
        } catch (_: Exception) {
            emptyMap()
        }
    }

    fun saveGenreCovers(covers: Map<String, String>) {
        val obj = JSONObject()
        covers.forEach { (k, v) -> obj.put(k, v) }
        sp.edit().putString(KEY_GENRE_COVERS, obj.toString()).apply()
    }

    // ------------------------------------------------------------------
    // Block 4: Local JSON Backup / Restore
    // ------------------------------------------------------------------
    fun exportBackupJson(): String {
        val root = JSONObject().apply {
            put("app", "DoramaTV")
            put("version", 1)
            put("exportedAt", System.currentTimeMillis())
            put("idioma", idioma)
            put("servidor", servidor)
            put("lowRamMode", lowRamMode)
            put("cacheMb", cacheMb)
            put("continueWatching", sp.getString(KEY_CONTINUE, "[]"))
            put("episodes", sp.getString(KEY_EPISODES, "{}"))
            put("favorites", sp.getString(KEY_FAVORITES, "[]"))
            put("searchHistory", sp.getString(KEY_SEARCH_HISTORY, "[]"))
        }
        return root.toString(2)
    }

    fun importBackupJson(raw: String): Int {
        val root = JSONObject(raw)
        if (root.optString("app") != "DoramaTV") {
            throw IllegalArgumentException("Archivo no válido de DoramaTV")
        }
        val ed = sp.edit()
        var restored = 0
        root.optString("idioma").takeIf { it.isNotBlank() }?.let { ed.putString(KEY_IDIOMA, it) }
        root.optString("servidor").takeIf { it.isNotBlank() }?.let { ed.putString(KEY_SERVIDOR, it) }
        if (root.has("lowRamMode")) ed.putBoolean(KEY_LOW_RAM, root.optBoolean("lowRamMode", lowRamMode))
        val cMb = root.optInt("cacheMb", 0)
        if (cMb in listOf(15, 25, 50)) ed.putInt(KEY_CACHE_MB, cMb)

        root.optString("continueWatching").takeIf { it.isNotBlank() }?.let {
            val arr = JSONArray(it)
            ed.putString(KEY_CONTINUE, arr.toString())
            restored += arr.length()
        }
        root.optString("episodes").takeIf { it.isNotBlank() }?.let {
            val obj = JSONObject(it)
            ed.putString(KEY_EPISODES, obj.toString())
            restored += obj.length()
        }
        root.optString("favorites").takeIf { it.isNotBlank() }?.let {
            val arr = JSONArray(it)
            ed.putString(KEY_FAVORITES, arr.toString())
            restored += arr.length()
        }
        root.optString("searchHistory").takeIf { it.isNotBlank() }?.let {
            val arr = JSONArray(it)
            ed.putString(KEY_SEARCH_HISTORY, arr.toString())
        }
        ed.apply()
        cachedContinue = null
        cachedEpisodes = null
        cachedFavorites = null
        cachedSearchHistory = null
        return restored
    }

    var lastUpdateCheckMs: Long
        get() = sp.getLong(KEY_LAST_UPDATE_CHECK, 0L)
        set(value) = sp.edit().putLong(KEY_LAST_UPDATE_CHECK, value).apply()

    companion object {
        private const val KEY_IDIOMA = "idioma"
        private const val KEY_SERVIDOR = "servidor"
        private const val KEY_LAST_WORKING_SERVER = "last_working_server"
        private const val KEY_LOW_RAM = "low_ram"
        private const val KEY_LOW_RAM_AUTO = "low_ram_auto_checked"
        private const val KEY_CACHE_MB = "cache_mb"
        private const val KEY_CONTINUE = "continue_watching"
        private const val KEY_EPISODES = "episode_progress"
        private const val KEY_GENRE_COVERS = "genre_covers"
        private const val KEY_FAVORITES = "favorites"
        private const val KEY_SEARCH_HISTORY = "search_history"
        private const val KEY_LAST_UPDATE_CHECK = "last_update_check_ms"
        private const val WATCHED_THRESHOLD_PCT = 90
        private const val MAX_EPISODE_ENTRIES = 500
        private const val MAX_FAVORITES = 60
    }
}
