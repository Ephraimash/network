package com.network.app.guard.core

/** What the phone's traffic goes over right now, below any VPN. */
enum class Link { NONE, CELLULAR, OTHER }

/** The parts of a network's description that matter here. A VPN also carries the transports of the network under it. */
data class NetInfo(val vpn: Boolean, val cellular: Boolean, val other: Boolean, val validated: Boolean = true)

object Links {
    /**
     * [default] is the default network as this app sees it. Android shows an app its own VPN there, even one it isn't part of, so with our
     * tunnel up the answer is in the transports the VPN took over from the network below. Android 8 doesn't fill those in; then
     * [physical], all networks that aren't VPNs, decides the way Android picks: working Wi-Fi first, then mobile data.
     */
    fun of(default: NetInfo?, physical: Collection<NetInfo>): Link = when {
        default == null -> Link.NONE
        default.other -> Link.OTHER
        default.cellular -> Link.CELLULAR
        !default.vpn -> Link.OTHER // Bluetooth, USB and the like
        physical.any { !it.cellular && it.validated } -> Link.OTHER
        physical.any { it.cellular } -> Link.CELLULAR
        physical.isNotEmpty() -> Link.OTHER
        else -> Link.NONE
    }
}
