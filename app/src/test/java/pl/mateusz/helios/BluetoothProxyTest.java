package pl.mateusz.helios;

import static org.junit.Assert.*;

import org.json.JSONObject;
import org.junit.Test;

import java.util.Base64;

/** SPEC 0.23: the parts of the Bluetooth proxy that need no radio - what a bt.* command may look like and what an advertisement is cut down to. */
public class BluetoothProxyTest {
    private static String check(String command,String args) throws Exception {return BluetoothProxy.validate(command,new JSONObject(args));}
    private static String b64(int length){return Base64.getEncoder().encodeToString(new byte[length]);}

    @Test public void scanIsRenewedBeforeAndroidTenStopsDeliveringResults(){
        long start=123_456_789L;
        long session=25*60_000L;
        assertFalse(BluetoothProxy.renewalDue(start,start));
        assertFalse(BluetoothProxy.renewalDue(start,start+session-1));
        assertTrue(BluetoothProxy.renewalDue(start,start+session));
        assertTrue(BluetoothProxy.renewalDue(start,start+30*60_000L));
        long resumed=start+session+15_000;
        assertFalse(BluetoothProxy.renewalDue(resumed,resumed+10_000));
        assertTrue(BluetoothProxy.renewalDue(resumed,resumed+session));
    }

    @Test public void connectNeedsAnUppercaseAddressAndABoundedTimeout() throws Exception {
        assertNull(check("bt.connect","{\"address\":\"02:00:00:AB:CD:EF\",\"timeout_ms\":10000}"));
        assertEquals("invalid_args",check("bt.connect","{\"address\":\"02:00:00:ab:cd:ef\",\"timeout_ms\":10000}"));
        assertEquals("invalid_args",check("bt.connect","{\"address\":\"28:FD:80:0A:10\",\"timeout_ms\":10000}"));
        assertEquals("invalid_args",check("bt.connect","{\"address\":\"02:00:00:AB:CD:EF\"}"));
        assertEquals("invalid_args",check("bt.connect","{\"address\":\"02:00:00:AB:CD:EF\",\"timeout_ms\":999}"));
        assertEquals("invalid_args",check("bt.connect","{\"address\":\"02:00:00:AB:CD:EF\",\"timeout_ms\":30001}"));
    }

    @Test public void operationsNeedAConnectionAndAHandle() throws Exception {
        assertNull(check("bt.disconnect","{\"conn\":1}"));
        assertEquals("invalid_args",check("bt.disconnect","{}"));
        assertNull(check("bt.disconnect","{\"address\":\"02:00:00:AB:CD:EF\"}")); // a connect HA gave up on
        assertEquals("invalid_args",check("bt.disconnect","{\"address\":\"nope\"}"));
        assertNull(check("bt.disconnect","{\"address\":\"02:00:00:AB:CD:EF\",\"attempt\":7}")); // only that attempt, not a newer link to the same address
        assertEquals("invalid_args",check("bt.disconnect","{\"address\":\"02:00:00:AB:CD:EF\",\"attempt\":\"7\"}"));
        assertNull(check("bt.connect","{\"address\":\"02:00:00:AB:CD:EF\",\"timeout_ms\":10000,\"attempt\":7}"));
        assertNull(check("bt.read","{\"conn\":1,\"handle\":0}"));
        assertNull(check("bt.read_descriptor","{\"conn\":1,\"handle\":7}"));
        assertEquals("invalid_args",check("bt.read","{\"conn\":1}"));
        assertEquals("invalid_args",check("bt.read","{\"conn\":1,\"handle\":-1}"));
        assertEquals("invalid_args",check("bt.read","{\"conn\":\"1\",\"handle\":2}"));
        assertNull(check("bt.notify","{\"conn\":1,\"handle\":2,\"enable\":true}"));
        assertEquals("invalid_args",check("bt.notify","{\"conn\":1,\"handle\":2}"));
    }

    @Test public void writesCarryBoundedBase64() throws Exception {
        assertNull(check("bt.write","{\"conn\":1,\"handle\":2,\"data\":\""+b64(BluetoothProxy.MAX_WRITE)+"\",\"response\":false}"));
        assertNull(check("bt.write_descriptor","{\"conn\":1,\"handle\":3,\"data\":\"AQA=\"}"));
        assertEquals("invalid_args",check("bt.write","{\"conn\":1,\"handle\":2,\"data\":\""+b64(BluetoothProxy.MAX_WRITE+1)+"\",\"response\":true}"));
        assertEquals("invalid_args",check("bt.write","{\"conn\":1,\"handle\":2,\"data\":\"AQA=\"}")); // response is not optional: the two write types differ on the wire
        assertEquals("invalid_args",check("bt.write","{\"conn\":1,\"handle\":2,\"data\":\"not base64!\",\"response\":true}"));
        assertEquals("invalid_args",check("bt.write_descriptor","{\"conn\":1,\"handle\":3}"));
    }

    @Test public void anythingElseIsUnknown() throws Exception {
        assertEquals("unknown_command",check("bt.pair","{\"conn\":1}"));
        assertEquals("unknown_command",check("lamp.turn_on","{}"));
        assertEquals("unknown_command",HeliosDeviceClient.validate("bt.connect",new JSONObject()));
    }

    @Test public void advertisementLosesItsZeroPadding() {
        byte[] padded=new byte[62];
        byte[] structures={2,1,6,3,3,0x10,0x18};
        System.arraycopy(structures,0,padded,0,structures.length);
        assertArrayEquals(structures,BluetoothProxy.trim(padded));
        assertArrayEquals(structures,BluetoothProxy.trim(structures));
        assertEquals(0,BluetoothProxy.trim(new byte[62]).length);
        assertArrayEquals(new byte[]{2,1,6},BluetoothProxy.trim(new byte[]{2,1,6,9,1,2})); // a structure running past the end is dropped whole
    }
}
