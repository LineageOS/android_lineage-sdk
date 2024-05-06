/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.platform.internal.accessories;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothHidHost;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Handler;
import android.util.Log;

import lineageos.accessories.DataLinkInfo;
import lineageos.accessories.PairingStatus;

import org.lineageos.platform.internal.common.Dumpable;

import java.io.PrintWriter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Pairs the accessories which report their Bluetooth address once they're charging and enabled,
 * e.g. an active pen attached to the device's charger.
 * They're bonded with directly, as they may not advertise while attached.
 * Already paired accessories get their HID profile connected instead.
 * Bluetooth is never enabled by this class, pairing is deferred until the user enables it.
 * All the methods must be called from the handler thread.
 */
public class AccessoryBluetoothPairer implements Dumpable {
    private static final String TAG = "AccessoryBluetoothPairer";

    private static final int MAX_PAIRING_ATTEMPTS = 3;
    private static final long RETRY_DELAY_MS = 1_000L;

    public interface Listener {
        void onPairingStatusChanged(String id, byte status);
    }

    private final Context mContext;
    private final Handler mHandler;
    private final Listener mListener;

    private BluetoothHidHost mHidHost;

    // Accessory ID -> Bluetooth address, for the accessories currently charging and enabled
    private final Map<String, String> mChargingAccessories = new HashMap<>();

    // Bluetooth address -> state
    private final Map<String, Runnable> mRetries = new HashMap<>();
    private final Map<String, Integer> mPairingAttempts = new HashMap<>();

    private final BroadcastReceiver mReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            String action = intent.getAction();
            if (action == null) {
                return;
            }

