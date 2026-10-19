package com.david.roomlight.remote

import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.NetworkInterface

/**
 * Who may talk to the PC control server: only devices on David's Tailscale network
 * (100.64.0.0/10 and fd7a:115c:a1e0::/48) and this phone itself (loopback, used for
 * testing through adb). Everything else (home Wi-Fi, mobile network) is refused.
 */
object AddressFilter {

    fun allowed(address: InetAddress?): Boolean {
        address ?: return false
        val v4 = ipv4Of(address)
        if (v4 != null) return (v4[0].toInt() and 0xFF) == 127 || isTailscaleV4(v4)
        return address.isLoopbackAddress || isTailscaleV6(address.address)
    }

    /** 100.64.0.0/10: first byte 100, top two bits of the second byte 01. */
    fun isTailscaleV4(b: ByteArray): Boolean =
        b.size == 4 && (b[0].toInt() and 0xFF) == 100 && (b[1].toInt() and 0xC0) == 0x40

    /** fd7a:115c:a1e0::/48. */
    fun isTailscaleV6(b: ByteArray): Boolean {
        if (b.size != 16) return false
        val prefix = intArrayOf(0xFD, 0x7A, 0x11, 0x5C, 0xA1, 0xE0)
        return prefix.indices.all { (b[it].toInt() and 0xFF) == prefix[it] }
    }

    /** The IPv4 address, also when it arrives written as IPv6 (::ffff:a.b.c.d). */
    private fun ipv4Of(a: InetAddress): ByteArray? {
        if (a is Inet4Address) return a.address
        val b = a.address
        if (a is Inet6Address && b.size == 16 &&
            (0 until 10).all { b[it].toInt() == 0 } &&
            (b[10].toInt() and 0xFF) == 0xFF && (b[11].toInt() and 0xFF) == 0xFF
        ) {
            return b.copyOfRange(12, 16)
        }
        return null
    }

    /** This phone's own Tailscale IPv4 address, if Tailscale is running (shown on the card). */
    fun ownTailscaleAddress(): String? = try {
        NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            .flatMap { it.inetAddresses.toList() }
            .firstOrNull { it is Inet4Address && isTailscaleV4(it.address) }
            ?.hostAddress
    } catch (e: Exception) {
        null
    }
}
