package com.bitchord.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.bitchord.app.R
import com.bitchord.app.model.AddonConfig
import com.bitchord.app.model.LyricsProviderId
import com.bitchord.app.model.OnlineFilter
import com.bitchord.app.state.MusicUiState
import com.bitchord.app.ui.theme.BitChordRed
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val SpotifyGreen = Color(0xFF1DB954)

@Composable
fun AccountsAddonsScreen(
    state: MusicUiState,
    onBack: () -> Unit,
    onOpenYouTubeLogin: () -> Unit,
    onSignOutYouTube: () -> Unit,
    onLoadYouTubeLikes: () -> Unit,
    onOpenSpotifyLogin: () -> Unit,
    onSignOutSpotify: () -> Unit,
    onLoadSpotifyLibrary: () -> Unit,
    onImportSpotifyUrl: (String) -> Unit,
    onImportSpotifyPlaylist: (id: String, name: String) -> Unit,
    onTogglePreferAddons: (Boolean) -> Unit,
    onMoveAddonPriority: (String, Int) -> Unit,
    onToggleAddon: (String) -> Unit,
    onSetJioSaavnQuality: (Int) -> Unit,
    onAddCustomAddon: (String, String, onSuccess: () -> Unit) -> Unit,
    onClearAddonInstallError: () -> Unit,
    onEditAddon: (id: String, name: String, url: String, onSuccess: () -> Unit) -> Unit,
    onClearAddonEditError: () -> Unit,
    onRemoveAddon: (String) -> Unit,
    onTestAddon: (AddonConfig) -> Unit,
    onSearchSource: (OnlineFilter) -> Unit,
    onSetLyricsEnabled: (Boolean) -> Unit = {},
    onSetLyricsPreviewEnabled: (Boolean) -> Unit = {},
    onSetLyricsOffsetMs: (Int) -> Unit = {},
    onSetLyricsFontStyle: (bold: Boolean, italic: Boolean, underline: Boolean, shadow: Boolean) -> Unit = { _, _, _, _ -> },
    onToggleLyricsProvider: (LyricsProviderId) -> Unit = {},
    onMoveLyricsProvider: (LyricsProviderId, Int) -> Unit = { _, _ -> },
) {
    BackHandler(onBack = onBack)

    var showAddForm by remember { mutableStateOf(false) }
    var showLyricsSourcesDialog by remember { mutableStateOf(false) }
    var showSpotifyImport by remember { mutableStateOf(false) }
    var addonName by remember { mutableStateOf("") }
    var addonUrl by remember { mutableStateOf("") }
    var editingAddonId by remember { mutableStateOf<String?>(null) }
    var editName by remember { mutableStateOf("") }
    var editUrl by remember { mutableStateOf("") }
    var spotifyUrl by remember { mutableStateOf("") }
    val density = LocalDensity.current
    val imeBottomPx = WindowInsets.ime.getBottom(density)
    val isImeVisible = imeBottomPx > 0
    val bottomPadding = when {
        isImeVisible -> 28.dp
        state.playback.currentTrack != null -> 184.dp
        else -> 40.dp
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .imePadding(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = bottomPadding),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier.testTag("addons_back_button"),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_back),
                        contentDescription = stringResource(R.string.action_back),
                        tint = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.size(22.dp),
                    )
                }
                Text(
                    text = "Settings",
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onBackground,
                )
            }
        }

        // Fallback toggle
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(18.dp))
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Secondary fallback (JioSaavn / addons)",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                    Text(
                        text = "YouTube Music plays first. Only if all YouTube clients fail, automatically fall back to JioSaavn or enabled addons.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = state.preferAddonsForPlayback,
                    onCheckedChange = onTogglePreferAddons,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color.White,
                        checkedTrackColor = BitChordRed,
                    ),
                    modifier = Modifier.testTag("prefer_addons_switch"),
                )
            }
        }

        // Section Header: Addons & Sources (with integrated YouTube Music & Spotify sign-in controls)
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Addons & Sources",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                    Text(
                        text = "Order determines stream priority (#1 tried first)",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Button(
                    onClick = { showAddForm = !showAddForm },
                    colors = ButtonDefaults.buttonColors(containerColor = BitChordRed),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("addon_toggle_add_form"),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_add),
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text("Add")
                }
            }
        }

        // Add Custom Addon Form
        item {
            AnimatedVisibility(visible = showAddForm || state.addonInstallBusy || state.addonInstallError != null) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(MaterialTheme.colorScheme.surface)
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(18.dp))
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "Install HTTP JSON Addon",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                    Text(
                        text = "Supports root addon URLs (auto-loads /manifest.json), direct manifest URLs, JioSaavn-compatible APIs, or {query} templates.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = addonName,
                        onValueChange = { addonName = it },
                        label = { Text("Addon name (optional if manifest sets it)") },
                        singleLine = true,
                        enabled = !state.addonInstallBusy,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("addon_name_input"),
                    )
                    OutlinedTextField(
                        value = addonUrl,
                        onValueChange = {
                            addonUrl = it
                            if (state.addonInstallError != null) onClearAddonInstallError()
                        },
                        label = { Text("Addon base URL, /manifest.json, or {query} URL") },
                        placeholder = { Text("https://example.com/manifest.json") },
                        singleLine = true,
                        enabled = !state.addonInstallBusy,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("addon_url_input"),
                    )
                    if (!state.addonInstallError.isNullOrBlank()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color(0x26FF6B6B))
                                .border(1.dp, Color(0x66FF6B6B), RoundedCornerShape(10.dp))
                                .padding(horizontal = 12.dp, vertical = 8.dp)
                                .testTag("addon_install_error"),
                        ) {
                            Text(
                                text = state.addonInstallError,
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFFFF8A8A),
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(
                            onClick = {
                                showAddForm = false
                                onClearAddonInstallError()
                            },
                            enabled = !state.addonInstallBusy,
                        ) {
                            Text("Cancel")
                        }
                        Spacer(Modifier.width(6.dp))
                        Button(
                            onClick = {
                                onAddCustomAddon(addonName, addonUrl) {
                                    addonName = ""
                                    addonUrl = ""
                                    showAddForm = false
                                }
                            },
                            enabled = addonUrl.isNotBlank() && !state.addonInstallBusy,
                            colors = ButtonDefaults.buttonColors(containerColor = BitChordRed),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("addon_save_button"),
                        ) {
                            if (state.addonInstallBusy) {
                                CircularProgressIndicator(
                                    color = Color.White,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(18.dp),
                                )
                            } else {
                                Text("Install")
                            }
                        }
                    }
                }
            }
        }

        // Priority-ordered Addon list
        itemsIndexed(state.addons, key = { _, item -> item.id }) { index, addon ->
            val testMsg = state.addonTestStatus[addon.id]
            val accentColor = when (addon.kind) {
                "SPOTIFY" -> SpotifyGreen
                else -> BitChordRed
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(18.dp))
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(11.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "#${index + 1}",
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.ExtraBold),
                            color = if (addon.enabled) accentColor else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = addon.name,
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onBackground,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (addon.isBuiltIn) {
                                TagBadge(text = "BUILT-IN", color = accentColor)
                            } else {
                                if (addon.bitchordAuth) {
                                    TagBadge(text = "VERIFIED", color = Color(0xFF34C759))
                                } else {
                                    TagBadge(text = "UNVERIFIED", color = Color(0xFFFFB74D))
                                }
                                if (addon.version.isNotBlank()) {
                                    TagBadge(text = "v${addon.version}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                        val statusSub = when (addon.kind) {
                            "YOUTUBE_MUSIC" -> state.youtubeAccount?.let { "Signed in · ${it.displayName}" }
                                ?: addon.note.ifBlank { addon.url }
                            "SPOTIFY" -> state.spotifyAccount?.let { "Signed in · ${it.displayName}" }
                                ?: addon.note.ifBlank { addon.url }
                            else -> addon.note.ifBlank { addon.url }
                        }
                        Text(
                            text = statusSub,
                            style = MaterialTheme.typography.bodySmall,
                            color = when {
                                addon.kind == "YOUTUBE_MUSIC" && state.youtubeAccount != null -> Color(0xFF34C759)
                                addon.kind == "SPOTIFY" && state.spotifyAccount != null -> SpotifyGreen
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (addon.resources.isNotEmpty() && !addon.isBuiltIn) {
                            Row(
                                modifier = Modifier.padding(top = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                addon.resources.take(4).forEach { res ->
                                    TagBadge(text = res.uppercase(), color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                    Switch(
                        checked = addon.enabled,
                        onCheckedChange = { onToggleAddon(addon.id) },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = accentColor,
                        ),
                        modifier = Modifier.testTag("addon_switch_${addon.id}"),
                    )
                }

                // Compact inline account controls inside YouTube Music source card
                if (addon.kind == "YOUTUBE_MUSIC") {
                    val yt = state.youtubeAccount
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (yt == null) {
                            OutlinedButton(
                                onClick = onOpenYouTubeLogin,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("yt_sign_in_button"),
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_account),
                                    contentDescription = null,
                                    tint = BitChordRed,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(Modifier.width(6.dp))
                                Text("Sign in", color = MaterialTheme.colorScheme.onBackground)
                            }
                        } else {
                            Button(
                                onClick = onLoadYouTubeLikes,
                                enabled = !state.isLoadingYtLikes,
                                colors = ButtonDefaults.buttonColors(containerColor = BitChordRed),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("yt_load_likes_button"),
                            ) {
                                if (state.isLoadingYtLikes) {
                                    CircularProgressIndicator(
                                        color = Color.White,
                                        strokeWidth = 2.dp,
                                        modifier = Modifier.size(16.dp),
                                    )
                                } else {
                                    Text("Likes")
                                }
                            }
                            OutlinedButton(
                                onClick = onSignOutYouTube,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("yt_sign_out_button"),
                            ) {
                                Text("Sign out", color = MaterialTheme.colorScheme.onBackground)
                            }
                        }
                    }
                }

                // Compact inline account & public playlist import controls inside Spotify source card
                if (addon.kind == "SPOTIFY") {
                    val sp = state.spotifyAccount
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (sp == null) {
                            OutlinedButton(
                                onClick = onOpenSpotifyLogin,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("spotify_sign_in_button"),
                            ) {
                                Text("Sign in", color = SpotifyGreen)
                            }
                        } else {
                            Button(
                                onClick = onLoadSpotifyLibrary,
                                enabled = !state.isLoadingSpotify,
                                colors = ButtonDefaults.buttonColors(containerColor = SpotifyGreen),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("spotify_load_library_button"),
                            ) {
                                Text("Library", color = Color.Black)
                            }
                            OutlinedButton(
                                onClick = onSignOutSpotify,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("spotify_sign_out_button"),
                            ) {
                                Text("Sign out", color = MaterialTheme.colorScheme.onBackground)
                            }
                        }
                        OutlinedButton(
                            onClick = { showSpotifyImport = !showSpotifyImport },
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("spotify_toggle_import_button"),
                        ) {
                            Text("Import link", color = SpotifyGreen)
                        }
                    }

                    AnimatedVisibility(visible = showSpotifyImport) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedTextField(
                                value = spotifyUrl,
                                onValueChange = { spotifyUrl = it },
                                placeholder = { Text("Paste Spotify playlist link") },
                                singleLine = true,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("spotify_playlist_url_input"),
                            )
                            Button(
                                onClick = {
                                    onImportSpotifyUrl(spotifyUrl)
                                    spotifyUrl = ""
                                    showSpotifyImport = false
                                },
                                enabled = spotifyUrl.isNotBlank() && !state.isLoadingSpotify,
                                colors = ButtonDefaults.buttonColors(containerColor = SpotifyGreen),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("spotify_import_url_button"),
                            ) {
                                if (state.isLoadingSpotify) {
                                    CircularProgressIndicator(
                                        color = Color.Black,
                                        strokeWidth = 2.dp,
                                        modifier = Modifier.size(16.dp),
                                    )
                                } else {
                                    Text("Import", color = Color.Black)
                                }
                            }
                        }
                    }

                    if (state.spotifyPlaylists.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = "Your Spotify playlists (tap to import)",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            state.spotifyPlaylists.take(10).forEach { pl ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(MaterialTheme.colorScheme.surfaceVariant)
                                        .clickable { onImportSpotifyPlaylist(pl.id, pl.name) }
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        text = pl.name,
                                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                        color = MaterialTheme.colorScheme.onBackground,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Text(
                                        text = "Import",
                                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                        color = SpotifyGreen,
                                    )
                                }
                            }
                        }
                    }
                }

                // Quality selector for JioSaavn
                if (addon.kind == "JIOSAAVN") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        listOf(96, 160, 320).forEach { kbps ->
                            val selected = addon.qualityKbps == kbps
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (selected) BitChordRed else MaterialTheme.colorScheme.surfaceVariant)
                                    .clickable { onSetJioSaavnQuality(kbps) },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = "$kbps kbps",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = if (selected) Color.White else MaterialTheme.colorScheme.onBackground,
                                )
                            }
                        }
                    }
                }

                if (!testMsg.isNullOrBlank()) {
                    val statusColor = when {
                        testMsg.startsWith("Error") -> Color(0xFFFF6B6B)
                        testMsg.startsWith("Testing") -> MaterialTheme.colorScheme.onSurfaceVariant
                        else -> Color(0xFF34C759)
                    }
                    Text(
                        text = testMsg,
                        style = MaterialTheme.typography.bodySmall,
                        color = statusColor,
                        modifier = Modifier.testTag("addon_status_${addon.id}"),
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedButton(
                        onClick = { onTestAddon(addon) },
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("addon_test_${addon.id}"),
                    ) {
                        Text("Test", color = MaterialTheme.colorScheme.onBackground)
                    }
                    OutlinedButton(
                        onClick = {
                            onSearchSource(
                                when (addon.kind) {
                                    "JIOSAAVN" -> OnlineFilter.JIOSAAVN
                                    "YOUTUBE_MUSIC" -> OnlineFilter.YOUTUBE_MUSIC
                                    "SPOTIFY" -> OnlineFilter.SPOTIFY
                                    else -> OnlineFilter.ADDONS
                                },
                            )
                        },
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("addon_open_${addon.id}"),
                    ) {
                        Text("Open", color = accentColor)
                    }
                    Spacer(Modifier.weight(1f))
                    IconButton(
                        onClick = { onMoveAddonPriority(addon.id, -1) },
                        enabled = index > 0,
                        modifier = Modifier.testTag("addon_up_${addon.id}"),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_arrow_up),
                            contentDescription = "Move ${addon.name} up",
                            tint = if (index > 0) MaterialTheme.colorScheme.onBackground
                            else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f),
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    IconButton(
                        onClick = { onMoveAddonPriority(addon.id, 1) },
                        enabled = index < state.addons.lastIndex,
                        modifier = Modifier.testTag("addon_down_${addon.id}"),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_arrow_down),
                            contentDescription = "Move ${addon.name} down",
                            tint = if (index < state.addons.lastIndex) MaterialTheme.colorScheme.onBackground
                            else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f),
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    if (!addon.isBuiltIn) {
                        OutlinedButton(
                            onClick = {
                                if (editingAddonId == addon.id) {
                                    editingAddonId = null
                                    onClearAddonEditError()
                                } else {
                                    editingAddonId = addon.id
                                    editName = addon.name
                                    editUrl = addon.url
                                    onClearAddonEditError()
                                }
                            },
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("addon_edit_${addon.id}"),
                        ) {
                            Text("Edit", color = MaterialTheme.colorScheme.onBackground)
                        }
                        IconButton(
                            onClick = { onRemoveAddon(addon.id) },
                            modifier = Modifier.testTag("addon_delete_${addon.id}"),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_delete),
                                contentDescription = "Remove ${addon.name}",
                                tint = BitChordRed,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }

                AnimatedVisibility(visible = editingAddonId == addon.id) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedTextField(
                            value = editName,
                            onValueChange = { editName = it },
                            label = { Text("Addon name") },
                            singleLine = true,
                            enabled = !state.addonEditBusy,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("addon_edit_name_${addon.id}"),
                        )
                        OutlinedTextField(
                            value = editUrl,
                            onValueChange = {
                                editUrl = it
                                if (state.addonEditError != null) onClearAddonEditError()
                            },
                            label = { Text("Addon URL or /manifest.json") },
                            singleLine = true,
                            enabled = !state.addonEditBusy,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("addon_edit_url_${addon.id}"),
                        )
                        if (!state.addonEditError.isNullOrBlank()) {
                            Text(
                                text = state.addonEditError,
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFFFF8A8A),
                                modifier = Modifier.testTag("addon_edit_error_${addon.id}"),
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            TextButton(
                                onClick = {
                                    editingAddonId = null
                                    onClearAddonEditError()
                                },
                                enabled = !state.addonEditBusy,
                            ) {
                                Text("Cancel")
                            }
                            Spacer(Modifier.width(6.dp))
                            Button(
                                onClick = {
                                    onEditAddon(addon.id, editName, editUrl) {
                                        editingAddonId = null
                                    }
                                },
                                enabled = editUrl.isNotBlank() && !state.addonEditBusy,
                                colors = ButtonDefaults.buttonColors(containerColor = BitChordRed),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("addon_edit_save_${addon.id}"),
                            ) {
                                if (state.addonEditBusy) {
                                    CircularProgressIndicator(
                                        color = Color.White,
                                        strokeWidth = 2.dp,
                                        modifier = Modifier.size(16.dp),
                                    )
                                } else {
                                    Text("Save")
                                }
                            }
                        }
                    }
                }
            }
        }

        // Lyrics Settings Card (persisted across restarts)
        item(key = "lyrics_settings_card") {
            val ls = state.lyricsSettings
            var offsetDraft by remember { mutableStateOf(ls.offsetMs.toString()) }
            LaunchedEffect(ls.offsetMs) {
                val parsed = offsetDraft.toIntOrNull()
                if (parsed != ls.offsetMs) {
                    offsetDraft = ls.offsetMs.toString()
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(18.dp))
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(BitChordRed.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_lyrics),
                            contentDescription = null,
                            tint = BitChordRed,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Lyrics",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onBackground,
                        )
                        Text(
                            text = "${ls.providers.count { it.enabled }} of ${ls.providers.size} providers active",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                // Master Enable Lyrics toggle
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Enable Lyrics",
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onBackground,
                        )
                        Text(
                            text = "Turn off to hide Lyrics and stop all lyrics network requests.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Switch(
                        checked = ls.enabled,
                        onCheckedChange = onSetLyricsEnabled,
                        colors = SwitchDefaults.colors(checkedTrackColor = BitChordRed),
                        modifier = Modifier.testTag("lyrics_master_toggle"),
                    )
                }

                // Show Lyrics Preview toggle
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Show Lyrics Preview",
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = if (ls.enabled) MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = "Show a compact 2-line synced strip on Now Playing.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Switch(
                        checked = ls.showPreview,
                        onCheckedChange = onSetLyricsPreviewEnabled,
                        enabled = ls.enabled,
                        colors = SwitchDefaults.colors(checkedTrackColor = BitChordRed),
                        modifier = Modifier.testTag("lyrics_preview_toggle"),
                    )
                }

                // Numeric Timing Offset input (ms) + signed +/- toggle + ±50ms nudge buttons + Reset
                val bringIntoViewRequester = remember { BringIntoViewRequester() }
                val focusManager = LocalFocusManager.current
                val offsetScope = rememberCoroutineScope()
                var offsetFocused by remember { mutableStateOf(false) }

                LaunchedEffect(offsetFocused, imeBottomPx) {
                    if (offsetFocused && imeBottomPx > 0) {
                        delay(120L)
                        bringIntoViewRequester.bringIntoView()
                    }
                }

                @OptIn(ExperimentalFoundationApi::class)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .bringIntoViewRequester(bringIntoViewRequester),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "Timing Offset (ms)",
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = if (ls.enabled) MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        TextButton(
                            onClick = {
                                offsetDraft = "0"
                                onSetLyricsOffsetMs(0)
                            },
                            enabled = ls.enabled && ls.offsetMs != 0,
                            modifier = Modifier.testTag("lyrics_offset_reset"),
                        ) {
                            Text("Reset", color = if (ls.enabled && ls.offsetMs != 0) BitChordRed else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedTextField(
                            value = offsetDraft,
                            onValueChange = { raw ->
                                if (raw.isEmpty() || raw == "-" || raw == "+") {
                                    offsetDraft = raw
                                } else if (raw.matches(Regex("^[+-]?\\d{1,5}$"))) {
                                    offsetDraft = raw
                                    raw.toIntOrNull()?.let { parsed ->
                                        onSetLyricsOffsetMs(parsed.coerceIn(-5000, 5000))
                                    }
                                }
                                if (offsetFocused) {
                                    offsetScope.launch { bringIntoViewRequester.bringIntoView() }
                                }
                            },
                            enabled = ls.enabled,
                            singleLine = true,
                            suffix = { Text("ms") },
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Number,
                                imeAction = ImeAction.Done,
                            ),
                            keyboardActions = KeyboardActions(
                                onDone = { focusManager.clearFocus() },
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .onFocusChanged { focusState ->
                                    offsetFocused = focusState.isFocused
                                    if (focusState.isFocused) {
                                        offsetScope.launch {
                                            delay(220L)
                                            bringIntoViewRequester.bringIntoView()
                                        }
                                    }
                                }
                                .testTag("lyrics_offset_input"),
                        )

                        OutlinedButton(
                            onClick = {
                                val nextDraft = when {
                                    offsetDraft.isEmpty() || offsetDraft == "0" -> "-"
                                    offsetDraft == "-" -> ""
                                    offsetDraft.startsWith("-") -> offsetDraft.removePrefix("-")
                                    offsetDraft.startsWith("+") -> "-${offsetDraft.removePrefix("+")}"
                                    else -> "-$offsetDraft"
                                }
                                offsetDraft = nextDraft
                                nextDraft.toIntOrNull()?.let { parsed ->
                                    onSetLyricsOffsetMs(parsed.coerceIn(-5000, 5000))
                                }
                                offsetScope.launch { bringIntoViewRequester.bringIntoView() }
                            },
                            enabled = ls.enabled,
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                            modifier = Modifier
                                .heightIn(min = 52.dp)
                                .testTag("lyrics_offset_sign_toggle"),
                        ) {
                            Text(
                                text = "+/−",
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onBackground,
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            onClick = {
                                val next = (ls.offsetMs - 50).coerceIn(-5000, 5000)
                                offsetDraft = next.toString()
                                onSetLyricsOffsetMs(next)
                            },
                            enabled = ls.enabled,
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("lyrics_offset_minus"),
                        ) {
                            Text("-50 ms", color = MaterialTheme.colorScheme.onBackground)
                        }

                        OutlinedButton(
                            onClick = {
                                val next = (ls.offsetMs + 50).coerceIn(-5000, 5000)
                                offsetDraft = next.toString()
                                onSetLyricsOffsetMs(next)
                            },
                            enabled = ls.enabled,
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("lyrics_offset_plus"),
                        ) {
                            Text("+50 ms", color = MaterialTheme.colorScheme.onBackground)
                        }
                    }
                    // Extra bottom breathing clearance so the entire offset control block scrolls above the keypad.
                    if (isImeVisible && offsetFocused) {
                        Spacer(Modifier.height(12.dp))
                    }
                }

                // Combinable Lyrics Font Style toggles (Bold, Italic, Underline, Text Shadow)
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "Lyrics Font Style",
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = if (ls.enabled) MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FontStyleToggleChip(
                            label = "Bold",
                            selected = ls.fontBold,
                            enabled = ls.enabled,
                            fontWeight = FontWeight.ExtraBold,
                            onClick = {
                                onSetLyricsFontStyle(!ls.fontBold, ls.fontItalic, ls.fontUnderline, ls.fontShadow)
                            },
                            testTag = "lyrics_style_bold",
                            modifier = Modifier.weight(1f),
                        )
                        FontStyleToggleChip(
                            label = "Italic",
                            selected = ls.fontItalic,
                            enabled = ls.enabled,
                            fontStyle = FontStyle.Italic,
                            onClick = {
                                onSetLyricsFontStyle(ls.fontBold, !ls.fontItalic, ls.fontUnderline, ls.fontShadow)
                            },
                            testTag = "lyrics_style_italic",
                            modifier = Modifier.weight(1f),
                        )
                        FontStyleToggleChip(
                            label = "Underline",
                            selected = ls.fontUnderline,
                            enabled = ls.enabled,
                            textDecoration = TextDecoration.Underline,
                            onClick = {
                                onSetLyricsFontStyle(ls.fontBold, ls.fontItalic, !ls.fontUnderline, ls.fontShadow)
                            },
                            testTag = "lyrics_style_underline",
                            modifier = Modifier.weight(1.25f),
                        )
                        FontStyleToggleChip(
                            label = "Shadow",
                            selected = ls.fontShadow,
                            enabled = ls.enabled,
                            onClick = {
                                onSetLyricsFontStyle(ls.fontBold, ls.fontItalic, ls.fontUnderline, !ls.fontShadow)
                            },
                            testTag = "lyrics_style_shadow",
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                OutlinedButton(
                    onClick = { showLyricsSourcesDialog = true },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("lyrics_sources_button"),
                ) {
                    Text(
                        text = "Lyrics Sources (Enable & Reorder)",
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                }
            }
        }
    }

    if (showLyricsSourcesDialog) {
        val providers = state.lyricsSettings.providers
        AlertDialog(
            onDismissRequest = { showLyricsSourcesDialog = false },
            title = { Text("Lyrics Sources") },
            text = {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 380.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    itemsIndexed(providers, key = { _, cfg -> cfg.id.name }) { idx, cfg ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "${idx + 1}. ${cfg.id.displayName}",
                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = MaterialTheme.colorScheme.onBackground,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = cfg.id.description,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            IconButton(
                                onClick = { onMoveLyricsProvider(cfg.id, -1) },
                                enabled = idx > 0,
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_arrow_up),
                                    contentDescription = "Move ${cfg.id.displayName} up",
                                    tint = if (idx > 0) MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f),
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                            IconButton(
                                onClick = { onMoveLyricsProvider(cfg.id, 1) },
                                enabled = idx < providers.lastIndex,
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_arrow_down),
                                    contentDescription = "Move ${cfg.id.displayName} down",
                                    tint = if (idx < providers.lastIndex) MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f),
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                            Switch(
                                checked = cfg.enabled,
                                onCheckedChange = { onToggleLyricsProvider(cfg.id) },
                                colors = SwitchDefaults.colors(checkedTrackColor = BitChordRed),
                                modifier = Modifier.testTag("lyrics_provider_toggle_${cfg.id.name}"),
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showLyricsSourcesDialog = false }) {
                    Text("Done", color = BitChordRed)
                }
            },
        )
    }
}

@Composable
private fun FontStyleToggleChip(
    label: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    testTag: String,
    modifier: Modifier = Modifier,
    fontWeight: FontWeight = FontWeight.Medium,
    fontStyle: FontStyle = FontStyle.Normal,
    textDecoration: TextDecoration = TextDecoration.None,
) {
    Box(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(
                when {
                    selected && enabled -> BitChordRed
                    else -> MaterialTheme.colorScheme.surfaceVariant
                },
            )
            .border(
                width = if (selected && enabled) 1.dp else 0.5.dp,
                color = if (selected && enabled) BitChordRed else MaterialTheme.colorScheme.outlineVariant,
                shape = RoundedCornerShape(10.dp),
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 4.dp)
            .testTag(testTag),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(
                fontWeight = if (selected) FontWeight.Bold else fontWeight,
                fontStyle = fontStyle,
                textDecoration = textDecoration,
            ),
            color = when {
                selected && enabled -> Color.White
                enabled -> MaterialTheme.colorScheme.onBackground
                else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
            },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun TagBadge(text: String, color: Color) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(color.copy(alpha = 0.14f))
            .padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = color,
        )
    }
}
