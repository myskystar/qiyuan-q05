package com.qiyuanq05.helper.ui.components

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AdminPanelSettings
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.CheckBox
import androidx.compose.material.icons.rounded.CheckBoxOutlineBlank
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qiyuanq05.helper.adb.CarAppItem
import com.qiyuanq05.helper.adb.CarPermissionGrantManager
import com.qiyuanq05.helper.adb.CarPermissionSpec
import com.qiyuanq05.helper.adb.PermissionGroup
import com.qiyuanq05.helper.model.AppFilter
import com.qiyuanq05.helper.model.InstallerUiState
import com.qiyuanq05.helper.ui.theme.LocalAppleColors
import com.qiyuanq05.helper.ui.theme.MonoTechnicalStyle
import kotlin.math.abs

@Composable
fun CarAppsTab(
    state: InstallerUiState,
    onGoToConnect: () -> Unit,
    onRefresh: () -> Unit,
    onSearchChange: (String) -> Unit,
    onFilterChange: (AppFilter) -> Unit,
    onToggleDisable: (CarAppItem) -> Unit,
    onToggleFullscreen: (CarAppItem) -> Unit,
    onToggleGlobalFullscreen: (Boolean) -> Unit,
    onResetFullscreen: () -> Unit,
    onOpenAppPermissions: (CarAppItem) -> Unit,
    onDismissOtherPermissionDialog: () -> Unit,
    onToggleOtherPermission: (String) -> Unit,
    onApplyOtherPermissionBundle: (Set<String>) -> Unit,
    onConfirmGrantOtherApp: () -> Unit,
    onConfirmDisableSystemApp: () -> Unit,
    onDismissDisableDialog: () -> Unit
) {
    val colors = LocalAppleColors.current

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        contentPadding = PaddingValues(top = 12.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Header
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "应用权限",
                        style = MaterialTheme.typography.titleLarge.copy(fontSize = 23.sp, fontWeight = FontWeight.Bold),
                        color = colors.labelPrimary,
                        maxLines = 1
                    )
                }
                if (state.isConnected) {
                    IconButton(
                        onClick = onRefresh,
                        enabled = !state.isLoadingApps,
                        modifier = Modifier.size(48.dp)
                    ) {
                        if (state.isLoadingApps) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = colors.accentOnSurfaceText
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = "刷新应用列表",
                                tint = colors.accentOnSurfaceText
                            )
                        }
                    }
                }
            }
        }

        // Not connected empty state
        if (!state.isConnected) {
            item {
                InsetGroupedCard {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(22.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.LinkOff,
                            contentDescription = null,
                            tint = colors.labelTertiary,
                            modifier = Modifier.size(34.dp)
                        )
                        Text(
                            text = "尚未连接车机 ADB",
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.labelPrimary
                        )
                        Text(
                            text = "连接车机后即可读取全部车机应用（含中文名与图标），直接设置全屏显示、授予权限或停用/恢复应用。",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.labelSecondary,
                            softWrap = true
                        )
                        Spacer(Modifier.height(4.dp))
                        Button(
                            onClick = onGoToConnect,
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = colors.accent,
                                contentColor = Color.White
                            ),
                            modifier = Modifier.height(48.dp)
                        ) {
                            Text("前往连接车机", style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
            }
            return@LazyColumn
        }

        // Global Fullscreen & Policy Card
        item {
            SectionHeader("全屏显示策略（隐藏状态栏与底栏）", modifier = Modifier.padding(top = 4.dp))
            InsetGroupedCard {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "全局隐藏状态栏与底栏",
                            style = MaterialTheme.typography.bodyLarge,
                            color = colors.labelPrimary
                        )
                        Text(
                            text = if (state.policyControl.isGlobalFullscreen) {
                                "已开启全局全屏（immersive.full=*）"
                            } else if (state.policyControl.fullscreenPackages.isNotEmpty()) {
                                "当前已增量全屏 ${state.policyControl.fullscreenPackages.size} 个应用（互不覆盖）"
                            } else {
                                "默认显示；可在下方逐个为应用增量开启全屏"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.labelSecondary,
                            maxLines = 2,
                            softWrap = true
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Switch(
                        checked = state.policyControl.isGlobalFullscreen,
                        onCheckedChange = onToggleGlobalFullscreen,
                        enabled = !state.isUpdatingPolicy,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = colors.accent
                        )
                    )
                }

                if (state.policyControl.hasAnyFullscreen) {
                    HairlineDivider()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "策略：${state.policyControl.rawValue}",
                            style = MonoTechnicalStyle,
                            color = colors.labelSecondary,
                            maxLines = 2,
                            softWrap = true,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(
                            onClick = onResetFullscreen,
                            enabled = !state.isUpdatingPolicy,
                            modifier = Modifier.heightIn(min = 44.dp)
                        ) {
                            Text("恢复默认", color = colors.signalRed, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
        }

        // Inline status feedback or error
        if (state.appsFeedback != null || state.appsError != null) {
            item {
                val isErr = state.appsError != null
                val msg = state.appsError ?: state.appsFeedback.orEmpty()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (isErr) colors.signalRedSoftBg else colors.signalGreenSoftBg)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = if (isErr) Icons.Rounded.WarningAmber else Icons.Rounded.CheckCircle,
                        contentDescription = null,
                        tint = if (isErr) colors.signalRed else colors.signalGreen,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (isErr) colors.signalRed else colors.signalGreen,
                        softWrap = true,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // Search box & Scope Filter Bar
        item {
            OutlinedTextField(
                value = state.appSearchQuery,
                onValueChange = onSearchChange,
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                placeholder = {
                    Text("搜索中文应用名或包名（如：升级更新）…", style = MaterialTheme.typography.bodyMedium, color = colors.labelTertiary)
                },
                leadingIcon = {
                    Icon(Icons.Rounded.Search, contentDescription = null, tint = colors.labelSecondary)
                },
                trailingIcon = {
                    if (state.appSearchQuery.isNotEmpty()) {
                        IconButton(onClick = { onSearchChange("") }) {
                            Icon(Icons.Rounded.Close, contentDescription = "清除搜索", tint = colors.labelSecondary)
                        }
                    }
                },
                shape = RoundedCornerShape(14.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = colors.accent,
                    unfocusedBorderColor = colors.separator,
                    focusedContainerColor = colors.cardBackground,
                    unfocusedContainerColor = colors.cardBackground
                )
            )
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                AppFilter.entries.forEach { filter ->
                    val count = when (filter) {
                        AppFilter.THIRD_PARTY -> state.carApps.count { !it.isSystem }
                        AppFilter.SYSTEM -> state.carApps.count { it.isSystem }
                        AppFilter.DISABLED -> state.carApps.count { it.isDisabled }
                        AppFilter.FULLSCREEN -> state.carApps.count { it.isFullscreen }
                        AppFilter.ALL -> state.carApps.size
                    }
                    val selected = state.appFilter == filter
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(20.dp))
                            .background(if (selected) colors.accent else colors.cardBackground)
                            .clickable { onFilterChange(filter) }
                            .padding(horizontal = 14.dp, vertical = 9.dp)
                    ) {
                        Text(
                            text = "${filter.label} ($count)",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (selected) Color.White else colors.labelPrimary
                        )
                    }
                }
            }
        }

        // Loading indicator / Empty list / App rows
        if (state.isLoadingApps && state.carApps.isEmpty()) {
            item {
                InsetGroupedCard {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(20.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = colors.accent)
                        Spacer(Modifier.width(10.dp))
                        Text("正在读取车机已安装应用…", style = MaterialTheme.typography.bodyMedium, color = colors.labelSecondary)
                    }
                }
            }
        } else {
            val filtered = state.filteredCarApps
            if (filtered.isEmpty()) {
                item {
                    InsetGroupedCard {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(24.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = if (state.carApps.isEmpty()) "点击右上角刷新读取车机应用" else "当前筛选条件下没有匹配的应用",
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.labelSecondary
                            )
                        }
                    }
                }
            } else {
                items(filtered, key = { it.packageName }) { app ->
                    CarAppRowCard(
                        app = app,
                        isBusy = state.busyAppPackage == app.packageName,
                        onToggleDisable = { onToggleDisable(app) },
                        onToggleFullscreen = { onToggleFullscreen(app) },
                        onOpenPermissions = { onOpenAppPermissions(app) }
                    )
                }
            }
        }
    }

    // Confirmation dialog before disabling a system app
    val pendingApp = state.pendingDisableApp
    if (pendingApp != null) {
        DisableSystemAppDialog(
            app = pendingApp,
            onConfirm = onConfirmDisableSystemApp,
            onDismiss = onDismissDisableDialog
        )
    }

    // Integrated per-app permission checkbox modal directly inside「应用权限」tab
    if (state.showOtherPermissionDialog && state.otherGrantTargetPackage.isNotBlank()) {
        OtherAppPermissionDialog(
            appLabel = state.otherGrantTargetLabel.ifBlank { state.otherGrantTargetPackage },
            packageName = state.otherGrantTargetPackage,
            selectedIds = state.otherSelectedPermissionIds,
            onToggle = onToggleOtherPermission,
            onApplyBundle = onApplyOtherPermissionBundle,
            onConfirm = onConfirmGrantOtherApp,
            onDismiss = onDismissOtherPermissionDialog
        )
    }
}

