package ai.antigem.data.local.droidspaces

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class GuestUplinksTest {
    private val draft = GuestSettings("project", "", 0, emptyList(), disableIpv6 = true)
    private val state = GuestOptions("revision", draft, false, emptyList(), true, 0, 0, 0, 0, 0, canNetwork = true)

    @Test fun orderIsExplicitAndAutomaticRemovesEveryEntry() {
        val names = listOf("wlan0", "v4-rmnet*", "rmnet_data?")
        val first = Uplinks.move(names, 1, -1)
        assertEquals(listOf("v4-rmnet*", "wlan0", "rmnet_data?"), first)
        assertEquals(names, Uplinks.move(first, 0, 1))
        assertEquals(names, Uplinks.move(names, 0, -1))
        assertEquals(names, Uplinks.move(names, 2, 1))
        val config = GuestSetup("project", draft.copy(upstreams = first))
        fun sent(item: GuestSetup) = Json.parseToJsonElement(item.request(GuestSystem.NOBLE)).jsonObject
            .getValue("settings").jsonObject.getValue("upstreams").jsonArray.map { it.jsonPrimitive.content }
        assertEquals(first, sent(config))
        assertTrue(sent(config.copy(settings = draft)).isEmpty())
    }

    @Test fun boundsAndUntrustedNamesMatchTheHelper() {
        val full = List(32) { "eth$it" }
        assertTrue(Uplinks.valid(full))
        assertFalse(Uplinks.valid(full + "one"))
        assertTrue(Uplinks.valid(listOf("v4-rmnet_data??", "eth0.1", "wlan*", "usb-0")))
        for (bad in listOf("", "..", ".", "a b", "a,b", "tun0\n", "x/y", "v4-rmnet_data???", "ä", "[ab]")) {
            assertFalse(bad, draft.copy(upstreams = listOf(bad)).valid(state))
        }
        assertFalse(draft.copy(upstreams = listOf("wlan0", "wlan0")).valid(state))
    }

    @Test fun onlyNatMayUsePinsAndOfflineRequiresAnExplicitReset() {
        val pinned = draft.copy(upstreams = listOf("absent", "rmnet*"))
        val offline = draft.copy(network = "none")
        assertTrue(pinned.valid(state))
        assertFalse(pinned.copy(network = "none").valid(state))
        assertFalse(offline.valid(state.copy(settings = pinned)))
        assertTrue(draft.valid(state.copy(settings = pinned)))
        assertTrue(offline.valid(state))
        val locked = state.copy(settings = pinned, canNetwork = false)
        assertFalse(draft.valid(locked))
        assertTrue(pinned.copy(hostname = "renamed").valid(locked))
    }

    @Test fun liveRouteMatchesAreCaseSensitiveAndUseOnlyShellWildcards() {
        for (glob in listOf("*", "wlan*", "*lan0", "wl?n?", "w**a*?", "*?*0", "wlan0*"))
            assertTrue(glob, Uplinks.matches(glob,"wlan0"))
        for (glob in listOf("wlan", "WLAN0", "wlan0?", "*.0", "wl?n*1", "wlan00*"))
            assertFalse(glob, Uplinks.matches(glob, "wlan0"))
        assertTrue(Uplinks.matches("v4-rmnet*", "v4-rmnet_data0"))
        assertFalse(Uplinks.matches("rmnet*", "v4-rmnet_data0"))
    }

    @Test fun routesDoNotClaimActiveGuestTraffic() {
        val data = Json.decodeFromString<UplinkRoutes>("""{"routes":[
            {"name":"wlan0","ipv4":true,"ipv6":true},
            {"name":"rmnet_data8","ipv4":false,"ipv6":true}],"partial":true}""")
        assertTrue(data.partial)
        assertEquals("IPv4 · IPv6", data.routes.first().families)
        assertEquals("IPv6", data.routes.last().families)
        assertTrue(Json.decodeFromString<UplinkRoutes>("""{"routes":[]}""").routes.isEmpty())
    }
}
