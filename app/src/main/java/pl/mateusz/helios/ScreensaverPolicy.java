package pl.mateusz.helios;

/**
 * Decides when the panel gives way to the night clock (SPEC 0.13). No Android here: the whole contract is
 * a monotonic clock, the last light reading and one aggregated "something wants attention" flag, so every
 * rule below is checked in unit tests rather than in a dark bedroom.
 *
 * One timestamp drives the wait. {@code eligibleSince} is the moment darkness, silence and the absence of a
 * touch started holding together; anything that breaks one of them clears it, so a blocker that ends starts
 * the wait from zero instead of dropping the screensaver in mid-sentence.
 */
final class ScreensaverPolicy {
    static final long IDLE_MS=60_000L,MIN_AWAKE_MS=15_000L,IDLE_MIN_MS=15_000L,IDLE_MAX_MS=3_600_000L;
    static final int DEFAULT_ENTER=3,DEFAULT_EXIT=8,MAX_THRESHOLD=100;
    private static final long NEVER=Long.MIN_VALUE;

    /** OFF never dims; DARK waits for a dark room (SPEC 0.13); ALWAYS only waits for quiet (SPEC 0.14). */
    enum Mode {OFF,DARK,ALWAYS}
    private Mode mode=Mode.DARK;

    private long idleMs;
    private final long minAwakeMs;
    private int enter=DEFAULT_ENTER,exit=DEFAULT_EXIT;
    private boolean dark,luxKnown,active,manual;
    private long eligibleSince=NEVER;
    /** A knock can be an accident, so the light never burns all night. */
    static final long LIGHT_MS=10*60_000L;
    /** After it goes out the sensor needs a moment before its reading is the room's again. */
    static final long SETTLE_MS=3_000L;
    private long lightUntil=NEVER,settledAt=NEVER;

    ScreensaverPolicy(){this(IDLE_MS,MIN_AWAKE_MS);}
    ScreensaverPolicy(long idleMs,long minAwakeMs){this.idleMs=idleMs;this.minAwakeMs=minAwakeMs;}

    /** Enter below this many lux, leave at or above the other one; the gap is the hysteresis. */
    boolean thresholds(int darkEnter,int darkExit){
        if(darkEnter<0||darkExit<=darkEnter||darkExit>MAX_THRESHOLD)return false;
        enter=darkEnter;exit=darkExit;
        if(luxKnown&&!ownLight())relatch();
        return true;
    }
    int darkEnter(){return enter;}
    int darkExit(){return exit;}

    private int lastLux;
    private void relatch(){if(lastLux<=enter)dark=true;else if(lastLux>=exit)dark=false;}

    /** A reading from the light sensor. Until the first one arrives the room is "unknown", never "dark". */
    void lux(int lux){lastLux=lux;luxKnown=true;if(!ownLight())relatch();}
    boolean luxKnown(){return luxKnown;}
    int lux(){return lastLux;}
    boolean dark(){return luxKnown&&dark;}

    /** The activity was resumed: the previous reading says nothing about the room we came back to. */
    void forget(){luxKnown=false;dark=false;interaction();}

    /**
     * A touch, or the wake word. Clearing the stamp is the whole guarantee: the next quiet moment starts a
     * fresh wait of {@code max(IDLE, MIN_AWAKE)}, so the panel stays up at least that long after a finger.
     */
    void interaction(){eligibleSince=NEVER;active=false;manual=false;lightUntil=settledAt=NEVER;}

    /**
     * SPEC 0.24: a knock turns the night clock into a night light and back. The screen then shines on our own sensor, so until it is dark
     * again and the sensor has settled the reading says nothing about the room, and the night clock stays.
     */
    void toggleLight(long now){if(light())lightOut(now);else if(active)lightUntil=now+LIGHT_MS;}
    boolean light(){return lightUntil!=NEVER;}
    private void lightOut(long now){lightUntil=NEVER;settledAt=now+SETTLE_MS;}
    private boolean ownLight(){return light()||settledAt!=NEVER;}

    /** One night clock session. Leave HA's mode, brightness thresholds and idle delay intact. */
    void nightNow(){manual=true;eligibleSince=NEVER;}
    boolean manual(){return manual;}

    /**
     * @param blocked anything that wants the panel visible: a conditional tile, a music session that is not
     *                NONE, a conversation, an open window, a problem talking to Home Assistant.
     * @return whether the night clock should be on screen now.
     */
    boolean update(long now,boolean blocked){
        if(blocked){interaction();return false;}
        if(light()&&now>=lightUntil)lightOut(now);
        if(settledAt!=NEVER&&!light()&&now>=settledAt){settledAt=NEVER;if(luxKnown)relatch();} // what the sensor says now is the room
        if(ownLight()){active=true;return true;}
        if(manual){active=true;return true;}
        if(!environmentAllows()){eligibleSince=NEVER;active=false;return false;}
        if(eligibleSince==NEVER)eligibleSince=now;
        active=now-eligibleSince>=Math.max(idleMs,minAwakeMs);
        return active;
    }

    /**
     * Why the room itself forbids the night clock, or null when it allows it. A reason rather than a flag,
     * because "it never comes on" is unanswerable from a log whose only trace is a transition that never happened.
     */
    String environmentBlock(){
        switch(mode){
            case OFF:return I18n.t("tryb off");
            case ALWAYS:return null;
            default:return !luxKnown?I18n.t("brak odczytu swiatla"):dark?null:I18n.t("jasno (")+lastLux+I18n.t(" lx, wchodzi ponizej ")+enter+")";
        }
    }
    private boolean environmentAllows(){return environmentBlock()==null;}

    /** A mode arriving from Home Assistant starts a whole new wait, never finishes an old one. */
    void mode(Mode value){if(value==null||value==mode)return;mode=value;eligibleSince=NEVER;active=false;lightUntil=settledAt=NEVER;}
    Mode mode(){return mode;}

    /** Idle time from Home Assistant; out-of-range values are refused so a typo cannot blank the panel. */
    boolean idleMs(long value){
        if(value<IDLE_MIN_MS||value>IDLE_MAX_MS)return false;
        idleMs=value;eligibleSince=NEVER;active=false;return true;
    }
    long idleMs(){return idleMs;}

    /** Photos belong to a lit room: in the dark the night clock stays black whatever the configuration says. */
    boolean photosAllowed(){return !manual&&mode==Mode.ALWAYS&&luxKnown&&!dark;}

    boolean active(){return active;}
}
