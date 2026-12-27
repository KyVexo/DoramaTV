package com.doramatv.app.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

class Prefs(context: Context) {

    private val sp = context.getSharedPreferences("doramatv_prefs", Context.MODE_PRIVATE)

    var idioma: String
        get() = sp.getString(KEY_IDIOMA, "auto") ?: "auto"
        set(value) = sp.edit().putString(KEY_IDIOMA, value).apply()

    var servidor: String
        get() = sp.getString(KEY_SERVIDOR, "mixdrop") ?: "mixdrop"
        set(value) = sp.edit().putString(KEY_SERVIDOR, value).apply()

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
    // Continue Watching & Per-Episode Progress
    // ------------------------------------------------------------------
    fun getContinueWatching(): List<WatchProgress> {
        val raw = sp.getString(KEY_CONTINUE, null) ?: return emptyList()
        return try {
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

    fun removeFromContinueWatching(slug: String) {
        val remaining = getContinueWatching().filterNot { it.slug == slug }
        persistContinueList(remaining)
    }

    private fun persistContinueList(list: List<WatchProgress>) {
        val arr = JSONArray()
        list.take(15).forEach { p ->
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
        val raw = sp.getString(KEY_EPISODES, null) ?: return JSONObject()
        return try { JSONObject(raw) } catch (_: Exception) { JSONObject() }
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
        val raw = sp.getString(KEY_FAVORITES, null) ?: return emptyList()
        return try {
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
        val arr = JSONArray()
        list.take(MAX_FAVORITES).forEach { m ->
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
        val raw = sp.getString(KEY_SEARCH_HISTORY, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun addSearchHistory(query: String) {
        val q = query.trim().uppercase()
        if (q.length < 2) return
        val next = (listOf(q) + getSearchHistory().filterNot { it.equals(q, ignoreCase = true) }).take(6)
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

    var lastUpdateCheckMs: Long
        get() = sp.getLong(KEY_LAST_UPDATE_CHECK, 0L)
        set(value) = sp.edit().putLong(KEY_LAST_UPDATE_CHECK, value).apply()

    companion object {
        private const val KEY_IDIOMA = "idioma"
        private const val KEY_SERVIDOR = "servidor"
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
