package com.qiyuanq05.helper.ui.components

import android.hardware.usb.UsbDevice
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.rounded.WifiTethering
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qiyuanq05.helper.model.ConnectionMode
import com.qiyuanq05.helper.model.ConnectionState
import com.qiyuanq05.helper.model.InstallerUiState
import com.qiyuanq05.helper.ui.theme.LocalAppleColors
import com.qiyuanq05.helper.ui.theme.MonoTechnicalStyle

@Composable
fun ConnectionCard(
    state: InstallerUiState,
    onModeChange: (ConnectionMode) -> Unit,
    onHostChange: (String) -> Unit,
    onShellPasswordChange: (String) -> Unit,
    onConnectWifi: (String?) -> Unit,
    onScanLan: () -> Unit,
    onRefreshUsb: () -> Unit,
    onConnectUsb: (UsbDevice) -> Unit,
    onRequestEnableWirelessAdb: () -> Unit,
    onDisconnect: () -> Unit
) {
    val colors = LocalAppleColors.current
    val isConnected = state.connectionState is ConnectionState.Connected
    val isConnecting = state.connectionState is ConnectionState.Connecting ||
        state.connectionState is ConnectionState.AwaitingAuth
    val connectedUsb = (state.connectionState as? ConnectionState.Connected)?.device?.isUsb == true
    val isWifiMode = state.wirelessAdbUnlocked && state.connectionMode == ConnectionMode.WIFI
    val canConnectNow = !isConnected && !isConnecting && if (isWifiMode) {
        state.hostInput.trim().isNotEmpty()
    } else {
        state.usbDevices.isNotEmpty()
    }

    InsetGroupedCard {
        // 1. Centered Connection Status + Dual Connect / Disconnect Action Buttons
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            CenteredConnectionStatus(connectionState = state.connectionState)

            // Primary Connect / Disconnect Dual Buttons
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Connect button:
                // - Disconnected & unavailable -> grey
                // - Disconnected & ready       -> bright green
                // - Connected                  -> light/faded muted
                val targetConnectBg = when {
                    isConnected -> colors.signalGreenSoftBg
                    canConnectNow -> colors.signalGreen
                    else -> colors.tertiarySurface
                }
                val targetConnectFg = when {
                    isConnected -> colors.signalGreen.copy(alpha = 0.6f)
                    canConnectNow -> Color.White
                    else -> colors.labelTertiary
                }
                val connectBg by animateColorAsState(targetConnectBg, label = "connectBg")
                val connectFg by animateColorAsState(targetConnectFg, label = "connectFg")
                Button(
                    onClick = {
                        if (isWifiMode) {
                            onConnectWifi(null)
                        } else {
                            state.usbDevices.firstOrNull()?.let(onConnectUsb)
                        }
                    },
                    enabled = canConnectNow,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = connectBg,
                        contentColor = connectFg,
                        disabledContainerColor = connectBg,
                        disabledContentColor = connectFg
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .height(46.dp)
                ) {
                    if (isConnecting) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = colors.accent
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("连接中…", style = MaterialTheme.typography.labelLarge)
                    } else {
                        Text(
                            text = if (isConnected) "已连接" else "连接",
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                }

                // Disconnect button:
                // - Connected / Connecting -> bright red
                // - Disconnected           -> light/faded grey
                val canDisconnect = isConnected || isConnecting
                val disconnectBg by animateColorAsState(
                    if (canDisconnect) colors.signalRed else colors.tertiarySurface,
                    label = "disconnectBg"
                )
                val disconnectFg by animateColorAsState(
                    if (canDisconnect) Color.White else colors.labelTertiary,
                    label = "disconnectFg"
                )
                Button(
                    onClick = onDisconnect,
                    enabled = canDisconnect,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = disconnectBg,
                        contentColor = disconnectFg,
                        disabledContainerColor = disconnectBg,
                        disabledContentColor = disconnectFg
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .height(46.dp)
                ) {
                    Text(
                        text = "断开",
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            }
        }

        // 2. When connected via USB OTG, expose polished "Enable Wireless ADB (5555)" card banner
        if (connectedUsb) {
            HairlineDivider(startIndentDp = 0)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.accentSoftBg.copy(alpha = 0.42f))
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (state.wirelessAdbUnlocked) colors.signalGreenSoftBg else colors.accent.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.WifiTethering,
                        contentDescription = null,
                        tint = if (state.wirelessAdbUnlocked) colors.signalGreen else colors.accentOnSurfaceText,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = if (state.wirelessAdbUnlocked) "无线 ADB 已就绪" else "无线 ADB 免线调试",
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.labelPrimary,
                            maxLines = 1
                        )
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(if (state.wirelessAdbUnlocked) colors.signalGreenSoftBg else colors.cardBackground)
                                .padding(horizontal = 6.dp, vertical = 1.dp)
                        ) {
                            Text(
                                text = if (state.wirelessAdbUnlocked) "5555 已开" else "TCP 5555",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (state.wirelessAdbUnlocked) colors.signalGreen else colors.accentOnSurfaceText,
                                maxLines = 1
                            )
                        }
                    }
                    Text(
                        text = "同 Wi-Fi / 热点可拔线连接，车机重启后需重新开启",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.labelSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Button(
                    onClick = onRequestEnableWirelessAdb,
                    enabled = !state.isEnablingWirelessAdb,
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (state.wirelessAdbUnlocked) colors.cardBackground else colors.accent,
                        contentColor = if (state.wirelessAdbUnlocked) colors.accentOnSurfaceText else Color.White
                    ),
                    modifier = Modifier.height(38.dp)
                ) {
                    if (state.isEnablingWirelessAdb) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(15.dp),
                            strokeWidth = 2.dp,
                            color = Color.White
                        )
                    } else {
                        Text(
                            text = if (state.wirelessAdbUnlocked) "重新开启" else "开启无线",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            maxLines = 1
                        )
                    }
                }
            }
        }

        if (!state.wirelessAdbNotice.isNullOrBlank()) {
            HairlineDivider(startIndentDp = 0)
            val isErr = state.wirelessAdbNotice.contains("失败")
            Text(
                text = state.wirelessAdbNotice,
                style = MaterialTheme.typography.bodySmall,
                color = if (isErr) colors.signalRed else colors.signalGreen,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(if (isErr) colors.signalRedSoftBg else colors.signalGreenSoftBg)
                    .padding(horizontal = 16.dp, vertical = 10.dp)
            )
        }

        HairlineDivider(startIndentDp = 0)

        // 3. Connection details: Wireless ADB segmented toggle only appears after explicitly opened
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (state.wirelessAdbUnlocked) {
                AppleSegmentedControl(
                    options = listOf(
                        ConnectionMode.USB to "USB OTG 直连",
                        ConnectionMode.WIFI to "无线 ADB"
                    ),
                    selected = state.connectionMode,
                    onSelect = onModeChange
                )
            }

            if (isWifiMode) {
                WifiConnectionPanel(
                    state = state,
                    onHostChange = onHostChange,
                    onConnect = onConnectWifi,
                    onScanLan = onScanLan
                )
            } else {
                UsbConnectionPanel(
                    devices = state.usbDevices,
                    isConnecting = isConnecting,
                    onRefresh = onRefreshUsb,
                    onConnectUsb = onConnectUsb
                )
            }

            // 部分车机在开启 ADB 调试后会要求输入 Shell 密码：由用户自行填写，留空则不发送
            OutlinedTextField(
                value = state.shellPasswordInput,
                onValueChange = onShellPasswordChange,
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                enabled = !isConnected && !isConnecting,
                textStyle = MonoTechnicalStyle.copy(color = colors.labelPrimary),
                label = {
                    Text("车机 Shell 密码（可选）", style = MaterialTheme.typography.labelSmall)
                },
                placeholder = {
                    Text(
                        text = "仅在车机提示输入 Shell 密码时填写",
                        style = MonoTechnicalStyle,
                        color = colors.labelTertiary
                    )
                },
                shape = RoundedCornerShape(12.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = colors.accent,
                    unfocusedBorderColor = colors.separator,
                    focusedContainerColor = colors.cardBackground,
                    unfocusedContainerColor = colors.cardBackground
                ),
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Password,
                    imeAction = ImeAction.Done
                )
            )
        }
    }
}

