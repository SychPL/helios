package pl.mateusz.helios;

import org.json.*;
import org.junit.BeforeClass;
import org.junit.Test;
import java.util.*;
import static org.junit.Assert.*;

/** SPEC 0.22 pkt 4: an image or camera entity as a tile; the line under it is the age of the shot. */
public class ImageCardTest {
    @BeforeClass public static void icons() throws Exception {MdiIconsTest.install();}
    private static final TimeZone WARSAW=TimeZone.getTimeZone("Europe/Warsaw");

    private static JSONObject card(String entity) throws Exception {return DashboardSpecV6Test.item("kurier","image",3,1,2,2).put("entity",entity);}
    private static DashboardSpec parse(JSONObject item) throws Exception {
        return DashboardSpec.parse(new JSONObject().put("version",6).put("pages",new JSONArray().put(DashboardSpecV6Test.page("main",null,item))));
    }
    private static void rejects(JSONObject item,String message) throws Exception {
        try{parse(item);fail("accepted invalid image card");}catch(IllegalArgumentException expected){assertEquals(message,expected.getMessage());}
    }

    @Test public void takesAnImageOrACameraWithTheEditorsMessages() throws Exception {
        DashboardSpec.Item image=parse(card("image.camera_front_person")).allItems().get(0);
        assertEquals("image.camera_front_person",image.entity);assertEquals(0,image.refresh);
        assertTrue(parse(card("image.camera_front_person")).entities().contains("image.camera_front_person"));
        assertFalse(image.interactive());
        assertTrue(parse(card("camera.camera_front")).allItems().get(0).interactive());
        assertEquals(10,parse(card("camera.camera_front")).allItems().get(0).refresh);
        assertEquals(30,parse(card("camera.camera_front").put("refresh",30)).allItems().get(0).refresh);
        rejects(card("sensor.camera_front"),"Element kurier wymaga encji z domeny image albo camera");
        rejects(card("image.camera_front_person").put("refresh",30),"refresh tylko dla encji camera");
        rejects(card("camera.camera_front").put("refresh",4),"Pole refresh musi być liczbą od 5 do 3600");
        rejects(card("camera.camera_front").put("refresh",3601),"Pole refresh musi być liczbą od 5 do 3600");
        rejects(card("image.camera_front_person").put("icon","mdi:cctv"),"Pole niedozwolone dla typu image: icon");
    }

    @Test public void theAgeOfTheShotReadsLikeAClock(){
        long now=java.time.ZonedDateTime.of(2026,11,9,13,0,0,0,WARSAW.toZoneId()).toInstant().toEpochMilli();
        assertEquals("teraz",CardBodies.shotAge("2026-11-09T12:59:30.123456",now,WARSAW)); // Frigate: no offset, local time
        assertEquals("17 min temu",CardBodies.shotAge("2026-11-09T12:42:03.663430",now,WARSAW));
        assertEquals("17 min temu",CardBodies.shotAge("2026-11-09T11:42:03.663430+00:00",now,WARSAW)); // with an offset, as written
        assertEquals("08:59",CardBodies.shotAge("2026-11-09T08:59:54.962111",now,WARSAW));
        assertEquals("7.11 13:47",CardBodies.shotAge("2026-11-07T13:47:42.756498",now,WARSAW));
        assertEquals("teraz",CardBodies.shotAge("2026-11-09T13:00:05",now,WARSAW)); // a clock a little ahead is not "in the future"
        assertEquals("",CardBodies.shotAge("unknown",now,WARSAW));
    }

    @Test public void anUnknownEntityOrAFailedPictureSaysNoData() throws Exception {
        DashboardSpec.Item item=parse(card("image.camera_front_person")).allItems().get(0);
        Set<String> failed=new HashSet<>();
        long now=CardBodies.shotMillis("2026-11-09T12:42:03",TimeZone.getDefault())+5*60_000+10_000;
        CardBodies.Env env=new CardBodies.Env(){
            public String time(){return "";}public String weekday(){return "";}public String date(){return "";}public String musicInfo(){return "";}public long now(){return now;}
            public boolean pictureFailed(String id){return failed.contains(id);}
        };
        Map<String,EntityStates.Entity> states=new HashMap<>();
        assertEquals("Brak danych",CardBodies.FOR.get("image").render(item,states,true,env).detail);
        assertEquals("mdi:image",CardBodies.FOR.get("image").render(item,states,true,env).icon);
        states.put(item.entity,new EntityStates.Entity("2026-11-09T12:42:03",new HashMap<>()));
        CardBodies.CardContent c=CardBodies.FOR.get("image").render(item,states,true,env);
        assertEquals("5 min temu",c.detail);assertNull(c.icon);assertEquals(now+50_000,c.expiresAt); // the next minute boundary of the age
        long noon=CardBodies.shotMillis("2026-11-09T12:00:00",TimeZone.getDefault());
        assertEquals(CardBodies.shotMillis("2026-11-10T00:00:00",TimeZone.getDefault()),CardBodies.nextMidnight(noon,TimeZone.getDefault())); // "HH:mm" becomes a date then
        failed.add(item.id);
        assertEquals("Brak danych",CardBodies.FOR.get("image").render(item,states,true,env).detail);
    }
}
