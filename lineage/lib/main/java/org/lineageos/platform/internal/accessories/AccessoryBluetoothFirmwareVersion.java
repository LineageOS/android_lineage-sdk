/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.platform.internal.accessories;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Handler;
import android.text.TextUtils;
import android.util.Log;

import lineageos.accessories.AccessoryInfo;

import org.lineageos.platform.internal.common.Dumpable;

import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Provides the firmware revision reported by the Device Information Service to the accessories
 * that have a Bluetooth data link, read whenever they connect.
 * All methods must be called from the handler thread.
 */
public class AccessoryBluetoothFirmwareVersion implements Dumpable {
    private static final String TAG = "AccessoryBluetoothFirmwareVersion";

    private static final UUID DEVICE_INFORMATION_SERVICE_UUID =
            UUID.fromString("0000180a-0000-1000-8000-00805f9b34fb");
    private static final UUID FIRMWARE_REVISION_STRING_UUID =
            UUID.fromString("00002a26-0000-1000-8000-00805f9b34fb");

    private final Context mContext;
    private final Handler mHandler;

    private static class Tracked {
        final Accessory accessory;
        final String address;

        Tracked(Accessory accessory, String address) {
            this.accessory = accessory;
            this.address = address;
        }
    }

    // Accessory ID -> tracked Bluetooth accessory
    private final Map<String, Tracked> mAccessories = new HashMap<>();
    // Accessory ID -> in-flight GATT connection
    private final Map<String, BluetoothGatt> mGatts = new HashMap<>();

    private final BroadcastReceiver mReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (BluetoothAdapter.ACTION_STATE_CHANGED.equals(intent.getAction())) {
                int state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE,
                        BluetoothAdapter.STATE_OFF);
                if (state == BluetoothAdapter.STATE_OFF) {
                    closeAllGatts();
                }
                return;
            }

            BluetoothDevice device =
                    intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice.class);
            if (device == null) {
                return;
            }

            for (Map.Entry<String, Tracked> entry : mAccessories.entrySet()) {
                if (entry.getValue().address.equalsIgnoreCase(device.getAddress())) {
                    read(entry.getKey(), device);
                }
            }
        }
    };

    public AccessoryBluetoothFirmwareVersion(Context context, Handler handler) {
        mContext = context;
        mHandler = handler;
    }

    public void start() {
        IntentFilter filter = new IntentFilter();
        filter.addAction(BluetoothAdapter.ACTION_STATE_CHANGED);
        filter.addAction(BluetoothDevice.ACTION_ACL_CONNECTED);
        mContext.registerReceiver(mReceiver, filter, null, mHandler, Context.RECEIVER_EXPORTED);
    }

    public void onAccessoryInfoUpdated(String id, Accessory accessory,
            AccessoryInfo accessoryInfo) {
        String address = DataLinkUtils.getBluetoothLeAddress(accessoryInfo);
        Tracked existing = mAccessories.get(id);

        if (address == null) {
            if (existing != null) {
                onAccessoryRemoved(id);
                accessory.setDataLinkFirmwareVersion(null);
            }
            return;
        }

        if (existing != null && Objects.equals(existing.address, address)) {
            return;
        }

        if (existing != null) {
            closeGatt(id);
            accessory.setDataLinkFirmwareVersion(null);
        }

        mAccessories.put(id, new Tracked(accessory, address));

        BluetoothDevice device = getRemoteDevice(address);
        if (device != null && device.isConnected()) {
            read(id, device);
        }
    }

    public void onAccessoryRemoved(String id) {
        mAccessories.remove(id);
        closeGatt(id);
    }

    public void onAllAccessoriesRemoved() {
        mAccessories.clear();
        closeAllGatts();
    }

    @Override
    public void dump(PrintWriter pw) {
        pw.println("AccessoryBluetoothFirmwareVersion:");
        for (Map.Entry<String, Tracked> entry : mAccessories.entrySet()) {
            pw.println("  " + entry.getKey() + ": " + entry.getValue().address);
        }
        pw.println("  Pending reads: " + mGatts.keySet());
    }

    private void read(String id, BluetoothDevice device) {
        if (mGatts.containsKey(id)) {
            return;
        }

        BluetoothGatt gatt = device.connectGatt(mContext, false, new BluetoothGattCallback() {
            @Override
            public void onConnectionStateChange(BluetoothGatt gatt, int status, int newState) {
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    Log.w(TAG, "GATT connection to " + id + " failed: " + status);
                    closeGatt(id, gatt);
                } else if (newState == BluetoothProfile.STATE_CONNECTED) {
                    if (!gatt.discoverServices()) {
                        closeGatt(id, gatt);
                    }
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    closeGatt(id, gatt);
                }
            }

            @Override
            public void onServicesDiscovered(BluetoothGatt gatt, int status) {
                BluetoothGattService service = status == BluetoothGatt.GATT_SUCCESS
                        ? gatt.getService(DEVICE_INFORMATION_SERVICE_UUID) : null;
                BluetoothGattCharacteristic characteristic = service != null
                        ? service.getCharacteristic(FIRMWARE_REVISION_STRING_UUID) : null;
                if (characteristic == null || !gatt.readCharacteristic(characteristic)) {
                    Log.w(TAG, "Failed to read the firmware revision of " + id);
                    closeGatt(id, gatt);
                }
            }

            @Override
            public void onCharacteristicRead(BluetoothGatt gatt,
                    BluetoothGattCharacteristic characteristic, byte[] value, int status) {
                if (mGatts.get(id) == gatt
                        && status == BluetoothGatt.GATT_SUCCESS
                        && FIRMWARE_REVISION_STRING_UUID.equals(characteristic.getUuid())) {
                    Tracked tracked = mAccessories.get(id);
                    if (tracked != null) {
                        String version = new String(value, StandardCharsets.UTF_8).trim();
                        tracked.accessory.setDataLinkFirmwareVersion(
                                TextUtils.isEmpty(version) ? null : version);
                    }
                }
                closeGatt(id, gatt);
            }
        }, BluetoothDevice.TRANSPORT_LE, BluetoothDevice.PHY_LE_1M_MASK, mHandler);

        if (gatt != null) {
            mGatts.put(id, gatt);
        }
    }

    private void closeGatt(String id) {
        BluetoothGatt gatt = mGatts.remove(id);
        if (gatt != null) {
            gatt.close();
        }
    }

    // Ignores callbacks of connections that were already replaced or closed
    private void closeGatt(String id, BluetoothGatt gatt) {
        if (mGatts.get(id) == gatt) {
            mGatts.remove(id);
        }
        gatt.close();
    }

    private void closeAllGatts() {
        for (BluetoothGatt gatt : mGatts.values()) {
            gatt.close();
        }
        mGatts.clear();
    }

    private BluetoothDevice getRemoteDevice(String address) {
        BluetoothManager bluetoothManager = mContext.getSystemService(BluetoothManager.class);
        BluetoothAdapter adapter = bluetoothManager != null ? bluetoothManager.getAdapter() : null;

        if (adapter == null || !adapter.isEnabled()) {
            return null;
        }

        return adapter.getRemoteDevice(address);
    }
}
