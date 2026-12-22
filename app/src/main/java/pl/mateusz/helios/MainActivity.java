package pl.mateusz.helios;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.IBinder;
import android.content.pm.PackageManager;
import android.os.*;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import org.json.JSONObject;
import java.io.*;
import java.net.*;
import java.text.SimpleDateFormat;
import java.time.ZoneId;
import java.util.*;
import java.util.concurrent.*;

public final class MainActivity extends Activity implements AssistClient.Listener {
    static{System.setProperty("http.keepAlive","false");} // before the first HTTP request in the process: OkHttp reads it once when its pool is created
    private final Handler main=new Handler(Looper.getMainLooper());
    private final ScreenBrightness brightness=new ScreenBrightness();
    @Override public boolean dispatchTouchEvent(android.view.MotionEvent event){
        contactAt=SystemClock.uptimeMillis();
        int action=event.getActionMasked();
        if(action==android.view.MotionEvent.ACTION_DOWN)swallowGesture=false;
        if(childLock!=null&&childLock.active()){
            if(action==android.view.MotionEvent.ACTION_DOWN){
                swallowGesture=true;
                if(dashboard.nightVisible()){wakePanel();return true;}
                screensaver.interaction();boostBrightness();
            }
            childLock.touch(event);
            if(action==android.view.MotionEvent.ACTION_UP||action==android.view.MotionEvent.ACTION_CANCEL)swallowGesture=false;
            return true;
        }
        if(action==android.view.MotionEvent.ACTION_DOWN&&dashboard!=null)dashboard.touched(); // before the night clock swallows the gesture
        // The touch that ends the night clock only wakes the panel (SPEC 0.13 pkt 5): the whole gesture is
        // swallowed, not just its first event, or the finger would still land on whatever tile is underneath.
        if(dashboard!=null&&dashboard.nightVisible()){
            if(action==android.view.MotionEvent.ACTION_DOWN){swallowGesture=true;wakePanel();}
            if(swallowGesture){if(action==android.view.MotionEvent.ACTION_UP||action==android.view.MotionEvent.ACTION_CANCEL)swallowGesture=false;return true;}
        }
        if(swallowGesture){if(action==android.view.MotionEvent.ACTION_UP||action==android.view.MotionEvent.ACTION_CANCEL)swallowGesture=false;return true;}
        if(action==android.view.MotionEvent.ACTION_DOWN){screensaver.interaction();boostBrightness();}
        return super.dispatchTouchEvent(event);
    }
    private boolean swallowGesture;
    private void readSystemBrightness(){
        // Snapshot Android's level before overriding a window. Never feed an override back into the next level.
        try{brightness.baseline(android.provider.Settings.System.getInt(getContentResolver(),
                android.provider.Settings.System.SCREEN_BRIGHTNESS,102));}
        catch(SecurityException ignored){/* Keep the last reading. */}
    }
    private void boostBrightness(){
        readSystemBrightness();
        brightness.touch(SystemClock.elapsedRealtime());
        updateBrightness();
    }
    private static void setBrightness(android.view.Window window,float value){
        if(window==null)return;
        WindowManager.LayoutParams params=window.getAttributes();
        if(params.screenBrightness==value)return;
        params.screenBrightness=value;
        window.setAttributes(params);
    }
    /** The panel timer must never dim a dialog that is still being used, or brighten the night clock. */
    private void updateBrightness(){
        if(navigation==null||isDestroyed())return;
        boolean controls=navigation.isShowing()||panel!=null||onboardingDialog!=null
                ||(library!=null&&library.isShowing())||dashboard.musicOverlay().isOpen();
        boolean dim=screensaver.manual()||screensaver.mode()==ScreensaverPolicy.Mode.DARK;
        float value=!resumed?ScreenBrightness.SYSTEM:screensaver.light()&&dashboard.nightVisible()?ScreenBrightness.LIGHT:brightness.resolve(SystemClock.elapsedRealtime(),controls,dashboard.nightVisible(),dim);
        setBrightness(getWindow(),value);
        setBrightness(navigation.window(),value);
        if(panel!=null)setBrightness(panel.getWindow(),value);
        if(onboardingDialog!=null)setBrightness(onboardingDialog.getWindow(),value);
    }
    private final ExecutorService network=Executors.newSingleThreadExecutor();
    // Two downloads plus the newest waiting banner. Superseded jobs must not exhaust the clock's memory.
    private final ExecutorService bannerPictures=new java.util.concurrent.ThreadPoolExecutor(2,2,30,java.util.concurrent.TimeUnit.SECONDS,
            new java.util.concurrent.ArrayBlockingQueue<>(1),new java.util.concurrent.ThreadPoolExecutor.DiscardOldestPolicy());
    private final ExecutorService tilePictures=Executors.newFixedThreadPool(2);
    private final ExecutorService diagnostics=Executors.newSingleThreadExecutor();
    private final ExecutorService audio=Executors.newSingleThreadExecutor();
    private WakeWordListener wakeListener;
    private DashboardView dashboard;
    private NavigationMenu navigation;
    private ChildLockView childLock;
    private JSONObject config;
    private HeliosService service;
    private HaDashboardClient attachedTo;
    private int attachGeneration;
    // Dashboard model: last good layout, its latest snapshot, frozen visibility and liveness.
    private DashboardSpec spec;
    private JSONObject specRaw;
    private Map<String,EntityStates.Entity> states=new HashMap<>();
    private final Map<String,Boolean> visibility=new HashMap<>();
    /** SPEC 0.20: "Zgaś" state per alerts tile, kept across drawer openings so a reopened list cannot send twice. */
    private final Map<String,Map<String,AlertsModel.OffState>> alertOffs=new HashMap<>();
    /** SPEC 0.20 pkt 4c: blink occurrences silenced with "Wycisz lampkę" (tile|condition -> its last_changed); cleared with a new document. */
    private final Map<String,Long> silencedBlinks=new HashMap<>();
    private boolean live;
    private String connectionIssue=I18n.t("Łączenie z konfiguracją ekranu w HA…"),configIssue;
    private final Set<String> pendingActions=new HashSet<>();
    private boolean fahrenheit; // HA's unit system (get_config), read once per session: the default setpoint step is 1 in °F, 0.5 in °C
    private final ServiceConnection serviceConnection=new ServiceConnection(){
        @Override public void onServiceConnected(ComponentName name,IBinder binder){
            service=((HeliosService.Local)binder).service();
            // channel thread: hand over in arrival order and answer at once; a paused panel has nobody to show it to (SPEC 0.22 pkt 2)
            service.setBannerSink(args->{if(!resumed)return "not_visible";main.post(()->onBanner(args));return null;});
            BannerModel.Banner alive=banners.current(android.os.SystemClock.elapsedRealtime());
            if(alive!=null&&alive.imageEntity!=null&&bannerPicture==null)fetchBannerPicture(alive); // recreated while a banner is up: its picture went with the old activity
            refreshBanner(); // and its blink, which the old activity ended
            if(screensaver.luxKnown())service.setLux(screensaver.lux());
            service.setOnDeviceLost(()->{if(voice!=null)voice.cancelFollowUp();});
            service.setDiagnostics(MainActivity.this::onEvent);
            service.setBluetoothListener(MainActivity.this::askBluetoothPermission);
            askBluetoothPermission();
            service.setAppearanceListener((appearance,background)->{
                applyScreensaverConfig(appearance.screensaver);
                dashboard.setBackdrop(background,appearance.image?appearance.dim:0);dashboard.applyTheme();childLock.applyTheme();navigation.refresh();});
            service.setOnDeviceChanged(id->{if(pairing&&id!=null){pairing=false;dashboard.setMessage(I18n.t("Sparowano z HA"));main.postDelayed(()->{if(!isDestroyed())dashboard.setMessage("");},4000);}});
            service.setOnConnectionChanged(()->{if(cameraPreview!=null)closePanel();config=service.connection();detachHa();if(resumed)attachHa();}); // diagnostics_url and the HA client follow every persisted change
            service.setOnAuthInvalid(()->dashboard.setMessage(I18n.t("HA odrzucił token - sparuj ponownie")));
            service.setOnChannelIssue(text->dashboard.setMessage(text));
            service.setOnStatus(text->dashboard.setMessage(text));
            service.setMusicListener(snapshot->{
                musicActive=snapshot.ui!=MusicSession.Ui.NONE; // a paused queue is still listening, so it blocks too
                dashboard.musicInfo(snapshot.remoteInfo);
                if(library!=null&&library.isShowing())dashboard.musicOverlay().closePanel();
                dashboard.musicOverlay().setSnapshot(snapshot);
            });
            dashboard.musicOverlay().setActions(new MusicOverlay.Actions(){
                // errors reach the panel through the snapshot issue (no toasts over the night screen)
                public void command(String command){service.musicCommand(command,error->{});}
                public void seek(int seconds){service.musicSeek(seconds,error->{});}
                public void mute(boolean muted){service.musicMute(muted,error->{});}
            });
            if(resumed)attachHa();
        }
        @Override public void onServiceDisconnected(ComponentName name){if(service!=null){service.setMusicListener(null);service.setBannerSink(null);}service=null;attachedTo=null;}
    };
    private final HaDashboardClient.Listener haListener=new HaDashboardClient.Listener(){
        private void update(Runnable action){final int generation=attachGeneration;main.post(()->{if(resumed&&attachedTo!=null&&generation==attachGeneration)action.run();});}
        @Override public void onDashboard(JSONObject raw,DashboardSpec received,Map<String,EntityStates.Entity> snapshot,String issue){
            update(()->{
                if(received!=null&&(specRaw==null||!raw.toString().equals(specRaw.toString()))){
                    spec=received;specRaw=raw;visibility.clear();alertOffs.clear();silencedBlinks.clear();pictureKeys.clear();pictureDue.clear();trendDue.clear();closePanel();dashboard.setSpec(spec,MainActivity.this::tap);
                    onEvent("dashboard_configured","items="+spec.items.size());
                }
                if(received==null&&specRaw==null){spec=DashboardSpec.fallback();dashboard.setSpec(spec,MainActivity.this::tap);}
                configIssue=issue;connectionIssue=null;states=snapshot;live=true;decideVisibility();dashboard.connected(true);renderDashboard();
                subscribeForecast(); // the layout names the weather entity, so the forecast can only be asked for once it is here
                scheduleDayPlans();
            });
        }
        @Override public void onStates(Map<String,EntityStates.Entity> snapshot){update(()->{states=snapshot;live=true;decideVisibility();renderDashboard();});}
        @Override public void onUnavailable(String reason){update(()->{live=false;connectionIssue=reason;dashboard.connected(false);closePanel();renderDashboard();});}
        @Override public void onSessionStarted(){main.post(()->{forecastFor=null;dashboard.tomorrow(null);readUnits();});} // subscriptions die with the session, so the next layout asks again
    };
    private Dialog panel;
    private MusicLibraryDialog library;
    private TextView panelTitle;
    private DashboardSpec.Item panelItem;
    private CameraPreview cameraPreview;
    private Runnable panelRefresh; // re-renders the open cover panel from the latest states (both rows, button availability)
    private AssistClient voice;
    private volatile boolean resumed; // read on the channel thread by the banner sink
    private boolean busy,recording,pendingVoice,pairing;
    /**
     * SPEC 0.22: banners from HA - one slot, newest wins; the picture of the banner up and its time of arrival. Static, so a
     * recreated activity (the Language entry, a system configuration change) keeps a banner HA will not send again.
     * ponytail: one process, one panel; move it into HeliosService if the app ever shows a second activity.
     */
    private static final BannerModel banners=new BannerModel();
    private static android.graphics.Bitmap bannerPicture;private static String bannerReceived="";
    /** The newest activity: a banner the channel already answered ok, posted to one being recreated, is handed on to it. */
    private static java.lang.ref.WeakReference<MainActivity> current=new java.lang.ref.WeakReference<>(null);
    private BannerWindow bannerWindow;
    private final Runnable bannerTick=this::refreshBanner;
    /** SPEC 0.22 pkt 4, image tiles by item id: what the shown picture belongs to (an image state), when a camera is due, fetches in flight. */
    private final Map<String,String> pictureKeys=new HashMap<>();private final Map<String,Long> pictureDue=new HashMap<>();private final Set<String> pictureFetching=new HashSet<>();
    private final Map<String,Long> trendDue=new HashMap<>();
    private void refreshTrends(){
        if(!resumed||!live||spec==null||attachedTo==null||dashboard.nightVisible())return;
        long now=System.currentTimeMillis(),end=SensorTrend.until(now);
        Set<String> ids=dashboard.visibleTrends();
        ids.removeIf(id->trendDue.getOrDefault(id,0L)>now);
        if(ids.isEmpty())return;
        final DashboardSpec requested=spec;
        int generation=attachGeneration;
        for(String id:ids)trendDue.put(id,now+60000);
        try{
            attachedTo.request(SensorTrend.request(ids,end),response->{
                JSONObject result=response.optJSONObject("result");
                Map<String,SensorTrend> parsed=new HashMap<>();
                for(String id:ids)parsed.put(id,SensorTrend.parse(result==null?null:result.optJSONArray(id),end));
                main.post(()->{
                    if(isDestroyed()||generation!=attachGeneration||spec!=requested)return;
                    for(String id:ids){
                        dashboard.trend(id,parsed.get(id));
                        // HA finalizes hourly statistics shortly after the hour.
                        trendDue.put(id,result==null?now+15*60000:end+(now-end<6*60000?6*60000:SensorTrend.HOUR+6*60000));
                    }
                });
            });
        }catch(org.json.JSONException ignored){}
    }
    private final Runnable tick=new Runnable(){public void run(){
        Date now=new Date();
        Locale language=I18n.locale();
        String weekday=new SimpleDateFormat("EEEE",language).format(now),date=new SimpleDateFormat("d MMMM",language).format(now);
        TimeText.use24Hour(android.text.format.DateFormat.is24HourFormat(MainActivity.this)); // cheap: Settings.System is cached in-process
        Calendar local=Calendar.getInstance();local.setTime(now);
        String time=TimeText.is24Hour()?new SimpleDateFormat("HH:mm",Locale.ROOT).format(now)
            :TimeText.twelveHour(local.get(Calendar.HOUR_OF_DAY),local.get(Calendar.MINUTE),false,language); // the face fits the digits; no AM/PM, like Android's own clock
        dashboard.clock(time,weekday.substring(0,1).toUpperCase(language)+weekday.substring(1),date);
        forgivePhone();
        applyScreensaver();
        stepPhotos();
        updateBrightness();
        navigation.refresh();
        refreshTrends();
        refreshPictures(); // cameras are due by time, not by state
        if(resumed)main.postDelayed(this,1000);
    }};

