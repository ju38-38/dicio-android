package org.stypox.dicio.skills.shopping_list

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.dataStore
import kotlinx.coroutines.launch
import org.dicio.skill.context.SkillContext
import org.dicio.skill.skill.Skill
import org.dicio.skill.skill.SkillInfo
import org.stypox.dicio.R
import org.stypox.dicio.sentences.Sentences
import org.stypox.dicio.settings.ui.StringSetting

object ShoppingListInfo : SkillInfo("shopping_list") {
    // defaults for Julien's NAS; every value can be changed in the skill settings
    const val DEFAULT_URL = "https://192.168.1.196:5001/caldav/maison/"
    const val DEFAULT_USERNAME = "maison"
    const val DEFAULT_LIST_NAME = "courses"
    // public information: anyone who connects to the NAS sees this certificate
    const val DEFAULT_CERTIFICATE_SHA256 =
        "E3:AA:5D:E0:58:D5:B2:8A:63:B7:BF:32:C3:C6:60:46:94:99:B4:08:9E:1D:4B:44:F5:65:FF:5F:03:D5:09:30"

    override fun name(context: Context) =
        context.getString(R.string.skill_name_shopping_list)

    override fun sentenceExample(context: Context) =
        context.getString(R.string.skill_sentence_example_shopping_list)

    @Composable
    override fun icon() =
        rememberVectorPainter(Icons.Default.ShoppingCart)

    override fun build(ctx: SkillContext): Skill<*>? {
        val data = Sentences.ShoppingList[ctx.sentencesLanguage] ?: return null
        return ShoppingListSkill(ShoppingListInfo, data)
    }

    internal val Context.shoppingListDataStore by dataStore(
        fileName = "skill_settings_shopping_list.pb",
        serializer = SkillSettingsShoppingListSerializer,
        corruptionHandler = ReplaceFileCorruptionHandler {
            SkillSettingsShoppingListSerializer.defaultValue
        },
    )

    override val renderSettings: @Composable () -> Unit get() = @Composable {
        val dataStore = LocalContext.current.shoppingListDataStore
        val data by dataStore.data.collectAsState(SkillSettingsShoppingListSerializer.defaultValue)
        val scope = rememberCoroutineScope()

        fun update(block: SkillSettingsShoppingList.Builder.() -> Unit) {
            scope.launch {
                dataStore.updateData { settings -> settings.toBuilder().apply(block).build() }
            }
        }

        Column {
            StringSetting(
                title = stringResource(R.string.pref_shopping_list_password),
                descriptionWhenEmpty = stringResource(R.string.pref_shopping_list_password_empty),
                isPassword = true,
            ).Render(
                value = data.password,
                onValueChange = { update { setPassword(it) } },
            )

            StringSetting(
                title = stringResource(R.string.pref_shopping_list_list_name),
                descriptionWhenEmpty = DEFAULT_LIST_NAME,
            ).Render(
                value = data.listName,
                onValueChange = { update { setListName(it.trim()) } },
            )

            StringSetting(
                title = stringResource(R.string.pref_shopping_list_username),
                descriptionWhenEmpty = DEFAULT_USERNAME,
            ).Render(
                value = data.username,
                onValueChange = { update { setUsername(it.trim()) } },
            )

            StringSetting(
                title = stringResource(R.string.pref_shopping_list_url),
                descriptionWhenEmpty = DEFAULT_URL,
            ).Render(
                value = data.url,
                onValueChange = { update { setUrl(it.trim()) } },
            )

            StringSetting(
                title = stringResource(R.string.pref_shopping_list_certificate),
                descriptionWhenEmpty = DEFAULT_CERTIFICATE_SHA256,
            ).Render(
                value = data.certificateSha256,
                onValueChange = { update { setCertificateSha256(it.trim()) } },
            )
        }
    }
}
