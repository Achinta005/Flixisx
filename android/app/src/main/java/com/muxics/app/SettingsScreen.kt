@file:OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)

package com.muxics.app

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal object SettingsColors {
    val background = Color(0xFF0E0E12)
    val surface = Color(0xFF181820)
    val elevated = Color(0xFF20202B)
    val high = Color(0xFF22222D)
    val text = Color(0xFFF2EFFB)
    val muted = Color(0xFFACAAB5)
    val outline = Color(0xFF262632)
    val outlineVariant = Color(0xFF303038)
    val primary = Color(0xFF8B5CF6)
    val secondary = Color(0xFF2DD4BF)
    val success = Color(0xFF22C55E)
    val warning = Color(0xFFF59E0B)
    val error = Color(0xFFEF4444)
}

internal enum class SettingsTone(val background: Color, val foreground: Color) {
    Primary(Color(0xFF23005C), Color(0xFFD0BCFF)),
    Secondary(Color(0xFF003731), Color(0xFF62FAE3)),
    YouTube(Color(0xFF410006), Color(0xFFFFB3AF)),
    Success(Color(0xFF002109), Color(0xFF6BFF8F)),
    Warning(Color(0xFF2A1700), Color(0xFFFFDDB8)),
    Error(Color(0xFF410004), Color(0xFFFFDAD7)),
    Neutral(SettingsColors.high, SettingsColors.muted),
}

private fun settingsFont(resource: Int, vararg weights: Int) = FontFamily(weights.map {
    Font(resource, FontWeight(it), variationSettings = FontVariation.Settings(FontVariation.weight(it)))
})

internal object SettingsType {
    private val display = settingsFont(R.font.wix_madefor_display, 700)
    private val instrument = settingsFont(R.font.instrument_sans, 400, 600)
    private val mono = settingsFont(R.font.source_code_pro, 500)

    val headline = style(display, 32, 38, 700, -.5f)
    val title = style(instrument, 14, 20, 600)
    val search = style(instrument, 14, 20, 400)
    val body = style(instrument, 12, 16, 400, .1f)
    val button = style(instrument, 13, 18, 600, .1f)
    val chip = style(instrument, 11, 14, 600, .3f)
    val numeric = style(mono, 12, 16, 500)
    val tabularTitle = title.copy(fontFeatureSettings = "tnum")
    val tabularBody = body.copy(fontFeatureSettings = "tnum")

    private fun style(family: FontFamily, size: Int, line: Int, weight: Int, tracking: Float = 0f) =
        TextStyle(
            fontFamily = family,
            fontSize = size.sp,
            fontWeight = FontWeight(weight),
            lineHeight = line.sp,
            letterSpacing = tracking.sp,
            platformStyle = PlatformTextStyle(includeFontPadding = false),
            lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
        )
}

internal enum class SettingsIcon(val glyph: String) {
    Add("\ue145"), Chevron("\ue5cc"), Clear("\ue5cd"), Cleaning("\uf0ff"), Cloud("\uf15c"),
    Delete("\ue16c"), Dns("\ue875"), Download("\uf000"), Drive("\ue65c"), Folder("\ue2c7"),
    Info("\ue88e"), Keep("\uf027"), LibraryMusic("\ue030"), Link("\ue250"), More("\ue5d4"),
    Person("\uf0d3"), Play("\ue1c4"), Search("\uef7a"), Sync("\ue627"),
    SystemUpdate("\uf2cd"), Upload("\ue2c3"), Warning("\uf083"), Wifi("\ue63e"),
}

private fun symbolFont(fill: Float) = FontFamily(Font(
    R.font.settings_symbols,
    variationSettings = FontVariation.Settings(FontVariation.Setting("FILL", fill)),
))

private val outlineSymbols = symbolFont(0f)
private val filledSymbols = symbolFont(1f)

@Composable
internal fun SettingsSymbol(
    icon: SettingsIcon,
    color: Color = SettingsColors.muted,
    size: Dp = 16.dp,
) {
    val iconSize = with(LocalDensity.current) { size.toSp() }
    Box(Modifier.size(size).clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
        Text(
            icon.glyph,
            color = color,
            style = TextStyle(
                fontFamily = if (icon == SettingsIcon.Play) filledSymbols else outlineSymbols,
                fontSize = iconSize,
                lineHeight = iconSize,
                platformStyle = PlatformTextStyle(includeFontPadding = false),
                lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
            ),
            maxLines = 1,
        )
    }
}

