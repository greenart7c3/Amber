package com.greenart7c3.nostrsigner.models

import android.os.Build
import androidx.annotation.ColorInt
import androidx.annotation.DrawableRes
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.toArgb
import com.greenart7c3.nostrsigner.R
import com.greenart7c3.nostrsigner.commonsui.Res
import com.greenart7c3.nostrsigner.commonsui.app_icon_color_amber
import com.greenart7c3.nostrsigner.commonsui.app_icon_color_blue
import com.greenart7c3.nostrsigner.commonsui.app_icon_color_green
import com.greenart7c3.nostrsigner.commonsui.app_icon_color_monochrome
import com.greenart7c3.nostrsigner.commonsui.app_icon_color_purple
import com.greenart7c3.nostrsigner.commonsui.app_icon_color_red
import com.greenart7c3.nostrsigner.commonsui.app_icon_style_classic
import com.greenart7c3.nostrsigner.commonsui.app_icon_style_dark
import com.greenart7c3.nostrsigner.commonsui.app_icon_style_default
import com.greenart7c3.nostrsigner.commonsui.app_icon_style_filled
import com.greenart7c3.nostrsigner.commonsui.app_icon_style_key
import com.greenart7c3.nostrsigner.commonsui.app_icon_style_silver
import org.jetbrains.compose.resources.StringResource

enum class AppIconStyle(
    val aliasSegment: String,
    val labelRes: StringResource,
) {
    DEFAULT("Default", Res.string.app_icon_style_default),
    CLASSIC("Classic", Res.string.app_icon_style_classic),
    SILVER("Silver", Res.string.app_icon_style_silver),
    DARK("Dark", Res.string.app_icon_style_dark),
    FILLED("Filled", Res.string.app_icon_style_filled),
    KEY("Key", Res.string.app_icon_style_key),
}

enum class AppIconColor(
    val aliasSegment: String,
    val labelRes: StringResource,
    val swatchColor: Color,
    val filledBackgroundColor: Color,
    val classicBackgroundColor: Color = filledBackgroundColor,
) {
    AMBER("Amber", Res.string.app_icon_color_amber, Color(0xFFFCC800), Color(0xFFE59800), Color(0xFFFFBE01)),
    PURPLE("Purple", Res.string.app_icon_color_purple, Color(0xFF8B5CF6), Color(0xFF6D28D9)),
    BLUE("Blue", Res.string.app_icon_color_blue, Color(0xFF3B82F6), Color(0xFF1D4ED8)),
    GREEN("Green", Res.string.app_icon_color_green, Color(0xFF22C55E), Color(0xFF15803D)),
    RED("Red", Res.string.app_icon_color_red, Color(0xFFEF4444), Color(0xFFB91C1C)),
    MONOCHROME("Monochrome", Res.string.app_icon_color_monochrome, Color(0xFF71717A), Color(0xFF27272A)),
}

