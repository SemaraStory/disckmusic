package com.disckmusic.app

import android.Manifest
import android.content.ComponentName
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import coil.compose.AsyncImage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.Executor

private val Accent = Color(0xFFFF2E63)
private val Bg = Color(0xFF0A0A0A)
private val Panel = Color(0xFF161616)
private val Muted = Color(0xFFB3B3B3)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Accent,
                    background = Bg,
                    surface = Panel,
                    onBackground = Color.White,
                    onSurface = Color.White
                )
            ) {
                Surface(modifier = Modifier.fillMaxSize(), color = Bg) {
                    DisckmusicApp()
                }
            }
        }
    }
}

private enum class Tab { HOME, SEARCH, LIBRARY, SETTINGS }

@Composable
private fun DisckmusicApp() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var lang by remember { mutableStateOf(Store.language(context)) }
    fun t(id: String, en: String): String = if (lang == "en") en else id

    var tab by remember { mutableStateOf(Tab.HOME) }
    var homeSongs by remember { mutableStateOf<List<Song>>(emptyList()) }
    var searchSongs by remember { mutableStateOf<List<Song>>(emptyList()) }
    var artist by remember { mutableStateOf<ArtistProfile?>(null) }
    var query by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var liked by remember { mutableStateOf(Store.liked(context)) }
    var history by remember { mutableStateOf(Store.history(context)) }
    var libraryTab by remember { mutableStateOf(0) }

    var controller by remember { mutableStateOf<MediaController?>(null) }
    var queue by remember { mutableStateOf<List<Song>>(emptyList()) }
    var currentId by remember { mutableStateOf<String?>(null) }
    var isPlaying by remember { mutableStateOf(false) }
    var position by remember { mutableLongStateOf(0L) }
    var duration by remember { mutableLongStateOf(0L) }
    var shuffleOn by remember { mutableStateOf(false) }
    var repeatOn by remember { mutableStateOf(false) }
    var showPlayer by remember { mutableStateOf(false) }

    DisposableEffect(Unit) {
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val future = MediaController.Builder(context, token).buildAsync()
        future.addListener(
            Runnable {
                try {
                    controller = future.get()
                } catch (e: Exception) {
                    error = t("Pemutar gagal disiapkan", "Player failed to start")
                }
            },
            Executor { runnable -> runnable.run() }
        )
        onDispose {
            controller?.release()
            controller = null
        }
    }

    LaunchedEffect(controller) {
        while (true) {
            controller?.let { c ->
                isPlaying = c.isPlaying
                position = c.currentPosition.coerceAtLeast(0)
                duration = if (c.duration > 0) c.duration else 0
                currentId = c.currentMediaItem?.mediaId
                shuffleOn = c.shuffleModeEnabled
                repeatOn = c.repeatMode != Player.REPEAT_MODE_OFF
            }
            delay(200)
        }
    }

    DisposableEffect(controller) {
        val c = controller
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                currentId = mediaItem?.mediaId
            }
        }
        c?.addListener(listener)
        onDispose { c?.removeListener(listener) }
    }

    fun playQueue(list: List<Song>, index: Int) {
        val c = controller ?: return
        if (list.isEmpty() || index !in list.indices) return
        queue = list
        val items = list.map { song ->
            MediaItem.Builder()
                .setMediaId(song.id)
                .setUri("disckmusic://${song.id}")
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle(song.title)
                        .setArtist(song.artist)
                        .setArtworkUri(
                            if (song.thumbnail.startsWith("http")) Uri.parse(song.thumbnail) else null
                        )
                        .build()
                )
                .build()
        }
        c.setMediaItems(items, index, 0L)
        c.prepare()
        c.play()
        currentId = list[index].id
        Store.addHistory(context, list[index])
        history = Store.history(context)
        MusicApi.prefetch(list.drop(index + 1).take(2).map { it.id }, Store.proxy(context))
    }

    fun toggleLike(song: Song) {
        Store.toggleLike(context, song)
        liked = Store.liked(context)
    }

    fun doSearch(q: String) {
        val clean = q.trim()
        if (clean.isEmpty()) return
        tab = Tab.SEARCH
        loading = true
        error = null
        artist = null
        scope.launch {
            try {
                val songs = MusicApi.search(clean)
                if (MusicApi.titleSearchEvidence(clean, songs)) {
                    // Judul lagu: semua versi ori dan cover, tanpa profil.
                    artist = null
                    searchSongs = songs
                } else {
                    val profile = MusicApi.artistProfile(clean)
                    if (profile != null) {
                        artist = profile
                        searchSongs = (profile.songs +
                            songs.filter { MusicApi.isArtistSong(it, profile.name) })
                            .distinctBy { it.id }
                    } else {
                        searchSongs = songs
                    }
                }
            } catch (e: Exception) {
                error = t(
                    "Server lagu sedang sibuk. Coba lagi sebentar.",
                    "Music servers are busy. Try again in a moment."
                )
                searchSongs = emptyList()
            } finally {
                loading = false
            }
        }
    }

    LaunchedEffect(Unit) {
        loading = true
        try {
            homeSongs = MusicApi.home()
        } catch (e: Exception) {
            error = t("Server lagu sedang sibuk.", "Music servers are busy.")
        } finally {
            loading = false
        }
    }

    val likedIds = liked.map { it.id }.toSet()
    val currentSong = queue.firstOrNull { it.id == currentId }
        ?: (homeSongs + searchSongs + liked + history).firstOrNull { it.id == currentId }

    Box(modifier = Modifier.fillMaxSize().background(Bg)) {
        Scaffold(
            containerColor = Bg,
            bottomBar = {
                Column {
                    if (currentSong != null) {
                        MiniPlayer(
                            song = currentSong,
                            isPlaying = isPlaying,
                            onClick = { showPlayer = true },
                            onTogglePlay = {
                                isPlaying = !isPlaying
                                controller?.let { if (it.isPlaying) it.pause() else it.play() }
                            },
                            onNext = { controller?.seekToNextMediaItem() }
                        )
                    }
                    NavigationBar(containerColor = Color(0xFF101010)) {
                        NavigationBarItem(
                            selected = tab == Tab.HOME,
                            onClick = { tab = Tab.HOME },
                            icon = { Icon(Icons.Filled.Home, contentDescription = null) },
                            label = { Text(t("Beranda", "Home")) }
                        )
                        NavigationBarItem(
                            selected = tab == Tab.SEARCH,
                            onClick = { tab = Tab.SEARCH },
                            icon = { Icon(Icons.Filled.Search, contentDescription = null) },
                            label = { Text(t("Cari", "Search")) }
                        )
                        NavigationBarItem(
                            selected = tab == Tab.LIBRARY,
                            onClick = { tab = Tab.LIBRARY },
                            icon = { Icon(Icons.Filled.LibraryMusic, contentDescription = null) },
                            label = { Text(t("Koleksi", "Library")) }
                        )
                        NavigationBarItem(
                            selected = tab == Tab.SETTINGS,
                            onClick = { tab = Tab.SETTINGS },
                            icon = { Icon(Icons.Filled.Settings, contentDescription = null) },
                            label = { Text(t("Pengaturan", "Settings")) }
                        )
                    }
                }
            }
        ) { padding ->
            Box(modifier = Modifier.fillMaxSize().padding(padding)) {
                when (tab) {
                    Tab.HOME -> LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        item {
                            Text("Disckmusic", fontSize = 30.sp, fontWeight = FontWeight.ExtraBold)
                            Spacer(Modifier.height(12.dp))
                            CategoryChips(lang) { term ->
                                query = term
                                doSearch(term)
                            }
                            Spacer(Modifier.height(8.dp))
                            if (loading && homeSongs.isEmpty()) {
                                Box(Modifier.fillMaxWidth().padding(32.dp), Alignment.Center) {
                                    CircularProgressIndicator(color = Accent)
                                }
                            }
                            error?.let { Text(it, color = Muted) }
                        }
                        groupedItems(homeSongs, lang, likedIds, currentId, ::playQueue, ::toggleLike)
                    }

                    Tab.SEARCH -> LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        item {
                            Text(t("Cari", "Search"), fontSize = 30.sp, fontWeight = FontWeight.ExtraBold)
                            Spacer(Modifier.height(12.dp))
                            OutlinedTextField(
                                value = query,
                                onValueChange = { query = it },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true,
                                placeholder = { Text(t("Cari lagu atau nama artis", "Search songs or artist name")) },
                                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                                trailingIcon = {
                                    if (query.isNotEmpty()) {
                                        IconButton(onClick = { query = "" }) {
                                            Icon(Icons.Filled.Close, contentDescription = null)
                                        }
                                    }
                                },
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                keyboardActions = KeyboardActions(onSearch = { doSearch(query) }),
                                shape = RoundedCornerShape(99.dp)
                            )
                            Spacer(Modifier.height(10.dp))
                            CategoryChips(lang) { term ->
                                query = term
                                doSearch(term)
                            }
                            Spacer(Modifier.height(8.dp))
                            if (loading) {
                                Box(Modifier.fillMaxWidth().padding(32.dp), Alignment.Center) {
                                    CircularProgressIndicator(color = Accent)
                                }
                            }
                            error?.let { Text(it, color = Muted) }
                            artist?.let { profile ->
                                ArtistHeader(
                                    profile = profile,
                                    songCount = searchSongs.size,
                                    lang = lang,
                                    onPlayAll = { playQueue(searchSongs, 0) },
                                    onShuffle = {
                                        controller?.shuffleModeEnabled = true
                                        playQueue(searchSongs.shuffled(), 0)
                                    }
                                )
                                Spacer(Modifier.height(8.dp))
                            }
                        }
                        if (!loading) {
                            groupedItems(searchSongs, lang, likedIds, currentId, ::playQueue, ::toggleLike)
                        }
                    }

                    Tab.LIBRARY -> LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        item {
                            Text(t("Koleksi", "Library"), fontSize = 30.sp, fontWeight = FontWeight.ExtraBold)
                            Spacer(Modifier.height(12.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilterChip(
                                    selected = libraryTab == 0,
                                    onClick = { libraryTab = 0 },
                                    label = { Text(t("Suka", "Liked")) }
                                )
                                FilterChip(
                                    selected = libraryTab == 1,
                                    onClick = { libraryTab = 1 },
                                    label = { Text(t("Riwayat", "History")) }
                                )
                            }
                            Spacer(Modifier.height(8.dp))
                            val list = if (libraryTab == 0) liked else history
                            if (list.isEmpty()) {
                                Text(
                                    if (libraryTab == 0) t("Belum ada lagu disukai", "No liked songs yet")
                                    else t("Belum ada riwayat", "No history yet"),
                                    color = Muted
                                )
                            }
                        }
                        groupedItems(
                            if (libraryTab == 0) liked else history,
                            lang, likedIds, currentId, ::playQueue, ::toggleLike
                        )
                    }

                    Tab.SETTINGS -> SettingsScreen(
                        lang = lang,
                        onLanguage = { value ->
                            lang = value
                            Store.setLanguage(context, value)
                        }
                    )
                }
            }
        }

        if (showPlayer && currentSong != null) {
            FullPlayer(
                song = currentSong,
                lang = lang,
                isPlaying = isPlaying,
                position = position,
                duration = duration,
                liked = currentSong.id in likedIds,
                shuffleOn = shuffleOn,
                repeatOn = repeatOn,
                onClose = { showPlayer = false },
                onSearch = {
                    showPlayer = false
                    tab = Tab.SEARCH
                },
                onTogglePlay = {
                    isPlaying = !isPlaying
                    controller?.let { if (it.isPlaying) it.pause() else it.play() }
                },
                onNext = { controller?.seekToNextMediaItem() },
                onPrevious = { controller?.seekToPreviousMediaItem() },
                onSeek = { controller?.seekTo(it) },
                onToggleLike = { toggleLike(currentSong) },
                onShuffle = { controller?.let { it.shuffleModeEnabled = !it.shuffleModeEnabled } },
                onRepeat = {
                    controller?.let {
                        it.repeatMode = if (it.repeatMode == Player.REPEAT_MODE_OFF) {
                            Player.REPEAT_MODE_ALL
                        } else Player.REPEAT_MODE_OFF
                    }
                }
            )
        }
    }
}

