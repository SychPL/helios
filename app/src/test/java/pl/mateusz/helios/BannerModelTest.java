package pl.mateusz.helios;

import org.json.JSONObject;
import org.junit.Test;
import static org.junit.Assert.*;

public class BannerModelTest {
    private static JSONObject args(String json){try{return new JSONObject(json);}catch(org.json.JSONException e){throw new AssertionError(e);}}
    private static String times(String s,int n){StringBuilder b=new StringBuilder();for(int i=0;i<n;i++)b.append(s);return b.toString();}

    @Test public void validatesTheSameRangesAsTheHaAction(){
        assertNull(BannerModel.validate(args("{\"title\":\"Kurier\"}")));
        assertNull(BannerModel.validate(args("{\"title\":\"Kurier\",\"message\":\"Front\",\"image_entity\":\"image.camera_front_person\",\"duration\":3600,\"blink\":true,\"sound\":false,\"wake_screen\":false}")));
        assertNull(BannerModel.validate(args("{\"title\":\"x\",\"image_entity\":\"camera.camera_front\",\"duration\":5}")));
        assertNull(BannerModel.validate(args("{\"title\":\""+times("📦",40)+"\"}"))); // 40 emoji = 40 code points, as HA counts them
        String[] bad={"{}","{\"title\":\"\"}","{\"title\":\"   \"}","{\"title\":\""+times("a",41)+"\"}","{\"title\":5}",
            "{\"title\":\"t\",\"message\":\""+times("a",121)+"\"}","{\"title\":\"t\",\"image_entity\":\"sensor.x\"}","{\"title\":\"t\",\"image_entity\":\"image.X\"}",
            "{\"title\":\"t\",\"image_entity\":\"image.a/../../api/states\"}","{\"title\":\"t\",\"duration\":4}","{\"title\":\"t\",\"duration\":3601}",
            "{\"title\":\"t\",\"duration\":\"60\"}","{\"title\":\"t\",\"duration\":6.5}","{\"title\":\"t\",\"blink\":\"true\"}","{\"title\":\"t\",\"wake_screen\":1}"};
        for(String b:bad)assertEquals(b,"invalid_args",BannerModel.validate(args(b)));
    }

    @Test public void newestWinsAndCountsItsOwnTime(){
        BannerModel m=new BannerModel();
        BannerModel.Banner a=m.accept(args("{\"title\":\"A\",\"duration\":10}"),1_000);
        assertEquals(11_000,a.expiresAt);assertTrue(a.wake);assertFalse(a.blink);assertFalse(a.sound);assertNull(a.message);assertNull(a.imageEntity);
        BannerModel.Banner b=m.accept(args("{\"title\":\"B\",\"duration\":5}"),9_000);
        assertSame(b,m.current(10_500));assertEquals(14_000,b.expiresAt);
        assertNull(m.current(14_000));assertFalse(m.visible(14_000,false));
    }

    @Test public void aBannerThatMayNotWakeTheScreenWaitsButStillBlinks(){
        BannerModel m=new BannerModel();
        m.accept(args("{\"title\":\"A\",\"duration\":60,\"wake_screen\":false,\"blink\":true}"),0);
        assertFalse(m.visible(1_000,true));assertTrue(m.blink(1_000)); // behind the night clock: not shown, the lamp still says so
        assertTrue(m.visible(30_000,false)); // the screen woke within its time
        assertFalse(m.visible(60_000,false));assertFalse(m.blink(60_000));
        m.accept(args("{\"title\":\"W\",\"duration\":60}"),0);
        assertTrue(m.visible(0,true)); // a waking banner is shown even while the night clock is still up
    }

    @Test public void aTapClosesOnlyTheBannerItWasOn(){
        BannerModel m=new BannerModel();
        BannerModel.Banner a=m.accept(args("{\"title\":\"A\"}"),0);
        BannerModel.Banner b=m.accept(args("{\"title\":\"B\"}"),100);
        m.dismiss(a.id);assertSame(b,m.current(200));
        m.dismiss(b.id);assertNull(m.current(200));
    }

    @Test public void picturesComeFromTheProxyOfTheirDomain(){
        assertEquals("/api/image_proxy/image.camera_front_person",BannerModel.imagePath("image.camera_front_person"));
        assertEquals("/api/camera_proxy/camera.camera_front",BannerModel.imagePath("camera.camera_front"));
    }
}
