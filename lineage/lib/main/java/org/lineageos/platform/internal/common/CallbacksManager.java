/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.platform.internal.accessories;

import android.annotation.NonNull;
import android.annotation.Nullable;
import android.os.Handler;
import android.os.HandlerExecutor;
import android.os.IInterface;
import android.os.RemoteCallbackList;
import android.os.RemoteException;
import android.util.Log;

/**
 * Keeps track of the registered callbacks, dropping them once their process dies.
 *
 * @param <T> The callback type
 */
public class CallbacksManager<T extends IInterface> {
    private static final String TAG = "CallbacksManager";

    /**
     * @see RemoteCallbackList#FROZEN_CALLEE_POLICY_UNSET
     */
    public static final int FROZEN_CALLEE_POLICY_UNSET =
            RemoteCallbackList.FROZEN_CALLEE_POLICY_UNSET;

    /**
     * @see RemoteCallbackList#FROZEN_CALLEE_POLICY_ENQUEUE_ALL
     */
    public static final int FROZEN_CALLEE_POLICY_ENQUEUE_ALL =
            RemoteCallbackList.FROZEN_CALLEE_POLICY_ENQUEUE_ALL;

    /**
     * @see RemoteCallbackList#FROZEN_CALLEE_POLICY_ENQUEUE_MOST_RECENT
     */
    public static final int FROZEN_CALLEE_POLICY_ENQUEUE_MOST_RECENT =
            RemoteCallbackList.FROZEN_CALLEE_POLICY_ENQUEUE_MOST_RECENT;

    /**
     * @see RemoteCallbackList#FROZEN_CALLEE_POLICY_DROP
     */
    public static final int FROZEN_CALLEE_POLICY_DROP =
            RemoteCallbackList.FROZEN_CALLEE_POLICY_DROP;

    public interface Block<T> {
        void run(T callback) throws RemoteException;
    }

    private final Object mBroadcastLock = new Object();

    private final RemoteCallbackList.Builder.InterfaceDiedCallback<T> mInterfaceDiedCallback =
        new RemoteCallbackList.Builder.InterfaceDiedCallback<>() {
            @Override
            public void onInterfaceDied(@NonNull RemoteCallbackList<T> remoteCallbackList,
                    T deadInterface, @Nullable Object cookie) {
                Log.w(TAG, "Callback died: " + deadInterface);
            }
        };

    private final RemoteCallbackList<T> mCallbacks;

    /**
     * Creates a new instance of the CallbacksManager with the specified frozen callee policy.
     *
     * @param frozenCalleePolicy The frozen callee policy to use for the RemoteCallbackList
     */
    public CallbacksManager(int frozenCalleePolicy) {
        mCallbacks = new RemoteCallbackList.Builder<T>(frozenCalleePolicy)
            .setInterfaceDiedCallback(mInterfaceDiedCallback)
            .setExecutor(new HandlerExecutor(Handler.getMain()))
            .build();
    }

    /**
     * Creates a new instance of the CallbacksManager with the default frozen callee policy.
     */
    public CallbacksManager() {
        this(FROZEN_CALLEE_POLICY_UNSET);
    }

    /**
     * Adds a callback to the manager.
     *
     * @param callback The callback to add
     */
    public void registerCallback(T callback) {
        if (callback == null) {
            Log.w(TAG, "registerCallback: Ignoring null callback");
            return;
        }

        boolean registered = mCallbacks.register(callback);
        Log.i(TAG, "registerCallback: " + callback + ", registered=" + registered);
    }

    /**
     * Removes a callback from the manager.
     *
     * @param callback The callback to remove
     */
    public void unregisterCallback(T callback) {
        if (callback == null) {
            Log.w(TAG, "unregisterCallback: Ignoring null callback");
            return;
        }

        boolean removed = mCallbacks.unregister(callback);
        Log.i(TAG, "unregisterCallback: Was present: " + removed);
    }

    /**
     * Calls a block for each callback in the manager.
     * A failing callback doesn't prevent the others from being called.
     *
     * @param block The block to call for each callback
     */
    public void forEachCallback(Block<T> block) {
        synchronized (mBroadcastLock) {
            mCallbacks.broadcast(callback -> {
                try {
                    block.run(callback);
                } catch (RemoteException e) {
                    Log.w(TAG, "Failed to notify " + callback, e);
                }
            });
        }
    }

    /**
     * Disables this manager and unlinks all registered callbacks.
     */
    public void kill() {
        mCallbacks.kill();
    }
}
