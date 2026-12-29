package com.disckmusic.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.text.Normalizer
import java.util.concurrent.TimeUnit

data class Song(
    val id: String,
    val title: String,
    val artist: String,
    val thumbnail: String,
    val durationSec: Int = 0
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("title", title).put("artist", artist)
        .put("thumbnail", thumbnail).put("durationSec", durationSec)

    companion object {
        fun fromJson(o: JSONObject): Song = Song(
            id = o.optString("id"),
            title = o.optString("title", "-"),
            artist = o.optString("artist", "YouTube Music"),
            thumbnail = o.optString("thumbnail"),
            durationSec = o.optInt("durationSec", 0)
        )
    }
}

data class ArtistProfile(
    val name: String,
    val avatar: String,
    val banner: String,
    val description: String,
    val subscribers: Long,
    val songs: List<Song>
)

enum class SongGroup(val idLabel: String, val enLabel: String) {
    OFFICIAL("Lagu resmi", "Official songs"),
    COVER("Cover", "Covers"),
    ALBUM("Full album", "Full albums"),
    LIVE("Live", "Live"),
    REMIX("Remix & versi lain", "Remixes & other versions")
}

fun groupOf(song: Song): SongGroup {
    val t = song.title.lowercase()
    return when {
        t.contains("cover") -> SongGroup.COVER
        t.contains("full album") || t.contains("album lengkap") || song.durationSec > 900 -> SongGroup.ALBUM
        t.contains(" live") || t.contains("[live") || t.contains("(live") -> SongGroup.LIVE
        t.contains("remix") || t.contains("slowed") || t.contains("reverb") ||
            t.contains("nightcore") || t.contains("sped up") -> SongGroup.REMIX
        else -> SongGroup.OFFICIAL
    }
}

fun grouped(songs: List<Song>): List<Pair<SongGroup, List<Song>>> =
    SongGroup.entries.mapNotNull { g ->
        val list = songs.filter { groupOf(it) == g }
        if (list.isEmpty()) null else g to list
    }

object MusicApi {
    private val piped = listOf(
        "https://api.piped.private.coffee",
        "https://pipedapi.wireway.ch",
        "https://pipedapi.tokhmi.xyz",
        "https://piped-api.garudalinux.org",
        "https://pipedapi.nhungnv.com",
        "https://pipedapi.kavin.rocks",
        "https://pipedapi.adminforge.de",
        "https://api.piped.yt",
        "https://pipedapi.drgns.space",
        "https://pipedapi.darkness.services",
        "https://pipedapi.leptons.xyz",
        "https://pipedapi.nosebs.ru",
        "https://pipedapi-libre.kavin.rocks",
        "https://piped-api.privacy.com.de",
        "https://pipedapi.owo.si",
        "https://pipedapi.ducks.party",
        "https://piped-api.codespace.cz",
        "https://pipedapi.reallyaweso.me",
        "https://pipedapi.orangenet.cc"
    )
    private val invidious = listOf(
        "https://yt.chocolatemoo53.com",
        "https://y.com.sb",
        "https://invidious.flokinet.to",
        "https://invidious.darkness.services",
        "https://inv.nadeko.net",
        "https://invidious.nerdvpn.de",
        "https://invidious.tiekoetter.com",
        "https://yewtu.be"
    )

    private val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .build()

    private fun enc(v: String): String = URLEncoder.encode(v, "UTF-8")

    fun cleanArtist(a: String?): String {
        val out = (a ?: "")
            .replace(Regex("\\s*-\\s*Topic$", RegexOption.IGNORE_CASE), "")
            .replace(Regex("VEVO$", RegexOption.IGNORE_CASE), "")
            .trim()
        return out.ifEmpty { "YouTube Music" }
    }

    fun normalizeName(v: String?): String {
        val noAccent = Normalizer.normalize(v ?: "", Normalizer.Form.NFD)
            .replace(Regex("[\\u0300-\\u036f]"), "")
        return noAccent.lowercase()
            .replace("&", " and ")
            .replace(Regex("[^a-z0-9]+"), " ")
            .trim()
    }

