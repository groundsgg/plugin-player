package gg.grounds.player.settings

import com.google.gson.JsonParser
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import kotlin.test.*
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class RegionSelectionFlowTest {
    @TempDir lateinit var temporary: Path
    private val plain = PlainTextComponentSerializer.plainText()

    @Test
    fun `manual prompts locally and automatic cancels without saving a fake default`() {
        SettingsFlowFixture(temporary).use { f ->
            val initial = f.open(SettingsMenu.Tab.REGION)
            val stale = f.token(initial, 300, SettingsRenderer.REGION_CARD_TOP + 18)
            val choosing = f.click(initial, 300, SettingsRenderer.REGION_CARD_TOP + 18)
            assertTrue(plain.serialize(choosing.body).contains("Choose your continent on the map"))
            assertTrue(plain.serialize(choosing.body).contains("Automatic"))
            f.menu.onClick(f.current, stale)
            assertTrue(f.shown.isEmpty())
            val canceled = f.click(choosing, 230, SettingsRenderer.REGION_CARD_TOP + 18)
            assertFalse(plain.serialize(canceled.body).contains("Choose your continent on the map"))
            assertEquals(2, f.requests.size)
            assertTrue(f.writes.isEmpty())
            assertNull(f.region)
        }
    }

    @Test
    fun `all six continents save their exact codes without online information and automatic writes null`() {
        val points =
            listOf(
                "na" to (40.0 to -100.0),
                "sa" to (-10.0 to -55.0),
                "eu" to (48.0 to 10.0),
                "af" to (5.0 to 20.0),
                "as" to (60.0 to 100.0),
                "oc" to (-25.0 to 135.0),
            )
        for ((code, point) in points) SettingsFlowFixture(temporary).use { f ->
            val initial = f.open(SettingsMenu.Tab.REGION)
            val choosing = f.click(initial, 300, SettingsRenderer.REGION_CARD_TOP + 18)
            val selected = f.pick(choosing, point.first, point.second)
            assertFalse(plain.serialize(selected.body).contains("Choose your continent on the map"))
            val write = f.nextWrite()
            assertEquals("region", write.first)
            assertEquals(code, JsonParser.parseString(write.second).asJsonObject["region"].asString)
            val confirmed = f.dialog()
            f.click(confirmed, 230, SettingsRenderer.REGION_CARD_TOP + 18)
            val auto = f.nextWrite()
            assertTrue(JsonParser.parseString(auto.second).asJsonObject["region"].isJsonNull)
            assertEquals(4, f.requests.size)
        }
    }

    @Test
    fun `held region write orders a later automatic choice and cannot reopen after close`() {
        SettingsFlowFixture(temporary).use { f ->
            f.hold = true
            val initial = f.open(SettingsMenu.Tab.REGION)
            val selected = f.pick(initial, 48.0, 10.0)
            f.entered.get(5, TimeUnit.SECONDS)
            val automatic = f.click(selected, 230, SettingsRenderer.REGION_CARD_TOP + 18)
            assertEquals(1, f.writes.size)
            f.menu.onClick(f.current, automatic.close)
            assertEquals(f.current, f.closed.poll(5, TimeUnit.SECONDS))
            f.release.complete(Unit)
            assertEquals(
                "eu",
                JsonParser.parseString(f.nextWrite().second).asJsonObject["region"].asString,
            )
            assertTrue(
                JsonParser.parseString(f.nextWrite().second).asJsonObject["region"].isJsonNull
            )
            // Reopening joins behind both accepted writes and proves the final persisted value.
            val reopened = f.open(SettingsMenu.Tab.REGION)
            assertNull(f.region)
            assertTrue(plain.serialize(reopened.body).contains("Automatic"))
            assertTrue(f.shown.isEmpty())
        }
    }

    @Test
    fun `closing a manual prompt abandons local selection and reconnect rejects old region tokens`() {
        SettingsFlowFixture(temporary).use { f ->
            val choosing =
                f.click(f.open(SettingsMenu.Tab.REGION), 300, SettingsRenderer.REGION_CARD_TOP + 18)
            val oldPick =
                WorldMap.project(48.0, 10.0).let { (x, y) ->
                    f.token(
                        choosing,
                        9 + (x + 1) * 366 / 332,
                        SettingsRenderer.MAP_TOP + (y + 1) * 146 / 132,
                    )
                }
            f.menu.onClick(f.current, choosing.close)
            val reopened = f.open(SettingsMenu.Tab.REGION)
            assertFalse(plain.serialize(reopened.body).contains("Choose your continent on the map"))
            assertNull(f.region)
            assertTrue(f.writes.isEmpty())
            val previous = f.current
            f.menu.forget(previous)
            f.current = SettingsFlowFixture.Player(previous.id)
            f.open(SettingsMenu.Tab.REGION)
            f.menu.onClick(f.current, oldPick)
            assertTrue(f.shown.isEmpty())
            assertTrue(f.writes.isEmpty())
        }
    }

    @Test
    fun `held region write survives reconnect without reopening or accepting the old map token`() {
        SettingsFlowFixture(temporary).use { f ->
            f.hold = true
            val initial = f.open(SettingsMenu.Tab.REGION)
            val oldPick =
                WorldMap.project(48.0, 10.0).let { (x, y) ->
                    f.token(
                        initial,
                        9 + (x + 1) * 366 / 332,
                        SettingsRenderer.MAP_TOP + (y + 1) * 146 / 132,
                    )
                }
            f.menu.onClick(f.current, oldPick)
            f.dialog()
            f.entered.get(5, TimeUnit.SECONDS)
            f.menu.onClick(f.current, oldPick)
            assertTrue(f.shown.isEmpty())
            val previous = f.current
            f.menu.forget(previous)
            f.current = SettingsFlowFixture.Player(previous.id)
            f.menu.open(f.current, SettingsMenu.Tab.REGION)
            f.release.complete(Unit)
            f.dialog()
            assertEquals("eu", f.region)
            f.menu.onClick(f.current, oldPick)
            f.menu.onClick(previous, oldPick)
            assertTrue(f.shown.isEmpty())
            assertEquals(1, f.writes.size)
        }
    }

    @Test
    fun `leaving the region tab abandons the local prompt without fetching or writing`() {
        SettingsFlowFixture(temporary).use { f ->
            val choosing =
                f.click(f.open(SettingsMenu.Tab.REGION), 300, SettingsRenderer.REGION_CARD_TOP + 18)
            val general = f.click(choosing, "General")
            val regionTab = f.click(general, "Region")
            assertFalse(
                plain.serialize(regionTab.body).contains("Choose your continent on the map")
            )
            assertNull(f.region)
            assertTrue(f.writes.isEmpty())
            assertEquals(2, f.requests.size)
        }
    }
}
