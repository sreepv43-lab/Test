package io.github.sreepv43.streamhub.player

import io.github.sreepv43.streamhub.addon.Subtitle

/** Everything the player needs to know about what it plays. */
data class PlayRequest(
    val url: String,
    val title: String,
    val subtitle: String? = null,
    val headers: Map<String, String> = emptyMap(),
    val subtitles: List<Subtitle> = emptyList(),
    val metaId: String? = null,
    val type: String? = null,
    val videoId: String? = null,
    val poster: String? = null,
    val background: String? = null,
    val logo: String? = null,
    /** Release group of the stream (addons' behaviorHints.bingeGroup), to keep it for the next episode. */
    val bingeGroup: String? = null,
    /** What the source is, e.g. "1080p · WEB-DL · DD+ 5.1" (shown by the Cinema player). */
    val quality: String? = null,
)