@Composable
private fun CategoryChips(lang: String, onPick: (String) -> Unit) {
    val categories = listOf(
        "lagu indonesia populer", "pop indonesia", "dangdut koplo",
        "lagu galau", "rock indonesia", "jazz", "lofi"
    )
    Row(
        modifier = Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        categories.forEach { term ->
            FilterChip(selected = false, onClick = { onPick(term) }, label = { Text(term) })
        }
    }
}

private fun LazyListScope.groupedItems(
    songs: List<Song>,
    lang: String,
    likedIds: Set<String>,
    currentId: String?,
    onPlay: (List<Song>, Int) -> Unit,
    onLike: (Song) -> Unit
) {
    val groups = grouped(songs)
    val flat = groups.flatMap { it.second }
    groups.forEach { (group, list) ->
        item(key = "header-${group.name}") {
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    if (lang == "en") group.enLabel else group.idLabel,
                    fontSize = 19.sp, fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.width(8.dp))
                Text("${list.size}", color = Muted, fontSize = 13.sp)
            }
        }
        items(list, key = { it.id }) { song ->
            SongRow(
                song = song,
                liked = song.id in likedIds,
                isCurrent = song.id == currentId,
                onClick = { onPlay(flat, flat.indexOf(song)) },
                onLike = { onLike(song) }
            )
        }
    }
}