    private fun artistCoreName(v: String?): String =
        normalizeName(v).replace(Regex("\\s+(official|music|channel|records|vevo|topic)$"), "").trim()

    /** Profil artis hanya untuk nama yang sama persis, sama seperti web v2.6. */
    fun artistScore(query: String, name: String): Int {
        val q = artistCoreName(query)
        val n = artistCoreName(name)
        if (q.isEmpty() || n.isEmpty()) return 0
        if (q == n) return 100
        if (q.replace(" ", "") == n.replace(" ", "")) return 100
        return 0
    }

    /** Judul lagu: ada judul sama persis plus versi penyanyi lain, misalnya ori dan cover. */
    fun titleSearchEvidence(query: String, songs: List<Song>): Boolean {
        val q = normalizeName(query)
        if (q.isEmpty() || songs.isEmpty()) return false
        var exact = false
        val matched = songs.filter { song ->
            val title = normalizeName(song.title)
            if (title == q) exact = true
            title == q || title.startsWith("$q ")
        }
        if (!exact || matched.size < 2) return false
        return matched.map { normalizeName(it.artist) }.filter { it.isNotEmpty() }.toSet().size >= 2
    }

    fun isArtistSong(song: Song, artistName: String): Boolean {
        val a = normalizeName(song.artist)
        val n = normalizeName(artistName)
        if (a.isEmpty() || n.isEmpty()) return false
        if (a == n) return true
        val short = if (a.length < n.length) a else n
        val long = if (a.length < n.length) n else a
        if (short.length >= 4 && long.startsWith("$short ")) return true
        val title = " " + normalizeName(song.title) + " "
        return listOf(" feat ", " ft ", " featuring ", " with ", " bersama ")
            .any { title.contains("$it$n ") }
    }

