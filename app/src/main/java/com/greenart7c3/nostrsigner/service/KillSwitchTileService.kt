package com.greenart7c3.nostrsigner.service

import android.content.ComponentName
import android.content.Context
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.greenart7c3.nostrsigner.Amber
import com.greenart7c3.nostrsigner.AmberLog
import com.greenart7c3.nostrsigner.BuildFlavorChecker
import com.greenart7c3.nostrsigner.R
import com.greenart7c3.nostrsigner.commonsui.Res
import com.greenart7c3.nostrsigner.commonsui.kill_switch_tile_label
import com.greenart7c3.nostrsigner.commonsui.kill_switch_tile_off
import com.greenart7c3.nostrsigner.commonsui.kill_switch_tile_on
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.getString

internal data class KillSwitchTileLabels(
    val label: String,
    val on: String,
    val off: String,
)

internal data class KillSwitchTilePresentation(
    val state: Int,
    val label: String,
    val subtitle: String,
    val contentDescription: String,
)

internal fun killSwitchTilePresentation(
    enabled: Boolean,
    isOfflineFlavor: Boolean,
    labels: KillSwitchTileLabels,
): KillSwitchTilePresentation {
    val subtitle = if (enabled) labels.on else labels.off
    val state = when {
        isOfflineFlavor -> Tile.STATE_UNAVAILABLE
        enabled -> Tile.STATE_ACTIVE
        else -> Tile.STATE_INACTIVE
    }
    return KillSwitchTilePresentation(
        state = state,
        label = labels.label,
        subtitle = subtitle,
        contentDescription = "${labels.label}, $subtitle",
    )
}

internal fun applyTilePresentation(
    tile: Tile,
    presentation: KillSwitchTilePresentation,
    icon: Icon,
) {
    tile.state = presentation.state
    tile.label = presentation.label
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        tile.subtitle = presentation.subtitle
    }
    tile.contentDescription = presentation.contentDescription
    tile.icon = icon
    tile.updateTile()
}

internal fun handleKillSwitchTileClick(
    isOfflineFlavor: Boolean,
    isLocked: Boolean,
    unlockAndRun: (Runnable) -> Unit,
    onToggle: () -> Unit,
) {
    if (isOfflineFlavor) return
    if (isLocked) {
        unlockAndRun(Runnable(onToggle))
    } else {
        onToggle()
    }
}

class KillSwitchTileService : TileService() {
    private val exceptionHandler = CoroutineExceptionHandler { _, throwable ->
        AmberLog.e(Amber.TAG, "Failed to update kill switch tile", throwable)
    }
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + exceptionHandler)
    private var listeningJob: Job? = null

    override fun onTileAdded() {
        super.onTileAdded()
        refreshTile(KillSwitchActions.isEnabled())
    }

    override fun onStartListening() {
        super.onStartListening()
        listeningJob?.cancel()
        KillSwitchActions.syncState()
        listeningJob = serviceScope.launch {
            KillSwitchActions.updates().collectLatest { enabled ->
                renderTile(enabled)
            }
        }
    }

    override fun onStopListening() {
        listeningJob?.cancel()
        listeningJob = null
        super.onStopListening()
    }

    override fun onClick() {
        super.onClick()
        handleKillSwitchTileClick(
            isOfflineFlavor = BuildFlavorChecker.isOfflineFlavor(),
            isLocked = isLocked,
            unlockAndRun = ::unlockAndRun,
            onToggle = ::toggleAndRefresh,
        )
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun toggleAndRefresh() {
        val enabled = KillSwitchActions.toggle(this) ?: return
        refreshTile(enabled)
    }

    private fun refreshTile(enabled: Boolean) {
        serviceScope.launch {
            renderTile(enabled)
        }
    }

    private suspend fun renderTile(enabled: Boolean) {
        val labels = withContext(Dispatchers.IO) { loadLabels() }
        val tile = qsTile ?: return
        applyTilePresentation(
            tile = tile,
            presentation = killSwitchTilePresentation(
                enabled = enabled,
                isOfflineFlavor = BuildFlavorChecker.isOfflineFlavor(),
                labels = labels,
            ),
            icon = Icon.createWithResource(this, R.drawable.ic_kill_switch),
        )
    }

    private suspend fun loadLabels(): KillSwitchTileLabels = KillSwitchTileLabels(
        label = getString(Res.string.kill_switch_tile_label),
        on = getString(Res.string.kill_switch_tile_on),
        off = getString(Res.string.kill_switch_tile_off),
    )

    companion object {
        fun requestRefresh(context: Context) {
            if (BuildFlavorChecker.isOfflineFlavor()) return
            try {
                requestListeningState(context, ComponentName(context, KillSwitchTileService::class.java))
            } catch (e: Exception) {
                AmberLog.e(Amber.TAG, "Failed to refresh kill switch tile", e)
            }
        }
    }
}
