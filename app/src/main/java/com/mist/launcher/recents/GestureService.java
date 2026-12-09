package com.mist.launcher.recents;

import android.app.Service;
import android.content.Intent;
import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;
import android.util.Log;

/**
 * What SystemUI binds to when Mist is the system's recents app. It speaks Android 13's IOverviewProxy
 * by hand, as that interface is not public. So far it only accepts the connection.
 */
public final class GestureService extends Service {
    private static final String TAG = "MistRecents";
    private static final String DESCRIPTOR = "com.android.systemui.shared.recents.IOverviewProxy";
    private static final int ON_INITIALIZE = 13;

    private final Binder proxy = new Binder() {
        @Override
        protected boolean onTransact(int code, Parcel data, Parcel reply, int flags)
                throws RemoteException {
            if (code == INTERFACE_TRANSACTION) {
                reply.writeString(DESCRIPTOR);
                return true;
            }
            if (code < FIRST_CALL_TRANSACTION || code > LAST_CALL_TRANSACTION) {
                return super.onTransact(code, data, reply, flags);
            }
            data.enforceInterface(DESCRIPTOR);
            if (code == ON_INITIALIZE) Log.i(TAG, "SystemUI connected");
            if (reply != null) reply.writeNoException();
            return true;
        }
    };

    @Override
    public IBinder onBind(Intent intent) {
        Log.i(TAG, "bound");
        return proxy;
    }
}
