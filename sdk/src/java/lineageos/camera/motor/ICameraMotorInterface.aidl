/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package lineageos.camera.motor;

import lineageos.camera.motor.ICameraMotorCallback;

/**
 * An interface for managing popup camera motor hardware.
 */
interface ICameraMotorInterface {
    /**
     * Request the HAL to retry applying the current desired motor state.
     *
     * This may be called after user confirmation to re-extend the camera following a fall
     * retraction (while the camera is still open) or to retry after a recoverable movement error
     * (such as an obstruction).
     */
    oneway void retry();

    /**
     * Perform a calibration cycle for the camera motor.
     *
     * This call blocks until calibration completes or fails.
     *
     * @throws EX_ILLEGAL_STATE If the motor cannot be calibrated in its current state or is not
     *                          available
     * @throws EX_UNSUPPORTED_OPERATION If the motor hardware does not support calibration
     * @throws EX_SERVICE_SPECIFIC If the calibration failed due to a hardware error, with a
     *                             MotorError value as the service-specific error code
     */
    void calibrate();

    // Framework-only methods

    /**
     * Register a callback that will receive camera motor events.
     *
     * If calibration is already needed when the callback is registered,
     * ICameraMotorCallback.onCalibrationNeeded will be called immediately.
     *
     * @param callback The callback to register
     */
    oneway void registerCallback(ICameraMotorCallback callback);

    /**
     * Unregister a callback.
     *
     * @param callback The callback to unregister
     */
    oneway void unregisterCallback(ICameraMotorCallback callback);
}