@Composable
private fun CarAppRowCard(
    app: CarAppItem,
    isBusy: Boolean,
    onToggleDisable: () -> Unit,
    onToggleFullscreen: () -> Unit,
    onOpenPermissions: () -> Unit
) {
    val colors = LocalAppleColors.current

    InsetGroupedCard {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            // App Icon + Chinese Name + Package Name + Badges
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                CarAppIconBadge(app = app)

                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = app.displayName,
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = if (app.isDisabled) colors.labelSecondary else colors.labelPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = app.packageName,
                        style = MonoTechnicalStyle,
                        color = colors.labelSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Row(
                        modifier = Modifier.padding(top = 3.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        SmallBadge(
                            text = if (app.isSystem) "系统应用" else "第三方",
                            bg = colors.tertiarySurface,
                            fg = colors.labelSecondary
                        )
                        if (app.isFullscreen) {
                            SmallBadge(
                                text = "已全屏",
                                bg = colors.accentSoftBg,
                                fg = colors.accentOnSurfaceText
                            )
                        }
                        if (app.isDisabled) {
                            SmallBadge(
                                text = "已停用",
                                bg = colors.signalRedSoftBg,
                                fg = colors.signalRed
                            )
                        }
                    }
                }
            }

            // Three tactile action buttons: [全屏显示] [权限] [停用应用]
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                Button(
                    onClick = onToggleFullscreen,
                    enabled = !isBusy,
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (app.isFullscreen) colors.accent else colors.accentSoftBg,
                        contentColor = if (app.isFullscreen) Color.White else colors.accentOnSurfaceText
                    ),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                    modifier = Modifier
                        .weight(1.1f)
                        .heightIn(min = 42.dp)
                ) {
                    if (isBusy) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(15.dp),
                            strokeWidth = 2.dp,
                            color = if (app.isFullscreen) Color.White else colors.accentOnSurfaceText
                        )
                    } else {
                        Icon(
                            imageVector = if (app.isFullscreen) Icons.Rounded.FullscreenExit else Icons.Rounded.Fullscreen,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(3.dp))
                        Text(
                            text = if (app.isFullscreen) "取消全屏" else "全屏显示",
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1
                        )
                    }
                }

                Button(
                    onClick = onOpenPermissions,
                    enabled = !isBusy,
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.tertiarySurface,
                        contentColor = colors.accentOnSurfaceText
                    ),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                    modifier = Modifier
                        .weight(0.85f)
                        .heightIn(min = 42.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AdminPanelSettings,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(3.dp))
                    Text(
                        text = "权限",
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1
                    )
                }

                Button(
                    onClick = onToggleDisable,
                    enabled = !isBusy,
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (app.isDisabled) colors.signalGreenSoftBg else colors.signalRedSoftBg,
                        contentColor = if (app.isDisabled) colors.signalGreen else colors.signalRed
                    ),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                    modifier = Modifier
                        .weight(1.05f)
                        .heightIn(min = 42.dp)
                ) {
                    Icon(
                        imageVector = if (app.isDisabled) Icons.Rounded.PlayArrow else Icons.Rounded.Block,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(3.dp))
                    Text(
                        text = if (app.isDisabled) "恢复启用" else "停用应用",
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

private val ICON_FALLBACK_PALETTE = listOf(
    Color(0xFF0A84FF),
    Color(0xFF30D158),
    Color(0xFFFF9F0A),
    Color(0xFF5E5CE6),
    Color(0xFF00B8D9),
    Color(0xFFFF375F),
    Color(0xFF64D2FF),
    Color(0xFFBF5AF2)
)

@Composable
private fun CarAppIconBadge(app: CarAppItem) {
    val bmp = remember(app.iconPath) {
        val path = app.iconPath
        if (path.isNullOrBlank()) null
        else runCatching { BitmapFactory.decodeFile(path)?.asImageBitmap() }.getOrNull()
    }
    if (bmp != null) {
        Image(
            bitmap = bmp,
            contentDescription = app.displayName,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(11.dp))
        )
    } else {
        val bg = remember(app.packageName) {
            ICON_FALLBACK_PALETTE[abs(app.packageName.hashCode()) % ICON_FALLBACK_PALETTE.size]
        }
        val glyph = remember(app.displayName) {
            val trimmed = app.displayName.trim()
            if (trimmed.isEmpty()) "A" else trimmed.first().uppercase()
        }
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(11.dp))
                .background(bg.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = glyph,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = bg
            )
        }
    }
}

