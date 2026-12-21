package pl.mateusz.helios;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.ScaleDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import java.util.function.Consumer;

/** Controls for the pull-out menu use the same 480-unit short side as the clock face, independent of Android density. */
final class MenuViews {
    final Context context;
    final Theme theme=Theme.current();
    private final Typeface sans;
    private final float scale;
    MenuViews(Context context){
        this.context=context;
        android.util.DisplayMetrics metrics=context.getResources().getDisplayMetrics();
        scale=DashboardView.scale(metrics.widthPixels,metrics.heightPixels);
        sans=Typeface.createFromAsset(context.getAssets(),"Geist.ttf");
    }
    int px(int units){return Math.round(units*scale);}
    LinearLayout box(boolean horizontal){
        LinearLayout row=new LinearLayout(context);
        row.setOrientation(horizontal?LinearLayout.HORIZONTAL:LinearLayout.VERTICAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBaselineAligned(false);
        return row;
    }
    <T extends View> T add(LinearLayout parent,T child,int width,int height){
        parent.addView(child,new LinearLayout.LayoutParams(width<0?width:px(width),height<0?height:px(height)));
        return child;
    }
    <T extends View> T fill(LinearLayout parent,T child,int height){
        parent.addView(child,new LinearLayout.LayoutParams(0,height<0?height:px(height),1));
        return child;
    }
    void gap(LinearLayout parent,int size){add(parent,new View(context),size,size);}
    LinearLayout group(LinearLayout parent){
        LinearLayout group=add(parent,box(false),-1,-2);
        group.setBackground(Theme.card(theme.surface,px(18)));
        return group;
    }
    void line(LinearLayout parent){
        View line=new View(context);
        line.setBackgroundColor(Theme.composite(theme.muted,.13f,theme.surface));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,Math.max(1,px(1)));
        lp.setMarginStart(px(54));lp.setMarginEnd(px(18));
        parent.addView(line,lp);
    }
    TextView label(String text,int size,boolean muted){
        TextView t=Theme.label(context,text,size,muted);
        t.setTypeface(sans);t.setTextSize(TypedValue.COMPLEX_UNIT_PX,px(size));
        t.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);
        t.setMaxLines(1);t.setEllipsize(TextUtils.TruncateAt.END);
        return t;
    }
    Button button(String text,int size,Runnable click){
        Button b=Theme.button(context,text,false,px(size),px(14));
        b.setTypeface(sans,Typeface.BOLD);
        b.setMaxLines(1);b.setEllipsize(TextUtils.TruncateAt.END);
        b.setMinWidth(0);b.setMinimumWidth(0);b.setMinHeight(0);b.setMinimumHeight(0);
        b.setGravity(Gravity.CENTER);b.setIncludeFontPadding(false);
        press(b,click);
        return b;
    }
    IconView icon(String name,int color){
        IconView icon=new IconView(context);
        icon.set(name,color);icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return icon;
    }
    void press(View control,Runnable click){
        control.setOnClickListener(v->click.run());
        control.setFocusable(true);
        control.setForeground(new RippleDrawable(ColorStateList.valueOf(0x40ffffff),null,Theme.card(Color.WHITE,px(14))));
        if(!(control instanceof Button))control.setAccessibilityDelegate(new View.AccessibilityDelegate(){
            @Override public void onInitializeAccessibilityNodeInfo(View v,AccessibilityNodeInfo info){
                super.onInitializeAccessibilityNodeInfo(v,info);
                info.setClassName(Button.class.getName());
            }
        });
    }
    LinearLayout iconButton(String name,String description,Runnable click){
        LinearLayout row=box(true);row.setGravity(Gravity.CENTER);
        add(row,icon(name,theme.text),26,26);
        row.setContentDescription(description);press(row,click);
        return row;
    }
    LinearLayout row(LinearLayout parent,String name,int height){
        LinearLayout row=add(parent,box(true),-1,height);
        row.setPadding(px(16),0,px(16),0);
        add(row,icon(name,theme.muted),25,25);gap(row,13);
        return row;
    }
    TextView link(LinearLayout parent,String name,String title,Runnable click){
        LinearLayout r=row(parent,name,54);
        TextView t=fill(r,label(title,17,false),-1);
        add(r,icon("mdi:chevron-right",theme.muted),23,23);
        press(r,click);
        return t;
    }
    void styleSlider(SeekBar bar){
        GradientDrawable track=Theme.card(Theme.composite(theme.muted,.25f,theme.surface),px(3));
        GradientDrawable fill=Theme.card(theme.accent,px(3));
        LayerDrawable layers=new LayerDrawable(new Drawable[]{track,new ScaleDrawable(fill,Gravity.START,1f,-1f)});
        layers.setId(0,android.R.id.background);
        layers.setId(1,android.R.id.progress);
        for(int i=0;i<2;i++){
            layers.setLayerHeight(i,px(6));
            layers.setLayerGravity(i,Gravity.FILL_HORIZONTAL|Gravity.CENTER_VERTICAL);
        }
        GradientDrawable thumb=Theme.card(theme.accent,px(9));
        thumb.setSize(px(18),px(18));
        bar.setProgressDrawable(layers);
        bar.setThumb(thumb);bar.setThumbOffset(px(9));
        bar.setPadding(px(18),0,px(18),0);
        bar.setSplitTrack(false);
    }
    static void enable(View view,boolean enabled){
        view.setEnabled(enabled);
        view.setAlpha(enabled?1f:.48f);
    }
    static void text(TextView target,String value){
        if(!value.contentEquals(target.getText()))target.setText(value);
    }

    /** Bind readback without turning an HA update into a second device command. The whole row is a touch target. */
    final class Toggle {
        final LinearLayout row;
        final Switch control;
        final TextView subtitle;
        private final IconView glyph;
        private final String onIcon,offIcon,title;
        private boolean binding;
        Toggle(LinearLayout parent,String name,String off,String title,int height,Consumer<Boolean> command){
            onIcon=name;offIcon=off;this.title=title;
            row=row(parent,name,height);
            glyph=(IconView)row.getChildAt(0);
            LinearLayout words=fill(row,box(false),-1);
            add(words,label(title,18,false),-1,-2);
            subtitle=add(words,label("",14,true),-1,-2);
            words.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            control=add(row,new Switch(context),-2,-1);
            control.setContentDescription(title);control.setShowText(false);
            GradientDrawable track=Theme.card(Color.WHITE,px(16));
            track.setSize(px(52),px(30));
            GradientDrawable thumb=Theme.card(Color.WHITE,px(12));
            thumb.setSize(px(24),px(24));
            control.setTrackDrawable(track);
            control.setThumbDrawable(new InsetDrawable(thumb,px(3)));
            control.setTrackTintList(colors(theme.accent,Theme.composite(theme.muted,.32f,theme.surface)));
            control.setThumbTintList(colors(theme.background,theme.text));
            control.setSwitchMinWidth(px(52));
            control.setOnCheckedChangeListener((button,checked)->{if(!binding)command.accept(checked);});
            row.setOnClickListener(v->{if(control.isEnabled())control.performClick();});
            row.setFocusable(false);row.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        }
        private ColorStateList colors(int on,int off){
            return new ColorStateList(new int[][]{{android.R.attr.state_checked},{}},new int[]{on,off});
        }
        void bind(boolean checked,boolean enabled,String detail){
            if(!control.isPressed()&&control.isChecked()!=checked){
                binding=true;control.setChecked(checked);binding=false;
            }
            row.setEnabled(enabled);control.setEnabled(enabled);
            control.setAlpha(enabled?1f:.45f);
            glyph.set(checked?onIcon:offIcon,checked?theme.accent:theme.muted);
            subtitle.setVisibility(detail==null?View.GONE:View.VISIBLE);
            if(detail!=null)text(subtitle,detail);
            String description=detail==null?title:title+", "+detail;
            if(!description.contentEquals(control.getContentDescription()))control.setContentDescription(description);
        }
    }
}
