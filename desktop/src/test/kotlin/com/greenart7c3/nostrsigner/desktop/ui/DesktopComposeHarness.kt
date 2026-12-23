package com.greenart7c3.nostrsigner.desktop.ui

import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
import com.greenart7c3.nostrsigner.desktop.DesktopSingletonCleanupRule
import com.greenart7c3.nostrsigner.desktop.Session
import com.greenart7c3.nostrsigner.desktop.core.AmberDesktop
import com.greenart7c3.nostrsigner.desktop.core.CrashReporter
import com.greenart7c3.nostrsigner.desktop.core.DesktopAccount
import com.greenart7c3.nostrsigner.desktop.core.PassphraseLock
import com.greenart7c3.nostrsigner.desktop.core.SettingsStore
import com.greenart7c3.nostrsigner.desktop.core.Strings
import com.greenart7c3.nostrsigner.desktop.core.UriLaunch
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain

internal fun desktopUiCleanupRule(): RuleChain = RuleChain
    .outerRule(DesktopSingletonCleanupRule())
    .around(DesktopUiStateRule())

private class DesktopUiStateRule : ExternalResource() {
    private var loadingBefore = true
    private var readyBefore = false
    private var addingBefore = false
    private var accountBefore: DesktopAccount? = null
    private var routeBefore: Route = Route.Applications
    private var selectedAppBefore: String? = null
    private var selectedReqBefore: String? = null
    private var detailsReqBefore: String? = null
    private var crashBefore: String? = null
    private var uriBefore: String? = null
    private var langBefore: String = ""
    private var helloBefore = false

    override fun before() {
        loadingBefore = Session.loading.value
        readyBefore = Session.ready.value
        addingBefore = Session.addingAccount.value
        accountBefore = Session.account.value
        routeBefore = UiState.currentRoute.value
        selectedAppBefore = UiState.selectedApplication.value
        selectedReqBefore = UiState.selectedRequestId.value
        detailsReqBefore = UiState.detailsRequestId.value
        crashBefore = CrashReporter.pending.value
        uriBefore = UriLaunch.pending.value
        langBefore = Strings.currentLanguage.value
        helloBefore = PassphraseLock.windowsHelloEnabled.value

        PassphraseLock.state.value = PassphraseLock.Status.UNLOCKED
        PassphraseLock.windowsHelloEnabled.value = false
        SettingsStore.update { it.copy(fetchProfiles = false) }
        Session.loading.value = false
        Session.ready.value = true
        Session.addingAccount.value = false
        Session.account.value = null
        UiState.selectedApplication.value = null
        UiState.selectedRequestId.value = null
        UiState.detailsRequestId.value = null
        UiState.currentRoute.value = Route.Applications
        AmberDesktop.engine.pending.value = emptyList()
        BatchDecisions.batchApproved.value = emptyMap()
        RequestChoices.rememberChoices.value = emptyMap()
        RequestChoices.scopeChoices.value = emptyMap()
        RequestChoices.connectChoices.value = emptyMap()
        CrashReporter.pending.value = null
        UriLaunch.pending.value = null
    }

    override fun after() {
        AmberDesktop.engine.pending.value = emptyList()
        BatchDecisions.batchApproved.value = emptyMap()
        RequestChoices.rememberChoices.value = emptyMap()
        RequestChoices.scopeChoices.value = emptyMap()
        RequestChoices.connectChoices.value = emptyMap()
        CrashReporter.pending.value = crashBefore
        UriLaunch.pending.value = uriBefore
        UiState.selectedApplication.value = selectedAppBefore
        UiState.selectedRequestId.value = selectedReqBefore
        UiState.detailsRequestId.value = detailsReqBefore
        UiState.currentRoute.value = routeBefore
        Session.loading.value = loadingBefore
        Session.ready.value = readyBefore
        Session.addingAccount.value = addingBefore
        Session.account.value = accountBefore
        PassphraseLock.windowsHelloEnabled.value = helloBefore
        if (Strings.currentLanguage.value != langBefore) {
            Strings.setLanguage(langBefore)
        }
    }
}

private object NoOpIndication : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode = object : Modifier.Node() {}

    override fun equals(other: Any?): Boolean = other === this

    override fun hashCode(): Int = System.identityHashCode(this)
}

private class SceneSlot(
    val scene: ImageComposeScene,
    val content: MutableState<@Composable () -> Unit>,
)

internal class DesktopComposeHarness {
    private val scenes = LinkedHashMap<Pair<Int, Int>, SceneSlot>()
    private var activeSlot: SceneSlot? = null
    private var frameTimeNs = 0L

    fun render(
        width: Int = 1100,
        height: Int = 800,
        content: @Composable () -> Unit,
    ) {
        val slot = scenes.getOrPut(width to height) { createSlot(width, height) }
        slot.content.value = content
        activeSlot = slot
        pump(2)
    }

    fun pump(frames: Int = 2) {
        val slot = activeSlot ?: return
        repeat(frames) {
            frameTimeNs += 16_000_000L
            slot.scene.render(frameTimeNs)
        }
    }

    fun allTexts(): List<String> = allNodes().flatMap { node -> nodeTexts(node) }

    fun clickText(text: String, substring: Boolean = false): Boolean {
        val match = allNodes().firstOrNull { node ->
            nodeTexts(node).any { candidate ->
                if (substring) candidate.contains(text) else candidate == text
            }
        } ?: return false
        val clickable = findClickableAncestor(match) ?: return false
        clickable.config.getOrNull(SemanticsActions.OnClick)?.action?.invoke() ?: return false
        pump(3)
        return true
    }

    fun setTextAt(index: Int, value: String): Boolean {
        val editable = allNodes().filter { it.config.getOrNull(SemanticsActions.SetText) != null }
        val target = editable.getOrNull(index) ?: return false
        target.config.getOrNull(SemanticsActions.SetText)?.action?.invoke(AnnotatedString(value)) ?: return false
        pump(2)
        return true
    }

    fun close() {
        scenes.values.forEach { slot ->
            slot.scene.close()
        }
        scenes.clear()
        activeSlot = null
    }

    private fun createSlot(width: Int, height: Int): SceneSlot {
        val state = mutableStateOf<@Composable () -> Unit>({})
        val scene = ImageComposeScene(width = width, height = height, density = Density(1f)) {
            NostrSignerTheme {
                CompositionLocalProvider(LocalIndication provides NoOpIndication) {
                    MeasuredLayout {
                        state.value()
                    }
                }
            }
        }
        return SceneSlot(scene, state)
    }

    private fun allNodes(): List<SemanticsNode> {
        val slot = activeSlot ?: return emptyList()
        val result = mutableListOf<SemanticsNode>()
        slot.scene.semanticsOwners.reversed().forEach { owner ->
            collectNodes(owner.unmergedRootSemanticsNode, result)
        }
        return result
    }

    private fun collectNodes(node: SemanticsNode, out: MutableList<SemanticsNode>) {
        out.add(node)
        node.children.forEach { collectNodes(it, out) }
    }

    private fun nodeTexts(node: SemanticsNode): List<String> = buildList {
        node.config.getOrNull(SemanticsProperties.Text)?.forEach { add(it.text) }
        node.config.getOrNull(SemanticsProperties.ContentDescription)?.forEach { add(it) }
    }

    private fun findClickableAncestor(start: SemanticsNode): SemanticsNode? {
        var current: SemanticsNode? = start
        while (current != null) {
            if (current.config.getOrNull(SemanticsActions.OnClick) != null) return current
            current = current.parent
        }
        return null
    }
}
