package pl.mateusz.helios;

import org.junit.Test;
import static org.junit.Assert.*;

public class MenuSettingsTest {
    @Test public void lightStepsAcceptAnArbitraryHomeAssistantReadingAndClampAtEitherEnd(){
        assertEquals(2,MenuSettings.lightStep(3,false));
        assertEquals(5,MenuSettings.lightStep(3,true));
        assertEquals(8,MenuSettings.lightStep(10,false));
        assertEquals(12,MenuSettings.lightStep(10,true));
        assertEquals(1,MenuSettings.lightStep(1,false));
        assertEquals(20,MenuSettings.lightStep(20,true));
        assertEquals(20,MenuSettings.lightStep(91,false));
        assertEquals(91,MenuSettings.lightStep(91,true));
        assertEquals(1,MenuSettings.lightStep(0,true));
    }

    @Test public void muteUsesTheActualDeviceLevelAndOnlyRestoresAnExplicitlyRememberedValue(){
        assertEquals(0,MenuSettings.muteTarget(37,71));
        assertEquals(37,MenuSettings.muteTarget(0,37));
        assertEquals(100,MenuSettings.muteTarget(0,100));
        assertEquals(0,MenuSettings.muteTarget(0,0));
        assertEquals(0,MenuSettings.muteTarget(0,101));
    }

    @Test public void scannerRegistrationDoesNotImplyAPacketWasReceived(){
        assertEquals("Oczekiwanie na pierwszy pakiet BLE",MenuSettings.lastPacket(-1));
        assertEquals("Ostatni pakiet BLE · teraz",MenuSettings.lastPacket(999));
        assertEquals("Ostatni pakiet BLE · 1 s temu",MenuSettings.lastPacket(1000));
        assertEquals("Ostatni pakiet BLE · 59 s temu",MenuSettings.lastPacket(59999));
        assertEquals("Ostatni pakiet BLE · 1 min temu",MenuSettings.lastPacket(60000));
        assertEquals("Ostatni pakiet BLE · 1 h temu",MenuSettings.lastPacket(3600000));
    }

    @Test public void manualNightBypassesOnlyTheSensorAndTimer(){
        ScreensaverPolicy saver=new ScreensaverPolicy();
        saver.mode(ScreensaverPolicy.Mode.OFF);
        saver.nightNow();
        assertTrue(saver.update(1,false));
        assertEquals(ScreensaverPolicy.Mode.OFF,saver.mode());
        saver.interaction();
        assertFalse(saver.update(2,false));
        assertFalse(saver.update(100000,false));
        saver.mode(ScreensaverPolicy.Mode.ALWAYS);
        saver.lux(150);
        saver.nightNow();
        assertTrue(saver.update(100001,false));
        assertFalse(saver.photosAllowed());
        assertFalse(saver.update(100002,true));
        assertFalse(saver.manual());
        assertTrue(saver.photosAllowed());
        assertFalse(saver.update(100003,false));
        assertTrue(saver.update(160003,false));
    }

    @Test public void manualNightSurvivesASettingsRefreshButNotLeavingTheApp(){
        ScreensaverPolicy saver=new ScreensaverPolicy();
        saver.nightNow();
        saver.mode(ScreensaverPolicy.Mode.ALWAYS);
        saver.idleMs(300000);
        assertTrue(saver.update(10,false));
        saver.forget();
        assertFalse(saver.manual());
        assertFalse(saver.update(11,false));
        assertTrue(saver.update(300011,false));
    }
}
