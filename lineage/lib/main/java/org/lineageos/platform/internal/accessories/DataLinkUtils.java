/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.platform.internal.accessories;

import android.text.TextUtils;

import lineageos.accessories.DataLinkInfo;
import lineageos.accessories.DataLinkType;

public class DataLinkUtils {
    /**
     * Returns the Bluetooth address of the accessory if the data link is a Bluetooth LE data link.
     *
     * @param dataLinkInfo The data link info
     * @return The Bluetooth address of the accessory, or null if the data link is not a Bluetooth
     *         LE data link
     */
    static String getBluetoothLeAddress(DataLinkInfo dataLinkInfo) {
        if (dataLinkInfo == null || dataLinkInfo.type != DataLinkType.BLUETOOTH_LE
                || TextUtils.isEmpty(dataLinkInfo.id)) {
            return null;
        }

        return dataLinkInfo.id;
    }
}
