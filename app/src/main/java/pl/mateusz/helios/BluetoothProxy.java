package pl.mateusz.helios;

import android.Manifest;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.SystemClock;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.regex.Pattern;

/**
 * SPEC 0.23: the clock as a Bluetooth proxy for Home Assistant. Scans while the helios/* channel is up and
 * sends advertisements in batches; makes GATT connections on HA's behalf and runs their operations one at a
 * time. Everything it holds belongs to the current channel: when the channel ends, every connection closes.
 */
// targetSdk 29 on an Android 10 clock: BLUETOOTH and BLUETOOTH_ADMIN are install-time permissions here, and the
// runtime BLUETOOTH_SCAN / BLUETOOTH_CONNECT that lint asks about do not exist before Android 12. Scanning is gated on canScan().
@android.annotation.SuppressLint("MissingPermission")
final class BluetoothProxy {
    /** Sends one helios/bt/* message on the live channel. */
    interface Sender { void send(JSONObject payload); }
    /** Answers one bt.* command: status ok or error, a short error code, optional data. */
    interface Reply { void done(String status,String code,JSONObject data); }

    static final String CAPABILITY="bluetooth";
    static final List<String> COMMANDS=Arrays.asList("bt.connect","bt.disconnect","bt.read","bt.write","bt.read_descriptor","bt.write_descriptor","bt.notify");
    static final int SLOTS=3; // the integration registers the same number of connection slots
    static final int MAX_WRITE=512; // the longest attribute value GATT allows
    private static final long FLUSH_MS=1000,OPERATION_TIMEOUT_MS=10000,SCAN_RESTART_MS=10000; // Android refuses more than 5 scan starts in 30 s
    private static final int BATCH=50;
    // A fresh connection usually means a burst of data. With a low-latency scan running the Sanitas SBM 67 got 68 of 96 records
    // through in the 20 s it sends for; the scan stays out of the way for the start of each new connection. Not for as long as
    // a link is open: a device that stays connected for hours must not blind the proxy.
    private static final long QUIET_AFTER_CONNECT_MS=15000;
    // One radio: a scan running while a connection is being set up made attempts fail (status 133) on the clock, so the scan
    // steps aside for an attempt - but only this long, and only when it has just had a fair run. An integration that retries
    // every few seconds for minutes must not blind everything else that listens through this clock.
    private static final long QUIET_WHILE_CONNECTING_MS=8000,FAIR_SCAN_RUN_MS=10000;
    // However many connections come and go, one silence never lasts longer than this: Home Assistant treats a device
    // unheard for 20 s as gone, so a longer gap would make everything else in range disappear.
    private static final long MAX_QUIET_MS=15000;
    // An unchanged advertisement is forwarded this often at most: sixty devices repeating themselves every 100 ms are not news,
    // and Home Assistant only needs to know they are still there.
    private static final long REPEAT_ADVERTISEMENT_MS=3000;
    private static final int MAX_REMEMBERED=500;
    private static final Pattern ADDRESS=Pattern.compile("^(?:[0-9A-F]{2}:){5}[0-9A-F]{2}$");
    private static final UUID CCCD=UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");

    private final Context context;
    private final BiConsumer<String,String> diagnostics;
    private final BluetoothAdapter adapter;
    // one thread owns all state below; Bluetooth callbacks only copy their values and hop onto it
    private final ScheduledExecutorService worker=Executors.newSingleThreadScheduledExecutor();
    private final Map<String,Object[]> heard=new LinkedHashMap<>(); // address -> rssi, bytes, time heard; guarded by itself
    private final Map<String,Object[]> forwarded=new HashMap<>(); // address -> bytes, time sent; worker thread only
    private final Map<Integer,Link> links=new HashMap<>();
    private Sender sender; // null while the channel is down
    private boolean enabled,scanning;
    private volatile String state="waiting";
    private volatile ScanCallback scan;
    private static final long RECHECK_MS=15000;
    // The Smart Clock 2 downgrades an unfiltered scan to opportunistic after 30 minutes
    // without onScanFailed. Bound each scan while HA keeps this mains-powered proxy enabled.
    private static final long SCAN_SESSION_MS=TimeUnit.MINUTES.toMillis(25);
    private volatile long lastPacketMs=-1;
    private static final int MAX_PENDING=32;
    private long lastScanStart,quietUntil,quietStart;
    private int nextConn=1;
    private ScheduledFuture<?> flusher,retry;

