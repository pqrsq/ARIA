package com.example.aria.actions

import android.content.Context
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Public CameraManager torch adapter. It does not open a camera and does not
 * declare/request CAMERA permission; flashlight state is read back through the
 * public TorchCallback API with a bounded wait.
 */
class AndroidTorchController(
    context: Context,
    private val callbackTimeoutMillis: Long = TORCH_CALLBACK_TIMEOUT_MILLIS
) : TorchController {

    private val applicationContext = context.applicationContext

    private val cameraManager: CameraManager
        get() = applicationContext.getSystemService(Context.CAMERA_SERVICE) as CameraManager

    override suspend fun setTorchMode(enabled: Boolean): TorchOutcome {
        val manager = try {
            cameraManager
        } catch (error: RuntimeException) {
            return TorchOutcome.Failed
        }

        val flashCameraId = try {
            manager.cameraIdList.firstOrNull { id ->
                manager.getCameraCharacteristics(id)
                    .get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }
        } catch (error: CameraAccessException) {
            return TorchOutcome.Failed
        } catch (error: RuntimeException) {
            return TorchOutcome.Failed
        } ?: return TorchOutcome.NoFlashUnit

        val observation = CompletableDeferred<TorchOutcome>()
        val callback = object : CameraManager.TorchCallback() {
            override fun onTorchModeChanged(cameraId: String, torchEnabled: Boolean) {
                // Ignore callbacks for other cameras and stale/current states that
                // do not confirm the requested value. A timeout remains an honest
                // "request sent" result rather than a guessed state.
                if (cameraId == flashCameraId && torchEnabled == enabled) {
                    observation.complete(TorchOutcome.Verified(torchEnabled))
                }
            }

            override fun onTorchModeUnavailable(cameraId: String) {
                if (cameraId == flashCameraId) {
                    observation.complete(TorchOutcome.Unavailable)
                }
            }
        }

        var registered = false
        return try {
            manager.registerTorchCallback(callback, Handler(Looper.getMainLooper()))
            registered = true
            manager.setTorchMode(flashCameraId, enabled)
            withTimeoutOrNull(callbackTimeoutMillis) { observation.await() }
                ?: TorchOutcome.RequestAcceptedUnverified
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: CameraAccessException) {
            TorchOutcome.Unavailable
        } catch (error: SecurityException) {
            TorchOutcome.Denied
        } catch (error: RuntimeException) {
            TorchOutcome.Failed
        } finally {
            if (registered) {
                try {
                    manager.unregisterTorchCallback(callback)
                } catch (ignored: RuntimeException) {
                    // Callback cleanup must not replace the already honest result.
                }
            }
        }
    }

    private companion object {
        /** A short bound keeps callback read-back from holding a command indefinitely. */
        const val TORCH_CALLBACK_TIMEOUT_MILLIS: Long = 1_000L
    }
}
