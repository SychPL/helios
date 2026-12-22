package pl.mateusz.helios;

/**
 * Timing of the slideshow behind the night clock in a lit room (SPEC 0.14), one step per tick. Pure: no Views, no network. At most
 * two pictures exist, the one on screen and the one after it; without a new one the last one expires into black, never an error.
 */
final class PhotoShow<P> {
    enum Step {WAIT,FETCH,SHOW,CLEAR}
    static final long RETRY_MS=30_000,NO_ALBUM_MS=600_000;
    private P current,next;private String lastId,nextId;
    private long shownAt,retryAt;private boolean fetching,failed;private int request;

    /** allowed = the night clock is up, the room is lit and HA has the slideshow on. */
    Step tick(long now,boolean allowed,long eachMs){
        if(!allowed){
            if(fetching){fetching=false;request++;} // its answer belongs to nobody now
            next=null;nextId=null;retryAt=0;failed=false;
            if(current==null)return Step.WAIT;
            current=null;return Step.CLEAR;
        }
        boolean due=current==null||now-shownAt>=eachMs;
        if(due&&next!=null){current=next;lastId=nextId;next=null;nextId=null;shownAt=now;return Step.SHOW;}
        if(due&&current!=null&&failed&&!fetching){current=null;return Step.CLEAR;}
        if(next==null&&!fetching&&now>=retryAt){fetching=true;request++;return Step.FETCH;}
        return Step.WAIT;
    }
    void arrived(P photo,String id,long now){fetching=false;failed=false;next=photo;nextId=id;}
    void failed(long now,long retryMs){fetching=false;failed=true;retryAt=now+retryMs;}
    P current(){return current;}
    /** The last photo shown, kept across nights so the album goes on instead of starting over. */
    String lastId(){return lastId;}
    /** The number of the request in flight; an answer to an older one is dropped. */
    int request(){return request;}
    boolean mine(int asked){return fetching&&asked==request;}
}
