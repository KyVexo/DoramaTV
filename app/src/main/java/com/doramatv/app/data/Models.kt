package com.doramatv.app.data

data class MediaItem(
    val id: String,
    val slug: String,
    val title: String,
    val originalTitle: String = "",
    val isMovie: Boolean,
    val poster: String,
    val backdrop: String?,
    val overview: String = "",
    val year: String = "",
    val country: String = "",
    val episodesOnline: Int = 0,
    val badge: String? = null,
    val seasonNumber: Int = 1,
    val episodeNumber: Int = 1,
    val episodeSlug: String? = null
) {
    val kindLabel: String get() = if (isMovie) "Película" else "Dorama"
}

data class EpisodeItem(
    val id: String,
    val slug: String,
    val seasonNumber: Int,
    val episodeNumber: Int,
    val title: String,
    val stillUrl: String
)

data class SeriesDetail(
    val id: String,
    val slug: String,
    val title: String,
    val originalTitle: String,
    val isMovie: Boolean,
    val poster: String,
    val backdrop: String?,
    val overview: String,
    val year: String,
    val country: String,
    val seasons: List<Int>,
    val episodes: List<EpisodeItem>
)

data class RowSection(
    val id: String,
    val title: String,
    val subtitle: String,
    val isWide: Boolean,
    val items: List<MediaItem>
)

data class GenreDef(
    val slug: String,
    val name: String,
    val startColor: Int,
    val endColor: Int
)

data class StreamSource(
    val url: String,
    val mimeType: String,
    val headers: Map<String, String>,
    val serverName: String,
    val language: String
)

data class WatchProgress(
    val id: String,
    val slug: String,
    val title: String,
    val isMovie: Boolean,
    val poster: String,
    val backdrop: String?,
    val seasonNumber: Int,
    val episodeNumber: Int,
    val episodeSlug: String?,
    val positionMs: Long,
    val durationMs: Long,
    val updatedAt: Long
) {
    val progressPercent: Int
        get() = if (durationMs > 0L) ((positionMs * 100L) / durationMs).toInt().coerceIn(0, 100) else 0
}

class DoramasiaException(val code: String, message: String) : RuntimeException(message)
