package pl.mateusz.helios;

import org.junit.Test;
import static org.junit.Assert.*;

public class ScreensaverPolicyTest {
    private static final long IDLE=60_000L,MIN_AWAKE=15_000L,TICK=1_000L;
    private final ScreensaverPolicy policy=new ScreensaverPolicy(IDLE,MIN_AWAKE);
    private long now;

    /** The app re-evaluates on a timer; the tests tick the same way instead of jumping in one step. */
    private boolean run(long millis,boolean blocked){
        boolean active=policy.update(now,blocked);
        long until=now+millis;
        while(now<until){now=Math.min(now+TICK,until);active=policy.update(now,blocked);}
        return active;
    }

    @Test public void darkAndQuietTurnsIntoTheNightClockAfterTheIdleWait(){
        policy.lux(1);
        assertFalse(run(IDLE-TICK,false));
        assertTrue(run(TICK,false));
    }

    @Test public void unknownLightIsNeverDarkness(){
        assertFalse(run(10*IDLE,false));
        assertFalse(policy.dark());
    }

    @Test public void hysteresisKeepsTheStateBetweenTheThresholds(){
        policy.lux(1);
        assertTrue(policy.dark());
        policy.lux(5); // between the thresholds: the state stands
        assertTrue(policy.dark());
        policy.lux(8); // at the exit threshold: lit
        assertFalse(policy.dark());
        policy.lux(5);
        assertFalse(policy.dark());
        policy.lux(3);
        assertTrue(policy.dark());
    }

    @Test public void lightWakesThePanelImmediately(){
        policy.lux(0);
        assertTrue(run(IDLE,false));
        policy.lux(30);
        assertFalse(run(0,false));
    }

    @Test public void aBlockerHoldsThePanelAndRestartsTheWaitWhenItEnds(){
        policy.lux(0);
        assertFalse(run(IDLE,true));             // something wants attention
        assertFalse(run(IDLE-TICK,false));       // the wait starts over, not where it left off
        assertTrue(run(TICK,false));
    }

    @Test public void aTouchBuysAtLeastTheGuaranteedTime(){
        policy.lux(0);
        assertTrue(run(IDLE,false));
        policy.interaction();
        assertFalse(policy.active());
        assertFalse(run(MIN_AWAKE,false));
        assertTrue(run(IDLE,false));
    }

    @Test public void theGuaranteeSurvivesAnAbsurdlyShortIdleSetting(){
        ScreensaverPolicy eager=new ScreensaverPolicy(TICK,MIN_AWAKE);
        eager.lux(0);
        long t=0;
        eager.update(t,false);
        eager.interaction();
        boolean active=false;
        while(t<MIN_AWAKE){t+=TICK;active=eager.update(t,false);}
        assertFalse(active);                      // idle would have fired long ago; the guarantee holds
        while(t<MIN_AWAKE+2*TICK){t+=TICK;active=eager.update(t,false);}
        assertTrue(active);                       // and the night clock does return right after it
    }

    @Test public void comingBackToTheForegroundForgetsTheOldReading(){
        policy.lux(0);
        assertTrue(run(IDLE,false));
        policy.forget();
        assertFalse(policy.active());
        assertFalse(policy.luxKnown());
        assertFalse(run(2*IDLE,false));           // silent until the sensor speaks again
        policy.lux(0);
        assertTrue(run(IDLE,false));
    }

    @Test public void alwaysDimsInALitRoomToo(){
        policy.mode(ScreensaverPolicy.Mode.ALWAYS);
        assertTrue(run(IDLE,false));              // no reading at all, and it still arrives
        policy.lux(400);
        assertTrue(run(TICK,false));              // broad daylight, still the clock
    }

    @Test public void offNeverDims(){
        policy.mode(ScreensaverPolicy.Mode.OFF);
        policy.lux(0);
        assertFalse(run(10*IDLE,false));
    }

    @Test public void changingTheModeStartsTheWaitOver(){
        policy.lux(0);
        assertTrue(run(IDLE,false));
        policy.mode(ScreensaverPolicy.Mode.ALWAYS);
        assertFalse(policy.active());
        assertFalse(run(IDLE-TICK,false));
        assertTrue(run(TICK,false));
    }

    @Test public void photosOnlyInALitRoomAndOnlyWhenAlwaysOn(){
        policy.lux(0);
        assertFalse(policy.photosAllowed());      // dark: black, whatever the configuration says
        policy.mode(ScreensaverPolicy.Mode.ALWAYS);
        assertFalse(policy.photosAllowed());      // still dark
        policy.lux(200);
        assertTrue(policy.photosAllowed());
        policy.mode(ScreensaverPolicy.Mode.DARK);
        assertFalse(policy.photosAllowed());
    }

    @Test public void idleFromHomeAssistantIsRangeChecked(){
        assertFalse(policy.idleMs(1_000L));       // shorter than the guarantee after a touch
        assertFalse(policy.idleMs(6*3_600_000L));
        assertEquals(IDLE,policy.idleMs());
        assertTrue(policy.idleMs(5*60_000L));
        assertEquals(5*60_000L,policy.idleMs());
    }

    @Test public void thresholdsAreValidatedAndApplyAtOnce(){
        assertFalse(policy.thresholds(5,5));
        assertFalse(policy.thresholds(9,8));
        assertFalse(policy.thresholds(-1,8));
        assertFalse(policy.thresholds(3,ScreensaverPolicy.MAX_THRESHOLD+1));
        assertEquals(ScreensaverPolicy.DEFAULT_ENTER,policy.darkEnter());
        policy.lux(12);
        assertFalse(policy.dark());
        assertTrue(policy.thresholds(20,40));     // a brighter room now counts as dark
        assertTrue(policy.dark());
    }

    // --- the dock lamp lit by a tap on the casing (SPEC 0.24) ---
    @Test public void ourOwnLampDoesNotEndTheNightClock(){
        policy.lux(0);
        assertTrue(run(IDLE,false));
        policy.lampOn();
        policy.lux(25);                           // the dock lamp shines on our own sensor
        assertTrue(run(10*IDLE,false));
        policy.lampOut(now);
        policy.lux(25);                           // a last reading of the lamp
        assertTrue(run(TICK,false));
        policy.lux(0);
        assertTrue(run(IDLE,false));
        assertTrue(policy.dark());
    }

    @Test public void aRoomLitMeanwhileWakesThePanelOnceTheLampIsOut(){
        policy.lux(0);
        assertTrue(run(IDLE,false));
        policy.lampOn();
        policy.lux(60);                           // the lamp, or the ceiling light: we cannot tell yet
        assertTrue(run(IDLE,false));
        policy.lampOut(now);
        assertTrue(run(ScreensaverPolicy.SETTLE_MS-TICK,false));
        assertFalse(run(2*TICK,false));
    }

    @Test public void aTouchOrAWarningEndsTheLampsHoldToo(){
        policy.lux(0);
        assertTrue(run(IDLE,false));
        policy.lampOn();
        policy.interaction();
        assertFalse(policy.lampHeld());
        policy.lux(25);
        assertFalse(run(0,false));
        policy.lux(0);
        assertTrue(run(IDLE,false));
        policy.lampOn();
        assertFalse(run(0,true));
        assertFalse(policy.lampHeld());
    }

    @Test public void theLampHoldsOnlyANightClockThatIsAlreadyThere(){
        policy.lux(0);
        policy.lampOn();
        assertFalse(policy.lampHeld());
        assertFalse(run(TICK,false));
    }
}
