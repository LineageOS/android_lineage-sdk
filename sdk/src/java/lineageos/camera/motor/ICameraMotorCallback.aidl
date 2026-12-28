/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package lineageos.camera.motor;

import lineageos.camera.motor.MotorError;

/**
 * Callback for popup camera motor events.
 */
oneway interface ICameraMotorCallback {
    /**
     * Called when a motor error occurs.
     *
     * @param error The error that occurred
     */
    void onError(MotorError error);

    /**
     * Called when the motor requires calibration.
     *
     * The client should notify the user and allow them to trigger calibration via
     * ICameraMotorInterface.calibrate().
     */
    void onCalibrationNeeded();
}
