#pragma once

#include <cstdint>

namespace mizz::audio {

/**
 * Native Linux usbdevfs UAC1/UAC2 USB Audio Feature Unit hardware volume controller.
 * Operates directly on the file descriptor handed off by Android UsbManager via JNI.
 */
class UsbUac2Control {
public:
    /**
     * Writes UAC1/UAC2 Feature Unit hardware volume (in dB, scaled to 1/256 dB fixed point).
     * Supports Apple USB-C Dongle hardware gain unlock and standard UAC2 DACs.
     */
    static bool setHardwareVolumeDb(
        int usbFd,
        int controlInterfaceNum,
        int featureUnitId,
        float volumeDb,
        bool isUac2
    ) noexcept;

    /**
     * Reads current UAC1/UAC2 Feature Unit hardware volume in dB.
     */
    static bool getHardwareVolumeDb(
        int usbFd,
        int controlInterfaceNum,
        int featureUnitId,
        bool isUac2,
        float& outDb
    ) noexcept;
};

} // namespace mizz::audio
