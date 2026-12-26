package com.markbolding.mbradio

import org.json.JSONObject
import java.io.IOException

// ===========================================================================
// SomaFM: its channel list, recent tracks and streams (from mbSoma)
// ===========================================================================

const val CHANNELS_URL = "https://api.somafm.com/channels.json"
const val SUPPORT_URL = "https://somafm.com/support/"
fun songsUrl(id: String) = "https://somafm.com/songs/$id.json"

/** How many channels the soma list shows before "all channels". */
const val BUSIEST = 8

/** Channels share the player, favorites and last-played with the stations, so their ids get a prefix there. */
const val SOMA = "soma:"
val Channel.key get() = SOMA + id
val Channel.site get() = "https://somafm.com/$id/"

data class Playlist(val url: String, val format: String, val quality: String)

data class Channel(
    val id: String,
    val title: String,
    val description: String,
    val dj: String,
    val genre: String,
    val image: String,
    val listeners: Int,
    val lastPlaying: String,
    val playlists: List<Playlist>,
)

data class Song(val title: String, val artist: String, val album: String, val date: Long)

fun parseChannels(json: String): List<Channel> {
    val arr = JSONObject(json).getJSONArray("channels")
    return List(arr.length()) { i ->
        val o = arr.getJSONObject(i)
        val pls = o.optJSONArray("playlists")
        Channel(
            id = o.optString("id"),
            title = o.optString("title"),
            description = o.optString("description"),
            dj = o.optString("dj"),
            genre = o.optString("genre").replace("|", ", "),
            image = o.optString("xlimage").ifBlank { o.optString("largeimage").ifBlank { o.optString("image") } },
            listeners = o.optString("listeners").toIntOrNull() ?: 0,   // SomaFM sends this as text
            lastPlaying = o.optString("lastPlaying"),
            playlists = if (pls == null) emptyList() else List(pls.length()) { j ->
                val p = pls.getJSONObject(j)
                Playlist(p.optString("url"), p.optString("format"), p.optString("quality"))
            },
        )
    }.filter { it.id.isNotBlank() }
}

fun parseSongs(json: String): List<Song> {
    val arr = JSONObject(json).optJSONArray("songs") ?: return emptyList()
    return List(arr.length()) { i ->
        val o = arr.getJSONObject(i)
        Song(o.optString("title"), o.optString("artist"), o.optString("album"), o.optString("date").toLongOrNull() ?: 0L)
    }
}

/** Best stream: AAC at SomaFM's highest quality, then MP3 highest, then whatever is listed. */
fun pickPlaylist(ch: Channel): Playlist? =
    ch.playlists.firstOrNull { it.format == "aac" && it.quality == "highest" }
        ?: ch.playlists.firstOrNull { it.format == "mp3" && it.quality == "highest" }
        ?: ch.playlists.firstOrNull()

/** The channel someone means by [query]: by name first, then by genre; favorites, then the busiest, win ties. */
fun findChannel(query: String, channels: List<Channel>, favorites: Set<String>): Channel? {
    val q = squash(query)
    if (q.isEmpty()) return null
    fun rank(c: Channel) = when {
        c.id == q || squash(c.title) == q -> 0
        squash(c.title).startsWith(q) || c.id.startsWith(q) -> 1
        startsAWord(c.title, q) -> 2
        q in squash(c.title) -> 3
        startsAWord(c.genre, q) -> 4
        else -> 9
    }
    return channels.filter { rank(it) < 9 }
        .minWithOrNull(compareBy({ rank(it) }, { it.id !in favorites }, { -it.listeners }))
}

/** Channels list .pls playlists; the player needs the stream URL inside. */
suspend fun resolveStream(ch: Channel): String {
    val pl = pickPlaylist(ch) ?: throw IOException("no stream listed")
    if (!pl.url.endsWith(".pls")) return pl.url
    val text = httpGet(pl.url)
    return Regex("""(?m)^File\d+=(\S+)""").find(text)?.groupValues?.get(1)
        ?: throw IOException("empty playlist")
}

fun ago(unixSeconds: Long): String {
    if (unixSeconds <= 0) return ""
    val m = (System.currentTimeMillis() / 1000 - unixSeconds) / 60
    return when {
        m < 1 -> "now"
        m < 60 -> "$m min"
        else -> "${m / 60} h"
    }
}
