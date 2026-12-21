package pl.mateusz.helios;

import java.time.Instant;
import java.util.Arrays;
import java.util.Collection;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** At most one hourly value per bucket, with gaps for missing samples. No raw history on the clock. */
final class SensorTrend {
    static final int HOURS=24;
    static final long HOUR=3600000L;
    final float[] values;
    final int samples;
    final float low,high;
    private SensorTrend(float[] values){
        this.values=values;
        int n=0;
        float min=Float.POSITIVE_INFINITY,max=Float.NEGATIVE_INFINITY;
        for(float y:values)if(Float.isFinite(y)){
            n++;min=Math.min(min,y);max=Math.max(max,y);
        }
        samples=n;low=min;high=max;
    }
    static long until(long now){return now/HOUR*HOUR;}
    static JSONObject request(Collection<String> entities,long end) throws JSONException {
        return new JSONObject().put("type","recorder/statistics_during_period")
                .put("start_time",Instant.ofEpochMilli(end-HOURS*HOUR).toString())
                .put("end_time",Instant.ofEpochMilli(end).toString())
                .put("period","hour").put("types",new JSONArray().put("mean").put("state"))
                .put("statistic_ids",new JSONArray(entities));
    }
    static SensorTrend parse(JSONArray rows,long end){
        float[] data=new float[HOURS];
        Arrays.fill(data,Float.NaN);
        long from=end-HOURS*HOUR;
        if(rows!=null)for(int i=0;i<Math.min(rows.length(),HOURS+2);i++){
            JSONObject row=rows.optJSONObject(i);
            if(row==null||!(row.opt("start") instanceof Number))continue;
            long time=row.optLong("start",-1);
            if(time<from||time>=end)continue;
            Object number=row.opt("mean");
            if(!(number instanceof Number))number=row.opt("state");
            if(!(number instanceof Number))continue;
            float v=((Number)number).floatValue();
            if(Float.isFinite(v))data[(int)((time-from)/HOUR)]=v;
        }
        return new SensorTrend(data);
    }
    float height(int index){
        if(!Float.isFinite(values[index]))return Float.NaN;
        return high==low?.5f:(float)(((double)values[index]-low)/((double)high-low));
    }
}
