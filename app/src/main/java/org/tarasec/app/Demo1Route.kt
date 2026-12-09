package org.tarasec.app

/**
 * Demo 1 on a direct hotspot only works when the phone's traffic to the
 * endpoints really passes through that hotspot. A VPN on the phone, mobile
 * data or another router can carry it past the hotspot instead; the hotspot
 * then marks the phone while the endpoints see a different gateway.
 *
 * The endpoint reports the sender address it sees. That address's gateway
 * configuration names the gateway (its hostname), which is compared with the
 * hotspot's own name. Kept free of Android types so it can be unit tested.
 */
object Demo1Route {
    enum class Verdict { THROUGH_HOTSPOT, BYPASSES_HOTSPOT, UNVERIFIED }

    data class PhonePath(val vpnActive: Boolean, val mobileDataDefault: Boolean)

    /**
     * hotspotName: name the hotspot reports for itself.
     * observedGatewayName: name reported by the address the endpoint saw as
     * sender, or null when the endpoint or that address could not be read.
     */
    fun verdict(hotspotName: String?, observedGatewayName: String?): Verdict {
        val hotspot = hotspotName?.trim().orEmpty()
        val observed = observedGatewayName?.trim().orEmpty()
        if (hotspot.isEmpty() || observed.isEmpty()) return Verdict.UNVERIFIED
        return if (hotspot.equals(observed, ignoreCase = true)) Verdict.THROUGH_HOTSPOT else Verdict.BYPASSES_HOTSPOT
    }

    /** The likely reason, from what Android reports about the phone's networks. */
    fun likelyCause(path: PhonePath): String = when {
        path.vpnActive -> "A VPN is active on this phone, so the demo traffic leaves inside the VPN tunnel."
        path.mobileDataDefault -> "Android is sending traffic over mobile data instead of this Wi-Fi."
        else -> "Something on this phone or network routes the traffic past the hotspot."
    }

    /** Red warning text, or null when nothing needs to be said. */
    fun warning(
        verdict: Verdict,
        path: PhonePath,
        hotspotName: String,
        observedIp: String,
        observedGatewayName: String?
    ): String? = when {
        verdict == Verdict.BYPASSES_HOTSPOT ->
            "Demo traffic is not passing through the hotspot \"$hotspotName\". " +
                "The endpoint sees $observedIp (\"${observedGatewayName.orEmpty()}\") as the sender. " +
                likelyCause(path) +
                " Set INFECTED and CLEAN now use \"${observedGatewayName.orEmpty()}\", the gateway the traffic really passes. " +
                "Turn the VPN or mobile data off to demonstrate this hotspot."
        verdict == Verdict.UNVERIFIED && (path.vpnActive || path.mobileDataDefault) ->
            "Could not confirm that demo traffic passes through the hotspot \"$hotspotName\". " +
                likelyCause(path) + " Turn it off during the hotspot demo, or Set INFECTED may have no visible effect."
        else -> null
    }
}