@Composable
private fun SongRow(
    song: Song,
    liked: Boolean,
    isCurrent: Boolean,
    onClick: () -> Unit,
    onLike: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(if (isCurrent) Color(0xFF241016) else Color.Transparent)
            .clickable { onClick() }
            .padding(horizontal = 6.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AsyncImage(
            model = song.thumbnail,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(54.dp).clip(RoundedCornerShape(8.dp)).background(Panel)
        )
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                song.title, maxLines = 1, overflow = TextOverflow.Ellipsis,
                fontWeight = FontWeight.SemiBold,
                color = if (isCurrent) Accent else Color.White
            )
            Text(
                song.artist, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = Muted, fontSize = 13.sp
            )
        }
        if (song.durationSec > 0) {
            Text(formatDuration(song.durationSec * 1000L), color = Muted, fontSize = 12.sp)
        }
        IconButton(onClick = onLike) {
            Icon(
                if (liked) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                contentDescription = null,
                tint = if (liked) Accent else Muted
            )
        }
    }
}

@Composable
private fun ArtistHeader(
    profile: ArtistProfile,
    songCount: Int,
    lang: String,
    onPlayAll: () -> Unit,
    onShuffle: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = Panel)
    ) {
        Column {
            AsyncImage(
                model = profile.banner.ifEmpty { profile.avatar },
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxWidth().height(140.dp).background(Color(0xFF222222))
            )
            Column(modifier = Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AsyncImage(
                        model = profile.avatar,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.size(64.dp).clip(CircleShape).background(Color(0xFF222222))
                    )
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(
                            if (lang == "en") "ARTIST" else "ARTIS",
                            color = Muted, fontSize = 11.sp, fontWeight = FontWeight.Bold
                        )
                        Text(profile.name, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold)
                        Text(
                            buildString {
                                if (profile.subscribers > 0) {
                                    append("${formatCount(profile.subscribers)} subscriber · ")
                                }
                                append("$songCount ${if (lang == "en") "songs" else "lagu"}")
                            },
                            color = Muted, fontSize = 13.sp
                        )
                    }
                }
                if (profile.description.isNotBlank()) {
                    Spacer(Modifier.height(10.dp))
                    Text(profile.description, color = Color(0xFFDDDDDD))
                }
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(onClick = onPlayAll) {
                        Icon(Icons.Filled.PlayArrow, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text(if (lang == "en") "Play all" else "Putar semua")
                    }
                    OutlinedButton(onClick = onShuffle) {
                        Icon(Icons.Filled.Shuffle, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text(if (lang == "en") "Shuffle" else "Acak")
                    }
                }
            }
        }
    }
}

