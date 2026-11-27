/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package lineageos.accessories;

import lineageos.accessories.PairingStatus;

/**
 * Callback for the automatic Bluetooth pairing status of an accessory.
 *
 * Only relevant for accessories reporting a Bluetooth data link, which get paired automatically
 * once they're charging and enabled, e.g. an active pen attached to the device. Registered with
 * IAccessory.registerPairingCallback.
 */
oneway interface IAccessoryPairingCallback {
    /**
     * Called when the pairing status of the accessory changes.
     *
     * Also called with the current status as soon as the callback is registered.
     *
     * @param status The updated pairing status
     */
    void onPairingStatusUpdated(PairingStatus status);
}
