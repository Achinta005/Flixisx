@file:OptIn(
    androidx.compose.foundation.ExperimentalFoundationApi::class,
    androidx.compose.foundation.layout.ExperimentalLayoutApi::class,
)

package com.muxics.app

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

private enum class CategoryAction { SetCategory, Omit, Delete }

private fun categoryKey(id: String) = "category:$id"
private fun videoKey(id: String) = "video:$id"
private fun countLabel(count: Int, name: String, plural: String = "${name}s") = "$count ${if (count == 1) name else plural}"

@Composable
internal fun CategoryBrowser(nav: FlixNav, folderId: String?, onUpload: () -> Unit) {
    val vm = LocalVm.current
    val path = folderId?.let(vm::videoBreadcrumbs).orEmpty()
    val active = path.lastOrNull()
    val categories = vm.videoFolders
    val folders = active?.let { vm.childVideoFolders(it.id) } ?: vm.topVideoFolders.sortedBy { it.name.lowercase() }
    val all = vm.visibleVideos
    val videoCounts = remember(all) { all.groupingBy { it.folderId }.eachCount() }
    val folderCounts = remember(categories) { categories.groupingBy { it.parentId }.eachCount() }
    val members = active?.let { folder -> all.filter { it.folderId == folder.id } }.orEmpty()
    val folderScroll = rememberSaveableStateHolder()
    var sort by rememberSaveable(folderId) { mutableStateOf("Recent") }
    val videos = when (sort) {
        "A–Z" -> members.sortedBy { it.title.lowercase() }
        "Duration" -> members.sortedByDescending { it.duration }
        else -> members.sortedByDescending { it.createdAt }
    }

    var selection by rememberSaveable(folderId) { mutableStateOf<List<String>?>(null) }
    val selecting = selection != null
    val checked = selection.orEmpty().toSet()
    val selectedFolders = folders.filter { categoryKey(it.id) in checked }
    val selectedVideos = videos.filter { !it.shared && videoKey(it.id) in checked }
    val availableKeys = folders.map { categoryKey(it.id) } + videos.filterNot { it.shared }.map { videoKey(it.id) }
    val selectedCount = selectedFolders.size + selectedVideos.size
    val allSelected = availableKeys.isNotEmpty() && selectedCount == availableKeys.size

    var creating by rememberSaveable(folderId) { mutableStateOf(false) }
    var fabExpanded by rememberSaveable(folderId) { mutableStateOf(false) }
    var addingVideos by rememberSaveable(folderId) { mutableStateOf(false) }
    var action by rememberSaveable(folderId) { mutableStateOf<CategoryAction?>(null) }
    var singleDeleteId by rememberSaveable(folderId) { mutableStateOf<String?>(null) }
    val busy = vm.videoBatchBusy

    fun select(key: String) {
        val current = selection.orEmpty()
        selection = if (key in current) current - key else current + key
    }

    fun finish(changed: Set<String>, error: String?, categoryChange: Boolean) {
        if (selecting && changed.isNotEmpty()) {
            val changedKeys = changed.mapTo(mutableSetOf()) { if (categoryChange) categoryKey(it) else videoKey(it) }
            selection = availableKeys.filter { it in checked && it !in changedKeys }.ifEmpty { null }
        }
        if (error != null) vm.say(error, "error")
        if (categoryChange && folderId != null && folderId in changed && nav.top == FlixRoute.Category(folderId)) {
            if (!nav.back()) nav.tab(FlixRoute.Categories)
        }
    }

    fun openDelete(id: String? = null) {
        singleDeleteId = id
        action = CategoryAction.Delete
    }

    val dismissAction = {
        action = null
        singleDeleteId = null
    }

    BackHandler(enabled = fabExpanded || selecting || busy) {
        when {
            fabExpanded -> fabExpanded = false
            !busy -> selection = null
        }
    }

    if (creating) {
        NewVideoCategoryDialog(vm, active?.id, { creating = false }) { id ->
            creating = false
            nav.go(FlixRoute.Category(id))
        }
    }

    if (addingVideos && active != null) {
        val candidates = remember(all, active.id) {
            all.filter { !it.shared && it.folderId != active.id }.sortedByDescending { it.createdAt }
        }
        AddVideosToCategoryDialog(
            categoryName = active.name,
            candidates = candidates,
            onDismiss = { addingVideos = false },
            onAdd = { ids ->
                addingVideos = false
                if (!busy && ids.isNotEmpty()) {
                    vm.categorizeVideos(ids, active.id) { _, error ->
                        if (error != null) vm.say(error, "error")
                    }
                }
            },
        )
    }

    when (action) {
        CategoryAction.SetCategory -> if (selectedVideos.isNotEmpty()) {
            val currentCategory = selectedVideos.map { it.folderId }.distinct().singleOrNull()?.ifBlank { null }
            VideoCategoryPicker(vm, currentCategory, null, onPick = { destination ->
                if (!busy) {
                    dismissAction()
                    vm.categorizeVideos(selectedVideos.map { it.id }, destination) { changed, error ->
                        finish(changed, error, categoryChange = false)
                    }
                }
            }, onDismiss = dismissAction)
        }
        CategoryAction.Omit -> if (selectedVideos.isNotEmpty()) {
            val subject = selectedVideos.singleOrNull()?.title ?: countLabel(selectedVideos.size, "video")
            ConfirmMovieAction(
                title = if (selectedVideos.size == 1) "Omit video?" else "Omit videos?",
                subject = subject,
                body = "These videos will be hidden from Movies and future syncs. Their files stay in Google Drive.",
                confirm = if (selectedVideos.size == 1) "Omit video" else "Omit videos",
                icon = Icons.Outlined.VisibilityOff,
                onDismiss = dismissAction,
                onConfirm = {
                    if (!busy) {
                        dismissAction()
                        vm.omitVideos(selectedVideos.map { it.id }) { changed, error ->
                            finish(changed, error, categoryChange = false)
                        }
                    }
                },
            )
        }
        CategoryAction.Delete -> {
            val targets = singleDeleteId?.let { id -> categories.filter { it.id == id } } ?: selectedFolders
            if (targets.isNotEmpty()) {
                val subject = targets.singleOrNull()?.name ?: countLabel(targets.size, "category", "categories")
                val includesSubcategories = targets.any { vm.videoFolderTree(it.id).size > 1 }
                val contents = if (includesSubcategories) "Subcategories will also be deleted. " else ""
                val label = if (targets.size == 1) "Delete category" else "Delete categories"
                ConfirmMovieAction(
                    title = "$label?",
                    subject = subject,
                    body = contents + "Videos will move to Uncategorized. Their files stay in Google Drive.",
                    confirm = label,
                    icon = Icons.Outlined.DeleteOutline,
                    onDismiss = dismissAction,
                    onConfirm = {
                        if (!busy) {
                            dismissAction()
                            vm.deleteVideoCategories(targets.map { it.id }) { changed, error ->
                                finish(changed, error, categoryChange = true)
                            }
                        }
                    },
                )
            }
        }
        null -> Unit
    }

    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize().padding(top = headerContentTop() + 6.dp),
        ) {
            if (selecting) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { selection = null }, enabled = !busy) {
                        Icon(Icons.Outlined.Close, "Exit selection", tint = M.onSurface)
                    }
                    Text(
                        "$selectedCount selected", Modifier.weight(1f).semantics { heading() },
                        style = Ty.headlineSm, color = M.onSurface,
                    )
                    TextButton(
                        enabled = !busy && availableKeys.isNotEmpty(),
                        onClick = { selection = if (allSelected) emptyList() else availableKeys },
                    ) {
                        Text(if (allSelected) "Deselect all" else "Select all", color = M.secondary)
                    }
                }
                if (!busy && selectedCount > 0) {
                    FlowRow(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (selectedVideos.isNotEmpty()) {
                            SoftButton("Set category", Icons.Outlined.Folder, compact = true) { action = CategoryAction.SetCategory }
                            SoftButton("Omit videos", Icons.Outlined.VisibilityOff, compact = true) { action = CategoryAction.Omit }
                        }
                        if (selectedFolders.isNotEmpty()) {
                            SoftButton("Delete categories", Icons.Outlined.DeleteOutline, danger = true, compact = true) { openDelete() }
                        }
                    }
                }
            } else if (active == null) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(horizontal = 4.dp)) {
                        Text(
                            "Categories", Modifier.semantics { heading() },
                            style = Ty.headlineSm, color = M.onSurface,
                        )
                        Text(countLabel(folders.size, "category", "categories"), style = Ty.labelMd, color = M.onVariant)
                    }
                    IconButton(onClick = { vm.uploadKind = 1; onUpload() }, enabled = !busy) {
                        Icon(Icons.Outlined.CloudUpload, "Upload videos", tint = M.onSurface)
                    }
                    IconButton(onClick = { creating = true }, enabled = !busy) {
                        Icon(Icons.Outlined.CreateNewFolder, "New category", tint = M.primary)
                    }
                    if (availableKeys.isNotEmpty()) IconButton(onClick = { selection = emptyList() }, enabled = !busy) {
                        Icon(Icons.Outlined.CheckBox, "Select items", tint = M.onSurface)
                    }
                }
            } else {
                MovieFolderBreadcrumbs(path, nav, enabled = !busy, onCreateSubcategory = { creating = true })
            }

        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 16.dp))
        folderScroll.SaveableStateProvider(folderId ?: "categories") {
            LazyColumn(
                Modifier.weight(1f),
                contentPadding = PaddingValues(16.dp, 4.dp, 16.dp, flixBottomPad),
            ) {
                items(folders, key = { categoryKey(it.id) }) { folder ->
                    val key = categoryKey(folder.id)
                    val childCount = folderCounts[folder.id] ?: 0
                    val files = countLabel(videoCounts[folder.id] ?: 0, "video")
                    MovieBrowserRow(
                        title = folder.name,
                        detail = if (childCount == 0) files else "${countLabel(childCount, "folder")} · $files",
                        selecting = selecting,
                        checked = key in checked,
                        enabled = !busy,
                        onSelect = { select(key) },
                        onOpen = { nav.go(FlixRoute.Category(folder.id)) },
                        leading = {
                            Box(
                                Modifier.size(42.dp).background(M.primary.copy(alpha = .13f), RoundedCornerShape(10.dp)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(Icons.Filled.Folder, null, tint = M.primary, modifier = Modifier.size(22.dp))
                            }
                        },
                        trailing = {
                            IconButton(onClick = { openDelete(folder.id) }, enabled = !busy) {
                                Icon(Icons.Outlined.DeleteOutline, "Delete ${folder.name}", tint = M.error, modifier = Modifier.size(18.dp))
                            }
                        },
                    )
                }
                if (videos.isEmpty() && folders.isEmpty()) {
                    item(key = "empty-category") {
                        Text(
                            if (active == null) "Create a category or add videos to get started." else "Use Set category from a video’s menu to add it here.",
                            Modifier.padding(vertical = 16.dp), style = Ty.bodyMd, color = M.onVariant,
                        )
                    }
                }
                items(videos, key = { videoKey(it.id) }) { video ->
                    val key = videoKey(video.id)
                    val length = if (video.duration > 0) runtime(video.duration) else "Video"
                    MovieBrowserRow(
                        title = video.title,
                        detail = length,
                        selecting = selecting,
                        checked = key in checked,
                        enabled = !busy,
                        onSelect = if (video.shared) null else ({ select(key) }),
                        onOpen = {
                            vm.playback.playFrom(videos, video, active?.name.orEmpty())
                            nav.go(FlixRoute.Player(video.id))
                        },
                        leading = {
                            Box(Modifier.size(42.dp).clip(RoundedCornerShape(8.dp))) {
                                FlixThumb(video, Modifier.matchParentSize(), 8.dp)
                                val progress = vm.vprogress[video.id] ?: 0f
                                if (progress > 0f) ProgressStrip(progress, Modifier.align(Alignment.BottomStart))
                            }
                        },
                        trailing = { if (!video.shared && !busy) VideoOptions(video, overlay = false) },
                    )
                }
            }
        }
        }

        if (active != null && !selecting) {
            AnimatedVisibility(
                visible = fabExpanded,
                enter = fadeIn(),
                exit = fadeOut(),
            ) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.45f))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) { fabExpanded = false },
                )
            }

            Column(
                Modifier
                    .align(Alignment.BottomEnd)
                    .navigationBarsPadding()
                    .padding(end = 20.dp, bottom = 104.dp),
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                AnimatedVisibility(
                    visible = fabExpanded,
                    enter = fadeIn() + slideInVertically { it / 2 },
                    exit = fadeOut() + slideOutVertically { it / 2 },
                ) {
                    Column(
                        horizontalAlignment = Alignment.End,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        CategoryFabMenuOption(
                            label = "Add videos",
                            icon = Icons.Outlined.PlaylistAdd,
                            onClick = {
                                fabExpanded = false
                                addingVideos = true
                            },
                        )
                        CategoryFabMenuOption(
                            label = "New subcategory",
                            icon = Icons.Outlined.CreateNewFolder,
                            onClick = {
                                fabExpanded = false
                                creating = true
                            },
                        )
                    }
                }

                FloatingActionButton(
                    onClick = { if (!busy) fabExpanded = !fabExpanded },
                    shape = CircleShape,
                    containerColor = M.primary,
                    contentColor = M.onPrimary,
                    modifier = Modifier.size(56.dp),
                ) {
                    Icon(
                        if (fabExpanded) Icons.Outlined.Close else Icons.Outlined.Add,
                        contentDescription = if (fabExpanded) "Close menu" else "Add to category",
                        modifier = Modifier.size(26.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun CategoryFabMenuOption(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = M.container,
        tonalElevation = 6.dp,
        shadowElevation = 6.dp,
        modifier = Modifier.shadow(6.dp, RoundedCornerShape(16.dp)),
    ) {
        Row(
            Modifier.padding(start = 16.dp, end = 12.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(label, style = Ty.labelLg, color = M.onSurface)
            Box(
                Modifier
                    .size(34.dp)
                    .background(M.primary.copy(alpha = 0.16f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, null, tint = M.primary, modifier = Modifier.size(18.dp))
            }
        }
    }
}

@Composable
private fun AddVideosToCategoryDialog(
    categoryName: String,
    candidates: List<Track>,
    onDismiss: () -> Unit,
    onAdd: (List<String>) -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var selected by rememberSaveable { mutableStateOf<List<String>>(emptyList()) }
    val selectedSet = selected.toSet()
    val filtered = remember(candidates, query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) candidates else candidates.filter { it.title.lowercase().contains(q) }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = M.container,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("Add videos", style = Ty.headlineSm, color = M.onSurface)
                Text("to $categoryName", style = Ty.labelMd, color = M.onVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        },
        text = {
            Column(
                Modifier.fillMaxWidth().heightIn(max = 380.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (candidates.isEmpty()) {
                    Text(
                        "All your videos are already in this category.",
                        style = Ty.bodyMd,
                        color = M.onVariant,
                    )
                } else {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        placeholder = { Text("Search videos…") },
                        leadingIcon = { Icon(Icons.Outlined.Search, null, modifier = Modifier.size(18.dp)) },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                    )
                    if (filtered.isEmpty()) {
                        Text("No videos match \"$query\".", style = Ty.bodyMd, color = M.onVariant)
                    } else {
                        LazyColumn(
                            Modifier.fillMaxWidth().weight(1f, fill = false),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            items(filtered, key = { it.id }) { video ->
                                val isChecked = video.id in selectedSet
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(if (isChecked) M.primary.copy(alpha = 0.14f) else Color.Transparent)
                                        .clickable {
                                            selected = if (isChecked) selected - video.id else selected + video.id
                                        }
                                        .padding(horizontal = 6.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Checkbox(
                                        checked = isChecked,
                                        onCheckedChange = null,
                                        modifier = Modifier.size(22.dp),
                                    )
                                    Box(Modifier.size(38.dp).clip(RoundedCornerShape(8.dp))) {
                                        FlixThumb(video, Modifier.matchParentSize(), 8.dp)
                                    }
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            video.title,
                                            style = Ty.bodyMd,
                                            color = M.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        if (video.duration > 0) {
                                            Text(runtime(video.duration), style = Ty.labelMd, color = M.outline)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onAdd(selected) },
                enabled = selected.isNotEmpty(),
                shape = RoundedCornerShape(10.dp),
            ) {
                Text(if (selected.isEmpty()) "Add" else "Add (${selected.size})")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

@Composable
private fun MovieFolderBreadcrumbs(path: List<Folder>, nav: FlixNav, enabled: Boolean, onCreateSubcategory: () -> Unit) {
    val state = rememberLazyListState()
    LaunchedEffect(path.last().id) { state.scrollToItem(path.size) }

    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { nav.back() }, enabled = enabled) {
            Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back", tint = M.onSurface)
        }
        LazyRow(
            Modifier.weight(1f), state = state, contentPadding = PaddingValues(end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            item {
                TextButton(onClick = { nav.tab(FlixRoute.Categories) }, enabled = enabled) {
                    Text("All categories", color = M.secondary)
                }
            }
            items(path, key = { it.id }) { part ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.ChevronRight, null, modifier = Modifier.size(16.dp), tint = M.outline)
                    if (part.id == path.last().id) {
                        Text(
                            part.name, Modifier.padding(horizontal = 8.dp).widthIn(max = 220.dp),
                            style = Ty.labelLg, color = M.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    } else {
                        TextButton(enabled = enabled, onClick = {
                            nav.tab(FlixRoute.Categories)
                            path.take(path.indexOf(part) + 1).forEach { nav.go(FlixRoute.Category(it.id)) }
                        }) {
                            Text(part.name, Modifier.widthIn(max = 160.dp), color = M.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
        IconButton(onClick = onCreateSubcategory, enabled = enabled) {
            Icon(Icons.Outlined.CreateNewFolder, "New subcategory", tint = M.primary)
        }
    }
}

@Composable
private fun MovieBrowserRow(
    title: String,
    detail: String,
    selecting: Boolean,
    checked: Boolean,
    enabled: Boolean,
    onSelect: (() -> Unit)?,
    onOpen: () -> Unit,
    leading: @Composable () -> Unit,
    trailing: @Composable () -> Unit,
) {
    val canSelect = selecting && onSelect != null
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
            .background(if (checked) M.primary.copy(alpha = .12f) else M.surface),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.weight(1f).heightIn(min = 58.dp)
                .combinedClickable(
                    enabled = enabled && (!selecting || canSelect),
                    role = if (canSelect) Role.Checkbox else Role.Button,
                    onClick = if (selecting) onSelect ?: {} else onOpen,
                    onLongClick = if (selecting) null else onSelect,
                    onLongClickLabel = "Select $title",
                )
                .semantics { if (canSelect) toggleableState = ToggleableState(checked) }
                .padding(start = 8.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (canSelect) {
                Checkbox(checked, onCheckedChange = null, modifier = Modifier.size(24.dp))
            }
            leading()
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = Ty.title, color = M.onSurface, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(detail, style = Ty.labelMd, color = M.outline, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (!selecting) trailing()
    }
    HorizontalDivider(Modifier.padding(start = 60.dp), color = M.high)
}

@Composable
private fun ConfirmMovieAction(
    title: String,
    subject: String,
    body: String,
    confirm: String,
    icon: ImageVector,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = M.container,
        icon = { Icon(icon, null, tint = M.error) },
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(subject, style = Ty.title, color = M.onSurface)
                Text(body, style = Ty.bodyMd, color = M.onVariant)
            }
        },
        confirmButton = { TextButton(onClick = onConfirm) { Text(confirm, color = M.error) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
