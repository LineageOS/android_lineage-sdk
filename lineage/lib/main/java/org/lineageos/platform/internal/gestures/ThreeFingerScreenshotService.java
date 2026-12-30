/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.platform.internal.gestures;

import static android.view.WindowManager.ScreenshotSource.SCREENSHOT_VENDOR_GESTURE;

import android.content.ContentResolver;
import android.content.Context;
import android.content.pm.PackageManager;
import android.hardware.input.InputManager;
import android.os.Handler;
import android.os.PowerManager;
import android.os.Process;
import android.os.UserHandle;
import android.provider.Settings;
import android.util.Log;
import android.view.Display;
import android.view.InputDevice;
import android.view.InputEvent;
import android.view.InputEventReceiver;
import android.view.InputMonitor;
import android.view.MotionEvent;

import com.android.internal.util.ScreenshotHelper;
import com.android.server.ServiceThread;

import lineageos.providers.LineageSettings;

import org.lineageos.platform.internal.LineageSystemService;
import org.lineageos.platform.internal.common.UserContentObserver;

/**
 * Monitors touchscreen input for a three-finger downward swipe to take a screenshot.
 *
 * After boot completes, all state lives on the service handler thread.
 */
@SuppressWarnings("deprecation")
public class ThreeFingerScreenshotService extends LineageSystemService {

    private static final String TAG = "ThreeFingerScreenshot";
    private static final boolean DEBUG = Log.isLoggable(TAG, Log.DEBUG);

    private static final int POINTER_COUNT = 3;
    private static final long LANDING_TIMEOUT_MS = 250L;
    private static final float SLOP_DP = 16f;
    private static final float TRIGGER_DISTANCE_DP = 64f;
    private static final float MAX_HORIZONTAL_RATIO = 0.6f;
    private static final float MAX_DISTANCE_RATIO = 2.0f;

    private static final int STATE_IDLE = 0;
    private static final int STATE_PENDING = 1;
    private static final int STATE_DETECTING = 2;
    private static final int STATE_PILFERED = 3;
    private static final int STATE_IGNORED = 4;

    private final Context mContext;
    private final int[] mPointerIds = new int[POINTER_COUNT];
    private final float[] mStartX = new float[POINTER_COUNT];
    private final float[] mStartY = new float[POINTER_COUNT];

    private Handler mHandler;
    private InputManager mInputManager;
    private PowerManager mPowerManager;
    private ScreenshotHelper mScreenshotHelper;
    private InputMonitor mInputMonitor;
    private InputEventReceiver mInputEventReceiver;

    private int mState = STATE_IDLE;
    private long mFirstDownTime;
    private float mSlopPx;
    private float mTriggerDistancePx;

    public ThreeFingerScreenshotService(Context context) {
        super(context);
        mContext = context;
    }

    @Override
    public String getFeatureDeclaration() {
        return PackageManager.FEATURE_TOUCHSCREEN_MULTITOUCH_DISTINCT;
    }

    @Override
    public boolean isCoreService() {
        return false;
    }

    @Override
    public void onStart() {
    }

    @Override
    public void onBootPhase(int phase) {
        if (phase != PHASE_BOOT_COMPLETED) {
            return;
        }

        final ServiceThread thread = new ServiceThread(TAG, Process.THREAD_PRIORITY_DEFAULT,
                false /*allowIo*/);
        thread.start();
        mHandler = new Handler(thread.getLooper());
        mHandler.post(this::init);
    }

    private void init() {
        mInputManager = mContext.getSystemService(InputManager.class);
        mPowerManager = mContext.getSystemService(PowerManager.class);
        mScreenshotHelper = new ScreenshotHelper(mContext);

        new SettingsObserver(mHandler).register();
        updateMonitoring();
    }

    private void updateMonitoring() {
        final ContentResolver cr = mContext.getContentResolver();
        final boolean enabled = LineageSettings.System.getIntForUser(cr,
                LineageSettings.System.THREE_FINGER_SCREENSHOT, 0, UserHandle.USER_CURRENT) != 0;
        final boolean touchExploration = Settings.Secure.getIntForUser(cr,
                Settings.Secure.TOUCH_EXPLORATION_ENABLED, 0, UserHandle.USER_CURRENT) != 0;

        if (enabled && !touchExploration) {
            registerInputMonitor();
        } else {
            unregisterInputMonitor();
        }
    }

    private void registerInputMonitor() {
        if (mInputMonitor != null) {
            return;
        }

        mInputMonitor = mInputManager.monitorGestureInput(TAG, Display.DEFAULT_DISPLAY);
        mInputEventReceiver = new InputEventReceiver(
                mInputMonitor.getInputChannel(), mHandler.getLooper()) {
            @Override
            public void onInputEvent(InputEvent event) {
                try {
                    if (event instanceof MotionEvent motionEvent
                            && motionEvent.isFromSource(InputDevice.SOURCE_TOUCHSCREEN)) {
                        onMotionEvent(motionEvent);
                    }
                } finally {
                    finishInputEvent(event, true);
                }
            }
        };
    }

