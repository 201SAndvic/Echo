package app.resound.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/** 回音贝主题，浅色使用靛蓝文字和雾蓝底，深色使用浅丁香与蓝黑底。 */
@Immutable
data class RsColors(
    val background: Color,
    val card: Color,
    val cardPressed: Color,
    val text: Color,
    val textSecondary: Color,
    val textTertiary: Color,
    val separator: Color,
    val accent: Color,
    val accentSoft: Color,
    val good: Color,
    val warning: Color,
    val critical: Color,
    val shadow: Color,
    /** 弹出面板、提示条的底色（比卡片再亮一级）；日间同卡片 */
    val elevated: Color,
    /** 按钮、输入框和标签的底色 */
    val fill: Color,
    /** 主题色上的前景色 */
    val onAccent: Color,
    /** 选中状态的底色 */
    val selected: Color,
    /** 选中状态上的文字 */
    val onSelected: Color,
    /** 分段切换器底色 */
    val track: Color,
    /** 分段切换器选中项底色 */
    val trackThumb: Color,
    /** 卡片描边 */
    val hairline: Color,
    /** 主要按钮底色 */
    val primary: Color,
    /** 主要按钮上的文字 */
    val onPrimary: Color,
    val isDark: Boolean,
)

val LightRs = RsColors(
    background = Color(0xFFF4F5FB),
    card = Color(0xFFFFFFFF),
    cardPressed = Color(0xFFEBECF7),
    text = Color(0xFF202337),
    textSecondary = Color(0xFF515970),
    textTertiary = Color(0xFF626A81),
    separator = Color(0xFFDBDFED),
    accent = Color(0xFF555CA8),
    accentSoft = Color(0xFFE7E8FB),
    good = Color(0xFF247253),
    warning = Color(0xFF8C5A14),
    critical = Color(0xFFB63850),
    shadow = Color(0x1A34386B),
    elevated = Color(0xFFFFFFFF),
    fill = Color(0xFFEFF0F8),
    onAccent = Color(0xFFFFFFFF),
    selected = Color(0xFF565DA9),
    onSelected = Color(0xFFFFFFFF),
    track = Color(0xFFE4E6F2),
    trackThumb = Color(0xFFFFFFFF),
    hairline = Color(0x00000000),
    primary = Color(0xFF555CA8),
    onPrimary = Color(0xFFFFFFFF),
    isDark = false,
)

val DarkRs = RsColors(
    background = Color(0xFF0E101A),
    card = Color(0xFF191C2B),
    cardPressed = Color(0xFF272B40),
    text = Color(0xFFF0F1FA),
    textSecondary = Color(0xFFBCC3D9),
    textTertiary = Color(0xFF9BA4BE),
    separator = Color(0xFF34394E),
    accent = Color(0xFFBEBDFF),
    accentSoft = Color(0xFF323453),
    good = Color(0xFF81CEAA),
    warning = Color(0xFFE9BF7A),
    critical = Color(0xFFFF9EAE),
    shadow = Color(0x00000000),
    elevated = Color(0xFF24283B),
    fill = Color(0xFF31354A),
    onAccent = Color(0xFF22243D),
    selected = Color(0xFF484B77),
    onSelected = Color(0xFFEEEEFF),
    track = Color(0xFF303448),
    trackThumb = Color(0xFF434862),
    hairline = Color(0xFF2B3044),
    primary = Color(0xFFBEBDFF),
    onPrimary = Color(0xFF22243D),
    isDark = true,
)

/** 字号层级（澎湃 OS 默认字体即 MiSans，不另外打包字体）。 */
object RsType {
    // 文字在行高里上下居中：中文字体在胶囊、按钮里不偏上偏下，系统字体调大后也对齐。
    private val centered = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None)
    val largeTitle = TextStyle(lineHeightStyle = centered, fontSize = 32.sp, lineHeight = 38.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.2.sp)
    val title = TextStyle(lineHeightStyle = centered, fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold)
    val headline = TextStyle(lineHeightStyle = centered, fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold)
    val body = TextStyle(lineHeightStyle = centered, fontSize = 15.sp, lineHeight = 21.sp)
    val subhead = TextStyle(lineHeightStyle = centered, fontSize = 13.sp, lineHeight = 18.sp)
    val caption = TextStyle(lineHeightStyle = centered, fontSize = 12.sp, lineHeight = 16.sp)
    val number = TextStyle(lineHeightStyle = centered, fontSize = 26.sp, lineHeight = 30.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.3).sp)
    val section = TextStyle(lineHeightStyle = centered, fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.4.sp)
}

/**
 * 系统字体调大时，给空间固定的小部件（状态小方块、侧边刻度、角标）限制最大放大倍数。正文不要用。
 */
@Composable
fun CapFontScale(max: Float, content: @Composable () -> Unit) {
    val d = LocalDensity.current
    if (d.fontScale <= max) content()
    else CompositionLocalProvider(LocalDensity provides Density(d.density, max), content = content)
}

/** 跟着系统字体一起放大的尺寸（用于和文字配套的图标、小方块），最多放大 [max] 倍。 */
@Composable
fun scaledDp(base: Dp, max: Float = 1.5f): Dp = base * LocalDensity.current.fontScale.coerceIn(1f, max)

enum class ThemeMode { System, Light, Dark }

val LocalRs = staticCompositionLocalOf { LightRs }

object Rs {
    val colors: RsColors
        @Composable get() = LocalRs.current
}

@Composable
fun ResoundTheme(mode: ThemeMode = ThemeMode.System, content: @Composable () -> Unit) {
    val dark = when (mode) {
        ThemeMode.System -> isSystemInDarkTheme()
        ThemeMode.Light -> false
        ThemeMode.Dark -> true
    }
    val hx = if (dark) DarkRs else LightRs
    val material = (if (dark) darkColorScheme() else lightColorScheme()).copy(
        primary = hx.primary, onPrimary = hx.onPrimary,
        primaryContainer = hx.accentSoft, onPrimaryContainer = hx.accent,
        secondary = hx.accent, onSecondary = hx.onAccent,
        secondaryContainer = hx.selected, onSecondaryContainer = hx.onSelected,
        tertiary = hx.accent, onTertiary = hx.onAccent,
        tertiaryContainer = hx.accentSoft, onTertiaryContainer = hx.accent,
        background = hx.background, onBackground = hx.text,
        surface = hx.card, onSurface = hx.text, surfaceTint = hx.accent,
        surfaceVariant = hx.fill, onSurfaceVariant = hx.textSecondary,
        surfaceContainerLowest = hx.background, surfaceContainerLow = hx.card,
        surfaceContainer = hx.elevated, surfaceContainerHigh = hx.fill, surfaceContainerHighest = hx.track,
        outline = hx.textTertiary, outlineVariant = hx.separator,
        error = hx.critical, onError = if (dark) DarkRs.background else Color.White,
        inverseSurface = if (dark) LightRs.card else DarkRs.elevated,
        inverseOnSurface = if (dark) LightRs.text else DarkRs.text,
        inversePrimary = if (dark) LightRs.accent else DarkRs.accent,
    )
    CompositionLocalProvider(LocalRs provides hx) {
        MaterialTheme(colorScheme = material, content = content)
    }
}

/**
 * 在颜色原有透明度上再按比例变淡。主题里夜间的文字、分隔线等本身就是半透明的，
 * 直接 copy(alpha = x) 会把它们变回不透明（例如分隔线变成纯白），所以一律用 fade。
 */
fun Color.fade(fraction: Float): Color = copy(alpha = alpha * fraction)
