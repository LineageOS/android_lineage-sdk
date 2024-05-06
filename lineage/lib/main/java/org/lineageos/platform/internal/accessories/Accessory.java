/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.platform.internal.accessories;

import android.os.RemoteException;
import android.text.TextUtils;
import android.util.Log;

import lineageos.accessories.AccessoryInfo;
import lineageos.accessories.AccessoryStatus;
import lineageos.accessories.AccessoryType;
import lineageos.accessories.BatteryInfo;
import lineageos.accessories.BatteryStatus;
import lineageos.accessories.DataLinkInfo;
import lineageos.accessories.DataLinkStatus;
import lineageos.accessories.DataLinkType;
import lineageos.accessories.IAccessory;
import lineageos.accessories.IAccessoryCallback;
import lineageos.accessories.IAccessoryPairingCallback;
import lineageos.accessories.PairingStatus;

import org.lineageos.platform.internal.common.CallbacksManager;
import org.lineageos.platform.internal.common.Dumpable;

import java.io.PrintWriter;
import java.util.Objects;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * vendor.lineage.accessories.IAccessory <-> lineageos.accessories.IAccessory
 */
public class Accessory implements Dumpable {
    private static final String TAG = "Accessory";

    // Vendor interface
    private final vendor.lineage.accessories.IAccessory mAccessoryInterface;

    // Callbacks
    private final BiConsumer<Accessory, DataLinkInfo> mOnRequestDataLinkConnection;
    private final Consumer<Accessory> mOnRetryPairing;
    private final BiConsumer<Accessory, Boolean> mOnSetEnabled;

    // Vendor data
    private volatile AccessoryInfo mAccessoryInfo;
    private volatile DataLinkInfo mDataLinkInfo;

    // Data link information
    private final Object mInfoLock = new Object();
    private volatile byte mPairingStatus = PairingStatus.IDLE;
    private volatile Boolean mDataLinkConnected;
    private volatile String mDataLinkDisplayName;
    private volatile String mDataLinkFirmwareVersion;
    private volatile BatteryInfo mDataLinkBatteryInfo;

    // Callbacks
    private final CallbacksManager<IAccessoryCallback> mCallbacks =
            new CallbacksManager<>(CallbacksManager.FROZEN_CALLEE_POLICY_ENQUEUE_MOST_RECENT);
    private final CallbacksManager<IAccessoryPairingCallback> mPairingCallbacks =
            new CallbacksManager<>(CallbacksManager.FROZEN_CALLEE_POLICY_ENQUEUE_MOST_RECENT);

