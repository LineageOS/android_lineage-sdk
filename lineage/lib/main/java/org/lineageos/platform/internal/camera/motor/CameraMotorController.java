/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.platform.internal.camera.motor;

import android.content.Context;
import android.net.Uri;
import android.os.Binder;
import android.os.Handler;
import android.os.RemoteException;
import android.os.ServiceSpecificException;
import android.util.Log;

import lineageos.camera.motor.ICameraMotorCallback;
import lineageos.camera.motor.MotorError;

import org.lineageos.platform.internal.common.CallbacksManager;
import org.lineageos.platform.internal.common.VendorInterfaceManager;

import java.io.PrintWriter;

public class CameraMotorController extends LineageCameraMotorFeature {
    private static final String TAG = "CameraMotorController";

    // Camera motor service
    private final VendorInterfaceManager<vendor.lineage.camera.motor.ICameraMotor> mService;

    // Pending calibration state
    private final Object mCalibrationLock = new Object();
    private boolean mCalibrationNeeded = false;

    // Vendor camera motor callback
    private final vendor.lineage.camera.motor.ICameraMotorCallback mCameraMotorCallback =
            new vendor.lineage.camera.motor.ICameraMotorCallback.Stub() {
        @Override
        public void onError(byte error) {
            mHandler.post(() -> handleError(error));
        }

        @Override
        public void onCalibrationNeeded() {
            mHandler.post(CameraMotorController.this::handleCalibrationNeeded);
        }

        @Override
        public int getInterfaceVersion() {
            return VERSION;
        }

        @Override
        public String getInterfaceHash() {
            return HASH;
        }
    };

    // Callbacks
    private final CallbacksManager<ICameraMotorCallback> mCallbacks =
            new CallbacksManager<>(CallbacksManager.FROZEN_CALLEE_POLICY_ENQUEUE_ALL);

    public CameraMotorController(Context context, Handler handler) {
        super(context, handler);

        mService = new VendorInterfaceManager<>(
                vendor.lineage.camera.motor.ICameraMotor.DESCRIPTOR + "/default",
                vendor.lineage.camera.motor.ICameraMotor.Stub.class,
                service -> {
                    Binder.allowBlocking(service.asBinder());
                    try {
                        service.setCallback(mCameraMotorCallback);
                    } catch (RemoteException e) {
                        Log.e(TAG, "Failed to set the camera motor callback", e);
                    }
                },
                this::onServiceDied);
    }

    @Override
    public boolean isSupported() {
        return mService.isDeclared();
    }

    @Override
    public void onStart() {
        mService.start();
    }

    @Override
    protected void onSettingsChanged(Uri uri) {
        // Do nothing
    }

    @Override
    public void dump(PrintWriter pw) {
        boolean calibrationNeeded;
        synchronized (mCalibrationLock) {
            calibrationNeeded = mCalibrationNeeded;
        }

        pw.println();
        pw.println("CameraMotorController configuration:");
        pw.println("isSupported: " + isSupported());
        pw.println("isAvailable: " + mService.isAvailable());
        pw.println("calibrationNeeded: " + calibrationNeeded);
    }

    public void retry() {
        vendor.lineage.camera.motor.ICameraMotor service = mService.getInterface();
        if (service == null) {
            Log.w(TAG, "retry: Camera motor is not available");
            return;
        }

        try {
            service.retry();
        } catch (RemoteException e) {
            Log.e(TAG, "Failed to retry camera motor", e);
        }
    }

    public void calibrate() {
        vendor.lineage.camera.motor.ICameraMotor service = mService.getInterface();
        if (service == null) {
            throw new IllegalStateException("Camera motor is not available");
        }

        try {
            service.calibrate();
        } catch (ServiceSpecificException e) {
            throw new ServiceSpecificException(motorErrorToFwk(e.errorCode), e.getMessage());
        } catch (RemoteException e) {
            throw new IllegalStateException("Camera motor is not available", e);
        }

        synchronized (mCalibrationLock) {
            mCalibrationNeeded = false;
        }
    }

    public void registerCallback(ICameraMotorCallback callback) {
        if (callback == null) {
            mCallbacks.registerCallback(null);
            return;
        }

        boolean calibrationNeeded;
        synchronized (mCalibrationLock) {
            mCallbacks.registerCallback(callback);
            calibrationNeeded = mCalibrationNeeded;
        }

        if (calibrationNeeded) {
            try {
                callback.onCalibrationNeeded();
            } catch (RemoteException e) {
                Log.w(TAG, "Failed to notify " + callback, e);
            }
        }
    }

    public void unregisterCallback(ICameraMotorCallback callback) {
        mCallbacks.unregisterCallback(callback);
    }

    private void onServiceDied() {
        synchronized (mCalibrationLock) {
            mCalibrationNeeded = false;
        }
    }

    // Called on the handler thread
    private void handleError(byte error) {
        byte fwkError = motorErrorToFwk(error);
        mCallbacks.forEachCallback(callback -> callback.onError(fwkError));
    }

    // Called on the handler thread
    private void handleCalibrationNeeded() {
        synchronized (mCalibrationLock) {
            mCalibrationNeeded = true;
            mCallbacks.forEachCallback(ICameraMotorCallback::onCalibrationNeeded);
        }
    }

    private static byte motorErrorToFwk(int error) {
        switch (error) {
            case vendor.lineage.camera.motor.MotorError.UNKNOWN:
                return MotorError.UNKNOWN;
            case vendor.lineage.camera.motor.MotorError.POPUP_FAILED:
                return MotorError.POPUP_FAILED;
            case vendor.lineage.camera.motor.MotorError.RETRACT_FAILED:
                return MotorError.RETRACT_FAILED;
            case vendor.lineage.camera.motor.MotorError.TOO_FREQUENT:
                return MotorError.TOO_FREQUENT;
            case vendor.lineage.camera.motor.MotorError.FALL_RETRACTED:
                return MotorError.FALL_RETRACTED;
            case vendor.lineage.camera.motor.MotorError.FORCED_RETRACTED:
                return MotorError.FORCED_RETRACTED;
            case vendor.lineage.camera.motor.MotorError.CALIBRATION_FAILED:
                return MotorError.CALIBRATION_FAILED;
            default:
                Log.w(TAG, "Unknown MotorError: " + error);
                return MotorError.UNKNOWN;
        }
    }
}
