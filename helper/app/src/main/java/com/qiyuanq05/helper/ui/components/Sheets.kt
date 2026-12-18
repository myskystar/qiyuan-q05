package com.qiyuanq05.helper.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DirectionsCar
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material.icons.rounded.WifiTethering
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.delay
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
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
import com.qiyuanq05.helper.adb.CarPermissionGrantManager
import com.qiyuanq05.helper.model.CubeConfirmAction
import com.qiyuanq05.helper.model.LogEntry
import com.qiyuanq05.helper.model.LogLevel
import com.qiyuanq05.helper.ui.theme.LocalAppleColors
import com.qiyuanq05.helper.ui.theme.MonoTechnicalStyle

/**
 * First-launch mandatory anti-scam & usage notice dialog (10-second countdown, "don't remind again"
 * checkbox, plus a session-scoped toggle to reveal Wireless ADB on the home screen).
 * Can also be opened manually at any time without countdown.
 */
@Composable
fun WelcomeUsageNoticeDialog(
    mandatoryCountdownSeconds: Int,
    onDismiss: (dontRemindAgain: Boolean) -> Unit
) {
    val colors = LocalAppleColors.current
    var remainingSec by remember(mandatoryCountdownSeconds) {
        mutableIntStateOf(mandatoryCountdownSeconds.coerceAtLeast(0))
    }
    var dontRemindAgain by remember { mutableStateOf(false) }

    LaunchedEffect(mandatoryCountdownSeconds) {
        while (remainingSec > 0) {
            delay(1_000L)
            remainingSec -= 1
        }
    }

    val canClose = remainingSec <= 0

    AlertDialog(
        onDismissRequest = {
            if (canClose) onDismiss(dontRemindAgain)
        },
        properties = DialogProperties(
            dismissOnBackPress = canClose,
            dismissOnClickOutside = canClose
        ),
        containerColor = colors.cardBackground,
        icon = {
            Icon(
                imageVector = Icons.Rounded.Info,
                contentDescription = "使用须知",
                tint = colors.accent,
                modifier = Modifier.size(28.dp)
            )
        },
        title = {
            Text(
                text = "启源助手\n使用须知与连接指南",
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
                    .heightIn(max = 400.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // 1. Free software & anti-scam warning
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(colors.signalRedSoftBg)
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = "免费声明与防骗提醒",
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                        color = colors.signalRed,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        text = "本软件完全免费。如果你是付费购买了此软件，说明你被欺骗了，请立即联系购买者退款或不再继续与其交易，避免上当受骗。",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.labelPrimary
                    )
                }

                // 2. USB OTG connection instructions
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(colors.tertiarySurface)
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = "USB OTG 连接车机步骤",
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                        color = colors.labelPrimary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        text = "1. 使用前请确保手机支持 OTG 功能（部分手机需在系统设置里手动开启 OTG）。\n" +
                            "2. 在车机上进入工程模式并切换为「ADB 模式」（具体入口与验证方式请以车辆官方说明或车机提示为准）。\n" +
                            "3. 将 OTG 数据线先插入手机，再插入车机 USB 接口。\n" +
                            "4. 如果连接失败，请插拔车机端 USB 数据线尝试恢复连接。",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.labelSecondary
                    )
                }

                // 3. Crucial reminder to switch back to U-disk mode
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(colors.signalAmberSoftBg)
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = "重要：使用完务必切回 U 盘模式",
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                        color = colors.signalAmber,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        text = "使用完成后，请务必回到工程模式切换回「U 盘模式」，否则行车记录仪将无法正常录像存储行车影像！",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.labelPrimary
                    )
                }

                // 4. Wireless ADB description (pure informational notice; opened via in-app button)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(colors.accentSoftBg.copy(alpha = 0.55f))
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = "无线 ADB 免数据线连接说明",
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                        color = colors.accentOnSurfaceText,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        text = "通过 USB 连接车机后，可在软件内点击打开「无线 ADB」功能。开启后，当手机与车机通过 Wi-Fi / 热点处于同一局域网时，即可免数据线无线连接车机；每次车机重启后必须再次选择打开无线 ADB 才可使用。默认无线 ADB 功能隐藏，每次点击打开后首页才会显示无线 ADB 入口。",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.labelPrimary
                    )
                }

                // 5. "Don't remind again" checkbox (only shown when mandatory / auto-shown or anytime for user control)
                if (mandatoryCountdownSeconds > 0) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { dontRemindAgain = !dontRemindAgain }
                            .padding(top = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = dontRemindAgain,
                            onCheckedChange = { dontRemindAgain = it },
                            colors = CheckboxDefaults.colors(
                                checkedColor = colors.accent,
                                checkmarkColor = Color.White
                            )
                        )
                        Text(
                            text = "不再提醒（勾选后下次启动不再弹出）",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.labelPrimary
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onDismiss(dontRemindAgain) },
                enabled = canClose,
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.accent,
                    contentColor = Color.White,
                    disabledContainerColor = colors.tertiarySurface,
                    disabledContentColor = colors.labelTertiary
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
            ) {
                Text(
                    text = if (canClose) "我已知晓，关闭提示" else "请仔细阅读说明 (${remainingSec}s)",
                    style = MaterialTheme.typography.labelLarge
                )
            }
        }
    )
}