@Composable
private fun MiniPlayer(
    song: Song,
    isPlaying: Boolean,
    onClick: () -> Unit,
    onTogglePlay: () -> Unit,
    onNext: () -> Unit
) {
    Surface(color = Color(0xFF1B1B1B), modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().clickable { onClick() }
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AsyncImage(
                model = song.thumbnail,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(48.dp).clip(RoundedCornerShape(8.dp)).background(Panel)
            )
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(song.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                Text(song.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, color = Muted, fontSize = 13.sp)
            }
            IconButton(onClick = onTogglePlay) {
                Icon(
                    if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                    contentDescription = null,
                    modifier = Modifier.size(32.dp)
                )
            }
            IconButton(onClick = onNext) {
                Icon(Icons.Filled.SkipNext, contentDescription = null, modifier = Modifier.size(30.dp))
            }
        }
    }
}

@Composable
private fun FullPlayer(
    song: Song,
    lang: String,
    isPlaying: Boolean,
    position: Long,
    duration: Long,
    liked: Boolean,
    shuffleOn: Boolean,
    repeatOn: Boolean,
    onClose: () -> Unit,
    onSearch: () -> Unit,
    onTogglePlay: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onSeek: (Long) -> Unit,
    onToggleLike: () -> Unit,
    onShuffle: () -> Unit,
    onRepeat: () -> Unit
) {
    var showLyrics by remember(song.id) { mutableStateOf(false) }
    var lyrics by remember(song.id) { mutableStateOf<SyncedLyrics?>(null) }
    var lyricsLoading by remember(song.id) { mutableStateOf(false) }
    var sliderPos by remember(song.id) { mutableStateOf<Float?>(null) }

    LaunchedEffect(song.id) {
        if (lyrics == null) {
            lyricsLoading = true
            lyrics = MusicApi.lyrics(song) ?: SyncedLyrics(
                listOf(
                    LyricLine(
                        -1L,
                        if (lang == "en") "No lyrics found" else "Lirik tidak ditemukan"
                    )
                ),
                false
            )
            lyricsLoading = false
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().background(Bg).padding(horizontal = 20.dp, vertical = 12.dp)
    ) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onClose) {
                Icon(Icons.Filled.ArrowBack, contentDescription = null)
            }
            Text(
                if (lang == "en") "Back" else "Kembali",
                modifier = Modifier.clickable { onClose() }
            )
            Spacer(Modifier.weight(1f))
            IconButton(onClick = onSearch) {
                Icon(Icons.Filled.Search, contentDescription = null)
            }
            Text(
                if (lang == "en") "Search" else "Cari",
                modifier = Modifier.clickable { onSearch() }
            )
        }

        if (showLyrics) {
            Box(
                modifier = Modifier.fillMaxWidth().weight(1f)
                    .clip(RoundedCornerShape(16.dp)).background(Panel).padding(16.dp)
            ) {
                if (lyricsLoading) {
                    CircularProgressIndicator(color = Accent, modifier = Modifier.align(Alignment.Center))
                } else {
                    val currentLyrics = lyrics
                    if (currentLyrics != null) {
                        LyricsView(
                            lyrics = currentLyrics,
                            position = position,
                            duration = duration,
                            songDurationSec = song.durationSec,
                            onSeek = onSeek
                        )
                    }
                }
            }
        } else {
            AsyncImage(
                model = song.thumbnail,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f)
                    .clip(RoundedCornerShape(18.dp)).background(Panel)
            )
            Spacer(Modifier.weight(1f))
        }

        Spacer(Modifier.height(16.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    song.title, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    fontSize = 21.sp, fontWeight = FontWeight.Bold
                )
                Text(song.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, color = Muted)
            }
            IconButton(onClick = onToggleLike) {
                Icon(
                    if (liked) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                    contentDescription = null,
                    tint = if (liked) Accent else Color.White
                )
            }
        }

        val maxPos = if (duration > 0) duration.toFloat() else 1f
        Slider(
            value = (sliderPos ?: position.toFloat()).coerceIn(0f, maxPos),
            onValueChange = { sliderPos = it },
            onValueChangeFinished = {
                sliderPos?.let { onSeek(it.toLong()) }
                sliderPos = null
            },
            valueRange = 0f..maxPos
        )
        Row(modifier = Modifier.fillMaxWidth()) {
            Text(formatDuration(position), color = Muted, fontSize = 12.sp)
            Spacer(Modifier.weight(1f))
            Text(formatDuration(duration), color = Muted, fontSize = 12.sp)
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onShuffle) {
                Icon(
                    Icons.Filled.Shuffle, contentDescription = null,
                    tint = if (shuffleOn) Accent else Color.White
                )
            }
            IconButton(onClick = onPrevious) {
                Icon(Icons.Filled.SkipPrevious, contentDescription = null, modifier = Modifier.size(40.dp))
            }
            Surface(shape = CircleShape, color = Color.White, modifier = Modifier.size(72.dp)) {
                IconButton(onClick = onTogglePlay, modifier = Modifier.fillMaxSize()) {
                    Icon(
                        if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        contentDescription = null,
                        tint = Color.Black,
                        modifier = Modifier.size(42.dp)
                    )
                }
            }
            IconButton(onClick = onNext) {
                Icon(Icons.Filled.SkipNext, contentDescription = null, modifier = Modifier.size(40.dp))
            }
            IconButton(onClick = onRepeat) {
                Icon(
                    Icons.Filled.Repeat, contentDescription = null,
                    tint = if (repeatOn) Accent else Color.White
                )
            }
        }

        OutlinedButton(
            onClick = { showLyrics = !showLyrics },
            modifier = Modifier.align(Alignment.CenterHorizontally)
        ) {
            Icon(Icons.Filled.Lyrics, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text(if (lang == "en") "Lyrics" else "Lirik")
        }
        Spacer(Modifier.height(8.dp))
    }
}

