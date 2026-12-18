package com.qiyuanq05.helper.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SystemUpdateAlt
import androidx.compose.material.icons.rounded.VoiceOverOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qiyuanq05.helper.adb.CarPermissionGrantManager
import com.qiyuanq05.helper.adb.CommandExecutionItem
import com.qiyuanq05.helper.adb.StatusCheckReport
import com.qiyuanq05.helper.model.InstallerUiState
import com.qiyuanq05.helper.ui.theme.LocalAppleColors
import com.qiyuanq05.helper.ui.theme.MonoTechnicalStyle

/**
 * Tab 4 — 「辅助功能」
 * Houses:
 *   1. 原车语音助手管理 (with popup checklist status modal)
 *   2. 系统更新禁用 (freezes desktop「升级更新」FOTA app, with popup checklist status modal)
 *   3. 蓝牙剪贴板 (default OFF; requests Bluetooth permission on toggle-ON before enabling)
 *   4. 车机存储体检与清理
 *   5. 执行结果 & 自定义 ADB 命令
 */
@Composable
fun AdbCommandTab(
    state: InstallerUiState,
    onDisableFactoryVoice: () -> Unit,
    onRestoreFactoryVoice: () -> Unit,
    onInspectFactoryVoice: () -> Unit,
    onDisableSystemUpdate: () -> Unit,
    onRestoreSystemUpdate: () -> Unit,
    onInspectSystemUpdate: () -> Unit,
    onDismissStatusCheckDialog: () -> Unit,
    onToggleBleClipboard: (Boolean) -> Unit,
    onInspectCarStorage: () -> Unit,
    onCleanCarStorage: () -> Unit,
    onCommandChange: (String) -> Unit,
    onRunCommand: () -> Unit,
    onClearResults: () -> Unit,
    onGoToConnect: () -> Unit
) {
    val colors = LocalAppleColors.current
    val clipboard = LocalClipboardManager.current
    val scrollState = rememberScrollState()
    val isBusy = state.isRunningPermissionGrant || state.isRunningCommand
    var copiedResult by remember { mutableStateOf(false) }
    var showDisableVoiceConfirm by remember { mutableStateOf(false) }
    var showDisableUpdateConfirm by remember { mutableStateOf(false) }
    var showCleanStorageConfirm by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
            .padding(horizontal = 16.dp)
            .padding(top = 10.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        // Clean Single-Row Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "辅助功能",
                style = MaterialTheme.typography.titleLarge.copy(fontSize = 23.sp, fontWeight = FontWeight.Bold),
                color = colors.labelPrimary,
                maxLines = 1,
                modifier = Modifier.weight(1f)
            )
        }

        // Dynamic health warning banner
        val healthWarning = state.connectionHealth.warningMessage
        if (state.isConnected && !healthWarning.isNullOrBlank()) {
            val isCritical = state.connectionHealth.hasLegacyVoiceCrashLoop
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp, bottom = 2.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (isCritical) colors.signalRedSoftBg else colors.signalAmberSoftBg)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.ErrorOutline,
                    contentDescription = null,
                    tint = if (isCritical) colors.signalRed else colors.signalAmber,
                    modifier = Modifier
                        .padding(top = 1.dp)
                        .size(18.dp)
                )
                Text(
                    text = healthWarning,
                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                    color = if (isCritical) colors.signalRed else colors.signalAmber,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // --------------------------------------------------------------------
        // Box 1: 原车语音助手管理
        // --------------------------------------------------------------------
        SectionHeader("原车语音助手管理")

        InsetGroupedCard {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "一键禁用原车语音核心、顶栏常驻语音提示及语音桥接服务，避免与启源魔方或车机互联语音唤醒冲突。不影响 CarLink / HiCar / CarPlay 语音键，可随时一键恢复。",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.labelSecondary
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = {
                            if (state.isConnected) showDisableVoiceConfirm = true else onGoToConnect()
                        },
                        enabled = !isBusy,
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colors.signalRed,
                            contentColor = Color.White,
                            disabledContainerColor = colors.tertiarySurface,
                            disabledContentColor = colors.labelTertiary
                        ),
                        contentPadding = PaddingValues(horizontal = 10.dp),
                        modifier = Modifier
                            .weight(1.45f)
                            .height(44.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.VoiceOverOff,
                            contentDescription = null,
                            modifier = Modifier.size(17.dp)
                        )
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = if (state.isConnected) "禁用" else "未连接",
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 1
                        )
                    }
                    OutlinedButton(
                        onClick = if (state.isConnected) onRestoreFactoryVoice else onGoToConnect,
                        enabled = !isBusy,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, colors.separator),
                        contentPadding = PaddingValues(horizontal = 8.dp),
                        modifier = Modifier
                            .weight(0.85f)
                            .height(44.dp)
                    ) {
                        Text("恢复", style = MaterialTheme.typography.labelLarge, color = colors.labelPrimary, maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = if (state.isConnected) onInspectFactoryVoice else onGoToConnect,
                        enabled = !isBusy,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, colors.separator),
                        contentPadding = PaddingValues(horizontal = 8.dp),
                        modifier = Modifier
                            .weight(0.8f)
                            .height(44.dp)
                    ) {
                        Text("状态", style = MaterialTheme.typography.labelLarge, color = colors.accentOnSurfaceText, maxLines = 1)
                    }
                }
            }
        }

        // --------------------------------------------------------------------
        // Box 2: 系统更新禁用（冻结桌面「升级更新」APP）
        // --------------------------------------------------------------------
        SectionHeader("系统更新禁用")

        InsetGroupedCard {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "一键冻结车机桌面「升级更新」(FOTA升级) 应用，避免日常用车频繁弹出系统升级提示或误触升级。仅做安全停用，想升级时点击「恢复」即可立即还原。",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.labelSecondary
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = {
                            if (state.isConnected) showDisableUpdateConfirm = true else onGoToConnect()
                        },
                        enabled = !isBusy,
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colors.signalRed,
                            contentColor = Color.White,
                            disabledContainerColor = colors.tertiarySurface,
                            disabledContentColor = colors.labelTertiary
                        ),
                        contentPadding = PaddingValues(horizontal = 10.dp),
                        modifier = Modifier
                            .weight(1.45f)
                            .height(44.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.SystemUpdateAlt,
                            contentDescription = null,
                            modifier = Modifier.size(17.dp)
                        )
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = if (state.isConnected) "禁用" else "未连接",
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 1
                        )
                    }
                    OutlinedButton(
                        onClick = if (state.isConnected) onRestoreSystemUpdate else onGoToConnect,
                        enabled = !isBusy,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, colors.separator),
                        contentPadding = PaddingValues(horizontal = 8.dp),
                        modifier = Modifier
                            .weight(0.85f)
                            .height(44.dp)
                    ) {
                        Text("恢复", style = MaterialTheme.typography.labelLarge, color = colors.labelPrimary, maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = if (state.isConnected) onInspectSystemUpdate else onGoToConnect,
                        enabled = !isBusy,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, colors.separator),
                        contentPadding = PaddingValues(horizontal = 8.dp),
                        modifier = Modifier
                            .weight(0.8f)
                            .height(44.dp)
                    ) {
                        Text("状态", style = MaterialTheme.typography.labelLarge, color = colors.accentOnSurfaceText, maxLines = 1)
                    }
                }
            }
        }

        // --------------------------------------------------------------------
        // Box 3: 蓝牙剪贴板（默认关闭 · 开启时先申请蓝牙权限）
        // --------------------------------------------------------------------
        SectionHeader("蓝牙剪贴板")

        InsetGroupedCard {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (state.bleClipboardEnabled) colors.accentSoftBg else colors.tertiarySurface),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Bluetooth,
                        contentDescription = null,
                        tint = if (state.bleClipboardEnabled) colors.accentOnSurfaceText else colors.labelSecondary,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "蓝牙剪贴板同步",
                        style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.labelPrimary
                    )
                    Text(
                        text = if (state.bleClipboardEnabled) {
                            "剪切板正在推送至启源魔方"
                        } else {
                            "推送本机剪切板至启源魔方"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (state.bleClipboardEnabled) colors.signalGreen else colors.labelSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                CubeCapsuleSwitch(
                    checked = state.bleClipboardEnabled,
                    onCheckedChange = onToggleBleClipboard
                )
            }
        }

        // --------------------------------------------------------------------
        // Box 4: 车机存储体检与清理
        // --------------------------------------------------------------------
        SectionHeader("车机清理")

        InsetGroupedCard {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                val health = state.connectionHealth
                val spaceSummary = when {
                    !state.isConnected -> "连接车机后可检查 /data 与 /resources 剩余空间，并安全清理临时安装包与崩溃转储残留。"
                    health.dataFreeMb != null -> buildString {
                        append("当前 /data 剩余 ${health.dataFreeMb} MB")
                        health.dataUsedPct?.let { append("（已用 $it%）") }
                        health.resourcesFreeMb?.let { append(" · /resources 剩余 ${it} MB") }
                        append("。安全清理仅删除临时 APK、可读崩溃转储与系统缓存，不影响任何应用数据。")
                    }
                    else -> "检查 /data 与 /resources 剩余容量、崩溃转储占用及持久语音防闪退状态，支持一键清理。"
                }
                Text(
                    text = spaceSummary,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.labelSecondary
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (!state.isConnected) {
                        Button(
                            onClick = onGoToConnect,
                            enabled = !isBusy,
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = colors.signalRed,
                                contentColor = Color.White,
                                disabledContainerColor = colors.tertiarySurface,
                                disabledContentColor = colors.labelTertiary
                            ),
                            contentPadding = PaddingValues(horizontal = 10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(42.dp)
                        ) {
                            Text(
                                text = "未连接",
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1
                            )
                        }
                    }
                    Button(
                        onClick = {
                            if (state.isConnected) showCleanStorageConfirm = true else onGoToConnect()
                        },
                        enabled = !isBusy,
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colors.accent,
                            contentColor = Color.White,
                            disabledContainerColor = colors.tertiarySurface,
                            disabledContentColor = colors.labelTertiary
                        ),
                        contentPadding = PaddingValues(horizontal = 10.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(42.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = "一键清理",
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 1
                        )
                    }
                }
            }
        }

        // --------------------------------------------------------------------
        // Box 5: Execution Results (shown whenever results exist)
        // --------------------------------------------------------------------
        if (state.commandResults.isNotEmpty()) {
            SectionHeader("执行结果")
            InsetGroupedCard {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val errCount = state.commandResults.count { it.isError }
                    val okCount = state.commandResults.size - errCount
                    Text(
                        text = "成功 $okCount 项" + if (errCount > 0) " · 提示 $errCount 项" else "",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (errCount > 0) colors.signalAmber else colors.signalGreen,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(
                        onClick = {
                            val dump = state.commandResults.joinToString("\n\n") { item ->
                                "$ ${item.command}\n${item.output}"
                            }
                            clipboard.setText(AnnotatedString(dump))
                            copiedResult = true
                        }
                    ) {
                        Icon(
                            imageVector = if (copiedResult) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                            contentDescription = "复制结果",
                            tint = colors.accentOnSurfaceText,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(if (copiedResult) "已复制" else "复制", color = colors.accentOnSurfaceText)
                    }
                    TextButton(onClick = {
                        copiedResult = false
                        onClearResults()
                    }) {
                        Text("清空", color = colors.labelSecondary)
                    }
                }
                HairlineDivider(startIndentDp = 0)
                state.commandResults.forEachIndexed { idx, item ->
                    CommandResultRow(item = item)
                    if (idx < state.commandResults.lastIndex) {
                        HairlineDivider(startIndentDp = 14)
                    }
                }
            }
        }

        // --------------------------------------------------------------------
        // Box 6: 自定义 ADB 命令
        // --------------------------------------------------------------------
        SectionHeader("自定义 ADB 命令")

        InsetGroupedCard {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = state.adbCommandInput,
                    onValueChange = onCommandChange,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 96.dp),
                    minLines = 3,
                    maxLines = 6,
                    textStyle = MonoTechnicalStyle.copy(color = colors.labelPrimary),
                    placeholder = {
                        Text(
                            text = "粘贴或输入 ADB 指令（支持多行），自动识别 adb shell 前缀",
                            style = MonoTechnicalStyle,
                            color = colors.labelTertiary
                        )
                    },
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = colors.accent,
                        unfocusedBorderColor = colors.separator,
                        focusedContainerColor = colors.tertiarySurface,
                        unfocusedContainerColor = colors.tertiarySurface
                    )
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            val pasted = clipboard.getText()?.text?.trim().orEmpty()
                            if (pasted.isNotEmpty()) onCommandChange(pasted)
                        },
                        enabled = !isBusy,
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp),
                        modifier = Modifier.height(46.dp)
                    ) {
                        Icon(Icons.Rounded.ContentPaste, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("粘贴", color = colors.labelPrimary)
                    }

                    OutlinedButton(
                        onClick = { onCommandChange("") },
                        enabled = state.adbCommandInput.isNotEmpty() && !isBusy,
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp),
                        modifier = Modifier.height(46.dp)
                    ) {
                        Icon(Icons.Rounded.DeleteOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("清空", color = colors.labelPrimary)
                    }

                    Button(
                        onClick = if (state.isConnected) onRunCommand else onGoToConnect,
                        enabled = !isBusy && (!state.isConnected || state.adbCommandInput.isNotBlank()),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (state.isConnected) colors.accent else colors.signalRed,
                            contentColor = Color.White
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .height(46.dp)
                    ) {
                        if (state.isRunningCommand) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = Color.White
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("执行中…", style = MaterialTheme.typography.labelLarge)
                        } else {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = if (state.isConnected) "执行命令" else "未连接",
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }
    }

    // Confirm Dialogs
    if (showDisableVoiceConfirm) {
        AlertDialog(
            onDismissRequest = { showDisableVoiceConfirm = false },
            containerColor = colors.cardBackground,
            title = {
                Text(
                    text = "确认禁用原车语音助手？",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = colors.labelPrimary
                )
            },
            text = {
                val pkgSummary = CarPermissionGrantManager.FACTORY_VOICE_PACKAGES
                    .joinToString("\n") { (pkg, lbl) -> "• $lbl\n  $pkg" }
                Text(
                    text = "将关闭原车语音与引导开关，解绑原车语音无障碍，清除左上角悬浮文字，并采用防闪退组件级锁定：\n\n$pkgSummary\n\n不删除系统文件，点击「恢复」可随时一键还原。",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.labelSecondary
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showDisableVoiceConfirm = false
                        onDisableFactoryVoice()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.signalRed,
                        contentColor = Color.White
                    )
                ) { Text("确认禁用") }
            },
            dismissButton = {
                TextButton(onClick = { showDisableVoiceConfirm = false }) {
                    Text("取消", color = colors.labelSecondary)
                }
            }
        )
    }

    if (showDisableUpdateConfirm) {
        AlertDialog(
            onDismissRequest = { showDisableUpdateConfirm = false },
            containerColor = colors.cardBackground,
            title = {
                Text(
                    text = "确认禁用车机系统更新？",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = colors.labelPrimary
                )
            },
            text = {
                Text(
                    text = "将冻结车机桌面「升级更新」(com.incall.apps.softmanager) 及相关 OTA 组件，阻止弹窗提醒系统升级。\n\n该应用为非持久系统组件，冻结安全无副作用；以后需要 OTA 升级时点「恢复」即可立即启用。",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.labelSecondary
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showDisableUpdateConfirm = false
                        onDisableSystemUpdate()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.signalRed,
                        contentColor = Color.White
                    )
                ) { Text("确认禁用") }
            },
            dismissButton = {
                TextButton(onClick = { showDisableUpdateConfirm = false }) {
                    Text("取消", color = colors.labelSecondary)
                }
            }
        )
    }

    if (showCleanStorageConfirm) {
        AlertDialog(
            onDismissRequest = { showCleanStorageConfirm = false },
            containerColor = colors.cardBackground,
            title = {
                Text(
                    text = "确认执行车机安全清理？",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = colors.labelPrimary
                )
            },
            text = {
                Text(
                    text = "将自动清理车机 /data/local/tmp 残留安装包、可读崩溃转储与系统应用缓存（pm trim-caches），如检测到旧版持久语音整包禁用也会一并修复。\n\n不会删除已安装应用或个人设置。",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.labelSecondary
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showCleanStorageConfirm = false
                        onCleanCarStorage()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.accent,
                        contentColor = Color.White
                    )
                ) { Text("开始清理") }
            },
            dismissButton = {
                TextButton(onClick = { showCleanStorageConfirm = false }) {
                    Text("取消", color = colors.labelSecondary)
                }
            }
        )
    }

    // Concise Checklist Popup Dialog for「原车语音状态」/「系统更新状态」
    val report = state.statusCheckReport
    if (report != null) {
        StatusCheckReportDialog(
            report = report,
            onDismiss = onDismissStatusCheckDialog
        )
    }
}

