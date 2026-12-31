/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.internal.input;

/**
 * Names of the actions that {@link InputActionExecutor} can run.
 */
public final class InputAction {

    // Persisted in settings and used in overlays, do not rename
    public static final String NONE = "none";
    public static final String TORCH = "torch";
    public static final String CAMERA = "camera";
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

    private InputAction() {
    }
}
