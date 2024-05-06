/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package lineageos.accessories;

import lineageos.accessories.BatteryInfo;

/**
 * Information regarding the data link managed by the framework.
 *
 * The vendor implementation has the final word on what is the correct data to display.
 */
parcelable DataLinkStatus {
    /**
     * A user friendly name for the accessory, usually a specific name specified by the user or the
     * name reported by the device.
     */
    @nullable String displayName;

    /**
     * The current battery information reported by the data link.
     */
    @nullable BatteryInfo batteryInfo;

    /**
     * The firmware version of the accessory, if known.
     */
    @nullable String firmwareVersion;
}
