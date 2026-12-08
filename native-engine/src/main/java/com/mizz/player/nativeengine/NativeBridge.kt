package com.mizz.player.nativeengine

/**
 * Low-level JNI bridge to the C++20 native audio engine (`libmizz_audio_engine.so`).
 * All real-time audio rendering runs strictly inside C++ with zero JNI / heap / mutex calls.
 */
object NativeBridge {

    @Volatile
    private var loaded: Boolean = false

    val isNativeLibraryLoaded: Boolean
        get() = loaded

    init {
        loaded = try {
            System.loadLibrary("mizz_audio_engine")
            true
        } catch (_: UnsatisfiedLinkError) {
            false
        }
    }

    fun getEngineCapabilitiesJson(): String =
        if (loaded) nativeGetEngineCapabilities()
        else """{"version":"unloaded","doublePrecisionDsp":false,"aaudioCompiled":false}"""

    fun loadTrack(
        path: String,
        fd: Int,
        offset: Long,
        length: Long,
        requestBitPerfect: Boolean,
        targetDeviceId: Int,
        clickPopRampMs: Int,
        autoPlay: Boolean
    ): Boolean = if (loaded) {
        nativeLoadTrack(path, fd, offset, length, requestBitPerfect, targetDeviceId, clickPopRampMs, autoPlay)
    } else false

    fun preloadNext(path: String, fd: Int, offset: Long, length: Long): Boolean =
        if (loaded) nativePreloadNext(path, fd, offset, length) else false

    fun play(): Boolean = if (loaded) nativePlay() else false
    fun pause() { if (loaded) nativePause() }
    fun stop() { if (loaded) nativeStop() }
    fun reopenOutput(targetDeviceId: Int, requestBitPerfect: Boolean): Boolean =
        if (loaded) nativeReopenOutput(targetDeviceId, requestBitPerfect) else false
    fun seekMs(positionMs: Long) { if (loaded) nativeSeekMs(positionMs) }
    fun setAbLoop(pointAMs: Long, pointBMs: Long) { if (loaded) nativeSetAbLoop(pointAMs, pointBMs) }
    fun setPlaybackSpeed(speed: Double) { if (loaded) nativeSetPlaybackSpeed(speed) }

    fun updateDsp(
        bitPerfectBypass: Boolean,
        eqEnabled: Boolean,
        types: IntArray,
        freqs: DoubleArray,
        gains: DoubleArray,
        qs: DoubleArray,
        enabled: BooleanArray,
        preampDb: Double,
        limiterEnabled: Boolean,
        crossfeedEnabled: Boolean,
        crossfeedCutoffHz: Double,
        crossfeedFeedDb: Double,
        replayGainDb: Double,
        balanceDb: Double,
        volumeLinear: Double,
        bypassSoftwareVolume: Boolean,
        ditherMode: Int,
        reverbMix: Double,
        reverbRoomId: Int,
        orbit8dDepth: Double,
        clickPopRampMs: Int
    ) {
        if (!loaded) return
        nativeUpdateDsp(
            bitPerfectBypass, eqEnabled, types, freqs, gains, qs, enabled,
            preampDb, limiterEnabled, crossfeedEnabled, crossfeedCutoffHz, crossfeedFeedDb,
            replayGainDb, balanceDb, volumeLinear, bypassSoftwareVolume, ditherMode,
            reverbMix, reverbRoomId, orbit8dDepth, clickPopRampMs
        )
    }

    fun getTelemetryJson(): String = if (loaded) nativeGetTelemetryJson() else "{}"

    fun setUsbHardwareVolumeDb(
        usbFd: Int,
        controlInterfaceNum: Int,
        featureUnitId: Int,
        volumeDb: Float,
        isUac2: Boolean
    ): Boolean = if (loaded) {
        nativeSetUsbHardwareVolumeDb(usbFd, controlInterfaceNum, featureUnitId, volumeDb, isUac2)
    } else false

    fun mp3Create(sampleRate: Int, channels: Int, bitrateKbps: Int): Long =
        if (loaded) nativeMp3Create(sampleRate, channels, bitrateKbps) else 0L

    fun mp3EncodeInterleaved(handle: Long, pcm: ShortArray, sampleCount: Int, outBuf: ByteArray): Int =
        if (loaded && handle != 0L) nativeMp3EncodeInterleaved(handle, pcm, sampleCount, outBuf) else -1

    fun mp3Flush(handle: Long, outBuf: ByteArray): Int =
        if (loaded && handle != 0L) nativeMp3Flush(handle, outBuf) else 0

    fun mp3Close(handle: Long) {
        if (loaded && handle != 0L) nativeMp3Close(handle)
    }

    private external fun nativeGetEngineCapabilities(): String
    private external fun nativeLoadTrack(
        path: String, fd: Int, offset: Long, length: Long,
        requestBitPerfect: Boolean, targetDeviceId: Int, clickPopRampMs: Int, autoPlay: Boolean
    ): Boolean
    private external fun nativePreloadNext(path: String, fd: Int, offset: Long, length: Long): Boolean
    private external fun nativePlay(): Boolean
    private external fun nativePause()
    private external fun nativeStop()
    private external fun nativeReopenOutput(targetDeviceId: Int, requestBitPerfect: Boolean): Boolean
    private external fun nativeSeekMs(positionMs: Long)
    private external fun nativeSetAbLoop(pointAMs: Long, pointBMs: Long)
    private external fun nativeSetPlaybackSpeed(speed: Double)
    private external fun nativeUpdateDsp(
        bitPerfectBypass: Boolean, eqEnabled: Boolean,
        types: IntArray, freqs: DoubleArray, gains: DoubleArray, qs: DoubleArray, enabled: BooleanArray,
        preampDb: Double, limiterEnabled: Boolean,
        crossfeedEnabled: Boolean, crossfeedCutoffHz: Double, crossfeedFeedDb: Double,
        replayGainDb: Double, balanceDb: Double, volumeLinear: Double, bypassSoftwareVolume: Boolean,
        ditherMode: Int, reverbMix: Double, reverbRoomId: Int, orbit8dDepth: Double, clickPopRampMs: Int
    )
    private external fun nativeGetTelemetryJson(): String
    private external fun nativeSetUsbHardwareVolumeDb(
        usbFd: Int, controlInterfaceNum: Int, featureUnitId: Int, volumeDb: Float, isUac2: Boolean
    ): Boolean
    private external fun nativeMp3Create(sampleRate: Int, channels: Int, bitrateKbps: Int): Long
    private external fun nativeMp3EncodeInterleaved(handle: Long, pcm: ShortArray, sampleCount: Int, outBuf: ByteArray): Int
    private external fun nativeMp3Flush(handle: Long, outBuf: ByteArray): Int
    private external fun nativeMp3Close(handle: Long)
}
