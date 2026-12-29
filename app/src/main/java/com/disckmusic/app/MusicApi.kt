package com.disckmusic.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.text.Normalizer
import java.util.concurrent.Callable
import java.util.concurrent.ExecutorCompletionService
import java.util.concurrent.Executors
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

/** Satu baris lirik. timeMs -1 artinya waktunya belum diketahui. */
data class LyricLine(val timeMs: Long, val text: String)

/**
 * Lirik beserta waktunya.
 * synced true berarti waktu tiap baris berasal dari sumber lirik/subtitle,
 * jadi highlight bisa berpindah tepat mengikuti suara penyanyi.
 * synced false berarti teksnya akurat tetapi waktunya perkiraan.
 */
data class SyncedLyrics(val lines: List<LyricLine>, val synced: Boolean)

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

/**
 * Aturan utama Disckmusic Android: hanya lagu resmi satu lagu dari artisnya.
 * Cover orang lain, full album, kompilasi, kumpulan lagu, karaoke,
 * remix, slowed, dan versi live tidak ditampilkan sama sekali.
 */
private val bannedTitlePatterns = listOf(
    Regex("\\bcover\\b"), Regex("full album"), Regex("album lengkap"),
    Regex("compilation"), Regex("kompilasi"), Regex("kumpulan lagu"),
    Regex("\\bplaylist\\b"), Regex("\\bmedley\\b"), Regex("nonstop"),
    Regex("non-stop"), Regex("1 jam"), Regex("one hour"), Regex("karaoke"),
    Regex("instrumental"), Regex("backing track"), Regex("\\bslowed\\b"),
    Regex("\\breverb\\b"), Regex("nightcore"), Regex("sped up"),
    Regex("\\bremix\\b"), Regex("live version"), Regex("live performance"),
    Regex("live session"), Regex("\\(live\\)"), Regex("\\[live"),
    Regex("\\bkonser\\b"), Regex("full concert"), Regex("best of"),
    Regex("greatest hits"), Regex("top hits"), Regex("lagu terbaik"),
    Regex("all songs"), Regex("semua lagu"), Regex("tanpa iklan"),
    Regex("\\blyrics? video\\b.*\\bcover\\b")
)

