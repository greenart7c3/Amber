package com.greenart7c3.nostrsigner.tools.detekt

import dev.detekt.api.RuleName
import dev.detekt.api.RuleSet
import dev.detekt.api.RuleSetId
import dev.detekt.api.RuleSetProvider

@Suppress("unused")
class AmberRuleSetProvider : RuleSetProvider {
    override val ruleSetId = RuleSetId("amber")

    override fun instance() = RuleSet(
        ruleSetId,
        mapOf(
            RuleName("NoComments") to ::NoComments,
            RuleName("NoComposeLocaleCase") to ::NoComposeLocaleCase,
            RuleName("LongParameterList") to ::LongParameterList,
        ),
    )
}
