#include "UsbUac2Control.h"

#include <algorithm>
#include <cmath>
#include <linux/usbdevice_fs.h>
#include <sys/ioctl.h>

namespace mizz::audio {

namespace {
constexpr uint8_t kReqTypeHostToDevClassIf = 0x21;
constexpr uint8_t kReqTypeDevToHostClassIf = 0xA1;
constexpr uint8_t kUac1SetCur = 0x01;
constexpr uint8_t kUac1GetCur = 0x81;
constexpr uint8_t kUac2Cur = 0x01;
constexpr uint16_t kFuVolumeControlCs = 0x02; // Feature Unit Volume Control Selector
} // namespace

bool UsbUac2Control::setHardwareVolumeDb(
    int usbFd,
    int controlInterfaceNum,
    int featureUnitId,
    float volumeDb,
    bool isUac2
) noexcept {
    if (usbFd < 0 || featureUnitId <= 0) return false;

    const float clamped = std::clamp(volumeDb, -96.0f, 0.0f);
    const int16_t fixedPoint = static_cast<int16_t>(std::lround(clamped * 256.0f));
    uint8_t payload[2] = {
        static_cast<uint8_t>(fixedPoint & 0xFF),
        static_cast<uint8_t>((fixedPoint >> 8) & 0xFF)
    };

    // Write both master channel (0) and stereo channels (1, 2) for broad DAC compatibility
    bool anyOk = false;
    for (uint8_t ch : {uint8_t{0}, uint8_t{1}, uint8_t{2}}) {
        usbdevfs_ctrltransfer ctrl{};
        ctrl.bRequestType = kReqTypeHostToDevClassIf;
        ctrl.bRequest = isUac2 ? kUac2Cur : kUac1SetCur;
        ctrl.wValue = static_cast<uint16_t>((kFuVolumeControlCs << 8) | ch);
        ctrl.wIndex = static_cast<uint16_t>(((featureUnitId & 0xFF) << 8) | (controlInterfaceNum & 0xFF));
        ctrl.wLength = 2;
        ctrl.timeout = 250;
        ctrl.data = payload;

        if (::ioctl(usbFd, USBDEVFS_CONTROL, &ctrl) >= 0) {
            anyOk = true;
        }
    }
    return anyOk;
}

bool UsbUac2Control::getHardwareVolumeDb(
    int usbFd,
    int controlInterfaceNum,
    int featureUnitId,
    bool isUac2,
    float& outDb
) noexcept {
    if (usbFd < 0 || featureUnitId <= 0) return false;

    uint8_t payload[2] = {0, 0};
    for (uint8_t ch : {uint8_t{0}, uint8_t{1}}) {
        usbdevfs_ctrltransfer ctrl{};
        ctrl.bRequestType = kReqTypeDevToHostClassIf;
        ctrl.bRequest = isUac2 ? kUac2Cur : kUac1GetCur;
        ctrl.wValue = static_cast<uint16_t>((kFuVolumeControlCs << 8) | ch);
        ctrl.wIndex = static_cast<uint16_t>(((featureUnitId & 0xFF) << 8) | (controlInterfaceNum & 0xFF));
        ctrl.wLength = 2;
        ctrl.timeout = 250;
        ctrl.data = payload;

        if (::ioctl(usbFd, USBDEVFS_CONTROL, &ctrl) >= 2) {
            const int16_t raw = static_cast<int16_t>(
                static_cast<uint16_t>(payload[0]) | (static_cast<uint16_t>(payload[1]) << 8)
            );
            outDb = static_cast<float>(raw) / 256.0f;
            return true;
        }
    }
    return false;
}

} // namespace mizz::audio
