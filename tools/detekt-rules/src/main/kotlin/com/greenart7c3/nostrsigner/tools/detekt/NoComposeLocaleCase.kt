package com.greenart7c3.nostrsigner.tools.detekt

import dev.detekt.api.Config
import dev.detekt.api.Entity
import dev.detekt.api.Finding
import dev.detekt.api.Rule
import java.net.URI
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtImportDirective

class NoComposeLocaleCase(config: Config) :
    Rule(
        config,
        "Use Kotlin's locale-free lowercase()/uppercase() instead of Compose's locale-sensitive toLowerCase()/toUpperCase().",
        URI("https://github.com/greenart7c3/Amber/blob/master/config/detekt/amber.yml"),
    ) {
    override fun visitImportDirective(importDirective: KtImportDirective) {
        super.visitImportDirective(importDirective)
        if (importDirective.importPath?.pathStr in FORBIDDEN_IMPORTS) {
            report(Finding(Entity.from(importDirective), MESSAGE))
        }
    }

    override fun visitCallExpression(expression: KtCallExpression) {
        super.visitCallExpression(expression)
        if (expression.calleeExpression?.text in FORBIDDEN_CALLS) {
            report(Finding(Entity.from(expression), MESSAGE))
        }
    }

    private companion object {
        val FORBIDDEN_IMPORTS = setOf(
            "androidx.compose.ui.text.toLowerCase",
            "androidx.compose.ui.text.toUpperCase",
        )
        val FORBIDDEN_CALLS = setOf("toLowerCase", "toUpperCase")
        const val MESSAGE = "toLowerCase()/toUpperCase() follow the phone language (Turkish i); use lowercase()/uppercase()."
    }
}
