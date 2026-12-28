/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.platform.internal.camera.motor;

import android.content.Context;
import android.os.Handler;

import org.lineageos.platform.internal.LineageBaseFeature;

public abstract class LineageCameraMotorFeature extends LineageBaseFeature {
    public LineageCameraMotorFeature(Context context, Handler handler) {
        super(context, handler);
    }

    public abstract boolean isSupported();
}