    // --- night clock (SPEC 0.13) ---
    private final ScreensaverPolicy screensaver=new ScreensaverPolicy();
    private android.hardware.SensorManager sensors;
    private android.hardware.Sensor lightSensor;
    private boolean musicActive;
    private final android.hardware.SensorEventListener light=new android.hardware.SensorEventListener(){
        public void onSensorChanged(android.hardware.SensorEvent event){
            if(event.values.length==0)return;
            int lux=Math.round(event.values[0]);
            screensaver.lux(lux);
            if(service!=null)service.setLux(lux); // the room's light level is worth having in HA on its own
            applyScreensaver(); // a lamp switched on must not wait for the next second
        }
        public void onAccuracyChanged(android.hardware.Sensor sensor,int accuracy){}
    };
    /**
     * Why the panel must stay visible, or null when nothing needs it. A reason rather than a flag: "the night
     * clock never appears" is a question nobody can answer from a log that only says it did not.
     */
    private String panelWanted(){
        if(busy)return I18n.t("rozmowa");
        if(pairing)return I18n.t("parowanie");
        if(childLock.holding())return "unlock";
        if(musicActive&&!screensaver.manual())return I18n.t("muzyka");
        if(cameraPreview!=null)return I18n.t("Podgląd na żywo");
        if(panel!=null)return I18n.t("panel rolet");
        if(onboardingDialog!=null)return "onboarding";
        if(navigation.isShowing())return "menu";
        if(library!=null&&library.isShowing())return I18n.t("biblioteka");
        if(dashboard.musicOverlay().isOpen())return I18n.t("odtwarzacz");
        if(banners.visible(android.os.SystemClock.elapsedRealtime(),dashboard.nightVisible()))return I18n.t("baner"); // SPEC 0.22 pkt 3.4: whatever notifications_block says
        if(connectionIssue!=null)return I18n.t("brak HA: ")+connectionIssue;
        if(configIssue!=null)return I18n.t("konfiguracja: ")+configIssue;
        // A conditional tile is this panel's notification. Whether one holds the panel up is the house's call:
        // where a tile stays lit for days, blocking on it means the night clock never appears at all.
        if(!notificationsBlock)return null;
        Map<String,String> now=attention();
        if(screensaver.manual()){seenAtNight.retainAll(now.keySet());now.keySet().removeAll(seenAtNight);}
        return now.isEmpty()?null:now.values().iterator().next();
    }
    /** Warnings that were up when somebody asked for the night clock by hand: they know of these, only a new one brings the panel back. */
    private final Set<String> seenAtNight=new HashSet<>();
    /** What asks for attention now, each occurrence under a key of its own, with the words for the log. */
    private Map<String,String> attention(){
        Map<String,String> out=new LinkedHashMap<>();
        for(Map.Entry<String,Boolean> e:visibility.entrySet())if(Boolean.TRUE.equals(e.getValue()))out.put(e.getKey(),I18n.t("kafelek ")+e.getKey());
        if(spec!=null)for(DashboardSpec.Item i:spec.allItems())if(!i.sources.isEmpty()) // SPEC 0.20: an active warning on any page's alerts tile
            for(AlertsModel.Row r:new AlertsModel(i.sources,states,live).active)out.put(i.id+"|"+r.key()+"|"+r.since,I18n.t("uwagi ")+i.id);
        return out;
    }
    private String lastWait;
    private void applyScreensaver(){
        String blocked=panelWanted();
        boolean night=screensaver.update(android.os.SystemClock.elapsedRealtime(),blocked!=null);
        if(!night&&blocked==null)blocked=screensaver.environmentBlock(); // still null = simply counting down
        // Logged on change only, because the tick runs every second: enough to answer "why is it not on".
        String wait=night?null:I18n.t("tryb=")+screensaver.mode()+I18n.t(" blokada=")+(blocked==null?I18n.t("odliczanie"):blocked);
        if(wait!=null&&!wait.equals(lastWait))onEvent("screensaver_wait",wait);
        lastWait=wait;
        dashboard.nightLight(night&&screensaver.light());
        if(night==dashboard.nightVisible())return;
        dashboard.night(night);
        if(childLock.active())childLock.setVisibility(night?View.INVISIBLE:View.VISIBLE);
        refreshBanner(); // a banner that waited behind the night clock comes up with the panel (pkt 3.4)
        if(night)brightness.reset();
        stepPhotos(); // the first photo is asked for now, and the last one goes with the night clock
        updateBrightness();
        onEvent(night?"screensaver_on":"screensaver_off",I18n.t("tryb=")+screensaver.mode()+" lux="+(screensaver.luxKnown()?screensaver.lux():-1));
    }
    // --- slideshow behind the night clock of a lit room (SPEC 0.14) ---
    private final PhotoShow<android.graphics.Bitmap> photos=new PhotoShow<>();
    private String photoIssue;
    private void stepPhotos(){
        boolean allowed=photosWanted&&resumed&&config!=null&&dashboard.nightVisible()&&screensaver.photosAllowed();
        switch(photos.tick(android.os.SystemClock.elapsedRealtime(),allowed,photoSeconds*1000L)){
            case FETCH:fetchPhoto(photos.request(),photos.lastId());break;
            case SHOW:dashboard.nightPhoto(photos.current(),photoDim);break;
            case CLEAR:dashboard.nightPhoto(null,0);break;
            default:break;
        }
    }
    private final java.util.concurrent.ExecutorService photoFetch=java.util.concurrent.Executors.newSingleThreadExecutor(); // its own: HA may take 20 s over an album, and a camera tile must not wait for that
    /** A failure is a line in the log, never a word on the night clock. */
    private void fetchPhoto(int asked,String after){
        final JSONObject conn=config;final int w=dashboard.getWidth(),h=dashboard.getHeight();
        photoFetch.execute(()->{
            HeliosService.Photo photo=null;String failure=null;
            try{photo=HeliosService.fetchPhoto(conn,HeliosService.photoPath(after,w,h),Math.max(w,h),25_000);}catch(Exception e){failure=String.valueOf(e.getMessage());} // HA may have to read a whole album first
            final HeliosService.Photo result=photo;final String why=failure;
            main.post(()->{
                if(isDestroyed()||!photos.mine(asked))return;
                long now=android.os.SystemClock.elapsedRealtime();
                if(result==null)photos.failed(now,HeliosService.NO_PHOTO.equals(why)?PhotoShow.NO_ALBUM_MS:PhotoShow.RETRY_MS);
                else photos.arrived(result.bitmap,result.id,now);
                if(!java.util.Objects.equals(why,photoIssue)){photoIssue=why;onEvent("photo",why==null?"ok":"failed "+why);}
                stepPhotos();
            });
        });
    }

    // --- a knock on the casing (SPEC 0.24) ---
    /** The volume keys sit in the casing, so pressing one shakes it. The firmware tells of them by broadcast, whoever has the screen. */
    private final android.content.BroadcastReceiver volumeKeys=new android.content.BroadcastReceiver(){
        @Override public void onReceive(Context context,Intent intent){contactAt=SystemClock.uptimeMillis();}
    };
    /** A finger on the screen, a key or the microphone switch shakes the casing too; one of these so shortly before a series of knocks, or during it, is what shook it. */
    private static final long CONTACT_MS=600;
    /** A phone put down starts charging within this time; the jolt often breaks the dock's contact first, and that alone takes six seconds to come back. */
    private static final long PHONE_MS=10_000;
    private final Knock knock=new Knock();
    private long contactAt,lightKnockAt;
    private final android.hardware.SensorEventListener motion=new android.hardware.SensorEventListener(){
        @Override public void onSensorChanged(android.hardware.SensorEvent event){
            if(event.values.length<3)return;
            int knocks=knock.felt(event.timestamp/1_000_000,event.values[0],event.values[1],event.values[2]);
            if(knocks==0||service==null||!resumed||!hasWindowFocus()||childLock.active())return; // under a menu or a panel somebody is busy with the screen
            if(Math.max(contactAt,service.micFlippedAt())<SystemClock.uptimeMillis()-knock.lasted()-CONTACT_MS)onKnock(knocks);
        }
        @Override public void onAccuracyChanged(android.hardware.Sensor sensor,int accuracy){}
    };
    private void onKnock(int knocks){
        service.knocked(knocks);
        long now=android.os.SystemClock.elapsedRealtime();boolean night=dashboard.nightVisible();
        BannerModel.Banner banner=banners.current(now);
        if(banner!=null&&!banner.blink&&!banners.visible(now,night))banner=null; // it waits for someone to wake the screen: nobody has seen it yet
        CasingTap.Action action=CasingTap.decide(knocks,banner!=null||service.dock().blinking(),night,screensaver.dark()||screensaver.manual());
        onEvent("casing_tap",knocks+" "+action.name().toLowerCase(Locale.ROOT));
        if(action==CasingTap.Action.SILENCE){
            if(banner!=null)banners.dismiss(banner.id);
            silenceBlink();refreshBanner();
        }else if(action==CasingTap.Action.LIGHT){
            lightKnockAt=Boolean.TRUE.equals(service.dock().charging())?0:now;
            switchLight(now);
        }
    }
    private void switchLight(long now){screensaver.toggleLight(now);applyScreensaver();updateBrightness();}
    /** A phone put on the dock knocks as well. When its charge starts right after, what that knock did to the light is undone. */
    private void forgivePhone(){
        if(lightKnockAt==0||service==null)return;
        long now=android.os.SystemClock.elapsedRealtime();
        if(now-lightKnockAt>PHONE_MS)lightKnockAt=0;
        else if(Boolean.TRUE.equals(service.dock().charging())){lightKnockAt=0;onEvent("casing_tap","phone");switchLight(now);}
    }
    /** "Wycisz lampkę" (SPEC 0.20 pkt 4c), from the list or by a knock: the occurrences blinking now stay quiet, a new one blinks again. */
    private void silenceBlink(){
        if(spec==null)return;
        Map<String,Long> now=AlertsModel.blinkingNow(spec.allItems(),states,live,silencedBlinks);
        if(now.isEmpty())return;
        silencedBlinks.putAll(now);
        onEvent("lamp_silenced",String.join(",",now.keySet()));
        renderDashboard(); // the lamp stops now, not at the next HA delta
    }
    /** Leaves the night clock now: a touch, the wake word, anything that owes the user a visible panel. */
    private void wakePanel(){screensaver.interaction();applyScreensaver();boostBrightness();}
    /** A panel or menu just took the focus: the banner goes back above it (SPEC 0.22 pkt 3.1); the banner itself never takes focus. */
    @Override public void onWindowFocusChanged(boolean hasFocus){
        super.onWindowFocusChanged(hasFocus);
        if(!hasFocus&&childLock!=null)childLock.cancel();
        if(!hasFocus&&bannerWindow!=null)bannerWindow.raise();
        updateBrightness();
    }