fun isOfficialSingle(song: Song): Boolean {
    if (song.durationSec in 1..59) return false
    if (song.durationSec > 600) return false
    val t = song.title.lowercase()
    if (bannedTitlePatterns.any { it.containsMatchIn(t) }) return false
    return true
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
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build()

    /** Klien khusus alamat audio: batas waktu pendek supaya tombol putar cepat. */
    private val fastClient = OkHttpClient.Builder()
        .connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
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

    /** Profil artis hanya untuk nama yang sama persis. */
    fun artistScore(query: String, name: String): Int {
        val q = artistCoreName(query)
        val n = artistCoreName(name)
        if (q.isEmpty() || n.isEmpty()) return 0
        if (q == n) return 100
        if (q.replace(" ", "") == n.replace(" ", "")) return 100
        return 0
    }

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

    private fun getBlocking(url: String, fast: Boolean = false): String? {
        return try {
            val req = Request.Builder().url(url)
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) Disckmusic/0.3")
                .header("Accept-Language", "id-ID,id;q=0.9,en;q=0.8")
                .build()
            (if (fast) fastClient else client).newCall(req).execute().use { res ->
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
            val song = Song(
                id = id,
                title = item.optString("title", "-").trim().ifEmpty { "-" },
                artist = cleanArtist(item.optString("uploaderName").ifEmpty {
                    item.optString("uploader").ifEmpty { defaultArtist ?: "" }
                }),
                thumbnail = thumb(id, item.optString("thumbnail")),
                durationSec = maxOf(0, duration)
            )
            if (isOfficialSingle(song)) out.add(song)
        }
        return out
    }

    /**
     * Pencarian hanya memakai katalog lagu YouTube Music (music_songs),
     * bukan video umum. Itu yang membuat cover dan video bukan lagu
     * tidak ikut masuk. Hasil beberapa server digabung.
     */
    suspend fun search(query: String): List<Song> {
        val merged = LinkedHashMap<String, Song>()
        for (base in piped.take(8)) {
            val body = get("$base/search?q=${enc(query)}&filter=music_songs") ?: continue
            try {
                parsePipedItems(JSONObject(body).optJSONArray("items"))
                    .forEach { merged.putIfAbsent(it.id, it) }
            } catch (e: Exception) { /* coba server berikutnya */ }
            if (merged.size >= 20) break
            if (merged.size >= 8) break
        }
        if (merged.isNotEmpty()) return merged.values.toList()

        // Cadangan terakhir: video umum, tetapi saringannya sangat ketat.
        for (base in piped.take(5)) {
            val body = get("$base/search?q=${enc(query)}&filter=videos") ?: continue
            try {
                val strict = parsePipedItems(JSONObject(body).optJSONArray("items")).filter { song ->
                    val t = song.title.lowercase()
                    t.contains("official") || normalizeName(song.title)
                        .contains(normalizeName(song.artist))
                }
                if (strict.size >= 3) return strict
            } catch (e: Exception) { /* coba server berikutnya */ }
        }
        throw IllegalStateException("Server lagu sedang sibuk")
    }

    /**
     * Beranda bukan trending YouTube umum lagi, melainkan gabungan
     * pencarian lagu resmi populer Indonesia.
     */
    suspend fun home(): List<Song> = coroutineScope {
        val queries = listOf(
            "lagu pop indonesia populer",
            "lagu indonesia terbaru",
            "top lagu indonesia"
        )
        val results = queries.map { q ->
            async(Dispatchers.IO) {
                try { search(q) } catch (e: Exception) { emptyList() }
            }
        }.awaitAll()
        val merged = LinkedHashMap<String, Song>()
        val maxSize = results.maxOfOrNull { it.size } ?: 0
        for (i in 0 until maxSize) {
            for (list in results) {
                list.getOrNull(i)?.let { merged.putIfAbsent(it.id, it) }
            }
        }
        if (merged.isEmpty()) throw IllegalStateException("Server lagu sedang sibuk")
        merged.values.toList()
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
                                .filter { isArtistSong(it, bestName) }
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

    /** Mengambil judul lagu bersih dari judul video yang panjang. */
    fun titleCandidates(song: Song): List<String> {
        var t = song.title
            .replace(Regex("\\(.*?\\)|\\[.*?]"), " ")
            .replace(Regex("(?i)\\b(official|music video|video clip|video klip|lyric video|lyrics video|lyric|lyrics|audio|visualizer|mv)\\b"), " ")
            .replace(Regex("\\s+"), " ")
            .trim(' ', '-', '–', '|')
        val artistNorm = normalizeName(song.artist)
        val parts = t.split(Regex("\\s+[-–—|]\\s+"))
            .map { it.trim() }
            .filter { it.isNotEmpty() && normalizeName(it) != artistNorm }
        val candidates = mutableListOf<String>()
        if (parts.isNotEmpty()) {
            // Bagian yang bukan nama artis, utamakan yang pertama.
            candidates.add(parts.first())
            if (parts.size > 1) candidates.add(parts.maxByOrNull { it.length } ?: parts.first())
        }
        candidates.add(t)
        // Judul tanpa nama artis di depan atau belakang.
        val withoutArtist = t.replace(Regex("(?i)^${Regex.escape(song.artist)}\\s*[-–—:]?\\s*"), "")
            .replace(Regex("(?i)\\s*[-–—:]?\\s*${Regex.escape(song.artist)}$"), "")
            .trim()
        if (withoutArtist.isNotEmpty()) candidates.add(withoutArtist)
        return candidates.map { it.trim() }.filter { it.length >= 2 }.distinct()
    }

    private fun cleanLyricsText(text: String): String {
        val lines = text.lines()
            .map { it.replace(Regex("^\\[\\d+:\\d+(\\.\\d+)?]\\s*"), "").trim() }
        val out = mutableListOf<String>()
        for (line in lines) {
            if (line.isEmpty()) {
                if (out.isNotEmpty() && out.last().isNotEmpty()) out.add("")
            } else if (out.lastOrNull() != line) {
                out.add(line)
            }
        }
        return out.joinToString("\n").trim()
    }

    private fun plainToLyrics(text: String): SyncedLyrics? {
        val lines = cleanLyricsText(text).lines()
            .filterNot { it.matches(Regex("^\\[.*]$")) }
            .map { LyricLine(-1L, it) }
        return if (lines.any { it.text.isNotBlank() }) SyncedLyrics(lines, false) else null
    }

    /** Membaca lirik format LRC: [menit:detik] teks, satu baris bisa punya banyak waktu. */
    private fun parseLrc(text: String): List<LyricLine> {
        val timeRegex = Regex("\\[(\\d{1,2}):(\\d{2})(?:[.:](\\d{1,3}))?]")
        val offsetRegex = Regex("\\[offset:\\s*([+-]?\\d+)]", RegexOption.IGNORE_CASE)
        var offsetMs = 0L
        val out = mutableListOf<LyricLine>()
        for (rawLine in text.lines()) {
            offsetRegex.find(rawLine)?.let {
                offsetMs = it.groupValues[1].toLongOrNull() ?: 0L
            }
            val matches = timeRegex.findAll(rawLine).toList()
            if (matches.isEmpty()) continue
            val lyricText = rawLine
                .replace(timeRegex, "")
                .replace(Regex("<\\d{1,2}:\\d{2}(?:[.:]\\d{1,3})?>"), "")
                .trim()
            for (m in matches) {
                val minutes = m.groupValues[1].toLongOrNull() ?: continue
                val seconds = m.groupValues[2].toLongOrNull() ?: continue
                val fraction = m.groupValues[3].padEnd(3, '0').take(3).toLongOrNull() ?: 0L
                val timeMs = ((minutes * 60 + seconds) * 1000 + fraction - offsetMs)
                    .coerceAtLeast(0L)
                out.add(LyricLine(timeMs, lyricText))
            }
        }
        val sorted = out.sortedBy { it.timeMs }
        val result = mutableListOf<LyricLine>()
        for (line in sorted) {
            val last = result.lastOrNull()
            if (last != null && last.timeMs == line.timeMs && last.text == line.text) continue
            if (line.text.isEmpty() && last != null && last.text.isEmpty()) continue
            result.add(line)
        }
        return result
    }

    private fun lyricsFromLrclibObject(obj: JSONObject): SyncedLyrics? {
        val syncedText = obj.optString("syncedLyrics")
        if (syncedText.isNotBlank()) {
            val lines = parseLrc(syncedText)
            if (lines.count { it.text.isNotBlank() } >= 3) {
                return SyncedLyrics(lines, true)
            }
        }
        val plain = obj.optString("plainLyrics")
        if (plain.isBlank()) return null
        return plainToLyrics(plain)
    }

    /**
     * Bila teks lirik akurat tetapi tidak ada waktunya, waktunya dipinjam
     * dari subtitle video resminya supaya highlight tetap mengikuti
     * tempo nyanyian, bukan sekadar dibagi rata menurut durasi.
     */
    private fun alignPlainToCues(plain: SyncedLyrics, cues: SyncedLyrics): SyncedLyrics {
        val cueTimes = cues.lines
            .filter { it.text.isNotBlank() && it.timeMs >= 0 }
            .map { it.timeMs }
        val nonBlank = plain.lines.indices.filter { plain.lines[it].text.isNotBlank() }
        if (cueTimes.size < 3 || nonBlank.size < 3) return plain
        val result = plain.lines.toMutableList()
        var lastTime = -1L
        for (entry in nonBlank.withIndex()) {
            val order = entry.index
            val index = entry.value
            val fraction = if (nonBlank.size == 1) 0.0
                else order.toDouble() / (nonBlank.size - 1).toDouble()
            val cueIndex = (fraction * (cueTimes.size - 1) + 0.5).toInt()
                .coerceIn(0, cueTimes.size - 1)
            var timeMs = cueTimes[cueIndex]
            if (timeMs <= lastTime) timeMs = lastTime + 700
            lastTime = timeMs
            result[index] = result[index].copy(timeMs = timeMs)
        }
        return SyncedLyrics(result, false)
    }

    /**
     * Lirik dicari berlapis dengan mengutamakan yang ada waktunya:
     * LRCLIB sinkron, subtitle manual video resmi, teks akurat yang
     * waktunya dipinjam dari subtitle, terakhir teks biasa.
     */
    suspend fun lyrics(song: Song): SyncedLyrics? {
        val candidates = titleCandidates(song)
        val artist = song.artist
        var plainFallback: SyncedLyrics? = null

        for (title in candidates) {
            val body = get(
                "https://lrclib.net/api/get?artist_name=${enc(artist)}&track_name=${enc(title)}" +
                    if (song.durationSec > 0) "&duration=${song.durationSec}" else ""
            ) ?: continue
            try {
                val result = lyricsFromLrclibObject(JSONObject(body))
                if (result != null && result.synced) return result
                if (plainFallback == null) plainFallback = result
            } catch (e: Exception) { /* lanjut */ }
        }

        for (title in candidates) {
            val body = get(
                "https://lrclib.net/api/search?artist_name=${enc(artist)}&track_name=${enc(title)}"
            ) ?: continue
            try {
                val arr = JSONArray(body)
                var best: JSONObject? = null
                var bestScore = -1
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    var score = 0
                    if (normalizeName(item.optString("artistName")) == normalizeName(artist)) score += 50
                    if (normalizeName(item.optString("trackName")) == normalizeName(title)) score += 50
                    if (item.optString("syncedLyrics").isNotBlank()) score += 30
                    val dur = item.optInt("duration", 0)
                    if (song.durationSec > 0 && dur > 0 &&
                        kotlin.math.abs(dur - song.durationSec) <= 5
                    ) score += 20
                    if (score > bestScore) {
                        bestScore = score
                        best = item
                    }
                }
                if (best != null && bestScore >= 50) {
                    val result = lyricsFromLrclibObject(best)
                    if (result != null && result.synced) return result
                    if (plainFallback == null) plainFallback = result
                }
            } catch (e: Exception) { /* lanjut */ }
        }

        for (title in candidates) {
            val body = get("https://lrclib.net/api/search?q=${enc("$artist $title")}") ?: continue
            try {
                val arr = JSONArray(body)
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    if (normalizeName(item.optString("artistName")) == normalizeName(artist) ||
                        normalizeName(item.optString("trackName")) == normalizeName(title)
                    ) {
                        val result = lyricsFromLrclibObject(item)
                        if (result != null && result.synced) return result
                        if (plainFallback == null) plainFallback = result
                    }
                }
            } catch (e: Exception) { /* lanjut */ }
        }

        val subtitle = subtitleLyrics(song.id)
        if (subtitle != null) {
            val subLyrics = subtitle.first
            val manual = subtitle.second
            val fallback = plainFallback
            if (manual || fallback == null) return subLyrics
            return alignPlainToCues(fallback, subLyrics)
        }

        plainFallback?.let { return it }

        for (title in candidates) {
            val a = enc(artist).replace("+", "%20")
            val t = enc(title).replace("+", "%20")
            val body = get("https://api.lyrics.ovh/v1/$a/$t") ?: continue
            try {
                val text = JSONObject(body).optString("lyrics")
                if (text.isNotBlank()) plainToLyrics(text)?.let { return it }
            } catch (e: Exception) { /* lanjut */ }
        }

        return null
    }

    /**
     * Subtitle dari video resminya beserta waktunya.
     * Nilai kedua true bila subtitle dibuat manual, false bila otomatis.
     */
    private suspend fun subtitleLyrics(videoId: String): Pair<SyncedLyrics, Boolean>? {
        for (base in piped.take(6)) {
            val body = get("$base/streams/$videoId") ?: continue
            try {
                val subs = JSONObject(body).optJSONArray("subtitles") ?: continue
                // Triple: alamat subtitle, kode bahasa, hasil otomatis atau bukan
                val list = mutableListOf<Triple<String, String, Boolean>>()
                for (i in 0 until subs.length()) {
                    val s = subs.optJSONObject(i) ?: continue
                    val url = s.optString("url")
                    if (!url.startsWith("http")) continue
                    list.add(
                        Triple(
                            url,
                            s.optString("code").lowercase(),
                            s.optBoolean("autoGenerated", false)
                        )
                    )
                }
                val ordered = list.sortedWith(
                    compareBy<Triple<String, String, Boolean>> { it.third }
                        .thenBy {
                            when {
                                it.second.startsWith("id") || it.second.startsWith("in") -> 0
                                it.second.startsWith("en") -> 1
                                else -> 2
                            }
                        }
                )
                for (sub in ordered.take(3)) {
                    val raw = get(sub.first) ?: continue
                    val timed = parseSubtitleTimed(raw)
                    if (timed.fold(0) { acc, line -> acc + line.text.length } >= 80) {
                        return SyncedLyrics(timed, true) to !sub.third
                    }
                    val plain = parseSubtitle(raw)
                    if (plain.length >= 80) {
                        plainToLyrics(plain)?.let { return it to !sub.third }
                    }
                }
            } catch (e: Exception) { /* coba server berikutnya */ }
        }
        return null
    }

    private fun unescapeHtml(text: String): String = text
        .replace("&amp;", "&").replace("&quot;", "\"")
        .replace("&#39;", "'").replace("&apos;", "'")
        .replace("&lt;", "<").replace("&gt;", ">")
        .replace("&nbsp;", " ")

    private fun cleanCueText(text: String): String {
        val cleaned = unescapeHtml(
            text.replace(Regex("(?i)<br\\s*/?>"), " ")
                .replace(Regex("<[^>]+>"), "")
        ).replace(Regex("\\s+"), " ").trim()
        // Penanda seperti [Musik] atau (tepuk tangan) bukan lirik.
        if (cleaned.matches(Regex("^[\\[(].*[\\])]$"))) return ""
        return cleaned
    }

    private fun normalizeCueLines(lines: List<LyricLine>): List<LyricLine> {
        val out = mutableListOf<LyricLine>()
        for (line in lines.sortedBy { it.timeMs }) {
            val text = cleanCueText(line.text)
            if (text.isEmpty()) continue
            val last = out.lastOrNull()
            if (last != null && last.text == text) continue
            // Subtitle otomatis sering bergulir: baris baru memuat baris lama.
            if (last != null && last.text.length >= 4 && text.startsWith(last.text)) {
                out[out.size - 1] = LyricLine(last.timeMs, text)
                continue
            }
            if (last != null && last.text.startsWith(text)) continue
            out.add(LyricLine(line.timeMs.coerceAtLeast(0L), text))
        }
        return out
    }

    private fun parseClockTime(token: String): Long {
        val parts = token.trim().split(":")
        if (parts.isEmpty()) return -1L
        val secParts = parts.last().replace(',', '.').split(".")
        val seconds = secParts[0].toLongOrNull() ?: return -1L
        val fraction = if (secParts.size > 1) {
            secParts[1].padEnd(3, '0').take(3).toLongOrNull() ?: 0L
        } else 0L
        var minutes = 0L
        var hours = 0L
        if (parts.size >= 2) minutes = parts[parts.size - 2].toLongOrNull() ?: return -1L
        if (parts.size >= 3) hours = parts[parts.size - 3].toLongOrNull() ?: return -1L
        return ((hours * 60 + minutes) * 60 + seconds) * 1000 + fraction
    }

    private fun parseTimeAttr(value: String): Long {
        val v = value.trim()
        return when {
            v.endsWith("ms") -> v.removeSuffix("ms").toDoubleOrNull()?.toLong() ?: -1L
            v.endsWith("s") -> ((v.removeSuffix("s").toDoubleOrNull() ?: return -1L) * 1000).toLong()
            v.contains(":") -> parseClockTime(v)
            else -> ((v.toDoubleOrNull() ?: return -1L) * 1000).toLong()
        }
    }

    /** Membaca waktu tiap baris subtitle: format JSON, VTT, TTML, dan XML lama. */
    private fun parseSubtitleTimed(raw: String): List<LyricLine> {
        if (raw.contains("\"events\"")) {
            try {
                val events = JSONObject(raw).optJSONArray("events")
                if (events != null) {
                    val lines = mutableListOf<LyricLine>()
                    for (i in 0 until events.length()) {
                        val event = events.optJSONObject(i) ?: continue
                        val segs = event.optJSONArray("segs") ?: continue
                        val sb = StringBuilder()
                        for (j in 0 until segs.length()) {
                            sb.append(segs.optJSONObject(j)?.optString("utf8") ?: "")
                        }
                        lines.add(LyricLine(event.optLong("tStartMs", -1L), sb.toString()))
                    }
                    val normalized = normalizeCueLines(lines.filter { it.timeMs >= 0 })
                    if (normalized.isNotEmpty()) return normalized
                }
            } catch (e: Exception) { /* coba format lain */ }
        }

        if (raw.contains("-->")) {
            val lines = mutableListOf<LyricLine>()
            val rawLines = raw.lines()
            var i = 0
            while (i < rawLines.size) {
                val line = rawLines[i]
                if (line.contains("-->")) {
                    val start = parseClockTime(line.substringBefore("-->"))
                    val textParts = mutableListOf<String>()
                    i++
                    while (i < rawLines.size && rawLines[i].isNotBlank() &&
                        !rawLines[i].contains("-->")
                    ) {
                        textParts.add(rawLines[i])
                        i++
                    }
                    if (start >= 0) lines.add(LyricLine(start, textParts.joinToString(" ")))
                } else {
                    i++
                }
            }
            val normalized = normalizeCueLines(lines)
            if (normalized.isNotEmpty()) return normalized
        }

        val pRegex = Regex(
            "<p[^>]*\\bbegin=\"([^\"]+)\"[^>]*>(.*?)</p>",
            RegexOption.DOT_MATCHES_ALL
        )
        val pLines = pRegex.findAll(raw).mapNotNull { m ->
            val start = parseTimeAttr(m.groupValues[1])
            if (start < 0) null else LyricLine(start, m.groupValues[2])
        }.toList()
        if (pLines.isNotEmpty()) {
            val normalized = normalizeCueLines(pLines)
            if (normalized.isNotEmpty()) return normalized
        }

        val textRegex = Regex(
            "<text[^>]*\\bstart=\"([0-9.]+)\"[^>]*>(.*?)</text>",
            RegexOption.DOT_MATCHES_ALL
        )
        val textLines = textRegex.findAll(raw).mapNotNull { m ->
            val startSec = m.groupValues[1].toDoubleOrNull() ?: return@mapNotNull null
            LyricLine((startSec * 1000).toLong(), m.groupValues[2])
        }.toList()
        return normalizeCueLines(textLines)
    }

    private fun parseSubtitle(raw: String): String {
        var text = raw
        if (text.contains("\"events\"")) {
            try {
                val events = JSONObject(text).optJSONArray("events")
                if (events != null) {
                    val sb = StringBuilder()
                    for (i in 0 until events.length()) {
                        val segs = events.optJSONObject(i)?.optJSONArray("segs") ?: continue
                        for (j in 0 until segs.length()) {
                            sb.append(segs.optJSONObject(j)?.optString("utf8") ?: "")
                        }
                        sb.append("\n")
                    }
                    text = sb.toString()
                }
            } catch (e: Exception) { /* pakai cara umum */ }
        }
        text = unescapeHtml(
            text.replace(Regex("(?i)WEBVTT.*"), "")
                .replace(Regex("\\d{2}:\\d{2}:\\d{2}[.,]\\d+\\s*-->.*"), "")
                .replace(Regex("<[^>]+>"), "")
        )
        return cleanLyricsText(text)
    }

    private val streamCache = mutableMapOf<String, Pair<String, Long>>()
    @Volatile private var lastGoodBase: String? = null
    private val racePool = Executors.newFixedThreadPool(8) { r ->
        Thread(r, "disckmusic-stream").apply { isDaemon = true }
    }

    /** Menyiapkan alamat audio lagu berikutnya di latar belakang. */
    fun prefetch(videoIds: List<String>, proxyBase: String) {
        for (id in videoIds) {
            val cached = streamCache[id]
            if (cached != null && System.currentTimeMillis() - cached.second < 20 * 60 * 1000) continue
            racePool.submit { resolveAudioUrlBlocking(id, proxyBase) }
        }
    }

    private fun fetchAudioUrl(url: String): String? {
        val body = getBlocking(url, fast = true) ?: return null
        return try {
            val streams = JSONObject(body).optJSONArray("audioStreams") ?: return null
            var bestUrl: String? = null
            var bestScore = Long.MIN_VALUE
            for (i in 0 until streams.length()) {
                val s = streams.optJSONObject(i) ?: continue
                val streamUrl = s.optString("url")
                if (!streamUrl.startsWith("http")) continue
                val mime = s.optString("mimeType")
                val bitrate = s.optLong("bitrate", 0)
                // Utamakan mp4/m4a sekitar 128 kbps: cepat mulai, tetap jernih.
                var score = -kotlin.math.abs(bitrate - 128_000)
                if (mime.contains("mp4") || mime.contains("m4a")) score += 500_000
                if (score > bestScore) {
                    bestScore = score
                    bestUrl = streamUrl
                }
            }
            bestUrl
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Mengambil alamat audio asli dengan cara balapan: beberapa server
     * ditanya bersamaan, yang menjawab duluan dipakai. Ini yang membuat
     * tombol putar tidak lagi menunggu 5-6 detik.
     */
    fun resolveAudioUrlBlocking(videoId: String, proxyBase: String): String? {
        val cached = streamCache[videoId]
        if (cached != null && System.currentTimeMillis() - cached.second < 20 * 60 * 1000) {
            return cached.first
        }
        val ordered = (listOfNotNull(lastGoodBase) + piped).distinct().take(5)
        val completion = ExecutorCompletionService<Pair<String?, String?>>(racePool)
        var tasks = 0
        for (base in ordered) {
            completion.submit(Callable<Pair<String?, String?>> {
                fetchAudioUrl("$base/streams/$videoId")?.let { it to base }
                    ?: (null as String? to null)
            })
            tasks++
        }
        if (proxyBase.isNotBlank()) {
            for (base in ordered.take(3)) {
                val target = "$base/streams/$videoId"
                completion.submit(Callable<Pair<String?, String?>> {
                    fetchAudioUrl(proxyBase.trimEnd('/') + "?url=" + enc(target))
                        ?.let { it to null } ?: (null as String? to null)
                })
                tasks++
            }
        }
        val deadline = System.currentTimeMillis() + 9_000
        var done = 0
        while (done < tasks) {
            val remaining = deadline - System.currentTimeMillis()
            if (remaining <= 0) break
            val future = try {
                completion.poll(remaining, TimeUnit.MILLISECONDS)
            } catch (e: Exception) {
                null
            } ?: break
            done++
            val result = try { future.get() } catch (e: Exception) { null }
            val url = result?.first
            if (url != null) {
                result.second?.let { lastGoodBase = it }
                streamCache[videoId] = url to System.currentTimeMillis()
                return url
            }
        }
        return null
    }
}
