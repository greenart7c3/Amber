package com.greenart7c3.nostrsigner.ui.components

import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Done
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.greenart7c3.nostrsigner.commonsui.AmberIcons
import com.greenart7c3.nostrsigner.ui.theme.AmberPreview
import com.greenart7c3.nostrsigner.ui.theme.PreviewsLightDark

@Composable
fun RandomPinInput(
    onPinEnter: (String) -> Unit,
    modifier: Modifier = Modifier,
    text: String? = null,
    enabled: Boolean = true,
    errorMessage: String? = null,
    secureActivityWindow: Boolean = true,
) {
    val randomNumbers = remember { (0..9).shuffled() }
    var selectedPin by remember { mutableStateOf("") }
    var obscureText by remember { mutableStateOf(true) }

    if (secureActivityWindow) {
        SecurePinWindowEffect()
    }

    Column(
        modifier = modifier
            .fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        PinDisplay(
            text = text,
            pin = selectedPin,
            obscureText = obscureText,
            onToggleObscure = { obscureText = !obscureText },
        )

        if (!errorMessage.isNullOrBlank()) {
            Text(
                text = errorMessage,
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }

        PinKeypad(
            digits = randomNumbers,
            enabled = enabled,
            canConfirm = enabled && selectedPin.length >= 4,
            onDigit = { digit ->
                if (enabled && selectedPin.length < 6) {
                    selectedPin += digit.toString()
                }
            },
            onErase = {
                if (enabled && selectedPin.isNotEmpty()) {
                    selectedPin = selectedPin.dropLast(1)
                }
            },
            onConfirm = {
                if (enabled && selectedPin.length >= 4) {
                    val entered = selectedPin
                    selectedPin = ""
                    onPinEnter(entered)
                }
            },
        )
    }
}

@Composable
private fun SecurePinWindowEffect() {
    val lifecycleOwner = LocalLifecycleOwner.current
    val activity = LocalActivity.current

    DisposableEffect(key1 = lifecycleOwner) {
        val window = activity?.window
        val hadSecureFlag = ((window?.attributes?.flags ?: 0) and WindowManager.LayoutParams.FLAG_SECURE) != 0
        if (hadSecureFlag) {
            onDispose {}
        } else {
            val observer = LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_START -> {
                        window?.setFlags(
                            WindowManager.LayoutParams.FLAG_SECURE,
                            WindowManager.LayoutParams.FLAG_SECURE,
                        )
                    }

                    Lifecycle.Event.ON_PAUSE -> {
                        window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                    }

                    else -> {}
                }
            }
            lifecycleOwner.lifecycle.addObserver(observer)

            onDispose {
                window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                lifecycleOwner.lifecycle.removeObserver(observer)
            }
        }
    }
}

@Composable
private fun PinDisplay(
    text: String?,
    pin: String,
    obscureText: Boolean,
    onToggleObscure: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .height(100.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        text?.let {
            Text(
                text = it,
                fontWeight = FontWeight.Bold,
            )
            Spacer(modifier = Modifier.height(8.dp))
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(40.dp)
                .border(1.dp, Color.LightGray, RoundedCornerShape(20)),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = if (!obscureText) pin else pin.map { '*' }.joinToString(""),
            )
        }

        IconButton(
            onClick = onToggleObscure,
        ) {
            Icon(
                imageVector = if (obscureText) AmberIcons.Filled.Visibility else AmberIcons.Filled.VisibilityOff,
                contentDescription = "Show/Hide",
            )
        }
    }
}

@Composable
private fun ColumnScope.PinKeypad(
    digits: List<Int>,
    enabled: Boolean,
    canConfirm: Boolean,
    onDigit: (Int) -> Unit,
    onErase: () -> Unit,
    onConfirm: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyVerticalGrid(
        columns = GridCells.Fixed(3),
        modifier = modifier.fillMaxWidth(),
    ) {
        itemsIndexed(digits.dropLast(1)) { _, number ->
            PinDigitButton(
                digit = number,
                enabled = enabled,
                onClick = { onDigit(number) },
                modifier = Modifier.padding(8.dp),
            )
        }

        item {
            PinIconButton(
                imageVector = AmberIcons.AutoMirrored.Backspace,
                contentDescription = "Erase",
                enabled = enabled,
                onClick = onErase,
                modifier = Modifier
                    .weight(1f)
                    .padding(8.dp),
            )
        }

        item {
            PinDigitButton(
                digit = digits.last(),
                enabled = enabled,
                onClick = { onDigit(digits.last()) },
                modifier = Modifier
                    .weight(1f)
                    .padding(8.dp),
            )
        }

        item {
            PinIconButton(
                imageVector = Icons.Default.Done,
                contentDescription = "Done",
                onClick = onConfirm,
                enabled = canConfirm,
                modifier = Modifier
                    .weight(1f)
                    .padding(8.dp),
            )
        }
    }
}

@Composable
private fun PinDigitButton(
    digit: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Button(
        shape = RoundedCornerShape(20),
        enabled = enabled,
        onClick = onClick,
        modifier = modifier,
    ) {
        Text(
            digit.toString(),
            color = Color.Black,
            modifier = Modifier.scale(1.50f),
        )
    }
}

@Composable
private fun PinIconButton(
    imageVector: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Button(
        shape = RoundedCornerShape(20),
        enabled = enabled,
        onClick = onClick,
        modifier = modifier,
    ) {
        Icon(
            imageVector,
            contentDescription = contentDescription,
            tint = Color.Black,
        )
    }
}

@PreviewsLightDark
@Composable
private fun RandomPinInputPreview() {
    AmberPreview {
        Box(Modifier.height(600.dp)) {
            RandomPinInput(
                text = "Enter your PIN",
                onPinEnter = {},
            )
        }
    }
}
