/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package lineageos.camera.motor;

import android.content.Context;
import android.os.IBinder;
import android.os.RemoteException;
import android.os.ServiceManager;
import android.util.Log;

import lineageos.app.LineageContextConstants;

public class CameraMotorInterface {
    private static final String TAG = "CameraMotorInterface";

    private static ICameraMotorInterface sService;
    private static CameraMotorInterface sInstance;

    private final Context mContext;

    private CameraMotorInterface(Context context) {
        Context appContext = context.getApplicationContext();
        mContext = appContext == null ? context : appContext;
        sService = getService();

        // The service is only published when a camera motor feature is supported
        if (context.getPackageManager().hasSystemFeature(
                LineageContextConstants.Features.CAMERA_MOTOR) && sService == null) {
            Log.w(TAG, "CameraMotorInterfaceService is not available");
        }
    }

    /**
     * Get or create an instance of the {@link lineageos.camera.motor.CameraMotorInterface}
     *
     * @param context Used to get the service
     * @return {@link CameraMotorInterface}
     */
    public static synchronized CameraMotorInterface getInstance(Context context) {
        if (sInstance == null) {
            sInstance = new CameraMotorInterface(context);
        }

        return sInstance;
    }

    /** @hide **/
    public static ICameraMotorInterface getService() {
        if (sService != null) {
            return sService;
        }
        IBinder b = ServiceManager.getService(
                LineageContextConstants.LINEAGE_CAMERA_MOTOR_INTERFACE);
        sService = ICameraMotorInterface.Stub.asInterface(b);

        if (sService == null) {
            Log.e(TAG, "null camera motor service, SAD!");
            return null;
        }

        return sService;
    }

    /**
     * @return true if service is valid
     */
    public boolean checkService() {
        if (sService == null) {
            Log.w(TAG, "not connected to CameraMotorInterfaceService");
            return false;
        }

        return true;
    }

    /**
     * Request the HAL to retry applying the current desired motor state.
     *
     * This may be called after user confirmation to re-extend the camera following a fall
     * retraction (while the camera is still open) or to retry after a recoverable movement error
     * (such as an obstruction).
     */
    public void retry() {
        if (!checkService()) {
            return;
        }

        try {
            sService.retry();
        } catch (RemoteException e) {
            Log.e(TAG, e.getLocalizedMessage(), e);
        }
    }

    /**
     * Perform a calibration cycle for the camera motor.
     *
     * This call blocks until calibration completes or fails.
     *
     * @throws IllegalStateException If the motor cannot be calibrated in its current state or the
     *                               service is not available
     * @throws UnsupportedOperationException If the motor hardware does not support calibration
     * @throws android.os.ServiceSpecificException If the calibration failed due to a hardware
     *                                             error, with a {@link MotorError} value as the
     *                                             error code
     */
    public void calibrate() {
        if (!checkService()) {
            throw new IllegalStateException("CameraMotorInterfaceService is not available");
        }

        try {
            sService.calibrate();
        } catch (RemoteException e) {
            Log.e(TAG, e.getLocalizedMessage(), e);
            throw new IllegalStateException("Failed to calibrate camera motor", e);
        }
    }

    /**
     * Register a callback to be notified of camera motor events.
     *
     * @param callback The callback
     */
    public void registerCallback(ICameraMotorCallback callback) {
        if (!checkService()) {
            return;
        }

        try {
            sService.registerCallback(callback);
        } catch (RemoteException e) {
            Log.e(TAG, e.getLocalizedMessage(), e);
        }
    }

    /**
     * Unregister a previously registered callback.
     *
     * @param callback The callback
     */
    public void unregisterCallback(ICameraMotorCallback callback) {
        if (!checkService()) {
            return;
        }

        try {
            sService.unregisterCallback(callback);
        } catch (RemoteException e) {
            Log.e(TAG, e.getLocalizedMessage(), e);
        }
    }
}