@Composable
private fun SmallBadge(text: String, bg: Color, fg: Color) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(bg)
            .padding(horizontal = 7.dp, vertical = 2.dp)
    ) {
        Text(text = text, style = MaterialTheme.typography.labelSmall, color = fg)
    }
}

@Composable
private fun DisableSystemAppDialog(
    app: CarAppItem,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    val colors = LocalAppleColors.current
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.cardBackground,
        icon = {
            Icon(
                imageVector = Icons.Rounded.WarningAmber,
                contentDescription = "停用系统应用确认",
                tint = if (app.isCriticalSystem) colors.signalRed else colors.signalAmber,
                modifier = Modifier.size(30.dp)
            )
        },
        title = {
            Text(
                text = if (app.isCriticalSystem) "谨慎：停用核心系统组件？" else "确认停用系统应用？",
                style = MaterialTheme.typography.titleMedium,
                color = colors.labelPrimary
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = if (app.isCriticalSystem) {
                        "「${app.displayName}」属于车机核心系统组件，停用可能导致界面异常或黑屏！"
                    } else {
                        "将通过 ADB 停用「${app.displayName}」（不会卸载，可随时在「已停用」分类中一键恢复启用）。"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.labelPrimary
                )
                Text(
                    text = app.packageName,
                    style = MonoTechnicalStyle,
                    color = colors.labelSecondary
                )
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.signalRed,
                    contentColor = Color.White
                )
            ) {
                Text("确认停用")
            }
        },
        dismissButton = {
            OutlinedButton(onClick = onDismiss, shape = RoundedCornerShape(10.dp)) {
                Text("取消", color = colors.labelPrimary)
            }
        }
    )
}

