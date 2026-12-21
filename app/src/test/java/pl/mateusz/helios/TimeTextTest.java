package pl.mateusz.helios;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Test;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Calendar;
import java.util.Locale;
import java.util.TimeZone;
import static org.junit.Assert.*;

public class TimeTextTest {
    @After public void back24(){TimeText.use24Hour(true);}

    @Test public void defaultsTo24Hour(){assertTrue(TimeText.is24Hour());}

    @Test public void twelveHourMidnightNoonAndMarker(){
        assertEquals("12:05 AM",TimeText.twelveHour(0,5,true,Locale.US));
        assertEquals("9:30 AM",TimeText.twelveHour(9,30,true,Locale.US));
        assertEquals("12:00 PM",TimeText.twelveHour(12,0,true,Locale.US));
        assertEquals("11:59 PM",TimeText.twelveHour(23,59,true,Locale.US));
        assertEquals("clock face drops the marker","7:45",TimeText.twelveHour(19,45,false,Locale.US));
    }

    @Test public void alertTimeFollowsTheSetting(){
        TimeZone waw=TimeZone.getTimeZone("Europe/Warsaw");
        Calendar c=Calendar.getInstance(waw);c.clear();c.set(2026,Calendar.SEPTEMBER,25,21,0);long now=c.getTimeInMillis();
        c.set(2026,Calendar.SEPTEMBER,25,14,32);long at=c.getTimeInMillis();
        assertEquals("Aktywne od 14:32",AlertsModel.since(at,now,waw));
        TimeText.use24Hour(false);
        String twelve=AlertsModel.since(at,now,waw);
        assertTrue(twelve,twelve.startsWith("Aktywne od 2:32 "));
    }

    @Test public void agendaTimeFollowsTheSetting() throws Exception {
        ZoneId warsaw=ZoneId.of("Europe/Warsaw");
        ZonedDateTime now=ZonedDateTime.of(2026,11,2,9,0,0,0,warsaw);
        JSONObject calendar=new JSONObject("{\"success\":true,\"result\":{\"response\":{\"calendar.home\":{\"events\":[{\"summary\":\"Dentist\",\"start\":\"2026-11-02T15:00:00+01:00\",\"end\":\"2026-11-02T16:00:00+01:00\"}]}}}}");
        assertEquals("15:00",DayPlan.fromResponses("calendar.home",null,calendar,null,now.toInstant(),warsaw).event.time);
        TimeText.use24Hour(false);
        String twelve=DayPlan.fromResponses("calendar.home",null,calendar,null,now.toInstant(),warsaw).event.time;
        assertTrue(twelve,twelve.startsWith("3:00 "));
    }
}
