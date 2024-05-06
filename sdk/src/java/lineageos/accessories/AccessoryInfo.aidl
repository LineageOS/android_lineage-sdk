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
     * The information of the data link. The framework will associate this data link with the
     * accessory, and will report back to the vendor implementation the connection status and some
     * information derived from the protocol.
     *
     * The framework will not initiate a connection just by defining this field,
     * IAccessoryCallback.onRequestDataLinkConnection must be called to do that.
     *
     * Setting this to null will remove the association between the accessory and the data link.
     */
    @nullable DataLinkInfo dataLinkInfo;

    /**
     * A user friendly name for the accessory.
     */
    String displayName;

    /**
     * The current battery information of the accessory, null if not known.
     */
    @nullable BatteryInfo batteryInfo;

    /**
     * The firmware version of the accessory, null if not known.
     */
    @nullable String firmwareVersion;
}
