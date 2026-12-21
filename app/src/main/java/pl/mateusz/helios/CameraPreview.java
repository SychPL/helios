package pl.mateusz.helios;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;
import java.io.BufferedInputStream;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import org.json.JSONObject;

/** A user-opened, time-limited camera preview. Only one decoded frame can wait for the UI. */
final class CameraPreview {
    final Dialog dialog;
    private static final long LIMIT_MS=60000, FRAME_MS=200;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final ExecutorService pictures;
    private final AtomicBoolean rendering=new AtomicBoolean();
    private final ImageView view;
    private final TextView label;
    private final String entity,name,liveLabel;
    private final Runnable expire;
    private volatile HttpURLConnection stream;
    private volatile boolean closed;

    CameraPreview(Activity activity,ExecutorService pictures,String entity,String name,Runnable close){
        this.pictures=pictures;this.entity=entity;this.name=name;this.expire=close;
        liveLabel=caption(I18n.t("Podgląd na żywo"));
        dialog=new Dialog(activity,android.R.style.Theme_Material_NoActionBar_Fullscreen);
        FrameLayout root=new FrameLayout(activity);
        root.setBackgroundColor(Color.BLACK);
        root.setOnClickListener(v->close.run());
        view=new ImageView(activity);
        view.setScaleType(ImageView.ScaleType.FIT_CENTER);
        root.addView(view,new FrameLayout.LayoutParams(-1,-1));
        label=Theme.label(activity,caption(I18n.t("Łączenie…")),16,false);
        label.setTextColor(Color.WHITE);label.setMaxLines(1);label.setEllipsize(android.text.TextUtils.TruncateAt.END);
        label.setBackground(Theme.card(0xdd16191e,Theme.dp(activity,12)));
        int pad=Theme.dp(activity,12);
        label.setPadding(pad,pad/2,pad,pad/2);
        FrameLayout.LayoutParams top=new FrameLayout.LayoutParams(-2,-2,Gravity.TOP|Gravity.START);
        top.setMargins(pad,pad,6*pad,0);root.addView(label,top);
        TextView x=Theme.label(activity,"×",30,false);
        x.setTextColor(Color.WHITE);x.setGravity(Gravity.CENTER);x.setBackground(Theme.card(0xdd16191e,2*pad));
        x.setContentDescription(I18n.t("Zamknij"));x.setOnClickListener(v->close.run());
        FrameLayout.LayoutParams corner=new FrameLayout.LayoutParams(4*pad,4*pad,Gravity.TOP|Gravity.END);
        corner.setMargins(0,pad,pad,0);root.addView(x,corner);
        dialog.setContentView(root);
        Window window=dialog.getWindow();
        if(window!=null)window.getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_FULLSCREEN|View.SYSTEM_UI_FLAG_HIDE_NAVIGATION|View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        dialog.setOnDismissListener(d->stop());
    }

    // Put the status first so even a long entity name cannot hide the distinction between a stream and a still.
    private String caption(String status){return status+"  ·  "+name;}

    void show(JSONObject connection){
        dialog.show();
        main.postDelayed(expire,LIMIT_MS);
        pictures.execute(()->read(connection));
    }

    void stop(){
        if(closed)return;
        closed=true;
        main.removeCallbacks(expire);
        view.setImageDrawable(null);
        HttpURLConnection c=stream;
        if(c!=null)try{pictures.execute(c::disconnect);}catch(RejectedExecutionException ignored){}
    }

    private void read(JSONObject conn){
        if(closed)return;
        HttpURLConnection c=null;
        boolean received=false;
        try{
            URI origin=URI.create(conn.optString("url",""));
            c=(HttpURLConnection)new URL(origin.getScheme()+"://"+origin.getRawAuthority()+CameraFrames.path(entity)).openConnection();
            stream=c;
            if(closed)return;
            c.setInstanceFollowRedirects(false);
            c.setUseCaches(false);
            c.setConnectTimeout(5000);c.setReadTimeout(12000);
            c.setRequestProperty("Authorization","Bearer "+conn.optString("token",""));
            if(c.getResponseCode()!=200||c.getContentType()==null
                    ||!c.getContentType().toLowerCase(java.util.Locale.ROOT).startsWith("multipart/"))throw new IOException();
            try(BufferedInputStream input=new BufferedInputStream(c.getInputStream(),65536)){
                long next=0;
                while(!closed){
                    byte[] data=CameraFrames.next(input);
                    long now=SystemClock.elapsedRealtime();
                    if(closed||now<next||!rendering.compareAndSet(false,true))continue;
                    next=now+FRAME_MS;
                    Bitmap frame=HeliosService.decodeScaled(data,1024);
                    if(frame==null)throw new IOException();
                    received=true;
                    main.post(()->{
                        if(!closed){
                            view.setImageBitmap(frame);
                            if(!liveLabel.contentEquals(label.getText()))label.setText(liveLabel);
                        }
                        rendering.set(false);
                    });
                }
            }
        }catch(IOException|RuntimeException ignored){
            // A camera may only implement snapshots. Never label a stale or single frame as live.
        }finally{
            stream=null;
            if(c!=null)c.disconnect();
        }
        if(closed)return;
        Bitmap fallback=null;
        if(!received)try{fallback=HeliosService.fetchPicture(conn,BannerModel.imagePath(entity),1024);}
        catch(IOException|RuntimeException ignored){}
        Bitmap still=fallback;
        boolean haveFrame=received||still!=null;
        main.post(()->{
            if(closed)return;
            if(still!=null)view.setImageBitmap(still);
            label.setText(caption(haveFrame?I18n.t("Ostatni kadr"):I18n.t("Kamera niedostępna")));
        });
    }
}
