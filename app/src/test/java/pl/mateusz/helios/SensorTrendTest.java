package pl.mateusz.helios;

import java.util.Arrays;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import static org.junit.Assert.*;

public class SensorTrendTest {
    private static final long H=SensorTrend.HOUR,END=SensorTrend.until(1797886758000L);
    @Test public void groupsByTimestampAndKeepsMissingHoursEmpty() throws Exception {
        JSONArray rows=new JSONArray()
                .put(new JSONObject().put("start",END-H).put("mean",15.5).put("state",3))
                .put(new JSONObject().put("start",END-24*H).put("mean",JSONObject.NULL).put("state",-2))
                .put(new JSONObject().put("start",END-3*H).put("mean","unknown"))
                .put(new JSONObject().put("start",END).put("mean",100))
                .put(new JSONObject().put("start",END-25*H).put("mean",-150));
        SensorTrend series=SensorTrend.parse(rows,END);
        assertEquals(2,series.samples);assertEquals(1,series.height(23),0);assertEquals(0,series.height(0),0);
        assertTrue(Float.isNaN(series.height(21)));assertEquals(15.5,series.high,0);
        assertEquals(0,SensorTrend.parse(null,END).samples);
    }
    @Test public void constantSignalsStayCenteredAndQueriesAreBounded() throws Exception {
        JSONObject row=new JSONObject().put("start",END-H).put("mean",5);
        assertEquals(.5f,SensorTrend.parse(new JSONArray().put(row),END).height(23),0);
        JSONObject request=SensorTrend.request(Arrays.asList("sensor.a","sensor.b"),END);
        assertEquals("hour",request.getString("period"));
        assertEquals(2,request.getJSONArray("statistic_ids").length());
        assertEquals(24*H,java.time.Instant.parse(request.getString("end_time")).toEpochMilli()-java.time.Instant.parse(request.getString("start_time")).toEpochMilli());
    }
}
