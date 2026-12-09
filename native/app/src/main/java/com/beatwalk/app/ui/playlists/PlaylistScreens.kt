package com.beatwalk.app.ui.playlists

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.beatwalk.app.data.local.BpmSource
import com.beatwalk.app.data.local.TrackEntity
import com.beatwalk.app.data.repository.MusicRepository
import com.beatwalk.app.ui.common.BackTopBar
import com.beatwalk.app.ui.common.BpmEditDialog
import com.beatwalk.app.ui.theme.PaceYellow
import com.beatwalk.app.ui.theme.SpotifyGreen
import kotlinx.coroutines.flow.SharedFlow
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import coil3.compose.AsyncImage
import androidx.compose.material3.TextButton
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem

@Composable
private fun MessagesToSnackbar(messages: SharedFlow<String>, host: SnackbarHostState) {
    LaunchedEffect(messages) { messages.collect { host.showSnackbar(it) } }
}

/** プレイリスト一覧（F-06） */
@Composable
fun PlaylistsScreen(
    onBack: () -> Unit,
    onOpenPlaylist: (String) -> Unit,
    onOpenSearch: () -> Unit,
    vm: PlaylistsViewModel = hiltViewModel(),
) {
    val playlists by vm.playlists.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    MessagesToSnackbar(vm.messages, snackbar)

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(vm::importJson)
    }
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        uri?.let(vm::exportJson)
    }

    Scaffold(
        topBar = {
            BackTopBar("プレイリスト", onBack) {
                var menuOpen by remember { mutableStateOf(false) }
                IconButton(onClick = onOpenSearch) { Icon(Icons.Filled.Search, "曲を検索して追加") }
                IconButton(onClick = { vm.sync() }, enabled = !busy) { Icon(Icons.Filled.Refresh, "Spotify と同期") }
                Box {
                    IconButton(onClick = { menuOpen = true }) { Icon(Icons.Filled.MoreVert, "その他") }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(
                            text = { Text("BPM データをインポート（JSON）") },
                            leadingIcon = { Icon(Icons.Filled.FileUpload, null) },
                            onClick = {
                                menuOpen = false
                                importLauncher.launch(arrayOf("application/json", "text/plain"))
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("BPM データをエクスポート（JSON）") },
                            leadingIcon = { Icon(Icons.Filled.FileDownload, null) },
                            onClick = {
                                menuOpen = false
                                exportLauncher.launch("beatwalk_bpm_database.json")
                            },
                        )
                    }
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text("あなたのプレイリスト", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    if (vm.audioFeaturesAvailable == false) {
                        Text(
                            "このアプリでは Spotify Audio Features API が利用できないため、曲の BPM は手動登録または JSON インポートで管理します。",
                            style = MaterialTheme.typography.bodySmall,
                            color = PaceYellow,
                        )
                    }
                    Text(
                        "★ = 優先して選曲　✓ = 選曲の対象（タップで切替）",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            items(playlists, key = { it.playlist.id }) { card ->
                PlaylistCard(
                    card = card,
                    onClick = { onOpenPlaylist(card.playlist.id) },
                    onTogglePreferred = { vm.setPreferred(card.playlist.id, !card.playlist.preferred) },
                    onToggleEnabled = { vm.setEnabled(card.playlist.id, !card.playlist.enabled) },
                )
            }
        }
    }
}

/** プレイリストカード: 2×2 モザイクのカバー + 名前 + 曲数（Web 版 My Playlists と同じ見た目） */
@Composable
private fun PlaylistCard(
    card: PlaylistCardModel,
    onClick: () -> Unit,
    onTogglePreferred: () -> Unit,
    onToggleEnabled: () -> Unit,
) {
    val p = card.playlist
    Card(
        onClick = onClick,
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        modifier = Modifier.alpha(if (p.enabled) 1f else 0.5f),
    ) {
        Column(Modifier.padding(12.dp)) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
            ) {
                PlaylistCover(coverUrl = p.imageUrl, trackImages = card.trackImages)
                // 優先（★）
                CoverBadge(onClick = onTogglePreferred, modifier = Modifier.align(Alignment.TopStart)) {
                    Icon(
                        if (p.preferred) Icons.Filled.Star else Icons.Filled.StarBorder,
                        contentDescription = "優先して選曲",
                        tint = if (p.preferred) PaceYellow else Color.White,
                        modifier = Modifier.size(20.dp),
                    )
                }
                // 選曲の対象（✓）
                CoverBadge(onClick = onToggleEnabled, modifier = Modifier.align(Alignment.TopEnd)) {
                    Icon(
                        if (p.enabled) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked,
                        contentDescription = "選曲の対象",
                        tint = if (p.enabled) SpotifyGreen else Color.White,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            Text(
                p.name,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                "${card.displayTrackCount} tracks",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                when {
                    !p.canReadItems -> "曲を取得できません"
                    card.summary.trackCount == 0 -> "曲は未取得"
                    else -> "BPM 登録 ${card.summary.bpmCount}/${card.summary.trackCount}"
                },
                style = MaterialTheme.typography.labelSmall,
                color = if (card.summary.trackCount > 0 && card.summary.bpmCount == card.summary.trackCount) {
                    SpotifyGreen
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                maxLines = 1,
            )
        }
    }
}

/**
 * カバー画像。Spotify のプレイリスト画像（ユーザー作成なら 2×2 モザイク）を優先し、
 * ない場合は曲のアルバムアートで 2×2 モザイクを作る。
 */
@Composable
private fun PlaylistCover(coverUrl: String?, trackImages: List<String>) {
    when {
        coverUrl != null -> CoverImage(coverUrl, Modifier.fillMaxSize())
        trackImages.size >= 4 -> Column(Modifier.fillMaxSize()) {
            for (row in 0..1) {
                Row(Modifier.weight(1f)) {
                    for (col in 0..1) CoverImage(trackImages[row * 2 + col], Modifier.weight(1f).fillMaxHeight())
                }
            }
        }
        trackImages.isNotEmpty() -> CoverImage(trackImages.first(), Modifier.fillMaxSize())
        else -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Icon(
                Icons.Filled.LibraryMusic,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(48.dp),
            )
        }
    }
}

@Composable
private fun CoverImage(url: String, modifier: Modifier) {
    AsyncImage(model = url, contentDescription = null, contentScale = ContentScale.Crop, modifier = modifier)
}

@Composable
private fun CoverBadge(onClick: () -> Unit, modifier: Modifier, content: @Composable () -> Unit) {
    Box(
        modifier
            .padding(6.dp)
            .size(32.dp)
            .clip(CircleShape)
            .background(Color.Black.copy(alpha = 0.45f))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { content() }
}

/** プレイリスト詳細: 楽曲一覧と BPM 編集 */
@Composable
fun PlaylistDetailScreen(onBack: () -> Unit, vm: PlaylistDetailViewModel = hiltViewModel()) {
    val playlist by vm.playlist.collectAsStateWithLifecycle()
    val tracks by vm.tracks.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    MessagesToSnackbar(vm.messages, snackbar)
    var editing by remember { mutableStateOf<TrackEntity?>(null) }
    val progress by vm.detectProgress.collectAsStateWithLifecycle()
    val failures by vm.detectFailures.collectAsStateWithLifecycle()
    val missingBpm = tracks.count { it.bpm == null }

    val canFetch = !vm.isLocalOnly && (playlist?.canReadItems ?: false)

    Scaffold(
        topBar = {
            BackTopBar(playlist?.name ?: "プレイリスト", onBack) {
                if (missingBpm > 0 && progress == null) {
                    TextButton(onClick = vm::autoDetectBpm) {
                        Icon(Icons.Filled.Speed, null, tint = SpotifyGreen)
                        Spacer(Modifier.size(4.dp))
                        Text("BPM計測", color = SpotifyGreen)
                    }
                }
                if (canFetch) {
                    IconButton(onClick = { vm.fetchTracks() }, enabled = !busy) {
                        Icon(Icons.Filled.CloudDownload, "Spotify から曲を取得")
                    }
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            progress?.let { p ->
                DetectProgressCard(p, onCancel = vm::cancelAutoDetect)
            } ?: run {
                if (missingBpm > 0) {
                    Card(
                        onClick = vm::autoDetectBpm,
                        colors = CardDefaults.cardColors(containerColor = SpotifyGreen.copy(alpha = 0.15f)),
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    ) {
                        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.Speed, null, tint = SpotifyGreen, modifier = Modifier.size(32.dp))
                            Spacer(Modifier.size(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text("BPM 未登録の $missingBpm 曲を自動計測", style = MaterialTheme.typography.titleSmall)
                                Text(
                                    "Deezer の登録値、なければ 30 秒の試聴音声を解析して求めます。一度計測した曲は保存されます",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
            if (tracks.isEmpty() && !busy) {
                Column(
                    Modifier.fillMaxWidth().padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text("曲がありません", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (canFetch) Button(onClick = { vm.fetchTracks() }) { Text("Spotify から曲を取得") }
                    if (playlist?.canReadItems == false) {
                        Text(
                            "Spotify の仕様変更（2026年2月）により、自分が所有・共同編集しているプレイリストの曲のみ取得できます。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            LazyColumn(Modifier.fillMaxSize()) {
                items(tracks, key = { it.id }) { track ->
                    TrackRow(
                        track = track,
                        onClick = { editing = track },
                        note = failures[track.id]?.let { "自動計測できませんでした: $it" },
                        trailing = if (vm.playlistId == MusicRepository.MANUAL_PLAYLIST_ID) {
                            { IconButton(onClick = { vm.remove(track.id) }) { Icon(Icons.Filled.Delete, "削除") } }
                        } else null,
                    )
                    HorizontalDivider()
                }
            }
        }
    }

    val nowPlaying by vm.nowPlaying.collectAsStateWithLifecycle()
    editing?.let { t ->
        BpmEditDialog(
            title = "BPM を登録",
            subtitle = "${t.name} — ${t.artist}",
            initialBpm = t.bpm,
            playing = nowPlaying?.let { it.uri == t.uri && !it.isPaused } == true,
            onPlayToggle = { vm.togglePreview(t.uri) },
            onClosed = vm::stopPreview,
            imageUrl = t.imageUrl,
            onDismiss = { editing = null },
            onSave = { bpm -> vm.setBpm(t.id, bpm); editing = null },
        )
    }
}

@Composable
private fun DetectProgressCard(p: BpmDetectProgress, onCancel: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "BPM を計測中… ${p.done + 1} / ${p.total}",
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onCancel) { Text("中止") }
            }
            LinearProgressIndicator(progress = { p.done / p.total.toFloat() }, modifier = Modifier.fillMaxWidth())
            Text(
                (p.currentTrack ?: "") + "　成功 ${p.found} / 失敗 ${p.failed}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** 曲検索（GET /v1/search、Dev Mode では最大 10 件） */
@Composable
fun TrackSearchScreen(onBack: () -> Unit, vm: TrackSearchViewModel = hiltViewModel()) {
    val results by vm.results.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    MessagesToSnackbar(vm.messages, snackbar)
    var query by rememberSaveable { mutableStateOf("") }
    var adding by remember { mutableStateOf<TrackEntity?>(null) }

    Scaffold(
        topBar = { BackTopBar("曲を検索して追加", onBack) },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                label = { Text("曲名・アーティスト") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { vm.search(query) }),
                trailingIcon = { IconButton(onClick = { vm.search(query) }) { Icon(Icons.Filled.Search, "検索") } },
                modifier = Modifier.fillMaxWidth().padding(16.dp),
            )
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            LazyColumn(Modifier.fillMaxSize()) {
                items(results, key = { it.id }) { track ->
                    TrackRow(
                        track = track,
                        onClick = { adding = track },
                        trailing = { Icon(Icons.Filled.Add, "追加") },
                    )
                    HorizontalDivider()
                }
            }
        }
    }

    val nowPlaying by vm.nowPlaying.collectAsStateWithLifecycle()
    adding?.let { t ->
        BpmEditDialog(
            title = "BPM を指定して追加",
            subtitle = "${t.name} — ${t.artist}",
            initialBpm = t.bpm,
            allowClear = false,
            playing = nowPlaying?.let { it.uri == t.uri && !it.isPaused } == true,
            onPlayToggle = { vm.togglePreview(t.uri) },
            onClosed = vm::stopPreview,
            imageUrl = t.imageUrl,
            onDismiss = { adding = null },
            onSave = { bpm -> if (bpm != null) vm.add(t, bpm); adding = null },
        )
    }
}

@Composable
private fun TrackRow(
    track: TrackEntity,
    onClick: () -> Unit,
    trailing: (@Composable () -> Unit)?,
    note: String? = null,
) {
    ListItem(
        modifier = Modifier.clickable(onClick = onClick),
        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.background),
        headlineContent = { Text(track.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        supportingContent = {
            Column {
                Text(track.artist, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (note != null) Text(note, style = MaterialTheme.typography.labelSmall, color = PaceYellow)
            }
        },
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AssistChip(
                    onClick = onClick,
                    label = {
                        Text(
                            track.bpm?.let { bpm ->
                                "%.0f BPM".format(bpm) + when (track.bpmSource) {
                                    BpmSource.ANALYZED -> "（解析）"
                                    BpmSource.DEEZER -> "（Deezer）"
                                    else -> ""
                                }
                            } ?: "BPM 未登録",
                            color = when (track.bpmSource) {
                                null -> MaterialTheme.colorScheme.onSurfaceVariant
                                BpmSource.AUDIO_FEATURES -> MaterialTheme.colorScheme.secondary
                                else -> SpotifyGreen
                            },
                        )
                    },
                )
                trailing?.invoke()
            }
        },
    )
}