    private void unregisterInputMonitor() {
        if (mInputEventReceiver != null) {
            mInputEventReceiver.dispose();
            mInputEventReceiver = null;
        }
        if (mInputMonitor != null) {
            mInputMonitor.dispose();
            mInputMonitor = null;
        }
        mState = STATE_IDLE;
    }

    private void onMotionEvent(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                mFirstDownTime = event.getEventTime();
                mState = STATE_PENDING;
                break;

            case MotionEvent.ACTION_POINTER_DOWN:
                if (mState == STATE_PENDING && event.getPointerCount() == POINTER_COUNT) {
                    if (event.getEventTime() - mFirstDownTime <= LANDING_TIMEOUT_MS
                            && mPowerManager.isInteractive() && hasSetupCompleted()) {
                        final float density = mContext.getResources().getDisplayMetrics().density;
                        mSlopPx = SLOP_DP * density;
                        mTriggerDistancePx = TRIGGER_DISTANCE_DP * density;
                        for (int i = 0; i < POINTER_COUNT; i++) {
                            mPointerIds[i] = event.getPointerId(i);
                            mStartX[i] = event.getX(i);
                            mStartY[i] = event.getY(i);
                        }
                        mState = STATE_DETECTING;
                    } else {
                        mState = STATE_IGNORED;
                    }
                } else if (mState != STATE_PENDING || event.getPointerCount() > POINTER_COUNT) {
                    mState = STATE_IGNORED;
                }
                break;

            case MotionEvent.ACTION_MOVE:
                onMove(event);
                break;

            case MotionEvent.ACTION_POINTER_UP:
                mState = STATE_IGNORED;
                break;

            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                mState = STATE_IDLE;
                break;
        }
    }

    private void onMove(MotionEvent event) {
        if (mState != STATE_DETECTING && mState != STATE_PILFERED) {
            return;
        }
        if (event.getPointerCount() != POINTER_COUNT) {
            mState = STATE_IGNORED;
            return;
        }

        float minDy = Float.MAX_VALUE;
        float maxDy = -Float.MAX_VALUE;
        boolean allDownward = true;

        for (int i = 0; i < POINTER_COUNT; i++) {
            final int index = event.findPointerIndex(mPointerIds[i]);
            if (index < 0) {
                mState = STATE_IGNORED;
                return;
            }
            final float dy = event.getY(index) - mStartY[i];
            if (dy < -mSlopPx) {
                mState = STATE_IGNORED;
                return;
            }
            if (mState == STATE_DETECTING) {
                final float dx = Math.abs(event.getX(index) - mStartX[i]);
                if (dx > mSlopPx && dx > dy * MAX_HORIZONTAL_RATIO) {
                    mState = STATE_IGNORED;
                    return;
                }
                if (dy <= 0f || dx > dy * MAX_HORIZONTAL_RATIO) {
                    allDownward = false;
                }
            }
            if (dy < minDy) {
                minDy = dy;
            }
            if (dy > maxDy) {
                maxDy = dy;
            }
        }

        // Pilfer once past slop so the foreground app receives ACTION_CANCEL before full swipe
        if (mState == STATE_DETECTING) {
            if (!allDownward || minDy < mSlopPx || maxDy > minDy * MAX_DISTANCE_RATIO) {
                return;
            }
            mInputMonitor.pilferPointers();
            mState = STATE_PILFERED;
            if (DEBUG) {
                Log.d(TAG, "Pilfered pointers: minDy=" + minDy + " maxDy=" + maxDy);
            }
        }

        if (mState == STATE_PILFERED && minDy >= mTriggerDistancePx) {
            mState = STATE_IGNORED;
            if (DEBUG) {
                Log.d(TAG, "Taking screenshot: minDy=" + minDy + " maxDy=" + maxDy);
            }
            mScreenshotHelper.takeScreenshot(SCREENSHOT_VENDOR_GESTURE, mHandler, null);
        }
    }

    private boolean hasSetupCompleted() {
        return Settings.Secure.getIntForUser(mContext.getContentResolver(),
                Settings.Secure.USER_SETUP_COMPLETE, 0, UserHandle.USER_CURRENT) != 0;
    }

    private final class SettingsObserver extends UserContentObserver {

        SettingsObserver(Handler handler) {
            super(handler);
        }

        void register() {
            final ContentResolver cr = mContext.getContentResolver();
            cr.registerContentObserver(
                    LineageSettings.System.getUriFor(
                            LineageSettings.System.THREE_FINGER_SCREENSHOT),
                    false, this, UserHandle.USER_ALL);
            cr.registerContentObserver(
                    Settings.Secure.getUriFor(Settings.Secure.TOUCH_EXPLORATION_ENABLED),
                    false, this, UserHandle.USER_ALL);
            observe();
        }

        @Override
        protected void update() {
            updateMonitoring();
        }
    }
}
