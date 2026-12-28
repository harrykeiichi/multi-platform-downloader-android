package com.local.multiplatformdownloader.feature.tasks

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.local.multiplatformdownloader.core.compat.ProductIdentity
import com.local.multiplatformdownloader.core.storage.FolderScanAccess
import com.local.multiplatformdownloader.core.storage.LocalFilesIndex
import com.local.multiplatformdownloader.core.storage.StorageInspector
import com.local.multiplatformdownloader.core.storage.downloadFolderRootKey
import com.local.multiplatformdownloader.feature.home.MainViewModel
import kotlinx.coroutines.CancellationException

@Composable
internal fun LocalFilesScreen(
    customTreeUri: String?,
    settingsLoaded: Boolean,
    viewModel: MainViewModel,
    requestAllFilesAccess: () -> Unit,
    chooseFolder: () -> Unit,
) {
    val rootKey = downloadFolderRootKey(customTreeUri)
    var snapshot by remember(rootKey) { mutableStateOf<LocalFilesIndex?>(null) }
    var loading by remember(rootKey) { mutableStateOf(true) }
    var refresh by remember(rootKey) { mutableStateOf(0) }
    var selectedFolder by remember(rootKey) { mutableStateOf<String?>(null) }
    var folderRemoved by remember(rootKey) { mutableStateOf(false) }

    // 初次進入、根目錄有改動或撳 Refresh，先重新從真實儲存空間建立清單。
    // 刷新期間唔保留舊結果，避免將已刪除或搬走嘅內容當成仍然存在。
    LaunchedEffect(rootKey, settingsLoaded, refresh) {
        if (!settingsLoaded) return@LaunchedEffect
        loading = true
        snapshot = null
        folderRemoved = false
        try {
            val scanned = viewModel.scanLocalFiles(customTreeUri)
            if (scanned.rootKey != rootKey) return@LaunchedEffect
            snapshot = scanned
            if (selectedFolder != null && scanned.folders.none { it.relativePath == selectedFolder }) {
                selectedFolder = null
                folderRemoved = scanned.access != FolderScanAccess.UNAVAILABLE
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            snapshot = LocalFilesIndex(rootKey, FolderScanAccess.UNAVAILABLE)
            selectedFolder = null
        } finally {
            loading = false
        }
    }

    val current = snapshot
    val selected = current?.folders?.firstOrNull { it.relativePath == selectedFolder }
    BackHandler(enabled = selectedFolder != null) { selectedFolder = null }
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (selectedFolder != null) {
                IconButton(onClick = { selectedFolder = null }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back to folders")
                }
            }
            Column(Modifier.weight(1f)) {
                Text(
                    selectedFolder?.ifEmpty { "Download root" } ?: "Folders",
                    style = MaterialTheme.typography.titleMedium,
                )
                if (selectedFolder == null) Text(
                    if (customTreeUri == null) "Download/${ProductIdentity.DEFAULT_DOWNLOAD_DIRECTORY}"
                    else "Selected download folder",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TextButton(onClick = { refresh++ }, enabled = settingsLoaded && !loading) {
                Icon(Icons.Default.Refresh, contentDescription = null)
                Text("Refresh")
            }
        }

        when {
            loading || !settingsLoaded -> Column(
                Modifier.fillMaxWidth().padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                CircularProgressIndicator()
                Text("Scanning folders...")
            }
            current == null || current.access == FolderScanAccess.UNAVAILABLE -> Column(Modifier.padding(16.dp)) {
                Text("Download folder is unavailable. Check access and refresh.")
                if (customTreeUri == null && !StorageInspector.hasAllFilesAccess()) {
                    TextButton(onClick = requestAllFilesAccess) { Text("Grant all files access") }
                } else {
                    TextButton(onClick = chooseFolder) { Text("Choose download folder") }
                }
            }
            else -> {
                val partial = current.access == FolderScanAccess.PARTIAL
                if (partial) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
                        Text(
                            "Partial access. Some folders or files cannot be verified and may be missing.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                        if (customTreeUri == null && !StorageInspector.hasAllFilesAccess()) {
                            TextButton(onClick = requestAllFilesAccess) { Text("Grant all files access") }
                        }
                    }
                }
                if (folderRemoved) {
                    Text("The previously selected folder is no longer visible.",
                        Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall)
                }
                val prefix = if (partial) "Visible: " else ""
                Text(
                    if (selected != null) "${prefix}${selected.files.size} files"
                    else "$prefix${current.folders.size} folders · ${current.fileCount} files",
                    Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    style = MaterialTheme.typography.bodyMedium,
                )
                HorizontalDivider()
                if (selected != null) {
                    LazyColumn(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) {
                        items(selected.files, key = { it.id }) { file ->
                            Text(file.name, Modifier.fillMaxWidth().padding(vertical = 10.dp))
                            HorizontalDivider()
                        }
                        if (selected.files.isEmpty()) item { Text("No files in this folder.") }
                    }
                } else {
                    LazyColumn(contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)) {
                        items(current.folders, key = { it.relativePath }) { folder ->
                            Row(
                                Modifier.fillMaxWidth().clickable {
                                    selectedFolder = folder.relativePath
                                    folderRemoved = false
                                }.padding(vertical = 12.dp, horizontal = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(Icons.Default.Folder, contentDescription = null)
                                Column(Modifier.weight(1f)) {
                                    Text(folder.relativePath.ifEmpty { "Download root" })
                                    Text("${folder.files.size} files in this folder",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            HorizontalDivider()
                        }
                        if (current.folders.isEmpty()) item { Text("No visible folders or files found.") }
                    }
                }
            }
        }
    }
}
