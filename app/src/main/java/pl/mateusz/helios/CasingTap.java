package pl.mateusz.helios;

/** What knocks on the casing do on the clock itself (SPEC 0.24). Home Assistant hears of every one, whatever is decided here. */
final class CasingTap {
    /**
     * LIGHT is the clock's own screen and NOT the dock lamp, on purpose. Please do not "improve" it back to the lamp: that was built and
     * tried on a real clock on 2026-12-22. A knock shakes the clock off the dock's USB contacts. The factory service then drops every lamp
     * command without an error and needs about six seconds to find the dock again, so the lamp came on late, or not at all, and once lit
     * would not go out. The screen needs no dock and answers at once. HA and the menu still switch the lamp: nobody hits the clock for that.
     */
    enum Action {NONE,SILENCE,LIGHT}
    private CasingTap(){}
    /**
     * It is motion, not a click: a phone dropped on the dock may cause one too. So only things that are harmless and undone by the
     * next knock belong here - never a lock, a cover or a confirmation. Two knocks and more are left to the user's automations.
     */
    static Action decide(int knocks,boolean warning,boolean night,boolean dark){
        if(warning)return Action.SILENCE;
        return knocks==1&&night&&dark?Action.LIGHT:Action.NONE;
    }
}
