package com.local.multiplatformdownloader.feature.tasks

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import coil.ImageLoader
import coil.decode.VideoFrameDecoder
import com.local.multiplatformdownloader.core.compat.ProductIdentity
import com.local.multiplatformdownloader.core.storage.*
import com.local.multiplatformdownloader.core.ui.selectionHapticFeedback
import com.local.multiplatformdownloader.feature.home.MainViewModel
import com.local.multiplatformdownloader.feature.storage.FolderBrowserHeader
import com.local.multiplatformdownloader.feature.storage.FolderBrowserRow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun LocalFilesScreen(
    customTreeUri: String?,
    settingsLoaded: Boolean,
    viewModel: MainViewModel,
    requestAllFilesAccess: () -> Unit,
    chooseFolder: () -> Unit,
) {
    val context = LocalContext.current
    val view = LocalView.current
    val rootKey = downloadFolderRootKey(customTreeUri)
    val rootLabel = if (customTreeUri == null) ProductIdentity.DEFAULT_DOWNLOAD_DIRECTORY else "Download root"
    var snapshot by remember(rootKey) { mutableStateOf<LocalFilesIndex?>(null) }
    var loading by remember(rootKey) { mutableStateOf(true) }
    var refresh by remember(rootKey) { mutableStateOf(0) }
    var path by rememberSaveable(rootKey) { mutableStateOf("") }
    var query by rememberSaveable(rootKey) { mutableStateOf("") }
    var selected by remember(rootKey) { mutableStateOf(LocalBrowserSelection()) }
    var preview by remember(rootKey) { mutableStateOf<ManagedFileItem?>(null) }
    var pending by remember(rootKey) { mutableStateOf<LocalEdit?>(null) }
    var busy by remember(rootKey) { mutableStateOf(false) }
    var status by remember(rootKey) { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val operations = remember(context.applicationContext) { LocalFileOperations(context.applicationContext) }
    val folderOperations = remember(context.applicationContext) { LocalFolderOperations(context.applicationContext) }
    val imageLoader = remember(context.applicationContext) {
        ImageLoader.Builder(context.applicationContext).components { add(VideoFrameDecoder.Factory()) }
            .crossfade(true).build()
    }
    DisposableEffect(imageLoader) { onDispose(imageLoader::shutdown) }

    // 更新時重讀真實目錄，保留仍然存在嘅瀏覽位置；清除過期選擇。
    LaunchedEffect(rootKey, settingsLoaded, refresh) {
        if (!settingsLoaded) return@LaunchedEffect
        loading = true
        selected = LocalBrowserSelection()
        pending = null
        try {
            val scanned = viewModel.scanLocalFiles(customTreeUri)
            if (scanned.rootKey != rootKey) return@LaunchedEffect
            snapshot = scanned
            path = browserExistingPath(scanned.folders.map { it.relativePath }, path)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            snapshot = LocalFilesIndex(rootKey, FolderScanAccess.UNAVAILABLE)
            path = ""
        } finally {
            loading = false
        }
    }

    val current = snapshot
    val folders = current?.folders.orEmpty()
    val files = folders.singleOrNull { it.relativePath == path }?.files.orEmpty()
        .filter { it.asManagedItem() != null }
    val folderPaths = remember(folders) { folders.map { it.relativePath } }
    val foldersByPath = remember(folders) { folders.associateBy { it.relativePath } }
    val children = remember(folderPaths, path, query) { browserFolders(folderPaths, path, query) }
    val visibleFiles = if (query.isBlank()) files else emptyList()
    val selectableFolders = children.filter { candidate ->
        foldersByPath[candidate]?.directoryUri != null
    }
    val allSelection = LocalBrowserSelection.all(visibleFiles.map { it.id }, selectableFolders)
    val selectedFiles = visibleFiles.filter { it.id in selected.files }
    val selectedFolders = folders.filter { it.relativePath in selected.folders }
    val selectionMode = selected.size > 0
    val canWrite = localCanWrite(context, customTreeUri) &&
        folders.singleOrNull { it.relativePath == path }?.directoryUri != null
    val canWriteSelection = localCanWrite(context, customTreeUri) &&
        (selectedFiles.isEmpty() || canWrite) &&
        selectedFolders.all { it.directoryUri != null }
    fun navigate(next: String) {
        path = next
        query = ""
        selected = LocalBrowserSelection()
    }
    fun up() {
        when {
            selectionMode -> selected = LocalBrowserSelection()
            query.isNotBlank() -> query = ""
            else -> navigate(browserParent(path))
        }
    }
    BackHandler(enabled = busy || selectionMode || path.isNotBlank() || query.isNotBlank()) {
        if (!busy) up()
    }
    fun perform(action: LocalEdit, base: String = "", target: String = "") {
        if (busy || loading || !canWriteSelection || selected.size == 0 ||
            selected.size != selectedFiles.size + selectedFolders.size) return
        if (action == LocalEdit.RENAME && selected.size != 1) return
        if ((action == LocalEdit.COPY || action == LocalEdit.MOVE) &&
            !localSelectionDestinationAllowed(selected.folders, selectedFiles.isNotEmpty(), path, target,
                action == LocalEdit.MOVE)) return
        val fileTargets = selectedFiles.toList()
        val folderTargets = selectedFolders.map { folder ->
            LocalFolderSelection(folder, folders.filter { folderIsWithin(folder.relativePath, it.relativePath) })
        }
        val sourcePath = path
        pending = null
        busy = true
        status = ""
        scope.launch {
            try {
                val messages = mutableListOf<String>()
                // 檔案同資料夾共用一次確認及目的地；各自沿用原本防覆寫及身份驗證。
                if (fileTargets.isNotEmpty()) messages += "Files: " +
                    operations.edit(customTreeUri, sourcePath, fileTargets, action, base, target)
                if (folderTargets.isNotEmpty()) messages +=
                    folderOperations.editBatch(customTreeUri, folderTargets, action, base, target)
                status = messages.joinToString("\n")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                status = "Operation stopped. Refresh to check completed items."
            } finally {
                busy = false
                selected = LocalBrowserSelection()
                refresh++
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        if (selectionMode) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { selected = LocalBrowserSelection() }, enabled = !busy) { Text("Cancel") }
                Text("${selected.size} selected", Modifier.weight(1f))
                TextButton(onClick = {
                    view.selectionHapticFeedback()
                    selected = if (selected == allSelection) LocalBrowserSelection() else allSelection
                }, enabled = !busy) { Text(if (selected == allSelection) "Clear All" else "Select All") }
            }
        } else {
            Column(Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
                FolderBrowserHeader(path, rootLabel, query, { query = it }, ::up,
                    { navigate("") }, { status = ""; refresh++ }, enabled = !loading && !busy)
            }
        }
        if (loading || busy || !settingsLoaded) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (status.isNotEmpty()) Text(status, Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall)
        when {
            loading || !settingsLoaded -> Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text("Scanning folders...")
            }
            current == null || current.access == FolderScanAccess.UNAVAILABLE -> Column(Modifier.weight(1f).padding(16.dp)) {
                Text("Download folder is unavailable. Check access and refresh.")
                if (customTreeUri == null && !StorageInspector.hasAllFilesAccess()) {
                    TextButton(onClick = requestAllFilesAccess) { Text("Grant all files access") }
                } else {
                    TextButton(onClick = chooseFolder) { Text("Choose download folder") }
                }
            }
            else -> {
                if (current.access == FolderScanAccess.PARTIAL || !canWrite) {
                    Column(Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
                        if (current.access == FolderScanAccess.PARTIAL) Text(
                            "Partial access. Some folders or files may be missing.",
                            style = MaterialTheme.typography.bodySmall)
                        if (!canWrite) Text("Read only. Grant write access to manage files.",
                            style = MaterialTheme.typography.bodySmall)
                        if (customTreeUri == null && !StorageInspector.hasAllFilesAccess()) {
                            TextButton(onClick = requestAllFilesAccess) { Text("Grant all files access") }
                        } else if (!canWrite && customTreeUri != null) {
                            TextButton(onClick = chooseFolder) { Text("Choose download folder") }
                        }
                    }
                }
                val subfolderCounts = remember(folders) { browserSubfolderCounts(folderPaths) }
                val fileCounts = remember(folders) { folders.associate { it.relativePath to it.files.size } }
                // 搜尋只搵資料夾；進入結果後再顯示該層檔案。
                Text("${children.size} folders · ${visibleFiles.size} files",
                    Modifier.padding(horizontal = 12.dp, vertical = 6.dp), style = MaterialTheme.typography.bodySmall)
                LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(horizontal = 12.dp)) {
                    items(children, key = { "dir:$it" }) { folder ->
                        val count = fileCounts[folder] ?: 0
                        val subfolders = subfolderCounts[folder] ?: 0
                        val folderLabel = if (subfolders == 1) "subfolder" else "subfolders"
                        val fileLabel = if (count == 1) "file" else "files"
                        val covered = selected.coveredByParent(folder)
                        val selectable = folder in selectableFolders && !covered
                        FolderBrowserRow(folder, query.isNotBlank(),
                            if (covered) "Included in selected parent" else "$subfolders $folderLabel · $count $fileLabel",
                            enabled = !busy,
                            onLongClick = {
                                if (selectable) selected = selected.toggleFolder(folder)
                                else if (!covered) status = "Folder is not available for selection."
                            },
                            selectionMode = selectionMode,
                            selected = folder in selected.folders || covered,
                            selectionEnabled = selectable,
                        ) {
                            if (selectionMode) selected = selected.toggleFolder(folder)
                            else navigate(folder)
                        }
                    }
                    items(visibleFiles, key = { "file:${it.id}" }) { file ->
                        val item = requireNotNull(file.asManagedItem())
                        ManagedFileRow(item, imageLoader, file.id in selected.files, selectionMode, !busy,
                            onClick = {
                                if (selectionMode) selected = selected.toggleFile(file.id)
                                else preview = item
                            },
                            onLongClick = { selected = selected.toggleFile(file.id) },
                            english = true,
                        )
                        HorizontalDivider()
                    }
                    if (children.isEmpty() && visibleFiles.isEmpty()) item {
                        Text(if (query.isBlank()) "This folder is empty." else "No matching folders.",
                            Modifier.padding(16.dp))
                    }
                }
            }
        }
        if (selectionMode) {
            ManagedFileActionBar(
                operationInProgress = busy || loading,
                renameEnabled = selected.size == 1,
                onShare = {
                    if (!shareLocalFiles(context, selectedFiles.mapNotNull { it.asManagedItem() })) {
                        status = "Could not share selected files. Select compatible file types."
                    }
                },
                onRename = { pending = LocalEdit.RENAME },
                onCopy = { pending = LocalEdit.COPY },
                onMove = { pending = LocalEdit.MOVE },
                onDelete = { pending = LocalEdit.DELETE },
                english = true,
                writeEnabled = canWriteSelection,
                shareEnabled = selectedFolders.isEmpty() && selectedFiles.isNotEmpty(),
            )
        }
    }
    preview?.let { item -> LocalFilePreview(item) { preview = null } }
    when (val action = pending) {
        LocalEdit.RENAME -> {
            val folder = selectedFolders.singleOrNull()
            val file = selectedFiles.singleOrNull()?.asManagedItem()
            if (selected.size == 1 && folder != null) {
                FolderRenameDialog(folder.relativePath.substringAfterLast('/'),
                    onDismiss = { pending = null }, onConfirm = { perform(LocalEdit.RENAME, base = it) })
            } else if (selected.size == 1 && file != null) {
                RenameFileDialog(file, warnAboutDocumentLink = false, onDismiss = { pending = null },
                    onConfirm = { perform(LocalEdit.RENAME, base = it) }, english = true)
            }
        }
        LocalEdit.DELETE -> AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text("Delete selected items?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("${selectedFolders.size} folders · ${selectedFiles.size} files selected")
                    if (selectedFolders.isNotEmpty()) {
                        selectedFolders.take(5).forEach { Text(it.relativePath, style = MaterialTheme.typography.bodySmall) }
                        if (selectedFolders.size > 5) Text("And ${selectedFolders.size - 5} more folders")
                        Text("Selected folders and ALL contents, including hidden files, will be permanently deleted.",
                            color = MaterialTheme.colorScheme.error)
                    }
                    Text("This cannot be undone. Download history will not be changed.")
                }
            },
            confirmButton = { Button(onClick = { perform(LocalEdit.DELETE) }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { pending = null }) { Text("Cancel") } },
        )
        LocalEdit.COPY, LocalEdit.MOVE -> DestinationFolderDialog(
            action = action,
            folders = folders,
            source = path,
            rootLabel = rootLabel,
            folderSources = selected.folders,
            hasFiles = selectedFiles.isNotEmpty(),
            onDismiss = { pending = null },
            onConfirm = { target -> perform(action, target = target) },
        )
        else -> Unit
    }
}

