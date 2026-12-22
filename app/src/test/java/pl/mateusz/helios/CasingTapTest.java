package pl.mateusz.helios;

import org.junit.Test;
import static org.junit.Assert.*;

public class CasingTapTest {
    @Test public void aWarningIsSilencedBeforeAnythingElse(){
        assertEquals(CasingTap.Action.SILENCE,CasingTap.decide(true,true,true));
        assertEquals(CasingTap.Action.SILENCE,CasingTap.decide(true,false,false));
    }
    @Test public void theLampBelongsToADarkRoomBehindTheNightClock(){
        assertEquals(CasingTap.Action.LAMP,CasingTap.decide(false,true,true));
        assertEquals("a slideshow in daylight needs no lamp",CasingTap.Action.NONE,CasingTap.decide(false,true,false));
        assertEquals("the panel is up: a tap is only an event for HA",CasingTap.Action.NONE,CasingTap.decide(false,false,true));
    }
}