@Composable
private fun OtherAppPermissionDialog(
    appLabel: String,
    packageName: String,
    selectedIds: Set<String>,
    onToggle: (String) -> Unit,
    onApplyBundle: (Set<String>) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    val colors = LocalAppleColors.current
    val allIds = remember { CarPermissionGrantManager.ALL_SPECS.map { it.id }.toSet() }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.cardBackground,
        title = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = "勾选要授予的权限",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = colors.labelPrimary,
                    textAlign = TextAlign.Center
                )
                Text(
                    text = "$appLabel ($packageName)",
                    style = MonoTechnicalStyle,
                    color = colors.labelSecondary,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 390.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    PermBundlePill(
                        text = "全选 (${allIds.size})",
                        selected = selectedIds.size == allIds.size,
                        onClick = { onApplyBundle(allIds) }
                    )
                    PermBundlePill(
                        text = "常用 (${CarPermissionGrantManager.CATOOL_RECOMMENDED_IDS.size})",
                        selected = selectedIds == CarPermissionGrantManager.CATOOL_RECOMMENDED_IDS,
                        onClick = { onApplyBundle(CarPermissionGrantManager.CATOOL_RECOMMENDED_IDS) }
                    )
                    PermBundlePill(
                        text = "清空",
                        selected = false,
                        onClick = { onApplyBundle(emptySet()) }
                    )
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState())
                ) {
                    PermissionGroup.entries.forEach { group ->
                        val specs = CarPermissionGrantManager.ALL_SPECS.filter { it.group == group }
                        Text(
                            text = group.label,
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.accentOnSurfaceText,
                            modifier = Modifier.padding(top = 8.dp, bottom = 4.dp)
                        )
                        specs.forEach { spec ->
                            AppPermissionCheckRow(
                                spec = spec,
                                checked = spec.id in selectedIds,
                                onToggle = { onToggle(spec.id) }
                            )
                        }
                    }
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
                    enabled = selectedIds.isNotEmpty(),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.accent,
                        contentColor = Color.White
                    ),
                    modifier = Modifier
                        .weight(1.2f)
                        .height(46.dp)
                ) {
                    Text("确定授权 (${selectedIds.size})", style = MaterialTheme.typography.labelLarge, maxLines = 1)
                }
            }
        }
    )
}

@Composable
private fun AppPermissionCheckRow(
    spec: CarPermissionSpec,
    checked: Boolean,
    onToggle: () -> Unit
) {
    val colors = LocalAppleColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onToggle)
            .padding(horizontal = 6.dp, vertical = 8.dp),
        verticalAlignment = Alignment.Top
    ) {
        Icon(
            imageVector = if (checked) Icons.Rounded.CheckBox else Icons.Rounded.CheckBoxOutlineBlank,
            contentDescription = if (checked) "已勾选" else "未勾选",
            tint = if (checked) colors.accent else colors.labelTertiary,
            modifier = Modifier
                .padding(top = 1.dp)
                .size(21.dp)
        )
        Spacer(Modifier.width(8.dp))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = spec.title,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontWeight = if (checked) FontWeight.SemiBold else FontWeight.Normal
                ),
                color = colors.labelPrimary
            )
            Text(
                text = spec.description,
                style = MaterialTheme.typography.bodySmall,
                color = colors.labelSecondary
            )
        }
    }
}

@Composable
private fun PermBundlePill(
    text: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val colors = LocalAppleColors.current
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(18.dp))
            .background(if (selected) colors.accentSoftBg else colors.tertiarySurface)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium.copy(
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
            ),
            color = if (selected) colors.accentOnSurfaceText else colors.labelSecondary,
            maxLines = 1
        )
    }
}
