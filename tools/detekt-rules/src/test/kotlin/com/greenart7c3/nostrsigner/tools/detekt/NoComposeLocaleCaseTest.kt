package com.greenart7c3.nostrsigner.tools.detekt

import com.intellij.openapi.util.Disposer
import dev.detekt.api.Config
import org.jetbrains.kotlin.K1Deprecation
import org.jetbrains.kotlin.cli.extensionsStorage
import org.jetbrains.kotlin.cli.jvm.compiler.EnvironmentConfigFiles
import org.jetbrains.kotlin.cli.jvm.compiler.KotlinCoreEnvironment
import org.jetbrains.kotlin.compiler.plugin.CompilerPluginRegistrar
import org.jetbrains.kotlin.compiler.plugin.ExperimentalCompilerApi
import org.jetbrains.kotlin.config.CompilerConfiguration
import org.jetbrains.kotlin.config.LanguageVersionSettingsImpl
import org.jetbrains.kotlin.psi.KtPsiFactory
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(K1Deprecation::class, CompilerConfiguration.Internals::class, ExperimentalCompilerApi::class)
class NoComposeLocaleCaseTest {
    private fun lint(source: String) = NoComposeLocaleCase(Config.empty)
        .visitFile(factory.createPhysicalFile("Probe.kt", source.trimIndent()), LanguageVersionSettingsImpl.DEFAULT)

    @Test
    fun reportsComposeLocaleCaseImportsAndCalls() {
        val findings = lint(
            """
            package probe

            import androidx.compose.ui.text.toLowerCase
            import androidx.compose.ui.text.toUpperCase

            fun f(s: String) {
                s.toLowerCase()
                s.toUpperCase()
            }
            """,
        )
        assertEquals(4, findings.size)
    }

    @Test
    fun allowsKotlinStdlibLowercaseAndUppercase() {
        val findings = lint(
            """
            package probe

            fun f(s: String): String = s.lowercase() + s.uppercase()
            """,
        )
        assertTrue(findings.isEmpty())
    }

    private companion object {
        val disposable = Disposer.newDisposable()
        val factory = KtPsiFactory(
            KotlinCoreEnvironment.createForProduction(
                disposable,
                CompilerConfiguration().apply { extensionsStorage = CompilerPluginRegistrar.ExtensionStorage() },
                EnvironmentConfigFiles.JVM_CONFIG_FILES,
            ).project,
            markGenerated = false,
        )

        @JvmStatic
        @AfterClass
        fun dispose() = Disposer.dispose(disposable)
    }
}
