/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.platform.internal.gestures;

import android.content.Context;
import android.content.pm.PackageManager;
import android.content.res.Resources;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.hardware.display.DisplayManager;
import android.net.Uri;
import android.os.Handler;
import android.os.PowerManager;
import android.os.UserHandle;
import android.provider.Settings;
import android.util.Log;
import android.view.Display;

import lineageos.providers.LineageSettings;

import org.lineageos.internal.util.GestureActionExecutor;
import org.lineageos.internal.util.SensorGesture;
import org.lineageos.platform.internal.LineageBaseFeature;

import java.io.PrintWriter;
import java.util.ArrayList;
import java.util.List;

/**
 * Runs the configured action when a sensor detects a gesture.
 *
 * Everything happens on the handler thread.
 */
public class SensorGestureController extends LineageBaseFeature {

    private static final String TAG = "LineageSensorGesture";
    private static final boolean DEBUG = Log.isLoggable(TAG, Log.DEBUG);

    private static final String SYSTEMUI_PACKAGE = "com.android.systemui";

    private static final int PROXIMITY_TIMEOUT_MS = 500;
    private static final int WAKELOCK_TIMEOUT_MS = 1000;

    private final DisplayManager mDisplayManager;
    private final PowerManager mPowerManager;
    private final PowerManager.WakeLock mWakeLock;
    private final SensorManager mSensorManager;
    private final GestureActionExecutor mExecutor;
    private final List<GestureListener> mGestureListeners = new ArrayList<>();

    private Sensor mProximitySensor;
    private float mProximityThreshold;

    private int mPendingAction = GestureActionExecutor.ACTION_NONE;

    private final SensorEventListener mProximityListener = new SensorEventListener() {
        @Override
        public void onSensorChanged(SensorEvent event) {
            finishProximityCheck(event.values[0] >= mProximityThreshold);
        }

        @Override
        public void onAccuracyChanged(Sensor sensor, int accuracy) {
        }
    };

    private final Runnable mProximityTimeout = () -> finishProximityCheck(false);

    public SensorGestureController(Context context, Handler handler) {
        super(context, handler);

        mDisplayManager = context.getSystemService(DisplayManager.class);
        mPowerManager = context.getSystemService(PowerManager.class);
        mWakeLock = mPowerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, TAG);
        mWakeLock.setReferenceCounted(false);
        mSensorManager = context.getSystemService(SensorManager.class);
        mExecutor = new GestureActionExecutor(context, handler);

        for (SensorGesture gesture : SensorGesture.values()) {
            final Sensor sensor = gesture.getSensor(context);
            if (sensor != null) {
                mGestureListeners.add(new GestureListener(gesture, sensor));
            }
        }

