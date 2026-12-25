package com.greenart7c3.nostrsigner

import android.content.Intent
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.core.graphics.drawable.toDrawable
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.rememberNavController
import com.greenart7c3.nostrsigner.commonsui.Res
import com.greenart7c3.nostrsigner.commonsui.getStringBlocking
import com.greenart7c3.nostrsigner.commonsui.rate_limit_too_many_requests
import com.greenart7c3.nostrsigner.commonsui.rate_limit_unknown_app
import com.greenart7c3.nostrsigner.okhttp.HttpClientManager
import com.greenart7c3.nostrsigner.service.BunkerRequestUtils
import com.greenart7c3.nostrsigner.service.CallerCertVerifier
import com.greenart7c3.nostrsigner.service.CertVerificationResult
import com.greenart7c3.nostrsigner.service.IntentRateLimitInspector
import com.greenart7c3.nostrsigner.service.IntentUtils
import com.greenart7c3.nostrsigner.service.isWebIntent
import com.greenart7c3.nostrsigner.service.safeBooleanExtra
import com.greenart7c3.nostrsigner.service.safeReferrer
import com.greenart7c3.nostrsigner.service.safeStringExtra
import com.greenart7c3.nostrsigner.ui.AccountScreen
import com.greenart7c3.nostrsigner.ui.IntentWrapper
import com.greenart7c3.nostrsigner.ui.InvalidIntentScreen
import com.greenart7c3.nostrsigner.ui.NavHostControllerWrapper
import com.greenart7c3.nostrsigner.ui.appDependencies
import com.greenart7c3.nostrsigner.ui.components.rememberFullyExpandedSheetState
import com.greenart7c3.nostrsigner.ui.theme.NostrSignerTheme
import java.util.concurrent.CompletableFuture
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor

@OptIn(ExperimentalMaterial3Api::class)
class SignerActivity : AppCompatActivity() {
    lateinit var mainViewModel: MainViewModel
    private var hasRenderedContent = false

    override fun onCreate(savedInstanceState: Bundle?) {
        AmberLog.d(Amber.TAG, "onCreate SignerActivity")
        Amber.isAppInForeground = true
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        if (rejectIfRateLimited(intent)) return

        amber.setMainActivity(this)
        mainViewModel = MainViewModel(application)
        val launchPackageName = resolvedCallingPackage(intent)
        val launchReferrer = resolvedReferrer(intent)
        val isProxyHandled = isProxyHandledIntent(intent, launchPackageName, launchReferrer)
        if (isProxyHandled) {
            makeWindowInvisible()
        }
        intent?.let {
            mainViewModel.onNewIntent(
                intent = it,
                callingPackage = launchPackageName,
                referrer = launchReferrer,
                handleRoute = savedInstanceState == null,
                onProxyUnhandled = if (isProxyHandled) {
                    { runOnUiThread { finishAndRemoveTask() } }
                } else {
                    null
                },
            )
        }
        if (isProxyHandled) {
            setContent { }
            return
        }
        hasRenderedContent = true
        setSignerContent(launchReferrer)
    }