@Composable
private fun SettingsBadge(icon: SettingsIcon, tone: SettingsTone, color: Color = tone.foreground) {
    Box(
        Modifier.size(40.dp).background(tone.background, RoundedCornerShape(12.dp)),
        contentAlignment = Alignment.Center,
    ) {
        SettingsSymbol(icon, color)
    }
}

@Composable
internal fun SettingsSection(
    title: String,
    caption: String? = null,
    content: @Composable () -> Unit,
) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(title, Modifier.weight(1f).semantics { heading() }, SettingsColors.muted, style = SettingsType.title)
            caption?.let { Text(it, color = SettingsColors.muted, style = SettingsType.numeric) }
        }
        content()
    }
}

@Composable
internal fun SettingsCard(
    modifier: Modifier = Modifier,
    inset: Dp = 0.dp,
    gap: Dp = 0.dp,
    color: Color = SettingsColors.surface,
    outline: Color = SettingsColors.outline,
    radius: Dp = 20.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(radius)
    Column(
        modifier.fillMaxWidth().clip(shape).background(color).border(1.dp, outline, shape).padding(inset + 1.dp),
        verticalArrangement = Arrangement.spacedBy(gap),
        content = content,
    )
}

@Composable
internal fun SettingsDivider() {
    HorizontalDivider(color = SettingsColors.outline)
}

@Composable
internal fun SettingsEntry(
    icon: SettingsIcon,
    tone: SettingsTone,
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    inset: Dp = 16.dp,
    titleColor: Color = SettingsColors.text,
    subtitleStyle: TextStyle = SettingsType.body,
    iconColor: Color = tone.foreground,
    onClick: (() -> Unit)? = null,
    action: (@Composable () -> Unit)? = null,
    trailing: @Composable () -> Unit = {},
) {
    Row(
        modifier.fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .padding(inset),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SettingsBadge(icon, tone, iconColor)
        Column(Modifier.weight(1f)) {
            Text(title, style = SettingsType.title, color = titleColor)
            Text(subtitle, style = subtitleStyle, color = SettingsColors.muted)
            if (action != null) {
                Spacer(Modifier.height(8.dp))
                action()
            }
        }
        trailing()
    }
}

@Composable
internal fun SettingsSheetHeader(title: String, onClose: () -> Unit) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, Modifier.weight(1f).semantics { heading() }, style = Ty.headlineSm, color = SettingsColors.text)
        IconButton(onClick = onClose) {
            Icon(Icons.Outlined.Close, contentDescription = "Close", tint = SettingsColors.muted)
        }
    }
}

@Composable
internal fun SettingsPill(
    text: String,
    modifier: Modifier = Modifier,
    background: Color = SettingsColors.elevated,
    foreground: Color = SettingsColors.text,
    outlined: Boolean = true,
    enabled: Boolean = true,
    onClick: () -> Unit,
    leading: @Composable () -> Unit = {},
) {
    Row(
        modifier.clip(CircleShape).background(background)
            .then(if (outlined) Modifier.border(1.dp, SettingsColors.outlineVariant, CircleShape).padding(1.dp) else Modifier)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        leading()
        Text(text, color = foreground, style = SettingsType.button)
    }
}

@Composable
internal fun SettingsStatus(
    text: String,
    connected: Boolean,
    large: Boolean = false,
) {
    val tone = if (connected) SettingsTone.Success else SettingsTone.Error
    val dot = if (connected) SettingsColors.success else SettingsColors.error
    Row(
        Modifier.background(tone.background, CircleShape).padding(horizontal = if (large) 12.dp else 8.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(if (large) 8.dp else 6.dp).background(dot, CircleShape))
        Text(text, color = tone.foreground, style = SettingsType.chip, maxLines = 1)
    }
}

@Composable
internal fun SettingsProgress(color: Color = SettingsColors.secondary) {
    CircularProgressIndicator(Modifier.size(16.dp), color = color, strokeWidth = 2.dp)
}

private enum class SettingsCategory(val label: String, val searchableText: String) {
    All("All", ""),
    Accounts("Accounts", "account & connected services profile private cloud library email sign out youtube music connect disconnect liked songs subscribed channels"),
    Drive("Drive", "google drive storage add google drive folders refresh sync upload uploads enabled upload permission reconnect videos manage disconnect"),
    Library("Library", "library & media songs playlists videos total size upload media refresh library clear thumbnail cache artwork"),
    Offline("Offline", "offline & downloads offline mode full library selective wifi wi-fi only device storage clear offline cache"),
}

