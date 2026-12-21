package pl.mateusz.helios;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Covers the HELIOS label with an unlock target. The activity eats the entire gesture, including the final UP. */
final class ChildLockView extends FrameLayout {
    private final ChildLockHold hold=new ChildLockHold();
    private final LinearLayout target;
    private final IconView icon;
    private final Ring ring;
    private final TextView label,hint;
    private Runnable unlock;
    private final Runnable hideHint;
    private final Runnable progress=()->advance(SystemClock.uptimeMillis());
    private int lastSecond=-1;

    ChildLockView(Context context){
        super(context);
        MenuViews ui=new MenuViews(context);
        target=ui.box(true);
        target.setGravity(Gravity.CENTER_VERTICAL);
        target.setPadding(ui.px(8),0,0,0);
        target.setContentDescription(I18n.t("Tryb dziecięcy. Przytrzymaj kłódkę przez 5 s."));
        target.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        addView(target,new LayoutParams(ui.px(92),ui.px(52),Gravity.TOP|Gravity.START));
        FrameLayout face=ui.add(target,new FrameLayout(context),52,52);
        icon=ui.icon("mdi:lock",ui.theme.accent);
        face.addView(icon,new LayoutParams(ui.px(24),ui.px(24),Gravity.CENTER));
        ring=new Ring(context);
        face.addView(ring,new LayoutParams(-1,-1));
        label=ui.add(target,ui.label("",17,false),-2,-1);
        hint=ui.label("",17,false);
        hint.setGravity(Gravity.CENTER);
        hint.setMaxLines(2);
        hint.setPadding(ui.px(18),ui.px(12),ui.px(18),ui.px(12));
        LayoutParams bubble=new LayoutParams(-2,-2,Gravity.TOP|Gravity.START);
        bubble.setMargins(ui.px(10),ui.px(60),ui.px(10),0);
        addView(hint,bubble);
        hideHint=()->hint.setVisibility(GONE);
        setVisibility(GONE);
        applyTheme();
    }
    void applyTheme(){
        Theme theme=Theme.current();
        icon.set("mdi:lock",theme.accent);
        label.setTextColor(theme.accent);
        hint.setTextColor(theme.text);
        hint.setBackground(Theme.card(theme.background,theme.accent,1,Theme.dp(getContext(),12)));
        ring.invalidate();
    }
    boolean active(){return unlock!=null;}
    boolean holding(){return hold.holding();}
    /** A non-null callback arms the lock. Clearing it also retires any pending animation. */
    void setLock(Runnable onUnlock){
        unlock=onUnlock;
        cancel();
        setVisibility(active()?VISIBLE:GONE);
        if(active())explain();
    }
    void cancel(){
        hold.cancel();
        removeCallbacks(progress);removeCallbacks(hideHint);
        hint.setVisibility(GONE);
        lastSecond=-1;
        ring.fraction=0;ring.invalidate();
        MenuViews.text(label,"5 s");
    }
    private void explain(){
        removeCallbacks(hideHint);
        MenuViews.text(hint,I18n.t("Tryb dziecięcy. Przytrzymaj kłódkę przez 5 s."));
        hint.setVisibility(VISIBLE);
        postDelayed(hideHint,2600);
    }
    private boolean inside(float x,float y){
        return x>=target.getLeft()&&x<target.getRight()&&y>=target.getTop()&&y<target.getBottom();
    }
    void touch(MotionEvent event){
        int action=event.getActionMasked();
        if(action==MotionEvent.ACTION_DOWN){
            cancel();
            hold.begin(event.getEventTime(),inside(event.getX(),event.getY()));
            if(hold.holding())advance(event.getEventTime());else explain();
            return;
        }
        if(!hold.holding())return;
        if(action==MotionEvent.ACTION_CANCEL||action==MotionEvent.ACTION_POINTER_DOWN||action==MotionEvent.ACTION_POINTER_UP){
            cancel();return;
        }
        // Android can deliver several moves at once. Moving out and back within one batch breaks the hold too.
        for(int i=0;i<event.getHistorySize();i++)hold.check(inside(event.getHistoricalX(i),event.getHistoricalY(i)),event.getPointerCount());
        hold.check(inside(event.getX(),event.getY()),event.getPointerCount());
        if(!hold.holding()){cancel();return;}
        if(action==MotionEvent.ACTION_UP){
            if(hold.complete(event.getEventTime()))unlock.run();
            else{cancel();explain();}
        }
    }
    private void advance(long now){
        if(!hold.holding()||!active())return;
        if(hold.complete(now)){unlock.run();return;}
        long remaining=hold.remaining(now);
        int second=(int)((remaining+999)/1000);
        if(second!=lastSecond){
            lastSecond=second;
            MenuViews.text(label,second+" s");
            MenuViews.text(hint,I18n.t("Odblokowanie za ")+second+" s");
            hint.setVisibility(VISIBLE);
        }
        ring.fraction=1f-remaining/(float)ChildLockHold.DURATION_MS;
        ring.invalidate();
        postOnAnimation(progress);
    }
    @Override protected void onDetachedFromWindow(){cancel();super.onDetachedFromWindow();}

    private static final class Ring extends View {
        private final Paint stroke=new Paint(Paint.ANTI_ALIAS_FLAG);
        float fraction;
        Ring(Context context){
            super(context);
            stroke.setStyle(Paint.Style.STROKE);stroke.setStrokeCap(Paint.Cap.ROUND);
        }
        @Override protected void onDraw(Canvas canvas){
            float d=getWidth()/52f;
            stroke.setStrokeWidth(3*d);stroke.setColor(Theme.current().raised);
            canvas.drawCircle(26*d,26*d,20*d,stroke);
            stroke.setColor(Theme.current().accent);
            canvas.drawArc(6*d,6*d,46*d,46*d,-90,360*fraction,false,stroke);
        }
    }
}
