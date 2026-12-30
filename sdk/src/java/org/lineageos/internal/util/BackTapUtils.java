/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.internal.util;

import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorManager;
import android.text.TextUtils;

import org.lineageos.platform.internal.R;

public class BackTapUtils {

    /**
     * @return the wake-up sensor that detects double taps, or null if the device has none
     */
    public static Sensor getDoubleTapSensor(Context context) {
        return findWakeUpSensor(context,
                context.getResources().getString(R.string.config_backDoubleTapSensorType));
    }

    /**
     * @return the wake-up sensor that detects triple taps, or null if the device has none
     */
    public static Sensor getTripleTapSensor(Context context) {
        return findWakeUpSensor(context,
                context.getResources().getString(R.string.config_backTripleTapSensorType));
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

    public static boolean isSupported(Context context) {
        return getDoubleTapSensor(context) != null || getTripleTapSensor(context) != null;
    }
}
