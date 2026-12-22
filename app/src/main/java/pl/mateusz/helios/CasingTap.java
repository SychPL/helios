package pl.mateusz.helios;

/** What a knock on the casing does on the clock itself (SPEC 0.24). Home Assistant hears of every knock, whatever is decided here. */
final class CasingTap {
    enum Action {NONE,SILENCE,LAMP}
    /** The factory's broadcast for a knock felt by the accelerometer: no permission, no extras, sent half a second after the fact. */
    static final String BROADCAST="com.tonly.KEYCODE_TAP";
    private CasingTap(){}
    /**
     * It is motion, not a click: a phone dropped on the dock may cause one too. So only things that are harmless and undone by the
     * next knock belong here - never a lock, a cover or a confirmation.
     */
    static Action decide(boolean warning,boolean night,boolean dark){
        if(warning)return Action.SILENCE;
        return night&&dark?Action.LAMP:Action.NONE;
    }
}
