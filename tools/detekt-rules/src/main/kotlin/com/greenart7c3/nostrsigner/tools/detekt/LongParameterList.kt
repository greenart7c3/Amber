package com.greenart7c3.nostrsigner.tools.detekt

import dev.detekt.api.Config
import dev.detekt.api.Configuration
import dev.detekt.api.Entity
import dev.detekt.api.Finding
import dev.detekt.api.Rule
import dev.detekt.api.config
import java.net.URI
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.psi.KtAnnotationEntry
import org.jetbrains.kotlin.psi.KtClass
import org.jetbrains.kotlin.psi.KtClassOrObject
import org.jetbrains.kotlin.psi.KtConstructor
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.KtParameter
import org.jetbrains.kotlin.psi.KtPrimaryConstructor
import org.jetbrains.kotlin.psi.KtSecondaryConstructor

class LongParameterList(config: Config) :
    Rule(
        config,
        "Long parameter lists are hard to read and call; group related inputs into a data class.",
        URI("https://github.com/greenart7c3/Amber/blob/master/config/detekt/amber.yml"),
    ) {
    @Configuration("Maximum number of parameters allowed for a function.")
    private val allowedFunctionParameters: Int by config(8)

    @Configuration("Maximum number of parameters allowed for a constructor.")
    private val allowedConstructorParameters: Int by config(8)

    @Configuration("Ignore parameters that declare a default value.")
    private val ignoreDefaultParameters: Boolean by config(true)

    @Configuration("Ignore constructors of data classes.")
    private val ignoreDataClasses: Boolean by config(true)

    @Configuration("Ignore declarations or parameters annotated with any of these short names.")
    private val ignoreAnnotatedParameter: List<String> by config(listOf("Composable"))

    override fun visitNamedFunction(function: KtNamedFunction) {
        super.visitNamedFunction(function)
        if (function.hasModifier(KtTokens.OVERRIDE_KEYWORD)) return
        if (hasIgnoredAnnotation(function.annotationEntries)) return
        val count = countedParameters(function.valueParameters)
        if (count > allowedFunctionParameters) {
            report(
                Finding(
                    Entity.atName(function),
                    "The function ${function.name} has $count parameters (maximum allowed: $allowedFunctionParameters).",
                ),
            )
        }
    }

    override fun visitPrimaryConstructor(constructor: KtPrimaryConstructor) {
        super.visitPrimaryConstructor(constructor)
        checkConstructor(constructor, constructor.getContainingClassOrObject())
    }

    override fun visitSecondaryConstructor(constructor: KtSecondaryConstructor) {
        super.visitSecondaryConstructor(constructor)
        checkConstructor(constructor, constructor.getContainingClassOrObject())
    }

    private fun checkConstructor(constructor: KtConstructor<*>, owner: KtClassOrObject) {
        if (ignoreDataClasses && owner is KtClass && owner.isData()) return
        if (hasIgnoredAnnotation(owner.annotationEntries) || hasIgnoredAnnotation(constructor.annotationEntries)) return
        val count = countedParameters(constructor.valueParameters)
        if (count > allowedConstructorParameters) {
            report(
                Finding(
                    Entity.from(constructor),
                    "The constructor of ${owner.name} has $count parameters (maximum allowed: $allowedConstructorParameters).",
                ),
            )
        }
    }

    private fun countedParameters(parameters: List<KtParameter>): Int = parameters.count { param ->
        !(ignoreDefaultParameters && param.hasDefaultValue()) &&
            !hasIgnoredAnnotation(param.annotationEntries) &&
            !hasIgnoredAnnotation(param.typeReference?.annotationEntries.orEmpty())
    }

    private fun hasIgnoredAnnotation(entries: List<KtAnnotationEntry>): Boolean = entries.any { it.shortName?.asString() in ignoreAnnotatedParameter }
}
