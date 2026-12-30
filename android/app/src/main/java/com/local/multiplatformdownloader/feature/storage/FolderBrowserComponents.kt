package com.local.multiplatformdownloader.feature.storage

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import com.local.multiplatformdownloader.core.ui.selectionHapticFeedback
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

// 三個模式使用同一組導航、搜尋及資料夾列；實際確認/檔案操作由各畫面負責。
@Composable
internal fun FolderBrowserHeader(
    current: String,
    rootLabel: String,
    query: String,
    onQuery: (String) -> Unit,
    onUp: () -> Unit,
    onRoot: () -> Unit,
    onRefresh: (() -> Unit)? = null,
    enabled: Boolean = true,
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onUp, enabled = enabled && (current.isNotEmpty() || query.isNotEmpty())) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, "Up one folder")
        }
        Column(Modifier.weight(1f)) {
            TextButton(onClick = onRoot, enabled = enabled && (current.isNotEmpty() || query.isNotEmpty()),
                contentPadding = PaddingValues(0.dp)) {
                Text(rootLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (current.isNotEmpty()) Text(current, style = MaterialTheme.typography.bodySmall)
        }
        if (onRefresh != null) IconButton(onClick = onRefresh, enabled = enabled) {
            Icon(Icons.Default.Refresh, "Refresh")
        }
    }
    OutlinedTextField(
        value = query,
        onValueChange = onQuery,
        modifier = Modifier.fillMaxWidth(),
        label = { Text("Search folders") },
        singleLine = true,
        enabled = enabled,
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun FolderBrowserRow(
    path: String,
    search: Boolean,
    subtitle: String? = null,
    enabled: Boolean = true,
    onLongClick: (() -> Unit)? = null,
    selectionMode: Boolean = false,
    selected: Boolean = false,
    selectionEnabled: Boolean = true,
    onClick: () -> Unit,
) {
    val view = LocalView.current
    // 撳資料夾列或 Checkbox 都用同一個選取回饋，普通導航唔震。
    val selectOrOpen: () -> Unit = {
        if (selectionMode && selectionEnabled) view.selectionHapticFeedback()
        onClick()
    }
    val selectOnLongPress: (() -> Unit)? = onLongClick?.let { callback ->
        {
            if (selectionEnabled) view.selectionHapticFeedback(longPress = true)
            callback()
        }
    }
    Row(
        Modifier.fillMaxWidth().combinedClickable(
            enabled = enabled && (!selectionMode || selectionEnabled), onClick = selectOrOpen, onLongClick = selectOnLongPress,
            onClickLabel = if (selectionMode) "Toggle selection" else "Open folder",
            onLongClickLabel = if (onLongClick != null) "Manage folder" else null,
        )
            .padding(vertical = 14.dp, horizontal = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Default.Folder, null, tint = MaterialTheme.colorScheme.primary)
        Column(Modifier.weight(1f)) {
            Text(if (search) path else path.substringAfterLast('/'),
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (selectionMode) {
            Checkbox(checked = selected, onCheckedChange = { selectOrOpen() },
                enabled = enabled && selectionEnabled)
        } else Icon(Icons.Default.ChevronRight, null)
    }
    HorizontalDivider()
}


