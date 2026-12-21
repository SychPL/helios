package pl.mateusz.helios;

/** Local controls use the same units as the dashboard and DeviceVolume. */
final class MenuSettings {
    private static final int[] LIGHT_STEPS={1,2,3,5,8,12,20};
    private MenuSettings(){}

    /** An HA threshold may be between two presets or beyond the last one. Never wrap on a repeated tap. */
    static int lightStep(int current,boolean increase){
        if(increase){
            for(int step:LIGHT_STEPS)if(step>current)return step;
        }else{
            for(int i=LIGHT_STEPS.length-1;i>=0;i--)if(LIGHT_STEPS[i]<current)return LIGHT_STEPS[i];
        }
        return current;
    }

    /** Display local reception separately from the scanner's registration state. */
    static String lastPacket(long ageMs){
        if(ageMs<0)return I18n.t("Oczekiwanie na pierwszy pakiet BLE");
        if(ageMs<1000)return I18n.t("Ostatni pakiet BLE · teraz");
        long seconds=ageMs/1000;
        String age=seconds<60?seconds+" s":seconds<3600?seconds/60+" min":seconds/3600+" h";
        return String.format(I18n.locale(),I18n.t("Ostatni pakiet BLE · %s temu"),age);
    }

    /** Do not guess how loud the speaker should be if it was already silent when we first saw it. */
    static int muteTarget(int current,int remembered){
        if(current>0)return 0;
        return remembered>0&&remembered<=100?remembered:0;
    }
}
