package com.example.xraylite.config

/** A password-protected SOCKS5 and HTTP proxy that lets other devices use the tunnel. */
data class LanShare(val password: String) {
    companion object {
        // Shown to the user; core/config.go listens with the same two values.
        const val PORT = 10810
        const val USER = "xraylite"
    }
}
