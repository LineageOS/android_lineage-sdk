/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package lineageos.accessories;

import lineageos.accessories.PairingStatus;

/**
 * Callback for the automatic pairing status of an accessory.
 *
 * Only relevant for accessories reporting data link information, which get paired once the vendor
 * implementation asks for it, e.g. an active pen attached to the device.
 *
 * Registered with IAccessory.registerPairingCallback.
 */
oneway interface IAccessoryPairingCallback {
    /**
     * Called when the pairing status of the accessory changes.
     * Also called with the current status as soon as the callback is registered.
     *
     * @param status The pairing status
     */
    void onPairingStatusUpdated(PairingStatus status);
}
