package pl.mateusz.helios;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;

/** A 24-hour sparkline. Dots stay separate when HA has missing intervals. */
final class TrendView extends View {
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
    private SensorTrend data;
    private int accent,muted;
    private float scale=1;
    TrendView(Context context){super(context);paint.setStrokeCap(Paint.Cap.ROUND);}
    void update(SensorTrend next,int accent,int muted,float scale){
        if(this.data==next&&this.accent==accent&&this.muted==muted&&this.scale==scale)return;
        this.data=next;this.accent=accent;this.muted=muted;this.scale=scale;invalidate();
    }
    @Override protected void onDraw(Canvas c){
        super.onDraw(c);
        float w=getWidth(),h=getHeight(),pad=4*scale;
        if(w<50*scale||h<14*scale)return;
        paint.setColor(muted);paint.setTextSize(13*scale);
        if(data==null||data.samples<2){
            c.drawText(data==null?"24 h …":I18n.t("Brak statystyk 24 h"),0,h*.5f+4*scale,paint);return;
        }
        c.drawText("24 h",0,h*.5f+4*scale,paint);
        float start=39*scale,step=(w-pad-start)/(SensorTrend.HOURS-1);
        paint.setColor(accent);paint.setStrokeWidth(2.4f*scale);
        float last=Float.NaN;
        for(int i=0;i<SensorTrend.HOURS;i++){
            float x=start+i*step,y=h-pad-data.height(i)*(h-2*pad);
            if(Float.isFinite(y)){
                if(Float.isFinite(last))c.drawLine(x-step,last,x,y,paint);
                c.drawCircle(x,y,i==SensorTrend.HOURS-1?3.5f*scale:1.55f*scale,paint);
            }
            last=y;
        }
    }
}
