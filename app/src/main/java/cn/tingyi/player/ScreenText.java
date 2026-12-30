package cn.tingyi.player;
import android.graphics.*;
import cn.tingyi.player.Library.Movie;
import android.content.*;
import android.media.MediaMetadataRetriever;
import android.os.Build;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import static cn.tingyi.player.Captions.*;
import static cn.tingyi.player.Library.*;

final class ScreenText {
    private static final int STEP=350;
    private static final class Group {
        long a,last;int count;LineReader.Guess best;
        Group(long ms,LineReader.Guess guess){a=last=ms;count=1;best=guess;}
        void also(long time,LineReader.Guess other){
            last=time;count++;
            if(other.score>best.score)best=other;
        }
        void append(List<Cue> cues,long duration){
            if(count==1&&(best.score<.94||key(best.text).length()<3))return;
            long begin=Math.max(0,a-STEP/2),end=Math.min(duration,last+STEP);
            cues.add(new Cue(begin,Math.max(begin+180,end),best.text,best.language));
        }
    }
    static boolean similar(String a,String b){
        String x=key(a),y=key(b);
        if(x.equals(y))return true;
        if(Math.abs(x.length()-y.length())>2||x.length()<5||y.length()<5
                ||!x.replaceAll("\\D","").equals(y.replaceAll("\\D","")))return false;
        int diff=0,i=0,j=0;
        while(i<x.length()&&j<y.length()){
            if(x.charAt(i)==y.charAt(j)){i++;j++;continue;}
            diff++;
            if(x.length()-i>y.length()-j)i++;else if(x.length()-i<y.length()-j)j++;else{i++;j++;}
            if(diff>2)return false;
        }
        diff+=x.length()-i+y.length()-j;
        return diff<=Math.min(x.length(),y.length())/5;
    }
    private static int meta(MediaMetadataRetriever mm,int key,int def){
        try{return Integer.parseInt(String.valueOf(mm.extractMetadata(key)));}catch(Exception ignored){return def;}
    }
    static List<Cue> extract(Context app,Movie m,String language,Engine.State state)throws Exception{
        if(!language.matches("en|zh|auto"))language="auto";
        MediaMetadataRetriever mm=new MediaMetadataRetriever();
        ArrayList<Cue> out=new ArrayList<>(); Group active=null;
        try{
            if(m.demo)mm.setDataSource(m.uri.getPath());else mm.setDataSource(app,m.uri);
            long duration=meta(mm,MediaMetadataRetriever.METADATA_KEY_DURATION,-1);
            if(duration<=0)throw new IOException("无法读取视频时长，请换用语音识别");
            int W=meta(mm,MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH,0),H=meta(mm,MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT,0);
            if(W<1||H<1)throw new IOException("没有可以读取的画面");
            int angle=meta(mm,MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION,0);
            if(angle==90||angle==270){int old=W;W=H;H=old;}
            float ratio=Math.min(1f,Math.min(1280f/W,1600f/H));
            int w=Math.max(16,Math.round(W*ratio)),h=Math.max(16,Math.round(H*ratio));
            File files=ModelService.root(app);
            byte[] det=full(new FileInputStream(ModelCatalog.Part.DET.file(files)));
            byte[] rec=full(new FileInputStream(ModelCatalog.Part.REC.file(files)));
            String dict=new String(full(app.getAssets().open("characters.txt")),StandardCharsets.UTF_8);
            try(LineReader reader=new LineReader(det,rec,dict)){
                int[] rgb=null;int frames=0;
                for(long time=0;time<duration;time+=STEP){
                    state.check();
                    state.update("识别画面   "+Engine.progress(time,duration),Engine.pct(time,duration));
                    Bitmap frame;
                    if(Build.VERSION.SDK_INT>=27)frame=mm.getScaledFrameAtTime(time*1000,MediaMetadataRetriever.OPTION_CLOSEST,w,h);
                    else frame=mm.getFrameAtTime(time*1000,MediaMetadataRetriever.OPTION_CLOSEST);
                    if(frame==null)continue;
                    int fw=frame.getWidth(),fh=frame.getHeight(),height=Math.max(1,(int)(.36f*fh));
                    try{
                        if(rgb==null||rgb.length<fw*height)rgb=new int[fw*height];
                        frame.getPixels(rgb,0,fw,0,fh-height,fw,height);
                    }finally{frame.recycle();}
                    frames++;state.check();
                    LineReader.Guess g=reader.read(rgb,fw,height,language); if(g==null)continue;
                    if(active!=null&&time-active.last<=STEP*2&&similar(g.text,active.best.text))active.also(time,g);
                    else{
                        if(active!=null)active.append(out,duration);
                        active=new Group(time,g);
                    }
                }
                if(frames==0)throw new IOException("手机无法提取此视频的画面");
                if(active!=null)active.append(out,duration);
            }
            return timeline(out,duration);
        }finally{try{mm.release();}catch(Exception ignored){}}
    }
}
