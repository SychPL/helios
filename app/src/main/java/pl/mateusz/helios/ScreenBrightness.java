package pl.mateusz.helios;

/** Window-local brightness. Android continues to own the system setting. */
final class ScreenBrightness {
    static final String PANEL_KEY="panel_brightness",TOUCH_KEY="touch_brightness";
    static final int DEFAULT_TOUCH=40,MIN_TOUCH=20,STEP=5;
    static final float SYSTEM=-1f,NIGHT=.01f,LIGHT=.6f; // LIGHT = the screen as a night light after a knock
    static final long TOUCH_MS=15_000L;
    private long until;
    private int panel,minimum=DEFAULT_TOUCH;
    private float system=DEFAULT_TOUCH/100f;

    int panel(){return panel;}
    int minimum(){return minimum;}
    void setPanel(int percent){panel=percent<=0?0:Math.min(100,Math.max(STEP,percent));}
    void setMinimum(int percent){minimum=Math.min(100,Math.max(MIN_TOUCH,percent));}
    void baseline(int setting){system=Math.max(0,Math.min(255,setting))/255f;}
    void touch(long now){until=now+TOUCH_MS;}
    void reset(){until=0;}

    /** A dialog receives its own touches. Its lifetime takes precedence over the dashboard touch timer. */
    float resolve(long now,boolean controls,boolean night,boolean dimNight){
        if(night)return dimNight?NIGHT:SYSTEM;
        if(controls||now<until)return Math.max(minimum/100f,panel==0?system:panel/100f);
        return panel==0?SYSTEM:panel/100f;
    }
}
