package pl.mateusz.helios;

import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.os.Handler;

import org.json.JSONObject;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** A single URL supplied by HA. All player operations and callbacks run on main. No queue, URL log or automatic replay. */
final class DirectAudio {
    static final int PREPARE_MS=12000;
    private final Handler main;
    private final AudioManager audio;
    private final Runnable changed;
    private MediaPlayer player;
    private Consumer<String> pending;
    private Runnable timeout;
    private AudioManager.OnAudioFocusChangeListener focus;
    private boolean muted,ducked,voice;
    private int focusGeneration;
    private volatile String state="none",title;

    DirectAudio(Handler main,AudioManager audio,Runnable changed){
        this.main=main;this.audio=audio;this.changed=changed;
    }
    static String validate(JSONObject args){
        Object raw=args.opt("url");
        if(!(raw instanceof String)||((String)raw).length()>8192)return "invalid_args";
        if(args.has("title")){
            Object name=args.opt("title");
            if(!(name instanceof String)||((String)name).length()>240||((String)name).contains("://"))return "invalid_args";
        }
        if(args.length()!=(args.has("title")?2:1))return "invalid_args";
        try{
            URI u=new URI((String)raw);
            if(!("http".equalsIgnoreCase(u.getScheme())||"https".equalsIgnoreCase(u.getScheme()))
                    ||u.getHost()==null||u.getRawUserInfo()!=null||u.getRawFragment()!=null
                    ||u.getPort()==0||u.getPort()>65535)return "invalid_args";
        }catch(URISyntaxException invalid){return "invalid_args";}
        return null;
    }
    boolean active(){return !"none".equals(state);}
    boolean muted(){return muted;}
    String state(){return state;}
    String title(){return title;}

    void play(JSONObject args,BooleanSupplier current,Consumer<String> reply){
        if(!current.getAsBoolean()){reply.accept("disconnected");return;}
        if(validate(args)!=null){reply.accept("invalid_args");return;}
        finish("replaced");
        pending=reply;
        title=args.optString("title","").trim();
        if(title.isEmpty())title="Home Assistant";
        state="buffering";
        try{
            MediaPlayer next=new MediaPlayer();
            player=next;
            next.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build());
            next.setOnErrorListener((p,what,extra)->{if(p==player)finish("media_error");return true;});
            next.setOnCompletionListener(p->{if(p==player)finish("media_ended");});
            next.setOnPreparedListener(p->{
                if(p!=player)return;
                if(!current.getAsBoolean()){finish("disconnected");return;}
                String error=start(p);
                if(error!=null){finish(error);return;}
                confirm(null);
                changed.run();
            });
            // A network URI is handed directly to Android. Never attach the clock's HA credentials.
            next.setDataSource(args.optString("url"));
            timeout=()->{if(next==player)finish("media_timeout");};
            main.postDelayed(timeout,PREPARE_MS);
            next.prepareAsync();
            changed.run();
        }catch(java.io.IOException|RuntimeException e){finish("media_error");}
    }
    private String start(MediaPlayer source){
        try{
            int gen=++focusGeneration;
            AudioManager.OnAudioFocusChangeListener listener=change->main.post(()->{
                if(gen!=focusGeneration||source!=player||focus==null)return;
                if(change==AudioManager.AUDIOFOCUS_LOSS){finish("focus_lost");return;}
                if(change==AudioManager.AUDIOFOCUS_LOSS_TRANSIENT){command("pause");return;}
                ducked=change==AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK;
                applyGain();
            });
            if(audio.requestAudioFocus(listener,AudioManager.STREAM_MUSIC,AudioManager.AUDIOFOCUS_GAIN)
                    !=AudioManager.AUDIOFOCUS_REQUEST_GRANTED)return "speaker_busy";
            focus=listener;ducked=false;
            applyGain();
            source.start();
            state="playing";
            return null;
        }catch(RuntimeException e){return "media_error";}
    }
    private void releaseFocus(){
        focusGeneration++;
        if(focus!=null){
            try{audio.abandonAudioFocus(focus);}catch(RuntimeException ignored){}
            focus=null;
        }
    }
    private void applyGain(){
        if(player==null)return;
        float gain=muted?0f:voice||ducked?HeliosService.DUCK_GAIN:1f;
        try{player.setVolume(gain,gain);}catch(IllegalStateException ignored){}
    }
    void mute(boolean value){muted=value;applyGain();changed.run();}
    void voice(boolean value){voice=value;applyGain();}
    String command(String action){
        if(player==null)return "no_music";
        if("stop".equals(action)){finish("stopped");return null;}
        if("buffering".equals(state))return "busy";
        try{
            if("pause".equals(action)){
                if("playing".equals(state)){player.pause();releaseFocus();state="paused";changed.run();}
            }else if("play".equals(action)){
                if("paused".equals(state)){
                    String error=start(player);
                    if(error!=null){releaseFocus();return error;}
                    changed.run();
                }
            }else return "unknown_command";
            return null;
        }catch(RuntimeException error){finish("media_error");return "media_error";}
    }
    void stop(){finish("stopped");}
    private void confirm(String error){
        if(timeout!=null){main.removeCallbacks(timeout);timeout=null;}
        Consumer<String> reply=pending;
        pending=null;
        if(reply!=null)reply.accept(error);
    }
    private void finish(String reason){
        if(!active()&&pending==null)return;
        MediaPlayer old=player;
        player=null;title=null;state="none";muted=false;ducked=false;
        if(old!=null)try{old.release();}catch(RuntimeException ignored){}
        releaseFocus();
        confirm(reason);
        changed.run();
    }
}
