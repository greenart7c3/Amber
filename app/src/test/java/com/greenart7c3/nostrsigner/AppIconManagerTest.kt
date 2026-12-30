package com.greenart7c3.nostrsigner

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.ui.graphics.toArgb
import com.greenart7c3.nostrsigner.models.AppIconColor
import com.greenart7c3.nostrsigner.models.AppIconSelection
import com.greenart7c3.nostrsigner.models.AppIconStyle
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkAll
import io.mockk.verify
import io.mockk.verifyOrder
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

class AppIconManagerTest {
    private data class StateChange(
        val packageName: String,
        val className: String,
        val newState: Int,
        val flags: Int,
    )

    private class FakeComponentEnabledStore : ComponentEnabledStore {
        val states = mutableMapOf<Pair<String, String>, Int>()
        val changes = mutableListOf<StateChange>()

        override fun getState(packageName: String, className: String): Int = states[packageName to className] ?: PackageManager.COMPONENT_ENABLED_STATE_DEFAULT

        override fun setState(packageName: String, className: String, newState: Int, flags: Int) {
            states[packageName to className] = newState
            changes += StateChange(packageName, className, newState, flags)
        }
    }

    @After
    fun tearDown() {
        unmockkAll()
    }

    @Test
    fun `all icon combinations have unique manifest aliases and valid preview assets`() {
        val all = AppIconSelection.ALL
        assertEquals(AppIconStyle.entries.size * AppIconColor.entries.size, all.size)
        assertEquals(36, all.size)
        assertEquals(all.size, all.map { it.aliasClassName }.toSet().size)
        assertEquals("MainActivity", AppIconSelection.DEFAULT.aliasSimpleName)
        assertEquals(R.drawable.ic_launcher_classic_foreground, AppIconSelection(AppIconStyle.CLASSIC, AppIconColor.AMBER).foregroundDrawableRes)
        assertEquals(R.drawable.ic_launcher_foreground, AppIconSelection(AppIconStyle.SILVER, AppIconColor.AMBER).foregroundDrawableRes)
        all.forEach { selection ->
            assertTrue(selection.aliasClassName.startsWith("${AppIconSelection.ALIAS_PACKAGE}.MainActivity"))
            assertTrue(selection.foregroundDrawableRes != 0)
        }
    }

    @Test
    fun `all icon selections map to expected monochrome notification icons and opaque accent colors`() {
        AppIconSelection.ALL.forEach { selection ->
            val expectedDrawable = when (selection.style) {
                AppIconStyle.DEFAULT, AppIconStyle.SILVER, AppIconStyle.DARK, AppIconStyle.FILLED -> R.drawable.ic_notification
                AppIconStyle.CLASSIC -> R.drawable.ic_notification_classic
                AppIconStyle.KEY -> R.drawable.ic_notification_key
            }
            assertEquals(expectedDrawable, selection.notificationIconRes)
            assertEquals(selection.color.filledBackgroundColor.toArgb(), selection.notificationColor)
            assertEquals(0xFF, (selection.notificationColor ushr 24) and 0xFF)
        }

        val distinctColors = AppIconColor.entries.map { AppIconSelection(AppIconStyle.DEFAULT, it).notificationColor }.toSet()
        assertEquals(AppIconColor.entries.size, distinctColors.size)
    }

    @Test
    fun `all icon selections map to distinct adaptive launcher mipmaps and gate smallIconRes by API 37`() {
        val all = AppIconSelection.ALL
        assertEquals(R.mipmap.ic_launcher, AppIconSelection.DEFAULT.launcherMipmapRes)
        assertEquals(all.size, all.map { it.launcherMipmapRes }.toSet().size)
        all.forEach { selection ->
            assertTrue(selection.launcherMipmapRes != 0)
            assertEquals(selection.launcherMipmapRes, selection.smallIconRes(Build.VERSION_CODES.CINNAMON_BUN))
            assertEquals(selection.notificationIconRes, selection.smallIconRes(Build.VERSION_CODES.BAKLAVA))
            val mipmapRoot = parseManifest("src/main/res/mipmap-anydpi-v26/${selection.mipmapName}.xml")
            assertTrue("Missing background layer for ${selection.mipmapName}", mipmapRoot.elementsByTag("background").isNotEmpty())
            assertTrue("Missing foreground layer for ${selection.mipmapName}", mipmapRoot.elementsByTag("foreground").isNotEmpty())
            assertTrue("Missing monochrome layer for ${selection.mipmapName}", mipmapRoot.elementsByTag("monochrome").isNotEmpty())
        }
    }

    @Test
    fun `notificationSelection delegates to DevicePreferences without touching PackageManager`() {
        val context = mockk<Context>(relaxed = true)
        val saved = AppIconSelection(AppIconStyle.KEY, AppIconColor.PURPLE)
        mockkObject(DevicePreferences)
        every { DevicePreferences.getAppIcon(context) } returns saved

        assertEquals(saved, AppIconManager.notificationSelection(context))
        verify(exactly = 1) { DevicePreferences.getAppIcon(context) }
        verify(exactly = 0) { context.packageManager }
    }

