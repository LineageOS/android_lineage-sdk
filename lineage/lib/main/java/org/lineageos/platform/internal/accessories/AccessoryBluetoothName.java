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
import android.text.TextUtils;

import lineageos.accessories.AccessoryInfo;

import org.lineageos.platform.internal.common.Dumpable;

import java.io.PrintWriter;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Provides the name known to the Bluetooth stack to the accessories that have a Bluetooth data
 * link, since it's more specific than the generic name the HAL can provide.
 * All methods must be called from the handler thread.
 */
public class AccessoryBluetoothName implements Dumpable {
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
            if (BluetoothAdapter.ACTION_STATE_CHANGED.equals(intent.getAction())) {
                int state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE,
                        BluetoothAdapter.STATE_OFF);
                if (state == BluetoothAdapter.STATE_ON) {
                    for (Tracked tracked : mAccessories.values()) {
                        tracked.accessory.setDataLinkDisplayName(getAlias(tracked.address));
                    }
                }
                return;
            }

            BluetoothDevice device =
                    intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice.class);
            if (device == null) {
                return;
            }

            String alias = normalizeAlias(device.getAlias());
            for (Tracked tracked : mAccessories.values()) {
                if (tracked.address.equalsIgnoreCase(device.getAddress())) {
                    tracked.accessory.setDataLinkDisplayName(alias);
                }
            }
        }
    };

    public AccessoryBluetoothName(Context context, Handler handler) {
        mContext = context;
        mHandler = handler;
    }

    public void start() {
        IntentFilter filter = new IntentFilter();
        filter.addAction(BluetoothAdapter.ACTION_STATE_CHANGED);
        filter.addAction(BluetoothDevice.ACTION_ALIAS_CHANGED);
        filter.addAction(BluetoothDevice.ACTION_NAME_CHANGED);
        mContext.registerReceiver(mReceiver, filter, null, mHandler, Context.RECEIVER_EXPORTED);
    }

    public void onAccessoryInfoUpdated(String id, Accessory accessory,
            AccessoryInfo accessoryInfo) {
        String address = DataLinkUtils.getBluetoothLeAddress(accessoryInfo);
        Tracked existing = mAccessories.get(id);

        if (address == null) {
            if (existing != null) {
                mAccessories.remove(id);
                accessory.setDataLinkDisplayName(null);
            }
            return;
        }

        if (existing != null && Objects.equals(existing.address, address)) {
            return;
        }

        mAccessories.put(id, new Tracked(accessory, address));
        accessory.setDataLinkDisplayName(getAlias(address));
    }

    public void onAccessoryRemoved(String id) {
        mAccessories.remove(id);
    }

    public void onAllAccessoriesRemoved() {
        mAccessories.clear();
    }

    @Override
    public void dump(PrintWriter pw) {
        pw.println("AccessoryBluetoothName:");
        for (Map.Entry<String, Tracked> entry : mAccessories.entrySet()) {
            pw.println("  " + entry.getKey() + ": " + entry.getValue().address);
        }
    }

    private String getAlias(String address) {
        BluetoothManager bluetoothManager = mContext.getSystemService(BluetoothManager.class);
        BluetoothAdapter adapter = bluetoothManager != null ? bluetoothManager.getAdapter() : null;

        if (adapter == null || !adapter.isEnabled()) {
            return null;
        }

        return normalizeAlias(adapter.getRemoteDevice(address).getAlias());
    }

    private static String normalizeAlias(String alias) {
        return TextUtils.isEmpty(alias) ? null : alias;
    }
}
