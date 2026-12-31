/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.internal.input;

import android.content.Context;
import android.content.res.Resources;
import android.util.Log;

import org.lineageos.platform.internal.R;

import java.util.ArrayList;
import java.util.List;

/**
 * Hardware key without a fixed function. Pressing and holding it are separate triggers.
 */
public class CustomKey {

    private static final String TAG = "CustomKey";

    private final String mName;
    private final int mScanCode;
    private final InputTrigger mPress;
    private final InputTrigger mHold;

    private CustomKey(String name, int scanCode, String defaultAction) {
        mName = name;
        mScanCode = scanCode;
        final String setting = InputTrigger.SETTING_PREFIX + "key_" + name;
        mPress = new InputTrigger(setting + "_press", defaultAction);
        mHold = new InputTrigger(setting + "_hold", InputAction.SAME_AS_PRESS);
    }

    public String getName() {
        return mName;
    }

    public int getScanCode() {
        return mScanCode;
    }

    public InputTrigger getPress() {
        return mPress;
    }

    public InputTrigger getHold() {
        return mHold;
    }

    public static List<CustomKey> getAll(Context context) {
        final Resources res = context.getResources();
        final String[] names = res.getStringArray(R.array.config_customKeyNames);
        final int[] scanCodes = res.getIntArray(R.array.config_customKeyScanCodes);
        final String[] actions = res.getStringArray(R.array.config_customKeyDefaultActions);

        final List<CustomKey> keys = new ArrayList<>();
        if (names.length != scanCodes.length || names.length != actions.length) {
            Log.e(TAG, "The custom key configs must have the same length");
            return keys;
        }

        for (int i = 0; i < names.length; i++) {
            keys.add(new CustomKey(names[i], scanCodes[i], actions[i]));
        }
        return keys;
    }
}
