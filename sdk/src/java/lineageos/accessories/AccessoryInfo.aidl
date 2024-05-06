/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package lineageos.accessories;

import lineageos.accessories.AccessoryStatus;
import lineageos.accessories.AccessoryType;
import lineageos.accessories.BatteryInfo;
import lineageos.accessories.DataLinkInfo;

/**
 * Information about an accessory.
 */
parcelable AccessoryInfo {
    /**
     * The unique identifier for this accessory.
     *
     * This ID must be unique and stable across reboots, since it will be used to also store user
     * preferences regarding the accessory.
     *
     * It might be a good idea to namespace the ID with the following format, all lowercase:
     * <accessory type>:<connection protocol>[:<protocol unique identifier(s)>]
     *
     * For example, a USB keyboard might use the following ID: "keyboard:usb:1234:5678"
     * An active pen connected to the device using an internal port could use: "pen:internal:1"
     */
    String id;

    /**
     * The type of the device.
     */
    AccessoryType type;

    /**
     * Whether the accessory can be enabled or disabled while connected.
     * If true, IAccessory.setEnabled must be implemented.
     */
    boolean supportsToggling;

    /**
     * The current accessory status.
     */
    AccessoryStatus status;

    /**
     * A user friendly name for the accessory.
     */
    String displayName;

    /**
     * The firmware version of the accessory, null if not known.
     */
    @nullable String firmwareVersion;

    /**
     * The current battery information of the accessory, null if not known.
     */
    @nullable BatteryInfo batteryInfo;
}
