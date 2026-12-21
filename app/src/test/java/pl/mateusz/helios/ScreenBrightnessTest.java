package pl.mateusz.helios;

import org.junit.Test;
import static org.junit.Assert.*;

public class ScreenBrightnessTest {
    private final ScreenBrightness display=new ScreenBrightness();
    private float level(long now,boolean controls){return display.resolve(now,controls,false,false);}

    @Test public void menuInADarkRoomOutlivesTheFifteenSecondTouchTimer(){
        display.baseline(31);
        assertEquals(-1f,level(100,false),0);
        display.touch(100);
        assertEquals(.40f,level(15099,false),0);
        assertEquals(.40f,level(15100,true),0);
        assertEquals(.40f,level(1800000,true),0);
        assertEquals(-1f,level(1800000,false),0);
    }
    @Test public void repeatedTouchesExtendButNeverCompoundTheBoost(){
        display.baseline(6);
        display.touch(1000);
        display.touch(14000);
        assertEquals(.40f,level(16000,false),0);
        assertEquals(-1f,level(29000,false),0);
    }
    @Test public void menuNeverMakesABrightPanelDarker(){
        display.baseline(216);
        display.setMinimum(20);
        assertEquals(216/255f,level(0,true),0);
        display.setPanel(90);
        assertEquals(.90f,level(0,true),0);
        assertEquals(.90f,level(0,false),0);
    }
    @Test public void fixedDashboardAndMenuCanBeAdjustedIndependently(){
        display.setPanel(15);display.setMinimum(65);
        assertEquals(.15f,level(0,false),0);
        assertEquals(.65f,level(0,true),0);
        display.setMinimum(55);
        assertEquals(.55f,level(0,true),0);
        display.setPanel(0);
        assertEquals(-1f,level(0,false),0);
    }
    @Test public void nightClockAndPauseOverrideAPendingTouch(){
        display.setPanel(80);display.setMinimum(100);display.touch(10);
        assertEquals(.01f,display.resolve(20,true,true,true),0);
        assertEquals(-1f,display.resolve(20,false,true,false),0);
        display.reset();
        assertEquals(.80f,level(20,false),0);
    }
    @Test public void aBadSavedLevelCannotBlackOutTheScreen(){
        display.setPanel(-1);display.setMinimum(0);display.baseline(-1);
        assertEquals(0,display.panel());assertEquals(20,display.minimum());
        assertEquals(.20f,level(0,true),0);
        display.setPanel(1);
        assertEquals(.05f,level(0,false),0);
        display.setMinimum(500);display.setPanel(300);display.baseline(800);
        assertEquals(100,display.minimum());assertEquals(100,display.panel());
        assertEquals(1f,level(0,true),0);
    }
}
