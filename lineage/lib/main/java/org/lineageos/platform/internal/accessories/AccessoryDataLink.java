/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.platform.internal.accessories;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;
import android.os.Environment;
import android.os.Handler;

import java.io.File;
import java.io.PrintWriter;
import java.util.HashMap;
import java.util.Map;

import lineageos.accessories.DataLinkInfo;
import lineageos.accessories.DataLinkType;

/**
 * Tells the accessories whether their Bluetooth or USB data link is connected.
 * The last known data link of each accessory is remembered, so that it can be tracked even before
 * the HAL reports it again, e.g. after a reboot.
 * All the methods must be called from the handler thread.
 */
public class AccessoryDataLink implements Dumpable {
    private final Context mContext;
    private final Handler mHandler;

    // Accessory ID -> "type/id" of the last known data link. Accessories get added before the
    // user unlocks the device, so keep it out of credential encrypted storage.
    private final SharedPreferences mPrefs;

    private static class Tracked {
        final Accessory accessory;
        final byte type;
        final String id;

        Tracked(Accessory accessory, byte type, String id) {
            this.accessory = accessory;
            this.type = type;
            this.id = id;
        }
    }

    // Accessory ID -> tracked data link
    private final Map<String, Tracked> mAccessories = new HashMap<>();

    private final BroadcastReceiver mBluetoothReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (BluetoothAdapter.ACTION_STATE_CHANGED.equals(intent.getAction())) {
                int state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE,
                        BluetoothAdapter.STATE_OFF);
                if (state != BluetoothAdapter.STATE_ON) {
                    for (Tracked tracked : mAccessories.values()) {
                        if (tracked.type == DataLinkType.BLUETOOTH) {
                            tracked.accessory.setDataLinkConnected(false);
                        }
                    }
                }
                return;
            }

            BluetoothDevice device =
                    intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice.class);
            if (device == null) {
                return;
            }

            boolean connected = BluetoothDevice.ACTION_ACL_CONNECTED.equals(intent.getAction());
            for (Tracked tracked : mAccessories.values()) {
                if (tracked.type == DataLinkType.BLUETOOTH
                        && device.getAddress().equalsIgnoreCase(tracked.id)) {
                    tracked.accessory.setDataLinkConnected(connected);
                }
            }
        }
    };

    private final BroadcastReceiver mUsbReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            UsbDevice device = intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice.class);
            if (device == null) {
                return;
            }

            boolean connected = UsbManager.ACTION_USB_DEVICE_ATTACHED.equals(intent.getAction());
            String id = toUsbId(device);
            for (Tracked tracked : mAccessories.values()) {
                if (tracked.type == DataLinkType.USB && id.equalsIgnoreCase(tracked.id)) {
                    // Another device with the same ID might still be attached
                    tracked.accessory.setDataLinkConnected(connected || isUsbConnected(id));
                }
            }
        }
    };

    public AccessoryDataLink(Context context, Handler handler) {
        mContext = context;
        mHandler = handler;
        mPrefs = context.createDeviceProtectedStorageContext().getSharedPreferences(
                new File(Environment.getDataSystemDirectory(), "accessories_data_links.xml"),
                Context.MODE_PRIVATE);
    }

    public void start() {
        IntentFilter bluetoothFilter = new IntentFilter();
        bluetoothFilter.addAction(BluetoothDevice.ACTION_ACL_CONNECTED);
        bluetoothFilter.addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED);
        bluetoothFilter.addAction(BluetoothAdapter.ACTION_STATE_CHANGED);
        mContext.registerReceiver(mBluetoothReceiver, bluetoothFilter, null, mHandler,
                Context.RECEIVER_EXPORTED);

        IntentFilter usbFilter = new IntentFilter();
        usbFilter.addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED);
        usbFilter.addAction(UsbManager.ACTION_USB_DEVICE_DETACHED);
        mContext.registerReceiver(mUsbReceiver, usbFilter, null, mHandler,
                Context.RECEIVER_EXPORTED);
    }

    public void onAccessoryUpdated(String id, Accessory accessory) {
        byte type;
        String linkId;
        DataLinkInfo dataLink = accessory.getDataLink();
        if (dataLink != null) {
            type = dataLink.type;
            linkId = dataLink.id;
            String saved = type + "/" + linkId;
            if (!saved.equals(mPrefs.getString(id, null))) {
                mPrefs.edit().putString(id, saved).apply();
            }
        } else {
            // Fall back to the last known data link
            String saved = mPrefs.getString(id, null);
            int separator = saved != null ? saved.indexOf('/') : -1;
            if (separator < 0) {
                onAccessoryRemoved(id);
                return;
            }
            try {
                type = Byte.parseByte(saved.substring(0, separator));
            } catch (NumberFormatException e) {
                onAccessoryRemoved(id);
                return;
            }
            linkId = saved.substring(separator + 1);
        }

        mAccessories.put(id, new Tracked(accessory, type, linkId));

        switch (type) {
            case DataLinkType.BLUETOOTH:
                accessory.setDataLinkConnected(isBluetoothConnected(linkId));
                break;
            case DataLinkType.USB:
                accessory.setDataLinkConnected(isUsbConnected(linkId));
                break;
        }
    }

    public void onAccessoryRemoved(String id) {
        mAccessories.remove(id);
    }

    public void onAllAccessoriesRemoved() {
        mAccessories.clear();
    }

    @Override
    public void dump(PrintWriter pw) {
        pw.println("AccessoryDataLink:");
        for (Map.Entry<String, Tracked> entry : mAccessories.entrySet()) {
            Tracked tracked = entry.getValue();
            pw.println("  " + entry.getKey() + ": type " + tracked.type + ", id " + tracked.id);
        }
        pw.println("  Last known: " + mPrefs.getAll());
    }

    private boolean isBluetoothConnected(String address) {
        BluetoothManager bluetoothManager = mContext.getSystemService(BluetoothManager.class);
        BluetoothAdapter adapter = bluetoothManager != null ? bluetoothManager.getAdapter() : null;
        String upperCaseAddress = address.toUpperCase();
        if (adapter == null || !adapter.isEnabled()
                || !BluetoothAdapter.checkBluetoothAddress(upperCaseAddress)) {
            return false;
        }
        return adapter.getRemoteDevice(upperCaseAddress).isConnected();
    }

    private boolean isUsbConnected(String id) {
        UsbManager usbManager = mContext.getSystemService(UsbManager.class);
        if (usbManager == null) {
            return false;
        }
        for (UsbDevice device : usbManager.getDeviceList().values()) {
            if (id.equalsIgnoreCase(toUsbId(device))) {
                return true;
            }
        }
        return false;
    }

    private static String toUsbId(UsbDevice device) {
        return String.format("%04x:%04x", device.getVendorId(), device.getProductId());
    }
}
