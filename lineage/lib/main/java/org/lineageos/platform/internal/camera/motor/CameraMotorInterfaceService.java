/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.platform.internal.camera.motor;

import android.Manifest;
import android.content.Context;
import android.os.Handler;
import android.os.IBinder;
import android.os.Process;
import android.util.Log;

import com.android.server.ServiceThread;

import lineageos.app.LineageContextConstants;
import lineageos.camera.motor.ICameraMotorCallback;
import lineageos.camera.motor.ICameraMotorInterface;

import org.lineageos.platform.internal.LineageSystemService;

import java.io.FileDescriptor;
import java.io.PrintWriter;
import java.util.ArrayList;
import java.util.List;

public class CameraMotorInterfaceService extends LineageSystemService {
    private static final String TAG = "CameraMotorInterfaceService";

    private final Context mContext;

    // Features
    private CameraMotorController mCameraMotorController;
    private final List<LineageCameraMotorFeature> mFeatures = new ArrayList<>();

    private final IBinder mService = new ICameraMotorInterface.Stub() {
        @Override
        public void retry() {
            mCameraMotorController.retry();
        }

        @Override
        public void calibrate() {
            mCameraMotorController.calibrate();
        }

        @Override
        public void registerCallback(ICameraMotorCallback callback) {
            mCameraMotorController.registerCallback(callback);
        }

        @Override
        public void unregisterCallback(ICameraMotorCallback callback) {
            mCameraMotorController.unregisterCallback(callback);
        }

        @Override
        protected void dump(FileDescriptor fd, PrintWriter pw, String[] args) {
            mContext.enforceCallingOrSelfPermission(Manifest.permission.DUMP, TAG);

            pw.println();
            pw.println("LineageCameraMotor service status:");

            for (LineageCameraMotorFeature feature : mFeatures) {
                feature.dump(pw);
            }
        }
    };

    public CameraMotorInterfaceService(Context context) {
        super(context);
        mContext = context;
    }

    @Override
    public boolean isCoreService() {
        return false;
    }

    @Override
    public void onStart() {
        if (!mContext.getPackageManager().hasSystemFeature(
                LineageContextConstants.Features.CAMERA_MOTOR)) {
            Log.wtf(TAG, "Lineage Camera Motor service started by system server but feature xml "
                    + "not declared. Not publishing binder service!");
            return;
        }

        ServiceThread handlerThread = new ServiceThread(TAG, Process.THREAD_PRIORITY_DEFAULT,
                false);
        handlerThread.start();
        Handler handler = new Handler(handlerThread.getLooper());

        mCameraMotorController = new CameraMotorController(mContext, handler);
        if (mCameraMotorController.isSupported()) {
            mFeatures.add(mCameraMotorController);
        }

        if (!mFeatures.isEmpty()) {
            publishBinderService(LineageContextConstants.LINEAGE_CAMERA_MOTOR_INTERFACE, mService);
        } else {
            handlerThread.quitSafely();
        }
    }

    @Override
    public void onBootPhase(int phase) {
        if (phase != PHASE_BOOT_COMPLETED) {
            return;
        }

        for (LineageCameraMotorFeature feature : mFeatures) {
            feature.start();
        }
    }

    @Override
    public String getFeatureDeclaration() {
        return LineageContextConstants.Features.CAMERA_MOTOR;
    }
}