@Composable
fun SettingsScreen(onUpload: () -> Unit) {
    val vm = LocalVm.current
    var query by rememberSaveable { mutableStateOf("") }
    var category by rememberSaveable { mutableStateOf(SettingsCategory.All) }
    val needle = query.trim()
    fun show(section: SettingsCategory, vararg values: String?) =
        (category == SettingsCategory.All || category == section) &&
            (section.searchableText.contains(needle, ignoreCase = true) ||
                values.any { it?.contains(needle, ignoreCase = true) == true })

    Box(
        Modifier.fillMaxSize().background(SettingsColors.background)
            .safeDrawingPadding().imePadding(),
        contentAlignment = Alignment.TopCenter,
    ) {
        LazyColumn(
            Modifier.widthIn(max = 448.dp).fillMaxSize(),
            contentPadding = PaddingValues(
                start = 16.dp, top = 20.dp, end = 16.dp,
                bottom = if (vm.playback.current == null) 118.dp else 190.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            item(key = "header") {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "Settings",
                        Modifier.weight(1f).semantics { heading() },
                        color = SettingsColors.text,
                        style = SettingsType.headline,
                    )
                    SettingsStatus(if (vm.offline) "Offline" else "Connected", !vm.offline, large = true)
                }
            }
            item(key = "filters") {
                SettingsFilters(query, { query = it }, category, { category = it })
            }
            if (show(SettingsCategory.Accounts, vm.userEmail, vm.ytAccount)) {
                item(key = "account") { AccountGroup(vm) }
            }
            if (show(SettingsCategory.Drive, *vm.driveConns.map { it.email }.toTypedArray())) {
                item(key = "drive") { DriveAccountsGroup(vm) }
            }
            if (show(SettingsCategory.Library)) {
                item(key = "playback") {
                    Column(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                            .background(SettingsColors.surface)
                            .border(1.dp, SettingsColors.outline, RoundedCornerShape(16.dp))
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("Skip interval", style = SettingsType.title, color = SettingsColors.text)
                            Text("Back / forward jump for music and video playback", style = SettingsType.body, color = SettingsColors.muted)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(5, 10, 15).forEach { sec ->
                                val selected = vm.skipSeconds == sec
                                Box(
                                    Modifier.clip(RoundedCornerShape(10.dp))
                                        .background(if (selected) SettingsColors.secondary else SettingsColors.elevated)
                                        .border(1.dp, if (selected) SettingsColors.secondary else SettingsColors.outline, RoundedCornerShape(10.dp))
                                        .clickable { vm.updateSkipSeconds(sec) }
                                        .padding(horizontal = 16.dp, vertical = 8.dp),
                                ) {
                                    Text(
                                        "${sec}s",
                                        style = SettingsType.button,
                                        color = if (selected) Color(0xFF09080E) else SettingsColors.text,
                                    )
                                }
                            }
                        }
                    }
                }
                item(key = "library") { SettingsLibrary(vm, onUpload) }
            }
            if (show(SettingsCategory.Offline)) {
                item(key = "offline") { OfflineSettingsCard() }
            }
            if (category == SettingsCategory.All &&
                ("updates & about app updates check for updates version server connection app info flixisx build".contains(needle, ignoreCase = true) ||
                    vm.serverUrl.contains(needle, ignoreCase = true))
            ) {
                item(key = "about") { UpdateSettingsGroup() }
            }
        }
    }
}

