package gg.grounds.locale

import com.velocitypowered.api.proxy.Player
import java.lang.reflect.Proxy
import java.util.Locale
import java.util.UUID
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PlayerLocaleCacheTest {
    private class FakePlayer(val id: UUID) {
        var effectiveLocale: Locale? = null

        val player: Player =
            Proxy.newProxyInstance(Player::class.java.classLoader, arrayOf(Player::class.java)) {
                _,
                method,
                args ->
                when (method.name) {
                    "getUniqueId" -> id
                    "isActive" -> true
                    "setEffectiveLocale" -> {
                        effectiveLocale = args[0] as Locale?
                        null
                    }
                    "getEffectiveLocale" -> effectiveLocale
                    else -> throw UnsupportedOperationException(method.name)
                }
            } as Player
    }

    @Test
    fun choosingALanguageCachesItAndMakesItTheEffectiveLocale() {
        val cache = PlayerLocaleCache()
        val fake = FakePlayer(UUID.randomUUID())

        cache.choose(fake.player, Locale.GERMAN)

        assertEquals(Locale.GERMAN, cache.get(fake.id))
        assertEquals(
            Locale.GERMAN,
            fake.effectiveLocale,
            "Velocity renders relayed messages and reports Identity.LOCALE from the effective locale",
        )
    }

    @Test
    fun aStoredPreferenceCanBeClearedToFollowTheClient() {
        val cache = PlayerLocaleCache()
        val fake = FakePlayer(UUID.randomUUID())
        assertTrue(cache.register(fake.player))
        val initialRead = checkNotNull(cache.beginRefresh(fake.player))

        cache.applyRead(initialRead, Locale.GERMAN)
        assertEquals(Locale.GERMAN, cache.get(fake.id))
        assertEquals(Locale.GERMAN, fake.effectiveLocale)

        val refresh = checkNotNull(cache.beginRefresh(fake.player))
        cache.applyRead(refresh, null)

        assertNull(cache.get(fake.id))
        assertNull(fake.effectiveLocale, "null makes Velocity use the client's locale")
    }

    @Test
    fun aSupersededReadCannotChangeTheCurrentLocale() {
        val cache = PlayerLocaleCache()
        val fake = FakePlayer(UUID.randomUUID())
        assertTrue(cache.register(fake.player))
        val initialRead = checkNotNull(cache.beginRefresh(fake.player))
        val refresh = checkNotNull(cache.beginRefresh(fake.player))

        cache.applyRead(refresh, Locale.FRENCH)
        cache.applyRead(initialRead, Locale.GERMAN)

        assertEquals(Locale.FRENCH, cache.get(fake.id))
        assertEquals(Locale.FRENCH, fake.effectiveLocale)
    }

    @Test
    fun oldWriteCompletionCannotUnblockAReconnectedPlayersWrite() {
        val cache = PlayerLocaleCache()
        val previous = FakePlayer(UUID.randomUUID())
        val current = FakePlayer(previous.id)
        val previousWrite = checkNotNull(cache.choose(previous.player, Locale.GERMAN))
        assertTrue(cache.register(current.player))
        val currentWrite = checkNotNull(cache.choose(current.player, Locale.FRENCH))

        cache.completeWrite(previousWrite)

        assertNull(cache.beginRefresh(current.player))
        assertEquals(Locale.FRENCH, cache.get(current.id))
        assertEquals(Locale.FRENCH, current.effectiveLocale)

        cache.completeWrite(currentWrite)
        assertEquals(Locale.FRENCH, cache.get(current.id), "completion keeps the session choice")
        val refresh = checkNotNull(cache.beginRefresh(current.player))
        cache.applyRead(refresh, Locale.ENGLISH)
        assertEquals(Locale.ENGLISH, current.effectiveLocale)
    }

    @Test
    fun disconnectKeepsOnlyTheAcceptedWriteUntilCompletionOrReplacement() {
        val cache = PlayerLocaleCache()
        val previous = FakePlayer(UUID.randomUUID())
        val detached = checkNotNull(cache.choose(previous.player, Locale.FRENCH))

        cache.remove(previous.player)
        assertNull(cache.get(previous.id))
        assertTrue(cache.isPending(detached))

        val replacement = FakePlayer(previous.id)
        assertTrue(cache.register(replacement.player))
        assertFalse(cache.isPending(detached))

        val last = checkNotNull(cache.choose(replacement.player, Locale.ENGLISH))
        cache.remove(replacement.player)
        assertTrue(cache.isPending(last))
        cache.completeWrite(last)
        assertFalse(cache.isPending(last))
        assertNull(cache.get(replacement.id))
    }
}
