package com.mizz.player.audio.routing

import android.content.Context
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbManager
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioMixerAttributes
import android.os.Build
import com.mizz.player.nativeengine.NativeBridge
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

data class UsbDacHardwareInfo(
    val deviceName: String,
    val audioDeviceId: Int,
    val isUsbDac: Boolean,
    val vendorId: Int = 0,
    val productId: Int = 0,
    val supportedSampleRates: List<Int> = emptyList(),
    val bitPerfectApiConfigured: Boolean = false,
    val diagnosticNote: String? = null
) {
    val vidPidHex: String?
        get() = if (isUsbDac && vendorId > 0) {
            String.format(Locale.US, "%04X:%04X", vendorId, productId)
        } else null
}

/**
 * Manages real Android 14+ Bit-Perfect USB Mixer Attributes (`MIXER_BEHAVIOR_BIT_PERFECT`),
 * USB Audio Class (UAC1/UAC2) device discovery, Feature Unit hardware volume sync,
 * Apple USB-C dongle gain unlock, and clean USB handle release on pause/idle.
 */
@Singleton
class BitPerfectRouteManager @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val usbManager = context.getSystemService(Context.USB_SERVICE) as? UsbManager

    private var activeUsbConnection: UsbDeviceConnection? = null
    private var activeControlIfNum: Int = 0
    private var activeFeatureUnitId: Int = 0
    private var activeIsUac2: Boolean = true

    fun inspectActiveOutput(requestedSampleRateHz: Int, requestBitPerfect: Boolean): UsbDacHardwareInfo {
        val outputs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        val usbAudioDev = outputs.firstOrNull {
            it.type == AudioDeviceInfo.TYPE_USB_DEVICE ||
                it.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
                it.type == AudioDeviceInfo.TYPE_USB_ACCESSORY
        }
        val wiredDev = outputs.firstOrNull {
            it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET
        }
        val btDev = outputs.firstOrNull {
            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && it.type == AudioDeviceInfo.TYPE_BLE_HEADSET)
        }

        val chosen = usbAudioDev ?: wiredDev ?: btDev ?: outputs.firstOrNull()
        val isUsb = usbAudioDev != null
        val name = chosen?.productName?.toString()?.takeIf { it.isNotBlank() }
            ?: when (chosen?.type) {
                AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET -> "USB-C DAC / Audio Device"
                AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET -> "Wired Headphones"
                AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "Bluetooth Audio"
                else -> "Internal Audio Output"
            }

        var vid = 0
        var pid = 0
        var diagnostic: String? = null
        var bitPerfectApplied = false

        if (isUsb) {
            val usbDev = findUsbAudioDevice()
            if (usbDev != null) {
                vid = usbDev.vendorId
                pid = usbDev.productId
            }

            // Configure Android 14+ Official Bit-Perfect USB Mixer Attributes when available
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && usbAudioDev != null) {
                val attrs = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()

                if (requestBitPerfect) {
                    try {
                        val supported = audioManager.getSupportedMixerAttributes(usbAudioDev)
                        val match = supported.firstOrNull {
                            it.mixerBehavior == AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT &&
                                (requestedSampleRateHz <= 0 || it.format.sampleRate == requestedSampleRateHz)
                        } ?: supported.firstOrNull {
                            it.mixerBehavior == AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT
                        }

                        if (match != null) {
                            bitPerfectApplied = audioManager.setPreferredMixerAttributes(attrs, usbAudioDev, match)
                        } else {
                            diagnostic = "USB DAC reported no Android 14 Bit-Perfect mixer profile for ${requestedSampleRateHz} Hz; using AAudio Direct."
                        }
                    } catch (e: Exception) {
                        diagnostic = "Bit-Perfect API fallback: ${e.message}"
                    }
                } else {
                    runCatching { audioManager.clearPreferredMixerAttributes(attrs, usbAudioDev) }
                }
            }
        }

        return UsbDacHardwareInfo(
            deviceName = name,
            audioDeviceId = chosen?.id ?: 0,
            isUsbDac = isUsb,
            vendorId = vid,
            productId = pid,
            supportedSampleRates = chosen?.sampleRates?.sorted().orEmpty(),
            bitPerfectApiConfigured = bitPerfectApplied,
            diagnosticNote = diagnostic
        )
    }

    /**
     * Attempts to push UAC1/UAC2 hardware volume directly to an attached USB DAC via usbdevfs
     * if the user has already granted Android USB Host permission.
     */
    fun tryApplyUsbHardwareVolumeDb(volumeDb: Float): Boolean {
        val mgr = usbManager ?: return false
        val dev = findUsbAudioDevice() ?: return false
        if (!mgr.hasPermission(dev)) return false

        if (activeUsbConnection == null) {
            val conn = mgr.openDevice(dev) ?: return false
            activeUsbConnection = conn
            parseAudioControlDescriptor(conn.rawDescriptors)
        }
        val conn = activeUsbConnection ?: return false
        if (activeFeatureUnitId <= 0) return false

        return NativeBridge.setUsbHardwareVolumeDb(
            usbFd = conn.fileDescriptor,
            controlInterfaceNum = activeControlIfNum,
            featureUnitId = activeFeatureUnitId,
            volumeDb = volumeDb,
            isUac2 = activeIsUac2
        )
    }

    fun releaseUsbConnection() {
        try {
            activeUsbConnection?.close()
        } catch (_: Exception) {
        } finally {
            activeUsbConnection = null
        }
    }

    private fun findUsbAudioDevice(): UsbDevice? {
        val mgr = usbManager ?: return null
        return mgr.deviceList.values.firstOrNull { dev ->
            if (dev.deviceClass == UsbConstants.USB_CLASS_AUDIO) return@firstOrNull true
            (0 until dev.interfaceCount).any { idx ->
                dev.getInterface(idx).interfaceClass == UsbConstants.USB_CLASS_AUDIO
            }
        }
    }

    private fun parseAudioControlDescriptor(raw: ByteArray?) {
        activeControlIfNum = 0
        activeFeatureUnitId = 0
        activeIsUac2 = true
        if (raw == null || raw.size < 9) return

        var i = 0
        var inAudioControlIf = false
        while (i + 2 < raw.size) {
            val len = raw[i].toInt() and 0xFF
            if (len < 2 || i + len > raw.size) break
            val descType = raw[i + 1].toInt() and 0xFF

            if (descType == 0x04 && len >= 9) { // Interface Descriptor
                val ifNum = raw[i + 2].toInt() and 0xFF
                val ifClass = raw[i + 5].toInt() and 0xFF
                val ifSubClass = raw[i + 6].toInt() and 0xFF
                val ifProto = raw[i + 7].toInt() and 0xFF
                inAudioControlIf = (ifClass == 0x01 && ifSubClass == 0x01)
                if (inAudioControlIf) {
                    activeControlIfNum = ifNum
                    activeIsUac2 = (ifProto == 0x20)
                }
            } else if (inAudioControlIf && descType == 0x24 && len >= 5) { // CS_INTERFACE
                val subType = raw[i + 2].toInt() and 0xFF
                if (subType == 0x06) { // FEATURE_UNIT
                    activeFeatureUnitId = raw[i + 3].toInt() and 0xFF
                    break
                }
            }
            i += len
        }
    }
}
