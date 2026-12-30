/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.internal.util;

import android.content.Context;
import android.content.res.Resources;
import android.hardware.Sensor;
import android.hardware.SensorManager;
import android.text.TextUtils;
import android.util.Log;

import org.lineageos.platform.internal.R;

import java.util.ArrayList;
import java.util.List;

/**
 * Gesture that is detected by a sensor and runs an action from {@link GestureActionExecutor}.
 */
public class SensorGesture {

    private static final String TAG = "SensorGesture";

    private static final String SETTING_PREFIX = "sensor_gesture_";
    private static final int ANY_VALUE = -1;

    private final String mName;
    private final Sensor mSensor;
    private final int mValue;

    private SensorGesture(String name, Sensor sensor, int value) {
        mName = name;
        mSensor = sensor;
        mValue = value;
    }

    public String getName() {
        return mName;
    }

    /**
     * @return the key of the action in {@link lineageos.providers.LineageSettings.Secure}
     */
    public String getSetting() {
        return SETTING_PREFIX + mName;
    }

    public Sensor getSensor() {
        return mSensor;
    }

    /**
     * @return whether an event of the sensor with the given first value is this gesture
     */
    public boolean matches(float value) {
        return mValue == ANY_VALUE || Math.round(value) == mValue;
    }

    /**
     * @return the configured gestures whose sensor exists on the device
     */
    public static List<SensorGesture> getSupported(Context context) {
        final Resources res = context.getResources();
        final String[] names = res.getStringArray(R.array.config_sensorGestureNames);
        final String[] types = res.getStringArray(R.array.config_sensorGestureTypes);
        final int[] values = res.getIntArray(R.array.config_sensorGestureValues);

        final List<SensorGesture> gestures = new ArrayList<>();
        if (names.length != types.length || names.length != values.length) {
            Log.e(TAG, "The sensor gesture configs must have the same length");
            return gestures;
        }

        for (int i = 0; i < names.length; i++) {
            final Sensor sensor = findWakeUpSensor(context, types[i]);
            if (sensor != null) {
                gestures.add(new SensorGesture(names[i], sensor, values[i]));
            }
        }
        return gestures;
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
