package com.greenart7c3.nostrsigner.tools.detekt

import com.intellij.psi.PsiComment
import org.jetbrains.kotlin.psi.KtFile

object CommentPolicy {
    private val toolDirectives = listOf("noinspection", "ktlint-disable", "ktlint-enable", "@formatter:", "language=")

    private val constraintLinks = Regex(
        "https?://(" +
            "github\\.com/[^/\\s]+/[^/\\s]+/(issues|pull|discussions)/\\d+" +
            "|github\\.com/nostr-protocol/nips" +
            "|issuetracker\\.google\\.com/" +
            "|youtrack\\.jetbrains\\.com/issue/" +
            "|(www\\.)?rfc-editor\\.org/" +
            "|datatracker\\.ietf\\.org/doc/" +
            ")",
    )

    private val licenseWords = Regex("(?i)\\b(copyright|license|spdx)\\b")

    fun isAllowed(comment: PsiComment): Boolean {
        val content = content(comment.text)
        return toolDirectives.any { content.startsWith(it) } ||
            constraintLinks.containsMatchIn(comment.text) ||
            isLicenseHeader(comment)
    }

    fun firstLine(text: String): String = text.lines()
        .map { content(it) }
        .firstOrNull { it.isNotEmpty() }
        .orEmpty()
        .replace(Regex("\\s+"), " ")
        .take(MAX_FIRST_LINE)

    private fun content(text: String): String = text.trim()
        .removePrefix("/**")
        .removePrefix("/*")
        .removePrefix("//")
        .removeSuffix("*/")
        .trim()
        .removePrefix("*")
        .trim()

    private fun isLicenseHeader(comment: PsiComment): Boolean {
        val file = comment.containingFile as? KtFile ?: return false
        val packageStart = file.packageDirective?.takeIf { it.textLength > 0 }?.textOffset ?: file.declarations.firstOrNull()?.textOffset ?: Int.MAX_VALUE
        return comment.textOffset < packageStart && licenseWords.containsMatchIn(comment.text)
    }

    private const val MAX_FIRST_LINE = 100
}
