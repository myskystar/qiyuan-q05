package com.qiyuanq05.helper.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.SendToMobile
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.InstallMobile
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.WifiTethering
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.qiyuanq05.helper.model.AudioCategoryCatalog
import com.qiyuanq05.helper.model.InstallerUiState
import com.qiyuanq05.helper.model.PushContentMode
import com.qiyuanq05.helper.ui.theme.LocalAppleColors
import com.qiyuanq05.helper.viewmodel.InstallerViewModel

/**
 * Unified Apple-HIG wireless push card on Home screen:
 * - Clean 2-way toggle: [推送应用 | 推送音效]
 * - Single smart push button (auto-detects same LAN first, seamlessly launches QR/P2P if not on same LAN)
 * - No cluttered subtitle or duplicate two-button confusion.
 */
@Composable
fun WirelessPushAndClipboardCard(
    state: InstallerUiState,
    onSelectPushMode: (PushContentMode) -> Unit,
    onPickApkClick: () -> Unit,
    onOpenAudioCategoryPicker: () -> Unit,
    onPickAudioClick: () -> Unit,
    onSmartPushClick: () -> Unit,
    onCancelPushClick: () -> Unit
) {
    val colors = LocalAppleColors.current
    val lanCube = state.discoveredCubeLan.firstOrNull()
    val qrTarget = state.scannedPushTarget
    val isBusy = state.isPushingApkOverLan || state.isInstalling || state.isLoadingAudio
    val selectedCategory = remember(state.selectedAudioCategoryId) {
        AudioCategoryCatalog.findById(state.selectedAudioCategoryId)
    }

    InsetGroupedCard {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Header row (no verbose LAN/P2P subtitle)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(
                            if (qrTarget != null || lanCube != null) colors.accentSoftBg
                            else colors.tertiarySurface
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.WifiTethering,
                        contentDescription = null,
                        tint = if (qrTarget != null || lanCube != null) colors.accentOnSurfaceText else colors.labelSecondary,
                        modifier = Modifier.size(19.dp)
                    )
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = if (state.pushContentMode == PushContentMode.APK) {
                            "无线推送APK软件至启源魔方"
                        } else {
                            "无线推送自定义音效至启源魔方"
                        },
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.labelPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (lanCube != null || qrTarget != null) {
                        Text(
                            text = when {
                                lanCube != null -> "同网已就绪：${lanCube.carModel} (${lanCube.host})"
                                qrTarget != null && qrTarget.hasP2p -> "已扫码绑定：${qrTarget.p2pSsid}"
                                else -> "已就绪：${qrTarget?.lanIp.orEmpty()}"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.signalGreen,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            // Segmented mode selector: [推送应用 | 推送音效]
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(11.dp))
                    .background(colors.tertiarySurface)
                    .padding(3.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                PushContentMode.entries.forEach { mode ->
                    val selected = state.pushContentMode == mode
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(9.dp))
                            .background(if (selected) colors.cardBackground else Color.Transparent)
                            .clickable(enabled = !state.isPushingApkOverLan) { onSelectPushMode(mode) }
                            .padding(vertical = 8.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = if (mode == PushContentMode.APK) Icons.Rounded.InstallMobile else Icons.Rounded.MusicNote,
                            contentDescription = null,
                            tint = if (selected) colors.accentOnSurfaceText else colors.labelSecondary,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = mode.label,
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                            ),
                            color = if (selected) colors.accentOnSurfaceText else colors.labelSecondary,
                            maxLines = 1
                        )
                    }
                }
            }

            // Mode-specific compact picker rows
            if (state.pushContentMode == PushContentMode.AUDIO) {
                // Row 1: Target Audio Category (e.g., 行人提醒 / 主驾车门 / ...)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(colors.tertiarySurface)
                        .clickable(enabled = !isBusy, onClick = onOpenAudioCategoryPicker)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.FolderOpen,
                        contentDescription = null,
                        tint = colors.accentOnSurfaceText,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "推送分类：${selectedCategory.group} · ${selectedCategory.title}",
                            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.labelPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "目标目录：${selectedCategory.displayFolderPath}",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.labelSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Icon(
                        imageVector = Icons.Rounded.ChevronRight,
                        contentDescription = "切换分类",
                        tint = colors.labelTertiary,
                        modifier = Modifier.size(18.dp)
                    )
                }

                // Row 2: Pick local audio file
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(colors.tertiarySurface)
                        .clickable(enabled = !isBusy, onClick = onPickAudioClick)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (state.isLoadingAudio) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(17.dp),
                            strokeWidth = 2.dp,
                            color = colors.accent
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.AudioFile,
                            contentDescription = null,
                            tint = if (state.selectedAudio != null) colors.signalGreen else colors.labelSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        val audio = state.selectedAudio
                        Text(
                            text = audio?.fileName ?: "点击选择音频文件（MP3 / WAV / OGG / FLAC）",
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontWeight = if (audio != null) FontWeight.SemiBold else FontWeight.Normal
                            ),
                            color = if (audio != null) colors.labelPrimary else colors.labelSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (audio != null) {
                            Text(
                                text = InstallerViewModel.formatBytes(audio.sizeBytes),
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.labelSecondary
                            )
                        }
                    }
                    Text(
                        text = if (state.selectedAudio != null) "更换" else "选择",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.accentOnSurfaceText
                    )
                }
            } else {
                // Compact APK target summary row for quick push
                val apk = state.selectedApk
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(colors.tertiarySurface)
                        .clickable(enabled = !isBusy, onClick = onPickApkClick)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.InstallMobile,
                        contentDescription = null,
                        tint = if (apk != null) colors.accentOnSurfaceText else colors.labelSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (apk != null) {
                            "${apk.appLabel}（${InstallerViewModel.formatBytes(apk.fileSizeBytes)}）"
                        } else {
                            "点击选择要推送的 APK 软件包"
                        },
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontWeight = if (apk != null) FontWeight.SemiBold else FontWeight.Normal
                        ),
                        color = if (apk != null) colors.labelPrimary else colors.labelSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = if (apk != null) "更换" else "选择",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.accentOnSurfaceText
                    )
                }
            }

            if (state.isPushingApkOverLan) {
                val progress = state.cubePushProgress ?: 0f
                LinearProgressIndicator(
                    progress = { progress.coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(3.dp)),
                    color = colors.accent,
                    trackColor = colors.tertiarySurface
                )
            }

            if (!state.cubeLanActionStatus.isNullOrBlank()) {
                Text(
                    text = state.cubeLanActionStatus,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (state.cubeLanActionIsError) colors.signalRed else colors.accentOnSurfaceText
                )
            }

            // Single unified auto-routing push button (no duplicate 2-button box!)
            if (state.isPushingApkOverLan) {
                Button(
                    onClick = onCancelPushClick,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.signalRedSoftBg,
                        contentColor = colors.signalRed
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(44.dp)
                ) {
                    Text("取消推送并释放通道", style = MaterialTheme.typography.labelLarge)
                }
            } else {
                Button(
                    onClick = onSmartPushClick,
                    enabled = !isBusy,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.accent,
                        contentColor = Color.White,
                        disabledContainerColor = colors.tertiarySurface,
                        disabledContentColor = colors.labelTertiary
                    ),
                    contentPadding = PaddingValues(horizontal = 14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(44.dp)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.SendToMobile,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = if (state.pushContentMode == PushContentMode.APK) {
                            "推送应用至启源魔方"
                        } else {
                            "推送音效至「${selectedCategory.title}」"
                        },
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

/**
 * Searchable grouped category picker for wireless audio push (mirrors all 29 folders in `/sdcard/音效/`).
 */
@Composable
fun AudioCategoryPickerDialog(
    selectedCategoryId: String,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = LocalAppleColors.current
    var query by remember { mutableStateOf("") }

    val filtered = remember(query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) AudioCategoryCatalog.CATEGORIES
        else AudioCategoryCatalog.CATEGORIES.filter {
            it.title.lowercase().contains(q) ||
                it.group.lowercase().contains(q) ||
                it.relPath.lowercase().contains(q)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.cardBackground,
        title = {
            Text(
                text = "选择音效推送目标分类",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = colors.labelPrimary,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    placeholder = { Text("搜索", style = MaterialTheme.typography.bodySmall) },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    trailingIcon = {
                        if (query.isNotEmpty()) {
                            IconButton(onClick = { query = "" }) {
                                Icon(Icons.Rounded.Close, contentDescription = "清空", modifier = Modifier.size(16.dp))
                            }
                        }
                    },
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = colors.accent,
                        unfocusedBorderColor = colors.separator,
                        focusedContainerColor = colors.tertiarySurface,
                        unfocusedContainerColor = colors.tertiarySurface
                    )
                )

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val groups = AudioCategoryCatalog.GROUPS.filter { g -> filtered.any { it.group == g } }
                    groups.forEach { groupName ->
                        item(key = "hdr_$groupName") {
                            Text(
                                text = groupName,
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = colors.accentOnSurfaceText,
                                modifier = Modifier.padding(top = 6.dp, bottom = 2.dp, start = 2.dp)
                            )
                        }
                        val groupItems = filtered.filter { it.group == groupName }
                        items(groupItems, key = { it.id }) { spec ->
                            val isSelected = spec.id == selectedCategoryId
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (isSelected) colors.accentSoftBg else colors.tertiarySurface)
                                    .clickable { onSelect(spec.id) }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                    Text(
                                        text = spec.title,
                                        style = MaterialTheme.typography.bodyMedium.copy(
                                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                                        ),
                                        color = if (isSelected) colors.accentOnSurfaceText else colors.labelPrimary
                                    )
                                    Text(
                                        text = spec.displayFolderPath,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.labelSecondary
                                    )
                                }
                                if (isSelected) {
                                    Icon(
                                        imageVector = Icons.Rounded.Check,
                                        contentDescription = "已选",
                                        tint = colors.accentOnSurfaceText,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("取消", color = colors.labelSecondary, style = MaterialTheme.typography.labelLarge)
            }
        }
    )
}
