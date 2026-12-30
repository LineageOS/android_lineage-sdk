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

import org.lineageos.internal.util.BackTapUtils;
import org.lineageos.internal.util.GestureActionExecutor;
import org.lineageos.platform.internal.LineageBaseFeature;
import org.lineageos.platform.internal.R;

import java.io.PrintWriter;

/**
 * Runs the configured action when the back of the device is tapped.
 *
 * Everything happens on the handler thread.
 */
public class BackTapController extends LineageBaseFeature {

    private static final String TAG = "LineageBackTap";
    private static final boolean DEBUG = Log.isLoggable(TAG, Log.DEBUG);

    private static final String SYSTEMUI_PACKAGE = "com.android.systemui";

    private static final int ANY_VALUE = -1;

    private static final int PROXIMITY_TIMEOUT_MS = 500;
    private static final int WAKELOCK_TIMEOUT_MS = 1000;

    private final DisplayManager mDisplayManager;
    private final PowerManager mPowerManager;
    private final PowerManager.WakeLock mWakeLock;
    private final SensorManager mSensorManager;
    private final GestureActionExecutor mExecutor;
    private final TapGesture mDoubleTap;
    private final TapGesture mTripleTap;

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

    public BackTapController(Context context, Handler handler) {
        super(context, handler);

        mDisplayManager = context.getSystemService(DisplayManager.class);
        mPowerManager = context.getSystemService(PowerManager.class);
        mWakeLock = mPowerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, TAG);
        mWakeLock.setReferenceCounted(false);
        mSensorManager = context.getSystemService(SensorManager.class);
        mExecutor = new GestureActionExecutor(context, handler);

        final Resources res = context.getResources();
        mDoubleTap = new TapGesture(LineageSettings.System.BACK_TAP_DOUBLE_ACTION,
                BackTapUtils.getDoubleTapSensor(context),
                res.getInteger(R.integer.config_backDoubleTapSensorValue));
        mTripleTap = new TapGesture(LineageSettings.System.BACK_TAP_TRIPLE_ACTION,
                BackTapUtils.getTripleTapSensor(context),
                res.getInteger(R.integer.config_backTripleTapSensorValue));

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
            final Sensor sensor = BackTapUtils.findWakeUpSensor(mContext, type);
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
        registerSettings(
                LineageSettings.System.getUriFor(LineageSettings.System.BACK_TAP_DOUBLE_ACTION),
                LineageSettings.System.getUriFor(LineageSettings.System.BACK_TAP_TRIPLE_ACTION));

        onSettingsChanged(null);
    }

    @Override
    protected void onSettingsChanged(Uri uri) {
        mDoubleTap.update();
        mTripleTap.update();
    }

    private void onBackTap(int action) {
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
            Log.d(TAG, "Ignoring back tap, proximity sensor is covered or did not respond");
        }
        mWakeLock.release();
    }

    private boolean hasSetupCompleted() {
        return Settings.Secure.getIntForUser(mContext.getContentResolver(),
                Settings.Secure.USER_SETUP_COMPLETE, 0, UserHandle.USER_CURRENT) != 0;
    }

    @Override
    public void dump(PrintWriter pw) {
        // Not reachable, BackTapService does not publish a binder
    }

    private class TapGesture implements SensorEventListener {

        private final String mSetting;
        private final Sensor mSensor;
        private final int mValue;

        private int mAction = GestureActionExecutor.ACTION_NONE;
        private boolean mRegistered;

        TapGesture(String setting, Sensor sensor, int value) {
            mSetting = setting;
            mSensor = sensor;
            mValue = value;
        }

        void update() {
            if (mSensor == null) {
                return;
            }

            mAction = getInt(mSetting, GestureActionExecutor.ACTION_NONE);
            final boolean register = mAction != GestureActionExecutor.ACTION_NONE;
            if (register == mRegistered) {
                return;
            }

            if (register) {
                mRegistered = mSensorManager.registerListener(this, mSensor,
                        SensorManager.SENSOR_DELAY_NORMAL, mHandler);
                if (!mRegistered) {
                    Log.e(TAG, "Failed to register " + mSensor);
                }
            } else {
                mSensorManager.unregisterListener(this);
                mRegistered = false;
            }
        }

        @Override
        public void onSensorChanged(SensorEvent event) {
            if (DEBUG) {
                Log.d(TAG, mSetting + ": value=" + event.values[0]);
            }
            if (mValue == ANY_VALUE || Math.round(event.values[0]) == mValue) {
                onBackTap(mAction);
            }
        }

        @Override
        public void onAccuracyChanged(Sensor sensor, int accuracy) {
        }
    }
}
