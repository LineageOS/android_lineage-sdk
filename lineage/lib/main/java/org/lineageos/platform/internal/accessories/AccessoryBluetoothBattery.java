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
import android.os.Handler;

import lineageos.accessories.AccessoryInfo;
import lineageos.accessories.BatteryInfo;
import lineageos.accessories.BatteryStatus;

import org.lineageos.platform.internal.common.Dumpable;

import java.io.PrintWriter;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Provides the battery level reported by the Bluetooth stack to the accessories that have a
 * Bluetooth data link but whose HAL can't query their battery.
 * All methods must be called from the handler thread.
 */
public class AccessoryBluetoothBattery implements Dumpable {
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

    private final BroadcastReceiver mReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            BluetoothDevice device =
                    intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice.class);
            if (device == null) {
                return;
            }

            int level = intent.getIntExtra(BluetoothDevice.EXTRA_BATTERY_LEVEL,
                    BluetoothDevice.BATTERY_LEVEL_UNKNOWN);
            for (Tracked tracked : mAccessories.values()) {
                if (tracked.address.equalsIgnoreCase(device.getAddress())) {
                    tracked.accessory.setDataLinkBatteryInfo(toBatteryInfo(level));
                }
            }
        }
    };

    public AccessoryBluetoothBattery(Context context, Handler handler) {
        mContext = context;
        mHandler = handler;
    }

    public void start() {
        mContext.registerReceiver(mReceiver,
                new IntentFilter(BluetoothDevice.ACTION_BATTERY_LEVEL_CHANGED), null, mHandler,
                Context.RECEIVER_EXPORTED);
    }

    public void onAccessoryInfoUpdated(String id, Accessory accessory,
            AccessoryInfo accessoryInfo) {
        String address = DataLinkUtils.getBluetoothLeAddress(accessoryInfo);
        Tracked existing = mAccessories.get(id);

        if (address == null) {
            if (existing != null) {
                mAccessories.remove(id);
                accessory.setDataLinkBatteryInfo(null);
            }
            return;
        }

        if (existing != null && Objects.equals(existing.address, address)) {
            return;
        }

        mAccessories.put(id, new Tracked(accessory, address));
        accessory.setDataLinkBatteryInfo(toBatteryInfo(getBatteryLevel(address)));
    }

    public void onAccessoryRemoved(String id) {
        mAccessories.remove(id);
    }

    public void onAllAccessoriesRemoved() {
        mAccessories.clear();
    }

    @Override
    public void dump(PrintWriter pw) {
        pw.println("AccessoryBluetoothBattery:");
        for (Map.Entry<String, Tracked> entry : mAccessories.entrySet()) {
            pw.println("  " + entry.getKey() + ": " + entry.getValue().address);
        }
    }

    private int getBatteryLevel(String address) {
        BluetoothManager bluetoothManager = mContext.getSystemService(BluetoothManager.class);
        BluetoothAdapter adapter = bluetoothManager != null ? bluetoothManager.getAdapter() : null;

        if (adapter == null || !adapter.isEnabled()) {
            return BluetoothDevice.BATTERY_LEVEL_UNKNOWN;
        }
        return adapter.getRemoteDevice(address).getBatteryLevel();
    }

    private BatteryInfo toBatteryInfo(int level) {
        if (level < 0 || level > 100) {
            return null;
        }
        BatteryInfo batteryInfo = new BatteryInfo();
        batteryInfo.status = BatteryStatus.UNKNOWN;
        batteryInfo.levelPercentage = level;
        return batteryInfo;
    }
}
