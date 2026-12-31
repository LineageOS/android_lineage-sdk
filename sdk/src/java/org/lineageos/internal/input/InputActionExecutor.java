/*
 * SPDX-FileCopyrightText: 2016 The CyanogenMod project
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.internal.input;

import static android.view.WindowManager.ScreenshotSource.SCREENSHOT_VENDOR_GESTURE;

import android.Manifest;
import android.app.ActivityManager;
import android.app.KeyguardManager;
import android.app.SearchManager;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.hardware.input.InputManager;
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
import android.view.InputDevice;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;

import com.android.internal.util.ScreenshotHelper;

import java.util.List;

/**
 * Runs the user-selectable actions of keys and gestures.
 *
 * All calls must be made on the thread of the handler passed to the constructor.
 */
public class InputActionExecutor {

    private static final String TAG = InputActionExecutor.class.getSimpleName();

    private static final String GESTURE_WAKEUP_REASON = "lineageparts-gesture-wakeup";
    private static final String PULSE_ACTION = "com.android.systemui.doze.pulse";
    private static final int WAKELOCK_TIMEOUT_MS = 3000;

    private final Context mContext;
    private final Handler mHandler;
    private final AudioManager mAudioManager;
    private final InputManager mInputManager;
    private final KeyguardManager mKeyguardManager;
    private final PowerManager mPowerManager;
    private final WakeLock mWakeLock;
    private final CameraManager mCameraManager;
    private final Vibrator mVibrator;
    private final ScreenshotHelper mScreenshotHelper;
    private final ArraySet<String> mEnabledTorches = new ArraySet<>();

    private String mRearCameraId;
    private boolean mHaptic;

    public InputActionExecutor(Context context, Handler handler) {
        mContext = context;
        mHandler = handler;
        mAudioManager = context.getSystemService(AudioManager.class);
        mInputManager = context.getSystemService(InputManager.class);
        mKeyguardManager = context.getSystemService(KeyguardManager.class);
        mPowerManager = context.getSystemService(PowerManager.class);
        mWakeLock = mPowerManager.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK, "Lineage:InputActionWakeLock");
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

    /**
     * @param action see {@link InputAction}
     */
    public void execute(String action, boolean haptic) {
        if (!isAllowed(action)) {
            return;
        }
        mHaptic = haptic;
        try {
            execute(action);
        } catch (RuntimeException e) {
            // Do not take system_server down
            Log.e(TAG, "Failed to run " + action, e);
        }
    }

    /**
     * @return whether the action may run in the current state of the device
     */
    public boolean isAllowed(String action) {
        return InputAction.isAllowed(action, mPowerManager.isInteractive(),
                mKeyguardManager.isKeyguardLocked());
    }

    private void execute(String action) {
        switch (action) {
            case InputAction.CAMERA:
                launchCamera();
                break;
            case InputAction.TORCH:
                toggleFlashlight();
                break;
            case InputAction.BROWSER:
                launchBrowser();
                break;
            case InputAction.DIALER:
                launchDialer();
                break;
            case InputAction.EMAIL:
                launchEmail();
                break;
            case InputAction.MESSAGES:
                launchMessages();
                break;
            case InputAction.PLAY_PAUSE:
                playPauseMusic();
                break;
            case InputAction.PREVIOUS_TRACK:
                previousTrack();
                break;
            case InputAction.NEXT_TRACK:
                nextTrack();
                break;
            case InputAction.VOLUME_DOWN:
                volumeDown();
                break;
            case InputAction.VOLUME_UP:
                volumeUp();
                break;
            case InputAction.AMBIENT_DISPLAY:
                launchDozePulse();
                break;
            case InputAction.SCREENSHOT:
                takeScreenshot();
                break;
            case InputAction.ASSISTANT:
                launchAssistant();
                break;
            default:
                executeKeyOrApp(action);
                break;
        }
    }

    private void executeKeyOrApp(String action) {
        final String packageName = InputAction.getPackageName(action);
        if (packageName != null) {
            launchApp(packageName);
            return;
        }
        final int keyCode = InputAction.getKeyCode(action);
        if (keyCode != KeyEvent.KEYCODE_UNKNOWN) {
            sendKey(keyCode);
        }
    }

    private void sendKey(int keyCode) {
        final long now = SystemClock.uptimeMillis();
        final KeyEvent down = new KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0 /*repeat*/,
                0 /*metaState*/, KeyCharacterMap.VIRTUAL_KEYBOARD, 0 /*scancode*/,
                KeyEvent.FLAG_FROM_SYSTEM, InputDevice.SOURCE_KEYBOARD);
        mInputManager.injectInputEvent(down, InputManager.INJECT_INPUT_EVENT_MODE_ASYNC);
        mInputManager.injectInputEvent(KeyEvent.changeAction(down, KeyEvent.ACTION_UP),
                InputManager.INJECT_INPUT_EVENT_MODE_ASYNC);
        doHapticFeedback();
    }

    private void launchCamera() {
        mWakeLock.acquire(WAKELOCK_TIMEOUT_MS);
        final Intent intent = new Intent(lineageos.content.Intent.ACTION_SCREEN_CAMERA_GESTURE);
        mContext.sendBroadcastAsUser(intent, UserHandle.CURRENT,
                Manifest.permission.STATUS_BAR_SERVICE);
        doHapticFeedback();
    }

    private void launchApp(String packageName) {
        final Intent intent = getCurrentUserPackageManager().getLaunchIntentForPackage(packageName);
        if (intent == null) {
            Log.w(TAG, "Cannot open " + packageName);
            return;
        }
        performWakeUp();
        intent.addFlags(Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        mContext.startActivityAsUser(intent, UserHandle.CURRENT);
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
        mWakeLock.acquire(WAKELOCK_TIMEOUT_MS);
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
            mWakeLock.acquire(WAKELOCK_TIMEOUT_MS);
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
        mWakeLock.acquire(WAKELOCK_TIMEOUT_MS);
        mAudioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, 0);
        doHapticFeedback();
    }

    private void volumeUp() {
        mWakeLock.acquire(WAKELOCK_TIMEOUT_MS);
        mAudioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, 0);
        doHapticFeedback();
    }

    private void launchDozePulse() {
        final boolean dozeEnabled = Settings.Secure.getIntForUser(mContext.getContentResolver(),
                Settings.Secure.DOZE_ENABLED, 1, UserHandle.USER_CURRENT) != 0;
        if (dozeEnabled) {
            mWakeLock.acquire(WAKELOCK_TIMEOUT_MS);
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
        PackageManager pm = getCurrentUserPackageManager();
        List<ResolveInfo> resInfo = pm.queryIntentActivities(intent,
                PackageManager.ResolveInfoFlags.of(0));
        if (resInfo.isEmpty()) {
            return null;
        }
        return pm.getLaunchIntentForPackage(resInfo.get(0).activityInfo.packageName);
    }

    private PackageManager getCurrentUserPackageManager() {
        return mContext.createContextAsUser(
                UserHandle.of(ActivityManager.getCurrentUser()), 0 /*flags*/).getPackageManager();
    }
}
