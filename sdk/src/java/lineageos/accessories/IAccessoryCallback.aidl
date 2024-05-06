/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package lineageos.accessories;

import lineageos.accessories.AccessoryInfo;
import lineageos.accessories.DataLinkInfo;

/**
 * Callback for accessory information updates.
 */
oneway interface IAccessoryCallback {
    /**
     * Called when the accessory's information is updated.
     *
     * @param accessoryInfo The updated information of the device
     */
    void onAccessoryInfoUpdated(in AccessoryInfo accessoryInfo);

    /**
     * Called when an attempt to connect to the device via the provided data link should be made.
     *
     * @param dataLinkInfo The information of the data link that should be attempted, null to remove
     *                     the association between the data link and the accessory. At that point
     *                     the framework is free to do whatever
     */
    void onRequestDataLinkConnection(in @nullable DataLinkInfo dataLinkInfo);
}
