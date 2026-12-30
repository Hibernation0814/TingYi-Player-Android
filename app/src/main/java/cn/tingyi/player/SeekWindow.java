package cn.tingyi.player;

/** One main-thread fence per player. A seek command can immediately report the
 * requested position while the decoder is still showing the previous stream.
 * Require clock progression AND newly presented video before accelerating.
 * Keep the selection independent, so a newer speed always wins. */
final class SeekWindow {
    private long target=-1, firstClock=-1, runningSince=-1, firstAt=-1;
    private int baseline=-1;
    private boolean retried;

    void reset(){target=-1;baseline=-1;retried=false;paused();}
    void start(long position,int displayed){reset();target=position;baseline=displayed;}
    boolean active(){return target>=0;}
    void paused(){runningSince=firstClock=firstAt=-1;}
    boolean anchored(long raw){return raw>=target-600&&raw<=target+2800;}
    boolean useTarget(long raw){return active()&&!anchored(raw);}
    float speed(float selected){return active()?Math.min(selected,1f):selected;}

    // Some hardware decoders stop accepting buffers after several flushes.
    // Their clock keeps advancing even though the old image is still on screen.
    // Only act on a previously working counter, and never retry near EOF.
    long stalled(long now,int pictures,long length){
        if(!active()||runningSince<0||now-runningSince<1750||baseline<=0||
                pictures<baseline||pictures>=baseline+2||length<=0||target+1700>=length)return -1;
        return target;
    }

    // VLC can publish the target and then revert to the pre-flush clock.
    // A single retry is allowed only for a large persistent displacement.
    long retry(long now,long raw,int pictures){
        if(!active()||retried||runningSince<0||now-runningSince<1050||
                raw<0||Math.abs(raw-target)<7500)return -1;
        retried=true;paused();baseline=pictures;
        return target;
    }
    boolean poll(long now,long raw,boolean running,boolean output,int pictures){
        if(!active())return false;
        if(!running){paused();return false;}
        if(runningSince<0)runningSince=now;
        long elapsed=now-runningSince;
        if(output&&anchored(raw)){
            if(firstClock<0||raw<firstClock){firstClock=raw;firstAt=now;}
            boolean frames=pictures>0&&(pictures>=baseline+2||pictures<baseline);
            // Some codec modules never expose picture counters. Use a longer
            // preroll there and retain a hard bound for audio-only/stalled input.
            boolean unsupported=baseline<0||pictures<0||(baseline==0&&pictures==0);
            if(raw-firstClock>=125&&now-firstAt>=110&&elapsed>=240&&
                    (frames||(unsupported&&elapsed>=620))){
                reset();return true;
            }
        }else{firstClock=firstAt=-1;}
        if(elapsed>=2100){reset();return true;}
        return false;
    }

    /** Do not mistake an advancing audio clock or repeated presentations of
     * a single frame for real decoder throughput. Use two adjacent windows
     * and reset on every pause, seek, speed change, discontinuity or stall. */
    static final class Pace {
        private long since=-1,position;
        private int decoded,displayed,lost;
        private boolean slow;
        void reset(){since=-1;slow=false;}
        boolean sample(long now,long ms,int done,int shown,int dropped,float fps){
            if(ms<0||done<0||shown<0||dropped<0||fps<16||fps>120){reset();return false;}
            long elapsed=now-since,advanced=ms-position;
            if(since>=0&&(ms<position||done<decoded||shown<displayed||dropped<lost||
                    advanced>elapsed*4+1250||elapsed>4300))reset();
            if(since>=0&&elapsed<1600)return false;
            boolean overloaded=false;
            if(since>=0&&advanced>=2200){
                float expected=advanced*fps/1000f;
                int decodedNow=done-decoded,renderedNow=shown-displayed,loss=dropped-lost;
                // Avoid degrading low-frame-rate material and modules without
                // meaningful counters. Normal 3x playback remains full detail.
                boolean cannotKeepUp=decodedNow>0&&decodedNow<expected*.52f&&
                        renderedNow<expected*.55f&&(loss>0||decodedNow<expected*.38f);
                boolean noProgress=renderedNow<=1&&loss>=8&&decodedNow>12;
                boolean behind=cannotKeepUp||noProgress;
                overloaded=slow&&behind;
                slow=behind;
            }else slow=false;
            since=now;position=ms;decoded=done;displayed=shown;lost=dropped;
            return overloaded;
        }
    }
}
