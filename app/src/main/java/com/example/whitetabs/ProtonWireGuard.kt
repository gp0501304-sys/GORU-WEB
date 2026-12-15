package com.example.whitetabs

import android.content.Context
import com.wireguard.android.backend.GoBackend
import com.wireguard.android.backend.Tunnel
import com.wireguard.config.Config
import java.io.ByteArrayInputStream

/** Embedded WireGuard backend. Proton supplies the actual peer/key configuration. */
class ProtonWireGuard(context: Context) {
    private val backend = GoBackend(context.applicationContext)
    private val tunnel = object : Tunnel {
        override fun getName(): String = "GoruProtonVPN"
        override fun onStateChange(newState: Tunnel.State) {}
    }

    fun connect(configText: String, browserOnly: Boolean, packageName: String) {
        require(configText.contains("[Interface]", ignoreCase = true) &&
                configText.contains("[Peer]", ignoreCase = true)) {
            "This does not look like a WireGuard configuration."
        }
        val text = if (browserOnly) {
            val interfaceStart = configText.indexOf("[Interface]", ignoreCase = true)
            val peerStart = configText.indexOf("[Peer]", interfaceStart, ignoreCase = true)
            require(interfaceStart >= 0 && peerStart > interfaceStart) { "Invalid WireGuard configuration sections." }
            val interfaceBlock = configText.substring(interfaceStart, peerStart)
            require(!interfaceBlock.contains("IncludedApplications", true) &&
                    !interfaceBlock.contains("ExcludedApplications", true)) {
                "Remove existing app-routing lines from this config before using GORU WEB Only mode."
            }
            configText.substring(0, peerStart) +
                    "IncludedApplications = $packageName\n\n" +
                    configText.substring(peerStart)
        } else configText

        val parsed = Config.parse(ByteArrayInputStream(text.toByteArray(Charsets.UTF_8)))
        backend.setState(tunnel, Tunnel.State.UP, parsed)
    }

    fun disconnect() {
        backend.setState(tunnel, Tunnel.State.DOWN, null)
    }
}
