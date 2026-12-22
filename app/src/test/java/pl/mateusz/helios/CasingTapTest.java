package pl.mateusz.helios;

import org.junit.Test;
import static org.junit.Assert.*;

public class CasingTapTest {
    @Test public void aWarningIsSilencedBeforeAnythingElse(){
        assertEquals(CasingTap.Action.SILENCE,CasingTap.decide(1,true,true,true));
        assertEquals(CasingTap.Action.SILENCE,CasingTap.decide(2,true,false,false));
    }
    @Test public void theLightBelongsToADarkRoomAndTheNightClock(){
        assertEquals(CasingTap.Action.LIGHT,CasingTap.decide(1,false,true,true));
        assertEquals("a slideshow in daylight needs no light",CasingTap.Action.NONE,CasingTap.decide(1,false,true,false));
        assertEquals("the panel is up: a tap is only an event for HA",CasingTap.Action.NONE,CasingTap.decide(1,false,false,true));
    }
    @Test public void severalKnocksAreTheUsersOwn(){
        assertEquals(CasingTap.Action.NONE,CasingTap.decide(2,false,true,true));
        assertEquals(CasingTap.Action.NONE,CasingTap.decide(3,false,true,true));
    }
}
