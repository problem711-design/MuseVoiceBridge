package com.muse.voicebridge.speech

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build

object AudioRoute {

    private const val DIRECT_EAR_GUARD_MS = 200L
    private const val DEFAULT_GUARD_MS = 1500L

    fun echoGuardMs(context: Context): Long {
        return try {
            val audioManager = context.applicationContext
                .getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                ?: return DEFAULT_GUARD_MS
            @Suppress("DEPRECATION")
            val bluetoothDirect = audioManager.isBluetoothA2dpOn || audioManager.isBluetoothScoOn
            if (bluetoothDirect) return DIRECT_EAR_GUARD_MS
            val devices = try {
                audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            } catch (e: Exception) {
                return DEFAULT_GUARD_MS
            }
            val directEar = devices.any { device ->
                when (device.type) {
                    AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
                    AudioDeviceInfo.TYPE_WIRED_HEADSET,
                    AudioDeviceInfo.TYPE_USB_HEADSET,
                    AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
                    AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> true
                    else -> when {
                        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                            device.type == AudioDeviceInfo.TYPE_BLE_HEADSET -> true
                        Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
                            device.type == AudioDeviceInfo.TYPE_HEARING_AID -> true
                        else -> false
                    }
                }
            }
            if (directEar) DIRECT_EAR_GUARD_MS else DEFAULT_GUARD_MS
        } catch (e: Exception) {
            DEFAULT_GUARD_MS
        }
    }
}
