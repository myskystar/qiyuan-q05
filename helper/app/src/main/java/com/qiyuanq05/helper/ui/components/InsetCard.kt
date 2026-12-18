package com.qiyuanq05.helper.ui.components

import androidx.compose.foundation.border
import androidx.compose.ui.graphics.luminance
import androidx.compose.runtime.getValue
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.offset
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qiyuanq05.helper.ui.theme.LocalAppleColors

@Composable
fun SectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    emphasized: Boolean = false
) {
    val colors = LocalAppleColors.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = if (emphasized) 20.dp else 18.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        HorizontalDivider(
            modifier = Modifier.weight(1f),
            thickness = 0.75.dp,
            color = colors.separator
        )
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = if (emphasized) colors.accentSoftBg else colors.cardBackground,
            border = BorderStroke(
                width = if (emphasized) 1.dp else 0.75.dp,
                color = if (emphasized) colors.cubeHeroBorder else colors.cardBorder
            ),
            tonalElevation = 0.dp,
            shadowElevation = 0.dp
        ) {
            Text(
                text = title,
                style = if (emphasized) {
                    MaterialTheme.typography.titleMedium.copy(
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold
                    )
                } else {
                    MaterialTheme.typography.labelMedium.copy(
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Bold
                    )
                },
                color = if (emphasized) colors.accentOnSurfaceText else colors.labelPrimary,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(
                    horizontal = if (emphasized) 18.dp else 14.dp,
                    vertical = if (emphasized) 6.dp else 5.dp
                )
            )
        }
        HorizontalDivider(
            modifier = Modifier.weight(1f),
            thickness = 0.75.dp,
            color = colors.separator
        )
    }
}

@Composable
fun InsetGroupedCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    val colors = LocalAppleColors.current
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = colors.cardBackground,
        border = BorderStroke(1.dp, colors.cardBorder),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp
    ) {
        Column(modifier = Modifier.fillMaxWidth(), content = content)
    }
}

@Composable
fun QiyuanCubeHeroCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    val colors = LocalAppleColors.current
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = Color.Transparent,
        border = BorderStroke(1.dp, colors.cubeHeroBorder),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.linearGradient(
                        colors = listOf(colors.cubeHeroStart, colors.cubeHeroEnd)
                    )
                ),
            content = content
        )
    }
}

@Composable
fun HeaderPillAction(
    icon: ImageVector,
    label: String,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalAppleColors.current
    Box(
        modifier = modifier
            .heightIn(min = 44.dp)
            .clip(RoundedCornerShape(20.dp))
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = colors.accentSoftBg,
            border = BorderStroke(0.75.dp, colors.cubeHeroBorder),
            tonalElevation = 0.dp,
            shadowElevation = 0.dp
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = contentDescription,
                    tint = colors.accentOnSurfaceText,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.sp),
                    color = colors.accentOnSurfaceText,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
fun HairlineDivider(
    modifier: Modifier = Modifier,
    startIndentDp: Int = 16
) {
    val colors = LocalAppleColors.current
    HorizontalDivider(
        modifier = modifier.padding(start = startIndentDp.dp),
        thickness = 0.5.dp,
        color = colors.separator
    )
}

@Composable
fun <T> AppleSegmentedControl(
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalAppleColors.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(colors.tertiarySurface)
            .padding(3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        options.forEach { (value, label) ->
            val isSelected = value == selected
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(40.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(if (isSelected) colors.cardBackground else colors.tertiarySurface)
                    .clickable(role = Role.Tab) { onSelect(value) },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium
                    ),
                    color = if (isSelected) colors.labelPrimary else colors.labelSecondary
                )
            }
        }
    }
}

/**
 * 启源魔方风格胶囊开关（对齐 CubeUiKit.styleSwitch）：
 * 开：深蓝胶囊 #1A56DB + 纯白圆钮；关：浅灰胶囊 #E2E8F0 + 近白描边 #F8FAFC（深色 #334155 / #94A3B8）+ 白色圆钮。
 */
@Composable
fun CubeCapsuleSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalAppleColors.current
    val dark = colors.groupedBackground.luminance() < 0.35f
    val trackColor = when {
        checked -> Color(0xFF1A56DB)
        dark -> Color(0xFF334155)
        else -> Color(0xFFE2E8F0)
    }
    val borderColor = when {
        checked -> Color.Transparent
        dark -> Color(0xFF94A3B8)
        else -> Color(0xFFF8FAFC)
    }
    val thumbColor = if (!checked && dark) Color(0xFFE2E8F0) else Color.White
    val thumbOffset by animateDpAsState(
        targetValue = if (checked) 24.dp else 0.dp,
        label = "cubeCapsuleThumb"
    )
    Box(
        modifier = modifier.size(width = 54.dp, height = 34.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        // 点击区域 = 胶囊轨道本身（30dp 高、15dp 圆角），水波纹/点击反馈不会比胶囊大一圈
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(30.dp)
                .clip(RoundedCornerShape(15.dp))
                .background(trackColor)
                .border(1.dp, borderColor, RoundedCornerShape(15.dp))
                .clickable(role = Role.Switch) { onCheckedChange(!checked) }
        )
        Box(
            modifier = Modifier
                .padding(start = 3.dp)
                .offset(x = thumbOffset)
                .size(24.dp)
                .clip(CircleShape)
                .background(thumbColor)
        )
    }
}