/**
 * Lirik dengan highlight yang berpindah mengikuti suara penyanyi.
 * Baris yang sedang dinyanyikan dibuat terang, tebal, dan berlatar,
 * lalu daftarnya bergeser sendiri supaya baris itu selalu terlihat.
 * Baris lirik sinkron bisa ditekan untuk melompat ke bagian itu.
 */
@Composable
private fun LyricsView(
    lyrics: SyncedLyrics,
    position: Long,
    duration: Long,
    songDurationSec: Int,
    onSeek: (Long) -> Unit
) {
    val lines = lyrics.lines
    val effectiveTimes = remember(lyrics, duration, songDurationSec) {
        if (lines.any { it.timeMs >= 0 }) {
            lines.map { it.timeMs }
        } else {
            // Teks tanpa waktu: dibagi menurut panjang baris dan durasi lagu.
            val total = when {
                duration > 0 -> duration
                songDurationSec > 0 -> songDurationSec * 1000L
                else -> 0L
            }
            if (total <= 0) {
                List(lines.size) { -1L }
            } else {
                val weights = lines.map {
                    if (it.text.isBlank()) 8 else maxOf(14, it.text.length)
                }
                val totalWeight = weights.sum().coerceAtLeast(1)
                val start = minOf(12_000L, total / 12)
                val span = (total * 97 / 100 - start).coerceAtLeast(0L)
                var before = 0
                lines.mapIndexed { index, line ->
                    val time = if (line.text.isBlank()) -1L
                        else start + span * before / totalWeight
                    before += weights[index]
                    time
                }
            }
        }
    }

    // Sedikit dimajukan supaya highlight terasa pas saat suara masuk.
    val activeIndex = effectiveTimes.indexOfLast { it in 0..(position + 250) }
    val listState = rememberLazyListState()

    LaunchedEffect(activeIndex) {
        if (activeIndex >= 0 && !listState.isScrollInProgress) {
            listState.animateScrollToItem(maxOf(0, activeIndex - 2))
        }
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        itemsIndexed(lines) { index, line ->
            val active = index == activeIndex
            val background by animateColorAsState(
                targetValue = if (active) Color(0x33FF2E63) else Color.Transparent,
                label = "lyricBackground"
            )
            val foreground by animateColorAsState(
                targetValue = if (active) Color.White else Muted,
                label = "lyricForeground"
            )
            if (line.text.isBlank()) {
                Spacer(Modifier.height(14.dp))
            } else {
                Text(
                    line.text,
                    color = foreground,
                    fontSize = if (active) 20.sp else 17.sp,
                    lineHeight = if (active) 28.sp else 26.sp,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                    modifier = Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(background)
                        .clickable(enabled = lyrics.synced && line.timeMs >= 0) {
                            onSeek(line.timeMs)
                        }
                        .padding(horizontal = 12.dp, vertical = 7.dp)
                )
            }
        }
    }
}

