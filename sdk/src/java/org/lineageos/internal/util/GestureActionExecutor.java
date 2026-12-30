/*
 * SPDX-FileCopyrightText: 2016 The CyanogenMod project
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.internal.util;

import static android.view.WindowManager.ScreenshotSource.SCREENSHOT_VENDOR_GESTURE;

import android.Manifest;
import android.app.ActivityManager;
import android.app.SearchManager;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.media.AudioManager;
import android.media.session.MediaSessionLegacyHelper;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.PowerManager;
import android.os.PowerManager.WakeLock;
import android.os.SystemClock;
import android.os.UserHandle;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.provider.Settings;
import android.util.ArraySet;
import android.util.Log;
import android.view.KeyEvent;

import com.android.internal.util.ScreenshotHelper;

import java.util.List;

/**
 * Runs the user-selectable actions of gestures.
 *
 * All calls must be made on the thread of the handler passed to the constructor.
 */
public class GestureActionExecutor {

    private static final String TAG = GestureActionExecutor.class.getSimpleName();

    // Persisted in settings, do not renumber
    public static final int ACTION_NONE = 0;
    public static final int ACTION_FLASHLIGHT = 1;
    public static final int ACTION_CAMERA = 2;
    public static final int ACTION_BROWSER = 3;
    public static final int ACTION_DIALER = 4;
    public static final int ACTION_EMAIL = 5;
    public static final int ACTION_MESSAGES = 6;
    public static final int ACTION_PLAY_PAUSE_MUSIC = 7;
    public static final int ACTION_PREVIOUS_TRACK = 8;
    public static final int ACTION_NEXT_TRACK = 9;
    public static final int ACTION_VOLUME_DOWN = 10;
    public static final int ACTION_VOLUME_UP = 11;
    public static final int ACTION_AMBIENT_DISPLAY = 12;
    public static final int ACTION_SCREENSHOT = 13;
    public static final int ACTION_ASSISTANT = 14;

    private static final String GESTURE_WAKEUP_REASON = "lineageparts-gesture-wakeup";
    private static final String PULSE_ACTION = "com.android.systemui.doze.pulse";
    private static final int GESTURE_WAKELOCK_DURATION = 3000;

    private final Context mContext;
    private final Handler mHandler;
    private final AudioManager mAudioManager;
    private final PowerManager mPowerManager;
    private final WakeLock mGestureWakeLock;
    private final CameraManager mCameraManager;
    private final Vibrator mVibrator;
    private final ScreenshotHelper mScreenshotHelper;
    private final ArraySet<String> mEnabledTorches = new ArraySet<>();

    private String mRearCameraId;
    private boolean mHaptic;

