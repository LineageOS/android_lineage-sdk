/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.platform.internal.accessories;

import android.bluetooth.BluetoothAdapter;
import android.text.TextUtils;
import android.util.Log;

import lineageos.accessories.AccessoryInfo;
import lineageos.accessories.DataLinkInfo;
import lineageos.accessories.DataLinkType;

import java.util.Locale;

public class DataLinkUtils {
    private static final String LOG_TAG = "DataLinkUtils";

    /**
     * @see #getBluetoothLeAddress(DataLinkInfo)
     */
    static String getBluetoothLeAddress(AccessoryInfo accessoryInfo) {
        if (accessoryInfo == null) {
            return null;
        }

        return getBluetoothLeAddress(accessoryInfo.dataLinkInfo);
    }

    static String getUsbAddress(AccessoryInfo accessoryInfo) {
        if (accessoryInfo == null) {
            return null;
        }

        return getUsbAddress(accessoryInfo.dataLinkInfo);
    }

    /**
     * Returns the Bluetooth LE address of the accessory if the data link is a Bluetooth LE data
     * link.
     *
     * The Bluetooth address is returned in a format accepted by BluetoothAdapter.
     * If the data link is not a Bluetooth LE data link, or if the address is invalid, null is
     * returned.
     *
     * @param dataLinkInfo The data link info
     * @return The validated Bluetooth LE address in uppercase format, or null if the data link is
     *         not a Bluetooth LE data link or if the address is invalid
     */
    static String getBluetoothLeAddress(DataLinkInfo dataLinkInfo) {
        if (dataLinkInfo == null) {
            return null;
        }

        if (dataLinkInfo.type != DataLinkType.BLUETOOTH_LE) {
            return null;
        }

        String address = validateBluetoothAddress(dataLinkInfo.id);
        if (address == null) {
            Log.e(LOG_TAG, "Invalid Bluetooth LE address: " + dataLinkInfo.id);
        }

        return address;
    }

    /**
     * Validates the USB address and returns it in uppercase format if valid.
     * Returns null if the address is invalid.
     *
     * The USB address is returned in a format accepted by UsbManager.
     * If the data link is not a USB data link, or if the address is invalid, null is
     * returned.
     *
     * @param address The USB address to validate
     * @return The validated USB address in uppercase format, or null if invalid
     */
    static String getUsbAddress(DataLinkInfo dataLinkInfo) {
        if (dataLinkInfo == null) {
            return null;
        }

        if (dataLinkInfo.type != DataLinkType.USB) {
            return null;
        }

        String address = validateUsbAddress(dataLinkInfo.id);
        if (address == null) {
            Log.e(LOG_TAG, "Invalid USB address: " + dataLinkInfo.id);
        }

        return address;
    }

    /**
     * Validates the Bluetooth address and returns it in uppercase format if valid.
     * Returns null if the address is invalid.
     *
     * @param address The Bluetooth address to validate
     * @return The validated Bluetooth address in uppercase format, or null if invalid
     */
    private static String validateBluetoothAddress(String address) {
        if (TextUtils.isEmpty(address)) {
            return null;
        }

        String upperCaseAddress = address.toUpperCase(Locale.ROOT);
        if (!BluetoothAdapter.checkBluetoothAddress(upperCaseAddress)) {
            return null;
        }

        return upperCaseAddress;
    }

    /**
     * Validates the USB address and returns it in uppercase format if valid.
     * Returns null if the address is invalid.
     *
     * @param address The USB address to validate
     * @return The validated USB address in uppercase format, or null if invalid
     */
    private static String validateUsbAddress(String address) {
        if (TextUtils.isEmpty(address)) {
            return null;
        }

        String upperCaseAddress = address.toUpperCase(Locale.ROOT);
        if (!upperCaseAddress.matches("^[0-9A-F]{4}:[0-9A-F]{4}$")) {
            return null;
        }

        return upperCaseAddress;
    }
}
