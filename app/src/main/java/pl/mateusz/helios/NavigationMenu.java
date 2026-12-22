package pl.mateusz.helios;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ResolveInfo;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;
import java.util.function.Supplier;

/** A local drawer. Switching a setting never navigates away or rebuilds the page under the user's finger. */
final class NavigationMenu {
    enum Page { QUICK, DISPLAY, CONNECTIONS, SYSTEM }
    interface Actions {
        void talk();void cancel();boolean busy();boolean recording();
        boolean microphone();void microphone(boolean enabled);
        boolean quickTap();void quickTap(boolean enabled);
        ScreenBrightness brightness();void brightnessChanged();
        void pair();void update();void tools();void night();void lock();
        ScreensaverPolicy saver();void threshold(int value);boolean customThreshold();
        String bluetoothLabel();void bluetoothSettings();
    }
    private final Activity activity;
    private final Supplier<org.json.JSONObject> connection;
    private final Supplier<HeliosService> service;
    private final Executor worker;
    private final Actions actions;
    private final SharedPreferences preferences;
    private Dialog dialog;
    private MenuViews ui;
    private Page selected;
    private ScrollView scroll;
    private TextView headerStatus;
    private final Button[] tabs=new Button[Page.values().length];
    private Runnable render;
    private boolean online,lampPending;
    private String status="";

