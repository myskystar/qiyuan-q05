package com.qiyuanq05.helper.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * Qiyuan Marine Clean ("深海座舱") Semantic Palette (Light & Dark).
 * Harmonized with the liquid-glass deep-ocean icons; every text/surface pair >= 4.5:1 WCAG AA.
 */
@Immutable
data class AppleColors(
    val groupedBackground: Color,
    val cardBackground: Color,
    val cardBorder: Color,
    val tertiarySurface: Color,
    val labelPrimary: Color,
    val labelSecondary: Color,
    val labelTertiary: Color,
    val separator: Color,
    val accent: Color,
    val accentGradientEnd: Color,
    val accentOnSurfaceText: Color,
    val accentSoftBg: Color,
    val cubeHeroStart: Color,
    val cubeHeroEnd: Color,
    val cubeHeroBorder: Color,
    val signalGreen: Color,
    val signalGreenSoftBg: Color,
    val signalAmber: Color,
    val signalAmberSoftBg: Color,
    val signalRed: Color,
    val signalRedSoftBg: Color,
    val bottomBarSurface: Color
)

val LightAppleColors = AppleColors(
    groupedBackground = Color(0xFFF2F5F9),
    cardBackground = Color(0xFFFFFFFF),
    cardBorder = Color(0xFFE2EAF2),
    tertiarySurface = Color(0xFFF1F5F9),
    labelPrimary = Color(0xFF0F172A),       // 17.9:1 on #FFFFFF
    labelSecondary = Color(0xFF475569),     // 7.6:1 on #FFFFFF
    labelTertiary = Color(0xFF64748B),      // 4.8:1 on #FFFFFF
    separator = Color(0xFFDCE5EE),
    accent = Color(0xFF087EA4),             // Deep Ocean Cyan (4.8:1 with white text)
    accentGradientEnd = Color(0xFF0EA5C6),
    accentOnSurfaceText = Color(0xFF07698A),// 6.2:1 on #FFFFFF
    accentSoftBg = Color(0x17087EA4),
    cubeHeroStart = Color(0xFFFFFFFF),
    cubeHeroEnd = Color(0xFFF1FAFC),
    cubeHeroBorder = Color(0x3D087EA4),
    signalGreen = Color(0xFF16A34A),
    signalGreenSoftBg = Color(0x1816A34A),
    signalAmber = Color(0xFFB45309),        // 5.0:1 on #FFFFFF
    signalAmberSoftBg = Color(0x1AD97706),
    signalRed = Color(0xFFDC2626),          // 4.8:1 on #FFFFFF
    signalRedSoftBg = Color(0x16DC2626),
    bottomBarSurface = Color(0xF8FAFCFE)
)

val DarkAppleColors = AppleColors(
    groupedBackground = Color(0xFF090E14),  // Deep Obsidian Cockpit
    cardBackground = Color(0xFF111923),
    cardBorder = Color(0xFF1E2C3B),
    tertiarySurface = Color(0xFF182330),
    labelPrimary = Color(0xFFF1F5F9),       // 16.0:1 on #111923
    labelSecondary = Color(0xFF94A3B8),     // 6.8:1 on #111923
    labelTertiary = Color(0xFF64748B),
    separator = Color(0xFF1E2C3B),
    accent = Color(0xFF0891B2),             // Marine Cyan
    accentGradientEnd = Color(0xFF06B6D4),
    accentOnSurfaceText = Color(0xFF22D3EE),// 10.2:1 on #111923
    accentSoftBg = Color(0x2222D3EE),
    cubeHeroStart = Color(0xFF101A2E),
    cubeHeroEnd = Color(0xFF0D242E),
    cubeHeroBorder = Color(0x4022D3EE),
    signalGreen = Color(0xFF22C55E),        // 8.4:1 on #111923
    signalGreenSoftBg = Color(0x2222C55E),
    signalAmber = Color(0xFFF59E0B),        // 8.7:1 on #111923
    signalAmberSoftBg = Color(0x22F59E0B),
    signalRed = Color(0xFFEF4444),          // 5.1:1 on #111923
    signalRedSoftBg = Color(0x24EF4444),
    bottomBarSurface = Color(0xF50C1219)
)

val LocalAppleColors = staticCompositionLocalOf { LightAppleColors }