    @Test
    fun `notification monochrome vector drawables are 24dp with solid white fills`() {
        listOf(
            "src/main/res/drawable/ic_notification_classic.xml",
            "src/main/res/drawable/ic_notification_key.xml",
        ).forEach { drawablePath ->
            val root = parseManifest(drawablePath)
            assertEquals("24dp", root.androidAttr("width"))
            assertEquals("24dp", root.androidAttr("height"))
            val paths = root.elementsByTag("path")
            assertTrue("Expected at least one path in $drawablePath", paths.isNotEmpty())
            paths.forEach { path ->
                assertEquals("#FFFFFF", path.androidAttr("fillColor"))
                assertEquals("", path.androidAttr("fillAlpha"))
            }
        }
    }

    @Test
    fun `switching from default enables target before disabling default and leaves inactive aliases untouched`() {
        val store = FakeComponentEnabledStore()
        val packageName = "com.greenart7c3.nostrsigner.offline"
        val target = AppIconSelection(AppIconStyle.DARK, AppIconColor.PURPLE)

        AppIconManager.switchLauncherAlias(packageName, store, target)

        assertEquals(
            listOf(
                StateChange(
                    packageName = packageName,
                    className = target.aliasClassName,
                    newState = PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                    flags = PackageManager.DONT_KILL_APP,
                ),
                StateChange(
                    packageName = packageName,
                    className = AppIconSelection.DEFAULT.aliasClassName,
                    newState = PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                    flags = PackageManager.DONT_KILL_APP,
                ),
            ),
            store.changes,
        )
        assertEquals(target, AppIconManager.activeSelection(packageName, store, AppIconSelection.DEFAULT))
    }

    @Test
    fun `switching to already active default skips package manager writes and ignores user disabled aliases`() {
        val store = FakeComponentEnabledStore()
        val packageName = "com.greenart7c3.nostrsigner"
        val userDisabled = AppIconSelection(AppIconStyle.KEY, AppIconColor.BLUE)
        val disabledUntilUsed = AppIconSelection(AppIconStyle.FILLED, AppIconColor.GREEN)
        store.states[packageName to userDisabled.aliasClassName] = PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER
        store.states[packageName to disabledUntilUsed.aliasClassName] = PackageManager.COMPONENT_ENABLED_STATE_DISABLED_UNTIL_USED

        AppIconManager.switchLauncherAlias(packageName, store, AppIconSelection.DEFAULT)

        assertTrue(store.changes.isEmpty())
    }

    @Test
    fun `switching between two custom icons and back to default updates only the active pair`() {
        val store = FakeComponentEnabledStore()
        val packageName = "com.greenart7c3.nostrsigner.debug"
        val first = AppIconSelection(AppIconStyle.FILLED, AppIconColor.BLUE)
        val second = AppIconSelection(AppIconStyle.KEY, AppIconColor.GREEN)

        AppIconManager.switchLauncherAlias(packageName, store, first)
        store.changes.clear()

        AppIconManager.switchLauncherAlias(packageName, store, second)
        assertEquals(
            listOf(
                StateChange(packageName, second.aliasClassName, PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP),
                StateChange(packageName, first.aliasClassName, PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP),
            ),
            store.changes,
        )
        assertEquals(second, AppIconManager.activeSelection(packageName, store, AppIconSelection.DEFAULT))

        store.changes.clear()
        AppIconManager.switchLauncherAlias(packageName, store, AppIconSelection.DEFAULT)
        assertEquals(
            listOf(
                StateChange(packageName, AppIconSelection.DEFAULT.aliasClassName, PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP),
                StateChange(packageName, second.aliasClassName, PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP),
            ),
            store.changes,
        )
        assertEquals(AppIconSelection.DEFAULT, AppIconManager.activeSelection(packageName, store, first))
    }

    @Test
    fun `activeSelection returns default on fresh install and fallback when no alias is enabled`() {
        val store = FakeComponentEnabledStore()
        val packageName = "com.greenart7c3.nostrsigner"
        val fallback = AppIconSelection(AppIconStyle.KEY, AppIconColor.RED)

        assertEquals(AppIconSelection.DEFAULT, AppIconManager.activeSelection(packageName, store, fallback))

        store.states[packageName to AppIconSelection.DEFAULT.aliasClassName] = PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        assertEquals(fallback, AppIconManager.activeSelection(packageName, store, fallback))
    }

    @Test
    fun `applySelection switches alias before persisting preference and republishing shortcuts`() {
        val context = mockk<Context>(relaxed = true)
        val target = AppIconSelection(AppIconStyle.FILLED, AppIconColor.RED)
        mockkObject(DevicePreferences, LauncherShortcuts, AppIconManager)
        every { AppIconManager.switchLauncherAlias(any(), any(), any()) } returns Unit
        every { DevicePreferences.updateAppIcon(context, target) } returns Unit
        every { LauncherShortcuts.publish(context) } returns Unit

        AppIconManager.applySelection(context, target)

        verifyOrder {
            AppIconManager.switchLauncherAlias(any(), any(), target)
            DevicePreferences.updateAppIcon(context, target)
            LauncherShortcuts.publish(context)
        }
    }

