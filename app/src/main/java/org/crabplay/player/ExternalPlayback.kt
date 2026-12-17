package org.crabplay.player

internal enum class ExternalPlayback {
    VIMU,
    SYSTEM_CHOOSER,
    PROVIDER,
}

internal fun externalPlayback(packageName: String?, authenticated: Boolean): ExternalPlayback {
    if (authenticated) return ExternalPlayback.PROVIDER

    return when (packageName) {
        // ViMu accepts content URIs but can stall when opening a proxy file descriptor.
        "net.gtvbox.vimuhd", "net.gtvbox.videoplayer" -> ExternalPlayback.VIMU
        // Preserve the URL when the system has yet to select a network player.
        "android", null -> ExternalPlayback.SYSTEM_CHOOSER
        else -> ExternalPlayback.PROVIDER
    }
}
