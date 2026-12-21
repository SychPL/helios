package pl.mateusz.helios;

import org.junit.Test;
import static org.junit.Assert.*;

public class ChildLockHoldTest {
    private final ChildLockHold hold=new ChildLockHold();

    @Test public void onlyOneUnlockAfterFiveFullSeconds(){
        hold.begin(1700,true);
        assertEquals(5000,hold.remaining(1700));
        assertEquals(1,hold.remaining(6699));
        assertFalse(hold.complete(6699));
        assertTrue(hold.complete(6700));
        assertFalse(hold.holding());
        assertFalse(hold.complete(6900));
    }

    @Test public void startingElsewhereAndDraggingInDoesNotCount(){
        hold.begin(0,false);
        hold.check(true,1);
        assertFalse(hold.complete(9000));
    }

    @Test public void leavingTheLockOrAddingAnotherFingerRequiresANewPress(){
        hold.begin(0,true);
        hold.check(false,1);
        hold.check(true,1);
        assertFalse(hold.complete(9000));
        hold.begin(10000,true);
        hold.check(true,2);
        hold.check(true,1);
        assertFalse(hold.complete(16000));
    }

    @Test public void cancellationAndShortTapsNeverAddUp(){
        for(int i=0;i<8;i++){
            hold.begin(5000L*i,true);
            assertFalse(hold.complete(5000L*i+4999));
            hold.cancel();
        }
        assertFalse(hold.complete(90000));
        hold.begin(100000,true);
        assertEquals(5000,hold.remaining(99999));
        assertFalse(hold.complete(104999));
        assertTrue(hold.complete(105100));
    }
}
