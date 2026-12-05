package gg.grounds.locale

import com.mojang.brigadier.CommandDispatcher
import com.velocitypowered.api.command.CommandSource
import com.velocitypowered.api.proxy.Player
import gg.grounds.i18n.LocaleResolver
import gg.grounds.i18n.Translations
import gg.grounds.locale.commands.LangCommand
import gg.grounds.presence.PlayerPresenceService
import java.lang.reflect.Proxy
import java.util.Locale
import java.util.UUID
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.slf4j.helpers.NOPLogger

class LangCommandTest {
    private val id = UUID.randomUUID()
    private var locale = Locale.ENGLISH
    private val received = mutableListOf<String>()
    private val cache = PlayerLocaleCache()
    private val player =
        Proxy.newProxyInstance(Player::class.java.classLoader, arrayOf(Player::class.java)) {
            _,
            method,
            args ->
            when (method.name) {
                "getUniqueId" -> id
                "isActive" -> true
                "setEffectiveLocale" -> {
                    locale = args[0] as Locale
                    null
                }
                "getEffectiveLocale" -> locale
                "sendMessage" -> {
                    received +=
                        PlainTextComponentSerializer.plainText()
                            .serialize(args.filterIsInstance<Component>().last())
                    null
                }
                else -> throw UnsupportedOperationException(method.name)
            }
        } as Player
    private val dispatcher =
        CommandDispatcher<CommandSource>().apply {
            root.addChild(
                LangCommand.create(
                        cache,
                        PlayerPresenceService(),
                        NOPLogger.NOP_LOGGER,
                        Translations.forBundle(
                            "gg.grounds.player.messages",
                            javaClass.classLoader,
                            localeResolver = LocaleResolver { locale },
                        ),
                    )
                    .node
            )
        }

    @Test
    fun `switching languages confirms the full name in the newly selected language`() {
        dispatcher.execute("lang DE", player)
        assertEquals(Locale.GERMAN, cache.get(id))
        assertTrue(received.last().contains("Du erhältst deine Nachrichten jetzt auf Deutsch."))
        dispatcher.execute("lang en", player)
        assertTrue(received.last().contains("You’ll now receive your messages in English."))
    }

    @Test
    fun `help and rejected input show native language names with usable commands`() {
        dispatcher.execute("lang", player)
        assertTrue(received.last().contains("Deutsch (/lang de)"))
        dispatcher.execute("lang xx", player)
        assertTrue(received.last().contains("English (/lang en)"))
        assertEquals(null, cache.get(id))
    }
}
