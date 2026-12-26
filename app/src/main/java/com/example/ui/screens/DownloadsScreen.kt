package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.SdStorage
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.ImageLoader
import com.example.R
import com.example.domain.download.DownloadPathOrganizer
import com.example.domain.model.CopyQueueItem
import com.example.domain.model.DownloadHistoryFilter
import com.example.domain.model.DownloadStatus
import com.example.domain.model.DownloadsSection
import com.example.domain.model.LiveDownloadMetrics
import com.example.domain.model.MediaFormatters
import com.example.domain.model.PortalDownloadItem
import com.example.domain.model.StorageSpaceInfo
import com.example.ui.MainUiState
import com.example.ui.OverwriteConflictDialogState
import com.example.ui.components.EmbyPosterThumbnail
import com.example.ui.components.MetadataPill
import com.example.ui.theme.JetBrainsMonoFontFamily

@Composable
fun DownloadsScreen(
    state: MainUiState,
    imageLoader: ImageLoader,
    onSelectSection: (DownloadsSection) -> Unit,
    onRefreshPortalDownloads: () -> Unit,
    onCancelPortalDownload: (Long) -> Unit,
    onRetryPortalDownload: (PortalDownloadItem) -> Unit,
    onRemovePortalDownload: (Long) -> Unit,
    onClearPortalDownloads: () -> Unit,
    onFolderPicked: (Uri) -> Unit,
    onResetDefaultFolder: () -> Unit,
    onRefreshStorageSpace: () -> Unit,
    onConcurrencyChange: (Int) -> Unit,
    onFilterChange: (DownloadHistoryFilter) -> Unit,
    onStartAllDownloads: () -> Unit,
    onPauseAllDownloads: () -> Unit,
    onPauseItem: (String) -> Unit,
    onResumeOrRetryItem: (CopyQueueItem) -> Unit,
    onCancelItem: (CopyQueueItem) -> Unit,
    onRemoveQueueItem: (String) -> Unit,
    onClearQueue: () -> Unit,
    onResolveOverwrite: (Boolean) -> Unit,
    onDismissOverwrite: () -> Unit
) {
    val context = LocalContext.current
    val folderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri: Uri? ->
        if (uri != null) {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            runCatching { context.contentResolver.takePersistableUriPermission(uri, flags) }
            onFolderPicked(uri)
        }
    }

    state.overwriteConflict?.let { conflict ->
        OverwriteConflictDialog(
            conflict = conflict,
            onOverwrite = { onResolveOverwrite(true) },
            onSkipExisting = { onResolveOverwrite(false) },
            onDismiss = onDismissOverwrite
        )
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // Section switcher: Android DownloadManager (Portal) | Emby Engine
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilterChip(
                selected = state.downloadsSection == DownloadsSection.PORTAL_MANAGER,
                onClick = { onSelectSection(DownloadsSection.PORTAL_MANAGER) },
                label = {
                    Text(
                        text = "${stringResource(R.string.downloads_section_portal)} (${state.portalDownloads.size})",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .testTag("downloads_section_portal_chip")
            )
            FilterChip(
                selected = state.downloadsSection == DownloadsSection.EMBY_ENGINE,
                onClick = { onSelectSection(DownloadsSection.EMBY_ENGINE) },
                label = {
                    Text(
                        text = "${stringResource(R.string.downloads_section_emby)} (${state.copyQueue.size})",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .testTag("downloads_section_emby_chip")
            )
        }

        if (state.downloadsSection == DownloadsSection.PORTAL_MANAGER) {
            Box(modifier = Modifier.weight(1f)) {
                PortalDownloadsList(
                    downloads = state.portalDownloads,
                    onRefreshStatuses = onRefreshPortalDownloads,
                    onCancelDownload = onCancelPortalDownload,
                    onRetryDownload = onRetryPortalDownload,
                    onRemoveDownload = onRemovePortalDownload,
                    onClearAll = onClearPortalDownloads
                )
            }
            return
        }

        val allItems = state.copyQueue
        val visibleItems = state.filteredDownloadHistory
        val completedCount = allItems.count { it.downloadStatus == DownloadStatus.COMPLETED }
        val activeCount = allItems.count {
            it.downloadStatus == DownloadStatus.DOWNLOADING ||
                it.downloadStatus == DownloadStatus.QUEUED ||
                it.downloadStatus == DownloadStatus.PREPARED
        }
        val pausedCount = allItems.count { it.downloadStatus == DownloadStatus.PAUSED }
        val failedCount = allItems.count {
            it.downloadStatus == DownloadStatus.FAILED || it.downloadStatus == DownloadStatus.CANCELED
        }
        val totalBytes = allItems.sumOf { it.effectiveTotalBytes }
        val completedBytes = allItems.filter { it.downloadStatus == DownloadStatus.COMPLETED }
            .sumOf { it.effectiveTotalBytes }

        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .testTag("downloads_screen_list"),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // 1. Storage Destination, Free Space & Parallel Concurrency Card
            item(key = "storage_card") {
            StorageAndConcurrencyCard(
                storageSpaceInfo = state.storageSpaceInfo,
                maxConcurrentDownloads = state.maxConcurrentDownloads,
                onPickFolder = { folderPickerLauncher.launch(null) },
                onResetDefault = onResetDefaultFolder,
                onRefreshSpace = onRefreshStorageSpace,
                onConcurrencyChange = onConcurrencyChange
            )
        }

        // 2. Global Controls & Totals Card
        if (allItems.isNotEmpty()) {
            item(key = "controls_card") {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("downloads_summary_card")
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "سجل وقائمة التنزيلات (${allItems.size} عنصر)",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "المكتمل: $completedCount (${MediaFormatters.formatFileSize(completedBytes)}) • الإجمالي: ${MediaFormatters.formatFileSize(totalBytes)}",
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                    color = MaterialTheme.colorScheme.secondary
                                )
                            }
                            TextButton(
                                onClick = onClearQueue,
                                modifier = Modifier.testTag("clear_queue_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.DeleteSweep,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                    tint = MaterialTheme.colorScheme.error
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = stringResource(R.string.action_clear_queue),
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = onStartAllDownloads,
                                enabled = allItems.any {
                                    it.downloadStatus != DownloadStatus.DOWNLOADING &&
                                        it.downloadStatus != DownloadStatus.QUEUED
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("start_all_downloads_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.PlayArrow,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(stringResource(R.string.action_start_downloads))
                            }

                            if (state.activeDownloadCount > 0) {
                                FilledTonalButton(
                                    onClick = onPauseAllDownloads,
                                    modifier = Modifier
                                        .height(48.dp)
                                        .testTag("pause_all_downloads_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Pause,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(stringResource(R.string.action_pause_all))
                                }
                            }
                        }
                    }
                }
            }

            // 3. History Status Filter Chips
            item(key = "history_filters") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = state.downloadHistoryFilter == DownloadHistoryFilter.ALL,
                        onClick = { onFilterChange(DownloadHistoryFilter.ALL) },
                        label = { Text("${stringResource(R.string.filter_all)} (${allItems.size})") },
                        modifier = Modifier.testTag("filter_downloads_all")
                    )
                    FilterChip(
                        selected = state.downloadHistoryFilter == DownloadHistoryFilter.ACTIVE,
                        onClick = { onFilterChange(DownloadHistoryFilter.ACTIVE) },
                        label = { Text("${stringResource(R.string.filter_active)} ($activeCount)") },
                        modifier = Modifier.testTag("filter_downloads_active")
                    )
                    FilterChip(
                        selected = state.downloadHistoryFilter == DownloadHistoryFilter.PAUSED,
                        onClick = { onFilterChange(DownloadHistoryFilter.PAUSED) },
                        label = { Text("${stringResource(R.string.filter_paused)} ($pausedCount)") },
                        modifier = Modifier.testTag("filter_downloads_paused")
                    )
                    FilterChip(
                        selected = state.downloadHistoryFilter == DownloadHistoryFilter.COMPLETED,
                        onClick = { onFilterChange(DownloadHistoryFilter.COMPLETED) },
                        label = { Text("${stringResource(R.string.filter_completed)} ($completedCount)") },
                        modifier = Modifier.testTag("filter_downloads_completed")
                    )
                    FilterChip(
                        selected = state.downloadHistoryFilter == DownloadHistoryFilter.FAILED,
                        onClick = { onFilterChange(DownloadHistoryFilter.FAILED) },
                        label = { Text("${stringResource(R.string.filter_failed)} ($failedCount)") },
                        modifier = Modifier.testTag("filter_downloads_failed")
                    )
                }
            }
        }

        // 4. Empty state OR Download History Items
        if (allItems.isEmpty()) {
            item(key = "empty_queue") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 44.dp, horizontal = 16.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            imageVector = Icons.Filled.DownloadDone,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                            modifier = Modifier.size(56.dp)
                        )
                        Spacer(modifier = Modifier.height(14.dp))
                        Text(
                            text = stringResource(R.string.empty_queue_title),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = stringResource(R.string.empty_queue_subtitle),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        } else if (visibleItems.isEmpty()) {
            item(key = "empty_filter") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 36.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "لا توجد عناصر ضمن هذا التصنيف حالياً.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            items(items = visibleItems, key = { it.embyItemId }) { item ->
                DownloadHistoryItemCard(
                    item = item,
                    liveMetrics = state.liveDownloadMetrics[item.embyItemId],
                    imageLoader = imageLoader,
                    onPause = { onPauseItem(item.embyItemId) },
                    onResumeOrRetry = { onResumeOrRetryItem(item) },
                    onCancel = { onCancelItem(item) },
                    onRemove = { onRemoveQueueItem(item.embyItemId) }
                )
            }
        }
        }
    }
}

