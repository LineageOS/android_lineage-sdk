/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.platform.internal.accessories;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Binder;
import android.os.Environment;
import android.os.Handler;
import android.os.RemoteException;
import android.util.Log;

import lineageos.accessories.AccessoryInfo;
import lineageos.accessories.IAccessoriesCallback;
import lineageos.accessories.IAccessory;

import org.lineageos.platform.internal.common.CallbacksManager;
import org.lineageos.platform.internal.common.VendorInterfaceManager;

import java.io.File;
import java.io.PrintWriter;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public class AccessoriesController extends LineageAccessoriesFeature {
    private static final String TAG = "AccessoriesController";

    // Accessories service
    private final VendorInterfaceManager<vendor.lineage.accessories.IAccessories> mService;

    // Accessories
    private final Map<String, Accessory> mIdToAccessories = new ConcurrentHashMap<>();
    private final Object mAccessoriesLock = new Object();

    // Accessory ID -> whether the user enabled it, restored once it gets added. Accessories get
    // added before the user unlocks the device, so keep it out of credential encrypted storage.
    private final SharedPreferences mEnabledPrefs;

    // Vendor accessories callback
    private final vendor.lineage.accessories.IAccessoriesCallback mAccessoriesCallback =
            new vendor.lineage.accessories.IAccessoriesCallback.Stub() {
        @Override
        public void onAccessoryAdded(vendor.lineage.accessories.IAccessory accessory) {
            if (accessory != null) {
                mHandler.post(() -> addAccessory(accessory));
            }
        }

        @Override
        public void onAccessoryRemoved(vendor.lineage.accessories.IAccessory accessory) {
            if (accessory != null) {
                mHandler.post(() -> removeAccessory(accessory));
            }
        }

        @Override
        public int getInterfaceVersion() {
            return VERSION;
        }

        @Override
        public String getInterfaceHash() {
            return HASH;
        }
    };

    // Callbacks
    private final CallbacksManager<IAccessoriesCallback> mCallbacks =
            new CallbacksManager<>(CallbacksManager.FROZEN_CALLEE_POLICY_ENQUEUE_ALL);

    // Bluetooth pairing
    private final AccessoryBluetoothPairer mBluetoothPairer;

    // Bluetooth battery level
    private final AccessoryBluetoothBattery mBluetoothBattery;
    private final AccessoryBluetoothName mBluetoothName;

    // Bluetooth firmware version
    private final AccessoryBluetoothFirmwareVersion mBluetoothFirmwareVersion;

    // Data link state
    private final AccessoryDataLink mDataLink;

    public AccessoriesController(Context context, Handler handler) {
        super(context, handler);

        mEnabledPrefs = context.createDeviceProtectedStorageContext().getSharedPreferences(
                new File(Environment.getDataSystemDirectory(), "accessories.xml"),
                Context.MODE_PRIVATE);

        mService = new VendorInterfaceManager<>(
                vendor.lineage.accessories.IAccessories.DESCRIPTOR + "/default",
                vendor.lineage.accessories.IAccessories.Stub.class,
                service -> {
                    // Register the callback, this will also populate accessories
                    try {
                        service.setCallback(mAccessoriesCallback);
                    } catch (RemoteException e) {
                        Log.e(TAG, "Failed to set the accessories callback", e);
                    }
                },
                this::removeAllAccessories);

        mBluetoothPairer = new AccessoryBluetoothPairer(context, handler,
                this::onPairingStatusChanged);
        mBluetoothBattery = new AccessoryBluetoothBattery(context, handler);
        mBluetoothName = new AccessoryBluetoothName(context, handler);
        mBluetoothFirmwareVersion = new AccessoryBluetoothFirmwareVersion(context, handler);
        mDataLink = new AccessoryDataLink(context, handler);
    }

    @Override
    public boolean isSupported() {
        return mService.isDeclared();
    }

    @Override
    public void onStart() {
        mBluetoothPairer.start();
        mBluetoothBattery.start();
        mBluetoothName.start();
        mBluetoothFirmwareVersion.start();
        mDataLink.start();
        mService.start();
    }

    @Override
    protected void onSettingsChanged(Uri uri) {
        // Do nothing
    }

    @Override
    public void dump(PrintWriter pw) {
        pw.println();
        pw.println("AccessoriesController configuration:");
        pw.println("isSupported: " + isSupported());
        pw.println("Accessories:");
        for (Accessory accessory : mIdToAccessories.values()) {
            accessory.dump(pw);
        }
        pw.println("Enabled states: " + mEnabledPrefs.getAll());
        mBluetoothPairer.dump(pw);
        mBluetoothBattery.dump(pw);
        mBluetoothName.dump(pw);
        mBluetoothFirmwareVersion.dump(pw);
        mDataLink.dump(pw);
    }

    public IAccessory[] getAccessories() {
        return mIdToAccessories.values().stream()
                .map(Accessory::asInterface)
                .toArray(IAccessory[]::new);
    }

    public void registerCallback(IAccessoriesCallback callback) {
        mCallbacks.registerCallback(callback);

        // Pass to the callback the current accessories
        for (Accessory accessory : mIdToAccessories.values()) {
            try {
                callback.onAccessoryAdded(accessory.asInterface());
            } catch (RemoteException e) {
                Log.w(TAG, "Failed to notify " + callback, e);
            }
        }
    }

    public void unregisterCallback(IAccessoriesCallback callback) {
        mCallbacks.unregisterCallback(callback);
    }

    private void addAccessory(vendor.lineage.accessories.IAccessory accessoryInterface) {
        synchronized (mAccessoriesLock) {
            Binder.allowBlocking(accessoryInterface.asBinder());

            vendor.lineage.accessories.AccessoryInfo accessoryInfo;
            String accessoryId;
            Accessory accessory;
            try {
                accessoryInfo = accessoryInterface.getAccessoryInfo();
                accessoryId = accessoryInfo.id;

                if (mIdToAccessories.containsKey(accessoryId)) {
                    Log.w(TAG, "Adding already present accessory, assuming same interface");
                    return;
                }

                accessory = Accessory.from(accessoryInterface,
                        (updated, info) -> mHandler.post(
                                () -> onAccessoryInfoUpdated(accessoryId, updated, info)),
                        requested -> mHandler.post(
                                () -> onRequestDataLinkConnection(accessoryId, requested)),
                        retried -> mHandler.post(() -> onRetryPairing(accessoryId, retried)),
                        (toggled, enabled) -> mHandler.post(
                                () -> onSetEnabled(accessoryId, toggled, enabled)));
            } catch (RemoteException e) {
                Log.e(TAG, "Failed to add accessory", e);
                return;
            }

            mIdToAccessories.put(accessoryId, accessory);

            // Restore the last enabled state of the accessory if available
            if (accessoryInfo.supportsToggling && mEnabledPrefs.contains(accessoryId)) {
                boolean enabled = mEnabledPrefs.getBoolean(accessoryId, true);
                try {
                    accessoryInterface.setEnabled(enabled);
                } catch (RemoteException | RuntimeException e) {
                    Log.e(TAG, "Failed to restore the enabled state of " + accessoryId, e);
                }
            }

            mCallbacks.forEachCallback(callback ->
                    callback.onAccessoryAdded(accessory.asInterface()));
        }
    }

    private void removeAccessory(vendor.lineage.accessories.IAccessory accessoryInterface) {
        synchronized (mAccessoriesLock) {
            Binder.allowBlocking(accessoryInterface.asBinder());

            String accessoryId;
            try {
                accessoryId = accessoryInterface.getAccessoryInfo().id;
            } catch (RemoteException e) {
                Log.e(TAG, "Failed to remove accessory", e);
                return;
            }

            Accessory accessory = mIdToAccessories.get(accessoryId);
            if (accessory == null) {
                Log.w(TAG, "Removing non present accessory");
                return;
            }

            mCallbacks.forEachCallback(callback ->
                    callback.onAccessoryRemoved(accessory.asInterface()));

            mIdToAccessories.remove(accessoryId);

            mHandler.post(() -> {
                mBluetoothPairer.onAccessoryRemoved(accessoryId);
                mBluetoothBattery.onAccessoryRemoved(accessoryId);
                mBluetoothName.onAccessoryRemoved(accessoryId);
                mBluetoothFirmwareVersion.onAccessoryRemoved(accessoryId);
                mDataLink.onAccessoryRemoved(accessoryId);
            });
        }
    }

    private void removeAllAccessories() {
        synchronized (mAccessoriesLock) {
            for (Accessory accessory : mIdToAccessories.values()) {
                mCallbacks.forEachCallback(callback ->
                        callback.onAccessoryRemoved(accessory.asInterface()));
            }

            mIdToAccessories.clear();

            mHandler.post(() -> {
                mBluetoothPairer.onAllAccessoriesRemoved();
                mBluetoothBattery.onAllAccessoriesRemoved();
                mBluetoothName.onAllAccessoriesRemoved();
                mBluetoothFirmwareVersion.onAllAccessoriesRemoved();
                mDataLink.onAllAccessoriesRemoved();
            });
        }
    }

    // Called on the handler thread
    private void onAccessoryInfoUpdated(String accessoryId, Accessory accessory,
            AccessoryInfo accessoryInfo) {
        // Ignore late updates from removed accessories
        if (mIdToAccessories.get(accessoryId) != accessory) {
            return;
        }

        mBluetoothPairer.onAccessoryInfoUpdated(accessoryId, accessoryInfo);
        mBluetoothBattery.onAccessoryInfoUpdated(accessoryId, accessory, accessoryInfo);
        mBluetoothName.onAccessoryInfoUpdated(accessoryId, accessory, accessoryInfo);
        mBluetoothFirmwareVersion.onAccessoryInfoUpdated(accessoryId, accessory, accessoryInfo);
        mDataLink.onAccessoryInfoUpdated(accessoryId, accessory, accessoryInfo);
    }

    // Called on the handler thread
    private void onRequestDataLinkConnection(String accessoryId, Accessory accessory) {
        // Ignore late updates from removed accessories
        if (mIdToAccessories.get(accessoryId) != accessory) {
            return;
        }

        mBluetoothPairer.onRequestDataLinkConnection(accessoryId);
    }

    // Called on the handler thread
    private void onSetEnabled(String accessoryId, Accessory accessory, boolean enabled) {
        if (mIdToAccessories.get(accessoryId) != accessory) {
            return;
        }

        mEnabledPrefs.edit().putBoolean(accessoryId, enabled).apply();
    }

    // Called on the handler thread
    private void onRetryPairing(String accessoryId, Accessory accessory) {
        if (mIdToAccessories.get(accessoryId) != accessory) {
            return;
        }

        mBluetoothPairer.onRetryRequested(accessoryId);
    }

    // Called on the handler thread
    private void onPairingStatusChanged(String accessoryId, byte status) {
        Accessory accessory = mIdToAccessories.get(accessoryId);
        if (accessory != null) {
            accessory.setPairingStatus(status);
        }
    }
}