@Composable
private fun SettingsFilters(
    query: String,
    onQueryChange: (String) -> Unit,
    category: SettingsCategory,
    onCategoryChange: (SettingsCategory) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        var focused by remember { mutableStateOf(false) }
        val outline by animateColorAsState(
            if (focused) SettingsColors.primary else SettingsColors.outline,
            tween(120),
            label = "Settings search outline",
        )
        BasicTextField(
            value = query,
            onValueChange = onQueryChange,
            modifier = Modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused }
                .semantics { contentDescription = "Search settings" },
            singleLine = true,
            textStyle = SettingsType.search.copy(color = SettingsColors.text),
            cursorBrush = SolidColor(SettingsColors.primary),
            decorationBox = { input ->
                Row(
                    Modifier.clip(CircleShape).background(SettingsColors.surface).border(1.dp, outline, CircleShape)
                        .padding(horizontal = 17.dp, vertical = 9.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SettingsSymbol(SettingsIcon.Search)
                    Box(Modifier.weight(1f)) {
                        if (query.isEmpty()) {
                            Text(
                                "Search settings, accounts, storage...",
                                style = SettingsType.search,
                                color = SettingsColors.muted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        input()
                    }
                    if (query.isNotEmpty()) {
                        Box(
                            Modifier.clickable(role = Role.Button) { onQueryChange("") }
                                .semantics { contentDescription = "Clear search" },
                        ) { SettingsSymbol(SettingsIcon.Clear, size = 14.dp) }
                    }
                }
            },
        )
        LazyRow(
            Modifier.selectableGroup(),
            contentPadding = PaddingValues(bottom = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items(SettingsCategory.entries) { item ->
                val selected = item == category
                val background by animateColorAsState(
                    if (selected) SettingsColors.primary else SettingsColors.surface, tween(120), label = "Settings filter",
                )
                Text(
                    item.label,
                    Modifier.clip(CircleShape).background(background)
                        .then(if (selected) Modifier else Modifier.border(1.dp, SettingsColors.outline, CircleShape).padding(1.dp))
                        .selectable(selected, role = Role.Tab) { onCategoryChange(item) }
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                    color = if (selected) SettingsColors.background else SettingsColors.muted,
                    style = SettingsType.button,
                )
            }
        }
    }
}

@OptIn(coil.annotation.ExperimentalCoilApi::class)
@Composable
private fun SettingsLibrary(vm: Vm, onUpload: () -> Unit) {
    val ctx = LocalContext.current
    val loader = remember(ctx) { coil.Coil.imageLoader(ctx) }
    var cacheSize by remember(loader) { mutableLongStateOf(loader.diskCache?.size ?: 0L) }
    var clearCache by remember { mutableStateOf(false) }
    val songs = vm.visibleTracks
    val videos = vm.visibleVideos
    val usedBytes = remember(songs, videos) { songs.sumOf { it.size } + videos.sumOf { it.size } }

    if (clearCache) {
        Confirm("Clear thumbnail cache?", "Artwork will be downloaded again when needed.", "Clear", {
            loader.memoryCache?.clear()
            loader.diskCache?.clear()
            cacheSize = loader.diskCache?.size ?: 0L
            vm.say("Thumbnail cache cleared", "success")
        }) { clearCache = false }
    }

    SettingsSection("Library & Media") {
        SettingsCard {
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).background(SettingsColors.elevated)) {
                LibraryStat("%,d".format(songs.size), "Songs", Modifier.weight(1f))
                LibraryStatDivider()
                LibraryStat("%,d".format(vm.playlists.size), "Playlists", Modifier.weight(1f))
                LibraryStatDivider()
                LibraryStat("%,d".format(videos.size), "Videos", Modifier.weight(1f))
                LibraryStatDivider()
                LibraryStat(fmtSize(usedBytes), "Total Size", Modifier.weight(1f), SettingsTone.Primary.foreground)
            }
            SettingsDivider()
            SettingsEntry(
                SettingsIcon.Upload, SettingsTone.Primary, "Upload media", "Add local tracks & videos to cloud library",
                onClick = onUpload,
                trailing = { SettingsSymbol(SettingsIcon.Chevron) },
            )
            SettingsDivider()
            SettingsEntry(
                SettingsIcon.LibraryMusic, SettingsTone.Secondary, "Refresh library",
                if (vm.loading) "Indexing Drive folders & YouTube metadata" else "Fetch the latest songs, videos and playlists",
                onClick = { vm.refresh() },
                trailing = {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (vm.loading) SettingsProgress()
                        SettingsSymbol(SettingsIcon.Chevron)
                    }
                },
            )
            SettingsDivider()
            SettingsEntry(
                SettingsIcon.Cleaning, SettingsTone.Neutral, "Clear thumbnail cache", "${fmtSize(cacheSize)} cached album art & video frames",
                onClick = { clearCache = true },
                trailing = { SettingsSymbol(SettingsIcon.Chevron) },
            )
        }
    }
}

@Composable
private fun LibraryStat(value: String, label: String, modifier: Modifier, color: Color = SettingsColors.text) {
    Column(
        modifier.padding(horizontal = 8.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(value, style = SettingsType.tabularTitle, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(label, style = SettingsType.body, color = SettingsColors.muted, maxLines = 1)
    }
}

@Composable
private fun LibraryStatDivider() {
    Box(Modifier.fillMaxHeight().width(1.dp).background(SettingsColors.outline))
}
