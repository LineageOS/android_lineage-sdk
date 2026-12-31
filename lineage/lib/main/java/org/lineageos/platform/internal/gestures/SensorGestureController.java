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
import android.os.ServiceManager;
import android.os.SystemClock;
import android.os.UserHandle;
import android.provider.Settings;
import android.util.Log;
import android.view.Display;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.WindowManagerPolicyConstants.PointerEventListener;

import com.android.server.policy.WindowManagerPolicy.WindowManagerFuncs;

import lineageos.providers.LineageSettings;

import org.lineageos.internal.input.InputAction;
import org.lineageos.internal.input.InputActionExecutor;
import org.lineageos.internal.input.SensorGestureTrigger;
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

    // The sensors report a gesture with a delay, the finger can already be lifted by then
    private static final int TOUCH_GRACE_PERIOD_MS = 250;

    private final DisplayManager mDisplayManager;
    private final PowerManager mPowerManager;
    private final PowerManager.WakeLock mWakeLock;
    private final SensorManager mSensorManager;
    private final InputActionExecutor mExecutor;
    private final List<GestureListener> mGestureListeners = new ArrayList<>();

    private Sensor mProximitySensor;
    private float mProximityThreshold;

    private String mPendingAction = InputAction.NONE;

    private boolean mTouchListenerRegistered;
    // Written on the UI thread of system_server
    private volatile boolean mTouching;
    private volatile long mLastTouchTime;

    private final PointerEventListener mTouchListener = this::onPointerEvent;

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
        mExecutor = new InputActionExecutor(context, handler);

        for (SensorGestureTrigger gesture : SensorGestureTrigger.getSupported(context)) {
            mGestureListeners.add(new GestureListener(gesture));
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
            final Sensor sensor = SensorGestureTrigger.findWakeUpSensor(mContext, type);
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
                .map(listener -> LineageSettings.Secure.getUriFor(listener.mGesture.getSetting()))
                .toArray(Uri[]::new));

        onSettingsChanged(null);
    }

    @Override
    protected void onSettingsChanged(Uri uri) {
        mGestureListeners.forEach(GestureListener::update);
        updateTouchListener();
    }

    private void updateTouchListener() {
        final boolean register = mGestureListeners.stream().anyMatch(listener ->
                listener.mRegistered && listener.mGesture.isIgnoredWhileTouching());
        if (register == mTouchListenerRegistered) {
            return;
        }

        final WindowManagerFuncs windowManager =
                (WindowManagerFuncs) ServiceManager.getService(Context.WINDOW_SERVICE);
        if (register) {
            mTouching = false;
            windowManager.registerPointerEventListener(mTouchListener, Display.DEFAULT_DISPLAY);
        } else {
            windowManager.unregisterPointerEventListener(mTouchListener, Display.DEFAULT_DISPLAY);
        }
        mTouchListenerRegistered = register;
    }

    private void onPointerEvent(MotionEvent event) {
        if (!event.isFromSource(InputDevice.SOURCE_TOUCHSCREEN)) {
            return;
        }

        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
            case MotionEvent.ACTION_MOVE:
                mTouching = true;
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                mLastTouchTime = SystemClock.uptimeMillis();
                mTouching = false;
                break;
        }
    }

    private boolean isTouchscreenInUse() {
        return mTouching || SystemClock.uptimeMillis() - mLastTouchTime < TOUCH_GRACE_PERIOD_MS;
    }

    private void onGesture(SensorGestureTrigger gesture, String action) {
        if (InputAction.NONE.equals(action) || !hasSetupCompleted()) {
            return;
        }

        if (mPowerManager.isInteractive()) {
            // The proximity sensor turned the display off during a call
            if (isDisplayOff()) {
                return;
            }
            if (gesture.isIgnoredWhileTouching() && isTouchscreenInUse()) {
                if (DEBUG) {
                    Log.d(TAG, "Ignoring " + gesture.getName() + ", touchscreen is in use");
                }
                return;
            }
            mExecutor.execute(action, true /*haptic*/);
        } else if (mExecutor.isAllowed(action)) {
            startProximityCheck(action);
        }
    }

    private boolean isDisplayOff() {
        final Display display = mDisplayManager.getDisplay(Display.DEFAULT_DISPLAY);
        return display != null && display.getState() == Display.STATE_OFF;
    }

    private void startProximityCheck(String action) {
        if (!InputAction.NONE.equals(mPendingAction)) {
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
        final String action = mPendingAction;
        if (InputAction.NONE.equals(action)) {
            return;
        }

        mPendingAction = InputAction.NONE;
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

        private final SensorGestureTrigger mGesture;

        private String mAction = InputAction.NONE;
        private boolean mRegistered;

        GestureListener(SensorGestureTrigger gesture) {
            mGesture = gesture;
        }

        void update() {
            mAction = mGesture.getAction(mContext);
            final boolean register = !InputAction.NONE.equals(mAction);
            if (register == mRegistered) {
                return;
            }

            if (register) {
                mRegistered = mSensorManager.registerListener(this, mGesture.getSensor(),
                        SensorManager.SENSOR_DELAY_NORMAL, mHandler);
                if (!mRegistered) {
                    Log.e(TAG, "Failed to register the sensor for " + mGesture.getName());
                }
            } else {
                mSensorManager.unregisterListener(this);
                mRegistered = false;
            }
        }

        @Override
        public void onSensorChanged(SensorEvent event) {
            if (DEBUG) {
                Log.d(TAG, mGesture.getName() + ": value=" + event.values[0]);
            }
            if (mGesture.matches(event.values[0])) {
                onGesture(mGesture, mAction);
            }
        }

        @Override
        public void onAccuracyChanged(Sensor sensor, int accuracy) {
        }
    }
}