    // Vendor accessory callback
    private final vendor.lineage.accessories.IAccessoryCallback mAccessoryCallback =
            new vendor.lineage.accessories.IAccessoryCallback.Stub() {
        @Override
        public void onAccessoryInfoUpdated(
                vendor.lineage.accessories.AccessoryInfo accessoryInfo) {
            if (accessoryInfo == null) {
                throw new IllegalArgumentException(
                        "Received null AccessoryInfo, this shouldn't happen");
            }

            AccessoryInfo info;
            synchronized (mInfoLock) {
                info = toFwk(accessoryInfo);
                mAccessoryInfo = info;
            }

            // Notify the callbacks
            mCallbacks.forEachCallback(callback -> callback.onAccessoryInfoUpdated(info));
        }

        @Override
        public void onRequestDataLinkConnection(
                vendor.lineage.accessories.DataLinkInfo dataLinkInfo) {
            DataLinkInfo info;
            synchronized (mInfoLock) {
                info = toFwk(dataLinkInfo);
                mDataLinkInfo = info;
            }

            // Notify the callbacks
            mCallbacks.forEachCallback(callback ->
                    callback.onRequestDataLinkConnection(info));

            mOnRequestDataLinkConnection.accept(Accessory.this, info);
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

    // Framework service implementation
    // RemoteExceptions can't be sent to the clients, if the HAL died fall back to the last known
    // data, so that clients can still identify the accessory when it gets removed
    private final IAccessory.Stub mService = new IAccessory.Stub() {
        @Override
        public AccessoryInfo getAccessoryInfo() {
            try {
                return toFwk(mAccessoryInterface.getAccessoryInfo());
            } catch (RemoteException e) {
                throw new IllegalStateException("Accessory is not available", e);
            }
        }

        @Override
        public void setEnabled(boolean enabled) {
            try {
                mAccessoryInterface.setEnabled(enabled);
            } catch (RemoteException e) {
                throw new IllegalStateException("Accessory is not available", e);
            }
            mOnSetEnabled.accept(Accessory.this, enabled);
        }

        @Override
        public void registerCallback(IAccessoryCallback callback) throws RemoteException {
            mCallbacks.registerCallback(callback);

            // Pass the current accessory info
            callback.onAccessoryInfoUpdated(mAccessoryInfo);
            callback.onRequestDataLinkConnection(mDataLinkInfo);
        }

        @Override
        public void unregisterCallback(IAccessoryCallback callback) {
            mCallbacks.unregisterCallback(callback);
        }

        @Override
        public void registerPairingCallback(IAccessoryPairingCallback callback)
                throws RemoteException {
            mPairingCallbacks.registerCallback(callback);
            callback.onPairingStatusUpdated(mPairingStatus);
        }

        @Override
        public void unregisterPairingCallback(IAccessoryPairingCallback callback) {
            mPairingCallbacks.unregisterCallback(callback);
        }

        @Override
        public void retryPairing() {
            mOnRetryPairing.accept(Accessory.this);
        }
    };

    private Accessory(vendor.lineage.accessories.IAccessory accessoryInterface,
            BiConsumer<Accessory, DataLinkInfo> onRequestDataLinkConnection,
            Consumer<Accessory> onRetryPairing,
            BiConsumer<Accessory, Boolean> onSetEnabled) throws RemoteException {
        mAccessoryInterface = accessoryInterface;
        mOnRequestDataLinkConnection = onRequestDataLinkConnection;
        mOnRetryPairing = onRetryPairing;
        mOnSetEnabled = onSetEnabled;

        // Set the callback, this will also populate the accessory data
        mAccessoryInterface.setCallback(mAccessoryCallback);
    }

    /**
     * @param accessoryInterface The vendor accessory
     * @param onRequestDataLinkConnection Called on the binder thread when a client requests a data
     *                                    link connection
     * @param onRetryPairing Called on the binder thread when a client asks to retry pairing
     * @param onSetEnabled Called on the binder thread once a client enabled or disabled the
     *                     accessory
     */
    public static Accessory from(vendor.lineage.accessories.IAccessory accessoryInterface,
            BiConsumer<Accessory, DataLinkInfo> onRequestDataLinkConnection,
            Consumer<Accessory> onRetryPairing,
            BiConsumer<Accessory, Boolean> onSetEnabled) throws RemoteException {
        return new Accessory(accessoryInterface, onRequestDataLinkConnection,
                onRetryPairing, onSetEnabled);
    }

    public IAccessory asInterface() {
        return mService;
    }

    /**
     * Send the current data link status to the vendor.
     */
    public void updateDataLinkStatus() {
        DataLinkStatus status = null;
        if (mDataLinkConnected != null && mDataLinkConnected) {
            status = new DataLinkStatus();
            status.displayName = mDataLinkDisplayName;
            status.batteryInfo = mDataLinkBatteryInfo;
            status.firmwareVersion = mDataLinkFirmwareVersion;
        }

        try {
            mAccessoryInterface.setDataLinkStatus(toVnd(status));
        } catch (RemoteException e) {
            Log.w(TAG, "Failed to report the data link status", e);
        }
    }

    /**
     * @return The data link reported by the HAL, null if none
     */
    public DataLinkInfo getDataLinkInfo() {
        return mDataLinkInfo;
    }

    /**
     * Tells the HAL whether the data link of the accessory is connected, if it changed.
     */
    public void setDataLinkConnected(boolean connected) {
        Boolean current = mDataLinkConnected;
        if (current != null && current == connected) {
            return;
        }

        mDataLinkConnected = connected;

        updateDataLinkStatus();
    }

    /**
     * Sets the battery info from the level reported by the data link, for accessories
     * that don't support battery querying.
     */
    public void setDataLinkBatteryInfo(BatteryInfo batteryInfo) {
        synchronized (mInfoLock) {
            if (isSameBatteryInfo(batteryInfo, mDataLinkBatteryInfo)) {
                return;
            }
            mDataLinkBatteryInfo = batteryInfo;
        }

        updateDataLinkStatus();
    }

    /**
     * Sets the name known to the data link, which replaces the display name provided by the
     * HAL when not empty.
     */
    public void setDataLinkDisplayName(String displayName) {
        String newDisplayName = TextUtils.isEmpty(displayName) ? null : displayName;

        synchronized (mInfoLock) {
            if (Objects.equals(newDisplayName, mDataLinkDisplayName)) {
                return;
            }
            mDataLinkDisplayName = newDisplayName;
        }

        updateDataLinkStatus();
    }

    /**
     * Sets the firmware version read over the data link, which replaces the one provided by the HAL
     * when not empty.
     */
    public void setDataLinkFirmwareVersion(String firmwareVersion) {
        String newFirmwareVersion = TextUtils.isEmpty(firmwareVersion) ? null : firmwareVersion;

        synchronized (mInfoLock) {
            if (Objects.equals(newFirmwareVersion, mDataLinkFirmwareVersion)) {
                return;
            }
            mDataLinkFirmwareVersion = newFirmwareVersion;
        }

        updateDataLinkStatus();
    }

    public boolean hasDataLinkFirmwareVersion() {
        return mDataLinkFirmwareVersion != null;
    }

    public void setPairingStatus(byte status) {
        if (mPairingStatus == status) {
            return;
        }
        mPairingStatus = status;
        mPairingCallbacks.forEachCallback(callback -> callback.onPairingStatusUpdated(status));
    }

    public boolean isConnected() {
        return mAccessoryInfo != null && mAccessoryInfo.status != AccessoryStatus.DISCONNECTED;
    }

    public boolean isCharging() {
        AccessoryInfo info = mAccessoryInfo;
        return info != null
                && info.batteryInfo != null
                && info.batteryInfo.status == BatteryStatus.CHARGING;
    }

    public boolean isEnabled() {
        return mAccessoryInfo != null && mAccessoryInfo.status == AccessoryStatus.ENABLED;
    }

    @Override
    public void dump(PrintWriter pw) {
        AccessoryInfo info = mAccessoryInfo;
        if (info == null) {
            pw.println("Accessory (no info received yet):");
        } else {
            pw.println("Accessory " + info.id + ":");
            pw.println("  Type: " + info.type);
            pw.println("  Status: " + info.status);
            pw.println("  Display name: " + info.displayName);
            pw.println("  Firmware version: " + info.firmwareVersion);
            if (info.batteryInfo != null) {
                pw.println("  Battery: status " + info.batteryInfo.status
                        + ", level " + info.batteryInfo.levelPercentage);
            }
        }
        pw.println("  Pairing status: " + mPairingStatus);
        pw.println("  Data link connected: " + mDataLinkConnected);
        pw.println("  Data link display name: " + mDataLinkDisplayName);
        if (mDataLinkBatteryInfo != null) {
            pw.println("  Data link battery: status " + mDataLinkBatteryInfo.status
                    + ", level " + mDataLinkBatteryInfo.levelPercentage);
        }
        pw.println("  Data link firmware version: " + mDataLinkFirmwareVersion);
    }

    private static boolean isSameBatteryInfo(BatteryInfo a, BatteryInfo b) {
        if (a == null || b == null) {
            return a == b;
        }
        return a.status == b.status && a.levelPercentage == b.levelPercentage;
    }

    private static byte accessoryStatusToFwk(byte status) {
        switch (status) {
            case vendor.lineage.accessories.AccessoryStatus.DISCONNECTED:
                return AccessoryStatus.DISCONNECTED;
            case vendor.lineage.accessories.AccessoryStatus.DISABLED:
                return AccessoryStatus.DISABLED;
            case vendor.lineage.accessories.AccessoryStatus.ENABLED:
                return AccessoryStatus.ENABLED;
            default:
                throw new IllegalArgumentException("Unknown AccessoryStatus: " + status);
        }
    }

    private static byte accessoryTypeToFwk(byte type) {
        switch (type) {
            case vendor.lineage.accessories.AccessoryType.KEYBOARD:
                return AccessoryType.KEYBOARD;
            case vendor.lineage.accessories.AccessoryType.ACTIVE_PEN:
                return AccessoryType.ACTIVE_PEN;
            default:
                throw new IllegalArgumentException("Unknown AccessoryType: " + type);
        }
    }

    private static byte batteryStatusToFwk(byte status) {
        switch (status) {
            case vendor.lineage.accessories.BatteryStatus.UNKNOWN:
                return BatteryStatus.UNKNOWN;
            case vendor.lineage.accessories.BatteryStatus.CHARGING:
                return BatteryStatus.CHARGING;
            case vendor.lineage.accessories.BatteryStatus.DISCHARGING:
                return BatteryStatus.DISCHARGING;
            case vendor.lineage.accessories.BatteryStatus.NOT_CHARGING:
                return BatteryStatus.NOT_CHARGING;
            default:
                throw new IllegalArgumentException("Unknown BatteryStatus: " + status);
        }
    }

    private static byte batteryStatusToVnd(byte status) {
        switch (status) {
            case BatteryStatus.UNKNOWN:
                return vendor.lineage.accessories.BatteryStatus.UNKNOWN;
            case BatteryStatus.CHARGING:
                return vendor.lineage.accessories.BatteryStatus.CHARGING;
            case BatteryStatus.DISCHARGING:
                return vendor.lineage.accessories.BatteryStatus.DISCHARGING;
            case BatteryStatus.NOT_CHARGING:
                return vendor.lineage.accessories.BatteryStatus.NOT_CHARGING;
            default:
                throw new IllegalArgumentException("Unknown BatteryStatus: " + status);
        }
    }

    private static byte dataLinkTypeToFwk(byte type) {
        switch (type) {
            case vendor.lineage.accessories.DataLinkType.BLUETOOTH_LE:
                return DataLinkType.BLUETOOTH_LE;
            case vendor.lineage.accessories.DataLinkType.USB:
                return DataLinkType.USB;
            default:
                throw new IllegalArgumentException("Unknown DataLinkType: " + type);
        }
    }

    private static String dataLinkTypeToString(byte type) {
        switch (type) {
            case DataLinkType.BLUETOOTH_LE:
                return "bluetooth_le";
            case DataLinkType.USB:
                return "usb";
            default:
                return "unknown (" + type + ")";
        }
    }

    private static AccessoryInfo toFwk(vendor.lineage.accessories.AccessoryInfo info) {
        if (info == null) {
            return null;
        }

        AccessoryInfo fwk = new AccessoryInfo();
        fwk.id = info.id;
        fwk.type = accessoryTypeToFwk(info.type);
        fwk.supportsToggling = info.supportsToggling;
        fwk.status = accessoryStatusToFwk(info.status);
        fwk.displayName = info.displayName;
        fwk.firmwareVersion = info.firmwareVersion;
        fwk.batteryInfo = toFwk(info.batteryInfo);
        return fwk;
    }

    private static BatteryInfo toFwk(vendor.lineage.accessories.BatteryInfo info) {
        if (info == null) {
            return null;
        }

        BatteryInfo fwk = new BatteryInfo();
        fwk.status = batteryStatusToFwk(info.status);
        fwk.levelPercentage = info.levelPercentage;
        return fwk;
    }

    private static vendor.lineage.accessories.BatteryInfo toVnd(BatteryInfo info) {
        if (info == null) {
            return null;
        }

        vendor.lineage.accessories.BatteryInfo vnd = new vendor.lineage.accessories.BatteryInfo();
        vnd.status = batteryStatusToVnd(info.status);
        vnd.levelPercentage = info.levelPercentage;
        return vnd;
    }

    private static DataLinkInfo toFwk(vendor.lineage.accessories.DataLinkInfo info) {
        if (info == null) {
            return null;
        }

        DataLinkInfo fwk = new DataLinkInfo();
        fwk.type = dataLinkTypeToFwk(info.type);
        fwk.id = info.id;
        return fwk;
    }

    private static vendor.lineage.accessories.DataLinkStatus toVnd(DataLinkStatus status) {
        if (status == null) {
            return null;
        }

        vendor.lineage.accessories.DataLinkStatus vnd = new vendor.lineage.accessories.DataLinkStatus();
        vnd.displayName = status.displayName;
        vnd.batteryInfo = toVnd(status.batteryInfo);
        vnd.firmwareVersion = status.firmwareVersion;
        return vnd;
    }
}
