<#
.SYNOPSIS
    Automated fetcher / staging script for optional prebuilt native audio libraries
    (FFmpeg, libsoxr, libusb) targeting Android arm64-v8a and armeabi-v7a.

.DESCRIPTION
    Mizz compiles and runs bit-perfect audio immediately without these prebuilt binaries
    (using NDK AAudio, Android 14+ AudioMixerAttributes, usbdevfs UAC1/UAC2, NDK AMediaCodec,
    and built-in C++20 FLAC/WAV/MP3/DSD decoders + polyphase sinc resampler).

    When prebuilt static/shared libraries are placed in:
      native-engine/src/main/cpp/prebuilt/<abi>/
        ├── include/  (libavformat, libavcodec, libavutil, soxr.h, libusb-1.0/libusb.h)
        └── lib/      (libavformat.a/.so, libavcodec.a/.so, libavutil.a/.so, libsoxr.a/.so, libusb1.0.a/.so)
    CMakeLists.txt automatically detects and links them with zero manual edits.
#>

param(
    [string]$PrebuiltRoot = "$PSScriptRoot\..\native-engine\src\main\cpp\prebuilt",
    [string]$NdkPath = "$env:LOCALAPPDATA\Android\Sdk\ndk\27.2.12479018"
)

$ErrorActionPreference = "Stop"
$abis = @("arm64-v8a", "armeabi-v7a")

foreach ($abi in $abis) {
    $incDir = Join-Path $PrebuiltRoot "$abi\include"
    $libDir = Join-Path $PrebuiltRoot "$abi\lib"
    New-Item -ItemType Directory -Force -Path $incDir, $libDir | Out-Null
}

Write-Host "Prepared native prebuilt directory layout at: $PrebuiltRoot"
Write-Host "NDK Toolchain Path: $NdkPath"
Write-Host ""
Write-Host "Status Check:"
foreach ($abi in $abis) {
    $libDir = Join-Path $PrebuiltRoot "$abi\lib"
    $hasFfmpeg = (Test-Path "$libDir\libavformat.so") -or (Test-Path "$libDir\libavformat.a")
    $hasSoxr   = (Test-Path "$libDir\libsoxr.so") -or (Test-Path "$libDir\libsoxr.a")
    $hasLibusb = (Test-Path "$libDir\libusb1.0.so") -or (Test-Path "$libDir\libusb-1.0.a")
    Write-Host "  [$abi] FFmpeg: $hasFfmpeg | libsoxr: $hasSoxr | libusb: $hasLibusb"
}
Write-Host ""
Write-Host "To enable optional FFmpeg/libsoxr/libusb linking, drop Android NDK-built .so/.a & headers"
Write-Host "into the directories above and re-run: .\gradlew.bat assembleDebug"
