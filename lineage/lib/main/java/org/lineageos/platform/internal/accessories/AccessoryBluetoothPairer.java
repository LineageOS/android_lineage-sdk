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

import lineageos.accessories.AccessoryInfo;
import lineageos.accessories.PairingStatus;

import org.lineageos.platform.internal.common.Dumpable;

import java.io.PrintWriter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Pairs and connects accessories when requested via {@link #onRequestDataLinkConnection(String)},
 * using the Bluetooth address cached from {@link AccessoryInfo}.
 * Already paired accessories get their HID profile connected instead.
 * Bluetooth is never enabled by this class; pending requests are deferred until the user enables it.
 * All methods must be called from the handler thread.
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

    // Accessory ID -> cached Bluetooth LE address
    private final Map<String, String> mAccessoryAddresses = new HashMap<>();

    // Bluetooth addresses with an active connection/pairing request
    private final Set<String> mPendingConnections = new HashSet<>();

    // Bluetooth address -> retry/attempt state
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
                new ArrayList<>(mPendingConnections).forEach(
                        address -> pairIfNeeded(address));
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

    public void onAccessoryInfoUpdated(String id, AccessoryInfo accessoryInfo) {
        String address = DataLinkUtils.getBluetoothLeAddress(accessoryInfo);
        String oldAddress = mAccessoryAddresses.get(id);
        if (address == null ? oldAddress == null : address.equals(oldAddress)) {
            return;
        }

        if (oldAddress != null) {
            cancelPairing(oldAddress);
            mListener.onPairingStatusChanged(id, PairingStatus.IDLE);
        }

        if (address == null) {
            mAccessoryAddresses.remove(id);
            return;
        }

        Log.i(TAG, id + " data link address updated to " + address);
        mAccessoryAddresses.put(id, address);
    }

    public void onRequestDataLinkConnection(String id) {
        String address = mAccessoryAddresses.get(id);
        if (address == null) {
            Log.w(TAG, "Accessory " + id + " requested a data link connection without an address");
            return;
        }

        Log.i(TAG, id + " (" + address + ") requested data link connection");
        cancelPairing(address);
        mPendingConnections.add(address);
        mPairingAttempts.put(address, 0);
        pairIfNeeded(address);
    }

    public void onAccessoryRemoved(String id) {
        String address = mAccessoryAddresses.remove(id);
        if (address != null) {
            cancelPairing(address);
        }
    }

    public void onRetryRequested(String id) {
        String address = mAccessoryAddresses.get(id);
        if (address == null) {
            return;
        }

        Log.i(TAG, "Retrying to pair " + address);
        cancelPairing(address);
        mPendingConnections.add(address);
        mPairingAttempts.put(address, 0);
        pairIfNeeded(address);
    }

    public void onAllAccessoriesRemoved() {
        new ArrayList<>(mPendingConnections).forEach(this::cancelPairing);
        mAccessoryAddresses.clear();
    }

    @Override
    public void dump(PrintWriter pw) {
        pw.println("AccessoryBluetoothPairer:");
        pw.println("  Accessory addresses: " + mAccessoryAddresses);
        pw.println("  Pending connections: " + mPendingConnections);
        pw.println("  Pairing attempts: " + mPairingAttempts);
        pw.println("  HID host connected: " + (mHidHost != null));
    }

    private void onBluetoothStateChanged(int state) {
        switch (state) {
            case BluetoothAdapter.STATE_ON:
                for (String address : new ArrayList<>(mPendingConnections)) {
                    mPairingAttempts.put(address, 0);
                    pairIfNeeded(address);
                }
                break;
            case BluetoothAdapter.STATE_TURNING_OFF:
                for (String address : mPendingConnections) {
                    cancelRetry(address);
                    setPairingStatus(address, PairingStatus.BLUETOOTH_DISABLED);
                }
                break;
        }
    }

    private void onBondStateChanged(String address, int previousState, int state) {
        if (!mAccessoryAddresses.containsValue(address)) {
            return;
        }

        if (state == BluetoothDevice.BOND_BONDED) {
            cancelPairing(address);
            setPairingStatus(address, PairingStatus.IDLE);
        } else if (mPendingConnections.contains(address)
                && previousState == BluetoothDevice.BOND_BONDING
                && state == BluetoothDevice.BOND_NONE) {
            Log.w(TAG, "Bonding with " + address + " failed");
            retryPairing(address);
        }
    }

    private void pairIfNeeded(String address) {
        if (!mPendingConnections.contains(address)) {
            return;
        }

        BluetoothAdapter adapter = getAdapter();
        if (adapter == null || !adapter.isEnabled()) {
            Log.d(TAG, "Bluetooth is disabled, deferring connection for " + address);
            setPairingStatus(address, PairingStatus.BLUETOOTH_DISABLED);
            return;
        }

        BluetoothDevice device = adapter.getRemoteDevice(address);
        switch (device.getBondState()) {
            case BluetoothDevice.BOND_BONDED:
                setPairingStatus(address, PairingStatus.IDLE);
                if (mHidHost != null) {
                    connect(device);
                    cancelPairing(address);
                }
                return;
            case BluetoothDevice.BOND_BONDING:
                setPairingStatus(address, PairingStatus.PAIRING);
                return;
        }

        if (mRetries.containsKey(address)) {
            return;
        }

        int attempts = mPairingAttempts.getOrDefault(address, 0);
        if (attempts >= MAX_PAIRING_ATTEMPTS) {
            Log.e(TAG, "Giving up pairing " + address);
            cancelPairing(address);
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
        cancelRetry(address);

        Runnable retry = () -> {
            mRetries.remove(address);
            pairIfNeeded(address);
        };
        mRetries.put(address, retry);
        mHandler.postDelayed(retry, RETRY_DELAY_MS);
    }

    private void cancelRetry(String address) {
        Runnable retry = mRetries.remove(address);
        if (retry != null) {
            mHandler.removeCallbacks(retry);
        }
    }

    private void cancelPairing(String address) {
        cancelRetry(address);
        mPendingConnections.remove(address);
        mPairingAttempts.remove(address);
    }

    private void setPairingStatus(String address, byte status) {
        for (Map.Entry<String, String> entry : mAccessoryAddresses.entrySet()) {
            if (entry.getValue().equals(address)) {
                mListener.onPairingStatusChanged(entry.getKey(), status);
            }
        }
    }

    private BluetoothAdapter getAdapter() {
        BluetoothManager bluetoothManager = mContext.getSystemService(BluetoothManager.class);
        return bluetoothManager != null ? bluetoothManager.getAdapter() : null;
    }
}
