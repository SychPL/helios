package pl.mateusz.helios;

/**
 * The dock's charging callbacks without the pad's own breaks (docs/lamp-control.md). While it tops a phone up the pad stops for up
 * to 1.6 s at a time, dozens of times a night, and each of those used to reach HA as the end of a charge and the start of another.
 */
final class ChargeState {
    /** A stop counts once it has lasted this long: three times the longest break seen on the clock. */
    static final long STOP_AFTER_MS=5000;
    private Boolean charging;private long stopAt=-1;
    synchronized void started(){charging=true;stopAt=-1;}
    synchronized void stopped(long now){if(stopAt<0)stopAt=now+STOP_AFTER_MS;} // told twice, it still counts from the first time
    synchronized void unknown(){charging=null;stopAt=-1;}
    /** null until the dock has said something. */
    synchronized Boolean value(long now){
        if(stopAt>=0&&now>=stopAt){charging=false;stopAt=-1;}
        return charging;
    }
}