    private fun setSignerContent(launchReferrer: Uri?) {
        setContent {
            val themeMode by amber.themeMode.collectAsStateWithLifecycle()
            NostrSignerTheme(themeMode = themeMode) {
                HttpClientManager.setDefaultUserAgent("Amber/${BuildConfig.VERSION_NAME}")

                if (intent?.isLaunchFromHistory() == true) {
                    AmberLog.d(Amber.TAG, "Cleared intent history")
                    intent = Intent()
                }

                val packageName = resolvedCallingPackage(intent)
                val appName = applicationContext.callerAppName(packageName)

                CompositionLocalProvider(
                    LocalDensity provides Density(
                        LocalDensity.current.density,
                        1f,
                    ),
                    *appDependencies(amber),
                ) {
                    val navController = rememberNavController()

                    RequestSheet(onFinish = ::finishAndRemoveTask) {
                        AuthGate {
                            val bunkerRequests = BunkerRequestUtils.state.collectAsStateWithLifecycle(persistentListOf())
                            val accountStateViewModel = accountStateViewModel { mainViewModel.requestedAccount(intent) }
                            SwitchToRequestedAccountEffect(mainViewModel, accountStateViewModel, bunkerRequests.value) { intent }

                            AccountScreen(
                                accountStateViewModel = accountStateViewModel,
                                intent = remember(intent) { IntentWrapper(intent) },
                                packageName = packageName,
                                appName = appName,
                                referrer = launchReferrer,
                                bunkerRequests = bunkerRequests.value,
                                navController = NavHostControllerWrapper(navController),
                                isExternalRequest = true,
                                intentOwner = mainViewModel.ownerId,
                            )
                            RouteNavigationEffect(mainViewModel, navController)
                        }
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        if (hasRenderedContent) {
            amber.appLock.onAppForegrounded()
        }
    }

    override fun onPause() {
        AmberLog.d(Amber.TAG, "onPause SignerActivity")
        Amber.isAppInForeground = false
        super.onPause()
    }

    override fun onResume() {
        AmberLog.d(Amber.TAG, "onResume SignerActivity")
        Amber.isAppInForeground = true
        amber.setMainActivity(this)
        amber.syncConnectivityServiceAsync()
        BunkerRequestUtils.pruneExpired(applicationContext)
        if (::mainViewModel.isInitialized) {
            mainViewModel.showBunkerRequests()
        }
        if (!BuildFlavorChecker.isOfflineFlavor()) {
            val connectivityManager =
                (getSystemService(ConnectivityManager::class.java) as ConnectivityManager)
            connectivityManager.getNetworkCapabilities(connectivityManager.activeNetwork)?.let {
                amber.networkState.update(it)
            }
        }
        super.onResume()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (::mainViewModel.isInitialized) {
            val callerPackage = resolvedCallingPackage(intent)
            val callerReferrer = resolvedReferrer(intent)
            val hideWindow = !hasRenderedContent && isProxyHandledIntent(intent, callerPackage, callerReferrer)
            if (hideWindow) {
                makeWindowInvisible()
            }
            mainViewModel.onNewIntent(
                intent = intent,
                callingPackage = callerPackage,
                referrer = callerReferrer,
                onProxyUnhandled = if (hideWindow) {
                    { runOnUiThread { finishAndRemoveTask() } }
                } else {
                    null
                },
            )
        }
    }

    private fun makeWindowInvisible() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, 0, 0)
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
        window.setBackgroundDrawable(android.graphics.Color.TRANSPARENT.toDrawable())
        window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        window.addFlags(
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
        )
        window.attributes = window.attributes.apply {
            width = 1
            height = 1
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = 0
            dimAmount = 0f
        }
    }

    private fun isProxyHandledIntent(
        intent: Intent?,
        callingPackage: String?,
        referrer: Uri?,
    ): Boolean {
        if (intent == null) return false
        if (callingPackage.isNullOrBlank() || isWebIntent(applicationContext, intent, referrer)) return false
        val dataString = intent.dataString
        if (dataString?.startsWith("nostrconnect:") == true) return false
        if (intent.action != Intent.ACTION_VIEW && intent.data == null) return false
        if (dataString == "nostrsigner:" && intent.safeStringExtra("type").isNullOrBlank()) return false
        val userFromIntent = intent.safeStringExtra("current_user")
        val npub = mainViewModel.getAccount(userFromIntent) ?: return false
        val account = AccountStorage.loadSync(applicationContext, npub) ?: return false
        if (!account.isProxy) return false
        return isProxyCallerCertAllowed(npub, callingPackage)
    }

    private fun isProxyCallerCertAllowed(npub: String, callingPackage: String): Boolean {
        val storedPin = CompletableFuture.supplyAsync(
            { amber.accountDatabases.daos(npub).permissionLookupDao.getSigningCertHash(callingPackage) },
            Dispatchers.IO.asExecutor(),
        ).get() ?: return true
        val installed = CallerCertVerifier.resolveInstalledSigners(applicationContext, callingPackage)
        return when (CallerCertVerifier.verifyPin(storedPin, installed)) {
            CertVerificationResult.Mismatch, CertVerificationResult.Unverifiable -> false
            else -> true
        }
    }

    override fun onDestroy() {
        val ownedIds = if (::mainViewModel.isInitialized) mainViewModel.addedIntentIds else emptySet()
        if (ownedIds.isNotEmpty()) {
            val toRemove = mainViewModel.ownIntents().filter { it.id in ownedIds }
            if (toRemove.isNotEmpty()) {
                IntentUtils.removeAll(toRemove)
            }
        }
        if (isFinishing) {
            IntentUtils.clearInvalidIntents()
        }
        super.onDestroy()
    }

    private fun rejectIfRateLimited(intent: Intent?): Boolean {
        if (intent == null) return false
        val callerPackage = resolvedCallingPackage(intent)
        val key = IntentRateLimitInspector.inspect(intent, callerPackage) ?: return false
        val limiter = amber.intentRateLimiter
        if (limiter.checkAndRecord(key)) return false

        if (limiter.shouldShowToast(key)) {
            Toast.makeText(
                applicationContext,
                getStringBlocking(Res.string.rate_limit_too_many_requests, resolveCallerLabel(callerPackage)),
                Toast.LENGTH_SHORT,
            ).show()
        }
        AmberLog.w(Amber.TAG, "Rate-limited intent from ${key.pkg} type=${key.type} kind=${key.kind}")
        finishAndRemoveTask()
        return true
    }

    private fun resolvedCallingPackage(intent: Intent?): String? = if (intent?.safeBooleanExtra(EXTRA_FROM_TRAMPOLINE, false) == true) {
        intent.safeStringExtra(EXTRA_FORWARDED_CALLING_PACKAGE)
    } else {
        callingPackage
    }

    private fun resolvedReferrer(intent: Intent?): Uri? = if (intent?.safeBooleanExtra(EXTRA_FROM_TRAMPOLINE, false) == true) {
        intent.safeStringExtra(EXTRA_FORWARDED_REFERRER)?.toUri()
    } else {
        safeReferrer()
    }

    private fun resolveCallerLabel(pkg: String?): String {
        if (pkg.isNullOrBlank()) return getStringBlocking(Res.string.rate_limit_unknown_app)
        return applicationContext.callerAppName(pkg) ?: pkg
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RequestSheet(
    onFinish: () -> Unit,
    content: @Composable () -> Unit,
) {
    val invalidIntent by IntentUtils.invalidIntents.collectAsStateWithLifecycle(initialValue = null)
    ModalBottomSheet(
        sheetGesturesEnabled = false,
        onDismissRequest = onFinish,
        sheetState = rememberFullyExpandedSheetState(),
        containerColor = MaterialTheme.colorScheme.background,
        scrimColor = Color.Transparent,
        dragHandle = { BottomSheetDefaults.DragHandle() },
        properties = ModalBottomSheetProperties(
            shouldDismissOnBackPress = false,
            shouldDismissOnClickOutside = false,
        ),
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = MaterialTheme.colorScheme.background,
        ) {
            if (invalidIntent != null) {
                InvalidIntentScreen(
                    modifier = Modifier.fillMaxSize(),
                    onClose = {
                        IntentUtils.clearInvalidIntents()
                        onFinish()
                    },
                )
            } else {
                content()
            }
        }
    }
}
