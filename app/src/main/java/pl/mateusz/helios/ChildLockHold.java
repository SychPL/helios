package pl.mateusz.helios;

/** A single uninterrupted press on the lock. The clock comes from MotionEvent / SystemClock.uptimeMillis. */
final class ChildLockHold {
    static final long DURATION_MS=5000;
    private long started=-1;

    boolean holding(){return started>=0;}
    void begin(long now,boolean inside){started=inside?now:-1;}
    void check(boolean inside,int pointers){if(!inside||pointers!=1)cancel();}
    void cancel(){started=-1;}
    long remaining(long now){
        if(!holding())return DURATION_MS;
        return Math.max(0,DURATION_MS-Math.max(0,now-started));
    }
    boolean complete(long now){
        if(!holding()||remaining(now)!=0)return false;
        cancel();
        return true;
    }
}
