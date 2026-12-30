/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.internal.util;

import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorManager;
import android.text.TextUtils;

import lineageos.providers.LineageSettings;

import org.lineageos.platform.internal.R;

/**
 * Gestures that are detected by a sensor and run an action from {@link GestureActionExecutor}.
 */
public enum SensorGesture {
    BACK_DOUBLE_TAP(LineageSettings.System.BACK_TAP_DOUBLE_ACTION,
            R.string.config_backDoubleTapSensorType,
            R.integer.config_backDoubleTapSensorValue),
    BACK_TRIPLE_TAP(LineageSettings.System.BACK_TAP_TRIPLE_ACTION,
            R.string.config_backTripleTapSensorType,
            R.integer.config_backTripleTapSensorValue);

    private static final int ANY_VALUE = -1;

    private final String mSetting;
    private final int mSensorTypeRes;
    private final int mSensorValueRes;

    SensorGesture(String setting, int sensorTypeRes, int sensorValueRes) {
        mSetting = setting;
        mSensorTypeRes = sensorTypeRes;
        mSensorValueRes = sensorValueRes;
    }

    /**
     * @return the key of the action in {@link LineageSettings.System}
     */
    public String getSetting() {
        return mSetting;
    }

    /**
     * @return the wake-up sensor that detects the gesture, or null if the device has none
     */
    public Sensor getSensor(Context context) {
        return findWakeUpSensor(context, context.getResources().getString(mSensorTypeRes));
    }

    /**
     * @return whether an event of the sensor with the given first value is this gesture
     */
    public boolean matches(Context context, float value) {
        final int expected = context.getResources().getInteger(mSensorValueRes);
        return expected == ANY_VALUE || Math.round(value) == expected;
    }

    public static boolean isAnySupported(Context context) {
        for (SensorGesture gesture : values()) {
            if (gesture.getSensor(context) != null) {
                return true;
            }
        }
        return false;
    }

    /**
     * @return the wake-up sensor with the given string type, or null if there is none
     */
    public static Sensor findWakeUpSensor(Context context, String type) {
        final SensorManager sensorManager = context.getSystemService(SensorManager.class);
        if (TextUtils.isEmpty(type) || sensorManager == null) {
            return null;
        }
        for (Sensor sensor : sensorManager.getSensorList(Sensor.TYPE_ALL)) {
            if (sensor.isWakeUpSensor() && type.equals(sensor.getStringType())) {
                return sensor;
            }
        }
        return null;
    }
}
