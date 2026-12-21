package pl.mateusz.helios;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.function.LongConsumer;

/**
 * The banner from HA (SPEC 0.22 pkt 3.1): a strip from the top over the dashboard and over any panel already open, in its
 * own window so it never closes or reshapes what is underneath. A tap anywhere on it closes it and goes no further; touches
 * outside it reach the windows below. A panel opened while it is up would stack above it (the newest window wins), so the
 * activity calls raise() when it loses focus to that panel.
 * ponytail: a dialog opened from inside an open panel (a confirmation) takes no focus from the activity and may still
 * cover it; re-raising on every window would need hooks in each dialog.
 */
final class BannerWindow {
    private final Activity activity;private final LongConsumer onTap;
    private final android.graphics.Typeface sans;
    private Dialog dialog;private long shownId=-1;private ImageView picture;
    private BannerModel.Banner shown;private String shownReceived;private Bitmap shownBitmap;
    private long droppedId=-1; // the banner whose picture failed: text only from then on, also when raised or shown later

    BannerWindow(Activity activity,LongConsumer onTap){
        this.activity=activity;this.onTap=onTap;
        sans=android.graphics.Typeface.createFromAsset(activity.getAssets(),"Geist.ttf");
    }

    private boolean childMode;
    void childMode(boolean locked){
        if(childMode==locked)return;
        childMode=locked;
        if(isShowing())raise();
    }
    boolean isShowing(){return dialog!=null&&dialog.isShowing();}

    /** Shows the banner, or keeps the one already up; a different banner replaces the window. */
    void show(BannerModel.Banner banner,String received,Bitmap bitmap){
        if(dialog!=null&&shownId==banner.id){picture(banner.id,bitmap);return;}
        hide();
        shown=banner;shownReceived=received;shownBitmap=bitmap;
        Theme t=Theme.current();
        int sw=activity.getResources().getDisplayMetrics().widthPixels,sh=activity.getResources().getDisplayMetrics().heightPixels;
        boolean withPicture=banner.imageEntity!=null&&droppedId!=banner.id;
        int height=withPicture?sh/2:sh/4,pad=px(12);
        LinearLayout root=new LinearLayout(activity);root.setOrientation(LinearLayout.HORIZONTAL);root.setGravity(Gravity.CENTER_VERTICAL);
        root.setPadding(pad,pad,pad,pad);root.setBackground(Theme.card(t.surface,t.accent,px(2),px(Theme.RADIUS)));
        String spoken=banner.title+(banner.message==null?"":". "+banner.message);
        root.setContentDescription(childMode?spoken:spoken+". "+I18n.t("Stuknij, aby zamknąć."));
        final long id=banner.id;
        if(!childMode)root.setOnClickListener(v->onTap.accept(id));
        picture=null;
        if(withPicture){
            picture=new ImageView(activity);picture.setScaleType(ImageView.ScaleType.FIT_CENTER); // the whole scene: a cropped face is the one thing this is for
            picture.setBackground(Theme.card(t.raised,px(10)));
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(Math.round(sw*.45f),-1);lp.rightMargin=pad;root.addView(picture,lp);
        }
        LinearLayout text=new LinearLayout(activity);text.setOrientation(LinearLayout.VERTICAL);
        boolean message=banner.message!=null&&!banner.message.isEmpty();
        // The text-only banner is 120 grid units high even on the 240 dpi clock.
        TextView title=line(banner.title,24,t.text,withPicture?3:message?1:2);
        title.setTypeface(sans,android.graphics.Typeface.BOLD);
        text.addView(title);
        if(message)text.addView(line(banner.message,17,t.text,withPicture?4:2));
        text.addView(line(received,14,t.muted,1));
        root.addView(text,new LinearLayout.LayoutParams(0,-2,1));
        dialog=new Dialog(activity);dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);dialog.setCancelable(false);
        dialog.setContentView(root);
        Window w=dialog.getWindow();
        if(w!=null){
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            // not modal, not focusable: the dashboard and an open panel keep their touches, keys and focus
            w.addFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL|WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE);
            // The unlock target must remain visible and reachable during a banner, even one with a photo.
            if(childMode)w.addFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE);
            w.setGravity(childMode?Gravity.BOTTOM:Gravity.TOP);
            WindowManager.LayoutParams lp=w.getAttributes();lp.width=WindowManager.LayoutParams.MATCH_PARENT;lp.height=height;lp.y=0;w.setAttributes(lp);
        }
        shownId=id;
        dialog.show();
        picture(id,bitmap);
    }
    /** The picture arrives after the banner; only for the banner it was fetched for. */
    void picture(long id,Bitmap bitmap){if(dialog!=null&&shownId==id&&picture!=null&&bitmap!=null){shownBitmap=bitmap;picture.setImageBitmap(bitmap);}}
    /** The picture could not be loaded (SPEC 0.22 pkt 3.2): the banner stays with its text, at the text-only height. */
    void dropPicture(long id){
        droppedId=id;
        if(dialog!=null&&shownId==id&&picture!=null){BannerModel.Banner b=shown;String r=shownReceived;hide();show(b,r,null);}
    }
    /** Back above a window opened after it (SPEC 0.22 pkt 3.1): the same banner, a new window, so it is the newest again. */
    void raise(){
        if(!isShowing())return;
        BannerModel.Banner b=shown;String r=shownReceived;Bitmap p=shownBitmap;
        hide();show(b,r,p);
    }
    void hide(){
        if(dialog==null)return;
        Dialog d=dialog;dialog=null;shownId=-1;picture=null;shown=null;shownReceived=null;shownBitmap=null;
        try{d.dismiss();}catch(RuntimeException ignored){} // the activity may already be going
    }
    private TextView line(String value,int size,int color,int maxLines){
        TextView v=new TextView(activity);
        v.setText(value);v.setTypeface(sans);v.setIncludeFontPadding(false);
        v.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,px(size));
        v.setTextColor(color);v.setMaxLines(maxLines);v.setEllipsize(TextUtils.TruncateAt.END);
        return v;
    }
    private int px(int units){
        android.util.DisplayMetrics metrics=activity.getResources().getDisplayMetrics();
        return Math.round(units*DashboardView.scale(metrics.widthPixels,metrics.heightPixels));
    }
}