/**
 * Confirmation dialog for 启源魔方 actions (安装 / 授权).
 */
@Composable
fun CubeActionConfirmDialog(
    action: CubeConfirmAction,
    isConnected: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    val colors = LocalAppleColors.current
    val (title, body, confirmText) = when (action) {
        CubeConfirmAction.INSTALL -> Triple(
            "确认安装启源魔方",
            if (isConnected) {
                "将通过 ADB 把「启源魔方」安装到车机（不会覆盖首页的 APK 安装选择）。\n如车机已安装签名不一致的旧版本，安装会失败，请先在车机上卸载旧版后再试。\n安装完成后会自动为启源魔方授予全部 ${CarPermissionGrantManager.CUBE_ALL_DECLARED_IDS.size} 项权限（等效一键授权）。"
            } else {
                "当前尚未连接车机 ADB，请先前往「软件安装」页连接车机后再安装启源魔方。"
            },
            if (isConnected) "确认安装" else "前往连接"
        )
        CubeConfirmAction.GRANT -> Triple(
            "确认授予魔方全部权限",
            if (isConnected) {
                "将一次性为车机端「启源魔方」授予无障碍服务、电池优化白名单、全量日志、悬浮窗、允许安装未知来源应用、语音播报联动、定位等全套 ${CarPermissionGrantManager.CUBE_ALL_DECLARED_IDS.size} 项权限。"
            } else {
                "当前尚未连接车机 ADB，请先前往「软件安装」页通过 USB OTG 连接车机后再执行授权。"
            },
            if (isConnected) "确认授权" else "前往连接"
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.cardBackground,
        title = {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = colors.labelPrimary,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
        },
        text = {
            Text(
                text = body,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.labelSecondary,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onDismiss,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(46.dp)
                ) {
                    Text("取消", color = colors.labelSecondary, style = MaterialTheme.typography.labelLarge)
                }
                Button(
                    onClick = onConfirm,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.accent,
                        contentColor = Color.White
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .height(46.dp)
                ) {
                    Text(confirmText, style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    )
}

/**
 * Confirmation dialog shown before switching the head-unit to TCP/IP wireless ADB (port 5555).
 * Clearly informs the user that Wireless ADB will unlock on the home screen once enabled
 * and requires both devices to share the same Wi-Fi / hotspot network.
 */
@Composable
fun EnableWirelessAdbDialog(
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    val colors = LocalAppleColors.current
    val topologies = listOf(
        "手机与车机连接同一个 Wi-Fi 路由器",
        "车机开启热点，手机连接车机热点",
        "手机开启热点，车机连接手机热点"
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.cardBackground,
        icon = {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(colors.accentSoftBg),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.WifiTethering,
                    contentDescription = "开启无线 ADB",
                    tint = colors.accentOnSurfaceText,
                    modifier = Modifier.size(26.dp)
                )
            }
        },
        title = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = "开启车机无线 ADB",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = colors.labelPrimary,
                    textAlign = TextAlign.Center
                )
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(colors.accentSoftBg)
                        .padding(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = "TCP/IP · 端口 5555",
                        style = MonoTechnicalStyle,
                        color = colors.accentOnSurfaceText
                    )
                }
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "开启后，「软件安装」页将解锁无线 ADB 面板，拔掉数据线即可通过局域网完成安装、管理与授权。",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.labelSecondary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(colors.tertiarySurface)
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "同网段要求（任选其一）",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.labelPrimary
                    )
                    topologies.forEachIndexed { idx, line ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(18.dp)
                                    .clip(CircleShape)
                                    .background(colors.accentSoftBg),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = (idx + 1).toString(),
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = colors.accentOnSurfaceText
                                )
                            }
                            Text(
                                text = line,
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.labelPrimary
                            )
                        }
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(colors.signalAmberSoftBg)
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Info,
                        contentDescription = null,
                        tint = colors.signalAmber,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = "车机重启后 5555 端口会自动关闭，需再次插线开启。",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.labelPrimary
                    )
                }
            }
        },
        confirmButton = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onDismiss,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(46.dp)
                ) {
                    Text("取消", color = colors.labelSecondary, style = MaterialTheme.typography.labelLarge)
                }
                Button(
                    onClick = onConfirm,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.accent,
                        contentColor = Color.White
                    ),
                    modifier = Modifier
                        .weight(1.25f)
                        .height(46.dp)
                ) {
                    Text("确认开启", style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    )
}

