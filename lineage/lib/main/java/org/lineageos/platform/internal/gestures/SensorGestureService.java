/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.platform.internal.gestures;

import android.content.Context;
import android.os.Handler;
import android.os.Process;

import com.android.server.ServiceThread;

import lineageos.app.LineageContextConstants;

import org.lineageos.internal.input.SensorGestureTrigger;
import org.lineageos.platform.internal.LineageSystemService;

public class SensorGestureService extends LineageSystemService {

    private static final String TAG = "LineageSensorGesture";

    private final Context mContext;

    private SensorGestureController mController;

    public SensorGestureService(Context context) {
        super(context);
        mContext = context;
    }

    @Override
    public String getFeatureDeclaration() {
        // Available on all devices, the sensors are checked once booted
        return LineageContextConstants.Features.HARDWARE_ABSTRACTION;
    }

    @Override
    public boolean isCoreService() {
        return false;
    }

    @Override
    public void onStart() {
        // Nothing to publish, the service is controlled through LineageSettings
    }

    @Override
    public void onBootPhase(int phase) {
        if (phase != PHASE_BOOT_COMPLETED
                || SensorGestureTrigger.getSupported(mContext).isEmpty()) {
            return;
        }

        final ServiceThread thread = new ServiceThread(TAG, Process.THREAD_PRIORITY_DEFAULT,
                false /*allowIo*/);
        thread.start();
        final Handler handler = new Handler(thread.getLooper());
        handler.post(() -> {
            mController = new SensorGestureController(mContext, handler);
            mController.start();
        });
    }
}
