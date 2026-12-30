package cn.tingyi.player;

import android.content.*;
import android.media.*;
import android.os.*;
import java.io.*;
import java.util.*;
import org.videolan.libvlc.*;
import org.videolan.libvlc.MediaPlayer;
import org.videolan.libvlc.interfaces.IMedia;
import org.videolan.libvlc.interfaces.IVLCVout;
import org.videolan.libvlc.util.VLCVideoLayout;
import static cn.tingyi.player.Library.Movie;

/** One video surface, including while entering or leaving landscape mode. */
final class Transport {
    private final MainActivity a;
    private VLCVideoLayout surface;
    private final LibVLC vlc;
    final MediaPlayer player;
    private ParcelFileDescriptor descriptor;
    private final AudioManager audio;
    private final AudioFocusRequest focus;
    private boolean released,focused,transientPause,ducked;
    final boolean textRenderer;
    private final android.view.View.OnLayoutChangeListener sizeChanges;
    private boolean upcomingText,changingText,pauseIssued,playAfterPause;
    boolean pauseOnStart,keepStart;
    private boolean locatePaused,primeMuted;
    private long pauseDeadline;
    int restoreAudio=-1;
    private int serial;
    private long lastPosition,registered,requestAt=-1;
    private final SeekWindow seekWindow=new SeekWindow();
    private long queuedSeek=-1;
    // Only inherited on a decoder change for the *same seekable document*.
    // VLC reports a zero length until the replacement input is ready.
    private long priorLength,priorTime;
    void keepTimeline(long length,long position){
        priorLength=length;priorTime=position;
    }
    boolean restoring(){
        return !released&&loaded&&!ended&&priorLength>0&&(!started||!player.isSeekable());
    }
    long transferableLength(){
        return !released&&loaded&&!ended&&(restoring()||player.isSeekable())?duration():0;
    }
    private boolean largeVideo;
    final boolean keyFramesOnly;
    private float fps;
    private long nextPaceSample;
    private final SeekWindow.Pace pace=new SeekWindow.Pace();
    boolean repeatJump;
    private final Runnable sendSeek=this::commitSeek;
    private final Runnable pauseTimeout=this::onPauseTimeout;
    private void onPauseTimeout(){
        if(released||!loaded||ended||!pauseIssued)return;
        boolean wake=playAfterPause&&a.visible;
        pauseIssued=playAfterPause=false;
        commitSeek(wake);
        if(wake&&!released)resume();
    }
    long startAt;
    boolean loaded,started,ended,paused,playing,holdRate,portrait;
    int embedded=-1;
    float rate=1f;
    // Snapshot on press. Neither the persisted rate nor future clips inherit it.
    private float temporaryRate=2f;
    private Movie movie;
    Transport(MainActivity activity,VLCVideoLayout video){
        this(activity,video,false);
    }
    Transport(MainActivity activity,VLCVideoLayout video,boolean renderText){
        this(activity,video,renderText,false);
    }
    Transport(MainActivity activity,VLCVideoLayout video,boolean renderText,boolean keys){
        a=activity;surface=video;textRenderer=renderText;keyFramesOnly=keys;
        audio=a.getSystemService(AudioManager.class);
        focus=new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build())
            .setOnAudioFocusChangeListener(this::onFocus).build();
        ArrayList<String> options=new ArrayList<>(Arrays.asList(
            "--no-video-title-show","--no-sub-autodetect-file","--no-osd","--no-metadata-network-access",
            "--audio-time-stretch",keys?"--file-caching=1450":"--file-caching=650",
            "--no-avcodec-corrupted","--avcodec-threads="+Math.max(1,Math.min(4,Runtime.getRuntime().availableProcessors())),
            // Keep reference pictures intact even if a display frame is late at 3x.
            "--no-skip-frames","--no-avcodec-hurry-up","--no-avcodec-fast",
            keys?"--avcodec-skip-frame=3":"--avcodec-skip-frame=0","--avcodec-skip-idct=0","--avcodec-skiploopfilter=0",
            "--stats","--quiet"));
        // For severely overloaded 2x/3x playback only. Rebuild the whole
        // output, since the renderer can otherwise retain its drop policy.
        if(keys)Collections.addAll(options,"--no-drop-late-frames","--clock-jitter=0","--clock-synchro=0");
        // The default libVLC text module indexes every installed system font on first use.
        // Local, generated and imported subtitles are drawn by an Android view, independently.
        if(!renderText)options.add("--text-renderer=none");
        vlc=new LibVLC(a.getApplicationContext(),options);
        player=new MediaPlayer(vlc);
        player.setUseOrientationFromBounds(true);
        sizeChanges=(v,l,t,r,b,ol,ot,or,ob)->{
            if(!released&&loaded&&(or-ol!=r-l||ob-ot!=b-t))v.post(this::resize);
        };
        player.getVLCVout().addCallback(displayCallbacks);
        bind(false);
    }
    private boolean redrawOnReady;
    private long rebindAt,recheckAt;
    private int vout;
    private final IVLCVout.Callback displayCallbacks=new IVLCVout.Callback(){
        @Override public void onSurfacesDestroyed(IVLCVout out){
            // AWindow drops both views and disables the video track when Android
            // destroys either surface. Never attach from inside the detach callback.
            vout=0;
        }
        @Override public void onSurfacesCreated(IVLCVout out){
            if(!redrawOnReady)return;
            redrawOnReady=false;
            final int token=serial;
            final VLCVideoLayout target=surface;
            a.main.post(()->{
                if(!loaded||released||ended||token!=serial||target!=surface||
                        a.t!=Transport.this||!a.visible||!out.areViewsAttached())return;
                player.setVideoTrackEnabled(true);
                resize();
                // A paused decoder otherwise has no reason to redraw its current
                // frame. Read the live position here so a newer seek wins.
                if(started&&player.isSeekable()&&startAt==0)seek(time());
                a.syncCC();
            });
        }
    };
    private void bind(boolean replace){
        if(replace){
            surface.removeOnLayoutChangeListener(sizeChanges);
            player.detachViews();
            surface=a.v.freshVideo();
        }
        redrawOnReady=loaded&&started&&!ended;
        surface.addOnLayoutChangeListener(sizeChanges);
        player.attachViews(surface,null,true,false);
        player.setVideoScale(MediaPlayer.ScaleType.SURFACE_BEST_FIT);
    }
    boolean attached(){return !released&&player.getVLCVout().areViewsAttached();}
    // Called on the UI thread. On resume the activity may be visible before its
    // window is ready. Retry on the existing UI tick instead of creating timers.
    void checkDisplay(long now){
        if(released||!loaded||ended||a.t!=this||!a.visible||!a.inPlayer||
                a.reading||a.waiting||!surface.isAttachedToWindow()||!surface.isShown()||
                surface.getWindowVisibility()!=android.view.View.VISIBLE||surface.getWidth()==0)return;
        if(!keyFramesOnly&&largeVideo&&started&&playing&&!paused&&!pauseIssued&&
                !holdRate&&rate>=2f&&queuedSeek<0&&startAt==0&&!seekWindow.active()&&
                a.software()&&!a.preferHardware&&!a.dragging&&vout>0){
            if(now>=nextPaceSample){
                nextPaceSample=now+360;
                long raw=player.getTime();
                if(duration()>raw+7000&&behind(now,raw)&&a.useKeyFrames(this,raw))return;
            }
        }else pace.reset();
        if(seekWindow.active()&&queuedSeek<0&&playing&&!paused&&!pauseIssued){
            long raw=player.getTime();int frames=displayedFrames();
            if(!a.software()&&!a.preferHardware&&started&&!a.dragging){
                long frozen=seekWindow.stalled(now,frames,duration());
                if(frozen>=0&&player.getVideoTracksCount()>0&&a.switchSeekDecoder(this,frozen,true))return;
            }
            long retry=seekWindow.retry(now,raw,frames);
            if(retry>=0){
                requestAt=registered=now;lastPosition=retry;
                player.setTime(retry,false);
            }else if(seekWindow.poll(now,raw,true,vout>0,frames)){
                // Startup and rendering the seek preview can briefly starve the
                // decoder. Do not count preroll as sustained playback pressure.
                nextPaceSample=now+1800;
                applyRate();
            }
        }
        // With a new software decoder an immediate Pause can precede the
        // first surface and leave VLC waiting forever for a paused output.
        // Prime silently until the first display, then pause and seek exactly.
        if(pauseOnStart&&started&&!paused&&!pauseIssued&&
                ((vout>0&&displayedFrames()>0)||now>=pauseDeadline)){
            pauseOnStart=false;pause(true);
        }
        if(locatePaused&&paused&&!pauseIssued&&(vout>0||now>=pauseDeadline+800)&&player.isSeekable()){
            locatePaused=false;
            if(startAt>0)moveStart();
        }
        if(!attached()){
            if(now<rebindAt)return;
            rebindAt=now+700;
            recheckAt=now+5000;
            try{bind(true);}catch(IllegalStateException|IllegalArgumentException ex){
                recheckAt=0;rebindAt=now+5000;
                a.v.hint("画面连接中断，请点设置里的「恢复画面」",4000);
            }
        }else if(recheckAt>0&&started&&playing&&now>=recheckAt){
            recheckAt=0;
            // A single fallback for a device that reports valid surfaces but
            // still has no video output following the rebind. Ignore audio-only media.
            if(vout==0&&player.getVideoTracksCount()>0)a.recoverPicture(false);
        }
    }
    void resize(){if(!released&&loaded)player.updateVideoSurfaces();}
    private boolean takeFocus(){
        if(focused||audio==null)return true;
        try{focused=audio.requestAudioFocus(focus)==AudioManager.AUDIOFOCUS_REQUEST_GRANTED;}
        catch(RuntimeException ignored){return true;}
        return focused;
    }
    private void releaseFocus(){
        if(ducked&&!released){ducked=false;applyVolume();}
        if(focused&&audio!=null)try{audio.abandonAudioFocusRequest(focus);}catch(Exception ignored){}
        focused=false;transientPause=false;
    }
    private void onFocus(int kind){
        if(released||!loaded)return;
        if(kind==AudioManager.AUDIOFOCUS_GAIN){
            focused=true;
            if(ducked){ducked=false;applyVolume();}
            if(transientPause&&a.visible&&paused)resume();
            transientPause=false;
        }else if(kind==AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK){
            if(!ducked){ducked=true;applyVolume();}
        }else if(kind==AudioManager.AUDIOFOCUS_LOSS_TRANSIENT){
            if(playing){
                // A paused frame being previewed must not start playing on focus gain.
                transientPause=!(holdRate&&a.v.holdFromPause);
                pause(false);
            }
        }else if(kind==AudioManager.AUDIOFOCUS_LOSS){
            pause(true);releaseFocus();
        }
    }
    private void applyVolume(){player.setVolume(primeMuted?0:ducked?24:100);}
    void open(Movie m,long pos)throws IOException{open(m,pos,false);}
    void open(Movie m,long pos,boolean pauseAtTarget)throws IOException{
        stop();int token=++serial;movie=m;portrait=false;embedded=-1;
        largeVideo=repeatJump=false;fps=0;nextPaceSample=0;pace.reset();
        boolean highRate=a.software()&&rate>=2f;
        boolean warm=!pauseAtTarget&&highRate;
        if(!attached())bind(true);
        Media media;
        if(m.demo)media=new Media(vlc,m.uri.getPath());
        else{
            descriptor=TsRemux.duplicate(a.tsFd);
            if(descriptor==null)descriptor=a.getContentResolver().openFileDescriptor(m.uri,"r");
            if(descriptor==null)throw new IOException("文件无法打开");
            media=new Media(vlc,descriptor.getFileDescriptor());
        }
        try{
            media.addOption(":no-sub-autodetect-file");
            if(highRate){
                // Scope these options to this input. A following video should
                // not inherit buffering from a demanding, high-rate seek.
                media.addOption(":file-caching=1450");
                media.addOption(":no-drop-late-frames");
                media.addOption(":clock-jitter=0");
                media.addOption(":clock-synchro=0");
            }
            if((pauseAtTarget||warm)&&pos>0)media.addOption(":start-time="+Double.toString(pos/1000.0));
            if(a.software())media.addOption(":codec=avcodec,all");
            else media.setHWDecoderEnabled(true,false);
            player.setEventListener(event->{
                if(!released&&token==serial&&loaded)event(event);
            });
            player.setMedia(media);
        }finally{media.release();}
        startAt=Math.max(0,pos);lastPosition=0;registered=SystemClock.elapsedRealtime();requestAt=-1;
        if(warm){
            // The demuxer is already opening at the requested time. Submitting
            // another flush here can delay the first clean frame by a whole GOP.
            startAt=0;requestAt=registered;lastPosition=pos;
            seekWindow.start(pos,0);
        }
        loaded=true;ended=false;started=false;paused=false;playing=false;
        pauseOnStart=primeMuted=pauseAtTarget;
        if(primeMuted)applyVolume();
        if(takeFocus()){player.play();applyRate();}
        else{paused=true;a.toast("暂时无法占用音频，请点播放重试");}
        a.updatePlay();
    }
    private void event(MediaPlayer.Event e){
        switch(e.type){
            case MediaPlayer.Event.Playing:
                if(!a.visible){pause(true);return;}
                playing=true;paused=false;ended=false;registered=SystemClock.elapsedRealtime();
                applyRate();
                if(!started){
                    started=true;updateDimensions();
                    if(restoreAudio>=0){
                        if(player.getAudioTrack()!=restoreAudio)player.setAudioTrack(restoreAudio);
                        restoreAudio=-1;
                    }
                    a.syncCC();
                    // When reopening a paused video, VLC's first Pause can reset
                    // the clock to zero. Wait for both Pause and a live output.
                    locatePaused=pauseOnStart&&startAt>0;
                    if(!locatePaused&&startAt>0&&player.isSeekable())moveStart();
                    a.onPlaying();
                    if(pauseOnStart){
                        primeMuted=true;applyVolume();
                        pauseDeadline=SystemClock.elapsedRealtime()+1900;
                        if(a.dragging){pauseOnStart=false;pause(false);}
                    }
                }
                a.updatePlay();break;
            case MediaPlayer.Event.TimeChanged:
                if(!locatePaused&&startAt>0&&started&&player.isSeekable())moveStart();
                break;
            case MediaPlayer.Event.Vout:
                vout=e.getVoutCount();
                if(vout>0)recheckAt=0;
                updateDimensions();a.syncCC();break;
            case MediaPlayer.Event.ESAdded:
                updateDimensions();a.syncCC();break;
            case MediaPlayer.Event.Paused:
                // A resume/line jump can arrive before the asynchronous Pause event.
                // Honour that newer action, never a stale one after leaving the player.
                boolean again=playAfterPause&&a.visible&&!ended;
                a.main.removeCallbacks(pauseTimeout);
                pauseIssued=playAfterPause=false;
                playing=false;paused=true;boost(false);seekWindow.paused();commitSeek(again);a.updatePlay();
                if(again&&!released)resume();
                break;
            case MediaPlayer.Event.EndReached:
                if(ended)return;
                playing=false;ended=true;paused=true;boost(false);releaseFocus();
                final int own=serial;a.root.post(()->{if(!released&&own==serial&&ended)a.onEnded();});break;
            case MediaPlayer.Event.EncounteredError:
                playing=false;paused=true;ended=true;boost(false);releaseFocus();a.onPlayerError();break;
        }
    }
    private void moveStart(){long p=startAt;startAt=0;if(keepStart||duration()<=0||p<duration()-1200)seek(p);keepStart=false;}
    private void updateDimensions(){
        IMedia.VideoTrack t=player.getCurrentVideoTrack();
        if(t!=null&&t.width>0&&t.height>0){
            largeVideo=(long)t.width*t.height>=1280*720;
            fps=t.frameRateDen>0?(float)t.frameRateNum/t.frameRateDen:0;
            portrait=t.orientation>=4?t.width>t.height:t.height>t.width;
            if(a.full&&!a.userRotated&&a.portraitFull!=portrait){
                a.portraitFull=portrait;
                a.rotate(false);
            }
        }
    }
    private boolean behind(long now,long raw){
        IMedia media=player.getMedia();
        if(media==null)return false;
        try{
            IMedia.Stats s=media.getStats();
            return s!=null&&pace.sample(now,raw,s.decodedVideo,s.displayedPictures,s.lostPictures,fps);
        }catch(IllegalStateException e){pace.reset();return false;}
        finally{media.release();}
    }
    private int displayedFrames(){
        IMedia media=player.getMedia();
        if(media==null)return -1;
        try{IMedia.Stats stats=media.getStats();return stats==null?-1:stats.displayedPictures;}
        catch(IllegalStateException ex){return -1;}
        finally{media.release();}
    }
    private float actualRate(){
        float requested=holdRate?temporaryRate:rate;
        if(startAt>0||queuedSeek>=0)return Math.min(1f,requested);
        return seekWindow.speed(requested);
    }
    void applyRate(){
        if(!released&&loaded&&Math.abs(player.getRate()-actualRate())>.001f)player.setRate(actualRate());
    }
    void boost(boolean yes){
        if(holdRate==yes)return;
        if(yes)temporaryRate=a.holdSpeed();
        holdRate=yes;pace.reset();applyRate();
    }
    boolean readyToHold(){
        return !released&&loaded&&started&&!ended&&!pauseOnStart&&!pauseIssued&&
                (playing||paused)&&!transientPause;
    }
    void speed(float value){pace.reset();rate=value;applyRate();}
    void toggle(){if(loaded&&!ended&&!paused)pause(true);else resume();}
    void pause(boolean abandon){
        if(!released&&loaded&&!ended){
            pace.reset();boost(false);playAfterPause=false;
            seekWindow.paused();
            if(!started&&restoring()){
                // Pause before the new surface exists can stall a native input.
                pauseOnStart=primeMuted=true;applyVolume();
            }else if(!pauseIssued&&(!paused||player.isPlaying())){
                pauseIssued=true;player.pause();
                a.main.removeCallbacks(pauseTimeout);a.main.postDelayed(pauseTimeout,450);
            }
            paused=true;playing=false;if(abandon)releaseFocus();a.updatePlay();
        }
    }
    void resume(){
        if(!loaded||released||!a.visible)return;
        if(ended){a.playNow(0);return;}
        if(!takeFocus()){a.toast("请先结束其他应用的语音通话或播放");return;}
        checkDisplay(SystemClock.elapsedRealtime());
        if(released)return;
        playAfterPause=pauseIssued;pauseOnStart=false;
        if(primeMuted){primeMuted=false;applyVolume();}
        if(locatePaused){
            locatePaused=false;
            if(!pauseIssued&&startAt>0&&player.isSeekable())moveStart();
        }
        // A drag may end before libVLC has acknowledged its pause. Never ask
        // the codec to flush, pause and play at the same time. Paused or the
        // bounded timeout will commit the latest target, then resume once.
        if(pauseIssued&&queuedSeek>=0){paused=false;a.updatePlay();return;}
        if(queuedSeek>=0)commitSeek(true);
        if(released)return;
        applyRate();player.play();paused=false;applyRate();a.updatePlay();
    }
    long duration(){
        if(released||!loaded)return 0;
        long length=player.getLength();
        return length>0?length:priorLength;
    }
    long time(){
        if(!loaded||released)return 0;
        if(ended)return duration();
        long raw=Math.max(0,player.getTime()),now=SystemClock.elapsedRealtime();
        if(startAt>0)return startAt;
        if(queuedSeek>=0)return queuedSeek;
        if(restoring()&&raw<=0)return priorTime;
        if(requestAt>=0&&now-requestAt<2000&&seekWindow.useTarget(raw))return lastPosition;
        if(requestAt>=0&&now-requestAt<420&&Math.abs(raw-lastPosition)>1300)return lastPosition;
        if(raw!=lastPosition){lastPosition=raw;registered=now;}
        long p=raw+(playing?Math.min(400,Math.round((now-registered)*actualRate())):0);
        long length=duration();
        return length>0?Math.min(p,length):p;
    }
    void seek(long target){
        if(!loaded||released)return;
        if(restoring()){
            // A second gesture or ±10 s command may arrive while VLC is still
            // opening. Keep its target even if seekability has not arrived yet.
            startAt=0;
            queuedSeek=Captions.seek(target,0,priorLength);
            a.main.removeCallbacks(sendSeek);
            if(!pauseIssued)a.main.postDelayed(sendSeek,55);
            return;
        }
        if(!started){startAt=target;return;}
        if(ended){a.playNow(target);return;}
        if(!player.isSeekable()){a.toast("此视频暂时无法定位");return;}
        pace.reset();startAt=0;locatePaused=false;
        long p=Captions.seek(target,0,duration());
        lastPosition=queuedSeek=p;requestAt=registered=SystemClock.elapsedRealtime();
        a.main.removeCallbacks(sendSeek);
        if(pauseIssued)return;
        // Collapse even the first command in a rapid sequence. The slider
        // and clock show the new target immediately, never intermediate frames.
        a.main.postDelayed(sendSeek,55);
    }
    private void commitSeek(){commitSeek(false);}
    private void commitSeek(boolean resumeAfter){
        if(queuedSeek<0||released||!loaded||ended||pauseIssued)return;
        long p=queuedSeek;queuedSeek=-1;
        a.main.removeCallbacks(sendSeek);
        // Fast hardware flushes may produce fresh timestamps and frames whose
        // reference pictures are missing. Waiting for counters cannot detect
        // that corruption. Switch once per title on a high-speed seek, before
        // exposing those frames. A brief hold-to-boost never changes the mode.
        if(rate>=2f&&!a.software()&&!a.preferHardware&&player.getVideoTracksCount()>0&&
                a.switchSeekDecoder(this,p,resumeAfter))return;
        if(restoring()&&a.retargetInput(this,p,resumeAfter))return;
        if(a.software()&&(keyFramesOnly||rate>=2f&&largeVideo&&(resumeAfter||!paused))&&
                a.restartHighRate(this,p,resumeAfter))return;
        requestAt=registered=SystemClock.elapsedRealtime();
        seekWindow.start(p,displayedFrames());
        applyRate();
        // Precise seeking decodes from the preceding sync sample to the target.
        player.setTime(p,false);
    }
    void subtitles(boolean on,boolean useLocal,int internal,long delay){
        if(!loaded||released)return;
        int choice=on&&!useLocal?internal:-1;
        if(choice==-2){
            MediaPlayer.TrackDescription[] tracks=player.getSpuTracks();choice=-1;
            if(tracks!=null)for(MediaPlayer.TrackDescription t:tracks)if(t.id>=0){choice=t.id;break;}
        }
        upcomingText=!textRenderer&&choice>=0;
        if(upcomingText){
            // Never dispose of libVLC from within its own event callback. Also coalesce
            // ESAdded, Vout and Playing and ignore events for a previous playlist item.
            if(started&&a.visible&&!ended&&!changingText){
                changingText=true;int token=serial;
                a.root.post(()->{
                    if(released||token!=serial)return;
                    changingText=false;
                    if(upcomingText&&loaded&&started&&!ended&&a.t==this)a.enableEmbeddedText(this);
                });
            }
            choice=-1;
        }
        if(player.getSpuTrack()!=choice)player.setSpuTrack(choice);
        embedded=choice;
        if(choice>=0)player.setSpuDelay(delay*1000);
    }
    void stop(){
        ++serial;
        if(released)return;
        a.main.removeCallbacks(sendSeek);a.main.removeCallbacks(pauseTimeout);
        seekWindow.reset();queuedSeek=-1;priorLength=priorTime=0;
        upcomingText=changingText=pauseOnStart=pauseIssued=playAfterPause=false;restoreAudio=-1;
        redrawOnReady=keepStart=locatePaused=false;rebindAt=recheckAt=0;vout=0;
        boost(false);loaded=false;playing=false;paused=false;started=false;ended=false;
        player.setEventListener(null);player.stop();releaseFocus();
        if(primeMuted){primeMuted=false;applyVolume();}
        pauseDeadline=0;
        if(descriptor!=null){try{descriptor.close();}catch(IOException ignored){}descriptor=null;}
        movie=null;
    }
    void release(){
        if(released)return;stop();released=true;surface.removeOnLayoutChangeListener(sizeChanges);
        player.getVLCVout().removeCallback(displayCallbacks);
        player.detachViews();player.release();vlc.release();
    }
}