    BluetoothProxy(Context context,BiConsumer<String,String> diagnostics){
        this.context=context;this.diagnostics=diagnostics;
        this.adapter=context.getPackageManager().hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE)?BluetoothAdapter.getDefaultAdapter():null;
    }

    /** True when the clock has Bluetooth LE at all; scanning additionally needs the location permission. */
    boolean available(){return adapter!=null;}
    boolean canScan(){return context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)==PackageManager.PERMISSION_GRANTED;}

    String state(){return available()?state:"unsupported";}
    long packetAgeMs(){
        long packet=lastPacketMs;
        return packet<0?-1:Math.max(0,SystemClock.elapsedRealtime()-packet);
    }
    static boolean renewalDue(long started,long now){return now-started>=SCAN_SESSION_MS;}
    private void status(String next){
        if(!state.equals(next)){state=next;diag(next);}
    }
    private boolean locationEnabled(){
        android.location.LocationManager manager=(android.location.LocationManager)context.getSystemService(Context.LOCATION_SERVICE);
        if(android.os.Build.VERSION.SDK_INT>=28)return manager!=null&&manager.isLocationEnabled();
        return android.provider.Settings.Secure.getInt(context.getContentResolver(),android.provider.Settings.Secure.LOCATION_MODE,0)!=0;
    }
    /** Each subscription starts disabled until HA confirms a registered scanner in the connection event. */
    void start(Sender sender){run(()->{reset();this.sender=sender;refresh();});}
    private void reset(){
        sender=null;enabled=false;quietUntil=quietStart=0;closeAll();refresh();
    }
    void stop(){run(this::reset);}
    /** The proxy switch from the integration's options. */
    void setEnabled(boolean on){run(()->{if(enabled==on||sender==null)return;enabled=on;if(!on){quietUntil=quietStart=0;closeAll();}refresh();});}
    /** The location permission was just granted. */
    void permissionChanged(){run(this::refresh);}
    void shutdown(){stop();worker.shutdown();}

    private void run(Runnable task){try{worker.execute(task);}catch(RejectedExecutionException ignored){}}
    private void diag(String detail){if(diagnostics!=null)diagnostics.accept("bluetooth",detail);}

    // ---- scanning ----

    private final class Scan extends ScanCallback {
        @Override public void onScanResult(int type,ScanResult result){heard(this,result);}
        @Override public void onBatchScanResults(List<ScanResult> results){for(ScanResult result:results)heard(this,result);}
        @Override public void onScanFailed(int code){run(()->{
            if(scan!=this)return; // a callback from a previous subscription
            diag("scan_failed "+code);stopScanning();status("retrying");again(30000);
        });}
    }
    private void heard(ScanCallback source,ScanResult result){
        if(scan!=source||result.getScanRecord()==null||result.getDevice()==null)return;
        byte[] raw=trim(result.getScanRecord().getBytes());
        if(raw.length==0||raw.length>62)return;
        try{
            String address=result.getDevice().getAddress();
            synchronized(heard){
                if(scan!=source||heard.size()>=MAX_REMEMBERED&&!heard.containsKey(address))return;
                lastPacketMs=SystemClock.elapsedRealtime();
                heard.put(address,new Object[]{result.getRssi(),raw,lastPacketMs});
            }
        }catch(SecurityException ignored){} // permission changed while the binder callback was in flight
    }
    /** Android pads the advertisement and scan response to 62 bytes with zeros: keep the structures, drop the padding. */
    static byte[] trim(byte[] raw){
        int end=0;
        while(end<raw.length){int length=raw[end]&0xff;if(length==0||end+1+length>raw.length)break;end+=1+length;}
        return Arrays.copyOf(raw,end);
    }
    private void again(long delayMs){
        if(retry!=null)retry.cancel(false);
        try{retry=worker.schedule(this::refresh,delayMs,TimeUnit.MILLISECONDS);}catch(RejectedExecutionException ignored){}
    }
    /** Asks the scan to step aside for a connection. Granted only after a fair run, and never past MAX_QUIET_MS in one go. */
    private void stepAside(long ms){
        long now=SystemClock.elapsedRealtime();
        if(scanning){if(now-lastScanStart<FAIR_SCAN_RUN_MS)return;quietStart=now;}
        else if(now>=quietUntil)return; // stopped for another reason, or already due back: nothing to extend
        quietUntil=Math.min(Math.max(quietUntil,now+ms),quietStart+MAX_QUIET_MS);
    }
    private void stopScanning(){
        ScanCallback previous=scan;
        scan=null;scanning=false;
        if(flusher!=null){flusher.cancel(false);flusher=null;}
        synchronized(heard){heard.clear();lastPacketMs=-1;}
        if(previous==null)return;
        try{
            BluetoothLeScanner scanner=adapter.getBluetoothLeScanner();
            if(scanner!=null)scanner.stopScan(previous);
        }catch(RuntimeException e){diag("stop_failed "+e.getClass().getSimpleName());}
    }
    /** Keep the radio under the owner's control and re-check Android switches even when no packets arrive. */
    private void refresh(){
        if(retry!=null){retry.cancel(false);retry=null;}
        if(adapter==null||sender==null||!enabled){
            stopScanning();forwarded.clear();
            status(adapter==null?"unsupported":sender==null?"waiting":"disabled");return;
        }
        try{
            if(!canScan()){stopScanning();status("permission");again(RECHECK_MS);return;}
            if(!adapter.isEnabled()){stopScanning();status("radio_off");again(RECHECK_MS);return;}
            if(!locationEnabled()){stopScanning();status("location_off");again(RECHECK_MS);return;}
            long now=SystemClock.elapsedRealtime();
            if(now<quietUntil){stopScanning();status("busy");again(quietUntil-now);return;}
            boolean renew=scanning&&renewalDue(lastScanStart,now);
            if(scanning&&!renew){again(RECHECK_MS);return;}
            if(renew){
                // Same HA subscription and active GATT links. Drain the last partial batch,
                // retire this callback and keep the duplicate suppression window.
                flush();
                stopScanning();
            }
            long wait=lastScanStart+SCAN_RESTART_MS-now;
            if(lastScanStart>0&&wait>0){status("retrying");again(wait);return;}
            BluetoothLeScanner scanner=adapter.getBluetoothLeScanner();
            if(scanner==null){status("retrying");again(5000);return;}
            // Balanced scans leave time on the shared 2.4 GHz radio for voice and music.
            scan=new Scan();lastScanStart=now;
            scanner.startScan(null,new ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_BALANCED).build(),scan);
            scanning=true;status("scanning");
            if(renew)diag("scan_renewed");
            flusher=worker.scheduleWithFixedDelay(this::flush,FLUSH_MS,FLUSH_MS,TimeUnit.MILLISECONDS);
            again(RECHECK_MS);
        }catch(RuntimeException e){
            stopScanning();status("retrying");diag("scan_error "+e.getClass().getSimpleName());again(30000);
        }
    }
    /** Newest advertisement per address since the last flush, in messages of at most BATCH. */
    private void flush(){
        List<Map.Entry<String,Object[]>> batch;
        synchronized(heard){if(heard.isEmpty())return;batch=new ArrayList<>(heard.entrySet());heard.clear();}
        Sender to=sender;
        if(to==null||!enabled||!scanning)return;
        long now=SystemClock.elapsedRealtime();
        try{
            JSONArray items=new JSONArray();
            for(Map.Entry<String,Object[]> entry:batch){
                Object[] value=entry.getValue();
                Object[] before=forwarded.get(entry.getKey());
                if(before!=null&&now-(long)before[1]<REPEAT_ADVERTISEMENT_MS&&Arrays.equals((byte[])before[0],(byte[])value[1]))continue;
                if(forwarded.size()>=MAX_REMEMBERED)forwarded.clear();
                forwarded.put(entry.getKey(),new Object[]{value[1],now});
                items.put(new JSONArray().put(entry.getKey()).put((int)value[0]).put(Base64.getEncoder().encodeToString((byte[])value[1])).put(now-(long)value[2]));
                if(items.length()==BATCH){to.send(new JSONObject().put("type","helios/bt/adv").put("adv",items));items=new JSONArray();}
            }
            if(items.length()>0)to.send(new JSONObject().put("type","helios/bt/adv").put("adv",items));
        }catch(Exception e){diag("flush_error "+e.getClass().getSimpleName());}
    }

    // ---- commands ----

    /** Shape and ranges only; null when the command may run. */
    static String validate(String command,JSONObject args){
        if(!COMMANDS.contains(command))return "unknown_command";
        if(args.has("attempt")&&(!(args.opt("attempt") instanceof Integer)||args.optInt("attempt")<0))return "invalid_args";
        if(command.equals("bt.connect")){
            Object address=args.opt("address"),timeout=args.opt("timeout_ms");
            return address instanceof String&&ADDRESS.matcher((String)address).matches()&&timeout instanceof Integer&&(Integer)timeout>=1000&&(Integer)timeout<=30000?null:"invalid_args";
        }
        if(command.equals("bt.disconnect")&&!args.has("conn")){ // by address: a connect HA gave up on, whose connection it never learned the number of
            Object address=args.opt("address");
            return address instanceof String&&ADDRESS.matcher((String)address).matches()?null:"invalid_args";
        }
        if(!(args.opt("conn") instanceof Integer)||args.optInt("conn")<=0)return "invalid_args";
        if(command.equals("bt.disconnect"))return null;
        if(!(args.opt("handle") instanceof Integer)||(Integer)args.opt("handle")<0)return "invalid_args";
        if(command.equals("bt.notify"))return args.opt("enable") instanceof Boolean?null:"invalid_args";
        if(command.equals("bt.write")&&!(args.opt("response") instanceof Boolean))return "invalid_args";
        if(command.equals("bt.write")||command.equals("bt.write_descriptor")){
            Object data=args.opt("data");
            if(!(data instanceof String)||((String)data).length()>4*((MAX_WRITE+2)/3))return "invalid_args";
            try{return Base64.getDecoder().decode((String)data).length<=MAX_WRITE?null:"invalid_args";}catch(IllegalArgumentException e){return "invalid_args";}
        }
        return null;
    }

    /** Runs one validated bt.* command; reply is called exactly once, from the proxy's thread. */
    void execute(String command,JSONObject args,Reply reply){
        run(()->{
            try{
                if(adapter==null||sender==null||!enabled){reply.done("error","disabled",null);return;}
                if(command.equals("bt.connect")){connect(args,reply);return;}
                if(command.equals("bt.disconnect")&&!args.has("conn")){
                    // with an attempt number only that attempt goes: by now someone else may hold a newer link to this address
                    for(Link link:new ArrayList<>(links.values()))
                        if(link.address.equals(args.getString("address"))&&(!args.has("attempt")||link.attempt==args.getInt("attempt")))link.close("abandoned",false);
                    reply.done("ok",null,null);return;
                }
                Link link=links.get(args.getInt("conn"));
                if(link==null){reply.done("error","not_connected",null);return;}
                if(command.equals("bt.disconnect")){link.close("disconnected",false);reply.done("ok",null,null);return;}
                link.enqueue(new Operation(command,args,reply));
            }catch(Exception e){reply.done("error",e.getClass().getSimpleName(),null);}
        });
    }
    private void connect(JSONObject args,Reply reply) throws Exception {
        String address=args.getString("address");
        if(links.size()>=SLOTS){reply.done("error","no_slots",null);return;}
        for(Link other:links.values())if(other.address.equals(address)){reply.done("error","already_connected",null);return;}
        if(!adapter.isEnabled()){reply.done("error","bluetooth_off",null);return;}
        BluetoothDevice device=adapter.getRemoteDevice(address);
        Link link=new Link(nextConn++,address,args.optInt("attempt",-1),reply);
        links.put(link.id,link);
        try{
            stepAside(QUIET_WHILE_CONNECTING_MS);
            refresh();
            link.gatt=device.connectGatt(context,false,link,BluetoothDevice.TRANSPORT_LE);
            if(link.gatt==null){link.close("connect_failed",false);return;}
            link.arm(args.getInt("timeout_ms"));
        }catch(RuntimeException e){link.close("connect_failed",false);}
    }
    private void closeAll(){for(Link link:new ArrayList<>(links.values()))link.close("channel_closed",false);}

    private static final class Operation {
        final String command;final JSONObject args;final Reply reply;
        Operation(String command,JSONObject args,Reply reply){this.command=command;this.args=args;this.reply=reply;}
    }

    /** One GATT connection. Android runs one operation per connection at a time, so they queue here. */
    private final class Link extends BluetoothGattCallback {
        final int id,attempt;final String address;
        BluetoothGatt gatt;
        private Reply connecting; // set until bt.connect has been answered
        private int mtu=23;
        private boolean closed;
        private final List<Object> handles=new ArrayList<>(); // handle = index; services, characteristics and descriptors share one numbering
        private final Map<Object,Integer> index=new IdentityHashMap<>();
        private final ArrayDeque<Operation> queue=new ArrayDeque<>();
        private Operation current;
        private ScheduledFuture<?> timeout;

        Link(int id,String address,int attempt,Reply connecting){this.id=id;this.address=address;this.attempt=attempt;this.connecting=connecting;}

        void arm(long ms){
            disarm();
            try{timeout=worker.schedule(this::timedOut,ms,TimeUnit.MILLISECONDS);}catch(RejectedExecutionException ignored){}
        }
        /** A connect that never finished, or an operation whose callback never came. The connection goes either way: a late callback would otherwise answer the next operation with the previous one's value. */
        private void timedOut(){
            timeout=null;
            if(connecting!=null){close("timeout",false);return;}
            if(current!=null){Operation late=current;current=null;late.reply.done("error","timeout",null);}
            close("timeout",true);
        }
        private void disarm(){if(timeout!=null){timeout.cancel(false);timeout=null;}}

        /** Ends the connection for good: answers whatever is waiting, and tells HA when it did not ask for this. */
        void close(String code,boolean unsolicited){
            if(closed)return;
            closed=true;disarm();links.remove(id);
            if(gatt!=null){
                try{gatt.disconnect();}catch(RuntimeException ignored){}
                try{gatt.close();}catch(RuntimeException ignored){}
            }
            if(connecting!=null){Reply reply=connecting;connecting=null;reply.done("error",code,null);unsolicited=false;refresh();}
            if(current!=null){current.reply.done("error","disconnected",null);current=null;}
            for(Operation waiting:queue)waiting.reply.done("error","disconnected",null);
            queue.clear();
            Sender to=sender;
            if(unsolicited&&to!=null)try{to.send(new JSONObject().put("type","helios/bt/event").put("conn",id).put("event","disconnected"));}catch(Exception ignored){}
        }

        void enqueue(Operation operation){
            if(connecting!=null){operation.reply.done("error","not_connected",null);return;}
            if(queue.size()>=MAX_PENDING){operation.reply.done("error","queue_full",null);return;}
            queue.add(operation);next();
        }
        private void next(){
            while(current==null&&!closed&&!queue.isEmpty()){
                current=queue.poll();
                String failed;
                try{failed=begin(current);}catch(Exception e){failed=e.getClass().getSimpleName();}
                if(failed!=null)complete("error",failed,null);
                else if(current!=null)arm(OPERATION_TIMEOUT_MS);
            }
        }
        /** Starts the operation; null when its callback will finish it (or it already finished), otherwise an error code. */
        private String begin(Operation operation) throws Exception {
            int handle=operation.args.getInt("handle");
            Object target=handle<handles.size()?handles.get(handle):null;
            switch(operation.command){
                case "bt.read":
                    if(!(target instanceof BluetoothGattCharacteristic))return "invalid_handle";
                    return gatt.readCharacteristic((BluetoothGattCharacteristic)target)?null:"gatt_busy";
                case "bt.write":{
                    if(!(target instanceof BluetoothGattCharacteristic))return "invalid_handle";
                    BluetoothGattCharacteristic characteristic=(BluetoothGattCharacteristic)target;
                    characteristic.setWriteType(operation.args.getBoolean("response")?BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT:BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE);
                    characteristic.setValue(Base64.getDecoder().decode(operation.args.getString("data")));
                    return gatt.writeCharacteristic(characteristic)?null:"gatt_busy";}
                case "bt.read_descriptor":
                    if(!(target instanceof BluetoothGattDescriptor))return "invalid_handle";
                    return gatt.readDescriptor((BluetoothGattDescriptor)target)?null:"gatt_busy";
                case "bt.write_descriptor":{
                    if(!(target instanceof BluetoothGattDescriptor))return "invalid_handle";
                    BluetoothGattDescriptor descriptor=(BluetoothGattDescriptor)target;
                    descriptor.setValue(Base64.getDecoder().decode(operation.args.getString("data")));
                    return gatt.writeDescriptor(descriptor)?null:"gatt_busy";}
                case "bt.notify":{
                    if(!(target instanceof BluetoothGattCharacteristic))return "invalid_handle";
                    BluetoothGattCharacteristic characteristic=(BluetoothGattCharacteristic)target;
                    boolean enable=operation.args.getBoolean("enable");
                    if(!gatt.setCharacteristicNotification(characteristic,enable))return "gatt_busy";
                    BluetoothGattDescriptor cccd=characteristic.getDescriptor(CCCD);
                    if(cccd==null){complete("ok",null,null);return null;} // nothing to tell the device
                    // notifications are preferred over indications when a characteristic offers both, as bleak does everywhere
                    boolean notify=(characteristic.getProperties()&BluetoothGattCharacteristic.PROPERTY_NOTIFY)!=0;
                    cccd.setValue(!enable?BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE:notify?BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE:BluetoothGattDescriptor.ENABLE_INDICATION_VALUE);
                    return gatt.writeDescriptor(cccd)?null:"gatt_busy";}
                default:return "unknown_command";
            }
        }
        private void complete(String status,String code,JSONObject data){
            if(current==null)return;
            disarm();
            Operation done=current;current=null;
            done.reply.done(status,code,data);
            next();
        }
        private void finished(int status,byte[] value){
            if(status!=BluetoothGatt.GATT_SUCCESS){complete("error","gatt_"+status,null);return;}
            try{complete("ok",null,value==null?null:new JSONObject().put("data",Base64.getEncoder().encodeToString(value)));}catch(Exception e){complete("error","encoding",null);}
        }
        private void discovered(int status){
            if(connecting==null||closed)return;
            if(status!=BluetoothGatt.GATT_SUCCESS){close("gatt_"+status,false);return;}
            try{
                JSONArray services=new JSONArray();
                for(BluetoothGattService service:gatt.getServices()){
                    JSONArray characteristics=new JSONArray();
                    JSONObject serviceJson=new JSONObject().put("uuid",service.getUuid().toString()).put("handle",handle(service));
                    for(BluetoothGattCharacteristic characteristic:service.getCharacteristics()){
                        JSONArray descriptors=new JSONArray();
                        JSONObject characteristicJson=new JSONObject().put("uuid",characteristic.getUuid().toString()).put("handle",handle(characteristic)).put("properties",characteristic.getProperties());
                        for(BluetoothGattDescriptor descriptor:characteristic.getDescriptors())descriptors.put(new JSONObject().put("uuid",descriptor.getUuid().toString()).put("handle",handle(descriptor)));
                        characteristics.put(characteristicJson.put("descriptors",descriptors));
                    }
                    services.put(serviceJson.put("characteristics",characteristics));
                }
                disarm();
                Reply reply=connecting;connecting=null;
                reply.done("ok",null,new JSONObject().put("conn",id).put("mtu",mtu).put("services",services));
                stepAside(QUIET_AFTER_CONNECT_MS);
                refresh(); // schedules the scan's return
            }catch(Exception e){close(e.getClass().getSimpleName(),false);}
        }
        private int handle(Object attribute){handles.add(attribute);index.put(attribute,handles.size()-1);return handles.size()-1;}

        // Bluetooth callbacks arrive on a binder thread: copy the value there, do the work on ours
        @Override public void onConnectionStateChange(BluetoothGatt g,int status,int state){
            run(()->{
                if(closed)return;
                // No MTU request: the Sanitas SBM 67 answered one after 640 ms and then sent nothing, and once hung up 80 ms after it;
                // without it (as from a PC) the same monitor delivers. A device that wants a larger MTU asks for it itself and
                // onMtuChanged records it. ponytail: no way for HA to ask for a bigger MTU; add a bt.connect argument if an integration needs one.
                if(status!=BluetoothGatt.GATT_SUCCESS||state==BluetoothProfile.STATE_DISCONNECTED){close("gatt_"+status,true);return;}
                if(state==BluetoothProfile.STATE_CONNECTED)try{
                    if(!g.discoverServices())close("discovery_failed",false);
                }catch(RuntimeException e){close("discovery_failed",false);}
            });
        }
        @Override public void onMtuChanged(BluetoothGatt g,int size,int status){
            run(()->{if(!closed&&status==BluetoothGatt.GATT_SUCCESS)mtu=size;});
        }
        @Override public void onServicesDiscovered(BluetoothGatt g,int status){run(()->discovered(status));}
        @Override public void onCharacteristicRead(BluetoothGatt g,BluetoothGattCharacteristic characteristic,int status){
            byte[] value=copy(characteristic.getValue());run(()->finished(status,value));
        }
        @Override public void onCharacteristicWrite(BluetoothGatt g,BluetoothGattCharacteristic characteristic,int status){run(()->finished(status,null));}
        @Override public void onDescriptorRead(BluetoothGatt g,BluetoothGattDescriptor descriptor,int status){
            byte[] value=copy(descriptor.getValue());run(()->finished(status,value));
        }
        @Override public void onDescriptorWrite(BluetoothGatt g,BluetoothGattDescriptor descriptor,int status){run(()->finished(status,null));}
        @Override public void onCharacteristicChanged(BluetoothGatt g,BluetoothGattCharacteristic characteristic){
            byte[] value=copy(characteristic.getValue());
            run(()->{
                Integer handle=index.get(characteristic);Sender to=sender;
                if(closed||handle==null||to==null)return;
                try{to.send(new JSONObject().put("type","helios/bt/event").put("conn",id).put("event","notify").put("handle",handle).put("data",Base64.getEncoder().encodeToString(value)));}catch(Exception ignored){}
            });
        }
    }
    private static byte[] copy(byte[] value){return value==null?new byte[0]:value.clone();}
}
