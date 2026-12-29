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
import androidx.compose.ui.unit.dp
import coil.ImageLoader
import coil.decode.VideoFrameDecoder
import com.local.multiplatformdownloader.core.compat.ProductIdentity
import com.local.multiplatformdownloader.core.storage.*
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
    val rootKey = downloadFolderRootKey(customTreeUri)
    val rootLabel = if (customTreeUri == null) ProductIdentity.DEFAULT_DOWNLOAD_DIRECTORY else "Download root"
    var snapshot by remember(rootKey) { mutableStateOf<LocalFilesIndex?>(null) }
    var loading by remember(rootKey) { mutableStateOf(true) }
    var refresh by remember(rootKey) { mutableStateOf(0) }
    var path by rememberSaveable(rootKey) { mutableStateOf("") }
    var query by rememberSaveable(rootKey) { mutableStateOf("") }
    var selected by remember(rootKey) { mutableStateOf(emptySet<String>()) }
    var preview by remember(rootKey) { mutableStateOf<ManagedFileItem?>(null) }
    var rename by remember(rootKey) { mutableStateOf<ManagedFileItem?>(null) }
    var pending by remember(rootKey) { mutableStateOf<LocalEdit?>(null) }
    var folderSelection by remember(rootKey) { mutableStateOf<LocalFolderSelection?>(null) }
    var folderAction by remember(rootKey) { mutableStateOf<LocalEdit?>(null) }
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
        selected = emptySet()
        folderSelection = null
        folderAction = null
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
    val selectedFiles = files.filter { it.id in selected }
    val selectionMode = selected.isNotEmpty()
    val canWrite = localCanWrite(context, customTreeUri) &&
        folders.singleOrNull { it.relativePath == path }?.directoryUri != null
    fun navigate(next: String) {
        path = next
        query = ""
        selected = emptySet()
    }
    fun up() {
        when {
            selectionMode -> selected = emptySet()
            query.isNotBlank() -> query = ""
            else -> navigate(browserParent(path))
        }
    }
    BackHandler(enabled = busy || selectionMode || path.isNotBlank() || query.isNotBlank()) {
        if (!busy) up()
    }
    fun perform(action: LocalEdit, base: String = "", target: String = "") {
        if (busy || loading || !canWrite || selectedFiles.isEmpty()) return
        val targets = selectedFiles.toList()
        val sourcePath = path
        busy = true
        status = ""
        scope.launch {
            try {
                status = operations.edit(customTreeUri, sourcePath, targets, action, base, target)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                status = "File operation failed. Check access and refresh."
            } finally {
                busy = false
                selected = emptySet()
                refresh++
            }
        }
    }

    fun closeFolderMenu() {
        folderSelection = null
        folderAction = null
    }
    fun performFolder(action: LocalEdit, name: String = "", target: String = "") {
        val choice = folderSelection ?: return
        if (busy || loading || !localCanWrite(context, customTreeUri)) return
        closeFolderMenu()
        busy = true
        status = ""
        scope.launch {
            try {
                status = folderOperations.edit(customTreeUri, choice, action, name, target)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                status = "Folder operation failed. Refresh to check."
            } finally {
                busy = false
                refresh++
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        if (selectionMode) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { selected = emptySet() }, enabled = !busy) { Text("Cancel") }
                Text("${selected.size} selected", Modifier.weight(1f))
                TextButton(onClick = {
                    selected = if (selected.size == files.size) emptySet() else files.map { it.id }.toSet()
                }, enabled = !busy) { Text(if (selected.size == files.size) "Clear All" else "Select All") }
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
                val folderPaths = folders.map { it.relativePath }
                val children = browserFolders(folderPaths, path, query)
                val subfolderCounts = remember(folders) { browserSubfolderCounts(folderPaths) }
                val fileCounts = remember(folders) { folders.associate { it.relativePath to it.files.size } }
                // 搜尋只搵資料夾；進入結果後再顯示該層檔案。
                val visibleFiles = if (query.isBlank()) files else emptyList()
                Text("${children.size} folders · ${visibleFiles.size} files",
                    Modifier.padding(horizontal = 12.dp, vertical = 6.dp), style = MaterialTheme.typography.bodySmall)
                LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(horizontal = 12.dp)) {
                    if (!selectionMode) items(children, key = { "dir:$it" }) { folder ->
                        val count = fileCounts[folder] ?: 0
                        val subfolders = subfolderCounts[folder] ?: 0
                        val folderLabel = if (subfolders == 1) "subfolder" else "subfolders"
                        val fileLabel = if (count == 1) "file" else "files"
                        FolderBrowserRow(folder, query.isNotBlank(),
                            "$subfolders $folderLabel · $count $fileLabel", enabled = !busy,
                            onLongClick = {
                                val chosen = folders.singleOrNull { it.relativePath == folder }
                                if (!localCanWrite(context, customTreeUri) || chosen?.directoryUri == null) {
                                    status = "Write access is required to manage this folder."
                                } else {
                                    // 保存精確選取對象及當時可見嘅子樹，操作前再重新核對。
                                    folderSelection = LocalFolderSelection(chosen,
                                        folders.filter { folderIsWithin(folder, it.relativePath) })
                                    folderAction = null
                                }
                            },
                        ) { navigate(folder) }
                    }
                    items(visibleFiles, key = { "file:${it.id}" }) { file ->
                        val item = requireNotNull(file.asManagedItem())
                        ManagedFileRow(item, imageLoader, file.id in selected, selectionMode, !busy,
                            onClick = {
                                if (selectionMode) selected = if (file.id in selected) selected - file.id else selected + file.id
                                else preview = item
                            },
                            onLongClick = { selected = selected + file.id },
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
                renameEnabled = selectedFiles.size == 1,
                onShare = {
                    if (!shareLocalFiles(context, selectedFiles.mapNotNull { it.asManagedItem() })) {
                        status = "Could not share selected files. Select compatible file types."
                    }
                },
                onRename = { rename = selectedFiles.singleOrNull()?.asManagedItem() },
                onCopy = { pending = LocalEdit.COPY },
                onMove = { pending = LocalEdit.MOVE },
                onDelete = { pending = LocalEdit.DELETE },
                english = true,
                writeEnabled = canWrite,
            )
        }
    }
    preview?.let { item -> LocalFilePreview(item) { preview = null } }
    rename?.let { item ->
        RenameFileDialog(item, warnAboutDocumentLink = false, onDismiss = { rename = null },
            onConfirm = { base -> rename = null; perform(LocalEdit.RENAME, base = base) }, english = true)
    }
    when (val action = pending) {
        LocalEdit.DELETE -> AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text("Delete selected files?") },
            text = { Text("Permanently delete ${selectedFiles.size} files? Download history is not removed.") },
            confirmButton = { Button(onClick = { pending = null; perform(LocalEdit.DELETE) }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { pending = null }) { Text("Cancel") } },
        )
        LocalEdit.COPY, LocalEdit.MOVE -> DestinationFolderDialog(
            action = action,
            folders = folders,
            source = path,
            rootLabel = rootLabel,
            onDismiss = { pending = null },
            onConfirm = { target -> pending = null; perform(action, target = target) },
        )
        else -> Unit
    }
    folderSelection?.let { choice ->
        val folder = choice.folder
        when (val action = folderAction) {
            null -> AlertDialog(
                onDismissRequest = ::closeFolderMenu,
                title = { Text(folder.relativePath.substringAfterLast('/')) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(folder.relativePath, style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = { folderAction = LocalEdit.RENAME }, modifier = Modifier.fillMaxWidth()) { Text("Rename") }
                        TextButton(onClick = { folderAction = LocalEdit.COPY }, modifier = Modifier.fillMaxWidth()) { Text("Copy") }
                        TextButton(onClick = { folderAction = LocalEdit.MOVE }, modifier = Modifier.fillMaxWidth()) { Text("Move") }
                        TextButton(onClick = { folderAction = LocalEdit.DELETE }, modifier = Modifier.fillMaxWidth()) {
                            Text("Delete", color = MaterialTheme.colorScheme.error)
                        }
                    }
                },
                confirmButton = {},
                dismissButton = { TextButton(onClick = ::closeFolderMenu) { Text("Cancel") } },
            )
            LocalEdit.RENAME -> FolderRenameDialog(folder.relativePath.substringAfterLast('/'),
                onDismiss = ::closeFolderMenu, onConfirm = { performFolder(LocalEdit.RENAME, name = it) })
            LocalEdit.COPY, LocalEdit.MOVE -> DestinationFolderDialog(
                action = action,
                folders = folders,
                source = browserParent(folder.relativePath),
                rootLabel = rootLabel,
                folderSource = folder.relativePath,
                onDismiss = ::closeFolderMenu,
                onConfirm = { performFolder(action, target = it) },
            )
            LocalEdit.DELETE -> AlertDialog(
                onDismissRequest = ::closeFolderMenu,
                title = { Text("Delete folder permanently?") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(folder.relativePath)
                        Text("${choice.subtree.size - 1} visible subfolders · ${choice.subtree.sumOf { it.files.size }} visible files")
                        Text("This deletes the folder and all its contents, including hidden files. This cannot be undone. Download history will not be changed.",
                            color = MaterialTheme.colorScheme.error)
                    }
                },
                confirmButton = { Button(onClick = { performFolder(LocalEdit.DELETE) }) { Text("Delete folder") } },
                dismissButton = { TextButton(onClick = ::closeFolderMenu) { Text("Cancel") } },
            )
        }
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
    folderSource: String? = null,
) {
    var path by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    fun navigate(next: String) { path = next; query = "" }
    fun up() { if (query.isNotBlank()) query = "" else navigate(browserParent(path)) }
    val children = browserFolders(folders.map { it.relativePath }, path, query)
        .filter { folderSource == null || !folderIsWithin(folderSource, it) }
    val valid = folders.singleOrNull { it.relativePath == path }?.directoryUri != null &&
        if (folderSource == null) !(action == LocalEdit.MOVE && path == source)
        else folderDestinationAllowed(folderSource, path, action == LocalEdit.MOVE)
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
