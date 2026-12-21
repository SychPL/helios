package pl.mateusz.helios;

import org.json.JSONObject;
import java.util.regex.Pattern;

/**
 * The banner Home Assistant sends with helios.show_banner (SPEC 0.22). Pure logic, no Android: the argument check shared
 * with the command channel, one slot where the newest banner wins, its expiry and the blink it asks for. The clock is the
 * caller's monotonic clock, so a wall-clock jump never ends a banner early.
 */
final class BannerModel {
    static final int TITLE_MAX=40,MESSAGE_MAX=120,DURATION_MIN=5,DURATION_MAX=3600,DURATION_DEFAULT=60;
    private static final Pattern IMAGE_ENTITY=Pattern.compile("(image|camera)\\.[a-z0-9_]+");

    static final class Banner {
        final long id;final String title,message,imageEntity;final long receivedAt,expiresAt;final boolean blink,sound,wake;
        Banner(long id,String title,String message,String imageEntity,long receivedAt,long expiresAt,boolean blink,boolean sound,boolean wake){
            this.id=id;this.title=title;this.message=message;this.imageEntity=imageEntity;this.receivedAt=receivedAt;this.expiresAt=expiresAt;this.blink=blink;this.sound=sound;this.wake=wake;
        }
    }

    private Banner current;private long nextId;

    /** The same ranges as the HA action schema (pkt 1); null = valid, otherwise the code the channel answers with. */
    static String validate(JSONObject args){
        if(!text(args.opt("title"),1,TITLE_MAX))return "invalid_args";
        if(args.has("message")&&!text(args.opt("message"),0,MESSAGE_MAX))return "invalid_args";
        if(args.has("image_entity")&&!(args.opt("image_entity") instanceof String&&IMAGE_ENTITY.matcher((String)args.opt("image_entity")).matches()))return "invalid_args";
        if(args.has("duration")){Object d=args.opt("duration");if(!(d instanceof Integer)||(Integer)d<DURATION_MIN||(Integer)d>DURATION_MAX)return "invalid_args";}
        for(String flag:new String[]{"blink","sound","wake_screen"})if(args.has(flag)&&!(args.opt(flag) instanceof Boolean))return "invalid_args";
        return null;
    }
    /** Code points, like Python's len() on the HA side, so an emoji counts once on both ends. */
    private static boolean text(Object value,int min,int max){
        if(!(value instanceof String))return false;
        String s=(String)value;int n=s.codePointCount(0,s.length());
        return n<=max&&(min==0||s.trim().length()>=min);
    }

    /** Newest wins (pkt 3.3): replaces whatever is up and counts its own time from now. Arguments are already validated. */
    Banner accept(JSONObject args,long now){
        current=new Banner(++nextId,args.optString("title",""),optText(args,"message"),optText(args,"image_entity"),now,
            now+args.optInt("duration",DURATION_DEFAULT)*1000L,args.optBoolean("blink",false),args.optBoolean("sound",false),args.optBoolean("wake_screen",true));
        return current;
    }
    private static String optText(JSONObject args,String key){String v=args.optString(key,"");return v.isEmpty()?null:v;}

    /** The banner alive at this moment, shown or waiting; an expired one is dropped here. */
    Banner current(long now){if(current!=null&&now>=current.expiresAt)current=null;return current;}
    /** On screen now: a banner that may not wake the screen waits behind the night clock (pkt 3.4). */
    boolean visible(long now,boolean night){Banner b=current(now);return b!=null&&!(night&&!b.wake);}
    /** pkt 3.5: from acceptance to its end, shown or waiting. */
    boolean blink(long now){Banner b=current(now);return b!=null&&b.blink;}
    /** A tap closes it; only the banner tapped, so a newer one that arrived meanwhile stays. */
    void dismiss(long id){if(current!=null&&current.id==id)current=null;}

    /** Where HA serves the picture of an image or camera entity; the token goes in a header, never in this path. */
    static String imagePath(String entity){return (entity.startsWith("camera.")?"/api/camera_proxy/":"/api/image_proxy/")+entity;}
}
