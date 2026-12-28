package com.local.multiplatformdownloader.feature.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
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
import com.local.multiplatformdownloader.core.model.ParseResult
import com.local.multiplatformdownloader.core.storage.FolderScanAccess
import com.local.multiplatformdownloader.core.storage.OtherFolderSelection
import com.local.multiplatformdownloader.core.storage.StorageInspector
import com.local.multiplatformdownloader.core.storage.downloadFolderRootKey
import com.local.multiplatformdownloader.core.storage.validNewDownloadFolderName
import com.local.multiplatformdownloader.feature.creator.AuthorFolderOptions
import kotlinx.coroutines.CancellationException

@Composable
internal fun ManualAuthorFolderDialog(
    result: ParseResult,
    customTreeUri: String?,
    initialSelection: OtherFolderSelection?,
    scanFolders: suspend () -> AuthorFolderOptions,
    onSelect: (OtherFolderSelection) -> Unit,
    onDismiss: () -> Unit,
) {
    val rootKey = downloadFolderRootKey(customTreeUri)
    var options by remember(result, rootKey) { mutableStateOf<AuthorFolderOptions?>(null) }
    var loading by remember(result, rootKey) { mutableStateOf(true) }
    var failed by remember(result, rootKey) { mutableStateOf(false) }
    var refresh by remember(result, rootKey) { mutableStateOf(0) }
    var query by remember(result, rootKey) { mutableStateOf("") }
    var selected by remember(result, rootKey) {
        mutableStateOf(initialSelection?.takeIf { it.rootKey == rootKey })
    }
    var newName by remember(result, rootKey) {
        mutableStateOf(selected?.takeIf { it.createNew }?.relativePath.orEmpty())
    }
    // 只喺開啟其他資料夾對話框或撳 Refresh 時先掃描，Settings 唔會載入資料夾清單。
    LaunchedEffect(result, rootKey, refresh) {
        loading = true
        failed = false
        try {
            val loaded = scanFolders()
            check(loaded.scan.rootKey == rootKey)
            options = loaded
            if (selected?.createNew == false && loaded.scan.folders.none { it.relativePath == selected?.relativePath && it.writable }) {
                selected = null
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            options = null
            failed = true
        } finally {
            loading = false
        }
    }

    val scan = options?.scan
    val writable = scan?.folders.orEmpty().filter { it.writable }
    val knownPaths = options?.knownAuthorFolders.orEmpty().map { it.relativePath }.toSet()
    val matches = writable.filter { it.relativePath.contains(query.trim(), ignoreCase = true) }
    val canCreate = scan != null && scan.access != FolderScanAccess.UNAVAILABLE &&
        (customTreeUri != null || StorageInspector.hasAllFilesAccess())
    val nameAvailable = validNewDownloadFolderName(newName) &&
        scan?.folders.orEmpty().none { it.relativePath.equals(newName, ignoreCase = true) }
    val choice = selected
    val canConfirm = !loading && !failed && scan != null && scan.access != FolderScanAccess.UNAVAILABLE &&
        choice != null && if (choice.createNew) canCreate && nameAvailable && choice.relativePath == newName
        else writable.any { it.relativePath == choice.relativePath }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Other Folder") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        modifier = Modifier.weight(1f),
                        label = { Text("Search folders") },
                        singleLine = true,
                    )
                    TextButton(onClick = { refresh++ }, enabled = !loading) { Text("Refresh") }
                }
                when {
                    loading -> CircularProgressIndicator()
                    failed || scan?.access == FolderScanAccess.UNAVAILABLE -> Text("Folder access is unavailable. Check permissions and refresh.")
                    scan?.access == FolderScanAccess.PARTIAL -> Text(
                        "Partial access: empty or unindexed folders may be missing. Grant folder or all files access to see more.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                LazyColumn(
                    Modifier.fillMaxWidth().height(200.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    items(matches, key = { it.relativePath }) { entry ->
                        val isSelected = choice != null && !choice.createNew && choice.relativePath == entry.relativePath
                        Row(
                            Modifier.fillMaxWidth().selectable(isSelected, enabled = !loading && !failed) {
                                selected = OtherFolderSelection(rootKey, entry.relativePath)
                            }.padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = isSelected, onClick = null, enabled = !loading && !failed)
                            Column {
                                Text(entry.relativePath)
                                if (entry.relativePath in knownPaths) {
                                    Text("Associated with this author", color = MaterialTheme.colorScheme.primary,
                                        style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                    if (matches.isEmpty() && !loading && !failed) {
                        item { Text("No matching writable folders.") }
                    }
                }
                if (canCreate) {
                    TextButton(onClick = {
                        selected = OtherFolderSelection(rootKey, newName, createNew = true)
                    }, enabled = !loading && !failed) { Text("Create New Folder") }
                    if (choice?.createNew == true) {
                        OutlinedTextField(
                            value = newName,
                            onValueChange = {
                                newName = it
                                selected = OtherFolderSelection(rootKey, it, createNew = true)
                            },
                            label = { Text("New folder name") },
                            singleLine = true,
                            isError = newName.isNotEmpty() && !nameAvailable,
                            supportingText = { Text("Created under the current download root when you confirm the download.") },
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = { choice?.let(onSelect) }, enabled = canConfirm) { Text("Select") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
