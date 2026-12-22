package pl.mateusz.helios;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.*;

/**
 * The mute switch on the clock's casing (SPEC 0.24), read through the factory's exported OEM service - the sibling of the dock's one
 * in docs/lamp-control.md. The switch silences the microphone for every app and tells none of them, so without this Helios keeps
 * "listening" to nothing. Registering a listener answers at once with the present position.
 */
final class MicSwitch {
    private static final String SERVICE="com.google.assistant.IAssistantOemService",LISTENER="com.google.assistant.IMicMuteStateListener";
    private static final int OP_REGISTER=6,ON_CHANGED=1,MUTED=0;
    private final Context context;private final Runnable changed;
    private final Handler main=new Handler(Looper.getMainLooper());
    private volatile Boolean muted;private volatile long changedAt;private boolean bound;

    MicSwitch(Context context,Runnable changed){this.context=context.getApplicationContext();this.changed=changed;}
    /** null = unknown: another device, no factory service, or it has not answered yet. */
    Boolean muted(){return muted;}
    /** Uptime of the last flip: a flip shakes the casing like a knock. */
    long changedAt(){return changedAt;}

    private final IBinder listener=new Binder(){
        @Override protected boolean onTransact(int code,Parcel data,Parcel reply,int flags) throws RemoteException {
            if(code!=ON_CHANGED)return super.onTransact(code,data,reply,flags);
            data.enforceInterface(LISTENER);
            muted=data.readInt()==MUTED;changedAt=SystemClock.uptimeMillis();
            if(reply!=null)reply.writeNoException();
            main.post(changed);return true;
        }
    };
    /** BIND_AUTO_CREATE brings the connection back by itself when the factory service restarts, and with it a fresh registration. */
    private final ServiceConnection connection=new ServiceConnection(){
        @Override public void onServiceConnected(ComponentName name,IBinder service){
            Parcel data=Parcel.obtain(),reply=Parcel.obtain();
            try{data.writeInterfaceToken(SERVICE);data.writeStrongBinder(listener);service.transact(OP_REGISTER,data,reply,0);reply.readException();}
            catch(Exception e){muted=null;} // another firmware: unknown, never "muted"
            finally{data.recycle();reply.recycle();}
        }
        @Override public void onServiceDisconnected(ComponentName name){muted=null;changed.run();}
    };
    void start(){
        Intent intent=new Intent("com.google.assistant.START_OEM_SERVICE");
        intent.setComponent(new ComponentName("com.google.assistant.oemapp","com.google.assistant.oemapp.ScoriaAssistantOemService"));
        try{bound=context.bindService(intent,connection,Context.BIND_AUTO_CREATE);}catch(SecurityException e){bound=false;}
        if(!bound)try{context.unbindService(connection);}catch(IllegalArgumentException ignored){} // a refused bind still holds the connection object
    }
    void stop(){if(bound){bound=false;try{context.unbindService(connection);}catch(IllegalArgumentException ignored){}}}
}