@Composable
private fun DestinationFolderDialog(
    action: LocalEdit,
    folders: List<LocalFolderFiles>,
    source: String,
    rootLabel: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
    folderSources: Set<String> = emptySet(),
    hasFiles: Boolean = true,
) {
    var path by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    fun navigate(next: String) { path = next; query = "" }
    fun up() { if (query.isNotBlank()) query = "" else navigate(browserParent(path)) }
    val children = browserFolders(folders.map { it.relativePath }, path, query)
        .filter { candidate -> folderSources.none { folderIsWithin(it, candidate) } }
    val valid = folders.singleOrNull { it.relativePath == path }?.directoryUri != null &&
        localSelectionDestinationAllowed(folderSources, hasFiles, source, path, action == LocalEdit.MOVE)
    AlertDialog(
        onDismissRequest = { if (path.isNotBlank() || query.isNotBlank()) up() else onDismiss() },
        title = { Text(if (action == LocalEdit.COPY) "Copy to" else "Move to") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FolderBrowserHeader(path, rootLabel, query, { query = it }, ::up, { navigate("") })
                LazyColumn(Modifier.fillMaxWidth().height(220.dp)) {
                    items(children, key = { it }) { folder ->
                        FolderBrowserRow(folder, query.isNotBlank()) { navigate(folder) }
                    }
                    if (children.isEmpty()) item { Text(if (query.isBlank()) "No subfolders." else "No matching folders.") }
                }
                if (!valid) Text("Choose a writable destination folder.")
                else Text("Destination: ${path.ifEmpty { rootLabel }}")
            }
        },
        confirmButton = {
            Button(onClick = { onConfirm(path) }, enabled = valid) {
                Text(if (action == LocalEdit.COPY) "Copy Here" else "Move Here")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}


@Composable
private fun FolderRenameDialog(name: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var value by remember(name) { mutableStateOf(name) }
    val valid = validNewDownloadFolderName(value) && value != name
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Rename folder") },
        text = {
            OutlinedTextField(value, { value = it }, singleLine = true,
                label = { Text("Folder name") }, isError = value.isNotEmpty() && !validNewDownloadFolderName(value))
        },
        confirmButton = { Button(onClick = { onConfirm(value) }, enabled = valid) { Text("Rename") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

