package com.jondude1.birdnetgo.server

import java.net.Inet4Address
import java.net.NetworkInterface

object NetworkAddresses {
    /** Addresses other devices can use to reach this phone: Wi-Fi / Ethernet / hotspot / VPN, not mobile data. */
    fun urls(port: Int): List<String> = try {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback && !isCellular(it.name) }
            .flatMap { ni -> ni.inetAddresses.toList() }
            .filterIsInstance<Inet4Address>()
            .filter { it.isSiteLocalAddress || isCgnat(it) }
            .mapNotNull { it.hostAddress }
            .distinct()
            .map { "http://$it:$port" }
    } catch (_: Exception) {
        emptyList()
    }

    private fun isCellular(name: String): Boolean {
        val n = name.lowercase()
        return n.startsWith("rmnet") || n.startsWith("ccmni") || n.startsWith("v4-rmnet") || n.startsWith("pdp")
    }

    /** 100.64.0.0/10, which Tailscale uses. */
    private fun isCgnat(a: Inet4Address): Boolean {
        val b = a.address
        return (b[0].toInt() and 0xFF) == 100 && (b[1].toInt() and 0xC0) == 64
    }
}
