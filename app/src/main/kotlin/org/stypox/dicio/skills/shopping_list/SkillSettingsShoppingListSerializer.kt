package org.stypox.dicio.skills.shopping_list

import androidx.datastore.core.CorruptionException
import androidx.datastore.core.Serializer
import com.google.protobuf.InvalidProtocolBufferException
import java.io.InputStream
import java.io.OutputStream

object SkillSettingsShoppingListSerializer : Serializer<SkillSettingsShoppingList> {
    override val defaultValue: SkillSettingsShoppingList =
        SkillSettingsShoppingList.getDefaultInstance()

    override suspend fun readFrom(input: InputStream): SkillSettingsShoppingList {
        try {
            return SkillSettingsShoppingList.parseFrom(input)
        } catch (exception: InvalidProtocolBufferException) {
            throw CorruptionException("Cannot read proto", exception)
        }
    }

    override suspend fun writeTo(t: SkillSettingsShoppingList, output: OutputStream) {
        t.writeTo(output)
    }
}
