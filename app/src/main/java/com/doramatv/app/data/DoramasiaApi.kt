package com.doramatv.app.data

import android.graphics.Color
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * Direct pure-JSON GraphQL client for Doramasia (https://user-api.seriesapi.co/graphql).
 * Zero WebView, zero plugin dependency, full multi-season & movie support.
 */
class DoramasiaApi(private val prefs: Prefs) {

    private fun gql(query: String, variables: JSONObject? = null): JSONObject {
        val payload = JSONObject().apply {
            put("query", query)
            if (variables != null) put("variables", variables)
        }
        val res = HttpClient.postJson(
            GRAPHQL_URL,
            payload.toString(),
            headers = mapOf(
                "Origin" to BASE,
                "Referer" to "$BASE/"
            )
        )
        if (res.status == 429) throw DoramasiaException("rate_limited", "Límite de peticiones (HTTP 429)")
        if (!res.isOk) throw DoramasiaException("unavailable", "Doramasia no disponible (HTTP ${res.status})")
        val root = JSONObject(res.body)
        val errors = root.optJSONArray("errors")
        if (errors != null && errors.length() > 0 && root.optJSONObject("data") == null) {
            val msg = errors.optJSONObject(0)?.optString("message") ?: "Error GraphQL"
            throw DoramasiaException("graphql", msg)
        }
        return root.optJSONObject("data") ?: JSONObject()
    }

    private fun tmdbPoster(path: String?): String = when {
        path.isNullOrBlank() -> ""
        path.startsWith("http") -> path
        else -> "$TMDB_POSTER$path"
    }

    private fun tmdbBackdrop(path: String?): String? = when {
        path.isNullOrBlank() -> null
        path.startsWith("http") -> path
        else -> "$TMDB_BACKDROP$path"
    }

    private fun tmdbStill(path: String?): String = when {
        path.isNullOrBlank() -> ""
        path.startsWith("http") -> path
        else -> "$TMDB_STILL$path"
    }

    private fun parseMediaItem(o: JSONObject, isMovie: Boolean): MediaItem? {
        val id = o.optString("_id", "").takeIf { it.isNotEmpty() } ?: return null
        val slug = o.optString("slug", "").takeIf { it.isNotEmpty() } ?: return null
        val nameEs = o.optString("name_es", "").trim()
        val nameOrig = o.optString("name", "").trim()
        val title = nameEs.ifEmpty { nameOrig }
        if (title.isEmpty()) return null
        val date = if (isMovie) o.optString("release_date", "") else o.optString("first_air_date", "")
        val year = date.take(4).takeIf { Regex("""^\d{4}$""").matches(it) }.orEmpty()
        val epsOnline = o.optInt("number_of_episodes_online", 0)
        val badge = when {
            isMovie -> "PELÍCULA"
            epsOnline > 0 -> "EP $epsOnline"
            else -> "DORAMA"
        }
        return MediaItem(
            id = id,
            slug = slug,
            title = title,
            originalTitle = nameOrig,
            isMovie = isMovie,
            poster = tmdbPoster(o.optString("poster_path", "")),
            backdrop = tmdbBackdrop(o.optString("backdrop_path", "")),
            overview = o.optString("overview", "").trim(),
            year = year,
            country = o.optString("country", "").trim(),
            episodesOnline = epsOnline,
            badge = badge
        )
    }

    private fun parseList(arr: JSONArray?, isMovie: Boolean): List<MediaItem> {
        if (arr == null) return emptyList()
        val out = ArrayList<MediaItem>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            parseMediaItem(o, isMovie)?.let { out.add(it) }
        }
        return out
    }

    suspend fun loadHome(): List<RowSection> = withContext(Dispatchers.IO) {
        coroutineScope {
            val airingDef = async {
                try {
                    val data = gql(
                        """
                        query {
                          paginationDorama(page: 1, limit: 18, sort: CREATEDAT_DESC, filter: { isFinish: false }) {
                            items { _id name name_es slug overview poster_path backdrop_path first_air_date country number_of_episodes_online }
                          }
                        }
                        """.trimIndent()
                    )
                    val items = parseList(
                        data.optJSONObject("paginationDorama")?.optJSONArray("items"),
                        isMovie = false
                    )
                    if (items.isNotEmpty()) RowSection("airing", "En emisión", "doramasia.com", false, items) else null
                } catch (_: Exception) {
                    null
                }
            }

            val latestEpsDef = async {
                try {
                    val data = gql(
                        """
                        query {
                          premiereEpisodes(limit: 16) {
                            _id name slug episode_number season_number still_path serie_name serie_id
                          }
                        }
                        """.trimIndent()
                    )
                    val arr = data.optJSONArray("premiereEpisodes")
                    val items = ArrayList<MediaItem>()
                    if (arr != null) {
                        for (i in 0 until arr.length()) {
                            val e = arr.optJSONObject(i) ?: continue
                            val epSlug = e.optString("slug", "").takeIf { it.isNotEmpty() } ?: continue
                            val serieSlug = epSlug.replace(Regex("""-\d+x\d+$"""), "")
                            val sNum = e.optInt("season_number", 1).coerceAtLeast(1)
                            val eNum = e.optInt("episode_number", 1).coerceAtLeast(1)
                            val serieName = e.optString("serie_name", e.optString("name", ""))
                            val still = tmdbStill(e.optString("still_path", ""))
                            items.add(
                                MediaItem(
                                    id = e.optString("serie_id", e.optString("_id", epSlug)),
                                    slug = serieSlug,
                                    title = serieName,
                                    isMovie = false,
                                    poster = still,
                                    backdrop = still,
                                    badge = "${sNum}x$eNum",
                                    seasonNumber = sNum,
                                    episodeNumber = eNum,
                                    episodeSlug = epSlug
                                )
                            )
                        }
                    }
                    if (items.isNotEmpty()) RowSection("latest", "Últimos episodios", "Recién estrenados", true, items) else null
                } catch (_: Exception) {
                    null
                }
            }

            val popularDef = async {
                try {
                    val data = gql(
                        """
                        query {
                          paginationDorama(page: 1, limit: 18, sort: POPULARITY_DESC) {
                            items { _id name name_es slug overview poster_path backdrop_path first_air_date country number_of_episodes_online }
                          }
                        }
                        """.trimIndent()
                    )
                    val items = parseList(
                        data.optJSONObject("paginationDorama")?.optJSONArray("items"),
                        isMovie = false
                    )
                    if (items.isNotEmpty()) RowSection("popular", "Populares", "Los más vistos", false, items) else null
                } catch (_: Exception) {
                    null
                }
            }

            val moviesDef = async {
                try {
                    val data = gql(
                        """
                        query {
                          paginationMovie(page: 1, limit: 16, sort: POPULARITY_DESC) {
                            items { _id name name_es slug overview poster_path backdrop_path release_date country }
                          }
                        }
                        """.trimIndent()
                    )
                    val items = parseList(
                        data.optJSONObject("paginationMovie")?.optJSONArray("items"),
                        isMovie = true
                    )
                    if (items.isNotEmpty()) RowSection("movies", "Películas destacadas", "Catálogo asiático HD", false, items) else null
                } catch (_: Exception) {
                    null
                }
            }

            val rows = listOf(airingDef, latestEpsDef, popularDef, moviesDef).awaitAll().filterNotNull()
            if (rows.isEmpty()) throw DoramasiaException("unavailable", "No se pudo cargar el inicio de Doramasia")
            rows
        }
    }

    suspend fun loadMovies(
        page: Int = 1,
        genreSlug: String? = null,
        sort: String = "POPULARITY_DESC",
        country: String? = null
    ): List<MediaItem> = withContext(Dispatchers.IO) {
        val filters = ArrayList<String>()
        if (!genreSlug.isNullOrBlank()) filters.add("""genreSlug: "$genreSlug"""")
        if (!country.isNullOrBlank()) filters.add("""country: "$country"""")
        val filterArg = if (filters.isEmpty()) "" else ", filter: { ${filters.joinToString(", ")} }"
        val data = gql(
            """
            query {
              paginationMovie(page: $page, limit: 30, sort: $sort$filterArg) {
                items { _id name name_es slug overview poster_path backdrop_path release_date country }
              }
            }
            """.trimIndent()
        )
        parseList(data.optJSONObject("paginationMovie")?.optJSONArray("items"), isMovie = true)
    }

    suspend fun loadDoramas(
        page: Int = 1,
        genreSlug: String? = null,
        sort: String = "POPULARITY_DESC",
        isFinish: Boolean? = null,
        country: String? = null
    ): List<MediaItem> = withContext(Dispatchers.IO) {
        val filters = ArrayList<String>()
        if (!genreSlug.isNullOrBlank()) filters.add("""genreSlug: "$genreSlug"""")
        if (isFinish != null) filters.add("isFinish: $isFinish")
        if (!country.isNullOrBlank()) filters.add("""country: "$country"""")
        val filterArg = if (filters.isEmpty()) "" else ", filter: { ${filters.joinToString(", ")} }"
        val data = gql(
            """
            query {
              paginationDorama(page: $page, limit: 30, sort: $sort$filterArg) {
                items { _id name name_es slug overview poster_path backdrop_path first_air_date country number_of_episodes_online }
              }
            }
            """.trimIndent()
        )
        parseList(data.optJSONObject("paginationDorama")?.optJSONArray("items"), isMovie = false)
    }

    suspend fun loadSimilar(mediaId: String, isMovie: Boolean, limit: Int = 12): List<MediaItem> =
        withContext(Dispatchers.IO) {
            try {
                if (isMovie) {
                    val data = gql(
                        """query(${'$'}id: String!, ${'$'}l: Int) { similarsMovies(movie_id: ${'$'}id, limit: ${'$'}l) { _id name name_es slug overview poster_path backdrop_path release_date country } }""",
                        JSONObject().put("id", mediaId).put("l", limit)
                    )
                    parseList(data.optJSONArray("similarsMovies"), isMovie = true)
                } else {
                    val data = gql(
                        """query(${'$'}id: String!, ${'$'}l: Int) { similarsDoramas(dorama_id: ${'$'}id, limit: ${'$'}l) { _id name name_es slug overview poster_path backdrop_path first_air_date country number_of_episodes_online } }""",
                        JSONObject().put("id", mediaId).put("l", limit)
                    )
                    parseList(data.optJSONArray("similarsDoramas"), isMovie = false)
                }
            } catch (_: Exception) {
                emptyList()
            }
        }

    suspend fun loadGenre(slug: String, page: Int = 1, country: String? = null): List<MediaItem> =
        withContext(Dispatchers.IO) {
            coroutineScope {
                val d = async { try { loadDoramas(page, slug, country = country) } catch (_: Exception) { emptyList() } }
                val m = async {
                    if (page == 1) try { loadMovies(1, slug, country = country) } catch (_: Exception) { emptyList() }
                    else emptyList()
                }
                val out = ArrayList<MediaItem>()
                out.addAll(d.await())
                out.addAll(m.await().take(12))
                out.distinctBy { "${it.isMovie}_${it.id}" }
            }
        }

    suspend fun search(query: String): List<MediaItem> = withContext(Dispatchers.IO) {
        val q = query.trim()
        if (q.isEmpty()) return@withContext emptyList()
        val vars = JSONObject().put("q", q)
        val data = gql(
            """
            query(${'$'}q: String!) {
              searchDorama(input: ${'$'}q) { _id name name_es slug overview poster_path backdrop_path first_air_date country number_of_episodes_online }
              searchMovie(input: ${'$'}q) { _id name name_es slug overview poster_path backdrop_path release_date country }
            }
            """.trimIndent(),
            vars
        )
        val doramas = parseList(data.optJSONArray("searchDorama"), isMovie = false)
        val movies = parseList(data.optJSONArray("searchMovie"), isMovie = true)
        (doramas + movies).distinctBy { "${it.isMovie}_${it.id}" }.take(40)
    }

    suspend fun loadDetail(slug: String, isMovie: Boolean): SeriesDetail = withContext(Dispatchers.IO) {
        val vars = JSONObject().put("slug", slug)
        if (isMovie) {
            val data = gql(
                """
                query(${'$'}slug: String!) {
                  detailMovie(filter: { slug: ${'$'}slug }) {
                    _id name name_es slug overview poster_path backdrop_path release_date country
                  }
                }
                """.trimIndent(),
                vars
            )
            val o = data.optJSONObject("detailMovie")
                ?: throw DoramasiaException("not_found", "Película no encontrada")
            val id = o.optString("_id")
            val title = o.optString("name_es").ifEmpty { o.optString("name") }
            val backdrop = tmdbBackdrop(o.optString("backdrop_path"))
            val poster = tmdbPoster(o.optString("poster_path"))
            val year = o.optString("release_date").take(4)
            return@withContext SeriesDetail(
                id = id,
                slug = slug,
                title = title,
                originalTitle = o.optString("name"),
                isMovie = true,
                poster = poster,
                backdrop = backdrop ?: poster,
                overview = o.optString("overview").trim(),
                year = year,
                country = o.optString("country").trim(),
                seasons = listOf(1),
                episodes = listOf(EpisodeItem(id, slug, 1, 1, title, backdrop ?: poster))
            )
        }

        val data = gql(
            """
            query(${'$'}slug: String!) {
              detailDorama(filter: { slug: ${'$'}slug }) {
                _id name name_es slug overview poster_path backdrop_path first_air_date country
                number_of_seasons number_of_episodes_online
                seasons { season_number }
              }
            }
            """.trimIndent(),
            vars
        )
        val o = data.optJSONObject("detailDorama")
            ?: throw DoramasiaException("not_found", "Dorama no encontrado")
        val id = o.optString("_id")
        val title = o.optString("name_es").ifEmpty { o.optString("name") }
        val poster = tmdbPoster(o.optString("poster_path"))
        val backdrop = tmdbBackdrop(o.optString("backdrop_path"))
        val year = o.optString("first_air_date").take(4)

        val seasonSet = LinkedHashSet<Int>()
        val sArr = o.optJSONArray("seasons")
        if (sArr != null) {
            for (i in 0 until sArr.length()) {
                val n = sArr.optJSONObject(i)?.optInt("season_number", 0) ?: 0
                if (n >= 1) seasonSet.add(n)
            }
        }
        if (seasonSet.isEmpty()) seasonSet.add(1)
        val seasons = seasonSet.sorted()

        val firstEpisodes = loadSeasonEpisodes(slug, seasons.first(), backdrop ?: poster)

        SeriesDetail(
            id = id,
            slug = slug,
            title = title,
            originalTitle = o.optString("name"),
            isMovie = false,
            poster = poster,
            backdrop = backdrop ?: poster,
            overview = o.optString("overview").trim(),
            year = year,
            country = o.optString("country").trim(),
            seasons = seasons,
            episodes = firstEpisodes
        )
    }

    suspend fun loadSeasonEpisodes(
        serieSlug: String,
        seasonNumber: Int,
        fallbackStill: String = ""
    ): List<EpisodeItem> = withContext(Dispatchers.IO) {
        val vars = JSONObject().put("slug", serieSlug).put("s", seasonNumber)
        val data = gql(
            """
            query(${'$'}slug: String!, ${'$'}s: Int!) {
              listEpisodes(filter: { serie_slug: ${'$'}slug, season_number: ${'$'}s }) {
                _id slug season_number episode_number still_path name
              }
            }
            """.trimIndent(),
            vars
        )
        val arr = data.optJSONArray("listEpisodes") ?: return@withContext emptyList()
        val out = ArrayList<EpisodeItem>(arr.length())
        for (i in 0 until arr.length()) {
            val e = arr.optJSONObject(i) ?: continue
            val epId = e.optString("_id", "").takeIf { it.isNotEmpty() } ?: continue
            val epSlug = e.optString("slug", "").takeIf { it.isNotEmpty() } ?: continue
            val epNum = e.optInt("episode_number", 1).coerceAtLeast(1)
            val sNum = e.optInt("season_number", seasonNumber).coerceAtLeast(1)
            val still = tmdbStill(e.optString("still_path", "")).ifEmpty { fallbackStill }
            out.add(EpisodeItem(epId, epSlug, sNum, epNum, e.optString("name", "Capítulo $epNum"), still))
        }
        out.distinctBy { it.episodeNumber }.sortedBy { it.episodeNumber }
    }

    private fun serverOrder(overrideServer: String?): List<String> {
        val picked = overrideServer ?: prefs.servidor
        val preferredName = SERVER_KEYS[picked]
        val lastOkName = SERVER_KEYS[prefs.lastWorkingServer]
        val out = ArrayList<String>(DEFAULT_SERVER_ORDER.size)
        if (preferredName != null) out.add(preferredName)
        if (lastOkName != null && lastOkName !in out) out.add(lastOkName)
        for (s in DEFAULT_SERVER_ORDER) {
            if (s !in out) out.add(s)
        }
        return out
    }

    private fun langPriority(overrideLang: String?): List<String> = when (overrideLang ?: prefs.idioma) {
        "ko-sub" -> listOf("13109", "192", "38", "37", "13110")
        "lat" -> listOf("38", "37", "192", "13109", "13110")
        "cast" -> listOf("37", "38", "192", "13109", "13110")
        "jp-sub" -> listOf("13110", "192", "13109", "38", "37")
        "sub" -> listOf("192", "13109", "13110", "38", "37")
        else -> listOf("38", "37", "192", "13109", "13110", "13111")
    }

    private fun langLabelFromCode(code: String): String = when (code) {
        "38" -> "LAT"
        "37" -> "CAST"
        "192" -> "SUB"
        "13109" -> "KO/SUB"
        "13110" -> "JP/SUB"
        "13111" -> "ZH/SUB"
        else -> "SUB"
    }

    suspend fun resolveStream(
        mediaId: String,
        slug: String,
        isMovie: Boolean,
        seasonNumber: Int,
        episodeNumber: Int,
        episodeSlug: String? = null,
        overrideLang: String? = null,
        overrideServer: String? = null,
        excludeServers: Set<String> = emptySet(),
        onStatus: ((String) -> Unit)? = null
    ): StreamSource = withContext(Dispatchers.IO) {
        val candidates = ArrayList<Triple<String, String, String>>() // (serverName, langCode, url)
        val seenUrls = HashSet<String>()

        fun collectLinks(arr: JSONArray?) {
            if (arr == null) return
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val code = o.optString("server", "")
                val name = SERVER_CODE_MAP[code] ?: continue
                if (name in excludeServers) continue
                val url = o.optString("link", "")
                if (url.isEmpty() || !seenUrls.add(url)) continue
                val lang = o.optString("lang", "192")
                candidates.add(Triple(name, lang, url))
            }
        }

        val targetId = if (isMovie) {
            mediaId
        } else {
            val epSlugToFetch = episodeSlug ?: "$slug-${seasonNumber}x$episodeNumber"
            try {
                val epData = gql(
                    """
                    query(${'$'}s: String!) {
                      detailEpisode(filter: { slug: ${'$'}s }) { _id }
                    }
                    """.trimIndent(),
                    JSONObject().put("s", epSlugToFetch)
                )
                epData.optJSONObject("detailEpisode")?.optString("_id").orEmpty().ifEmpty { mediaId }
            } catch (_: Exception) {
                mediaId
            }
        }

        // Doramasia rotates 3 links per request; retry up to 3 times to discover Mixdrop/Ok/Streamwish
        for (attempt in 0 until 3) {
            onStatus?.invoke(
                if (attempt == 0) "Consultando enlaces en Doramasia…"
                else "Buscando servidores alternos (intento ${attempt + 1}/3)…"
            )
            try {
                val q = if (isMovie) {
                    """query(${'$'}id: ID!) { getMovieLinks(id: ${'$'}id, app: "$APP_ID") { links_online { lang link server is_recommended } } }"""
                } else {
                    """query(${'$'}id: ID!) { getEpisodeLinks(id: ${'$'}id, app: "$APP_ID") { links_online { lang link server is_recommended } } }"""
                }
                val data = gql(q, JSONObject().put("id", targetId))
                val key = if (isMovie) "getMovieLinks" else "getEpisodeLinks"
                collectLinks(data.optJSONObject(key)?.optJSONArray("links_online"))
            } catch (e: Exception) {
                if (candidates.isEmpty() && attempt == 2) throw e
            }
            val lastOk = SERVER_KEYS[prefs.lastWorkingServer]
            if (candidates.any { it.first == "Mixdrop" || it.first == "Ok" || (lastOk != null && it.first == lastOk) }) break
            if (attempt >= 1 && candidates.any { it.first in SUPPORTED_SERVERS }) break
        }

        val order = serverOrder(overrideServer)
        val langOrder = langPriority(overrideLang)
        val sorted = candidates
            .filter { it.first in SUPPORTED_SERVERS }
            .sortedWith(
                compareBy<Triple<String, String, String>>(
                    { val idx = order.indexOf(it.first); if (idx == -1) 99 else idx },
                    { val idx = langOrder.indexOf(it.second); if (idx == -1) 99 else idx }
                )
            )

        val failures = ArrayList<String>()
        val started = System.currentTimeMillis()
        for ((srvName, langCode, url) in sorted) {
            if (System.currentTimeMillis() - started > RESOLVE_BUDGET_MS) {
                failures.add("$srvName: tiempo agotado")
                continue
            }
            onStatus?.invoke("Probando $srvName (${langLabelFromCode(langCode)})…")
            try {
                return@withContext VideoResolvers.resolveServer(
                    srvName,
                    url,
                    langLabelFromCode(langCode)
                )
            } catch (e: Exception) {
                failures.add("$srvName: ${e.message ?: "error"}")
            }
        }

        if (failures.isEmpty()) {
            val found = candidates.map { it.first }.distinct().joinToString(", ")
            throw DoramasiaException(
                "not_found",
                "Sin servidor compatible (encontrados: ${found.ifEmpty { "ninguno" }})"
            )
        }
        throw DoramasiaException("unavailable", failures.joinToString(" · "))
    }

    suspend fun loadGenreCovers(): Map<String, String> = withContext(Dispatchers.IO) {
        coroutineScope {
            val results = GENEROS.map { g ->
                async {
                    try {
                        val items = loadDoramas(1, g.slug)
                        g.slug to items
                    } catch (_: Exception) {
                        g.slug to emptyList()
                    }
                }
            }.awaitAll()

            val usedIds = HashSet<String>()
            val chosen = LinkedHashMap<String, String>()
            for ((slug, items) in results) {
                val pick = items.firstOrNull {
                    it.id !in usedIds && (!it.backdrop.isNullOrBlank() || it.poster.isNotBlank())
                } ?: items.firstOrNull { !it.backdrop.isNullOrBlank() || it.poster.isNotBlank() }
                if (pick != null) {
                    usedIds.add(pick.id)
                    val cover = pick.backdrop?.replace("/w1280/", "/w500/") ?: pick.poster
                    if (cover.isNotBlank()) chosen[slug] = cover
                }
            }
            chosen
        }
    }

    companion object {
        const val BASE = "https://doramasia.com"
        const val GRAPHQL_URL = "https://user-api.seriesapi.co/graphql"
        private const val APP_ID = "com.asiapp.doramasgo"
        private const val TMDB_POSTER = "https://image.tmdb.org/t/p/w342"
        private const val TMDB_BACKDROP = "https://image.tmdb.org/t/p/w1280"
        private const val TMDB_STILL = "https://image.tmdb.org/t/p/w500"
        private const val RESOLVE_BUDGET_MS = 22_000L

        private val SERVER_CODE_MAP = mapOf(
            "3889" to "Mixdrop",
            "1113" to "Ok",
            "38585" to "Streamwish",
            "576857" to "VidHide",
            "1230" to "Voe",
            "8309" to "StreamTape",
            "1234" to "MP4Upload",
            "1233" to "Uqload",
            "4721" to "Primeload",
            "7286" to "Dood",
            "958695" to "Filemoon",
            "453634" to "Mega"
        )

        private val SERVER_KEYS = mapOf(
            "mixdrop" to "Mixdrop",
            "ok" to "Ok",
            "streamwish" to "Streamwish",
            "vidhide" to "VidHide",
            "voe" to "Voe",
            "streamtape" to "StreamTape",
            "mp4upload" to "MP4Upload",
            "uqload" to "Uqload"
        )

        private val DEFAULT_SERVER_ORDER = listOf(
            "Mixdrop", "Ok", "Streamwish", "VidHide", "Voe", "StreamTape", "Uqload", "MP4Upload"
        )
        private val SUPPORTED_SERVERS = DEFAULT_SERVER_ORDER.toSet()

        // 12 verified genres in a 4x3 grid matching KuroTV (note: Doramasia slug for Historia is 'history')
        val GENEROS = listOf(
            GenreDef("accion", "Acción", Color.parseColor("#5B1E31"), Color.parseColor("#1F0D18")),
            GenreDef("aventura", "Aventura", Color.parseColor("#1D4449"), Color.parseColor("#0B1B20")),
            GenreDef("comedia", "Comedia", Color.parseColor("#5A4214"), Color.parseColor("#1F160A")),
            GenreDef("drama", "Drama", Color.parseColor("#302657"), Color.parseColor("#120F24")),
            GenreDef("fantasia", "Fantasía", Color.parseColor("#432366"), Color.parseColor("#180D29")),
            GenreDef("ciencia-ficcion", "Ciencia ficción", Color.parseColor("#16355B"), Color.parseColor("#0A1426")),
            GenreDef("romance", "Romance", Color.parseColor("#592248"), Color.parseColor("#1E0D1B")),
            GenreDef("crimen", "Crimen", Color.parseColor("#572A19"), Color.parseColor("#21100B")),
            GenreDef("misterio", "Misterio", Color.parseColor("#2A2B4B"), Color.parseColor("#111221")),
            GenreDef("terror", "Terror", Color.parseColor("#351A1E"), Color.parseColor("#11090B")),
            GenreDef("thriller", "Thriller", Color.parseColor("#164234"), Color.parseColor("#0A1B16")),
            GenreDef("history", "Historia", Color.parseColor("#2B3D52"), Color.parseColor("#111824"))
        )
    }
}
