package com.greenart7c3.nostrsigner.service

import android.app.KeyguardManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.os.Build
import androidx.activity.compose.ManagedActivityResultLauncher
import androidx.activity.result.ActivityResult
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.fragment.app.FragmentActivity
import com.greenart7c3.nostrsigner.R
import com.greenart7c3.nostrsigner.commonsui.Res
import com.greenart7c3.nostrsigner.commonsui.biometric_authentication_failed
import com.greenart7c3.nostrsigner.commonsui.biometric_authentication_failed_explainer_with_error
import com.greenart7c3.nostrsigner.commonsui.getStringBlocking

object Biometrics {
    fun isDeviceSecure(context: Context): Boolean {
        val keyguardManager = context.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        return keyguardManager.isDeviceSecure
    }

    fun authenticate(
        title: String,
        context: Context,
        keyguardLauncher: ManagedActivityResultLauncher<Intent, ActivityResult>,
        onApproved: () -> Unit,
        onError: (String, String) -> Unit,
        onBeforeKeyguardLaunch: () -> Unit = {},
        onKeyguardLaunchFailed: () -> Unit = {},
    ) {
        val fragmentContext = context.showingActivity()
        val keyguardManager =
            fragmentContext.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager

        if (!keyguardManager.isDeviceSecure) {
            onApproved()
            return
        }

        @Suppress("DEPRECATION")
        fun keyguardPrompt() {
            launchKeyguardPrompt(
                createIntent = {
                    keyguardManager.createConfirmDeviceCredentialIntent(
                        context.getString(R.string.app_name_release),
                        title,
                    )
                },
                launch = { keyguardLauncher.launch(it) },
                onBeforeLaunch = onBeforeKeyguardLaunch,
                onLaunchFailed = onKeyguardLaunchFailed,
                onError = onError,
                formatError = ::formatAuthenticationError,
            )
        }

        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.Q) {
            keyguardPrompt()
            return
        }

        val biometricManager = BiometricManager.from(context)
        val authenticators = BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL

        val promptInfo =
            BiometricPrompt.PromptInfo.Builder()
                .setTitle(context.getString(R.string.app_name_release))
                .setSubtitle(title)
                .setAllowedAuthenticators(authenticators)
                .build()

        val biometricPrompt =
            BiometricPrompt(
                fragmentContext,
                createAuthenticationCallback(
                    onApproved = onApproved,
                    onFallbackToKeyguard = ::keyguardPrompt,
                    onError = onError,
                    formatError = ::formatAuthenticationError,
                ),
            )

        when (biometricManager.canAuthenticate(authenticators)) {
            BiometricManager.BIOMETRIC_SUCCESS -> biometricPrompt.authenticate(promptInfo)
            else -> keyguardPrompt()
        }
    }

    internal fun createAuthenticationCallback(
        onApproved: () -> Unit,
        onFallbackToKeyguard: () -> Unit,
        onError: (String, String) -> Unit,
        formatError: (CharSequence) -> Pair<String, String>,
    ): BiometricPrompt.AuthenticationCallback = object : BiometricPrompt.AuthenticationCallback() {
        override fun onAuthenticationError(
            errorCode: Int,
            errString: CharSequence,
        ) {
            super.onAuthenticationError(errorCode, errString)

            when (errorCode) {
                BiometricPrompt.ERROR_NEGATIVE_BUTTON -> onFallbackToKeyguard()
                BiometricPrompt.ERROR_LOCKOUT -> onFallbackToKeyguard()
                else -> {
                    val (title, message) = formatError(errString)
                    onError(title, message)
                }
            }
        }

        override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
            super.onAuthenticationSucceeded(result)
            onApproved()
        }
    }

    internal fun launchKeyguardPrompt(
        createIntent: () -> Intent?,
        launch: (Intent) -> Unit,
        onBeforeLaunch: () -> Unit,
        onLaunchFailed: () -> Unit,
        onError: (String, String) -> Unit,
        formatError: (CharSequence) -> Pair<String, String>,
    ) {
        val intent = createIntent()
        if (intent == null) {
            val (errorTitle, message) = formatError("")
            onError(errorTitle, message)
            return
        }
        onBeforeLaunch()
        try {
            launch(intent)
        } catch (e: Exception) {
            onLaunchFailed()
            val (errorTitle, message) = formatError(e.message ?: "")
            onError(errorTitle, message)
        }
    }

    private fun formatAuthenticationError(errString: CharSequence): Pair<String, String> {
        val title = getStringBlocking(Res.string.biometric_authentication_failed)
        val message = if (errString.isBlank()) {
            title
        } else {
            getStringBlocking(
                Res.string.biometric_authentication_failed_explainer_with_error,
                errString,
            )
        }
        return Pair(title, message)
    }

    private fun Context.showingActivity(): FragmentActivity = generateSequence(this) { (it as? ContextWrapper)?.baseContext }
        .filterIsInstance<FragmentActivity>()
        .firstOrNull() ?: error("Biometrics.authenticate needs an activity context")
}
