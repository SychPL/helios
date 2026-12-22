package pl.mateusz.helios;

import org.junit.Test;
import static org.junit.Assert.*;

public class PhotoShowTest {
    private static final long EACH=120_000;
    private final PhotoShow<String> show=new PhotoShow<>();
    private PhotoShow.Step tick(long now){return show.tick(now,true,EACH);}

    @Test public void theFirstPhotoAppearsAsSoonAsItArrives(){
        assertEquals(PhotoShow.Step.FETCH,tick(0));
        assertEquals("one request at a time",PhotoShow.Step.WAIT,tick(1000));
        show.arrived("a","id-a",1500);
        assertEquals(PhotoShow.Step.SHOW,tick(2000));
        assertEquals("a",show.current());
    }
    @Test public void theNextOneIsFetchedAheadAndWaitsForItsTime(){
        first();
        assertEquals("ahead of time, one only",PhotoShow.Step.FETCH,tick(3000));
        assertEquals("id-a",show.lastId());
        show.arrived("b","id-b",3500);
        assertEquals(PhotoShow.Step.WAIT,tick(100_000));
        assertEquals("a",show.current());
        assertEquals(PhotoShow.Step.SHOW,tick(2000+EACH));
        assertEquals("b",show.current());
        assertEquals("never more than two pictures: the new one and the one after it",PhotoShow.Step.FETCH,tick(3000+EACH));
    }
    @Test public void withoutANewPhotoTheLastOneExpiresIntoBlack(){
        first();
        assertEquals(PhotoShow.Step.FETCH,tick(3000));
        show.failed(4000,PhotoShow.RETRY_MS);
        assertEquals("not a retry loop",PhotoShow.Step.WAIT,tick(5000));
        assertEquals(PhotoShow.Step.FETCH,tick(4000+PhotoShow.RETRY_MS));
        assertEquals("a request still out keeps the photo",PhotoShow.Step.WAIT,tick(2000+EACH));
        show.failed(2500+EACH,PhotoShow.RETRY_MS);
        assertEquals(PhotoShow.Step.CLEAR,tick(3000+EACH));
        assertNull(show.current());
    }
    @Test public void darknessOrTheEndOfTheNightClockDropsEverything(){
        first();
        tick(3000);show.arrived("b","id-b",3500);
        assertEquals(PhotoShow.Step.CLEAR,show.tick(4000,false,EACH));
        assertNull(show.current());
        assertEquals("said once",PhotoShow.Step.WAIT,show.tick(5000,false,EACH));
        assertEquals("the place in the album is kept","id-a",show.lastId());
        assertEquals(PhotoShow.Step.FETCH,tick(6000));
    }
    @Test public void aPhotoAskedForBeforeTheRoomWentDarkIsDropped(){
        assertEquals(PhotoShow.Step.FETCH,tick(0));
        int request=show.request();
        assertEquals(PhotoShow.Step.WAIT,show.tick(1000,false,EACH));
        assertEquals(PhotoShow.Step.FETCH,tick(2000));
        assertFalse(show.mine(request));
        assertTrue(show.mine(show.request()));
    }
    private void first(){tick(0);show.arrived("a","id-a",1500);assertEquals(PhotoShow.Step.SHOW,tick(2000));}
}
