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

import lineageos.accessories.DataLinkInfo;

import org.lineageos.platform.internal.common.Dumpable;

import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Provides the firmware revision reported by the Device Information Service to the accessories
 * that have a Bluetooth data link, read whenever they connect.
 * All the methods must be called from the handler thread.
 */
public class AccessoryBluetoothFirmwareVersion implements Dumpable {
    private static final String TAG = "AccessoryBluetoothFirmwareVersion";

    private static final UUID DEVICE_INFORMATION_SERVICE_UUID =
            UUID.fromString("0000180a-0000-1000-8000-00805f9b34fb");
    private static final UUID FIRMWARE_REVISION_STRING_UUID =
            UUID.fromString("00002a26-0000-1000-8000-00805f9b34fb");

    private final Context mContext;
    private final Handler mHandler;

    // Accessory ID -> accessory, for the accessories with a Bluetooth data link
    private final Map<String, Accessory> mAccessories = new HashMap<>();
    // Accessory ID -> in-flight GATT connection
    private final Map<String, BluetoothGatt> mGatts = new HashMap<>();

    private final BroadcastReceiver mReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            BluetoothDevice device =
                    intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice.class);
            if (device == null) {
                return;
            }

            for (Map.Entry<String, Accessory> entry : mAccessories.entrySet()) {
                String address = DataLinkUtils.getBluetoothLeAddress(
                        entry.getValue().getDataLinkInfo());
                if (address != null && address.equalsIgnoreCase(device.getAddress())) {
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
        IntentFilter filter = new IntentFilter(BluetoothDevice.ACTION_ACL_CONNECTED);
        mContext.registerReceiver(mReceiver, filter, null, mHandler, Context.RECEIVER_EXPORTED);
    }

    public void onRequestDataLinkConnection(String id, Accessory accessory,
            DataLinkInfo dataLinkInfo) {
        String address = DataLinkUtils.getBluetoothLeAddress(dataLinkInfo);
        if (address == null) {
            onAccessoryRemoved(id);
            accessory.setDataLinkFirmwareVersion(null);
            return;
        }

        Accessory previous = mAccessories.put(id, accessory);
        if (previous != null && accessory.hasDataLinkFirmwareVersion()) {
            return;
        }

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
        for (BluetoothGatt gatt : mGatts.values()) {
            gatt.close();
        }
        mGatts.clear();
    }

    @Override
    public void dump(PrintWriter pw) {
        pw.println("AccessoryBluetoothFirmwareVersion:");
        pw.println("  Accessories: " + mAccessories.keySet());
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
                if (status == BluetoothGatt.GATT_SUCCESS
                        && FIRMWARE_REVISION_STRING_UUID.equals(characteristic.getUuid())) {
                    Accessory accessory = mAccessories.get(id);
                    if (accessory != null) {
                        accessory.setDataLinkFirmwareVersion(
                                new String(value, StandardCharsets.UTF_8).trim());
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

    private BluetoothDevice getRemoteDevice(String address) {
        BluetoothManager bluetoothManager = mContext.getSystemService(BluetoothManager.class);
        BluetoothAdapter adapter = bluetoothManager != null ? bluetoothManager.getAdapter() : null;
        String upperCaseAddress = address.toUpperCase();
        if (adapter == null || !BluetoothAdapter.checkBluetoothAddress(upperCaseAddress)) {
            return null;
        }
        return adapter.getRemoteDevice(upperCaseAddress);
    }
}
