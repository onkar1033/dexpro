package com.dexpro.app

import com.dexpro.app.util.NetworkAndDeviceUtils
import com.dexpro.app.util.NetworkAndDeviceUtils.InterfaceCandidate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkIpSelectorTest {

    @Test
    fun rankLocalIpv4Candidates_excludesClat192002AndCellularRmnet() {
        val list = listOf(
            InterfaceCandidate("v4-rmnet_data0", "192.0.0.2"),
            InterfaceCandidate("rmnet_data1", "10.154.247.139"),
            InterfaceCandidate("ncm0", "192.168.42.129"),
            InterfaceCandidate("swlan0", "192.168.137.1"),
            InterfaceCandidate("wlan0", "192.168.1.55")
        )
        val ranked = NetworkAndDeviceUtils.rankLocalIpv4Candidates(list)
        assertFalse(ranked.contains("192.0.0.2"))
        assertFalse(ranked.contains("10.154.247.139"))
        assertEquals(listOf("192.168.42.129", "192.168.137.1", "192.168.1.55"), ranked)
    }

    @Test
    fun rankLocalIpv4Candidates_returnsEmptyWhenOnlyCellularExists() {
        val list = listOf(
            InterfaceCandidate("v4-rmnet_data0", "192.0.0.2"),
            InterfaceCandidate("ccmni0", "100.64.10.5")
        )
        assertTrue(NetworkAndDeviceUtils.rankLocalIpv4Candidates(list).isEmpty())
    }
}
