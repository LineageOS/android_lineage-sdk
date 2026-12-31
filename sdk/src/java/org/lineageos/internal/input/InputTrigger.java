/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.internal.input;

import android.content.Context;
import android.os.UserHandle;
import android.text.TextUtils;

import lineageos.providers.LineageSettings;

/**
 * Something the user can do with the device that runs an {@link InputAction}.
 */
public class InputTrigger {

    protected static final String SETTING_PREFIX = "input_action_";

    private final String mSetting;
    private final String mDefaultAction;

    /**
     * @param setting the key of the action in {@link LineageSettings.Secure}
     */
    public InputTrigger(String setting, String defaultAction) {
        mSetting = setting;
        mDefaultAction = defaultAction;
    }

    public String getSetting() {
        return mSetting;
    }

    public String getDefaultAction() {
        return mDefaultAction;
    }

    public String getAction(Context context) {
        final String action = getStoredAction(context);
        return TextUtils.isEmpty(action) ? mDefaultAction : action;
    }

    /**
     * @return the action chosen by the user, or null if there is none
     */
    protected String getStoredAction(Context context) {
        return LineageSettings.Secure.getStringForUser(
                context.getContentResolver(), mSetting, UserHandle.USER_CURRENT);
    }

    public boolean setAction(Context context, String action) {
        return LineageSettings.Secure.putStringForUser(
                context.getContentResolver(), mSetting, action, UserHandle.USER_CURRENT);
    }
}
