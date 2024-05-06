/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package lineageos.accessories;

import lineageos.accessories.AccessoryInfo;
import lineageos.accessories.AccessoryStatus;
import lineageos.accessories.BatteryInfo;
import lineageos.accessories.DataLinkStatus;
import lineageos.accessories.IAccessoryCallback;
import lineageos.accessories.IAccessoryPairingCallback;

/**
 * Interface for interacting with an accessory.
 */
interface IAccessory {
    /**
     * Get the accessory information.
     *
     * @return The accessory information
     */
    AccessoryInfo getAccessoryInfo();

    /**
     * Set the callback to receive accessory status updates.
     *
     * The callback will also receive all accessory information through the available methods as
     * soon as the callback is registered.
     *
     * @param callback The callback to register. If a previous callback was set, it will be
     *                 replaced. Can be null to remove the callback
     */
    //oneway void setCallback(@nullable IAccessoryCallback callback);

    /**
     * Set the status of the data link connection.
     *
     * The framework will keep the vendor implementation updated about whether it's connected or
     * not, and some information that the implementation may use.
     *
     * @param dataLinkStatus The data link status, null if not connected through a data link
     */
    //oneway void setDataLinkStatus(in @nullable DataLinkStatus dataLinkStatus);

    /**
     * Set the accessory enabled state.
     *
     * @param enabled True to enable the accessory, false to disable it
     * @throw EX_UNSUPPORTED_OPERATION if either the accessory or the current state does not support
     *        toggling
     * @see AccessoryInfo.supportsToggling
     */
    void setEnabled(boolean enabled);

    /**
     * Framework-only methods: Start
     */

    /**
     * Register a callback to receive accessory status updates.
     *
     * The callback will also receive all accessory information through the available methods as
     * soon as the callback is registered.
     *
     * @param callback The callback to register
     */
    oneway void registerCallback(IAccessoryCallback callback);

    /**
     * Unregister a callback.
     *
     * @param callback The callback to unregister
     */
    oneway void unregisterCallback(IAccessoryCallback callback);

    /**
     * Register a callback that will receive the status of the automatic Bluetooth pairing.
     *
     * The callback will also receive the current pairing status as soon as it is registered.
     *
     * @param callback The callback to register
     */
    oneway void registerPairingCallback(IAccessoryPairingCallback callback);

    /**
     * Unregister a pairing callback.
     *
     * @param callback The callback to unregister
     */
    oneway void unregisterPairingCallback(IAccessoryPairingCallback callback);

    /**
     * Try to pair the accessory again after PairingStatus.FAILED, resetting the attempts count.
     */
    void retryPairing();
}