/**
 * Actionable warning alert shown before re-signing a detected packed APK.
 * Gives explicit, clear choices instead of vague OK/Cancel (Apple HIG alerts.md & writing.md).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiagnosticLogSheet(
    logs: List<LogEntry>,
    onClear: () -> Unit,
    onDismiss: () -> Unit
) {
    val colors = LocalAppleColors.current
    val clipboard = LocalClipboardManager.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var copied by remember { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.groupedBackground
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "运行日志",
                        style = MaterialTheme.typography.titleLarge,
                        color = colors.labelPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "仅保存在本机 · 共 ${logs.size} 条",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.labelSecondary
                    )
                }
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text("完成", color = colors.accentOnSurfaceText, style = MaterialTheme.typography.labelLarge)
                }
            }

            if (logs.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(140.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(colors.cardBackground),
                    contentAlignment = Alignment.Center
                ) {
                    Text("暂无操作日志", style = MaterialTheme.typography.bodyMedium, color = colors.labelSecondary)
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 140.dp, max = 260.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(colors.cardBackground)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    itemsIndexed(logs) { index, entry ->
                        val tint = when (entry.level) {
                            LogLevel.SUCCESS -> colors.signalGreen
                            LogLevel.WARN -> colors.signalAmber
                            LogLevel.ERROR -> colors.signalRed
                            LogLevel.INFO -> colors.labelPrimary
                        }
                        val levelTag = when (entry.level) {
                            LogLevel.SUCCESS -> "成功"
                            LogLevel.WARN -> "提示"
                            LogLevel.ERROR -> "错误"
                            LogLevel.INFO -> "信息"
                        }
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            // Line 1: compact timestamp + semantic tag
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = entry.time,
                                    style = MonoTechnicalStyle,
                                    color = colors.labelSecondary
                                )
                                Text(
                                    text = levelTag,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = tint
                                )
                            }
                            // Line 2+: full soft-wrapped log message (never overflows horizontally)
                            Text(
                                text = entry.message,
                                style = MonoTechnicalStyle.copy(fontWeight = FontWeight.Normal),
                                color = tint,
                                softWrap = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        if (index < logs.lastIndex) {
                            Spacer(Modifier.height(6.dp))
                            HairlineDivider(startIndentDp = 0)
                        }
                    }
                }
            }

            // Bottom equal-width action row (comfortable 48dp hit targets, never clips off-screen)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        val allText = logs.joinToString("\n") { "[${it.time}] [${it.level}] ${it.message}" }
                        clipboard.setText(AnnotatedString(allText))
                        copied = true
                    },
                    enabled = logs.isNotEmpty(),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                ) {
                    Icon(
                        imageVector = if (copied) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(if (copied) "已复制日志" else "复制全部")
                }
                OutlinedButton(
                    onClick = {
                        copied = false
                        onClear()
                    },
                    enabled = logs.isNotEmpty(),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("清空日志")
                }
            }
        }
    }
}
