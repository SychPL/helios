package pl.mateusz.helios;

import org.json.JSONObject;

/** Immutable device snapshot sent to HA. null means unknown and stays null in JSON; it never turns into false or 0. */
final class Telemetry {
    final String appVersion,voiceState,padVersion,musicState,bluetoothState,mediaTitle;
    final int versionCode;
    final long uptimeSeconds;
    final Boolean dockConnected,charging,ledOn,micMuted;
    final Integer ledBrightness,volumePercent,lux;
    Telemetry(String appVersion,int versionCode,String voiceState,Boolean dockConnected,Boolean charging,Boolean ledOn,Integer ledBrightness,String padVersion,Integer volumePercent,long uptimeSeconds,String musicState,Integer lux,String bluetoothState,String mediaTitle,Boolean micMuted){
        this.micMuted=micMuted;
        this.mediaTitle=mediaTitle;
        this.bluetoothState=bluetoothState;
        this.musicState=musicState;this.appVersion=appVersion;this.versionCode=versionCode;this.voiceState=voiceState;this.dockConnected=dockConnected;this.charging=charging;this.ledOn=ledOn;this.ledBrightness=ledBrightness;this.padVersion=padVersion;this.volumePercent=volumePercent;this.uptimeSeconds=uptimeSeconds;this.lux=lux;
    }
    JSONObject toJson(){
        try{return fingerprint().put("uptime_seconds",uptimeSeconds);}catch(Exception e){throw new IllegalStateException(e);}
    }
    /** Everything except uptime: two snapshots with equal fingerprints need no new publish. */
    JSONObject fingerprint(){
        try{
            return new JSONObject().put("app_version",appVersion).put("version_code",versionCode).put("voice_state",voiceState)
                .put("dock_connected",nul(dockConnected)).put("charging",nul(charging)).put("led_on",nul(ledOn)).put("led_brightness",nul(ledBrightness))
                .put("pad_version",nul(padVersion)).put("volume_percent",nul(volumePercent)).put("music_state",musicState)
                .put("media_title",nul(mediaTitle)).put("bluetooth_state",nul(bluetoothState)).put("lux",nul(lux)) // the clock's own light sensor; null until it reports for the first time
                .put("mic_muted",nul(micMuted)); // the switch on the casing, not Helios' own microphone setting
        }catch(Exception e){throw new IllegalStateException(e);}
    }
    /**
     * Daylight never stands still: every step of the sensor used to become a row in HA's database, 28 000 a week from one bedroom.
     * A tenth of the last value sent is worth a row; in the dark, where a tenth is nothing, every step still is.
     */
    static boolean lightChanged(Integer sent,int lux){return sent==null||Math.abs(lux-sent)>=Math.max(1,sent/10);}
    private static Object nul(Object value){return value==null?JSONObject.NULL:value;}
    boolean sameAs(Telemetry other){return other!=null&&fingerprint().toString().equals(other.fingerprint().toString());}
}