    // --- banner from HA (SPEC 0.22) ---
    /** Accepted as soon as the channel said ok: a pause in between keeps it, and it shows on return if its time has not run out. */
    private void onBanner(JSONObject args){
        if(isDestroyed()){ // recreated between the channel's ok and this message: the new activity shows it, or finds it when it binds
            MainActivity next=current.get();
            if(next!=null&&next!=this&&!next.isDestroyed())next.onBanner(args);
            else{banners.accept(args,android.os.SystemClock.elapsedRealtime());bannerPicture=null;bannerReceived=TimeText.timestamp(System.currentTimeMillis(),java.util.TimeZone.getDefault(),false);}
            return;
        }
        BannerModel.Banner b=banners.accept(args,android.os.SystemClock.elapsedRealtime());
        bannerPicture=null;bannerReceived=TimeText.timestamp(System.currentTimeMillis(),java.util.TimeZone.getDefault(),false);
        onEvent("banner",(b.imageEntity==null?"":b.imageEntity+" ")+"duration_s="+(b.expiresAt-b.receivedAt)/1000+(b.wake?"":" no_wake")+(b.blink?" blink":"")+(b.sound?" sound":""));
        if(b.sound)beep(); // once, on arrival, even if the banner waits behind the night clock (pkt 3.5)
        if(b.imageEntity!=null)fetchBannerPicture(b);
        if(b.wake)wakePanel();
        refreshBanner();
    }
    /** Shows, hides or keeps the banner window for this moment, re-arms its end and sets the lamp. */
    private void refreshBanner(){
        if(bannerWindow==null)return;
        main.removeCallbacks(bannerTick);
        long now=android.os.SystemClock.elapsedRealtime();
        BannerModel.Banner b=banners.current(now);
        if(b!=null&&resumed&&banners.visible(now,dashboard.nightVisible()))bannerWindow.show(b,bannerReceived,bannerPicture);else bannerWindow.hide();
        if(b!=null)main.postDelayed(bannerTick,Math.max(1,b.expiresAt-now));else bannerPicture=null;
        updateBlink();
    }
    private void fetchBannerPicture(BannerModel.Banner b){
        final JSONObject conn=config;if(conn==null)return;
        bannerPictures.execute(()->{
            android.graphics.Bitmap bitmap=null;String failure=null;
            try{bitmap=HeliosService.fetchPicture(conn,BannerModel.imagePath(b.imageEntity),640);}catch(Exception e){failure=e.getMessage();}
            final android.graphics.Bitmap result=bitmap;final String why=failure;
            main.post(()->{
                if(isDestroyed()||bannerWindow==null)return;
                BannerModel.Banner current=banners.current(android.os.SystemClock.elapsedRealtime());
                if(current==null||current.id!=b.id){if(result==null)onEvent("banner_picture","failed "+b.imageEntity+" "+why);return;} // a newer banner took the slot
                if(result==null){onEvent("banner_picture","failed "+b.imageEntity+" "+why);bannerWindow.dropPicture(b.id);return;} // the banner stays, text only
                bannerPicture=result;bannerWindow.picture(b.id,result);
            });
        });
    }
    /**
     * Image tiles (SPEC 0.22 pkt 4): an image entity is fetched again when its state - the time of the shot - changes, never on
     * an attribute (HA turns its access_token every 5 minutes); a camera every `refresh` seconds while the panel is up.
     */
    private void refreshPictures(){
        if(spec==null||!resumed||config==null||dashboard.nightVisible()||cameraPreview!=null)return;
        long now=android.os.SystemClock.elapsedRealtime();
        for(DashboardSpec.Item i:spec.allItems()){
            if(!"image".equals(i.type)||pictureFetching.contains(i.id)||!dashboard.showing(i))continue;
            if(i.refresh>0){
                Long due=pictureDue.get(i.id);if(due!=null&&now<due)continue;
                pictureDue.put(i.id,now+i.refresh*1000L);fetchTilePicture(i);
            }else{
                EntityStates.Entity e=states.get(i.entity);
                if(e==null||!e.known()){pictureKeys.remove(i.id);continue;} // back from unavailable, even to the same shot: fetch it again
                if(e.state.equals(pictureKeys.get(i.id)))continue;
                pictureKeys.put(i.id,e.state);fetchTilePicture(i); // a failed shot is retried with the next one, not in a loop
            }
        }
    }
    private void fetchTilePicture(DashboardSpec.Item item){
        final JSONObject conn=config;pictureFetching.add(item.id);
        tilePictures.execute(()->{
            android.graphics.Bitmap bitmap=null;String failure=null;
            try{bitmap=HeliosService.fetchPicture(conn,BannerModel.imagePath(item.entity),640);}catch(Exception e){failure=e.getMessage();}
            final android.graphics.Bitmap result=bitmap;final String why=failure;
            main.post(()->{
                pictureFetching.remove(item.id);
                if(spec==null||isDestroyed())return;
                DashboardSpec.Item now=null;for(DashboardSpec.Item i:spec.allItems())if(i.id.equals(item.id))now=i;
                if(now==null||!"image".equals(now.type)||!item.entity.equals(now.entity)||config==null||!conn.optString("url").equals(config.optString("url"))||!conn.optString("token").equals(config.optString("token")))return; // the document changed under the fetch: not this tile's picture any more
                if(result==null)onEvent("tile_picture","failed "+item.entity+" "+why);
                dashboard.picture(item.id,result);
            });
        });
    }
    private void beep(){
        try{
            android.media.ToneGenerator tone=new android.media.ToneGenerator(android.media.AudioManager.STREAM_MUSIC,70);
            tone.startTone(android.media.ToneGenerator.TONE_PROP_BEEP,150);main.postDelayed(tone::release,500);
        }catch(RuntimeException ignored){} // no tone generator is a silent banner, not a failed one
    }
    /**
     * The dock lamp blinks while an important warning (SPEC 0.20 pkt 4b/4c) lasts on a visible panel, or while a banner asking
     * for it (SPEC 0.22 pkt 3.5) lives - shown, waiting behind the night clock or behind another app.
     */
    private void updateBlink(){
        if(service==null)return;
        boolean alerts=resumed&&spec!=null&&AlertsModel.blink(spec.allItems(),states,live,silencedBlinks);
        service.alertBlink(alerts||banners.blink(android.os.SystemClock.elapsedRealtime()));
    }
    private int haEnter=ScreensaverPolicy.DEFAULT_ENTER,haExit=ScreensaverPolicy.DEFAULT_EXIT;
    /** A local override belongs to this display. Clearing it restores the latest pair of thresholds sent by HA. */
    private void applyThreshold(){
        int local=getSharedPreferences("helios",MODE_PRIVATE).getInt("menu_dark_enter",-1);
        if(local<0||!screensaver.thresholds(local,local+5))screensaver.thresholds(haEnter,haExit);
    }
    private void applyScreensaverConfig(Appearance.Screensaver config){
        if(config==null)return;
        screensaver.mode(config.mode);
        screensaver.idleMs(config.idleMs);
        haEnter=config.darkEnter;haExit=config.darkExit;applyThreshold();
        photosWanted=config.photos;photoSeconds=config.photoSeconds;photoDim=config.photoDim;
        notificationsBlock=config.notificationsBlock;
        applyScreensaver();
    }
    private boolean photosWanted,notificationsBlock=true;private int photoSeconds=120,photoDim=45;

    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON|WindowManager.LayoutParams.FLAG_FULLSCREEN);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN|View.SYSTEM_UI_FLAG_HIDE_NAVIGATION|View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY|View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN|View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION|View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
        dashboard=new DashboardView(this);setContentView(dashboard);
        childLock=new ChildLockView(this);
        addContentView(childLock,new FrameLayout.LayoutParams(-1,-1));
        bannerWindow=new BannerWindow(this,id->{contactAt=SystemClock.uptimeMillis();banners.dismiss(id);onEvent("banner_closed","tap");refreshBanner();});
        current=new java.lang.ref.WeakReference<>(this);
        sensors=(android.hardware.SensorManager)getSystemService(Context.SENSOR_SERVICE);
        lightSensor=sensors==null?null:sensors.getDefaultSensor(android.hardware.Sensor.TYPE_LIGHT);
        // a clock without a working light sensor simply never dims: the panel behaves exactly as before
        haEnter=getSharedPreferences("helios",MODE_PRIVATE).getInt("dark_enter",ScreensaverPolicy.DEFAULT_ENTER);
        haExit=getSharedPreferences("helios",MODE_PRIVATE).getInt("dark_exit",ScreensaverPolicy.DEFAULT_EXIT);
        applyThreshold();
        // a killed process can leave an update file behind; the one still being handed over stays
        ApkProvider.sweep(this,ToolsBridge.pendingOpId(this));
        // and an operation we never saw the answer to is picked up again, without waiting for the menu
        if(ToolsBridge.pendingOpId(this)!=null)main.postDelayed(toolsPoll,3000);
        android.content.SharedPreferences prefs=getSharedPreferences("helios",MODE_PRIVATE);
        brightness.setPanel(prefs.getInt(ScreenBrightness.PANEL_KEY,0));
        brightness.setMinimum(prefs.getInt(ScreenBrightness.TOUCH_KEY,ScreenBrightness.DEFAULT_TOUCH));
        navigation=new NavigationMenu(this,()->config,()->service,network,new NavigationMenu.Actions(){
            public ScreenBrightness brightness(){return brightness;}
            public void brightnessChanged(){updateBrightness();}
            public void talk(){manualTalk();}
            public boolean busy(){return busy;}
            public boolean recording(){return recording;}
            public boolean microphone(){return voiceEnabled()&&checkSelfPermission(Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED;}
            public void microphone(boolean enabled){setVoiceEnabled(enabled);}
            public boolean quickTap(){return getSharedPreferences("helios",MODE_PRIVATE).getBoolean("menu_tap",false);}
            public void quickTap(boolean enabled){
                getSharedPreferences("helios",MODE_PRIVATE).edit().putBoolean("menu_tap",enabled).apply();
                bindMenu();
            }
            public String bluetoothLabel(){return MainActivity.this.bluetoothLabel();}
            public void bluetoothSettings(){MainActivity.this.bluetoothSettings();}
            public void cancel(){if(voice!=null)voice.cancel();}
            public void pair(){onboarding(false);}
            public void update(){if(service!=null)service.update();}
            public void tools(){toolsDialog();}
            public void night(){
                seenAtNight.clear();seenAtNight.addAll(attention().keySet());
                screensaver.nightNow();
                String reason=panelWanted();
                applyScreensaver();
                if(reason!=null)toast(I18n.t("Ekran pozostaje aktywny · ")+reason);
            }
            public void lock(){lockDashboard();}
            public ScreensaverPolicy saver(){return screensaver;}
            public boolean customThreshold(){return getSharedPreferences("helios",MODE_PRIVATE).contains("menu_dark_enter");}
            public void threshold(int value){
                android.content.SharedPreferences.Editor prefs=getSharedPreferences("helios",MODE_PRIVATE).edit();
                if(value<0)prefs.remove("menu_dark_enter");
                else prefs.putInt("menu_dark_enter",value);
                prefs.apply();
                applyThreshold();
                applyScreensaver();
            }
        });
        bindMenu();
        String saved=getSharedPreferences("helios",MODE_PRIVATE).getString("connection",null);
        if(saved!=null)try{config=new JSONObject(saved);}catch(Exception ignored){}
        MdiIcons.install(this); // before the cache parse: a version-6 layout names its icons by mdi: catalogue
        String cached=getSharedPreferences("helios",MODE_PRIVATE).getString("dashboard_v2",null);
        if(cached!=null)try{specRaw=new JSONObject(cached);spec=DashboardSpec.parse(specRaw);}catch(Exception ignored){specRaw=null;}
        if(spec==null){spec=DashboardSpec.fallback();configIssue=I18n.t(DashboardSpec.VERSION_ERROR);}
        dashboard.setSpec(spec,this::tap);renderDashboard();
        Intent intent=new Intent(this,HeliosService.class);
        startForegroundService(intent);bindService(intent,serviceConnection,Context.BIND_AUTO_CREATE);
        if(getSharedPreferences("helios",MODE_PRIVATE).getBoolean("child_lock",false))showChildLock(true);
        else if(config==null||config.optBoolean("auth_invalid",false))onboarding(false);
        else if(config.optInt("protocol",1)<2)onboarding(true); // paired before 0.10 with a human account's token: works, but asks for the new pairing at every start
        else if(state!=null)navigation.restore(state.getString("menu_page"));
    }
    private void lockDashboard(){
        getSharedPreferences("helios",MODE_PRIVATE).edit().putBoolean("child_lock",true).apply();
        dashboard.musicOverlay().closePanel();
        closePanel();
        suspendVoice();
        dashboard.setMessage("");
        screensaver.interaction();
        showChildLock(true);
    }
    private void showChildLock(boolean on){
        dashboard.childMode(on);
        childLock.setLock(on?this::unlockDashboard:null);
        bannerWindow.childMode(on);
    }
    private void unlockDashboard(){
        getSharedPreferences("helios",MODE_PRIVATE).edit().putBoolean("child_lock",false).apply();
        showChildLock(false);
        wakePanel();
        if(config==null||config.optBoolean("auth_invalid",false))onboarding(false);
        else if(config.optInt("protocol",1)<2)onboarding(true);
        else{startWake();askBluetoothPermission();}
    }
    private void suspendVoice(){
        stopWake();pendingVoice=false;
        if(voice!=null&&busy)voice.cancel();
        if(service!=null)service.setVoiceState("idle");
    }
    private void bindMenu(){
        boolean tap=getSharedPreferences("helios",MODE_PRIVATE).getBoolean("menu_tap",false);
        dashboard.onBrandMenu(tap,()->{if(!childLock.active())navigation.show();});
    }
    @Override protected void onSaveInstanceState(Bundle state){
        super.onSaveInstanceState(state);
        if(navigation!=null&&navigation.isShowing())state.putString("menu_page",navigation.page());
    }
    /** Back on the music full screen returns to the panel (SPEC 0.11 pkt 3.2); elsewhere the launcher behaviour stays. */
    @Override public void onBackPressed(){
        if(childLock.active())return;
        MusicOverlay overlay=dashboard.musicOverlay();
        if(overlay.closeFullscreen())return;
        if(overlay.isOpen()){overlay.closePanel();return;}
        super.onBackPressed();
    }
    @Override public void onResume(){super.onResume();resumed=true;
        // the reading from before we went away says nothing about the room we came back to
        readSystemBrightness();screensaver.forget();
        if(sensors!=null&&lightSensor!=null)sensors.registerListener(light,lightSensor,android.hardware.SensorManager.SENSOR_DELAY_NORMAL);
        android.content.IntentFilter keys=new android.content.IntentFilter("com.tonly.KEYCODE_VOLUME_UP");keys.addAction("com.tonly.KEYCODE_VOLUME_DOWN");
        registerReceiver(volumeKeys,keys);
        android.hardware.Sensor accelerometer=sensors==null?null:sensors.getDefaultSensor(android.hardware.Sensor.TYPE_ACCELEROMETER);
        if(accelerometer!=null)sensors.registerListener(motion,accelerometer,android.hardware.SensorManager.SENSOR_DELAY_FASTEST); // 100 Hz on this clock; slower would miss one light tap in three
        if(service!=null)service.checkBluetooth();
        tick.run();refreshBanner();attachHa();if(pendingVoice){pendingVoice=false;startVoice();}else startWake();askBluetoothPermission();dashboard.post(()->onEvent("dashboard_visible","width="+dashboard.getWidth()+" height="+dashboard.getHeight()+" free_mb="+getFilesDir().getUsableSpace()/1048576+" log_kb="+new java.io.File(getFilesDir(),"assist-events.jsonl").length()/1024));}
    @Override public void onPause(){resumed=false;childLock.cancel();updateBlink(); // no alert blink for a panel nobody can see or answer; a banner's own blink lasts its time
        if(cameraPreview!=null||(panel!=null&&panelItem!=null&&("climate".equals(panelItem.type)||"alerts".equals(panelItem.type))))closePanel(); // SPEC 0.20: the list too, its timers with it // SPEC 0.19: the thermostat panel goes with the app, its unsent draft dropped
        if(sensors!=null){sensors.unregisterListener(light);sensors.unregisterListener(motion);}
        unregisterReceiver(volumeKeys);
        // the night clock goes away with its dimming: hiding the layer alone would leave the panel at 0.01
        screensaver.forget();dashboard.night(false);stepPhotos();brightness.reset();updateBrightness(); // the photos go too
        if(childLock.active())childLock.setVisibility(View.VISIBLE);
        refreshBanner(); // hides the window, keeps its end (and the end of its blink) armed; back on resume if its time has not run out
        detachHa();stopWake();main.removeCallbacks(tick);if(voice!=null)voice.cancel();super.onPause();}
    @Override public void onDestroy(){main.removeCallbacks(toolsPoll);main.removeCallbacks(bannerTick);if(bannerWindow!=null)bannerWindow.hide();if(service!=null){service.setBannerSink(null);service.alertBlink(false);} // nobody left to end a blink
        if(navigation!=null)navigation.close();childLock.cancel();closePanel();closeOnboarding();if(library!=null)library.close();
        // the service outlives this activity: a listener left behind holds the old view and its bitmaps
        if(service!=null){
            service.setMusicListener(null);service.setAppearanceListener(null);service.setDiagnostics(null);
            service.setBluetoothListener(null);service.setOnDeviceLost(null);service.setOnDeviceChanged(null);
            service.setOnConnectionChanged(null);service.setOnAuthInvalid(null);service.setOnChannelIssue(null);service.setOnStatus(null);
        }
        detachHa();try{unbindService(serviceConnection);}catch(IllegalArgumentException ignored){}stopWake();if(voice!=null)voice.cancel();audio.shutdown();network.shutdownNow();bannerPictures.shutdownNow();tilePictures.shutdownNow();photoFetch.shutdownNow();diagnostics.shutdown();super.onDestroy();}
    private boolean voiceEnabled(){
        return !childLock.active()&&getSharedPreferences("helios",MODE_PRIVATE).getBoolean("voice_enabled",true);
    }
    private void setVoiceEnabled(boolean on){
        getSharedPreferences("helios",MODE_PRIVATE).edit().putBoolean("voice_enabled",on).apply();
        dashboard.setMessage("");
        if(!on){
            suspendVoice();
        }else if(checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED){
            requestMicrophone(2);
        }else startWake();
    }
    private void manualTalk(){
        if(!voiceEnabled()){Toast.makeText(this,I18n.t("Mikrofon Heliosa: wyłączony"),Toast.LENGTH_SHORT).show();return;}
        if(config==null||config.optBoolean("auth_invalid",false)){connect();return;}
        if(busy){if(recording)voice.finishSpeech();else voice.cancel();return;}
        if(checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED){requestMicrophone(1);return;}
        if(service!=null&&Boolean.TRUE.equals(service.micMuted()))toast(I18n.t("Mikrofon wyłączony przełącznikiem na obudowie")); // told, not refused: flipping it now is enough to be heard
        startVoice();
    }
    // Android drops a second request if a permission dialog is already open.
    private boolean permissionPending;
    private void requestMicrophone(int request){
        if(permissionPending||!resumed)return;
        android.content.SharedPreferences prefs=getSharedPreferences("helios",MODE_PRIVATE);
        if(prefs.getBoolean("microphone_requested",false)&&!shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)){
            openSettings(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
            return;
        }
        prefs.edit().putBoolean("microphone_requested",true).apply();
        permissionPending=true;
        requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO},request);
    }
    private void askBluetoothPermission(){
        if(!resumed||isDestroyed()||childLock.active()||permissionPending||busy||pendingVoice||service==null||!"permission".equals(service.bluetoothState()))return;
        if(checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)==PackageManager.PERMISSION_GRANTED){service.checkBluetooth();return;}
        android.content.SharedPreferences prefs=getSharedPreferences("helios",MODE_PRIVATE);
        if(prefs.getBoolean("bluetooth_requested",false))return;
        prefs.edit().putBoolean("bluetooth_requested",true).apply();
        permissionPending=true;
        requestPermissions(new String[]{Manifest.permission.ACCESS_COARSE_LOCATION,Manifest.permission.ACCESS_FINE_LOCATION},3);
    }
    private String bluetoothLabel(){
        switch(service==null?"waiting":service.bluetoothState()){
            case "permission":return I18n.t("Bluetooth · nadaj uprawnienie");
            case "location_off":return I18n.t("Bluetooth · włącz lokalizację");
            case "radio_off":return I18n.t("Bluetooth · włącz radio");
            case "scanning":return I18n.t("Bluetooth · skanowanie");
            case "busy":return I18n.t("Bluetooth · połączenie");
            case "retrying":return I18n.t("Bluetooth · ponawianie");
            case "unsupported":return I18n.t("Bluetooth · brak obsługi BLE");
            case "disabled":return I18n.t("Bluetooth · wyłączony w HA");
            default:return I18n.t("Bluetooth · oczekiwanie na HA");
        }
    }
    private void bluetoothSettings(){
        switch(service==null?"waiting":service.bluetoothState()){
            case "permission":
                if(shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_FINE_LOCATION)){
                    getSharedPreferences("helios",MODE_PRIVATE).edit().remove("bluetooth_requested").apply();
                    askBluetoothPermission();
                }else openSettings(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
                break;
            case "location_off":openSettings(android.provider.Settings.ACTION_LOCATION_SOURCE_SETTINGS);break;
            case "radio_off":openSettings(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS);break;
            default:if(service!=null)service.checkBluetooth();toast(bluetoothLabel());
        }
    }
    private void openSettings(String action){
        Intent intent=new Intent(action);
        if(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS.equals(action))
            intent.setData(android.net.Uri.parse("package:"+getPackageName()));
        try{startActivity(intent);}
        catch(android.content.ActivityNotFoundException|SecurityException e){toast(I18n.t("Nie można otworzyć ustawień Androida"));}
    }
    @Override public void onRequestPermissionsResult(int request,String[] permissions,int[] grants){
        super.onRequestPermissionsResult(request,permissions,grants);
        if(request!=1&&request!=2&&request!=3)return;
        permissionPending=false;
        if(request==3){if(service!=null)service.checkBluetooth();navigation.refresh();return;}
        if(grants.length==0||grants[0]!=PackageManager.PERMISSION_GRANTED)setVoiceEnabled(false);
        else if(request==1){if(resumed)startVoice();else pendingVoice=true;}
        else startWake();
        navigation.refresh();
        askBluetoothPermission();
    }
    private static JSONObject get(String url,String token) throws Exception{
        HttpURLConnection c=(HttpURLConnection)new URL(url).openConnection();c.setConnectTimeout(8000);c.setReadTimeout(8000);c.setInstanceFollowRedirects(false);
        if(token!=null)c.setRequestProperty("Authorization","Bearer "+token);
        try{
            if(c.getResponseCode()!=200)throw new IOException("HTTP "+c.getResponseCode());
            try(InputStream in=c.getInputStream();ByteArrayOutputStream bytes=new ByteArrayOutputStream()){
                byte[] chunk=new byte[4096];int n;while((n=in.read(chunk))!=-1){if(bytes.size()+n>65536)throw new IOException("Response too large");bytes.write(chunk,0,n);}
                return new JSONObject(bytes.toString("UTF-8"));
            }
        }finally{c.disconnect();}
    }
    private void connect(){onboarding(false);}
    /**
     * Asks HA for the daily forecast of every wide weather tile, so tomorrow needs no helper entity in HA.
     * A session carries its own subscriptions, so this runs again on every reconnect; a refusal simply leaves
     * the tile showing today.
     */
    private void subscribeForecast(){
        HaDashboardClient client=ha();
        if(client==null||spec==null)return;
        String entity=null;
        for(DashboardSpec.Item item:spec.rendered())if("weather".equals(item.type)&&item.entity!=null&&item.width>1){entity=item.entity;break;} // one forecast is all the layout has room for; an alerts stand-in counts too
        if(entity==null){forecastFor=null;dashboard.tomorrow(null);return;}
        if(entity.equals(forecastFor))return; // already subscribed on this session for this entity
        forecastFor=entity;
        final String subscribed=entity;
        client.subscribe(Tomorrow.subscribe(subscribed),
            event->{
                Tomorrow t=Tomorrow.parse(event,unitOf(subscribed),System.currentTimeMillis(),ZoneId.systemDefault());
                if(t!=null)t.entity=subscribed;
                main.post(()->{if(resumed)dashboard.tomorrow(t);});
            },
            code->main.post(()->{if(resumed){if(subscribed.equals(forecastFor))forecastFor=null;dashboard.tomorrow(null);}}));
    }
    private String forecastFor; // the weather entity whose forecast this session already asked for
    /** Response actions are read-only; a bounded refresh also catches list edits that do not change an entity state. */
    private final Runnable dayPlanRefresh=new Runnable(){public void run(){
        if(!resumed||spec==null)return;
        HaDashboardClient client=ha();
        if(client!=null&&client.live())for(DashboardSpec.Item item:spec.allItems())if("day_plan".equals(item.type))fetchDayPlan(client,item);
        main.postDelayed(this,300_000);
    }};
    private void scheduleDayPlans(){
        main.removeCallbacks(dayPlanRefresh);
        if(spec!=null)for(DashboardSpec.Item item:spec.allItems())if("day_plan".equals(item.type)){main.post(dayPlanRefresh);break;}
    }
    private void fetchDayPlan(HaDashboardClient client,DashboardSpec.Item item){
        final int generation=attachGeneration;
        final JSONObject[] results=new JSONObject[2];
        final boolean[] received={false,item.todoEntity==null};
        Runnable complete=()->{
            if(!received[0]||!received[1]||!resumed||generation!=attachGeneration||ha()!=client||spec==null||spec.item(item.id)!=item)return;
            DayPlan plan=DayPlan.fromResponses(item.calendarEntity,item.todoEntity,results[0],results[1],java.time.Instant.now(),ZoneId.systemDefault());
            dashboard.dayPlan(item.id,plan);
        };
        client.request(DayPlan.calendarRequest(item.calendarEntity,java.time.ZonedDateTime.now()),result->main.post(()->{results[0]=result;received[0]=true;complete.run();}));
        if(item.todoEntity!=null)client.request(DayPlan.todoRequest(item.todoEntity),result->main.post(()->{results[1]=result;received[1]=true;complete.run();}));
    }
    /** The unit the weather entity itself reports, so tomorrow is written the same way as today. */
    private String unitOf(String entity){
        EntityStates.Entity e=states==null?null:states.get(entity);
        String unit=e==null?null:e.attribute("temperature_unit");
        return unit==null?"":unit;
    }
    private HaDashboardClient ha(){return service==null?null:service.ha();}
    private void attachHa(){
        HaDashboardClient client=ha();
        if(client==null||client==attachedTo||!resumed)return;
        detachHa();attachGeneration++;attachedTo=client;client.attach(haListener);
        readUnits(); // onSessionStarted is not replayed to a new listener; a failure here (no session yet) is simply ignored
    }
    private void detachHa(){main.removeCallbacks(dayPlanRefresh);if(attachedTo!=null){attachedTo.detach(haListener);attachedTo=null;attachGeneration++;}live=false;}

    // --- dashboard ---
    private void renderDashboard(){
        String issue=connectionIssue!=null?connectionIssue:configIssue;
        dashboard.setIssue(issue);navigation.status(live,issue==null?I18n.t("HA: połączono, dane aktualne"):issue);
        dashboard.render(states,visibility,live);
        if(cameraPreview!=null&&!dashboard.showing(panelItem))closePanel();
        refreshPictures();
        observeAlertOffs();
        updateBlink();
        if(panelRefresh!=null)panelRefresh.run();
    }
    private String coverTitle(DashboardSpec.Item item){
        EntityStates.Entity e=states.get(item.entity);String position=e==null||!e.known()?null:e.attribute("current_position");
        return dashboardLabel(item)+(position==null?"":" · "+position.replaceAll("\\.0+$","")+"%");
    }
    /** A warning that went away ends the rest after a successful "Zgaś", also while its list is closed (SPEC 0.20 pkt 4). */
    private void observeAlertOffs(){
        if(spec==null||alertOffs.isEmpty())return;
        long now=System.currentTimeMillis();
        for(DashboardSpec.Item i:spec.allItems()){
            Map<String,AlertsModel.OffState> offs=alertOffs.get(i.id);
            if(offs!=null)for(DashboardSpec.Source src:i.sources){
                AlertsModel.OffState o=offs.get(src.whenEntity+"="+src.whenState);
                if(o!=null&&AlertsModel.cond(src,states,live)!=AlertsModel.Cond.ACTIVE)o.observe(false,now);
            }
        }
    }
    private void decideVisibility(){
        for(DashboardSpec.Item item:spec.allItems())if(item.conditional())visibility.put(item.id,item.visible(states.get(item.visibleEntity)));
    }
    private void tap(DashboardSpec.Item item){
        if(childLock.active())return;
        if(item.camera()){
            if(!live||config==null||!resumed){toast(I18n.t("Brak połączenia z Home Assistant"));return;}
            closePanel();dashboard.musicOverlay().closePanel();
            CameraPreview preview=new CameraPreview(this,tilePictures,item.entity,dashboardLabel(item),this::closePanel);
            cameraPreview=preview;panel=preview.dialog;panelItem=item;
            panel.setOnCancelListener(d->{if(cameraPreview==preview)closePanel();});
            preview.show(config);return;
        }
        ActionPolicy.Panel panel=ActionPolicy.panel(item.action);
        if(panel==ActionPolicy.Panel.SPOTIFY){
            android.content.Intent launch=getPackageManager().getLaunchIntentForPackage("com.spotify.music");
            if(launch==null){Toast.makeText(this,I18n.t("Spotify nie jest zainstalowany"),Toast.LENGTH_SHORT).show();return;}
            startActivity(launch);return;
        }
        if(panel==ActionPolicy.Panel.ASSISTANT){wakePanel();manualTalk();return;}
        if(panel==ActionPolicy.Panel.MUSIC_LIBRARY){openMusicLibrary();return;} // library and remote control depend on MA, not on HA
        if(panel==ActionPolicy.Panel.ALERTS){alertsDrawer(item);return;} // offline the list still opens: every row then says it has no data
        if(!live||ha()==null){Toast.makeText(this,I18n.t("Brak połączenia z Home Assistant"),Toast.LENGTH_SHORT).show();return;}
        EntityStates.Entity e=item.entity==null?null:states.get(item.entity);
        if(ActionPolicy.needsKnown(item.action)&&!ActionPolicy.usable(item.action,e))return; // unknown/unavailable: the tile is visible but inactive, nothing is sent (SPEC 0.9 pkt 5)
        if(panel==ActionPolicy.Panel.COVER){coverPanel(item);return;}
        if(panel==ActionPolicy.Panel.COVER_GROUP){coverGroupPanel(item);return;}
        if(panel==ActionPolicy.Panel.DETAILS){detailsPanel(item);return;}
        if(panel==ActionPolicy.Panel.CLIMATE){climatePanel(item);return;}
        ActionPolicy.Call c=ActionPolicy.call(item,dashboardLabel(item));
        if(c!=null)confirm(item,c.question,()->callEntity(item,c.entity,c.domain,c.service,null));
    }
    /** A tile's details: value plus the intents its domain allows; each button goes through the same confirmation gate as a tap would, locks always. */
    private void detailsPanel(DashboardSpec.Item item){
        closePanel();
        DetailsDialog details=new DetailsDialog(this,item,states,live,intent->{
            if(intent==ActionPolicy.Intent.CONTROLS){coverPanel(item);return;}
            ActionPolicy.Call c=ActionPolicy.call(item,intent,dashboardLabel(item));
            if(c==null)return;
            closePanel();
            confirm(item.confirm||ActionPolicy.forcedConfirm(intent),item,c.question,()->callEntity(item,c.entity,c.domain,c.service,null));
        });
        panel=details.dialog;panelItem=item;panelRefresh=()->details.refresh(states,live);
        details.dialog.setOnCancelListener(d->{panel=null;panelItem=null;panelRefresh=null;});
        details.dialog.show();
    }
    /** SPEC 0.19: the thermostat panel; every call re-checked against the entity as it is when it leaves (pkt 6). */
    private void climatePanel(DashboardSpec.Item item){
        closePanel();dashboard.musicOverlay().closePanel();
        ClimatePanel c=new ClimatePanel(this,item,dashboardLabel(item),new ClimatePanel.Host(){
            public EntityStates.Entity state(){return states.get(item.entity);}
            public boolean live(){return live;}
            public boolean fahrenheit(){return fahrenheit;}
            public String send(String service,Object value,java.util.function.Consumer<String> done){
                HaDashboardClient client=ha();
                if(!live||client==null)return I18n.t("Brak połączenia z Home Assistant");
                if(!new ClimateModel(states.get(item.entity),fahrenheit).allows(service,value))return I18n.t("Termostat nie przyjmie tej wartości");
                org.json.JSONObject data=ActionPolicy.climateData(service,value);
                if(data==null)return I18n.t("Niedozwolone polecenie");
                onEvent("service_call","climate."+service+" "+item.entity+" "+data);
                client.callService("climate",service,item.entity,data,error->main.post(()->{
                    if(error!=null){onEvent("service_error",error);if(panel==null||panelItem!=item)Toast.makeText(MainActivity.this,I18n.t("Nie wykonano: ")+error,Toast.LENGTH_LONG).show();}
                    done.accept(error);
                }));
                return null;
            }
        });
        c.onUserClose=this::closePanel; // X, back, idle: the panel flushes its draft first, then goes the ordinary way
        panel=c.dialog;panelItem=item;panelRefresh=c::refresh;
        c.show();
    }
    /** SPEC 0.20: the list behind an alerts tile; "Zgaś" is re-checked against the states at the moment it leaves. */
    private void alertsDrawer(DashboardSpec.Item item){
        closePanel();dashboard.musicOverlay().closePanel();
        AlertsDrawer d=new AlertsDrawer(this,item,new AlertsDrawer.Host(){
            public Map<String,EntityStates.Entity> states(){return states;}
            public boolean live(){return live;}
            public Map<String,AlertsModel.OffState> offs(){return alertOffs.computeIfAbsent(item.id,k->new HashMap<>());}
            public boolean blinking(){return spec!=null&&AlertsModel.blink(spec.allItems(),states,live,silencedBlinks);}
            public void silenceBlink(){MainActivity.this.silenceBlink();}
            public String act(DashboardSpec.Source src,java.util.function.Consumer<String> done){
                HaDashboardClient client=ha();
                String why=AlertsModel.actionBlock(src,states,live&&client!=null);
                if(why!=null)return why;
                AlertsModel.Action a=AlertsModel.action(src);
                onEvent("service_call",a.domain+"."+a.service+" "+a.entity);
                client.callService(a.domain,a.service,a.entity,error->main.post(()->{if(error!=null)onEvent("service_error",error);done.accept(error);}));
                return null;
            }
            public Dialog confirm(String question,Runnable ok){return Theme.confirm(MainActivity.this,question,I18n.t("Potwierdź"),ok,()->{});}
        });
        d.onUserClose=this::closePanel;
        panel=d.dialog;panelItem=item;panelRefresh=d::refresh;
        d.show();
    }
    private void readUnits(){
        HaDashboardClient client=ha();
        if(client==null)return;
        try{client.request(new org.json.JSONObject().put("type","get_config"),m->{
            org.json.JSONObject r=m.optJSONObject("result"),u=r==null?null:r.optJSONObject("unit_system");
            if(u!=null&&client==ha()){boolean f="°F".equals(u.optString("temperature"));main.post(()->{if(client==ha())fahrenheit=f;});} // an answer from an older session is dropped
        });}catch(org.json.JSONException ignored){}
    }
    private void openMusicLibrary(){
        if(service==null){toast(I18n.t("Usługa Heliosa jeszcze nie działa"));return;}
        if(!service.musicConfigured()){Toast.makeText(this,I18n.t("Ustaw adres i token Music Assistant w opcjach Heliosa w HA."),Toast.LENGTH_LONG).show();return;}
        if(service.ma()==null||!service.ma().connected()){
            Toast.makeText(this,service.musicConnectionStatus(),Toast.LENGTH_LONG).show();return;
        }
        closePanel();dashboard.musicOverlay().closePanel();
        library=new MusicLibraryDialog(this,service);library.show();
    }
    /** The word a question uses for the tile: its title, else the entity's own name, else the entity id. */
    private String dashboardLabel(DashboardSpec.Item item){
        if(item.title!=null)return item.title;
        EntityStates.Entity e=item.entity==null?null:states.get(item.entity);
        return e!=null&&e.attribute("friendly_name")!=null?e.attribute("friendly_name"):item.entity;
    }
    /** Confirmation is only ever a gate; cancel, outside touch and connection loss all close it without sending. */
    private void confirm(DashboardSpec.Item item,String fallbackText,Runnable action){confirm(item.confirm,item,fallbackText,action);}
    private void confirm(boolean gate,DashboardSpec.Item item,String fallbackText,Runnable action){
        if(!gate){action.run();return;}
        closePanel();
        confirmDialog(item.confirmText!=null?item.confirmText:fallbackText,I18n.t("Potwierdź"),()->{if(live)action.run();else Toast.makeText(this,I18n.t("Brak połączenia z Home Assistant"),Toast.LENGTH_SHORT).show();},()->{});
    }
    /** Palette confirmation with finger-sized buttons; cancel, outside touch and dismiss all run onCancel without sending anything. */
    private void confirmDialog(String message,String okLabel,Runnable onOk,Runnable onCancel){
        panel=Theme.confirm(this,message,okLabel,()->{panel=null;onOk.run();},()->{panel=null;onCancel.run();});
    }
    private void coverPanel(DashboardSpec.Item item){
        closePanel();
        Dialog dialog=new Dialog(this);panel=dialog;panelItem=item;dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        int pad=Theme.dp(this,16);
        LinearLayout column=Theme.dialogColumn(this,16);
        panelTitle=Theme.label(this,coverTitle(item),20,false);panelTitle.setPadding(0,0,0,pad);column.addView(panelTitle);
        final TextView titleView=panelTitle;panelRefresh=()->titleView.setText(coverTitle(item));
        LinearLayout row=new LinearLayout(this);row.setOrientation(LinearLayout.HORIZONTAL);column.addView(row);
        // ponytail: stop is never confirmed and never blocked by another pending action, so a moving cover can always be halted.
        panelButton(row,"▲",I18n.t("Otwórz"),item,"open_cover",true);
        panelButton(row,"■",I18n.t("Zatrzymaj"),item,"stop_cover",false);
        panelButton(row,"▼",I18n.t("Zamknij"),item,"close_cover",true);
        Button close=Theme.button(this,I18n.t("Zamknij panel"),false,Theme.dp(this,17),Theme.dp(this,Theme.RADIUS));close.setOnClickListener(v->closePanel());
        LinearLayout.LayoutParams c=new LinearLayout.LayoutParams(-1,Theme.dp(this,56));c.topMargin=pad;column.addView(close,c);
        dialog.setContentView(column);dialog.setCanceledOnTouchOutside(true);dialog.setOnCancelListener(d->{panel=null;panelTitle=null;panelItem=null;});
        if(dialog.getWindow()!=null){dialog.getWindow().setGravity(Gravity.CENTER);dialog.getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT));}
        dialog.show();
    }
    private void panelButton(LinearLayout parent,String symbol,String label,DashboardSpec.Item item,String service,boolean gated){
        Button b=Theme.button(this,symbol,service.equals("stop_cover"),Theme.dp(this,28),Theme.dp(this,Theme.RADIUS));b.setContentDescription(label);
        b.setEnabled(!pendingActions.contains(item.id+":"+item.entity+":"+service));
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(Theme.dp(this,96),Theme.dp(this,80));p.rightMargin=Theme.dp(this,8);parent.addView(b,p);
        b.setOnClickListener(v->{
            if(gated&&item.confirm){closePanel();confirm(item,label+": "+dashboardLabel(item)+"?",()->call(item,"cover",service,null));return;}
            b.setEnabled(false);
            if(!call(item,"cover",service,()->b.setEnabled(true)))b.setEnabled(true);
        });
    }
    private boolean anyPending(String id){for(String key:pendingActions)if(key.startsWith(id+":"))return true;return false;}
    private boolean call(DashboardSpec.Item item,String domain,String service,Runnable done){return callEntity(item,item.entity,domain,service,done);}
    /** One service call per entity; open/close are tracked per `id:entity:service` (A never blocks B), stop is never blocked and never queued (SPEC 0.9 pkt 4.2). */
    private boolean callEntity(DashboardSpec.Item item,String entity,String domain,String service,Runnable done){
        boolean tracked=!service.equals("stop_cover");
        String key=item.id+":"+entity+":"+service;
        HaDashboardClient client=ha();
        if(client==null||(tracked&&pendingActions.contains(key)))return false;
        if(tracked){pendingActions.add(key);dashboard.pending(item.id,true);}
        onEvent("service_call",domain+"."+service+" "+entity);
        client.callService(domain,service,entity,error->main.post(()->{
            if(tracked){pendingActions.remove(key);dashboard.pending(item.id,anyPending(item.id));}
            if(done!=null)done.run();
            if(error!=null){onEvent("service_error",error);Toast.makeText(MainActivity.this,I18n.t("Nie wykonano: ")+error,Toast.LENGTH_LONG).show();}
            if(panelRefresh!=null)panelRefresh.run();
        }));
        return true;
    }
    /** "Rolety sypialni": two independent rows (name, state, open/stop/close) sized in screen units (SPEC 0.9 pkt 4.1); music panel folds, playback continues. */
    private void coverGroupPanel(DashboardSpec.Item item){
        closePanel();dashboard.musicOverlay().closePanel();
        int sw=getResources().getDisplayMetrics().widthPixels,sh=getResources().getDisplayMetrics().heightPixels;
        float s=DashboardView.scale(sw,sh);CoverPanelGeometry g=new CoverPanelGeometry(DashboardView.units(sw,sw,sh));
        Theme t=Theme.current();
        FrameLayout root=new FrameLayout(this);root.setBackground(Theme.card(t.surface,Theme.RADIUS*s));
        TextView header=Theme.label(this,dashboardLabel(item),0,false);header.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,22*s);header.setGravity(Gravity.CENTER_VERTICAL);header.setMaxLines(1);header.setEllipsize(android.text.TextUtils.TruncateAt.END);
        root.addView(header,box(g.header,s));
        final TextView[] stateViews=new TextView[2];final MusicOverlay.IconButton[][] buttons=new MusicOverlay.IconButton[2][3];
        final String[] services={"open_cover","stop_cover","close_cover"};final int[] bits={CoverText.OPEN,CoverText.STOP,CoverText.CLOSE};
        final String[] glyphs={"arrow-up","stop","arrow-down"};final String[] verbs={I18n.t("Otwórz"),I18n.t("Zatrzymaj"),I18n.t("Zamknij")};
        for(int n=0;n<2;n++){
            final DashboardSpec.Cover cover=item.covers.get(n);
            FrameLayout row=new FrameLayout(this);root.addView(row,box(n==0?g.rowA:g.rowB,s));
            LinearLayout label=new LinearLayout(this);label.setOrientation(LinearLayout.VERTICAL);label.setGravity(Gravity.CENTER_VERTICAL);row.addView(label,box(g.label,s));
            TextView name=Theme.label(this,cover.title,0,false);name.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,20*s);name.setMaxLines(1);name.setEllipsize(android.text.TextUtils.TruncateAt.END);label.addView(name);
            TextView state=Theme.label(this,"",0,true);state.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,17*s);state.setMaxLines(1);label.addView(state);stateViews[n]=state;
            for(int k=0;k<3;k++){
                final String service=services[k];
                MusicOverlay.IconButton b=new MusicOverlay.IconButton(this,glyphs[k],verbs[k]+" "+cover.title);
                b.style(k==1?t.accent:t.raised,k==1?t.onColor(t.accent):t.text,s);
                row.addView(b,box(k==0?g.open:k==1?g.stop:g.close,s));
                b.setOnClickListener(v->{if(callEntity(item,cover.entity,"cover",service,null)&&panelRefresh!=null)panelRefresh.run();});
                buttons[n][k]=b;
            }
        }
        Button back=Theme.button(this,I18n.t("Wróć"),false,17*s,Theme.RADIUS*s);back.setOnClickListener(v->closePanel());root.addView(back,box(g.back,s));
        panelRefresh=()->{
            for(int n=0;n<2;n++){
                DashboardSpec.Cover cover=item.covers.get(n);EntityStates.Entity e=states.get(cover.entity);
                stateViews[n].setText(CoverText.state(e));
                for(int k=0;k<3;k++){
                    boolean pending=k!=1&&pendingActions.contains(item.id+":"+cover.entity+":"+services[k]);
                    buttons[n][k].setEnabled(live&&CoverText.has(e,bits[k])&&!pending);
                }
            }
        };
        panelRefresh.run();
        Dialog dialog=new Dialog(this);panel=dialog;panelItem=item;dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        dialog.setContentView(root,new android.view.ViewGroup.LayoutParams(Math.round(g.panel.w*s),Math.round(g.panel.h*s)));
        dialog.setCanceledOnTouchOutside(true);dialog.setOnCancelListener(d->closePanel());
        if(dialog.getWindow()!=null){dialog.getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT));dialog.getWindow().setGravity(Gravity.CENTER);}
        dialog.show();
    }
    private static FrameLayout.LayoutParams box(OverlayGeometry.Box b,float s){FrameLayout.LayoutParams p=new FrameLayout.LayoutParams(Math.round(b.w*s),Math.round(b.h*s));p.leftMargin=Math.round(b.x*s);p.topMargin=Math.round(b.y*s);return p;}
    private void closePanel(){if(cameraPreview!=null){cameraPreview.stop();cameraPreview=null;}if(panel!=null){Dialog d=panel;panel=null;d.setOnCancelListener(null);d.dismiss();}panelTitle=null;panelItem=null;panelRefresh=null;}

    // --- voice ---
    private void startVoice(){
        if(!voiceEnabled()||busy||config==null||!resumed||checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED)return;busy=true;stopWake();recording=false;
        voice=new AssistClient(this,config,()->service==null?null:service.deviceId(),this);
        final AssistClient current=voice;
        audio.execute(()->{try{current.run();}finally{main.post(()->{busy=false;recording=false;if(isDestroyed())return;main.postDelayed(this::startWake,1000);});}});
    }
    private void stopWake(){if(wakeListener!=null){wakeListener.stop();wakeListener=null;}}
    private void startWake(){
        if(!voiceEnabled()||!resumed||isDestroyed()||busy||config==null||config.optBoolean("auth_invalid",false)||wakeListener!=null)return; // SPEC 0.10 pkt 8.2: no socket to HA at all while the token is refused - the assist pipeline included
        if(checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED){
            if(!getSharedPreferences("helios",MODE_PRIVATE).getBoolean("microphone_requested",false)){
                requestMicrophone(2);
            }
            return;
        }
        final WakeWordListener current=new WakeWordListener();wakeListener=current;
        dashboard.setMessage(I18n.t("Uruchamiam nasłuch Okay Nabu…"));
        audio.execute(()->{
            boolean detected=false;String failure=null;
            try{detected=current.listen(this,()->{
                onEvent("wake_listening","Okay Nabu; local audio only");
                main.post(()->{if(wakeListener==current&&resumed&&!busy)dashboard.setMessage("");});
            },level->onEvent("wake_level",level));}catch(Exception|LinkageError error){failure=error.toString();}
            final boolean found=detected;final String error=failure;
            onEvent("wake_microphone_released",found?"detected":"stopped");
            main.post(()->{
                if(wakeListener!=current)return;wakeListener=null;
                if(error!=null){onEvent("wake_error",error);dashboard.setMessage(I18n.t("Nasłuch hasła niedostępny.\nPrzytrzymaj HELIOS → Rozmowa."));}
                else if(found&&resumed&&!busy){onEvent("wake_detected","Okay Nabu");wakePanel();startVoice();}
            });
        });
    }
    /** Maps AssistClient events onto the telemetry voice state; null leaves the state unchanged. */
    static String voiceState(String event){
        switch(event){
            case "microphone_started":return "listening";
            case "microphone_released":return "processing";
            case "playback_started":return "responding";
            case "test_error":return "error";
            case "ready":case "wake_listening":return "idle";
            default:return null;
        }
    }
    // --- device screens: no IME dependency, every dialog has a visible cancel ---
    private Dialog onboardingDialog;private HaDiscovery discovery;
    private float units(){return Math.min(getResources().getDisplayMetrics().widthPixels/800f,getResources().getDisplayMetrics().heightPixels/480f);} // 800x480 screen units, not dp: a dp keypad overflowed the 480 px height on the clock
    private static void place(android.widget.FrameLayout root,View v,OverlayGeometry.Box b,float s){
        android.widget.FrameLayout.LayoutParams p=new android.widget.FrameLayout.LayoutParams(Math.round(b.w*s),Math.round(b.h*s));p.leftMargin=Math.round(b.x*s);p.topMargin=Math.round(b.y*s);root.addView(v,p);
    }
    /**
     * SPEC 0.10 pkt 3: choose HA (mDNS list or a typed address) → instruction → probe → code → POST. Own dialog, never touched by
     * closePanel()/onUnavailable(); closed only by the user (while unlocked) or by a successful pairing. allowLater = a legacy connection keeps working meanwhile.
     */
    private void onboarding(boolean allowLater){
        if(childLock.active())return;
        if(onboardingDialog!=null&&onboardingDialog.isShowing())return;
        closePanel();
        final float s=units();
        android.widget.FrameLayout root=new android.widget.FrameLayout(this);root.setBackground(Theme.card(Theme.current().surface,Theme.RADIUS*s));
        Dialog dialog=new Dialog(this);onboardingDialog=dialog;dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        dialog.setContentView(root,new android.view.ViewGroup.LayoutParams(Math.round(800*s),Math.round(480*s)));
        dialog.setCanceledOnTouchOutside(false);dialog.setCancelable(false);
        dialog.setOnDismissListener(d->{if(discovery!=null){discovery.stop();discovery=null;}if(onboardingDialog==dialog)onboardingDialog=null;});
        if(dialog.getWindow()!=null){dialog.getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT));dialog.getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN|View.SYSTEM_UI_FLAG_HIDE_NAVIGATION|View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY|View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN|View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION|View.SYSTEM_UI_FLAG_LAYOUT_STABLE);}
        showList(root,s,allowLater);
        dialog.show();
    }
    private void closeOnboarding(){Dialog d=onboardingDialog;onboardingDialog=null;if(d!=null)d.dismiss();}
    private TextView onboardingText(String text,float px,boolean muted){TextView v=new TextView(this);v.setText(text);v.setTextColor(muted?Theme.current().muted:Theme.current().text);v.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,px);return v;}
    private void showList(android.widget.FrameLayout root,float s,boolean allowLater){
        root.removeAllViews();if(discovery!=null){discovery.stop();discovery=null;}
        place(root,onboardingText(I18n.t("Wybierz Home Assistant"),26*s,false),OnboardingGeometry.TITLE,s);
        LinearLayout list=new LinearLayout(this);list.setOrientation(LinearLayout.VERTICAL);place(root,list,OnboardingGeometry.LIST,s);
        TextView status=onboardingText(I18n.t("Szukam HA w sieci…"),15*s,true);place(root,status,OnboardingGeometry.STATUS,s);
        Button manual=Theme.button(this,I18n.t("Wpisz adres"),true,18*s,Theme.RADIUS*s);place(root,manual,OnboardingGeometry.MANUAL,s);manual.setOnClickListener(v->showManual(root,s,allowLater));
        if(allowLater){Button later=Theme.button(this,I18n.t("Później"),false,18*s,Theme.RADIUS*s);place(root,later,OnboardingGeometry.LATER,s);later.setOnClickListener(v->closeOnboarding());}
        else if(config!=null){Button cancel=Theme.button(this,I18n.t("Anuluj"),false,18*s,Theme.RADIUS*s);place(root,cancel,OnboardingGeometry.CANCEL,s);cancel.setOnClickListener(v->closeOnboarding());}
        final boolean[] any={false};
        discovery=new HaDiscovery(this,servers->{
            if(onboardingDialog==null||list.getParent()==null)return;
            list.removeAllViews();any[0]=!servers.isEmpty();
            if(any[0])status.setText(servers.size()==1?I18n.t("Znaleziono 1 serwer"):I18n.t("Znaleziono ")+servers.size()+I18n.t(" serwery - wybierz świadomie"));
            for(HaDiscovery.Server server:servers){
                Button row=Theme.button(this,server.name+"\n"+server.host+":"+server.port+(server.version.isEmpty()?"":" · "+server.version),false,16*s,Theme.RADIUS*s);
                row.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);row.setPadding(Math.round(12*s),0,Math.round(12*s),0);
                LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,Math.round((OnboardingGeometry.ROW_H-6)*s));p.bottomMargin=Math.round(6*s);list.addView(row,p);
                row.setOnClickListener(v->chooseServer(root,s,allowLater,server.url()));
            }
        });
        discovery.start();
        main.postDelayed(()->{if(onboardingDialog!=null&&status.getParent()!=null&&!any[0])status.setText(I18n.t("Nie znaleziono HA w sieci - wpisz adres"));},10000);
    }
    private void chooseServer(android.widget.FrameLayout root,float s,boolean allowLater,String url){
        if(discovery!=null){discovery.stop();discovery=null;}
        if(config!=null&&config.optInt("protocol",1)>=2&&!config.optBoolean("auth_invalid",false)){
            confirmDialog(I18n.t("Zegar jest sparowany z ")+config.optString("url","")+I18n.t(". Nowe parowanie zastąpi to połączenie; stary wpis usuń w HA."),I18n.t("Dalej"),()->showInstruction(root,s,allowLater,url,null),()->showList(root,s,allowLater));
            return;
        }
        showInstruction(root,s,allowLater,url,null);
    }
    private void showManual(android.widget.FrameLayout root,float s,boolean allowLater){
        root.removeAllViews();if(discovery!=null){discovery.stop();discovery=null;}
        place(root,onboardingText(I18n.t("Adres Home Assistant (np. 192.168.1.20 lub 192.168.1.20:8123)"),18*s,true),OnboardingGeometry.TITLE,s);
        LinearLayout column=new LinearLayout(this);column.setOrientation(LinearLayout.VERTICAL);column.setGravity(Gravity.CENTER_HORIZONTAL);
        TextView typed=onboardingText("",28*s,false);typed.setGravity(Gravity.CENTER);column.addView(typed,new LinearLayout.LayoutParams(-1,Math.round(44*s)));
        String[][] keys={{"1","2","3","."},{"4","5","6",":"},{"7","8","9","⌫"},{"0","OK"}};
        for(String[] rowKeys:keys){
            LinearLayout row=new LinearLayout(this);row.setOrientation(LinearLayout.HORIZONTAL);column.addView(row);
            for(String key:rowKeys){
                Button b=Theme.button(this,key,key.equals("OK"),22*s,Theme.RADIUS*s);
                LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(Math.round((key.equals("OK")?174:84)*s),Math.round(58*s));p.rightMargin=Math.round(6*s);p.bottomMargin=Math.round(6*s);row.addView(b,p);
                b.setOnClickListener(v->{
                    String current=typed.getText().toString();
                    if(key.equals("⌫")){if(!current.isEmpty())typed.setText(current.substring(0,current.length()-1));}
                    else if(key.equals("OK")){String url=AddressInput.parse(current);if(url==null)dashboard.setMessage(I18n.t("Nieprawidłowy adres"));else showInstruction(root,s,allowLater,url,null);}
                    else if(current.length()<64)typed.setText(current+key);
                });
            }
        }
        place(root,column,new OverlayGeometry.Box(20,64,440,400),s);
        Button back=Theme.button(this,I18n.t("Wróć"),false,18*s,Theme.RADIUS*s);place(root,back,OnboardingGeometry.CANCEL,s);back.setOnClickListener(v->showList(root,s,allowLater));
    }
    private void showInstruction(android.widget.FrameLayout root,float s,boolean allowLater,String url,String error){
        root.removeAllViews();
        place(root,onboardingText(url,18*s,true),OnboardingGeometry.TITLE,s);
        TextView text=onboardingText(error!=null?error:I18n.t("W HA: Ustawienia → Integracje → Dodaj → Helios. Gdy zobaczysz kod, dotknij Dalej."),22*s,false);place(root,text,new OverlayGeometry.Box(20,64,440,360),s);
        Button next=Theme.button(this,error!=null?I18n.t("Ponów"):I18n.t("Dalej"),true,18*s,Theme.RADIUS*s);place(root,next,OnboardingGeometry.MANUAL,s);
        Button back=Theme.button(this,I18n.t("Wróć"),false,18*s,Theme.RADIUS*s);place(root,back,OnboardingGeometry.CANCEL,s);back.setOnClickListener(v->showList(root,s,allowLater));
        next.setOnClickListener(v->{
            next.setEnabled(false);text.setText(I18n.t("Sprawdzam ")+url+"…");
            network.execute(()->{int status=PairingClient.probe(url);main.post(()->{
                if(onboardingDialog==null||root.getParent()==null)return;
                if(status==200)showCode(root,s,allowLater,url);
                else showInstruction(root,s,allowLater,url,status==404?I18n.t("HA pod tym adresem nie ma integracji Helios ≥ 0.8 albo kreator nie jest otwarty. Zainstaluj ją z HACS, otwórz Dodaj → Helios i dotknij Ponów."):I18n.t("HA nie odpowiada pod tym adresem."));
            });});
        });
    }
    private void showCode(android.widget.FrameLayout root,float s,boolean allowLater,String url){
        root.removeAllViews();
        place(root,onboardingText(I18n.t("Kod z HA: Ustawienia → Integracje → Dodaj → Helios"),18*s,true),OnboardingGeometry.TITLE,s);
        LinearLayout column=new LinearLayout(this);column.setOrientation(LinearLayout.VERTICAL);column.setGravity(Gravity.CENTER_HORIZONTAL);
        TextView code=onboardingText("",30*s,false);code.setGravity(Gravity.CENTER);code.setLetterSpacing(.3f);column.addView(code,new LinearLayout.LayoutParams(-1,Math.round(44*s)));
        final java.util.List<Button> keys=new java.util.ArrayList<>();
        String[][] layout={{"1","2","3"},{"4","5","6"},{"7","8","9"},{"⌫","0","OK"}};
        Button cancel=Theme.button(this,I18n.t("Anuluj"),false,18*s,Theme.RADIUS*s);
        final Runnable[] lock=new Runnable[2];
        lock[0]=()->{for(Button b:keys)b.setEnabled(false);cancel.setEnabled(false);}; // from POST to answer: the HA-side transaction cannot be undone from the clock
        lock[1]=()->{for(Button b:keys)b.setEnabled(true);cancel.setEnabled(true);code.setText("");}; // a refused code is cleared: the next six digits start fresh
        for(String[] rowKeys:layout){
            LinearLayout row=new LinearLayout(this);row.setOrientation(LinearLayout.HORIZONTAL);column.addView(row);
            for(String key:rowKeys){
                Button b=Theme.button(this,key,key.equals("OK"),22*s,Theme.RADIUS*s);keys.add(b);
                b.setContentDescription(key.equals("⌫")?I18n.t("Usuń ostatnią cyfrę"):key.equals("OK")?I18n.t("Zatwierdź kod"):I18n.t("Cyfra ")+key);
                LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(Math.round(84*s),Math.round(58*s));p.rightMargin=Math.round(6*s);p.bottomMargin=Math.round(6*s);row.addView(b,p);
                b.setOnClickListener(v->{
                    String current=code.getText().toString();
                    if(key.equals("⌫")){if(!current.isEmpty())code.setText(current.substring(0,current.length()-1));}
                    else if(key.equals("OK")){if(current.length()==6){lock[0].run();startPairing(url,current,lock[1]);}}
                    else if(current.length()<6)code.setText(current+key);
                });
            }
        }
        place(root,column,new OverlayGeometry.Box(20,64,440,400),s);
        place(root,cancel,OnboardingGeometry.CANCEL,s);cancel.setOnClickListener(v->showList(root,s,allowLater));
    }
    /** unlock runs on every error path; a success closes the window. The service persists a 200 even if this activity is gone meanwhile. */
    private void startPairing(String url,String code,Runnable unlock){
        if(service==null){dashboard.setMessage(I18n.t("Serwis Heliosa jeszcze startuje - spróbuj za chwilę"));unlock.run();return;}
        dashboard.setMessage(I18n.t("Paruję z HA…"));
        service.pair(url,code,error->{
            if(isDestroyed())return;
            if(error!=null){
                dashboard.setMessage(error);config=service.connection();unlock.run();
                if(error.startsWith(I18n.t("Nie udało się zapisać"))&&onboardingDialog!=null){android.widget.FrameLayout root=(android.widget.FrameLayout)onboardingDialog.findViewById(android.R.id.content);if(root!=null&&root.getChildCount()>0)showList((android.widget.FrameLayout)root.getChildAt(0),units(),false);} // terminal save failure only: a fresh pairing from the list; a wrong code keeps the keypad
                return;
            }
            pairing=true;closeOnboarding();config=service.connection();onEvent("configured","Helios "+BuildConfig.VERSION_NAME);startWake();attachHa();
            main.postDelayed(()->{if(pairing){pairing=false;dashboard.setMessage(I18n.t("HA nie potwierdził połączenia"));}},20000);
        });
    }

    private void toast(String text){
        if(text!=null&&!text.isEmpty())Toast.makeText(this,text,Toast.LENGTH_SHORT).show();
    }

    // -- clock tools (SPEC 0.12) -----------------------------------------------------------------------------

    private String toolsSnapshot="{}";
    private boolean toolsMenuPending;

    /** The menu of what the tools can do here; every entry has its own condition, so nothing is offered in vain. */
    /** A recreated activity is as unusable as a finishing one, and both outlive a callback that captured them. */
    private boolean gone(){return isFinishing()||isDestroyed();}

    /**
     * Asks about whatever operation is pending when it fires, not about the one that was pending when scheduled.
     *
     * <p>It stops once the machine stage has been running longer than its limit (SPEC 0.12 pkt 4.2). The record
     * stays, so opening the menu asks once more; what stops is the five second loop, not the reconciliation.
     */
    private final Runnable toolsPoll=new Runnable(){public void run(){
        String waiting=ToolsBridge.pendingOpId(MainActivity.this);
        if(waiting==null||gone())return;
        long age=ToolsCall.stageAgeMs(toolsSnapshot,null);
        if(age>=0&&age>ToolsCall.limitFor(ToolsBridge.pendingOp(MainActivity.this),
                ToolsCall.stageOf(toolsSnapshot,waiting))){
            return;
        }
        ToolsBridge.ask(MainActivity.this,waiting);
    }};

    private void toolsDialog(){toolsDialog(true);}

    /**
     * The tools menu. Every entry comes from a snapshot, so the snapshot is read again each time the menu opens:
     * root may have been switched on from the tool itself, and a stale answer would hide half the entries.
     */
    private void toolsDialog(boolean refresh){
        if(childLock.active())return;
        closePanel();
        if(refresh&&ToolsTrust.mayCall(ToolsBridge.status(this))){
            toolsMenuPending=true;
            if(ToolsBridge.ask(this,ToolsBridge.pendingOpId(this))!=null)return;
            toolsMenuPending=false;
        }
        ToolsState state=ToolsBridge.stateFrom(this,toolsSnapshot);
        java.util.List<String> items=ToolsMenu.items(state);
        LinearLayout column=Theme.dialogColumn(this,16);
        column.addView(Theme.label(this,I18n.t("Narzędzia zegara"),20,false));
        String pending=ToolsBridge.pendingOpId(this);
        if(pending!=null)column.addView(Theme.label(this,I18n.t("Trwa: ")+ToolsBridge.pendingOp(this),13,true));
        String explain=ToolsTrust.explain(state.trust);
        if(!explain.isEmpty())column.addView(Theme.label(this,explain,13,true));
        ScrollView scroll=new ScrollView(this);
        LinearLayout rows=new LinearLayout(this);rows.setOrientation(LinearLayout.VERTICAL);scroll.addView(rows);
        for(String item:items){
            Button button=Theme.button(this,I18n.t(item),false,Theme.dp(this,17),Theme.dp(this,Theme.RADIUS));
            button.setOnClickListener(v->{closePanel();toolsAction(item);});
            LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,Theme.dp(this,52));p.topMargin=Theme.dp(this,8);
            rows.addView(button,p);
        }
        // seven entries plus a header do not fit on an 800x480 screen, and the ones that fall off are the repairs
        // wrap_content with a weight: the list takes the room it needs, and gives it back when the screen is short
        column.addView(scroll,new LinearLayout.LayoutParams(-1,-2,1));
        Button close=Theme.button(this,I18n.t("Zamknij"),false,Theme.dp(this,17),Theme.dp(this,Theme.RADIUS));
        close.setOnClickListener(v->closePanel());
        LinearLayout.LayoutParams c=new LinearLayout.LayoutParams(-1,Theme.dp(this,52));c.topMargin=Theme.dp(this,12);
        column.addView(close,c);
        Dialog dialog=new Dialog(this);panel=dialog;dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        dialog.setContentView(column);dialog.setCanceledOnTouchOutside(true);dialog.setOnCancelListener(d->panel=null);
        if(dialog.getWindow()!=null)dialog.getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT));
        dialog.show();
    }

    private void toolsAction(String item){
        if(ToolsMenu.INSTALL.equals(item)||ToolsMenu.UPDATE.equals(item)){
            if(service==null){toast(I18n.t("Usługa Heliosa jeszcze nie działa"));return;}
            ToolsTrust.Installed tool=ToolsBridge.installed(this);
            // the installed version of the tool decides, not the version of Helios
            service.install(ReleaseInfo.TOOLS,tool==null?"":ToolsBridge.installedVersionName(this));
            toast(I18n.t("Pobieram narzędzia zegara…"));
            return;
        }
        if(ToolsMenu.ACCEPT.equals(item)){acceptTools();return;}
        if(ToolsMenu.SILENT_UPDATE.equals(item)){silentUpdate();return;}
        String op=null,args="";
        if(ToolsMenu.ROOT_AND_ADB.equals(item))op="root_adb_on";
        else if(ToolsMenu.ADB_ON.equals(item))op="adb_on";
        else if(ToolsMenu.ADB_OFF.equals(item))op="adb_off";
        else if(ToolsMenu.MIC_FIX.equals(item))op="mic_release";
        else if(ToolsMenu.MIC_RESTORE.equals(item))op="mic_restore";
        else if(ToolsMenu.ALLOW_BRIGHTNESS.equals(item))op="write_settings";
        else if(ToolsMenu.SET_HOME.equals(item))op="set_home";
        else if(ToolsMenu.PERMISSION_MIC.equals(item)){op="grant_permission";args=ToolsBridge.grantArgs("android.permission.RECORD_AUDIO");}
        if(op==null)return;
        if(!ToolsCall.mayStartAnother(ToolsBridge.pendingOpId(this),ToolsCall.stageOf(toolsSnapshot,ToolsBridge.pendingOpId(this)))){toast(I18n.t("Poprzednia operacja jeszcze trwa"));return;}
        if(ToolsBridge.start(this,op,args,null)==null){
            String why=ToolsTrust.explain(ToolsBridge.status(this));
            toast(why.isEmpty()?I18n.t("Nie udało się uruchomić narzędzi"):why);
        }
    }

    /** Installing the tool is not the same as trusting it, so the user says so here, once. */

    /** Downloads our own update and lets the tools install it, so no installer dialog appears on the clock. */
    private void silentUpdate(){
        if(service==null){toast(I18n.t("Usługa Heliosa jeszcze nie działa"));return;}
        if(!ToolsTrust.mayCall(ToolsBridge.status(this))){toast(ToolsTrust.explain(ToolsBridge.status(this)));return;}
        if(!ToolsCall.mayStartAnother(ToolsBridge.pendingOpId(this),ToolsCall.stageOf(toolsSnapshot,ToolsBridge.pendingOpId(this)))){
            toast(I18n.t("Poprzednia operacja jeszcze trwa"));return;
        }
        toast(I18n.t("Szukam nowej wersji…"));
        service.fetchForBridge(file->main.post(()->{
            if(file==null)return;                                  // the updater already said why
            if(gone()){file.delete();return;}                      // nobody left to hand the result to
            // the world may have moved while we were downloading: another operation started, or trust withdrawn
            if(!ToolsTrust.mayCall(ToolsBridge.status(this))
                    ||!ToolsCall.mayStartAnother(ToolsBridge.pendingOpId(this),
                            ToolsCall.stageOf(toolsSnapshot,ToolsBridge.pendingOpId(this)))){
                file.delete();toast(I18n.t("Poprzednia operacja jeszcze trwa"));return;
            }
            // a file per hand-off: the tools may still be copying the previous one
            String opId=ToolsCall.newOpId();
            java.io.File shared=ApkProvider.shared(this,opId);
            if(!moveInto(file,shared)){shared.delete();toast(I18n.t("Nie udało się przygotować pliku"));return;}
            android.net.Uri uri=ApkProvider.uriFor(this,opId);
            if(uri==null){shared.delete();toast(I18n.t("Nie udało się przygotować pliku"));return;}
            if(!ToolsBridge.startWithFile(this,"install_apk","",opId,uri)){
                shared.delete();
                toast(I18n.t("Nie udało się uruchomić narzędzi"));
            }
        }));
    }

    private boolean moveInto(java.io.File from,java.io.File to){
        try(java.io.InputStream in=new java.io.FileInputStream(from);java.io.OutputStream out=new java.io.FileOutputStream(to)){
            byte[] chunk=new byte[64*1024];int n;
            while((n=in.read(chunk))!=-1)out.write(chunk,0,n);
        }catch(java.io.IOException e){return false;}
        finally{
            //noinspection ResultOfMethodCallIgnored
            from.delete();
        }
        return true;
    }

    private void acceptTools(){
        ToolsTrust.Installed tool=ToolsBridge.installed(this);
        if(tool==null){toast(I18n.t("Narzędzia nie są zainstalowane"));return;}
        String fingerprint=tool.fingerprint.length()<=16?tool.fingerprint:tool.fingerprint.substring(0,16)+"...";
        confirmDialog(I18n.t("Pozwolić narzędziom zegara nadawać uprawnienia Heliosowi?\n\nPodpis ")+fingerprint,
                I18n.t("Pozwól"),()->{
                    if(ToolsBridge.accept(this,tool.fingerprint))toast(I18n.t("Narzędzia zaakceptowane"));
                    else toast(I18n.t("Narzędzia zmieniły się w międzyczasie, spróbuj ponownie"));
                },()->{});
    }

    /** Every answer is reconciled against the tool's own record, never trusted on its own. */
    /**
     * Every answer from the tools, reconciled rather than believed (SPEC 0.12 pkt 4.2).
     *
     * <p>Two kinds of answer arrive here: the operation we started, and the state queries that ask what became of
     * it. They have different identifiers on purpose, so what settles the pending record is either a verdict on
     * that operation or a terminal stage reported about that same operation, never a stage belonging to another.
     */
    @Override protected void onActivityResult(int requestCode,int resultCode,Intent data){
        super.onActivityResult(requestCode,resultCode,data);
        if(requestCode!=ToolsBridge.REQUEST_CODE)return;
        boolean cancelled=resultCode!=RESULT_OK;
        String answeredFor=ToolsBridge.opIdOf(data);
        String waitingFor=ToolsBridge.pendingOpId(this);
        String snapshot=ToolsBridge.snapshotOf(data);
        if(!cancelled&&snapshot.length()>2)toolsSnapshot=snapshot;
        String result=ToolsBridge.statusOf(data);
        String detail=ToolsBridge.detailOf(data);
        if(!cancelled&&result!=null&&!detail.isEmpty())toast(detail);

        boolean settled=false;
        if(ToolsCall.acceptResult(answeredFor,waitingFor)&&!cancelled&&result!=null
                &&ToolsCall.next(result,false)==ToolsCall.Next.DONE){
            ToolsBridge.forget(this,waitingFor);                 // the operation itself came back with a verdict
            settled=true;
        }else if(waitingFor!=null){
            String stage=ToolsCall.stageOf(toolsSnapshot,waitingFor);   // only a stage about our own request counts
            ToolsBridge.observe(this,waitingFor,stage);
            settled=ToolsCall.terminal(stage);
        }

        if(ToolsBridge.pendingOpId(this)!=null){
            main.removeCallbacks(toolsPoll);                     // one poll at a time, whatever answered last
            main.postDelayed(toolsPoll,5000);
        }else if(settled){
            ToolsBridge.ask(this,null);                          // one reconciliation once the operation is over
        }
        if(toolsMenuPending){toolsMenuPending=false;main.post(()->toolsDialog(false));}
    }

    @Override public void onState(String text){main.post(()->{if(!isDestroyed()&&voiceEnabled())dashboard.setMessage(text);});}
    @Override public void onEvent(String event,String detail){
        main.post(()->{
            if(isDestroyed())return;
            if(event.equals("microphone_started")){recording=true;}
            if(event.equals("microphone_released")){recording=false;}
            String state=voiceState(event);if(state!=null&&service!=null)service.setVoiceState(voiceEnabled()?state:"idle");
            if(event.equals("ready")&&service!=null)service.onVoiceReady();
        });
        try{
            JSONObject row=new JSONObject().put("time_ms",System.currentTimeMillis()).put("event",event).put("detail",detail);
            String encoded=row.toString();
            java.io.File log=new java.io.File(getFilesDir(),"assist-events.jsonl");
            if(log.length()>2_000_000)log.delete(); // ponytail: unbounded append since 0.4; a simple rotate keeps storage flat on a clock nobody can clean up
            try(FileOutputStream file=openFileOutput("assist-events.jsonl",MODE_APPEND)){file.write((encoded+"\n").getBytes("UTF-8"));}
            String endpoint=config==null?"":config.optString("diagnostics_url","");
            if(!endpoint.isEmpty()&&!diagnostics.isShutdown())diagnostics.execute(()->{
                HttpURLConnection c=null;
                try{c=(HttpURLConnection)new URL(endpoint).openConnection();c.setConnectTimeout(1000);c.setReadTimeout(1000);c.setRequestMethod("POST");c.setDoOutput(true);c.setRequestProperty("Content-Type","application/json");try(OutputStream out=c.getOutputStream()){out.write(encoded.getBytes("UTF-8"));}c.getResponseCode();}
                catch(Exception ignored){}finally{if(c!=null)c.disconnect();}
            });
        }catch(Exception ignored){}
    }
}
