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
     * The implementation must provide valid data link information in the accessory information
     * before calling this method.
     */
    //void onRequestDataLinkConnection();
}
