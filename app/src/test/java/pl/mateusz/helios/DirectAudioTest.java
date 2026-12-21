package pl.mateusz.helios;

import org.json.JSONObject;
import org.junit.Test;
import static org.junit.Assert.*;

public class DirectAudioTest {
    private static String validate(JSONObject args){return HeliosDeviceClient.validate("music.play_media",args);}
    @Test public void acceptsHttpAudioAndSignedLocalMedia() throws Exception {
        assertNull(validate(new JSONObject().put("url","http://[::1]:8123/media/local/test.wav?authSig=demo")));
        assertNull(validate(new JSONObject().put("url","https://radio.example.org/live.mp3").put("title","Radio")));
    }
    @Test public void noLocalFilesInjectedHeadersOrCredentialUrls() throws Exception {
        for(String url:new String[]{"", "relative", "file:///system", "content://media/1", "http://", "rtsp://camera", "http://host:99999/",
                "https://user:pass@radio", "http://radio/\r\nHeader: value", "https://host/#bad"})
            assertEquals(url,"invalid_args",validate(new JSONObject().put("url",url)));
        assertEquals("invalid_args",validate(new JSONObject().put("url","https://host").put("headers",new JSONObject())));
        assertEquals("invalid_args",validate(new JSONObject().put("url","https://host").put("title","https://host/?authSig=dummy")));
        assertEquals("invalid_args",validate(new JSONObject().put("url",JSONObject.NULL)));
    }
}
