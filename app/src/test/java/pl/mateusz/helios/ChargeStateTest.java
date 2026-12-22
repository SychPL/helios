package pl.mateusz.helios;

import org.junit.Test;
import static org.junit.Assert.*;

public class ChargeStateTest {
    private final ChargeState charge=new ChargeState();

    @Test public void nothingIsKnownUntilTheDockSpeaks(){
        assertNull(charge.value(0));
        charge.started();
        assertEquals(true,charge.value(0));
        charge.unknown(); // the dock went away
        assertNull(charge.value(10_000));
    }

    /** One night on the clock: the pad broke the charge 84 times, never for longer than 1.63 s, and HA saw 170 changes. */
    @Test public void theBreaksOfAPadToppingAPhoneUpAreOneCharge(){
        long[] breaks={1613,517,1033,210,526,516,752,519,3,958,1630,1519,33,0};
        long now=0;int changes=0;Boolean last=null;
        charge.started();
        for(long gap:breaks){
            now+=93_000;charge.stopped(now);
            for(long t=now;t<now+gap;t+=100)if(!Boolean.TRUE.equals(charge.value(t)))changes++;
            now+=gap;charge.started();
            if(!Boolean.TRUE.equals(charge.value(now)))changes++;
        }
        assertEquals(0,changes);
        charge.stopped(now);
        assertEquals("still charging until the stop has lasted",true,charge.value(now+ChargeState.STOP_AFTER_MS-1));
        assertEquals(false,charge.value(now+ChargeState.STOP_AFTER_MS));
        assertEquals("and it stays that way",false,charge.value(now+10*ChargeState.STOP_AFTER_MS));
    }

    @Test public void aStopWithNoChargeBeforeItIsReportedToo(){
        charge.stopped(1000);
        assertNull(charge.value(1000));
        charge.stopped(4000); // said again: the wait does not start over
        assertEquals(false,charge.value(1000+ChargeState.STOP_AFTER_MS));
    }
}