@Immutable
data class AppIconSelection(
    val style: AppIconStyle = AppIconStyle.DEFAULT,
    val color: AppIconColor = AppIconColor.AMBER,
) {
    val aliasSimpleName: String
        get() = if (this == DEFAULT) {
            "MainActivity"
        } else {
            "MainActivity${style.aliasSegment}${color.aliasSegment}"
        }

    val aliasClassName: String
        get() = "$ALIAS_PACKAGE.$aliasSimpleName"

    internal val mipmapName: String
        get() = if (this == DEFAULT) {
            "ic_launcher"
        } else {
            "ic_launcher_${style.name.lowercase()}_${color.name.lowercase()}"
        }

    val previewBackgroundBrush: Brush
        get() = when (style) {
            AppIconStyle.DEFAULT -> SolidColor(Color.White)
            AppIconStyle.CLASSIC -> SolidColor(color.classicBackgroundColor)
            AppIconStyle.SILVER -> SilverGradientBrush
            AppIconStyle.DARK, AppIconStyle.KEY -> SolidColor(DarkIconBackground)
            AppIconStyle.FILLED -> SolidColor(color.filledBackgroundColor)
        }

    @get:DrawableRes
    val foregroundDrawableRes: Int
        get() = when (style) {
            AppIconStyle.DEFAULT, AppIconStyle.SILVER, AppIconStyle.DARK -> gemForegroundFor(color)
            AppIconStyle.CLASSIC -> R.drawable.ic_launcher_classic_foreground
            AppIconStyle.FILLED -> R.drawable.ic_launcher_foreground_white
            AppIconStyle.KEY -> keyForegroundFor(color)
        }

    @get:DrawableRes
    val notificationIconRes: Int
        get() = when (style) {
            AppIconStyle.DEFAULT, AppIconStyle.SILVER, AppIconStyle.DARK, AppIconStyle.FILLED -> R.drawable.ic_notification
            AppIconStyle.CLASSIC -> R.drawable.ic_notification_classic
            AppIconStyle.KEY -> R.drawable.ic_notification_key
        }

    @get:ColorInt
    val notificationColor: Int
        get() = color.filledBackgroundColor.toArgb()

    @get:DrawableRes
    val launcherMipmapRes: Int
        get() = when (style) {
            AppIconStyle.DEFAULT -> defaultMipmapFor(color)
            AppIconStyle.CLASSIC -> classicMipmapFor(color)
            AppIconStyle.SILVER -> silverMipmapFor(color)
            AppIconStyle.DARK -> darkMipmapFor(color)
            AppIconStyle.FILLED -> filledMipmapFor(color)
            AppIconStyle.KEY -> keyMipmapFor(color)
        }

    @DrawableRes
    internal fun smallIconRes(sdkInt: Int = Build.VERSION.SDK_INT): Int = if (sdkInt >= Build.VERSION_CODES.CINNAMON_BUN) {
        launcherMipmapRes
    } else {
        notificationIconRes
    }

    private fun defaultMipmapFor(color: AppIconColor): Int = when (color) {
        AppIconColor.AMBER -> R.mipmap.ic_launcher
        AppIconColor.PURPLE -> R.mipmap.ic_launcher_default_purple
        AppIconColor.BLUE -> R.mipmap.ic_launcher_default_blue
        AppIconColor.GREEN -> R.mipmap.ic_launcher_default_green
        AppIconColor.RED -> R.mipmap.ic_launcher_default_red
        AppIconColor.MONOCHROME -> R.mipmap.ic_launcher_default_monochrome
    }

    private fun classicMipmapFor(color: AppIconColor): Int = when (color) {
        AppIconColor.AMBER -> R.mipmap.ic_launcher_classic_amber
        AppIconColor.PURPLE -> R.mipmap.ic_launcher_classic_purple
        AppIconColor.BLUE -> R.mipmap.ic_launcher_classic_blue
        AppIconColor.GREEN -> R.mipmap.ic_launcher_classic_green
        AppIconColor.RED -> R.mipmap.ic_launcher_classic_red
        AppIconColor.MONOCHROME -> R.mipmap.ic_launcher_classic_monochrome
    }

    private fun silverMipmapFor(color: AppIconColor): Int = when (color) {
        AppIconColor.AMBER -> R.mipmap.ic_launcher_silver_amber
        AppIconColor.PURPLE -> R.mipmap.ic_launcher_silver_purple
        AppIconColor.BLUE -> R.mipmap.ic_launcher_silver_blue
        AppIconColor.GREEN -> R.mipmap.ic_launcher_silver_green
        AppIconColor.RED -> R.mipmap.ic_launcher_silver_red
        AppIconColor.MONOCHROME -> R.mipmap.ic_launcher_silver_monochrome
    }

    private fun darkMipmapFor(color: AppIconColor): Int = when (color) {
        AppIconColor.AMBER -> R.mipmap.ic_launcher_dark_amber
        AppIconColor.PURPLE -> R.mipmap.ic_launcher_dark_purple
        AppIconColor.BLUE -> R.mipmap.ic_launcher_dark_blue
        AppIconColor.GREEN -> R.mipmap.ic_launcher_dark_green
        AppIconColor.RED -> R.mipmap.ic_launcher_dark_red
        AppIconColor.MONOCHROME -> R.mipmap.ic_launcher_dark_monochrome
    }

    private fun filledMipmapFor(color: AppIconColor): Int = when (color) {
        AppIconColor.AMBER -> R.mipmap.ic_launcher_filled_amber
        AppIconColor.PURPLE -> R.mipmap.ic_launcher_filled_purple
        AppIconColor.BLUE -> R.mipmap.ic_launcher_filled_blue
        AppIconColor.GREEN -> R.mipmap.ic_launcher_filled_green
        AppIconColor.RED -> R.mipmap.ic_launcher_filled_red
        AppIconColor.MONOCHROME -> R.mipmap.ic_launcher_filled_monochrome
    }

    private fun keyMipmapFor(color: AppIconColor): Int = when (color) {
        AppIconColor.AMBER -> R.mipmap.ic_launcher_key_amber
        AppIconColor.PURPLE -> R.mipmap.ic_launcher_key_purple
        AppIconColor.BLUE -> R.mipmap.ic_launcher_key_blue
        AppIconColor.GREEN -> R.mipmap.ic_launcher_key_green
        AppIconColor.RED -> R.mipmap.ic_launcher_key_red
        AppIconColor.MONOCHROME -> R.mipmap.ic_launcher_key_monochrome
    }

    private fun gemForegroundFor(color: AppIconColor): Int = when (color) {
        AppIconColor.AMBER -> R.drawable.ic_launcher_foreground
        AppIconColor.PURPLE -> R.drawable.ic_launcher_foreground_purple
        AppIconColor.BLUE -> R.drawable.ic_launcher_foreground_blue
        AppIconColor.GREEN -> R.drawable.ic_launcher_foreground_green
        AppIconColor.RED -> R.drawable.ic_launcher_foreground_red
        AppIconColor.MONOCHROME -> R.drawable.ic_launcher_foreground_monochrome
    }

    private fun keyForegroundFor(color: AppIconColor): Int = when (color) {
        AppIconColor.AMBER -> R.drawable.ic_launcher_key_foreground_amber
        AppIconColor.PURPLE -> R.drawable.ic_launcher_key_foreground_purple
        AppIconColor.BLUE -> R.drawable.ic_launcher_key_foreground_blue
        AppIconColor.GREEN -> R.drawable.ic_launcher_key_foreground_green
        AppIconColor.RED -> R.drawable.ic_launcher_key_foreground_red
        AppIconColor.MONOCHROME -> R.drawable.ic_launcher_key_foreground_monochrome
    }

    companion object {
        const val ALIAS_PACKAGE = "com.greenart7c3.nostrsigner"
        private val DarkIconBackground = Color(0xFF141418)
        private val SilverGradientBrush = Brush.linearGradient(
            colors = listOf(Color(0xFFEFEFEF), Color(0xFFD1D1D1), Color(0xFFB5B5B5)),
        )
        val DEFAULT = AppIconSelection()
        val ALL: List<AppIconSelection> = AppIconStyle.entries.flatMap { style ->
            AppIconColor.entries.map { color -> AppIconSelection(style, color) }
        }
    }
}
