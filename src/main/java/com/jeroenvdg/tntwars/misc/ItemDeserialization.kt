package com.jeroenvdg.tntwars.misc
import org.bukkit.configuration.ConfigurationSection
import org.bukkit.configuration.file.YamlConfiguration
import org.bukkit.inventory.ItemStack
import java.io.File
import kotlin.random.Random

object ItemDeserialization {
    fun toSnbt(value: Any?): String = when (value) {
        is ConfigurationSection -> toSnbt(value.getValues(false))

        is Map<*, *> -> value.entries.joinToString(
            separator = ",",
            prefix = "{",
            postfix = "}"
        ) { (key, data) ->
            "${quoteSnbt(key.toString())}:${toSnbt(data)}"
        }

        is List<*> -> value.joinToString(
            separator = ",",
            prefix = "[",
            postfix = "]"
        ) { toSnbt(it) }

        is Number -> value.toString()
        is Boolean -> if (value) "1b" else "0b"

        is String -> {
            if (value.matches(Regex("-?\\d+[bBsSlL]"))) {
                value
            } else {
                quoteSnbt(value)
            }
        }

        else -> error("Unsupported NBT value: $value")
    }

    fun quoteSnbt(value: String): String {
        return "\"" + value
            .replace("\\", "\\\\")
            .replace("\"", "\\\"") + "\""
    }
}