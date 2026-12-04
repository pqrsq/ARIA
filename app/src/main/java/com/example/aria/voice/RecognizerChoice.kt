package com.example.aria.voice

/**
 * The creation-time recognizer path. This policy is kept Android-free so API
 * gating can be verified by ordinary JVM tests.
 */
internal enum class RecognizerChoice(val diagnosticPath: String) {
    ON_DEVICE("on-device"),
    SYSTEM("system")
}

/**
 * Prefer the explicit on-device recognizer only where the API and platform
 * availability check both allow it; all other cases use the system recognizer.
 */
internal fun chooseRecognizer(sdkInt: Int, onDeviceAvailable: Boolean): RecognizerChoice =
    if (sdkInt >= ON_DEVICE_RECOGNITION_MIN_SDK && onDeviceAvailable) {
        RecognizerChoice.ON_DEVICE
    } else {
        RecognizerChoice.SYSTEM
    }

private const val ON_DEVICE_RECOGNITION_MIN_SDK = 31
