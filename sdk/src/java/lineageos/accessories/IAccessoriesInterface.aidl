/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package lineageos.accessories;

import lineageos.accessories.IAccessory;
import lineageos.accessories.IAccessoriesCallback;

/**
 * An interface for managing accessories.
 */
interface IAccessoriesInterface {
    /**
     * Get the current list of accessories.
     *
     * @return The current list of accessories
     */
    IAccessory[] getAccessories();

    /**
     * Set the callback that will receive accessory events.
     *
     * The callback will also receive all accessories through the
     * IAccessoriesCallback.onAccessoryAdded method as soon as the callback is registered.
     *
     * @param callback The callback to register. If a previous callback was set, it will be
     *                 replaced. Can be null to remove the callback
     */
    //oneway void setCallback(@nullable IAccessoriesCallback callback);

    /**
     * Framework-only methods: Start
     */

    /**
     * Register a callback that will receive accessory events.
     *
     * The callback will also receive all accessories through the
     * IAccessoriesCallback.onAccessoryAdded method as soon as the callback is registered.
     *
     * @param callback The callback to register
     */
    oneway void registerCallback(IAccessoriesCallback callback);

    /**
     * Unregister a callback.
     *
     * @param callback The callback to unregister
     */
    oneway void unregisterCallback(IAccessoriesCallback callback);
}
