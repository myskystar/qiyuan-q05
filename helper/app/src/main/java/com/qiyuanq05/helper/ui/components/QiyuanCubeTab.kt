package com.qiyuanq05.helper.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AdminPanelSettings
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FactCheck
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qiyuanq05.helper.R
import com.qiyuanq05.helper.model.ConnectionState
import com.qiyuanq05.helper.model.CubeConfirmAction
import com.qiyuanq05.helper.model.InstallerUiState
import com.qiyuanq05.helper.model.StepStatus
import com.qiyuanq05.helper.ui.theme.LocalAppleColors
import com.qiyuanq05.helper.ui.theme.MonoTechnicalStyle

/**
 * Dedicated bottom-bar tab for 启源魔方:
 * Independent installation (never overwrites Home APK picker) + one-tap 12-permission grant + status check.
 */
@Composable
fun QiyuanCubeTab(
    state: InstallerUiState,
    onRequestCubeAction: (CubeConfirmAction) -> Unit,
    onCancelInstall: () -> Unit,
    onInspectCubePermissions: () -> Unit,
    onClearCubeResults: () -> Unit,
    onGoToConnect: () -> Unit
) {
    val colors = LocalAppleColors.current
    val clipboard = LocalClipboardManager.current
    val connectedModel = (state.connectionState as? ConnectionState.Connected)?.device?.model
    val busy = state.isInstallingCube || state.isInstalling || state.isRunningPermissionGrant || state.isRunningCommand
    var copiedResult by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(top = 10.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Header Row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "启源魔方",
                    style = MaterialTheme.typography.titleLarge.copy(
                        fontSize = 23.sp,
                        fontWeight = FontWeight.Bold
                    ),
                    color = colors.labelPrimary,
                    maxLines = 1
                )
                if (connectedModel != null) {
                    Text(
                        text = "已连接 $connectedModel",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.labelSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        // Disconnected quick prompt
        if (!state.isConnected) {
            InsetGroupedCard {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(colors.signalAmberSoftBg),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.LinkOff,
                            contentDescription = null,
                            tint = colors.signalAmber,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "未连接车机",
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.labelPrimary
                        )
                        Text(
                            text = "请先在首页连接车机",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.labelSecondary
                        )
                    }
                    TextButton(onClick = onGoToConnect) {
                        Text("去连接", style = MaterialTheme.typography.labelLarge, color = colors.accentOnSurfaceText)
                    }
                }
            }
        }

        // Hero Qiyuan Cube Card (NO Export button; clean Install / Grant / Check Status)
        QiyuanCubeHeroCard {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 18.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Image(
                            painter = painterResource(id = R.drawable.ic_brand_cube_badge),
                            contentDescription = "启源魔方图标",
                            modifier = Modifier
                                .size(40.dp)
                                .clip(RoundedCornerShape(11.dp))
                        )
                        Text(
                            text = "启源魔方",
                            style = MaterialTheme.typography.titleLarge.copy(
                                fontSize = 22.sp,
                                fontWeight = FontWeight.Bold
                            ),
                            color = colors.labelPrimary
                        )
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(colors.signalGreenSoftBg)
                                .padding(horizontal = 7.dp, vertical = 3.dp)
                        ) {
                            Text(
                                text = state.bundledCubeVersion,
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = colors.signalGreen,
                                maxLines = 1
                            )
                        }
                    }
                    Text(
                        text = "启源魔方是面向 Q05 车机的开源工具箱",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.labelSecondary,
                        textAlign = TextAlign.Center
                    )
                }

                // Primary Actions Row: 安装 + 一键授权
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (state.isInstallingCube) {
                        Button(
                            onClick = onCancelInstall,
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = colors.signalRedSoftBg,
                                contentColor = colors.signalRed
                            ),
                            contentPadding = PaddingValues(horizontal = 10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(46.dp)
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(15.dp),
                                strokeWidth = 2.dp,
                                color = colors.signalRed
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("取消安装", style = MaterialTheme.typography.labelLarge, maxLines = 1)
                        }
                    } else {
                        Button(
                            onClick = {
                                if (state.isConnected) {
                                    onRequestCubeAction(CubeConfirmAction.INSTALL)
                                } else {
                                    onGoToConnect()
                                }
                            },
                            enabled = !busy,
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
                                .height(46.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Download,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(5.dp))
                            Text("安装", style = MaterialTheme.typography.labelLarge, maxLines = 1)
                        }
                    }

                    OutlinedButton(
                        onClick = {
                            if (state.isConnected) {
                                onRequestCubeAction(CubeConfirmAction.GRANT)
                            } else {
                                onGoToConnect()
                            }
                        },
                        enabled = !busy,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, colors.cubeHeroBorder),
                        contentPadding = PaddingValues(horizontal = 10.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(46.dp)
                    ) {
                        if (state.isRunningPermissionGrant) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(15.dp),
                                strokeWidth = 2.dp,
                                color = colors.accentOnSurfaceText
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("授权中…", style = MaterialTheme.typography.labelLarge, color = colors.accentOnSurfaceText, maxLines = 1)
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.AdminPanelSettings,
                                contentDescription = null,
                                tint = colors.accentOnSurfaceText,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(5.dp))
                            Text(
                                text = "授权",
                                style = MaterialTheme.typography.labelLarge,
                                color = colors.accentOnSurfaceText,
                                maxLines = 1
                            )
                        }
                    }
                }

                // Secondary Action: Inspect Cube Permission Status
                OutlinedButton(
                    onClick = if (state.isConnected) onInspectCubePermissions else onGoToConnect,
                    enabled = !busy,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, colors.separator),
                    contentPadding = PaddingValues(horizontal = 12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(42.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.FactCheck,
                        contentDescription = null,
                        tint = colors.labelPrimary,
                        modifier = Modifier.size(17.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "检查启源魔方权限状态",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.labelPrimary,
                        maxLines = 1
                    )
                }
            }
        }

        // Independent 4-Step Installation Status Card
        val showInstallStatus = state.isInstallingCube ||
            state.cubeInstallResultMessage != null ||
            state.cubeInstallSteps.any { it.status != StepStatus.PENDING }
        if (showInstallStatus) {
            SectionHeader("安装状态")
            PipelineStepsCard(
                steps = state.cubeInstallSteps,
                resultMessage = state.cubeInstallResultMessage,
                resultIsError = state.cubeInstallResultIsError
            )
        }

        // Dedicated Cube Grant / Permission Inspection Output
        if (state.cubeCommandResults.isNotEmpty()) {
            val okCnt = state.cubeCommandResults.count { !it.isError }
            val errCnt = state.cubeCommandResults.size - okCnt
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp, start = 4.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (errCnt == 0) "权限执行结果 · 全部 $okCnt 项通过" else "权限执行结果 · $okCnt 成功 / $errCnt 异常",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = if (errCnt == 0) colors.signalGreen else colors.signalAmber,
                    modifier = Modifier.weight(1f)
                )
                TextButton(
                    onClick = {
                        val txt = state.cubeCommandResults.joinToString("\n\n") { "$ ${it.command}\n${it.output}" }
                        clipboard.setText(AnnotatedString(txt))
                        copiedResult = true
                    },
                    contentPadding = PaddingValues(horizontal = 6.dp)
                ) {
                    Icon(
                        imageVector = if (copiedResult) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                        contentDescription = null,
                        tint = colors.accentOnSurfaceText,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(Modifier.width(3.dp))
                    Text(if (copiedResult) "已复制" else "复制", style = MaterialTheme.typography.labelMedium, color = colors.accentOnSurfaceText)
                }
                TextButton(
                    onClick = {
                        copiedResult = false
                        onClearCubeResults()
                    },
                    contentPadding = PaddingValues(horizontal = 6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = null,
                        tint = colors.labelSecondary,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(Modifier.width(3.dp))
                    Text("清空", style = MaterialTheme.typography.labelMedium, color = colors.labelSecondary)
                }
            }

            InsetGroupedCard {
                state.cubeCommandResults.forEachIndexed { idx, item ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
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
                                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                                color = colors.labelPrimary,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = "${item.durationMs}ms",
                                style = MonoTechnicalStyle,
                                color = colors.labelTertiary
                            )
                        }
                        if (item.output.isNotBlank()) {
                            Text(
                                text = item.output,
                                style = MonoTechnicalStyle,
                                color = if (item.isError) colors.signalRed else colors.labelSecondary
                            )
                        }
                    }
                    if (idx < state.cubeCommandResults.lastIndex) {
                        HairlineDivider(startIndentDp = 14)
                    }
                }
            }
        }
    }
}