@Composable
private fun CenteredConnectionStatus(
    connectionState: ConnectionState
) {
    val colors = LocalAppleColors.current
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        when (connectionState) {
            is ConnectionState.Connected -> {
                val dev = connectionState.device
                Text(
                    text = buildString {
                        append("已连接车机 · ")
                        append(dev.model)
                        if (dev.androidRelease.isNotEmpty()) append(" (Android ${dev.androidRelease})")
                    },
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = colors.signalGreen,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${if (dev.isUsb) "USB OTG" else "无线 ADB"} · ${dev.endpoint}" +
                        if (dev.abi.isNotEmpty()) " · ${dev.abi}" else "",
                    style = MonoTechnicalStyle,
                    color = colors.labelSecondary,
                    textAlign = TextAlign.Center,
                    maxLines = 2
                )
            }

            is ConnectionState.Connecting -> {
                Text(
                    text = connectionState.message,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.accentOnSurfaceText,
                    textAlign = TextAlign.Center
                )
            }

            is ConnectionState.AwaitingAuth -> {
                Text(
                    text = "等待车机屏幕确认授权",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.signalAmber,
                    textAlign = TextAlign.Center
                )
                Text(
                    text = "请在车机弹窗勾选「始终允许」并点击确定",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.labelSecondary,
                    textAlign = TextAlign.Center
                )
            }

            is ConnectionState.Failed -> {
                Text(
                    text = "未连接车机",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = colors.signalRed,
                    textAlign = TextAlign.Center
                )
                Text(
                    text = connectionState.reason,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.signalRed,
                    textAlign = TextAlign.Center
                )
            }

            ConnectionState.Disconnected -> {
                Text(
                    text = "未连接车机",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = colors.labelPrimary,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}

@Composable
private fun WifiConnectionPanel(
    state: InstallerUiState,
    onHostChange: (String) -> Unit,
    onConnect: (String?) -> Unit,
    onScanLan: () -> Unit
) {
    val colors = LocalAppleColors.current
    val busy = state.connectionState is ConnectionState.Connecting ||
        state.connectionState is ConnectionState.AwaitingAuth

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // 1. Auto LAN Discovery Card
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(colors.accentSoftBg.copy(alpha = 0.45f))
                .padding(horizontal = 12.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(colors.cardBackground),
                contentAlignment = Alignment.Center
            ) {
                if (state.isScanningLan) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = colors.accentOnSurfaceText
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.Radar,
                        contentDescription = null,
                        tint = colors.accentOnSurfaceText,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = if (state.isScanningLan) "正在扫描同网段车机…" else "局域网自动发现",
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.labelPrimary,
                    maxLines = 1
                )
                Text(
                    text = if (state.discoveredHosts.isNotEmpty()) {
                        "已发现 ${state.discoveredHosts.size} 台无线 ADB 设备，点击下方直连"
                    } else {
                        "自动扫描同一 Wi-Fi / 热点下的 5555 端口"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.labelSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Button(
                onClick = onScanLan,
                enabled = !state.isScanningLan && !busy,
                shape = RoundedCornerShape(10.dp),
                contentPadding = PaddingValues(horizontal = 12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.accent,
                    contentColor = Color.White,
                    disabledContainerColor = colors.tertiarySurface,
                    disabledContentColor = colors.labelTertiary
                ),
                modifier = Modifier.height(36.dp)
            ) {
                Text(
                    text = if (state.isScanningLan) "扫描中" else "扫描",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    maxLines = 1
                )
            }
        }

        // 2. Discovered Car Devices (Interactive Apple-style Device Rows)
        if (state.discoveredHosts.isNotEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(colors.tertiarySurface),
                verticalArrangement = Arrangement.spacedBy(0.dp)
            ) {
                state.discoveredHosts.forEachIndexed { idx, ep ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = !busy) { onConnect(ep) }
                            .padding(horizontal = 13.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(9.dp)
                                .clip(CircleShape)
                                .background(colors.signalGreen)
                        )
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                            Text(
                                text = "已发现车机无线 ADB",
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = colors.labelPrimary,
                                maxLines = 1
                            )
                            Text(
                                text = ep,
                                style = MonoTechnicalStyle,
                                color = colors.signalGreen,
                                maxLines = 1
                            )
                        }
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(colors.signalGreenSoftBg)
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = "点击连接",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = colors.signalGreen,
                                maxLines = 1
                            )
                        }
                        Icon(
                            imageVector = Icons.Rounded.ChevronRight,
                            contentDescription = null,
                            tint = colors.labelTertiary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    if (idx < state.discoveredHosts.lastIndex) {
                        HairlineDivider(startIndentDp = 32)
                    }
                }
            }
        }

        // 3. Manual IP:Port Input Card
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(colors.tertiarySurface)
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "手动指定车机地址",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.labelPrimary
                )
                Text(
                    text = "默认端口 5555",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.labelTertiary
                )
            }
            OutlinedTextField(
                value = state.hostInput,
                onValueChange = onHostChange,
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                enabled = !busy,
                textStyle = MonoTechnicalStyle.copy(color = colors.labelPrimary),
                placeholder = {
                    Text(
                        text = "例如 192.168.43.100:5555",
                        style = MonoTechnicalStyle,
                        color = colors.labelTertiary
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.Wifi,
                        contentDescription = null,
                        tint = colors.accentOnSurfaceText,
                        modifier = Modifier.size(18.dp)
                    )
                },
                trailingIcon = {
                    if (state.hostInput.isNotEmpty() && !busy) {
                        IconButton(onClick = { onHostChange("") }) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "清除地址",
                                tint = colors.labelTertiary,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                },
                shape = RoundedCornerShape(12.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = colors.accent,
                    unfocusedBorderColor = colors.separator,
                    focusedContainerColor = colors.cardBackground,
                    unfocusedContainerColor = colors.cardBackground
                ),
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Uri,
                    imeAction = ImeAction.Done
                ),
                keyboardActions = KeyboardActions(onDone = { onConnect(null) })
            )

            val historyChips = state.recentHosts.filter { it !in state.discoveredHosts }.take(4)
            if (historyChips.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.History,
                        contentDescription = null,
                        tint = colors.labelTertiary,
                        modifier = Modifier.size(14.dp)
                    )
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        historyChips.forEach { ep ->
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(colors.cardBackground)
                                    .clickable(enabled = !busy) { onConnect(ep) }
                                    .padding(horizontal = 10.dp, vertical = 5.dp)
                            ) {
                                Text(
                                    text = ep,
                                    style = MonoTechnicalStyle.copy(fontSize = 11.sp),
                                    color = colors.labelPrimary,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }
        }

        // 4. Compact Network Tip Strip
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.Info,
                contentDescription = null,
                tint = colors.labelTertiary,
                modifier = Modifier.size(14.dp)
            )
            Text(
                text = "手机与车机需在同一 Wi-Fi 或热点下，车机重启后需重新插线开启",
                style = MaterialTheme.typography.labelSmall,
                color = colors.labelSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun UsbConnectionPanel(
    devices: List<UsbDevice>,
    isConnecting: Boolean,
    onRefresh: () -> Unit,
    onConnectUsb: (UsbDevice) -> Unit
) {
    val colors = LocalAppleColors.current

    if (devices.isEmpty()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(colors.tertiarySurface)
                .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = "未检测到车机,请检查连接并尝试刷新",
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                color = colors.labelSecondary,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            TextButton(
                onClick = onRefresh,
                contentPadding = PaddingValues(horizontal = 6.dp),
                modifier = Modifier.heightIn(min = 38.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Refresh,
                    contentDescription = "刷新 USB 设备",
                    tint = colors.accentOnSurfaceText,
                    modifier = Modifier.size(15.dp)
                )
                Spacer(Modifier.width(3.dp))
                Text("刷新", color = colors.accentOnSurfaceText, style = MaterialTheme.typography.labelMedium, maxLines = 1)
            }
        }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            devices.forEach { dev ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(colors.tertiarySurface)
                        .clickable(enabled = !isConnecting) { onConnectUsb(dev) }
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Usb,
                        contentDescription = null,
                        tint = colors.signalGreen,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = dev.productName?.takeIf { it.isNotBlank() } ?: "USB OTG 车机设备已就绪",
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.labelPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "VID:%04X  PID:%04X".format(dev.vendorId, dev.productId),
                            style = MonoTechnicalStyle,
                            color = colors.labelSecondary
                        )
                    }
                    TextButton(
                        onClick = onRefresh,
                        contentPadding = PaddingValues(horizontal = 6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "刷新",
                            tint = colors.labelSecondary,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }
    }
}