    @Test
    fun `applySelection does not persist preference when switching alias fails`() {
        val context = mockk<Context>(relaxed = true)
        val target = AppIconSelection(AppIconStyle.DARK, AppIconColor.BLUE)
        mockkObject(DevicePreferences, LauncherShortcuts, AppIconManager)
        every { AppIconManager.switchLauncherAlias(any(), any(), any()) } throws IllegalStateException("pm failure")

        val failure = runCatching { AppIconManager.applySelection(context, target) }.exceptionOrNull()

        assertTrue(failure is IllegalStateException)
        verify(exactly = 0) { DevicePreferences.updateAppIcon(any(), any()) }
        verify(exactly = 0) { LauncherShortcuts.publish(any()) }
    }

    @Test
    fun `manifests keep default alias as MainActivity, verify mipmap assets, and keep launcher filters off AmberMainActivity`() {
        val mainManifest = parseManifest("src/main/AndroidManifest.xml")
        val aliases = mainManifest.elementsByTag("activity-alias")
        val aliasesByName = aliases.associateBy { it.androidAttr("name") }

        assertEquals(AppIconSelection.ALL.size, aliases.size)
        AppIconSelection.ALL.forEach { selection ->
            val alias = aliasesByName[".${selection.aliasSimpleName}"]
            assertTrue("Missing alias for $selection", alias != null)
            alias!!
            assertEquals(".AmberMainActivity", alias.androidAttr("targetActivity"))
            assertEquals("true", alias.androidAttr("exported"))
            val expectedEnabled = if (selection == AppIconSelection.DEFAULT) "true" else "false"
            assertEquals(expectedEnabled, alias.androidAttr("enabled"))
            assertEquals("@mipmap/${selection.mipmapName}", alias.androidAttr("icon"))
            assertTrue(
                "Missing mipmap XML for ${selection.mipmapName}",
                resolveAppFile("src/main/res/mipmap-anydpi-v26/${selection.mipmapName}.xml").isFile,
            )
            assertTrue(alias.hasLauncherIntentFilter())
        }

        listOf(
            "src/main/AndroidManifest.xml",
            "src/free/AndroidManifest.xml",
            "src/offline/AndroidManifest.xml",
            "src/benchmark/AndroidManifest.xml",
        ).forEach { manifestPath ->
            val doc = parseManifest(manifestPath)
            val activities = doc.elementsByTag("activity")
            assertTrue(
                "Concrete MainActivity must not exist in $manifestPath",
                activities.none { it.androidAttr("name") == ".MainActivity" },
            )
            activities
                .filter { it.androidAttr("name") == ".AmberMainActivity" }
                .forEach { activity ->
                    assertFalse("AmberMainActivity in $manifestPath must not declare LAUNCHER", activity.hasLauncherIntentFilter())
                }
        }

        assertTrue(mainManifest.hasSchemeOnTrampoline("nostrsigner"))
        assertTrue(parseManifest("src/free/AndroidManifest.xml").hasSchemeOnTrampoline("nostrsigner"))
        assertTrue(parseManifest("src/free/AndroidManifest.xml").hasSchemeOnTrampoline("nostrconnect"))
        assertTrue(parseManifest("src/offline/AndroidManifest.xml").hasSchemeOnTrampoline("nostrsigner"))
        assertTrue(parseManifest("src/benchmark/AndroidManifest.xml").hasSchemeOnTrampoline("nostrconnect"))
    }

    private fun resolveAppFile(relativePath: String): File = listOf(File(relativePath), File("app/$relativePath")).firstOrNull { it.isFile } ?: File(relativePath)

    private fun parseManifest(relativePath: String): Element {
        val file = resolveAppFile(relativePath)
        val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        return factory.newDocumentBuilder().parse(file).documentElement
    }

    private fun Element.elementsByTag(tag: String): List<Element> {
        val nodes = getElementsByTagName(tag)
        return (0 until nodes.length).map { nodes.item(it) as Element }
    }

    private fun Element.androidAttr(name: String): String = getAttributeNS("http://schemas.android.com/apk/res/android", name)

    private fun Element.hasLauncherIntentFilter(): Boolean = elementsByTag("intent-filter").any { filter ->
        val hasMain = filter.elementsByTag("action").any { it.androidAttr("name") == "android.intent.action.MAIN" }
        val hasLauncher = filter.elementsByTag("category").any { it.androidAttr("name") == "android.intent.category.LAUNCHER" }
        hasMain && hasLauncher
    }

    private fun Element.hasSchemeOnTrampoline(scheme: String): Boolean = elementsByTag("activity")
        .filter { it.androidAttr("name") == ".IntentTrampolineActivity" }
        .any { activity ->
            activity.elementsByTag("data").any { it.androidAttr("scheme") == scheme }
        }
}
