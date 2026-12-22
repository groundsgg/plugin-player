package gg.grounds.player.settings

import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import net.kyori.adventure.key.Key
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.event.ClickEvent

class TravelMapTest {
    @Test
    fun `only reachable foreign regions get travel actions and none changes a preference`() {
        val allowed = Key.key("grounds:travel/na")
        val targets =
            mapOf(
                "eu" to (Key.key("grounds:travel/eu") to Component.text("Europa")),
                "na" to (allowed to Component.text("Nordamerika")),
            )
        for (locale in listOf(Locale.GERMAN, Locale.FRENCH, Locale.JAPANESE)) {
            val body = TravelMap.render(locale, "EU", targets)
            val clicks =
                body.children().mapNotNull {
                    (it.clickEvent()?.payload() as? ClickEvent.Payload.Custom)?.key()
                }
            assertEquals(setOf(allowed), clicks.toSet())
        }
    }
}
