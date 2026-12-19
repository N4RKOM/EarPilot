package com.n4r.earpilot.scenario

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class KnownWifiTest {
    @Test
    fun rememberedNetworkMovesToTop() {
        val list = listOf(KnownWifi("Office", 1_000), KnownWifi("Home", 500))
        val updated = rememberedList(list, "home", 200_000)
        assertEquals(listOf(KnownWifi("Home", 200_000), KnownWifi("Office", 1_000)), updated)
    }

    @Test
    fun repeatedCallbackForTheTopNetworkChangesNothing() {
        val list = listOf(KnownWifi("Home", 100_000))
        assertSame(list, rememberedList(list, "Home", 130_000))
    }

    @Test
    fun listIsCapped() {
        val list = (1..KnownWifiStore.MAX_NETWORKS).map { KnownWifi("Net$it", it.toLong()) }
        val updated = rememberedList(list, "New", 10_000_000)
        assertEquals(KnownWifiStore.MAX_NETWORKS, updated.size)
        assertEquals("New", updated.first().ssid)
        assertEquals("Net${KnownWifiStore.MAX_NETWORKS - 1}", updated.last().ssid)
    }

    @Test
    fun nearbyNetworksAreMergedAndSorted() {
        val nearby = nearbyNetworks(
            listOf(
                "\"Home\"" to -80,
                "Home" to -50,
                "" to -40,
                null to -40,
                "Cafe" to -70,
                "Bus" to -70,
            ),
        )
        assertEquals(
            listOf(NearbyWifi("Home", 4), NearbyWifi("Bus", 2), NearbyWifi("Cafe", 2)),
            nearby,
        )
    }
}
