package cn.tingyi.player;

import android.annotation.SuppressLint;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.util.LruCache;
import android.util.TypedValue;
import android.view.MotionEvent;
import android.view.View;
import android.widget.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import static android.view.Gravity.*;
import static android.view.View.*;
import static cn.tingyi.player.Captions.*;
import static cn.tingyi.player.Library.Movie;
import static cn.tingyi.player.Ui.*;

/** One interaction for timeline drags and horizontal swipes. Only release seeks the main player. */
final class ScrubPreview {
    private final MainActivity a;
    private final PlayerViews v;
    private final Ui u;
    final LinearLayout card;
    final ImageView image;
    final TextView time,delta;
    private final FrameLayout window;
    private final TextView note;
    private final int[] pos=new int[2],base=new int[2];
    private final ExecutorService decoder=Executors.newSingleThreadExecutor(r->new Thread(r,"TingYi-Preview"));
    private final LruCache<Long,Bitmap> cache=new LruCache<Long,Bitmap>(4*1024*1024){
        @Override protected int sizeOf(Long key,Bitmap b){return b.getAllocationByteCount();}
    };
    private VideoFrames frames;
    private Transport owner;
    private Movie movie;
    private boolean swipe,wasPlaying,pausedHere,blocked,reading,closed;
    private long start,length,wanted=-1;
    long target,displayed=-1;
    private int width,height;
    private final Runnable retire=this::forget;
    private final Runnable decodeLatest=this::request;
    private final Runnable reposition=this::place;
    private final Runnable freeze=this::pauseIfNeeded;