@Composable
private fun StorageAndConcurrencyCard(
    storageSpaceInfo: StorageSpaceInfo?,
    maxConcurrentDownloads: Int,
    onPickFolder: () -> Unit,
    onResetDefault: () -> Unit,
    onRefreshSpace: () -> Unit,
    onConcurrencyChange: (Int) -> Unit
) {
    val usedFraction = if (storageSpaceInfo != null && storageSpaceInfo.totalBytes > 0L) {
        val used = (storageSpaceInfo.totalBytes - storageSpaceInfo.availableBytes).coerceAtLeast(0L)
        (used.toFloat() / storageSpaceInfo.totalBytes.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("storage_destination_card")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Filled.SdStorage,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Column {
                        Text(
                            text = stringResource(R.string.label_storage_destination),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = storageSpaceInfo?.displayPath ?: "ذاكرة الجهاز / EstirahaLibrary",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                IconButton(
                    onClick = onRefreshSpace,
                    modifier = Modifier.testTag("refresh_storage_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Refresh,
                        contentDescription = stringResource(R.string.cd_refresh_storage),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (storageSpaceInfo != null && storageSpaceInfo.totalBytes > 0L) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    LinearProgressIndicator(
                        progress = { usedFraction },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp),
                        color = if (usedFraction > 0.9f) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.secondary,
                        trackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        strokeCap = StrokeCap.Round
                    )
                    Text(
                        text = "المساحة المتوفرة: ${MediaFormatters.formatFileSize(storageSpaceInfo.availableBytes)} من ${MediaFormatters.formatFileSize(storageSpaceInfo.totalBytes)}",
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                        color = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.testTag("storage_free_space_text")
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(
                    onClick = onPickFolder,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("pick_storage_folder_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.FolderOpen,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.action_choose_storage),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (storageSpaceInfo?.isExternalSaf == true) {
                    TextButton(
                        onClick = onResetDefault,
                        modifier = Modifier.testTag("reset_default_storage_button")
                    ) {
                        Text(stringResource(R.string.action_default_storage))
                    }
                }
            }

            // Concurrency Stepper (1..6)
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                shape = MaterialTheme.shapes.small,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "${stringResource(R.string.label_parallel_downloads)} (متزامن)",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = { onConcurrencyChange(maxConcurrentDownloads - 1) },
                            enabled = maxConcurrentDownloads > 1,
                            modifier = Modifier.testTag("decrease_concurrency_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Remove,
                                contentDescription = stringResource(R.string.cd_decrease_concurrency)
                            )
                        }
                        Text(
                            text = maxConcurrentDownloads.toString(),
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontFamily = JetBrainsMonoFontFamily,
                                fontWeight = FontWeight.Bold
                            ),
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .padding(horizontal = 8.dp)
                                .testTag("concurrency_value_text")
                        )
                        IconButton(
                            onClick = { onConcurrencyChange(maxConcurrentDownloads + 1) },
                            enabled = maxConcurrentDownloads < 6,
                            modifier = Modifier.testTag("increase_concurrency_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Add,
                                contentDescription = stringResource(R.string.cd_increase_concurrency)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DownloadHistoryItemCard(
    item: CopyQueueItem,
    liveMetrics: LiveDownloadMetrics?,
    imageLoader: ImageLoader,
    onPause: () -> Unit,
    onResumeOrRetry: () -> Unit,
    onCancel: () -> Unit,
    onRemove: () -> Unit
) {
    val status = item.downloadStatus
    val downloadedBytes = liveMetrics?.downloadedBytes ?: item.downloadedBytes
    val totalBytes = liveMetrics?.totalBytes?.takeIf { it > 0L } ?: item.effectiveTotalBytes
    val fraction = when {
        status == DownloadStatus.COMPLETED -> 1f
        liveMetrics != null -> liveMetrics.progressFraction
        totalBytes > 0L -> (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
        else -> 0f
    }
    val percent = (fraction * 100f).toInt().coerceIn(0, 100)
    val displayPath = item.relativePath.ifBlank { DownloadPathOrganizer.organize(item).relativePath }

    val (statusLabel, statusBg, statusFg) = when (status) {
        DownloadStatus.COMPLETED -> Triple(
            stringResource(R.string.status_dl_completed),
            MaterialTheme.colorScheme.secondaryContainer,
            MaterialTheme.colorScheme.onSecondaryContainer
        )
        DownloadStatus.DOWNLOADING -> Triple(
            stringResource(R.string.status_dl_downloading),
            MaterialTheme.colorScheme.primaryContainer,
            MaterialTheme.colorScheme.onPrimaryContainer
        )
        DownloadStatus.QUEUED -> Triple(
            stringResource(R.string.status_dl_queued),
            MaterialTheme.colorScheme.tertiaryContainer,
            MaterialTheme.colorScheme.onTertiaryContainer
        )
        DownloadStatus.PAUSED -> Triple(
            stringResource(R.string.status_dl_paused),
            MaterialTheme.colorScheme.surfaceContainerHigh,
            MaterialTheme.colorScheme.primary
        )
        DownloadStatus.FAILED -> Triple(
            stringResource(R.string.status_dl_failed),
            MaterialTheme.colorScheme.errorContainer,
            MaterialTheme.colorScheme.onErrorContainer
        )
        DownloadStatus.CANCELED -> Triple(
            stringResource(R.string.status_dl_canceled),
            MaterialTheme.colorScheme.surfaceContainerHigh,
            MaterialTheme.colorScheme.onSurfaceVariant
        )
        DownloadStatus.PREPARED -> Triple(
            stringResource(R.string.status_dl_prepared),
            MaterialTheme.colorScheme.surfaceContainerHigh,
            MaterialTheme.colorScheme.onSurfaceVariant
        )
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        border = BorderStroke(
            width = 1.dp,
            color = if (status == DownloadStatus.DOWNLOADING) {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.7f)
            } else {
                MaterialTheme.colorScheme.outlineVariant
            }
        ),
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("queue_item_${item.embyItemId}")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                EmbyPosterThumbnail(
                    posterUrl = item.posterUrl,
                    imageLoader = imageLoader,
                    width = 50.dp,
                    height = 70.dp
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = item.title,
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Surface(
                            color = statusBg,
                            contentColor = statusFg,
                            shape = MaterialTheme.shapes.small
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                if (status == DownloadStatus.COMPLETED && item.verifiedIntegrity) {
                                    Icon(
                                        imageVector = Icons.Filled.Verified,
                                        contentDescription = null,
                                        modifier = Modifier.size(13.dp)
                                    )
                                }
                                Text(
                                    text = statusLabel,
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }
                        }
                    }

                    Text(
                        text = displayPath,
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.horizontalScroll(rememberScrollState())
                    ) {
                        if (item.isMovie) {
                            MetadataPill(text = "فيلم", mono = false)
                        } else {
                            MetadataPill(
                                text = MediaFormatters.formatEpisodeCode(item.seasonNumber, item.episodeNumber)
                            )
                        }
                        item.qualityLabel?.let { MetadataPill(text = it) }
                        val timestamp = MediaFormatters.formatTimestamp(item.completedAt ?: item.createdAt)
                        if (timestamp.isNotEmpty()) {
                            MetadataPill(text = timestamp)
                        }
                        if (liveMetrics?.supportsResume == true) {
                            MetadataPill(text = "Range ✓", highlighted = true)
                        }
                    }
                }
            }

            // Progress bar & telemetry (%, downloaded/total size, speed, ETA)
            if (status == DownloadStatus.DOWNLOADING || status == DownloadStatus.PAUSED || status == DownloadStatus.COMPLETED) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    LinearProgressIndicator(
                        progress = { fraction },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp),
                        color = if (status == DownloadStatus.COMPLETED) {
                            MaterialTheme.colorScheme.secondary
                        } else {
                            MaterialTheme.colorScheme.primary
                        },
                        trackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        strokeCap = StrokeCap.Round
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "$percent% • ${MediaFormatters.formatFileSize(downloadedBytes)} / ${MediaFormatters.formatFileSize(totalBytes)}",
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        if (status == DownloadStatus.DOWNLOADING && liveMetrics != null) {
                            Text(
                                text = "${MediaFormatters.formatSpeed(liveMetrics.speedBytesPerSec)} • ${MediaFormatters.formatEta(liveMetrics.etaSeconds)}",
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                color = MaterialTheme.colorScheme.primary
                            )
                        } else if (status == DownloadStatus.COMPLETED) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Filled.CheckCircle,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.secondary,
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = "تم التحقق من السلامة",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.secondary
                                )
                            }
                        }
                    }
                }
            }

            // Error details for FAILED items
            if (status == DownloadStatus.FAILED && !item.errorMessage.isNullOrBlank()) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.65f),
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Filled.ErrorOutline,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = item.errorMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                    }
                }
            }

            // Action buttons row (48.dp touch targets)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                when (status) {
                    DownloadStatus.DOWNLOADING, DownloadStatus.QUEUED -> {
                        TextButton(
                            onClick = onPause,
                            modifier = Modifier.testTag("pause_item_${item.embyItemId}")
                        ) {
                            Icon(Icons.Filled.Pause, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(stringResource(R.string.action_pause))
                        }
                        TextButton(
                            onClick = onCancel,
                            modifier = Modifier.testTag("cancel_item_${item.embyItemId}")
                        ) {
                            Icon(
                                Icons.Filled.Cancel,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                                tint = MaterialTheme.colorScheme.error
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(stringResource(R.string.action_cancel), color = MaterialTheme.colorScheme.error)
                        }
                    }

                    DownloadStatus.PAUSED -> {
                        TextButton(
                            onClick = onResumeOrRetry,
                            modifier = Modifier.testTag("resume_item_${item.embyItemId}")
                        ) {
                            Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(stringResource(R.string.action_resume))
                        }
                        TextButton(
                            onClick = onCancel,
                            modifier = Modifier.testTag("cancel_item_${item.embyItemId}")
                        ) {
                            Icon(
                                Icons.Filled.Cancel,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                                tint = MaterialTheme.colorScheme.error
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(stringResource(R.string.action_cancel), color = MaterialTheme.colorScheme.error)
                        }
                    }

                    DownloadStatus.FAILED, DownloadStatus.CANCELED -> {
                        TextButton(
                            onClick = onResumeOrRetry,
                            modifier = Modifier.testTag("retry_item_${item.embyItemId}")
                        ) {
                            Icon(Icons.Filled.RestartAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(stringResource(R.string.action_retry))
                        }
                        IconButton(
                            onClick = onRemove,
                            modifier = Modifier.testTag("remove_queue_item_${item.embyItemId}")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Delete,
                                contentDescription = stringResource(R.string.cd_remove_queue_item),
                                tint = MaterialTheme.colorScheme.error
                            )
                        }
                    }

                    DownloadStatus.PREPARED -> {
                        TextButton(
                            onClick = onResumeOrRetry,
                            modifier = Modifier.testTag("start_item_${item.embyItemId}")
                        ) {
                            Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(stringResource(R.string.action_start_downloads))
                        }
                        IconButton(
                            onClick = onRemove,
                            modifier = Modifier.testTag("remove_queue_item_${item.embyItemId}")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Delete,
                                contentDescription = stringResource(R.string.cd_remove_queue_item),
                                tint = MaterialTheme.colorScheme.error
                            )
                        }
                    }

                    DownloadStatus.COMPLETED -> {
                        IconButton(
                            onClick = onRemove,
                            modifier = Modifier.testTag("remove_queue_item_${item.embyItemId}")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Delete,
                                contentDescription = stringResource(R.string.cd_remove_queue_item),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun OverwriteConflictDialog(
    conflict: OverwriteConflictDialogState,
    onOverwrite: () -> Unit,
    onSkipExisting: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.overwrite_dialog_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringResource(R.string.overwrite_dialog_message),
                    style = MaterialTheme.typography.bodyMedium
                )
                conflict.conflictingItems.take(5).forEach { item ->
                    val path = DownloadPathOrganizer.organize(item).relativePath
                    Text(
                        text = "• $path",
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                if (conflict.conflictingItems.size > 5) {
                    Text(
                        text = "و ${conflict.conflictingItems.size - 5} ملفات أخرى…",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onOverwrite,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError
                ),
                modifier = Modifier.testTag("dialog_confirm_overwrite_button")
            ) {
                Text(stringResource(R.string.action_overwrite_existing))
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("dialog_cancel_overwrite_button")
                ) {
                    Text(stringResource(R.string.action_cancel))
                }
                FilledTonalButton(
                    onClick = onSkipExisting,
                    modifier = Modifier.testTag("dialog_skip_existing_button")
                ) {
                    Text(stringResource(R.string.action_skip_existing))
                }
            }
        }
    )
}
