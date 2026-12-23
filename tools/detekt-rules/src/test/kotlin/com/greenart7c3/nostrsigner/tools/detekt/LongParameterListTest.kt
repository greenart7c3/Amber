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
class LongParameterListTest {
    private fun lint(source: String) = LongParameterList(Config.empty)
        .visitFile(factory.createPhysicalFile("Probe.kt", source.trimIndent()), LanguageVersionSettingsImpl.DEFAULT)

    @Test
    fun reportsFunctionsAndConstructorsOverLimit() {
        val findings = lint(
            """
            package probe

            fun tooMany(a: Int, b: Int, c: Int, d: Int, e: Int, f: Int, g: Int, h: Int, i: Int) = a

            class TooManyCtor(a: Int, b: Int, c: Int, d: Int, e: Int, f: Int, g: Int, h: Int, i: Int) {
                constructor(a: Int, b: Int, c: Int, d: Int, e: Int, f: Int, g: Int, h: Int, i: Int, j: Int) :
                    this(a, b, c, d, e, f, g, h, i)
            }
            """,
        )
        assertEquals(3, findings.size)
    }

    @Test
    fun ignoresDefaultParametersDataClassesOverridesAndComposableDeclarations() {
        val findings = lint(
            """
            package probe

            annotation class Composable

            data class BigData(
                val a: Int,
                val b: Int,
                val c: Int,
                val d: Int,
                val e: Int,
                val f: Int,
                val g: Int,
                val h: Int,
                val i: Int,
            )

            @Composable
            fun Screen(a: Int, b: Int, c: Int, d: Int, e: Int, f: Int, g: Int, h: Int, i: Int) = Unit

            fun withDefaults(a: Int, b: Int, c: Int, d: Int, e: Int, f: Int, g: Int, h: Int, i: Int = 0) = a

            fun withComposableParam(
                a: Int,
                b: Int,
                c: Int,
                d: Int,
                e: Int,
                f: Int,
                g: Int,
                h: Int,
                slot: @Composable () -> Unit,
            ) = slot()

            class Sub {
                override fun call(a: Int, b: Int, c: Int, d: Int, e: Int, f: Int, g: Int, h: Int, i: Int) = Unit
            }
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
