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
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;
import android.os.Handler;

import lineageos.accessories.DataLinkInfo;
import lineageos.accessories.DataLinkType;

import org.lineageos.platform.internal.common.Dumpable;

import java.io.PrintWriter;
import java.util.HashMap;
import java.util.Map;

/**
 * Tells the accessories whether their data link is connected.
 * All the methods must be called from the handler thread.
 */
public class AccessoryDataLink implements Dumpable {
    private final Context mContext;
    private final Handler mHandler;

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
                        if (tracked.type == DataLinkType.BLUETOOTH_LE) {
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
                if (tracked.type == DataLinkType.BLUETOOTH_LE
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

    public void onRequestDataLinkConnection(String id, Accessory accessory,
            DataLinkInfo dataLinkInfo) {
        if (dataLinkInfo == null) {
            onAccessoryRemoved(id);
            return;
        }

        mAccessories.put(id, new Tracked(accessory, dataLinkInfo.type, dataLinkInfo.id));

        switch (dataLinkInfo.type) {
            case DataLinkType.BLUETOOTH_LE:
                accessory.setDataLinkConnected(isBluetoothConnected(dataLinkInfo.id));
                break;
            case DataLinkType.USB:
                accessory.setDataLinkConnected(isUsbConnected(dataLinkInfo.id));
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