            switch (action) {
                case BluetoothAdapter.ACTION_STATE_CHANGED:
                    onBluetoothStateChanged(
                            intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1));
                    break;
                case BluetoothDevice.ACTION_BOND_STATE_CHANGED:
                    BluetoothDevice device = intent.getParcelableExtra(
                            BluetoothDevice.EXTRA_DEVICE, BluetoothDevice.class);
                    if (device == null) {
                        return;
                    }
                    onBondStateChanged(device.getAddress(),
                            intent.getIntExtra(BluetoothDevice.EXTRA_PREVIOUS_BOND_STATE, -1),
                            intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, -1));
                    break;
            }
        }
    };

    private final BluetoothProfile.ServiceListener mProfileListener =
            new BluetoothProfile.ServiceListener() {
        @Override
        public void onServiceConnected(int profile, BluetoothProfile proxy) {
            mHandler.post(() -> {
                mHidHost = (BluetoothHidHost) proxy;
                getChargingAddresses().forEach(address -> pairIfNeeded(address));
            });
        }

        @Override
        public void onServiceDisconnected(int profile) {
            mHandler.post(() -> mHidHost = null);
        }
    };

    public AccessoryBluetoothPairer(Context context, Handler handler, Listener listener) {
        mContext = context;
        mHandler = handler;
        mListener = listener;
    }

    public void start() {
        IntentFilter filter = new IntentFilter();
        filter.addAction(BluetoothAdapter.ACTION_STATE_CHANGED);
        filter.addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED);
        mContext.registerReceiver(mReceiver, filter, null, mHandler, Context.RECEIVER_EXPORTED);

        BluetoothAdapter adapter = getAdapter();
        if (adapter != null) {
            adapter.getProfileProxy(mContext, mProfileListener, BluetoothProfile.HID_HOST);
        }
    }

    public void onRequestDataLinkConnection(String id, Accessory accessory,
            DataLinkInfo dataLinkInfo) {
        String address = DataLinkUtils.getBluetoothLeAddress(dataLinkInfo);
        if (address != null) {
            String upperCaseAddress = address.toUpperCase();
            if (BluetoothAdapter.checkBluetoothAddress(upperCaseAddress)) {
                address = upperCaseAddress;
            } else {
                Log.e(TAG, id + " reported an invalid address: " + address);
            }
        }

        String oldAddress = mChargingAccessories.get(id);
        if (address == null ? oldAddress == null : address.equals(oldAddress)) {
            return;
        }
        if (oldAddress != null) {
            cancelPairing(oldAddress);
        }

        if (address == null) {
            mChargingAccessories.remove(id);
            mListener.onPairingStatusChanged(id, PairingStatus.IDLE);
            return;
        }

        Log.i(TAG, id + " (" + address + ") is charging");
        mChargingAccessories.put(id, address);
        mPairingAttempts.put(address, 0);
        pairIfNeeded(address);
    }

    public void onAccessoryRemoved(String id) {
        String address = mChargingAccessories.remove(id);
        if (address != null) {
            cancelPairing(address);
        }
    }

    public void onRetryRequested(String id) {
        String address = mChargingAccessories.get(id);
        if (address == null) {
            return;
        }

        Log.i(TAG, "Retrying to pair " + address);
        cancelPairing(address);
        mPairingAttempts.put(address, 0);
        pairIfNeeded(address);
    }

    public void onAllAccessoriesRemoved() {
        getChargingAddresses().forEach(this::cancelPairing);
        mChargingAccessories.clear();
    }

    @Override
    public void dump(PrintWriter pw) {
        pw.println("AccessoryBluetoothPairer:");
        pw.println("  Charging accessories: " + mChargingAccessories);
        pw.println("  Pairing attempts: " + mPairingAttempts);
        pw.println("  HID host connected: " + (mHidHost != null));
    }

    private void onBluetoothStateChanged(int state) {
        switch (state) {
            case BluetoothAdapter.STATE_ON:
                for (String address : getChargingAddresses()) {
                    mPairingAttempts.put(address, 0);
                    pairIfNeeded(address);
                }
                break;
            case BluetoothAdapter.STATE_TURNING_OFF:
                for (String address : getChargingAddresses()) {
                    cancelPairing(address);
                    setPairingStatus(address, PairingStatus.BLUETOOTH_DISABLED);
                }
                break;
        }
    }

    private void onBondStateChanged(String address, int previousState, int state) {
        if (!mChargingAccessories.containsValue(address)) {
            return;
        }

        if (state == BluetoothDevice.BOND_BONDED) {
            setPairingStatus(address, PairingStatus.IDLE);
        } else if (previousState == BluetoothDevice.BOND_BONDING
                && state == BluetoothDevice.BOND_NONE) {
            Log.w(TAG, "Bonding with " + address + " failed");
            retryPairing(address);
        }
    }

    private void pairIfNeeded(String address) {
        if (!mChargingAccessories.containsValue(address)) {
            return;
        }

        BluetoothAdapter adapter = getAdapter();
        if (adapter == null || !adapter.isEnabled()) {
            Log.d(TAG, "Bluetooth is disabled, not pairing " + address);
            setPairingStatus(address, PairingStatus.BLUETOOTH_DISABLED);
            return;
        }

        BluetoothDevice device = adapter.getRemoteDevice(address);
        switch (device.getBondState()) {
            case BluetoothDevice.BOND_BONDED:
                setPairingStatus(address, PairingStatus.IDLE);
                connect(device);
                return;
            case BluetoothDevice.BOND_BONDING:
                setPairingStatus(address, PairingStatus.PAIRING);
                return;
        }

        int attempts = mPairingAttempts.getOrDefault(address, 0);
        if (attempts >= MAX_PAIRING_ATTEMPTS) {
            Log.e(TAG, "Giving up pairing " + address);
            setPairingStatus(address, PairingStatus.FAILED);
            return;
        }
        mPairingAttempts.put(address, attempts + 1);

        setPairingStatus(address, PairingStatus.PAIRING);

        Log.i(TAG, "Bonding with " + address + ", attempt " + (attempts + 1));
        if (!device.createBond(BluetoothDevice.TRANSPORT_LE)) {
            Log.e(TAG, "createBond failed for " + address);
            retryPairing(address);
        }
    }

    // Make sure that the HID profile of an already paired accessory gets connected
    private void connect(BluetoothDevice device) {
        if (mHidHost == null) {
            return;
        }
        if (mHidHost.getConnectionState(device) != BluetoothProfile.STATE_DISCONNECTED) {
            return;
        }

        Log.i(TAG, "Connecting " + device.getAddress());
        if (!mHidHost.setConnectionPolicy(device, BluetoothProfile.CONNECTION_POLICY_ALLOWED)) {
            Log.e(TAG, "Failed to connect " + device.getAddress());
        }
    }

    private void retryPairing(String address) {
        Runnable retry = mRetries.remove(address);
        if (retry != null) {
            mHandler.removeCallbacks(retry);
        }

        retry = () -> {
            mRetries.remove(address);
            pairIfNeeded(address);
        };
        mRetries.put(address, retry);
        mHandler.postDelayed(retry, RETRY_DELAY_MS);
    }

    private void cancelPairing(String address) {
        Runnable retry = mRetries.remove(address);
        if (retry != null) {
            mHandler.removeCallbacks(retry);
        }
    }

    private void setPairingStatus(String address, byte status) {
        for (Map.Entry<String, String> entry : mChargingAccessories.entrySet()) {
            if (entry.getValue().equals(address)) {
                mListener.onPairingStatusChanged(entry.getKey(), status);
            }
        }
    }

    private List<String> getChargingAddresses() {
        return new ArrayList<>(mChargingAccessories.values());
    }

    private BluetoothAdapter getAdapter() {
        BluetoothManager bluetoothManager = mContext.getSystemService(BluetoothManager.class);
        return bluetoothManager != null ? bluetoothManager.getAdapter() : null;
    }
}
