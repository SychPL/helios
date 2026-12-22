package pl.mateusz.helios;

/**
 * Knocks on the casing, felt in the clock's raw accelerometer and counted (SPEC 0.24). The factory has a tap of its own, but it takes a
 * blow of 2.3 g, which a finger does not give and which shakes the dock off its contacts, and it cannot tell two knocks from one.
 * The numbers come from a recording made on a real clock (knocks.txt in the tests), at the 100 Hz an app gets, in every phase of the
 * sampling: a knock goes from calm to 0.6 g within one reading and is calm again in a tenth of a second. A mug put down beside the clock
 * or a knock on the desk stays under 0.3 g, and a phone put on the dock mostly starts too gently. A finger on the screen can look just
 * like a knock, so the caller rules touches out by the touch itself. ponytail: constants for every clock, a setting when one needs its own.
 */
final class Knock {
    static final float HARD=.6f*9.81f,CALM=.2f*9.81f;
    /** The next knock of a series comes within this time; a series is known to be over only then. */
    static final long SERIES_MS=500;
    private static final long CALM_MS=25,RISE_MS=15,APART_MS=120;
    private float x,y,z; // gravity, as last known
    private long at=-1,loudAt,roseAt,knockAt,firstAt,lasted;private int count;
    /** One reading in m/s2, in time order. The number of knocks when a series has just ended, otherwise 0. */
    int felt(long now,float ax,float ay,float az){
        if(at<0||now-at>500){x=ax;y=ay;z=az;at=loudAt=roseAt=knockAt=now;count=0;return 0;} // the first one, or after a pause: this is where down is
        float k=Math.min(1f,(now-at)/200f),dx=ax-x,dy=ay-y,dz=az-z,shake=(float)Math.sqrt(dx*dx+dy*dy+dz*dz);
        x+=k*dx;y+=k*dy;z+=k*dz;at=now;
        if(shake>=CALM){
            if(now-loudAt>=CALM_MS)roseAt=now;
            if(shake>=HARD&&now-roseAt<=RISE_MS&&now-knockAt>=APART_MS){knockAt=now;if(count++==0)firstAt=now;}
            loudAt=now;
        }
        if(count==0||now-knockAt<SERIES_MS)return 0;
        int knocks=count;count=0;lasted=now-firstAt;return knocks;
    }
    /** How long ago the series just returned began. */
    long lasted(){return lasted;}
}
