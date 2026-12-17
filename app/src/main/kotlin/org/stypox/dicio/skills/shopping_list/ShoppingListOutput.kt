package org.stypox.dicio.skills.shopping_list

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.dicio.skill.context.SkillContext
import org.dicio.skill.skill.SkillOutput
import org.stypox.dicio.R
import org.stypox.dicio.io.graphical.Headline
import org.stypox.dicio.io.graphical.HeadlineSpeechSkillOutput
import org.stypox.dicio.util.getString

sealed interface ShoppingListOutput : SkillOutput {

    data class Added(
        private val added: List<String>,
        private val already: List<String>,
    ) : ShoppingListOutput, HeadlineSpeechSkillOutput {
        override fun getSpeechOutput(ctx: SkillContext): String {
            val parts = ArrayList<String>()
            if (added.isNotEmpty()) {
                parts.add(ctx.getString(R.string.skill_shopping_list_added, join(ctx, added)))
            }
            if (already.isNotEmpty()) {
                parts.add(ctx.getString(R.string.skill_shopping_list_already, join(ctx, already)))
            }
            return parts.joinToString(". ")
        }
    }

    data class Content(private val items: List<String>) : ShoppingListOutput {
        override fun getSpeechOutput(ctx: SkillContext): String =
            if (items.isEmpty()) {
                ctx.getString(R.string.skill_shopping_list_empty)
            } else {
                ctx.getString(R.string.skill_shopping_list_content, join(ctx, items))
            }

        @Composable
        override fun GraphicalOutput(ctx: SkillContext) {
            if (items.isEmpty()) {
                Headline(text = getSpeechOutput(ctx))
                return
            }
            Column(
                verticalArrangement = Arrangement.spacedBy(6.dp),
                horizontalAlignment = Alignment.Start,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = ctx.getString(R.string.skill_name_shopping_list),
                    style = MaterialTheme.typography.titleLarge,
                )
                for (item in items) {
                    Text(
                        text = "• $item",
                        style = MaterialTheme.typography.bodyLarge,
                    )
                }
            }
        }
    }

    data object WhatToAdd : ShoppingListOutput, HeadlineSpeechSkillOutput {
        override fun getSpeechOutput(ctx: SkillContext): String =
            ctx.getString(R.string.skill_shopping_list_what)
    }

    data object NotConfigured : ShoppingListOutput, HeadlineSpeechSkillOutput {
        override fun getSpeechOutput(ctx: SkillContext): String =
            ctx.getString(R.string.skill_shopping_list_not_configured)
    }

    data object Unreachable : ShoppingListOutput, HeadlineSpeechSkillOutput {
        override fun getSpeechOutput(ctx: SkillContext): String =
            ctx.getString(R.string.skill_shopping_list_unreachable)
    }

    data object BadCertificate : ShoppingListOutput, HeadlineSpeechSkillOutput {
        override fun getSpeechOutput(ctx: SkillContext): String =
            ctx.getString(R.string.skill_shopping_list_bad_certificate)
    }

    data object AuthFailed : ShoppingListOutput, HeadlineSpeechSkillOutput {
        override fun getSpeechOutput(ctx: SkillContext): String =
            ctx.getString(R.string.skill_shopping_list_auth_failed)
    }

    data class ListNotFound(private val listName: String) :
        ShoppingListOutput, HeadlineSpeechSkillOutput {
        override fun getSpeechOutput(ctx: SkillContext): String =
            ctx.getString(R.string.skill_shopping_list_list_not_found, listName)
    }

    data class Failed(private val reason: String) : ShoppingListOutput, HeadlineSpeechSkillOutput {
        override fun getSpeechOutput(ctx: SkillContext): String =
            ctx.getString(R.string.skill_shopping_list_error, reason)
    }

    companion object {
        internal fun join(ctx: SkillContext, items: List<String>): String =
            if (items.size <= 1) {
                items.joinToString()
            } else {
                items.dropLast(1).joinToString(", ") +
                        ctx.getString(R.string.skill_shopping_list_and) + items.last()
            }
    }
}