@Composable
private fun StatusCheckReportDialog(
    report: StatusCheckReport,
    onDismiss: () -> Unit
) {
    val colors = LocalAppleColors.current
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.cardBackground,
        title = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = report.title,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = colors.labelPrimary,
                    textAlign = TextAlign.Center
                )
                Text(
                    text = report.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.labelSecondary,
                    textAlign = TextAlign.Center
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 380.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                report.items.forEach { item ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(colors.tertiarySurface)
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .background(if (item.isOk) colors.signalGreenSoftBg else colors.signalRedSoftBg),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = if (item.isOk) Icons.Rounded.Check else Icons.Rounded.Close,
                                contentDescription = if (item.isOk) "正常" else "未通过",
                                tint = if (item.isOk) colors.signalGreen else colors.signalRed,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = item.title,
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = colors.labelPrimary
                            )
                            Text(
                                text = item.detail,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (item.isOk) colors.labelSecondary else colors.signalRed
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onDismiss,
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.accent,
                    contentColor = Color.White
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp)
            ) {
                Text("确定", style = MaterialTheme.typography.labelLarge)
            }
        }
    )
}

@Composable
private fun CommandResultRow(item: CommandExecutionItem) {
    val colors = LocalAppleColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                imageVector = if (item.isError) Icons.Rounded.ErrorOutline else Icons.Rounded.CheckCircle,
                contentDescription = null,
                tint = if (item.isError) colors.signalRed else colors.signalGreen,
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = item.command,
                style = MonoTechnicalStyle.copy(fontWeight = FontWeight.SemiBold),
                color = colors.labelPrimary,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = "${item.durationMs}ms",
                style = MaterialTheme.typography.labelSmall,
                color = colors.labelTertiary
            )
        }
        if (item.output.isNotBlank()) {
            Text(
                text = item.output,
                style = MonoTechnicalStyle,
                color = if (item.isError) colors.signalRed else colors.labelSecondary,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (item.isError) colors.signalRedSoftBg else colors.tertiarySurface)
                    .padding(horizontal = 10.dp, vertical = 7.dp)
            )
        }
    }
}
