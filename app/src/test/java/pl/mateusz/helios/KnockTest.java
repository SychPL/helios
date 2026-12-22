package pl.mateusz.helios;

import org.junit.Test;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import static org.junit.Assert.*;

/** Plays a recording made on a real clock through the detector. */
public class KnockTest {
    private static final int REST=60; // readings of calm around each piece, enough to end a series
    /** The recorded pieces of one kind, 0.7 s each at 100 Hz, in m/s2; the shake begins 0.2 s in. */
    private static List<float[][]> recorded(String kind) throws IOException {
        List<float[][]> all=new ArrayList<>();List<float[]> piece=null;
        try(BufferedReader in=new BufferedReader(new InputStreamReader(KnockTest.class.getResourceAsStream("/knocks.txt"),StandardCharsets.UTF_8))){
            for(String line;(line=in.readLine())!=null;){
                if(line.startsWith("#"))continue;
                String[] p=line.split(" ");
                if(p.length==2){if(piece!=null)all.add(piece.toArray(new float[0][]));piece=p[0].equals(kind)?new ArrayList<>():null;continue;}
                if(piece!=null)piece.add(new float[]{Integer.parseInt(p[1])*9.81f/1000,Integer.parseInt(p[2])*9.81f/1000,Integer.parseInt(p[3])*9.81f/1000});
            }
            if(piece!=null)all.add(piece.toArray(new float[0][]));
        }
        assertFalse(kind,all.isEmpty());
        return all;
    }
    /** What the detector says of these readings with calm before and after them. */
    private static List<Integer> series(float[][] readings){
        Knock knock=new Knock();List<Integer> out=new ArrayList<>();long now=1000;
        for(int i=-REST;i<readings.length+REST;i++,now+=10){
            float[] v=readings[Math.max(0,Math.min(readings.length-1,i))];
            int n=knock.felt(now,v[0],v[1],v[2]);if(n>0)out.add(n);
        }
        return out;
    }
    /** The same knock again after each of these pauses, laid over the ringing of the one before. */
    private static float[][] again(float[][] piece,int... pausesMs){
        int total=50;for(int p:pausesMs)total+=p/10;
        float[][] out=new float[total][];float[] rest=piece[0];
        for(int i=0;i<total;i++)out[i]=i<50?piece[i].clone():rest.clone(); // later than 0.5 s the recording may hold the next knock
        int at=0;
        for(int p:pausesMs){at+=p/10;for(int i=0;i<50;i++)for(int k=0;k<3;k++)out[at+i][k]+=piece[i][k]-rest[k];}
        return out;
    }
    @Test public void everyKnockCountsOnce() throws IOException {
        for(float[][] tap:recorded("tap"))assertEquals(Arrays.asList(1),series(again(tap)));
        for(float[][] blow:recorded("blow"))assertEquals("a blow rings on, and is still one",Arrays.asList(1),series(again(blow)));
    }
    @Test public void twoAndThreeKnocksAreToldApart() throws IOException {
        for(float[][] tap:recorded("tap"))for(int pause:new int[]{150,200,300,400}){
            assertEquals("pause "+pause,Arrays.asList(2),series(again(tap,pause)));
            assertEquals("pause "+pause,Arrays.asList(3),series(again(tap,pause,pause)));
        }
        assertEquals("too far apart to belong together",Arrays.asList(1,1),series(again(recorded("tap").get(0),700)));
    }
    @Test public void whatHappensOnTheDeskIsNotAKnock() throws IOException {
        for(float[][] piece:recorded("desk"))assertEquals(Collections.emptyList(),series(piece));
    }
    @Test public void turningTheClockIsNotAKnock(){
        float[][] turned=new float[100][]; // from upright to lying on its back in a second
        for(int i=0;i<100;i++)turned[i]=new float[]{0,(float)(9.81*Math.cos(Math.PI/2*i/100)),(float)(9.81*Math.sin(Math.PI/2*i/100))};
        assertEquals(Collections.emptyList(),series(turned));
    }
    @Test public void theFirstReadingAfterAPauseIsOnlyAReading(){
        Knock knock=new Knock();
        knock.felt(0,0,9.81f,0);
        for(int ms=60_000;ms<61_000;ms+=10)assertEquals("the clock was turned while Helios was away",0,knock.felt(ms,9.81f,0,0));
    }
    @Test public void theCallerLearnsWhenTheSeriesBegan() throws IOException {
        Knock knock=new Knock();float[][] pair=again(recorded("tap").get(0),300);long now=1000,first=0;int n=0;
        for(int i=-REST;n==0;i++,now+=10){
            float[] v=pair[Math.max(0,Math.min(pair.length-1,i))];
            if(i==20)first=now;
            n=knock.felt(now,v[0],v[1],v[2]);
        }
        assertEquals(2,n);
        assertEquals(first,now-10-knock.lasted(),20);
    }
}