    public GestureActionExecutor(Context context, Handler handler) {
        mContext = context;
        mHandler = handler;
        mAudioManager = context.getSystemService(AudioManager.class);
        mPowerManager = context.getSystemService(PowerManager.class);
        mGestureWakeLock = mPowerManager.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK, "Lineage:GestureActionWakeLock");
        mCameraManager = context.getSystemService(CameraManager.class);
        mCameraManager.registerTorchCallback(new TorchModeCallback(), handler);
        mVibrator = context.getSystemService(Vibrator.class);
        mScreenshotHelper = new ScreenshotHelper(context);
    }

    private class TorchModeCallback extends CameraManager.TorchCallback {
        @Override
        public void onTorchModeChanged(String cameraId, boolean enabled) {
            updateTorchState(cameraId, enabled);
        }

        @Override
        public void onTorchModeUnavailable(String cameraId) {
            updateTorchState(cameraId, false);
        }
    }

    public void execute(int action, boolean haptic) {
        mHaptic = haptic;
        switch (action) {
            case ACTION_CAMERA:
                launchCamera();
                break;
            case ACTION_FLASHLIGHT:
                toggleFlashlight();
                break;
            case ACTION_BROWSER:
                launchBrowser();
                break;
            case ACTION_DIALER:
                launchDialer();
                break;
            case ACTION_EMAIL:
                launchEmail();
                break;
            case ACTION_MESSAGES:
                launchMessages();
                break;
            case ACTION_PLAY_PAUSE_MUSIC:
                playPauseMusic();
                break;
            case ACTION_PREVIOUS_TRACK:
                previousTrack();
                break;
            case ACTION_NEXT_TRACK:
                nextTrack();
                break;
            case ACTION_VOLUME_DOWN:
                volumeDown();
                break;
            case ACTION_VOLUME_UP:
                volumeUp();
                break;
            case ACTION_AMBIENT_DISPLAY:
                launchDozePulse();
                break;
            case ACTION_SCREENSHOT:
                takeScreenshot();
                break;
            case ACTION_ASSISTANT:
                launchAssistant();
                break;
        }
    }

    private void launchCamera() {
        mGestureWakeLock.acquire(GESTURE_WAKELOCK_DURATION);
        final Intent intent = new Intent(lineageos.content.Intent.ACTION_SCREEN_CAMERA_GESTURE);
        mContext.sendBroadcastAsUser(intent, UserHandle.CURRENT,
                Manifest.permission.STATUS_BAR_SERVICE);
        doHapticFeedback();
    }

    private void launchBrowser() {
        performWakeUp();
        final Intent intent = getLaunchableIntent(
                new Intent(Intent.ACTION_VIEW, Uri.parse("http:")));
        startActivitySafely(intent);
        doHapticFeedback();
    }

    private void launchDialer() {
        performWakeUp();
        final Intent intent = new Intent(Intent.ACTION_DIAL, null);
        startActivitySafely(intent);
        doHapticFeedback();
    }

    private void launchEmail() {
        performWakeUp();
        final Intent intent = getLaunchableIntent(
                new Intent(Intent.ACTION_VIEW, Uri.parse("mailto:")));
        startActivitySafely(intent);
        doHapticFeedback();
    }

    private void launchMessages() {
        performWakeUp();
        final Intent intent = getLaunchableIntent(
                new Intent(Intent.ACTION_VIEW, Uri.parse("sms:")));
        startActivitySafely(intent);
        doHapticFeedback();
    }

    private void performWakeUp() {
        mGestureWakeLock.acquire(GESTURE_WAKELOCK_DURATION);
        mPowerManager.wakeUp(SystemClock.uptimeMillis(), PowerManager.WAKE_REASON_GESTURE,
                GESTURE_WAKEUP_REASON);
    }

    private void updateTorchState(String cameraId, boolean enabled) {
        if (enabled) {
            mEnabledTorches.add(cameraId);
        } else {
            mEnabledTorches.remove(cameraId);
        }
    }

    private void toggleFlashlight() {
        String rearCameraId = getRearCameraId();
        if (rearCameraId != null) {
            mGestureWakeLock.acquire(GESTURE_WAKELOCK_DURATION);
            try {
                final boolean enable = !mEnabledTorches.contains(rearCameraId);
                mCameraManager.setTorchMode(rearCameraId, enable);
                updateTorchState(rearCameraId, enable);
            } catch (CameraAccessException | IllegalArgumentException e) {
                // Ignore
            }
            doHapticFeedback();
        }
    }

    private void playPauseMusic() {
        dispatchMediaKeyWithWakeLockToMediaSession(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE);
        doHapticFeedback();
    }

    private void previousTrack() {
        dispatchMediaKeyWithWakeLockToMediaSession(KeyEvent.KEYCODE_MEDIA_PREVIOUS);
        doHapticFeedback();
    }

    private void nextTrack() {
        dispatchMediaKeyWithWakeLockToMediaSession(KeyEvent.KEYCODE_MEDIA_NEXT);
        doHapticFeedback();
    }

    private void volumeDown() {
        mGestureWakeLock.acquire(GESTURE_WAKELOCK_DURATION);
        mAudioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, 0);
        doHapticFeedback();
    }

    private void volumeUp() {
        mGestureWakeLock.acquire(GESTURE_WAKELOCK_DURATION);
        mAudioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, 0);
        doHapticFeedback();
    }

    private void launchDozePulse() {
        final boolean dozeEnabled = Settings.Secure.getIntForUser(mContext.getContentResolver(),
                Settings.Secure.DOZE_ENABLED, 1, UserHandle.USER_CURRENT) != 0;
        if (dozeEnabled) {
            mGestureWakeLock.acquire(GESTURE_WAKELOCK_DURATION);
            final Intent intent = new Intent(PULSE_ACTION);
            mContext.sendBroadcastAsUser(intent, UserHandle.CURRENT);
            doHapticFeedback();
        }
    }

    private void takeScreenshot() {
        mScreenshotHelper.takeScreenshot(SCREENSHOT_VENDOR_GESTURE, mHandler, null);
        doHapticFeedback();
    }

    private void launchAssistant() {
        final SearchManager searchManager = mContext.getSystemService(SearchManager.class);
        if (searchManager == null) {
            return;
        }
        performWakeUp();
        final Bundle args = new Bundle();
        args.putLong(Intent.EXTRA_TIME, SystemClock.uptimeMillis());
        searchManager.launchAssist(args);
        doHapticFeedback();
    }

    private void dispatchMediaKeyWithWakeLockToMediaSession(final int keycode) {
        final MediaSessionLegacyHelper helper = MediaSessionLegacyHelper.getHelper(mContext);
        if (helper == null) {
            Log.w(TAG, "Unable to send media key event");
            return;
        }
        KeyEvent event = new KeyEvent(SystemClock.uptimeMillis(),
                SystemClock.uptimeMillis(), KeyEvent.ACTION_DOWN, keycode, 0);
        helper.sendMediaButtonEvent(event, true);
        event = KeyEvent.changeAction(event, KeyEvent.ACTION_UP);
        helper.sendMediaButtonEvent(event, true);
    }

    private void startActivitySafely(final Intent intent) {
        if (intent == null) {
            Log.w(TAG, "No intent passed to startActivitySafely");
            return;
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_SINGLE_TOP
                | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        try {
            final UserHandle user = new UserHandle(UserHandle.USER_CURRENT);
            mContext.startActivityAsUser(intent, null, user);
        } catch (ActivityNotFoundException e) {
            // Ignore
        }
    }

    private void doHapticFeedback() {
        if (!mHaptic || mVibrator == null || !mVibrator.hasVibrator()) {
            return;
        }

        if (mAudioManager.getRingerMode() != AudioManager.RINGER_MODE_SILENT) {
            mVibrator.vibrate(VibrationEffect.createOneShot(50,
                    VibrationEffect.DEFAULT_AMPLITUDE));
        }
    }

    private String getRearCameraId() {
        if (mRearCameraId == null) {
            String rearCameraId = null;
            try {
                for (final String cameraId : mCameraManager.getCameraIdList()) {
                    final CameraCharacteristics characteristics =
                            mCameraManager.getCameraCharacteristics(cameraId);
                    final Boolean hasFlash =
                            characteristics.get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
                    final Integer facing = characteristics.get(CameraCharacteristics.LENS_FACING);
                    if (!Boolean.TRUE.equals(hasFlash) || facing == null
                            || facing != CameraCharacteristics.LENS_FACING_BACK) {
                        continue;
                    }
                    // Prefer logical cameras like SystemUI, the torch state is tracked per camera
                    if (!characteristics.getPhysicalCameraIds().isEmpty()) {
                        rearCameraId = cameraId;
                        break;
                    }
                    if (rearCameraId == null) {
                        rearCameraId = cameraId;
                    }
                }
                mRearCameraId = rearCameraId;
            } catch (CameraAccessException | IllegalArgumentException e) {
                // Ignore
            }
        }
        return mRearCameraId;
    }

    private Intent getLaunchableIntent(Intent intent) {
        PackageManager pm = mContext.createContextAsUser(
                UserHandle.of(ActivityManager.getCurrentUser()), 0 /*flags*/).getPackageManager();
        List<ResolveInfo> resInfo = pm.queryIntentActivities(intent,
                PackageManager.ResolveInfoFlags.of(0));
        if (resInfo.isEmpty()) {
            return null;
        }
        return pm.getLaunchIntentForPackage(resInfo.get(0).activityInfo.packageName);
    }
}
