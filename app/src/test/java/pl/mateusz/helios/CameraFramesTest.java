package pl.mateusz.helios;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.junit.Test;
import static org.junit.Assert.*;

public class CameraFramesTest {
    private static ByteArrayInputStream data(String text){return new ByteArrayInputStream(text.getBytes(StandardCharsets.ISO_8859_1));}

    @Test public void acceptsTheHomeAssistantStreamAndNativeMjpeg() throws Exception {
        ByteArrayInputStream in=data("--frameboundary\r\nContent-Type: image/jpeg\r\nContent-Length: 4\r\n\r\nabcd\r\n"
                +"--frameboundary\r\ncontent-type: image/jpeg\r\n\r\n\u00ff\u00d8xy\u00ff\u00d9\r\n--frameboundary--\r\n");
        assertArrayEquals(new byte[]{97,98,99,100},CameraFrames.next(in));
        assertArrayEquals(new byte[]{-1,-40,120,121,-1,-39},CameraFrames.next(in));
        assertThrows(IOException.class,()->CameraFrames.next(in));
    }
    @Test public void refusesMalformedOrOversizedPartsBeforeDecoding(){
        for(String bad:new String[]{"invalid\r\n\r\n", "--a\ncontent-length: 2147483648\n\n",
                "--a\nContent-Length: 4999999\n\n", "--a\nContent-Length: -1\n\n",
                "--a\nContent-Length: 2\nContent-Length: 1\n\nXY", "--a\nContent-Length: 5\n\nX",
                "--a\n\nnot JPEG", "--a\n\n\u00ff\u00d8partial",new String(new char[9000])})
            assertThrows(IOException.class,()->CameraFrames.next(data(bad)));
    }
    @Test public void onlyACameraIdCanReachTheProxy(){
        assertEquals("/api/camera_proxy_stream/camera.front",CameraFrames.path("camera.front"));
        for(String raw:new String[]{"image.a","camera.xxx/../a","camera.xxx?token=other","camera.xx#other","https://example.test"})
            assertThrows(IllegalArgumentException.class,()->CameraFrames.path(raw));
    }
}
