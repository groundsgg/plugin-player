package gg.grounds.locale

import com.velocitypowered.api.proxy.Player
import java.lang.reflect.Proxy
import java.util.Locale
import java.util.UUID
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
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
        val initialRead = checkNotNull(cache.beginLoginRead(fake.player))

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
        val initialRead = checkNotNull(cache.beginLoginRead(fake.player))
        val refresh = checkNotNull(cache.beginRefresh(fake.player))

        cache.applyRead(refresh, Locale.FRENCH)
        cache.applyRead(initialRead, Locale.GERMAN)

        assertEquals(Locale.FRENCH, cache.get(fake.id))
        assertEquals(Locale.FRENCH, fake.effectiveLocale)
    }
}