    private fun getBlocking(url: String): String? {
        return try {
            val req = Request.Builder().url(url)
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) Disckmusic/0.1")
                .header("Accept-Language", "id-ID,id;q=0.9,en;q=0.8")
                .build()
            client.newCall(req).execute().use { res ->
                if (!res.isSuccessful) null else res.body?.string()
            }
        } catch (e: Exception) {
            null
        }
    }

    private suspend fun get(url: String): String? = withContext(Dispatchers.IO) { getBlocking(url) }

    private fun thumb(id: String, raw: String?): String {
        if (!raw.isNullOrBlank() && raw.startsWith("http")) return raw
        return "https://i.ytimg.com/vi/$id/hqdefault.jpg"
    }

    private fun parsePipedItems(items: JSONArray?, defaultArtist: String? = null): List<Song> {
        if (items == null) return emptyList()
        val out = mutableListOf<Song>()
        val seen = mutableSetOf<String>()
        for (i in 0 until items.length()) {
            val item = items.optJSONObject(i) ?: continue
            val url = item.optString("url")
            val id = item.optString("videoId").ifEmpty {
                url.substringAfter("v=", "").substringBefore("&").substringBefore("?")
            }
            if (!id.matches(Regex("[A-Za-z0-9_-]{11}")) || !seen.add(id)) continue
            val duration = item.optInt("duration", 0)
            if (duration >= 5400) continue
            out.add(
                Song(
                    id = id,
                    title = item.optString("title", "-").trim().ifEmpty { "-" },
                    artist = cleanArtist(item.optString("uploaderName").ifEmpty {
                        item.optString("uploader").ifEmpty { defaultArtist ?: "" }
                    }),
                    thumbnail = thumb(id, item.optString("thumbnail")),
                    durationSec = maxOf(0, duration)
                )
            )
        }
        return out
    }

    suspend fun search(query: String): List<Song> {
        for (base in piped.take(8)) {
            for (filter in listOf("music_songs", "videos")) {
                val body = get("$base/search?q=${enc(query)}&filter=$filter") ?: continue
                try {
                    val songs = parsePipedItems(JSONObject(body).optJSONArray("items"))
                    if (songs.size >= 3) return songs
                } catch (e: Exception) { /* coba server berikutnya */ }
            }
        }
        for (base in invidious.take(5)) {
            val body = get("$base/api/v1/search?q=${enc(query)}&type=video&region=ID") ?: continue
            try {
                val arr = JSONArray(body)
                val out = mutableListOf<Song>()
                val seen = mutableSetOf<String>()
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    val id = item.optString("videoId")
                    if (!id.matches(Regex("[A-Za-z0-9_-]{11}")) || !seen.add(id)) continue
                    val duration = item.optInt("lengthSeconds", 0)
                    if (duration >= 5400) continue
                    val thumbs = item.optJSONArray("videoThumbnails")
                    val rawThumb = thumbs?.optJSONObject(0)?.optString("url")
                    out.add(
                        Song(
                            id, item.optString("title", "-"),
                            cleanArtist(item.optString("author")),
                            thumb(id, rawThumb), maxOf(0, duration)
                        )
                    )
                }
                if (out.size >= 3) return out
            } catch (e: Exception) { /* coba server berikutnya */ }
        }
        throw IllegalStateException("Server lagu sedang sibuk")
    }

    suspend fun trending(): List<Song> {
        for (base in piped.take(8)) {
            val body = get("$base/trending?region=ID") ?: continue
            try {
                val songs = parsePipedItems(JSONArray(body)).filter { it.durationSec == 0 || it.durationSec > 60 }
                if (songs.size >= 5) return songs
            } catch (e: Exception) { /* coba server berikutnya */ }
        }
        return search("lagu indonesia populer")
    }

    /** Hanya mengembalikan profil bila nama channel sama persis dengan kata kunci. */
    suspend fun artistProfile(query: String): ArtistProfile? {
        for (base in piped.take(6)) {
            for (filter in listOf("music_artists", "channels")) {
                val body = get("$base/search?q=${enc(query)}&filter=$filter") ?: continue
                try {
                    val items = JSONObject(body).optJSONArray("items") ?: continue
                    var bestId: String? = null
                    var bestName = ""
                    var bestAvatar = ""
                    var bestDesc = ""
                    var bestSubs = 0L
                    for (i in 0 until items.length()) {
                        val item = items.optJSONObject(i) ?: continue
                        val name = cleanArtist(item.optString("name").ifEmpty { item.optString("title") })
                        if (artistScore(query, name) < 100) continue
                        val id = item.optString("url").substringAfter("/channel/", "")
                            .substringBefore("/").substringBefore("?").substringBefore("#")
                        if (id.isEmpty()) continue
                        bestId = id
                        bestName = name
                        bestAvatar = item.optString("thumbnail")
                        bestDesc = item.optString("description")
                        bestSubs = item.optLong("subscribers", 0)
                        break
                    }
                    val channelId = bestId ?: continue
                    var songs: List<Song> = emptyList()
                    var banner = ""
                    val detailBody = get("$base/channel/$channelId")
                    if (detailBody != null) {
                        try {
                            val d = JSONObject(detailBody)
                            bestName = cleanArtist(d.optString("name").ifEmpty { bestName })
                            bestAvatar = d.optString("avatarUrl").ifEmpty { bestAvatar }
                            banner = d.optString("bannerUrl")
                            bestDesc = d.optString("description").ifEmpty { bestDesc }
                            bestSubs = d.optLong("subscriberCount", bestSubs)
                            songs = parsePipedItems(d.optJSONArray("relatedStreams"), bestName)
                        } catch (e: Exception) { /* profil dasar tetap dipakai */ }
                    }
                    return ArtistProfile(bestName, bestAvatar, banner, shortDescription(bestDesc), bestSubs, songs)
                } catch (e: Exception) { /* coba server berikutnya */ }
            }
        }
        return null
    }

    /** Deskripsi singkat saja: tanpa kontak manajer, tautan, dan sejenisnya. */
    fun shortDescription(desc: String?): String {
        val raw = (desc ?: "").replace("\r", "").trim()
        if (raw.isEmpty()) return ""
        val bad = Regex(
            "(https?:|www\\.|@|e-?mail|whats\\s?app|contact|kontak|manager|manajer|management|booking|business|follow|subscribe|instagram|tiktok|twitter|facebook|youtube|spotify)",
            RegexOption.IGNORE_CASE
        )
        val prof = Regex(
            "(singer|penyanyi|vocalist|vokalis|actor|aktor|actress|aktris|comedian|komedian|songwriter|penulis lagu|musician|musisi|rapper|producer|produser|composer|komposer|band|grup musik|duo|presenter|model|dancer|penari|dj|guitarist|gitaris|pianist|pianis|recording artist|artis rekaman)",
            RegexOption.IGNORE_CASE
        )
        val segments = raw.split(Regex("\\n+|[•|;]+"))
            .flatMap { part -> Regex("[^.!?]+[.!?]+|[^.!?]+$").findAll(part).map { it.value }.toList() }
            .map { it.replace(Regex("#\\S+"), "").replace(Regex("\\s+"), " ").trim() }
            .filter { it.length >= 3 && !bad.containsMatchIn(it) && (prof.containsMatchIn(it) || (it.contains(" ") && it.length >= 12)) }
        if (segments.isEmpty()) return ""
        var out = segments.firstOrNull { prof.containsMatchIn(it) && it.length <= 200 } ?: segments[0]
        if (out.length > 180) out = out.take(177).substringBeforeLast(" ") + "…"
        return out
    }

    suspend fun lyrics(title: String, artist: String): String? {
        val cleanTitle = title
            .replace(Regex("\\(.*?\\)|\\[.*?]"), "")
            .replace(Regex("(?i)official.*$"), "")
            .trim()
        val urls = listOf(
            "https://lrclib.net/api/get?artist_name=${enc(artist)}&track_name=${enc(cleanTitle)}",
            "https://lrclib.net/api/search?artist_name=${enc(artist)}&track_name=${enc(cleanTitle)}"
        )
        for (url in urls) {
            val body = get(url) ?: continue
            try {
                val obj = if (body.trimStart().startsWith("[")) {
                    JSONArray(body).optJSONObject(0) ?: continue
                } else JSONObject(body)
                val synced = obj.optString("syncedLyrics")
                val plain = obj.optString("plainLyrics")
                val text = synced.ifEmpty { plain }
                if (text.isNotBlank()) {
                    return text.lines()
                        .map { it.replace(Regex("^\\[\\d+:\\d+(\\.\\d+)?]\\s*"), "") }
                        .joinToString("\n").trim()
                }
            } catch (e: Exception) { /* coba jalur berikutnya */ }
        }
        return null
    }

    private val streamCache = mutableMapOf<String, Pair<String, Long>>()

    /**
     * Mengambil alamat audio asli. Dipanggil dari thread pemutar,
     * jadi boleh menunggu jaringan. Proxy pribadi dicoba duluan bila terisi.
     */
    fun resolveAudioUrlBlocking(videoId: String, proxyBase: String): String? {
        val cached = streamCache[videoId]
        if (cached != null && System.currentTimeMillis() - cached.second < 20 * 60 * 1000) {
            return cached.first
        }
        for (base in piped) {
            val target = "$base/streams/$videoId"
            val body = if (proxyBase.isNotBlank()) {
                getBlocking(proxyBase.trimEnd('/') + "?url=" + enc(target)) ?: getBlocking(target)
            } else getBlocking(target)
            if (body == null) continue
            try {
                val streams = JSONObject(body).optJSONArray("audioStreams") ?: continue
                var bestUrl: String? = null
                var bestScore = -1L
                for (i in 0 until streams.length()) {
                    val s = streams.optJSONObject(i) ?: continue
                    val url = s.optString("url")
                    if (!url.startsWith("http")) continue
                    val mime = s.optString("mimeType")
                    val bitrate = s.optLong("bitrate", 0)
                    val score = bitrate + if (mime.contains("mp4") || mime.contains("m4a")) 1_000_000 else 0
                    if (score > bestScore) {
                        bestScore = score
                        bestUrl = url
                    }
                }
                if (bestUrl != null) {
                    streamCache[videoId] = bestUrl to System.currentTimeMillis()
                    return bestUrl
                }
            } catch (e: Exception) { /* coba server berikutnya */ }
        }
        return null
    }
}