        initProximitySensor();
    }

    /**
     * Uses the proximity sensor configured for SystemUI, as the default one can be unsuitable for
     * detecting a pocket.
     */
    private void initProximitySensor() {
        try {
            final Resources res = mContext.getPackageManager()
                    .getResourcesForApplication(SYSTEMUI_PACKAGE);
            final String type = res.getString(
                    res.getIdentifier("proximity_sensor_type", "string", SYSTEMUI_PACKAGE));
            final Sensor sensor = SensorGesture.findWakeUpSensor(mContext, type);
            if (sensor != null) {
                mProximityThreshold = res.getFloat(
                        res.getIdentifier("proximity_sensor_threshold", "dimen", SYSTEMUI_PACKAGE));
                mProximitySensor = sensor;
                return;
            }
        } catch (PackageManager.NameNotFoundException | Resources.NotFoundException e) {
            Log.w(TAG, "Failed to get the proximity sensor of SystemUI", e);
        }

        mProximitySensor = mSensorManager.getDefaultSensor(Sensor.TYPE_PROXIMITY, true /*wakeUp*/);
        if (mProximitySensor != null) {
            mProximityThreshold = mProximitySensor.getMaximumRange();
        }
    }

    @Override
    public void onStart() {
        registerSettings(mGestureListeners.stream()
                .map(listener -> LineageSettings.System.getUriFor(listener.mGesture.getSetting()))
                .toArray(Uri[]::new));

        onSettingsChanged(null);
    }

    @Override
    protected void onSettingsChanged(Uri uri) {
        mGestureListeners.forEach(GestureListener::update);
    }

    private void onGesture(int action) {
        if (action == GestureActionExecutor.ACTION_NONE || !hasSetupCompleted()) {
            return;
        }

        if (mPowerManager.isInteractive()) {
            // The proximity sensor turned the display off during a call
            if (isDisplayOff()) {
                return;
            }
            mExecutor.execute(action, true /*haptic*/);
        } else if (action != GestureActionExecutor.ACTION_SCREENSHOT) {
            startProximityCheck(action);
        }
    }

    private boolean isDisplayOff() {
        final Display display = mDisplayManager.getDisplay(Display.DEFAULT_DISPLAY);
        return display != null && display.getState() == Display.STATE_OFF;
    }

    private void startProximityCheck(int action) {
        if (mPendingAction != GestureActionExecutor.ACTION_NONE) {
            return;
        }

        // The sensor service only keeps the device awake until this event has been handled
        mWakeLock.acquire(WAKELOCK_TIMEOUT_MS);
        mPendingAction = action;

        if (mProximitySensor == null) {
            finishProximityCheck(true);
            return;
        }

        mHandler.postDelayed(mProximityTimeout, PROXIMITY_TIMEOUT_MS);
        mSensorManager.registerListener(mProximityListener, mProximitySensor,
                SensorManager.SENSOR_DELAY_FASTEST, mHandler);
    }

    private void finishProximityCheck(boolean isFar) {
        final int action = mPendingAction;
        if (action == GestureActionExecutor.ACTION_NONE) {
            return;
        }

        mPendingAction = GestureActionExecutor.ACTION_NONE;
        mHandler.removeCallbacks(mProximityTimeout);
        mSensorManager.unregisterListener(mProximityListener);
        if (isFar) {
            mExecutor.execute(action, true /*haptic*/);
        } else if (DEBUG) {
            Log.d(TAG, "Ignoring gesture, proximity sensor is covered or did not respond");
        }
        mWakeLock.release();
    }

    private boolean hasSetupCompleted() {
        return Settings.Secure.getIntForUser(mContext.getContentResolver(),
                Settings.Secure.USER_SETUP_COMPLETE, 0, UserHandle.USER_CURRENT) != 0;
    }

    @Override
    public void dump(PrintWriter pw) {
        // Not reachable, SensorGestureService does not publish a binder
    }

    private class GestureListener implements SensorEventListener {

        private final SensorGesture mGesture;
        private final Sensor mSensor;

        private int mAction = GestureActionExecutor.ACTION_NONE;
        private boolean mRegistered;

        GestureListener(SensorGesture gesture, Sensor sensor) {
            mGesture = gesture;
            mSensor = sensor;
        }

        void update() {
            mAction = getInt(mGesture.getSetting(), GestureActionExecutor.ACTION_NONE);
            final boolean register = mAction != GestureActionExecutor.ACTION_NONE;
            if (register == mRegistered) {
                return;
            }

            if (register) {
                mRegistered = mSensorManager.registerListener(this, mSensor,
                        SensorManager.SENSOR_DELAY_NORMAL, mHandler);
                if (!mRegistered) {
                    Log.e(TAG, "Failed to register the sensor for " + mGesture);
                }
            } else {
                mSensorManager.unregisterListener(this);
                mRegistered = false;
            }
        }

        @Override
        public void onSensorChanged(SensorEvent event) {
            if (DEBUG) {
                Log.d(TAG, mGesture + ": value=" + event.values[0]);
            }
            if (mGesture.matches(mContext, event.values[0])) {
                onGesture(mAction);
            }
        }

        @Override
        public void onAccuracyChanged(Sensor sensor, int accuracy) {
        }
    }
}