    NavigationMenu(Activity activity,Supplier<org.json.JSONObject> connection,Supplier<HeliosService> service,Executor worker,Actions actions){
        this.activity=activity;this.connection=connection;this.service=service;
        this.worker=worker;this.actions=actions;
        preferences=activity.getSharedPreferences("helios",Activity.MODE_PRIVATE);
    }
    boolean isShowing(){return dialog!=null&&dialog.isShowing();}
    Window window(){return isShowing()?dialog.getWindow():null;}
    String page(){return isShowing()?selected.name():null;}
    void show(){show(Page.QUICK);}
    void restore(String page){
        if(page==null)return;
        for(Page candidate:Page.values())if(candidate.name().equals(page))show(candidate);
    }
    private void show(Page initial){
        if(isShowing())return;
        Dialog next=new Dialog(activity);
        dialog=next;
        next.requestWindowFeature(Window.FEATURE_NO_TITLE);
        next.setCanceledOnTouchOutside(true);
        next.setOnDismissListener(d->{if(dialog==next)clear();});
        content(next);
        Window window=next.getWindow();
        if(window!=null){
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND|WindowManager.LayoutParams.FLAG_FULLSCREEN);
            window.setDimAmount(.42f);
            window.setGravity(Gravity.END|Gravity.TOP);
            window.setWindowAnimations(R.style.HeliosDrawerAnimation);
            window.getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN
                    |View.SYSTEM_UI_FLAG_HIDE_NAVIGATION|View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        }
        next.show();
        actions.brightnessChanged();
        if(window!=null)window.setLayout(Math.min(ui.px(444),activity.getResources().getDisplayMetrics().widthPixels),-1);
        select(initial);
    }
    private void content(Dialog next){
        ui=new MenuViews(activity);
        LinearLayout panel=ui.box(false);
        panel.setBackgroundColor(ui.theme.background);
        LinearLayout head=ui.add(panel,ui.box(true),-1,58);
        head.setPadding(ui.px(20),0,ui.px(6),0);
        TextView title=ui.label("HELIOS",19,false);
        title.setLetterSpacing(.15f);title.setTypeface(title.getTypeface(),Typeface.BOLD);
        ui.fill(head,title,-1);
        headerStatus=ui.add(head,ui.label("",14,true),-2,-1);
        headerStatus.setPadding(ui.px(10),0,ui.px(10),0);
        ui.press(headerStatus,()->select(Page.CONNECTIONS));
        ui.add(head,ui.iconButton("mdi:close",I18n.t("Zamknij menu"),this::close),52,52);
        LinearLayout strip=ui.add(panel,ui.box(true),-1,48);
        strip.setPadding(ui.px(12),0,ui.px(12),0);
        String[] names={I18n.t("Skróty"),I18n.t("Ekran"),I18n.t("Łączność"),I18n.t("System")};
        for(Page page:Page.values()){
            Button tab=ui.button(names[page.ordinal()],16,()->select(page));
            tabs[page.ordinal()]=ui.fill(strip,tab,-1);
        }
        scroll=new ScrollView(activity);
        scroll.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        panel.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        next.setContentView(panel);
    }
    private void select(Page page){
        if(selected==page)return;
        selected=page;
        for(int i=0;i<tabs.length;i++){
            boolean active=i==page.ordinal();
            Button tab=tabs[i];
            tab.setSelected(active);
            tab.setBackground(Theme.card(active?ui.theme.accent:Color.TRANSPARENT,ui.px(14)));
            tab.setTextColor(active?ui.theme.onColor(ui.theme.accent):ui.theme.muted);
        }
        scroll.removeAllViews();
        LinearLayout body=ui.box(false);
        body.setPadding(ui.px(14),ui.px(12),ui.px(14),ui.px(8));
        scroll.addView(body);
        switch(page){
            case DISPLAY:render=display(body);break;
            case CONNECTIONS:render=connections(body);break;
            case SYSTEM:render=system(body);break;
            default:render=quick(body);
        }
        scroll.scrollTo(0,0);
        refresh();
    }
    void status(boolean connected,String detail){
        online=connected;status=detail==null?"":detail;
        refresh();
    }
    void refresh(){
        if(!isShowing()||render==null)return;
        if(ui.theme!=Theme.current()){
            Page page=selected;
            int y=scroll.getScrollY();
            selected=null;
            content(dialog);
            select(page);
            ScrollView updated=scroll;
            if(y>0)updated.post(()->{if(updated==scroll&&selected==page)updated.scrollTo(0,y);});
            return;
        }
        MenuViews.text(headerStatus,online?I18n.t("Połączono z HA"):I18n.t("HA offline"));
        headerStatus.setTextColor(online?Theme.HA_CONNECTED:ui.theme.muted);
        render.run();
    }
    private void leave(Runnable action){close();action.run();}
    void close(){
        Dialog previous=dialog;
        clear();
        if(previous!=null)previous.dismiss();
    }
    private void clear(){
        dialog=null;render=null;selected=null;scroll=null;headerStatus=null;ui=null;
        java.util.Arrays.fill(tabs,null);
        actions.brightnessChanged();
    }

    private Runnable quick(LinearLayout body){
        LinearLayout sound=ui.group(body);
        MenuViews.Toggle mic=ui.new Toggle(sound,"mdi:microphone","mdi:microphone-off",I18n.t("Mikrofon Heliosa"),64,
                enabled->{actions.microphone(enabled);refresh();});
        ui.line(sound);
        LinearLayout volumeRow=ui.add(sound,ui.box(true),-1,48);
        LinearLayout mute=ui.add(volumeRow,ui.iconButton("mdi:volume-high",I18n.t("Wycisz"),this::mute),56,48);
        ui.fill(volumeRow,ui.label(I18n.t("Głośność"),17,false),-1);
        TextView percent=ui.add(volumeRow,ui.label("",17,false),-2,-1);
        ui.gap(volumeRow,20);
        Slider volume=new Slider(sound,I18n.t("Głośność"),0,100,percent,"%",this::volume);
        ui.gap(body,12);
        LinearLayout light=ui.group(body);
        MenuViews.Toggle lamp=ui.new Toggle(light,"mdi:lamp","mdi:lamp-outline",I18n.t("Lampka docka"),62,
                on->lamp(on,null));
        LinearLayout brightness=ui.row(light,"mdi:brightness-6",50);
        TextView level=ui.label("",16,false);
        Slider dimmer=new Slider(brightness,I18n.t("Jasność lampki"),1,10,level,"/10",v->lamp(null,v));
        ui.add(brightness,level,49,-1).setGravity(Gravity.CENTER);
        ui.gap(body,12);
        LinearLayout commands=ui.add(body,ui.box(true),-1,56);
        Button talk=ui.fill(commands,ui.button(I18n.t("Rozmowa z Nabu"),16,()->leave(actions::talk)),-1);
        ui.gap(commands,10);
        Button night=ui.fill(commands,ui.button(I18n.t("Zegar nocny"),16,()->{
            if(actions.busy()){actions.cancel();refresh();}
            else leave(actions::night);
        }),-1);
        return ()->{
            HeliosService owner=service.get();
            boolean enabled=actions.microphone(),busy=actions.busy();
            mic.bind(enabled,true,owner!=null&&Boolean.TRUE.equals(owner.micMuted())?I18n.t("Wyłączony przełącznikiem na obudowie"):null);
            MenuViews.text(talk,actions.recording()?I18n.t("Zakończ mówienie"):I18n.t("Rozmowa z Nabu"));
            MenuViews.enable(talk,enabled&&(!busy||actions.recording()));
            MenuViews.text(night,busy?I18n.t("Anuluj rozmowę"):I18n.t("Zegar nocny"));
            int value=owner==null?0:owner.volume().percent();
            volume.bind(value,owner!=null);
            boolean audible=value>0;
            ((IconView)mute.getChildAt(0)).set(audible?"mdi:volume-high":"mdi:volume-off",audible?ui.theme.muted:ui.theme.accent);
            mute.setContentDescription(audible?I18n.t("Wycisz"):I18n.t("Przywróć głośność"));
            MenuViews.enable(mute,owner!=null&&MenuSettings.muteTarget(value,remembered())!=value);
            DockController dock=owner==null?null:owner.dock();
            String reason=dock==null?I18n.t("Łączenie…"):dock.unavailable();
            if(dock!=null&&Boolean.FALSE.equals(dock.dockConnected()))reason=I18n.t("dock odłączony");
            boolean available=reason==null;
            lamp.bind(available&&Boolean.TRUE.equals(dock.ledOn()),available&&!lampPending,reason);
            brightness.setVisibility(available?View.VISIBLE:View.GONE);
            if(available)dimmer.bind(dock.ledBrightness()==null?DockController.DEFAULT_LEVEL:dock.ledBrightness(),!lampPending);
        };
    }

    private int remembered(){return preferences.getInt("menu_unmute",0);}
    private void mute(){
        HeliosService owner=service.get();
        if(owner==null)return;
        int previous=owner.volume().percent();
        int target=MenuSettings.muteTarget(previous,remembered());
        if(target!=previous)volume(target);
    }
    private void volume(int value){
        HeliosService owner=service.get();
        if(owner==null)return;
        try{
            int previous=owner.volume().percent();
            int applied=owner.volume().set(value);
            if(previous>0&&applied==0)preferences.edit().putInt("menu_unmute",previous).apply();
            else if(applied>0)preferences.edit().remove("menu_unmute").apply();
        }catch(SecurityException e){Toast.makeText(activity,I18n.t("Nie można zmienić głośności"),Toast.LENGTH_SHORT).show();}
        refresh();
    }
    /** Serialize the OEM calls off the UI thread. Only read state back into the switches after the reply. */
    private void lamp(Boolean on,Integer brightness){
        HeliosService owner=service.get();
        if(owner==null||lampPending)return;
        DockController dock=owner.dock();
        if(Boolean.TRUE.equals(on))owner.keepLamp();
        lampPending=true;
        worker.execute(()->{
            boolean failed=false;
            try{
                if(brightness!=null){
                    dock.setBrightness(brightness);
                    if(Boolean.TRUE.equals(dock.ledOn()))dock.turnOn();
                }else if(Boolean.TRUE.equals(on))dock.turnOn();
                else dock.turnOff();
            }catch(Exception e){failed=true;}
            boolean error=failed;
            activity.runOnUiThread(()->{
                lampPending=false;
                if(activity.isDestroyed())return;
                if(error)Toast.makeText(activity,I18n.t("Nie można zmienić lampki"),Toast.LENGTH_SHORT).show();
                refresh();
            });
        });
    }

    /** Preview while dragging and commit once on release. Keyboard and accessibility changes commit immediately. */
    private final class Slider implements SeekBar.OnSeekBarChangeListener {
        private final SeekBar bar;
        private final TextView label;
        private final IntFunction<String> format;
        private final IntConsumer preview,apply;
        private boolean tracking;
        Slider(LinearLayout parent,String name,int min,int max,TextView label,String suffix,IntConsumer apply){
            this(parent,name,min,max,label,v->v+suffix,null,apply);
        }
        Slider(LinearLayout parent,String name,int min,int max,TextView label,IntFunction<String> format,IntConsumer preview,IntConsumer apply){
            this.label=label;this.format=format;this.preview=preview;this.apply=apply;
            bar=new SeekBar(activity);
            bar.setContentDescription(name);bar.setMin(min);bar.setMax(max);ui.styleSlider(bar);
            if(parent.getOrientation()==LinearLayout.HORIZONTAL)ui.fill(parent,bar,-1);
            else ui.add(parent,bar,-1,48);
            bar.setOnSeekBarChangeListener(this);
        }
        void bind(int level,boolean available){
            if(tracking)return;
            bar.setEnabled(available);
            bar.setProgress(level);
            MenuViews.text(label,format.apply(level));
        }
        @Override public void onStartTrackingTouch(SeekBar s){tracking=true;}
        @Override public void onProgressChanged(SeekBar s,int value,boolean user){
            if(!user)return;
            MenuViews.text(label,format.apply(value));
            if(!tracking)apply.accept(value);
            else if(preview!=null)preview.accept(value);
        }
        @Override public void onStopTrackingTouch(SeekBar s){tracking=false;apply.accept(s.getProgress());}
    }

    private Slider screenSlider(LinearLayout parent,boolean touch){
        ScreenBrightness brightness=actions.brightness();
        LinearLayout row=ui.row(parent,touch?"mdi:brightness-7":"mdi:brightness-auto",52);
        String title=touch?I18n.t("Menu i dotyk"):I18n.t("Jasność pulpitu");
        ui.add(row,ui.label(title,16,false),128,-1);
        TextView amount=ui.label("",16,false);
        amount.setGravity(Gravity.END|Gravity.CENTER_VERTICAL);
        int step=ScreenBrightness.STEP;
        IntConsumer preview=value->{
            if(touch)brightness.setMinimum(value*step);else brightness.setPanel(value*step);
            actions.brightnessChanged();
        };
        Slider slider=new Slider(row,touch?I18n.t("Minimalna jasność menu i po dotknięciu"):title,
                touch?ScreenBrightness.MIN_TOUCH/step:0,100/step,amount,
                v->v==0?"Auto":(touch?"≥":"")+(v*step)+"%",preview,value->{
                    preview.accept(value);
                    preferences.edit().putInt(touch?ScreenBrightness.TOUCH_KEY:ScreenBrightness.PANEL_KEY,value*step).apply();
                });
        ui.add(row,amount,57,-1);
        return slider;
    }
    private Runnable display(LinearLayout body){
        LinearLayout screen=ui.group(body);
        Slider panel=screenSlider(screen,false);
        ui.line(screen);
        Slider touch=screenSlider(screen,true);
        ui.gap(body,8);
        LinearLayout adjust=ui.add(body,ui.box(true),-1,64);
        adjust.setBackground(Theme.card(ui.theme.surface,ui.px(18)));
        adjust.setPadding(ui.px(16),0,ui.px(10),0);
        LinearLayout caption=ui.fill(adjust,ui.box(false),-1);
        ui.add(caption,ui.label(I18n.t("Próg ciemności"),15,false),-1,-2);
        TextView reading=ui.add(caption,ui.label("",14,true),-1,-2);
        Button minus=ui.add(adjust,ui.button("−",23,()->step(false)),48,46);
        minus.setContentDescription(I18n.t("Zmniejsz próg"));
        TextView amount=ui.add(adjust,ui.label("",17,false),60,-1);
        amount.setGravity(Gravity.CENTER);
        Button plus=ui.add(adjust,ui.button("+",23,()->step(true)),48,46);
        plus.setContentDescription(I18n.t("Zwiększ próg"));
        ui.gap(adjust,8);
        Button reset=ui.add(adjust,ui.button(I18n.t("Użyj HA"),15,()->{actions.threshold(-1);refresh();}),84,46);
        ui.gap(body,8);
        LinearLayout switches=ui.group(body);
        MenuViews.Toggle quickTap=ui.new Toggle(switches,"mdi:gesture-tap","mdi:gesture-tap-hold",
                I18n.t("Menu po dotknięciu HELIOS"),50,enabled->{actions.quickTap(enabled);refresh();});
        ui.line(switches);
        MenuViews.Toggle lock=ui.new Toggle(switches,"mdi:shield-lock-outline","mdi:shield-lock-outline",
                I18n.t("Tryb dziecięcy"),56,on->{if(on)leave(actions::lock);});
        lock.bind(false,true,I18n.t("Przytrzymaj kłódkę przez 5 s"));
        ui.gap(body,8);
        LinearLayout choices=ui.row(ui.group(body),"mdi:translate",54);
        choices.setPadding(ui.px(16),ui.px(4),ui.px(6),ui.px(4));
        choices.setContentDescription(I18n.t("Język"));
        String[] codes={"auto","pl","en","de"};
        String[] names={"Auto","Polski","English","Deutsch"};
        for(int i=0;i<codes.length;i++){
            String code=codes[i];
            if(i>0)ui.gap(choices,2);
            Button b=ui.fill(choices,ui.button(names[i],15,()->{
                if(code.equals(I18n.choice()))return;
                I18n.choose(activity,code);
                activity.recreate();
            }),-1);
            if(i==0)b.setContentDescription(I18n.t("Automatycznie"));
            b.setSelected(code.equals(I18n.choice()));
            b.setBackground(Theme.card(b.isSelected()?ui.theme.accent:Color.TRANSPARENT,ui.px(12)));
            b.setTextColor(b.isSelected()?ui.theme.onColor(ui.theme.accent):ui.theme.text);
        }
        return ()->{
            ScreenBrightness brightness=actions.brightness();
            panel.bind(brightness.panel()/ScreenBrightness.STEP,true);
            touch.bind(brightness.minimum()/ScreenBrightness.STEP,true);
            quickTap.bind(actions.quickTap(),true,I18n.t("Przytrzymanie zawsze działa"));
            ScreensaverPolicy saver=actions.saver();
            MenuViews.text(reading,saver.luxKnown()?I18n.t("Teraz ")+saver.lux()+" lx":I18n.t("brak odczytu"));
            int value=saver.darkEnter();
            MenuViews.text(amount,value+" lx");
            MenuViews.enable(minus,MenuSettings.lightStep(value,false)!=value);
            MenuViews.enable(plus,MenuSettings.lightStep(value,true)!=value);
            MenuViews.enable(reset,actions.customThreshold());
        };
    }
    private void step(boolean increase){
        actions.threshold(MenuSettings.lightStep(actions.saver().darkEnter(),increase));
        refresh();
    }
    private Runnable connections(LinearLayout body){
        LinearLayout home=ui.group(body);
        LinearLayout head=ui.row(home,"mdi:home-assistant",50);
        ui.add(head,ui.label("Home Assistant",17,false),-2,-1);
        ui.gap(head,10);
        TextView server=ui.fill(head,ui.label("",14,true),-1);
        server.setGravity(Gravity.END|Gravity.CENTER_VERTICAL);
        TextView detail=ui.add(home,ui.label("",14,true),-1,-2);
        detail.setMaxLines(2);detail.setPadding(ui.px(54),0,ui.px(14),ui.px(14));
        ui.line(home);
        TextView dashboard=ui.link(home,"mdi:view-dashboard-outline",I18n.t("Konfiguracja ekranu w HA"),()->openHa(true));
        ui.line(home);
        TextView site=ui.link(home,"mdi:home-outline",I18n.t("Strona główna HA"),()->openHa(false));
        ui.line(home);
        ui.link(home,"mdi:link-variant",I18n.t("Paruj z HA"),()->leave(actions::pair));
        ui.gap(body,12);
        LinearLayout bt=ui.row(ui.group(body),"mdi:bluetooth",62);
        LinearLayout words=ui.fill(bt,ui.box(false),-1);
        TextView bluetooth=ui.add(words,ui.label("",17,false),-1,-2);
        TextView received=ui.add(words,ui.label("",14,true),-1,-2);
        ui.add(bt,ui.icon("mdi:chevron-right",ui.theme.muted),23,23);
        ui.press(bt,()->{actions.bluetoothSettings();refresh();});
        return ()->{
            org.json.JSONObject cfg=connection.get();
            MenuViews.text(server,cfg==null?I18n.t("brak parowania"):cfg.optString("url",""));
            MenuViews.text(detail,status);
            MenuViews.enable((View)dashboard.getParent(),cfg!=null);
            MenuViews.enable((View)site.getParent(),cfg!=null);
            MenuViews.text(bluetooth,actions.bluetoothLabel());
            HeliosService owner=service.get();
            boolean scanning=owner!=null&&"scanning".equals(owner.bluetoothState());
            received.setVisibility(scanning?View.VISIBLE:View.GONE);
            if(scanning)MenuViews.text(received,MenuSettings.lastPacket(owner.bluetoothPacketAgeMs()));
        };
    }
    private Runnable system(LinearLayout body){
        LinearLayout local=ui.group(body);
        ui.link(local,"mdi:apps",I18n.t("Aplikacje"),this::apps);
        ui.line(local);
        ui.link(local,"mdi:tools",I18n.t("Narzędzia zegara"),()->leave(actions::tools));
        ui.line(local);
        TextView update=ui.link(local,"mdi:cellphone-arrow-down",I18n.t("Aktualizacja Heliosa"),()->leave(actions::update));
        ui.gap(body,12);
        LinearLayout system=ui.group(body);
        ui.link(system,"mdi:cog-outline",I18n.t("Ustawienia zegara"),()->open(new Intent(Settings.ACTION_SETTINGS)));
        ui.line(system);
        ui.link(system,"mdi:human",I18n.t("Dostępność"),()->open(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
        ui.line(system);
        ui.link(system,"mdi:home-outline",I18n.t("Ekran główny"),()->open(new Intent(Settings.ACTION_HOME_SETTINGS)));
        String version=I18n.t("Aktualizacja Heliosa")+"  ·  "+BuildConfig.VERSION_NAME;
        return ()->{
            HeliosService owner=service.get();
            boolean busy=owner!=null&&owner.updater().busy();
            MenuViews.text(update,busy?I18n.t("Trwa aktualizacja…"):version);
            MenuViews.enable((View)update.getParent(),owner!=null&&!busy);
        };
    }
    private void open(Intent intent){
        try{activity.startActivity(intent);close();}
        catch(android.content.ActivityNotFoundException|SecurityException error){unavailable();}
    }
    private void openHa(boolean dashboard){
        org.json.JSONObject config=connection.get();if(config==null){unavailable();return;}
        String base=config.optString("url","").replaceAll("/$","");
        String path=dashboard?"/"+config.optString("dashboard_path","helios-clock"):"/";
        open(new Intent(Intent.ACTION_VIEW,Uri.parse(base+path)));
    }
    private void apps(){
        Intent query=new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> resolved=activity.getPackageManager().queryIntentActivities(query,0);
        List<ResolveInfo> entries=new ArrayList<>();
        for(ResolveInfo info:resolved)if(!info.activityInfo.packageName.equals(activity.getPackageName()))entries.add(info);
        entries.sort((a,b)->a.loadLabel(activity.getPackageManager()).toString().compareToIgnoreCase(b.loadLabel(activity.getPackageManager()).toString()));
        if(entries.isEmpty()){unavailable();return;}
        String[] labels=new String[entries.size()];
        for(int i=0;i<labels.length;i++)labels[i]=entries.get(i).loadLabel(activity.getPackageManager()).toString();
        new AlertDialog.Builder(activity).setTitle(I18n.t("Otwórz aplikację")).setItems(labels,(d,index)->{
            ResolveInfo selected=entries.get(index);
            open(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setClassName(selected.activityInfo.packageName,selected.activityInfo.name));
        }).setNegativeButton(I18n.t("Wróć"),null).show();
    }
    private void unavailable(){Toast.makeText(activity,I18n.t("Zegar nie udostępnia tego ekranu lub aplikacji."),Toast.LENGTH_LONG).show();}
}
