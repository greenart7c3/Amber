package com.greenart7c3.nostrsigner.desktop.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.foundation.v2.ScrollbarAdapter
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CheckboxColors
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonColors
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.SecondaryTabRow
import androidx.compose.material3.SwitchColors
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRowDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextFieldColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.greenart7c3.nostrsigner.commonsui.AmberIcons
import com.greenart7c3.nostrsigner.commonsui.Res
import com.greenart7c3.nostrsigner.commonsui.basicPermissions
import com.greenart7c3.nostrsigner.commonsui.basic_permissions_included
import com.greenart7c3.nostrsigner.commonsui.d_qr_code
import com.greenart7c3.nostrsigner.commonsui.d_remember_prefix
import com.greenart7c3.nostrsigner.commonsui.delete_after
import com.greenart7c3.nostrsigner.commonsui.localizedBasicGrantLabel
import com.greenart7c3.nostrsigner.commonsui.paste_from_clipboard
import com.greenart7c3.nostrsigner.commonsui.sign_policy_basic
import com.greenart7c3.nostrsigner.commonsui.sign_policy_basic_explainer
import com.greenart7c3.nostrsigner.commonsui.sign_policy_fully
import com.greenart7c3.nostrsigner.commonsui.sign_policy_fully_explainer
import com.greenart7c3.nostrsigner.commonsui.sign_policy_manual_new_app
import com.greenart7c3.nostrsigner.commonsui.sign_policy_manual_new_app_explainer
import com.greenart7c3.nostrsigner.desktop.core.DateTimes
import com.greenart7c3.nostrsigner.desktop.core.DeleteAfterType
import com.greenart7c3.nostrsigner.desktop.core.RememberType
import com.greenart7c3.nostrsigner.desktop.core.TrayIcon
import com.greenart7c3.nostrsigner.desktop.core.rememberTypeDisplayOrder
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.awt.datatransfer.Transferable
import java.awt.image.BufferedImage
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.jetbrains.skia.Image as SkiaImage

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun rememberCopyText(): (String) -> Unit {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    return remember(clipboard, scope) {
        { text -> scope.launch { clipboard.setClipEntry(ClipEntry(StringSelection(text))) } }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun rememberPasteText(): ((String) -> Unit) -> Unit {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    return remember(clipboard, scope) {
        { onText ->
            scope.launch {
                val text = readClipboardText(clipboard)
                if (!text.isNullOrEmpty()) onText(text)
            }
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
private suspend fun readClipboardText(clipboard: Clipboard): String? {
    val fromCompose = runCatching {
        val transferable = clipboard.getClipEntry()?.nativeClipEntry as? Transferable
        extractTransferableString(transferable)
    }.getOrNull()
    if (!fromCompose.isNullOrEmpty()) return fromCompose
    return runCatching {
        val transferable = Toolkit.getDefaultToolkit().systemClipboard.getContents(null)
        extractTransferableString(transferable)
    }.getOrNull()
}

private fun extractTransferableString(transferable: Transferable?): String? {
    if (transferable == null || !transferable.isDataFlavorSupported(DataFlavor.stringFlavor)) return null
    return transferable.getTransferData(DataFlavor.stringFlavor) as? String
}

@Composable
internal fun AmberPasteIconButton(
    onPaste: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val pasteText = rememberPasteText()
    IconButton(
        onClick = { pasteText(onPaste) },
        enabled = enabled,
        modifier = modifier,
    ) {
        Icon(
            imageVector = AmberIcons.Filled.ContentPaste,
            contentDescription = stringResource(Res.string.paste_from_clipboard),
        )
    }
}

private val classpathBitmaps = ConcurrentHashMap<String, ImageBitmap>()

private fun classpathIconBitmap(resourcePath: String): ImageBitmap = classpathBitmaps.computeIfAbsent(resourcePath) { path ->
    val bytes = checkNotNull(Toaster::class.java.getResourceAsStream(path)) { "$path is missing from the resources" }.use { it.readAllBytes() }
    SkiaImage.makeFromEncoded(bytes).toComposeImageBitmap()
}

@Composable
fun amberIconPainter(): Painter = remember { BitmapPainter(classpathIconBitmap(TrayIcon.DEFAULT.resourcePath)) }

@Composable
fun trayIconPainter(trayIcon: TrayIcon): Painter = remember(trayIcon) { BitmapPainter(classpathIconBitmap(trayIcon.resourcePath)) }

object Toaster {
    val messages = MutableSharedFlow<String>(extraBufferCapacity = 8)

    fun toast(message: String) {
        messages.tryEmit(message)
    }
}

@Composable
fun AmberTabRow(
    selectedTabIndex: Int,
    titles: List<String>,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    SecondaryTabRow(
        selectedTabIndex = selectedTabIndex,
        containerColor = Color.Transparent,
        contentColor = MaterialTheme.colorScheme.onBackground,
        indicator = {
            if (selectedTabIndex < titles.size) {
                TabRowDefaults.SecondaryIndicator(
                    Modifier.tabIndicatorOffset(selectedTabIndex),
                    color = orange,
                )
            }
        },
        modifier = modifier,
    ) {
        titles.forEachIndexed { index, title ->
            Tab(
                selected = index == selectedTabIndex,
                onClick = { onSelect(index) },
                text = {
                    Text(
                        title,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                    )
                },
                selectedContentColor = MaterialTheme.colorScheme.onBackground,
                unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
fun AmberButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    fillWidth: Boolean = false,
) {
    Button(
        onClick = onClick,
        shape = ButtonBorder,
        enabled = enabled,
        colors = ButtonDefaults.buttonColors(containerColor = orange, contentColor = Color.White),
        modifier = if (fillWidth) modifier.fillMaxWidth() else modifier,
    ) {
        Text(text)
    }
}

@Composable
internal fun amberOutlinedTextFieldColors(): TextFieldColors {
    val accent = amberAccentColor()
    val selectionColors = remember(accent) {
        TextSelectionColors(
            handleColor = accent,
            backgroundColor = accent.copy(alpha = 0.25f),
        )
    }
    return OutlinedTextFieldDefaults.colors(
        focusedBorderColor = accent,
        focusedLabelColor = accent,
        cursorColor = accent,
        selectionColors = selectionColors,
    )
}

@Composable
internal fun amberCheckboxColors(): CheckboxColors = if (MaterialTheme.colorScheme.background.luminance() < 0.5f) {
    CheckboxDefaults.colors()
} else {
    CheckboxDefaults.colors(
        checkedColor = primaryVariant,
        checkmarkColor = Color.White,
    )
}

@Composable
internal fun amberRadioButtonColors(): RadioButtonColors = RadioButtonDefaults.colors(
    selectedColor = amberAccentColor(),
)

@Composable
internal fun amberSwitchColors(): SwitchColors = if (MaterialTheme.colorScheme.background.luminance() < 0.5f) {
    SwitchDefaults.colors()
} else {
    SwitchDefaults.colors(
        checkedThumbColor = Color.White,
        checkedTrackColor = primaryVariant,
        checkedBorderColor = primaryVariant,
    )
}

@Composable
fun AmberTextButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    TextButton(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        colors = ButtonDefaults.textButtonColors(contentColor = amberAccentColor()),
    ) {
        Text(text)
    }
}

@Composable
fun AmberOutlinedButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    fillWidth: Boolean = false,
) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        shape = ButtonBorder,
        modifier = if (fillWidth) modifier.fillMaxWidth() else modifier,
    ) {
        Text(text)
    }
}

@Composable
fun RememberTypeSelector(
    value: RememberType,
    onValueChange: (RememberType) -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    OutlinedButton(
        onClick = { expanded = true },
        shape = ButtonBorder,
        modifier = modifier,
    ) {
        Text(stringResource(Res.string.d_remember_prefix, value.label()), style = MaterialTheme.typography.bodySmall)
    }
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = { expanded = false },
    ) {
        rememberTypeDisplayOrder.forEach { type ->
            DropdownMenuItem(
                text = { Text(type.label()) },
                onClick = {
                    onValueChange(type)
                    expanded = false
                },
            )
        }
    }
}

@Composable
fun QrCodeImage(
    content: String,
    modifier: Modifier = Modifier,
    size: Dp = 300.dp,
) {
    val image = remember(content) {
        val matrix = QRCodeWriter().encode(
            content,
            BarcodeFormat.QR_CODE,
            768,
            768,
            mapOf(EncodeHintType.MARGIN to 1),
        )
        val bufferedImage = BufferedImage(matrix.width, matrix.height, BufferedImage.TYPE_INT_RGB)
        for (x in 0 until matrix.width) {
            for (y in 0 until matrix.height) {
                bufferedImage.setRGB(x, y, if (matrix.get(x, y)) 0x000000 else 0xFFFFFF)
            }
        }
        bufferedImage.toComposeImageBitmap()
    }
    Image(
        bitmap = image,
        contentDescription = stringResource(Res.string.d_qr_code),
        modifier = modifier.size(size),
    )
}

@Composable
fun ScrollbarBox(
    scrollState: ScrollState,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    ScrollbarBoxContent(
        adapter = rememberScrollbarAdapter(scrollState),
        scrollableState = scrollState,
        modifier = modifier,
        content = content,
    )
}

@Composable
fun ScrollbarBox(
    listState: LazyListState,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    ScrollbarBoxContent(
        adapter = rememberScrollbarAdapter(listState),
        scrollableState = listState,
        modifier = modifier,
        content = content,
    )
}

@Composable
internal fun DesktopSelectionContainer(content: @Composable () -> Unit) {
    if (LocalLayoutWidth.current == LayoutWidth.COMPACT) {
        content()
    } else {
        SelectionContainer(content = content)
    }
}

@Composable
private fun ScrollbarBoxContent(
    adapter: ScrollbarAdapter,
    scrollableState: ScrollableState,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val compact = LocalLayoutWidth.current == LayoutWidth.COMPACT
    Box(modifier) {
        Box(
            Modifier
                .fillMaxSize()
                .padding(end = if (compact) 0.dp else 12.dp)
                .touchDragScroll(scrollableState),
        ) {
            content()
        }
        if (!compact) {
            VerticalScrollbar(
                adapter = adapter,
                modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
            )
        }
    }
}

@Composable
fun SignPolicySelector(
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.selectableGroup()) {
        listOf(
            Triple(0, Res.string.sign_policy_basic, Res.string.sign_policy_basic_explainer),
            Triple(1, Res.string.sign_policy_manual_new_app, Res.string.sign_policy_manual_new_app_explainer),
            Triple(2, Res.string.sign_policy_fully, Res.string.sign_policy_fully_explainer),
        ).forEach { (value, titleKey, explainerKey) ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .selectable(selected = selected == value, role = Role.RadioButton, onClick = { onSelect(value) })
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = selected == value, onClick = null, colors = amberRadioButtonColors())
                Spacer(Modifier.width(8.dp))
                Column {
                    Text(stringResource(titleKey), style = MaterialTheme.typography.bodyMedium)
                    Text(
                        stringResource(explainerKey),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (value == 0 && selected == 0) {
                BasicPermissionsDisclosure(Modifier.padding(start = 32.dp, top = 4.dp, bottom = 8.dp))
            }
        }
    }
}

@Composable
internal fun BasicPermissionsDisclosure(modifier: Modifier = Modifier) {
    var expanded by remember { mutableStateOf(false) }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(8.dp)),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clickable { expanded = !expanded }
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(Res.string.basic_permissions_included, basicPermissions.size),
                style = MaterialTheme.typography.bodySmall,
            )
            Icon(
                imageVector = if (expanded) AmberIcons.Outlined.ExpandLess else AmberIcons.Outlined.ExpandMore,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
        }
        if (expanded) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 12.dp, bottom = 10.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                basicPermissions.forEach { permission ->
                    Text(
                        "• ${permission.localizedBasicGrantLabel()}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
fun DeleteAfterSelector(
    selected: DeleteAfterType,
    onSelect: (DeleteAfterType) -> Unit,
    modifier: Modifier = Modifier,
) {
    DeleteAfterSelector(
        selected = selected,
        existingDeleteAfter = 0L,
        onSelect = { it?.let(onSelect) },
        modifier = modifier,
    )
}

@Composable
fun DeleteAfterSelector(
    selected: DeleteAfterType?,
    existingDeleteAfter: Long,
    onSelect: (DeleteAfterType?) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier) {
        Text(
            stringResource(Res.string.delete_after),
            style = MaterialTheme.typography.titleSmall,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (existingDeleteAfter > 0L) {
                FilterChip(
                    selected = selected == null,
                    onClick = { onSelect(null) },
                    label = { Text(DateTimes.format(existingDeleteAfter * 1000)) },
                )
            }
            DeleteAfterType.entries.forEach { type ->
                FilterChip(
                    selected = selected == type,
                    onClick = { onSelect(type) },
                    label = { Text(type.label()) },
                )
            }
        }
    }
}

@Composable
internal fun PassphraseField(
    label: StringResource,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    autoFocus: Boolean = false,
    imeAction: ImeAction = ImeAction.Default,
    onKeyboardAction: (() -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
) {
    val state = rememberTextFieldState(value)
    val editsAwaitingEcho = remember { ArrayDeque<String>() }
    val currentValue by rememberUpdatedState(value)
    val currentOnValueChange by rememberUpdatedState(onValueChange)
    val focusRequester = remember { FocusRequester() }

    if (autoFocus) {
        LaunchedEffect(Unit) { focusRequester.requestFocus() }
    }
    LaunchedEffect(value) {
        if (!editsAwaitingEcho.consumeEchoOfOwnEdit(value) && state.text.toString() != value) {
            editsAwaitingEcho.clear()
            state.setTextAndPlaceCursorAtEnd(value)
        }
    }
    LaunchedEffect(state) {
        snapshotFlow { state.text.toString() }.collect { text ->
            if (text != currentValue) {
                editsAwaitingEcho.addLast(text)
                currentOnValueChange(text)
            }
        }
    }

    OutlinedSecureTextField(
        state = state,
        label = { Text(stringResource(label)) },
        enabled = enabled,
        textObfuscationMode = TextObfuscationMode.Hidden,
        keyboardOptions = KeyboardOptions(
            autoCorrectEnabled = false,
            keyboardType = KeyboardType.Password,
            imeAction = imeAction,
        ),
        onKeyboardAction = onKeyboardAction?.let { action -> KeyboardActionHandler { action() } },
        trailingIcon = trailingIcon,
        colors = amberOutlinedTextFieldColors(),
        modifier = modifier
            .fillMaxWidth()
            .bringIntoViewOnFocusAndResize()
            .semantics { contentType = ContentType.Password }
            .let { if (autoFocus) it.focusRequester(focusRequester) else it },
    )
}

private fun ArrayDeque<String>.consumeEchoOfOwnEdit(text: String): Boolean {
    val index = indexOf(text)
    if (index < 0) return false
    repeat(index + 1) { removeFirst() }
    return true
}
