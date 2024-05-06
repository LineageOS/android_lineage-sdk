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

import lineageos.accessories.AccessoryInfo;
import lineageos.accessories.DataLinkInfo;
import lineageos.accessories.DataLinkType;

import org.lineageos.platform.internal.common.Dumpable;

import java.io.PrintWriter;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Tells the accessories whether their data link is connected.
 * All methods must be called from the handler thread.
 */
public class AccessoryDataLink implements Dumpable {
    private final Context mContext;
    private final Handler mHandler;

    private static class Tracked {
        final Accessory accessory;
        final DataLinkInfo dataLinkInfo;

        Tracked(Accessory accessory, DataLinkInfo dataLinkInfo) {
            this.accessory = accessory;
            this.dataLinkInfo = dataLinkInfo;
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
                if (state == BluetoothAdapter.STATE_OFF) {
                    for (Tracked tracked : mAccessories.values()) {
                        if (tracked.dataLinkInfo.type == DataLinkType.BLUETOOTH_LE) {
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
                String address = DataLinkUtils.getBluetoothLeAddress(tracked.dataLinkInfo);
                if (address == null) {
                    continue;
                }

                if (device.getAddress().equalsIgnoreCase(address)) {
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
                String address = DataLinkUtils.getUsbAddress(tracked.dataLinkInfo);
                if (address == null) {
                    continue;
                }

                if (id.equalsIgnoreCase(address)) {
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

    public void onAccessoryInfoUpdated(String id, Accessory accessory,
            AccessoryInfo accessoryInfo) {
        DataLinkInfo dataLinkInfo = accessoryInfo.dataLinkInfo;
        Tracked existing = mAccessories.get(id);

        if (dataLinkInfo == null) {
            if (existing != null) {
                mAccessories.remove(id);
                accessory.setDataLinkConnected(false);
            }
            return;
        }

        if (existing != null && existing.dataLinkInfo.type == dataLinkInfo.type
                && Objects.equals(existing.dataLinkInfo.id, dataLinkInfo.id)) {
            return;
        }

        mAccessories.put(id, new Tracked(accessory, dataLinkInfo));

        switch (dataLinkInfo.type) {
            case DataLinkType.BLUETOOTH_LE:
                accessory.setDataLinkConnected(isBluetoothLeConnected(dataLinkInfo));
                break;
            case DataLinkType.USB:
                accessory.setDataLinkConnected(isUsbConnected(dataLinkInfo));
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
            boolean connected = switch (tracked.dataLinkInfo.type) {
                case DataLinkType.BLUETOOTH_LE -> isBluetoothLeConnected(tracked.dataLinkInfo);
                case DataLinkType.USB -> isUsbConnected(tracked.dataLinkInfo);
                default -> false;
            };
            pw.println("  " + entry.getKey() + ": type " + tracked.dataLinkInfo.type
                    + ", id " + tracked.dataLinkInfo.id
                    + ", connected " + connected);
        }
    }

    private boolean isBluetoothLeConnected(DataLinkInfo dataLinkInfo) {
        String address = DataLinkUtils.getBluetoothLeAddress(dataLinkInfo);
        if (address == null) {
            return false;
        }

        BluetoothManager bluetoothManager = mContext.getSystemService(BluetoothManager.class);
        BluetoothAdapter adapter = bluetoothManager != null ? bluetoothManager.getAdapter() : null;

        if (adapter == null || !adapter.isEnabled()) {
            return false;
        }

        return adapter.getRemoteDevice(address).isConnected();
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

    private boolean isUsbConnected(DataLinkInfo dataLinkInfo) {
        String address = DataLinkUtils.getUsbAddress(dataLinkInfo);
        if (address == null) {
            return false;
        }

        return isUsbConnected(address);
    }

    private static String toUsbId(UsbDevice device) {
        return String.format(Locale.ROOT, "%04x:%04x", device.getVendorId(), device.getProductId());
    }
}