    ScrubPreview(PlayerViews v){
        this.v=v;a=v.a;u=v.u;
        card=u.layer(v.screen,u.pad(u.col(),3,3,3,1),WRAP,WRAP,TOP|LEFT);
        card.setBackground(u.stroke(0xff111b29,11,0xc171e6c1));card.setElevation(u.dp(7));
        card.setVisibility(GONE);card.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        window=u.add(card,new FrameLayout(a),MATCH,88);
        window.setBackground(u.round(0xff070d16,8));window.setClipToOutline(true);
        image=u.layer(window,new ImageView(a),MATCH,MATCH,CENTER);
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        note=u.layer(window,u.center("正在预览…",12,Appearance.DARK.secondary,false),MATCH,MATCH,CENTER);
        LinearLayout row=u.add(card,u.pad(u.row(),4,0,4,0),MATCH,26);
        time=u.add(row,u.center("",13,Color.WHITE,true),0,MATCH,1);
        delta=u.add(row,u.center("",12,Appearance.DARK.accent,true),0,MATCH,1);
        for(TextView field:new TextView[]{time,delta})
            field.setAutoSizeTextTypeUniformWithConfiguration(9,field==time?13:12,1,TypedValue.COMPLEX_UNIT_SP);
        v.caption.addOnLayoutChangeListener((view,l,t,r,b,ol,ot,or,ob)->{if(a.dragging)place();});
        listen();
    }
    @SuppressLint("ClickableViewAccessibility")
    private void listen(){
        // SeekBar also calls onStopTrackingTouch on CANCEL. Aborted gestures must not commit.
        v.bar.setContentDescription("拖动进度条预览画面，松手跳转");
        v.bar.setOnTouchListener((view,e)->{
            int action=e.getActionMasked();
            if(action==MotionEvent.ACTION_DOWN)blocked=a.dragging;
            if(action==MotionEvent.ACTION_CANCEL||action==MotionEvent.ACTION_POINTER_DOWN){
                blocked=true;
                if(a.dragging&&!swipe)finish(false,true);
            }
            return false;
        });
        v.bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onStartTrackingTouch(SeekBar bar){
                if(!blocked&&!begin(false))blocked=true;
            }
            public void onProgressChanged(SeekBar bar,int value,boolean user){
                if(!user||blocked)return;
                if(a.dragging){
                    if(!swipe)move(value*length/bar.getMax());
                }else if(a.t!=null&&a.t.loaded){
                    // Keyboard and accessibility actions do not start a touch gesture.
                    long at=value*a.t.duration()/bar.getMax();
                    a.t.seek(at);v.set(v.elapsed,clock(at));v.drawCC(at,false);
                }
            }
            public void onStopTrackingTouch(SeekBar bar){
                if(a.dragging&&!swipe){
                    if(!blocked)move(bar.getProgress()*length/bar.getMax());
                    finish(!blocked,true);
                }
                blocked=false;
            }
        });
    }
    boolean swiping(){return a.dragging&&swipe;}
    boolean begin(boolean onScreen){
        if(closed||a.dragging||!a.visible||!a.inPlayer||a.waiting||a.reading||
                a.t==null||!a.t.loaded||a.movie()==null)return false;
        boolean replacing=a.t.restoring();
        if(!a.t.started&&!replacing)return false;
        long duration=a.t.duration();
        if(duration<=0||(!replacing&&!a.t.ended&&!a.t.player.isSeekable())){
            v.hint("此视频暂时无法定位",1400);return false;
        }
        owner=a.t;movie=a.movie();length=duration;start=Math.min(length,owner.time());
        wasPlaying=!owner.paused&&!owner.ended&&!owner.pauseOnStart;pausedHere=false;swipe=onScreen;
        a.dragging=true;
        a.main.removeCallbacks(retire);
        if(frames!=null&&(frames.movie!=movie||frames.source!=a.tsFd))forget();
        if(frames==null)frames=new VideoFrames(a,movie);
        v.controls(true);v.resetTip();
        int room=v.stage.getHeight()-u.dp(a.full?170:14);
        width=Math.max(u.dp(82),Math.min(v.stage.getWidth()-u.dp(12),u.dp(owner.portrait?132:a.full?184:154)));
        int frameH=owner.portrait?u.dp(a.full?174:135):(width-u.dp(6))*9/16;
        height=Math.min(frameH+u.dp(30),Math.max(u.dp(66),room));
        window.getLayoutParams().height=height-u.dp(30);
        v.layout(card,width,height,TOP|LEFT,0,0,0,0);
        card.setVisibility(VISIBLE);image.setImageDrawable(null);displayed=-1;wanted=-1;
        v.set(note,"正在预览…");note.setVisibility(VISIBLE);
        // A quick tap on the bar should be an ordinary seek with no pause/resume pair.
        if(wasPlaying)a.main.postDelayed(freeze,80);
        if(!onScreen)move(v.bar.getProgress()*length/v.bar.getMax());
        card.post(reposition);
        return true;
    }
    private boolean current(){
        return a.dragging&&owner!=null&&owner==a.t&&owner.loaded&&movie==a.movie()&&a.inPlayer;
    }
    private void pauseIfNeeded(){
        if(current()&&wasPlaying&&!owner.paused&&!owner.ended){
            pausedHere=true;owner.pause(false);
        }
    }
    void slide(float dx){
        if(!swiping())return;
        long span=Math.min(length,120000L);
        move(seek(start,Math.round((double)dx*span/Math.max(1,v.touch.getWidth())),length));
    }
    private void move(long at){
        if(!current())return;
        target=Math.max(0,Math.min(length,at));
        if(swipe)v.bar.setProgress((int)(v.bar.getMax()*target/length));
        String stamp=clock(target);
        v.set(v.elapsed,stamp);v.set(time,stamp);
        long diff=target-start;
        v.set(delta,(diff<0?"−":"+")+clock(Math.abs(diff)));
        place();
        // At most one outstanding frame. Intermediate touch positions never queue up.
        long key=Math.min(Math.max(0,length-1),((target+50)/100)*100);
        if(key==wanted)return;
        wanted=key;
        Bitmap cached=cache.get(key);
        if(cached!=null){display(key,cached);return;}
        if(displayed<0||Math.abs(displayed-key)>5000){
            v.set(note,"正在预览…");v.show(note,true);image.setImageDrawable(null);displayed=-1;
        }
        // Coalesce the old thumb position and the first movement in one UI frame.
        if(!reading){a.main.removeCallbacks(decodeLatest);a.main.post(decodeLatest);}
    }
    private void place(){
        if(!current())return;
        v.screen.getLocationInWindow(base);
        v.bar.getLocationInWindow(pos);
        int x=pos[0]-base[0]+v.bar.getPaddingLeft()+(int)Math.round((double)target/length*
                (v.bar.getWidth()-v.bar.getPaddingLeft()-v.bar.getPaddingRight()));
        int y=pos[1]-base[1]-u.dp(6)-height;
        int left=v.stage.getLeft(),top=v.stage.getTop()+(a.full?v.header.getHeight():0);
        int right=v.stage.getRight(),bottom=v.stage.getBottom();
        if(swipe){
            x=(left+right)/2;
            y=top+Math.max(u.dp(5),(y-top)/3);
        }
        boolean overlaps=false;
        if(v.caption.getVisibility()==VISIBLE&&v.caption.getHeight()>0){
            int above=v.stage.getTop()+v.caption.getTop()-height-u.dp(5);
            if(above>=top+u.dp(3))y=Math.min(y,above);
            else overlaps=y>above;
        }
        v.alpha(v.caption,overlaps?0f:1f);
        card.setTranslationX(Math.max(left+u.dp(5),Math.min(x-width/2,right-width-u.dp(5))));
        card.setTranslationY(Math.max(top+u.dp(3),Math.min(y,bottom-height-u.dp(3))));
    }
    private void request(){
        if(reading||wanted<0||!current()||frames==null)return;
        final long key=wanted;
        final VideoFrames source=frames;
        reading=true;
        decoder.execute(()->{
            Bitmap result=source.cancelled?null:source.frame(key);
            a.main.post(()->{
                if(closed||source!=frames)return;
                reading=false;
                if(result!=null)cache.put(key,result);
                if(!current()||wanted<0)return;
                if(wanted==key){
                    if(result!=null)display(key,result);
                    else{
                        displayed=-1;image.setImageDrawable(null);
                        v.set(note,"此处仅显示时间");v.show(note,true);
                    }
                }else if(displayed!=wanted){
                    if(result!=null&&Math.abs(wanted-key)<=2200)display(key,result);
                    request();
                }
            });
        });
    }
    private void display(long key,Bitmap frame){
        displayed=key;image.setImageBitmap(frame);v.show(note,false);
    }
    void finish(boolean commit,boolean restore){
        if(!a.dragging)return;
        boolean same=current();
        Transport player=owner;
        boolean resume=same&&restore&&wasPlaying&&pausedHere&&a.visible&&!player.ended;
        a.dragging=false;swipe=false;owner=null;movie=null;wanted=displayed=-1;
        a.main.removeCallbacks(decodeLatest);a.main.removeCallbacks(freeze);card.removeCallbacks(reposition);
        v.alpha(v.caption,1f);
        card.setVisibility(GONE);image.setImageDrawable(null);
        a.main.removeCallbacks(retire);// The preview owns a second decoder. Let the main decoder reclaim
        // it quickly during high-speed playback instead of holding it for 9s.
        a.main.postDelayed(retire,player!=null&&player.rate>1f?650:3500);
        if(!same)return;
        long at=commit?target:player.time();
        if(commit)player.seek(at);
        if(resume&&a.t==player&&player.loaded)player.resume();
        v.progress(at,length);v.drawCC(at,false);v.hideLater();
    }
    void interrupt(){
        if(a.dragging){
            if(!swipe)blocked=true;
            finish(false,false);
        }
    }
    void forget(){
        a.main.removeCallbacks(retire);cache.evictAll();reading=false;
        VideoFrames old=frames;frames=null;
        if(old!=null){old.cancelled=true;decoder.execute(old::close);}
    }
    void close(){
        closed=true;interrupt();forget();decoder.shutdown();
    }
}
