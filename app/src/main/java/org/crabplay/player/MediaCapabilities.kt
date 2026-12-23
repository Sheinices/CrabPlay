package org.crabplay.player

import android.content.Context
import android.media.AudioFormat
import android.media.AudioManager
import android.os.Build
import android.view.Display
import android.view.WindowManager

internal data class DeviceMediaCapabilities(
    val hdrTypes: Set<String>,
    val supportsDolbyVision: Boolean,
    val passthroughFormats: List<String>,
)

internal object MediaCapabilities {
    @Suppress("DEPRECATION")
    fun detect(context: Context): DeviceMediaCapabilities {
        val display = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching { context.display }.getOrNull()
        } else {
            null
        } ?: (context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager)?.defaultDisplay

        val hdr = linkedSetOf<String>()
        var dv = false
        val capabilities = display?.hdrCapabilities
        if (capabilities != null) {
            val types = capabilities.supportedHdrTypes
            for (type in types) {
                when (type) {
                    Display.HdrCapabilities.HDR_TYPE_DOLBY_VISION -> {
                        hdr += "Dolby Vision"
                        dv = true
                    }
                    Display.HdrCapabilities.HDR_TYPE_HDR10 -> hdr += "HDR10"
                    Display.HdrCapabilities.HDR_TYPE_HLG -> hdr += "HLG"
                    else -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                        type == Display.HdrCapabilities.HDR_TYPE_HDR10_PLUS
                    ) {
                        hdr += "HDR10+"
                    }
                }
            }
        }

        val passthrough = detectPassthroughFormats(context)
        return DeviceMediaCapabilities(
            hdrTypes = hdr,
            supportsDolbyVision = dv,
            passthroughFormats = passthrough,
        )
    }

    private fun detectPassthroughFormats(context: Context): List<String> {
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return emptyList()
        val encodings = linkedSetOf<Int>()
        for (device in audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
            for (enc in device.encodings) {
                encodings += enc
            }
        }
        val formats = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N_MR1 &&
            AudioFormat.ENCODING_DOLBY_TRUEHD in encodings
        ) {
            formats += "TrueHD Atmos"
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
            AudioFormat.ENCODING_DTS_UHD_P2 in encodings
        ) {
            formats += "DTS:X"
        }
        if (AudioFormat.ENCODING_DTS_HD in encodings) formats += "DTS-HD MA"
        if (AudioFormat.ENCODING_DTS in encodings) formats += "DTS"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
            AudioFormat.ENCODING_E_AC3_JOC in encodings
        ) {
            formats += "E-AC-3 Atmos"
        }
        if (AudioFormat.ENCODING_E_AC3 in encodings) formats += "E-AC-3"
        if (AudioFormat.ENCODING_AC3 in encodings) formats += "AC-3"
        return formats
    }
}
