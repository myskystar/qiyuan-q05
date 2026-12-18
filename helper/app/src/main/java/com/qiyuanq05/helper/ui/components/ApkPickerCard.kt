package com.qiyuanq05.helper.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.qiyuanq05.helper.model.InstallerUiState
import com.qiyuanq05.helper.ui.theme.LocalAppleColors
import com.qiyuanq05.helper.ui.theme.MonoTechnicalStyle
import com.qiyuanq05.helper.viewmodel.InstallerViewModel

@Composable
fun ApkPickerCard(
    state: InstallerUiState,
    onPickApk: () -> Unit
) {
    val colors = LocalAppleColors.current
    val apk = state.selectedApk

    InsetGroupedCard {
        if (apk == null && !state.isLoadingApk) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = !state.isInstalling) { onPickApk() }
                    .padding(horizontal = 16.dp, vertical = 18.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(colors.accentSoftBg),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.FolderOpen,
                        contentDescription = null,
                        tint = colors.accentOnSurfaceText,
                        modifier = Modifier.size(23.dp)
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column {
                    Text(
                        text = "选择 APK 软件包",
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.accentOnSurfaceText
                    )
                    Text(
                        text = "点击从手机本地浏览并加载 APK",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.labelSecondary
                    )
                }
            }
        } else if (apk != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val bmp = remember(apk.iconBitmap) { apk.iconBitmap?.asImageBitmap() }
                if (bmp != null) {
                    Image(
                        bitmap = bmp,
                        contentDescription = apk.appLabel,
                        modifier = Modifier
                            .size(48.dp)
                            .clip(RoundedCornerShape(12.dp))
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(colors.tertiarySurface),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Android,
                            contentDescription = null,
                            tint = colors.signalGreen,
                            modifier = Modifier.size(26.dp)
                        )
                    }
                }

                Spacer(Modifier.width(12.dp))

                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = apk.appLabel,
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.labelPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${apk.displayFileName} · ${InstallerViewModel.formatBytes(apk.fileSizeBytes)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.labelSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                TextButton(
                    onClick = onPickApk,
                    enabled = !state.isInstalling,
                    modifier = Modifier.heightIn(min = 44.dp)
                ) {
                    Text(
                        text = "更换",
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.accentOnSurfaceText
                    )
                }
            }

        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(20.dp),
                    strokeWidth = 2.dp,
                    color = colors.accent
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = "正在读取 APK 软件包…",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.labelPrimary
                )
            }
        }

        if (state.apkError != null) {
            HairlineDivider(startIndentDp = 0)
            Text(
                text = state.apkError,
                style = MaterialTheme.typography.bodySmall,
                color = colors.signalRed,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            )
        }
    }
}

/**
 * Dedicated dynamic inspection card displayed separately below ApkPickerCard:
 * automatically recognizes package name, version, SDK level, and packer/hardening status.
 */
@Composable
fun ApkInspectionStatusCard(state: InstallerUiState) {
    val colors = LocalAppleColors.current
    val apk = state.selectedApk

    AnimatedVisibility(
        visible = state.isLoadingApk || apk != null,
        enter = expandVertically() + fadeIn(),
        exit = shrinkVertically() + fadeOut()
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Spacer(Modifier.height(10.dp))
            InsetGroupedCard {
                if (state.isLoadingApk) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = colors.accent
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = "正在自动识别包名、版本并检测加固特征…",
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.labelSecondary
                        )
                    }
                } else if (apk != null) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "软件包信息与加固检测",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.accentOnSurfaceText,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth()
                        )

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(colors.tertiarySurface)
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            InspectionMetaRow(label = "应用包名", value = apk.packageName, mono = true)
                            InspectionMetaRow(
                                label = "版本信息",
                                value = "v${apk.versionName} (Code ${apk.versionCode}) · minSdk ${apk.minSdk}",
                                mono = false
                            )
                        }

                        val packer = apk.packerResult
                        if (packer.isPacked) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(colors.signalAmberSoftBg)
                                    .padding(12.dp),
                                verticalAlignment = Alignment.Top
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.WarningAmber,
                                    contentDescription = "加固风险警告",
                                    tint = colors.signalAmber,
                                    modifier = Modifier
                                        .padding(top = 1.dp)
                                        .size(20.dp)
                                )
                                Spacer(Modifier.width(10.dp))
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(
                                        text = "检测到已加固（${packer.packerName ?: "未知加壳"}）",
                                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                        color = colors.signalAmber
                                    )
                                    Text(
                                        text = "部分加固壳带完整性校验，在部分系统上可能影响安装或运行。",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.labelPrimary
                                    )
                                    if (packer.matchedIndicators.isNotEmpty()) {
                                        Text(
                                            text = "特征：${packer.matchedIndicators.joinToString("、")}",
                                            style = MonoTechnicalStyle,
                                            color = colors.labelSecondary
                                        )
                                    }
                                }
                            }
                        } else {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(colors.signalGreenSoftBg)
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.VerifiedUser,
                                    contentDescription = "未检测到加固",
                                    tint = colors.signalGreen,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = "未发现加固壳特征",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.signalGreen,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun InspectionMetaRow(
    label: String,
    value: String,
    mono: Boolean
) {
    val colors = LocalAppleColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = colors.labelSecondary
        )
        Text(
            text = value,
            style = if (mono) MonoTechnicalStyle else MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
            color = colors.labelPrimary,
            textAlign = TextAlign.End,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
    }
}
