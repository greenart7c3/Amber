package com.greenart7c3.nostrsigner.commonsui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.DefaultFillType
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

object AmberIcons {
    object Filled {
        val Apps: ImageVector get() = filledApps
        val Block: ImageVector get() = filledBlock
        val CellTower: ImageVector get() = filledCellTower
        val CloudUpload: ImageVector get() = filledCloudUpload
        val ContentCopy: ImageVector get() = filledContentCopy
        val ContentPaste: ImageVector get() = filledContentPaste
        val Draw: ImageVector get() = filledDraw
        val ExpandMore: ImageVector get() = filledExpandMore
        val Feedback: ImageVector get() = filledFeedback
        val Key: ImageVector get() = filledKey
        val Language: ImageVector get() = filledLanguage
        val Palette: ImageVector get() = filledPalette
        val PowerSettingsNew: ImageVector get() = filledPowerSettingsNew
        val RadioButtonChecked: ImageVector get() = filledRadioButtonChecked
        val Restore: ImageVector get() = filledRestore
        val SaveAlt: ImageVector get() = filledSaveAlt
        val Security: ImageVector get() = filledSecurity
        val SortByAlpha: ImageVector get() = filledSortByAlpha
        val StarBorder: ImageVector get() = filledStarBorder
        val SystemUpdate: ImageVector get() = filledSystemUpdate
        val UnfoldMore: ImageVector get() = filledUnfoldMore
        val VerifiedUser: ImageVector get() = filledVerifiedUser
        val Visibility: ImageVector get() = filledVisibility
        val VisibilityOff: ImageVector get() = filledVisibilityOff
    }

    object Outlined {
        val ContentCopy: ImageVector get() = outlinedContentCopy
        val ContentPaste: ImageVector get() = outlinedContentPaste
        val ExpandLess: ImageVector get() = outlinedExpandLess
        val ExpandMore: ImageVector get() = outlinedExpandMore
        val QrCode2: ImageVector get() = outlinedQrCode2
        val Shield: ImageVector get() = outlinedShield
        val Visibility: ImageVector get() = outlinedVisibility
        val VisibilityOff: ImageVector get() = outlinedVisibilityOff
    }

    object AutoMirrored {
        val Article: ImageVector get() = autoMirroredArticle
        val Backspace: ImageVector get() = autoMirroredBackspace
        val CompareArrows: ImageVector get() = autoMirroredCompareArrows
        val Logout: ImageVector get() = autoMirroredLogout
    }
}

private const val AMBER_ICON_DIMENSION = 24f

internal inline fun amberIcon(
    name: String,
    autoMirror: Boolean = false,
    block: ImageVector.Builder.() -> ImageVector.Builder,
): ImageVector = ImageVector.Builder(
    name = name,
    defaultWidth = AMBER_ICON_DIMENSION.dp,
    defaultHeight = AMBER_ICON_DIMENSION.dp,
    viewportWidth = AMBER_ICON_DIMENSION,
    viewportHeight = AMBER_ICON_DIMENSION,
    autoMirror = autoMirror,
).block().build()

internal inline fun ImageVector.Builder.amberPath(
    pathBuilder: PathBuilder.() -> Unit,
): ImageVector.Builder = path(
    fill = SolidColor(Color.Black),
    fillAlpha = 1f,
    stroke = null,
    strokeAlpha = 1f,
    strokeLineWidth = 1f,
    strokeLineCap = StrokeCap.Butt,
    strokeLineJoin = StrokeJoin.Bevel,
    strokeLineMiter = 1f,
    pathFillType = DefaultFillType,
    pathBuilder = pathBuilder,
)