@Composable
private fun SettingsScreen(lang: String, onLanguage: (String) -> Unit) {
    val context = LocalContext.current
    var proxy by remember { mutableStateOf(Store.proxy(context)) }
    var saved by remember { mutableStateOf(false) }
    fun t(id: String, en: String): String = if (lang == "en") en else id

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(t("Pengaturan", "Settings"), fontSize = 30.sp, fontWeight = FontWeight.ExtraBold)

        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = Panel),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(t("Bahasa", "Language"), fontWeight = FontWeight.Bold, fontSize = 17.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = lang == "id",
                        onClick = { onLanguage("id") },
                        label = { Text("Indonesia") }
                    )
                    FilterChip(
                        selected = lang == "en",
                        onClick = { onLanguage("en") },
                        label = { Text("English") }
                    )
                }
            }
        }

        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = Panel),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(t("Proxy pribadi", "Personal proxy"), fontWeight = FontWeight.Bold, fontSize = 17.sp)
                Text(
                    t(
                        "Opsional. Alamat proxy Cloudflare Anda sendiri. Kosongkan kalau belum punya, aplikasi tetap jalan memakai jalur cadangan.",
                        "Optional. Your own Cloudflare proxy address. Leave empty if you do not have one."
                    ),
                    color = Muted, fontSize = 13.sp
                )
                OutlinedTextField(
                    value = proxy,
                    onValueChange = {
                        proxy = it
                        saved = false
                    },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    placeholder = { Text("https://disckmusic-proxy.nama.workers.dev/api/proxy") }
                )
                Button(onClick = {
                    Store.setProxy(context, proxy)
                    saved = true
                }) {
                    Text(t("Simpan", "Save"))
                }
                if (saved) Text(t("Proxy disimpan", "Proxy saved"), color = Accent)
            }
        }

        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = Panel),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(t("Log pembaruan", "Update log"), fontWeight = FontWeight.Bold, fontSize = 17.sp)
                Text(t("Versi 0.3 Android", "Version 0.3 Android"), color = Accent, fontWeight = FontWeight.Bold)
                Text(
                    t(
                        "Highlight lirik sekarang berpindah mengikuti suara penyanyi seperti versi web: baris yang sedang dinyanyikan menyala, daftar lirik bergeser sendiri, dan baris lirik bisa ditekan untuk melompat ke bagian itu. Waktu lirik diambil dari lirik sinkron LRCLIB atau subtitle video resminya.",
                        "Lyrics now highlight line by line following the singer, like the web version: the current line lights up, the list scrolls by itself, and tapping a synced line jumps to that part. Timing comes from synced LRCLIB lyrics or the official video subtitles."
                    ),
                    color = Color(0xFFDDDDDD)
                )
                Text(
                    t(
                        "Sebelumnya v0.2: beranda dan pencarian hanya lagu resmi satu lagu, tombol putar lebih responsif, lirik dicari berlapis. v0.1: aplikasi Android asli Kotlin, putar di latar belakang saat layar mati. Tahap berikutnya: download lagu untuk offline, upload MP3, dan playlist.",
                        "Previously v0.2: official single songs only, faster play button, layered lyrics search. Next stage: offline downloads, MP3 uploads, and playlists."
                    ),
                    color = Muted
                )
            }
        }
    }
}

private fun formatDuration(ms: Long): String {
    if (ms <= 0) return "0:00"
    val totalSec = ms / 1000
    val h = totalSec / 3600
    val m = (totalSec % 3600) / 60
    val s = totalSec % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

private fun formatCount(n: Long): String = when {
    n >= 1_000_000 -> "%.1f jt".format(n / 1_000_000.0).replace(".0", "")
    n >= 1_000 -> "%.1f rb".format(n / 1_000.0).replace(".0", "")
    else -> "$n"
}
