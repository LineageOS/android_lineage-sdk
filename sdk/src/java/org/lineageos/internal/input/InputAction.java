/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.internal.input;

import android.view.KeyEvent;

/**
 * Actions that can be assigned to an {@link InputTrigger}. {@link InputActionExecutor} runs them.
 *
 * An action is one of the names below, or app:package to open an app.
 */
public final class InputAction {

    // Persisted in settings and used in overlays, do not rename
    public static final String NONE = "none";
    public static final String TORCH = "torch";
    public static final String CAMERA = "camera";
    public static final String SCREENSHOT = "screenshot";
    public static final String ASSISTANT = "assistant";
    public static final String BROWSER = "browser";
    public static final String DIALER = "dialer";
    public static final String EMAIL = "email";
    public static final String MESSAGES = "messages";
    public static final String PLAY_PAUSE = "play_pause";
    public static final String PREVIOUS_TRACK = "previous_track";
    public static final String NEXT_TRACK = "next_track";
    public static final String VOLUME_DOWN = "volume_down";
    public static final String VOLUME_UP = "volume_up";
    public static final String AMBIENT_DISPLAY = "ambient_display";
    public static final String HOME = "home";
    public static final String BACK = "back";
    public static final String RECENTS = "recents";
    public static final String PAGE_UP = "page_up";
    public static final String PAGE_DOWN = "page_down";

    /** Only valid for holding a custom key, which then acts like pressing it. */
    public static final String SAME_AS_PRESS = "same_as_press";

    private static final String APP_PREFIX = "app:";

    private InputAction() {
    }

    public static String forApp(String packageName) {
        return APP_PREFIX + packageName;
    }

    /**
     * @return the package of the app to open, or null if this is another action
     */
    public static String getPackageName(String action) {
        return action.startsWith(APP_PREFIX) ? action.substring(APP_PREFIX.length()) : null;
    }

    /**
     * @return the key to send, or {@link KeyEvent#KEYCODE_UNKNOWN} if this is another action
     */
    static int getKeyCode(String action) {
        switch (action) {
            case HOME:
                return KeyEvent.KEYCODE_HOME;
            case BACK:
                return KeyEvent.KEYCODE_BACK;
            case RECENTS:
                return KeyEvent.KEYCODE_APP_SWITCH;
            case PAGE_UP:
                return KeyEvent.KEYCODE_PAGE_UP;
            case PAGE_DOWN:
                return KeyEvent.KEYCODE_PAGE_DOWN;
            default:
                return KeyEvent.KEYCODE_UNKNOWN;
        }
    }

    /**
     * @return whether the action may run in the given state of the device
     */
    public static boolean isAllowed(String action, boolean screenOn, boolean keyguardOn) {
        switch (action) {
            case SCREENSHOT:
                return screenOn;
            case HOME:
            case BACK:
            case RECENTS:
            case PAGE_UP:
            case PAGE_DOWN:
                return screenOn && !keyguardOn;
            default:
                return true;
        }
    }
}
