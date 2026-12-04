package com.example.aria.actions

/** Outcomes of requesting the public device torch API, with optional callback read-back. */
sealed interface TorchOutcome {
    /** A CameraManager.TorchCallback reported the actual torch state. */
    data class Verified(val enabled: Boolean) : TorchOutcome

    /** setTorchMode returned, but no callback arrived before the bounded wait ended. */
    data object RequestAcceptedUnverified : TorchOutcome

    /** No camera reports an available flash unit. */
    data object NoFlashUnit : TorchOutcome

    /** The torch is temporarily unavailable (for example, another camera client owns it). */
    data object Unavailable : TorchOutcome

    /** Android denied the public request. */
    data object Denied : TorchOutcome

    /** The controller could not safely determine or change the torch state. */
    data object Failed : TorchOutcome
}

/** Android-free seam for the public CameraManager.setTorchMode operation. */
fun interface TorchController {
    suspend fun setTorchMode(enabled: Boolean): TorchOutcome
}
