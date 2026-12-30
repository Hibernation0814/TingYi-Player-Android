package cn.tingyi.player;
import android.content.*;
import android.media.*;
import android.net.Uri;
import android.os.SystemClock;
import java.io.*;
import java.nio.*;
import java.util.*;
import static cn.tingyi.player.Captions.*;
import static cn.tingyi.player.Library.*;

/** PCM is decoded into bounded, in-memory windows; original video is never copied. */
final class AudioStream {
    interface Sink {
        void window(float[] mono,long start,long duration) throws Exception;
        void check() throws InterruptedException;
    }
    private static final int RATE=16000, CAP=RATE*58;
    private final float[] buffer=new float[CAP];
    private int used,rate,channels,encoding;
    private double area;private int covered;
    private long produced,offset,duration;
    private final Sink sink;
    AudioStream(Sink sink){this.sink=sink;}
    static int value(MediaFormat f,String k,int def){
        try{return f.containsKey(k)?f.getInteger(k):def;}catch(Exception e){return def;}
    }
    static long duration(MediaFormat f){
        try{return f.getLong(MediaFormat.KEY_DURATION)/1000;}catch(Exception e){return 0;}
    }
    static void source(MediaExtractor ex,Context app,Movie m)throws IOException{
        if(m.demo)ex.setDataSource(m.uri.getPath());
        else ex.setDataSource(app,m.uri,null);
    }
    private void setPcm(MediaFormat f)throws IOException{
        int hz=value(f,MediaFormat.KEY_SAMPLE_RATE,rate);
        if(hz!=rate){area=0;covered=0;}
        rate=hz;
        channels=value(f,MediaFormat.KEY_CHANNEL_COUNT,channels);
        encoding=value(f,MediaFormat.KEY_PCM_ENCODING,AudioFormat.ENCODING_PCM_16BIT);
        if(rate<4000||rate>384000||channels<1||channels>32)throw new IOException("这条音轨的采样格式不受支持");
    }
    private void send(int n)throws Exception{
        if(n==0)return;
        sink.check();
        float[] chunk=Arrays.copyOf(buffer,n);
        sink.window(chunk,offset+produced/16,duration);
        produced+=n;used-=n;
        if(used>0)System.arraycopy(buffer,n,buffer,0,used);
    }
    private void sample(float f)throws Exception{
        buffer[used++]=f;
        if(used==CAP){
            int cut=CAP-3200;double best=Double.MAX_VALUE;
            for(int k=CAP-RATE*5;k<CAP-3200;k+=1600){
                double a=0;for(int t=k;t<k+1600;t+=4)a+=buffer[t]*buffer[t];
                if(a<best){best=a;cut=k+800;}
            }
            send(cut);
        }
    }
    private void convert(ByteBuffer data)throws Exception{
        int bytes=encoding==AudioFormat.ENCODING_PCM_FLOAT||encoding==22?4:encoding==21?3:encoding==AudioFormat.ENCODING_PCM_8BIT?1:2;
        data.order(ByteOrder.LITTLE_ENDIAN);
        while(data.remaining()>=bytes*channels){
            float value=0;
            for(int j=0;j<channels;j++){
                float x;
                switch(encoding){
                    case AudioFormat.ENCODING_PCM_FLOAT: x=data.getFloat();break;
                    case AudioFormat.ENCODING_PCM_8BIT: x=((data.get()&255)-128)/128f;break;
                    case 21: x=((data.get()&255)|((data.get()&255)<<8)|(data.get()<<16))/8388608f;break;
                    case 22: x=data.getInt()/2147483648f;break;
                    default:x=data.getShort()/32768f;
                }
                if(Float.isFinite(x))value+=x;
            }
            value=Math.max(-1f,Math.min(1f,value/channels));
            if(rate==RATE){sample(value);continue;}
            int left=RATE;
            while(left>0){
                int n=Math.min(left,rate-covered);
                area+=value*n;left-=n;covered+=n;
                if(covered==rate){sample((float)(area/rate));area=0;covered=0;}
            }
        }
    }
    private void place(long expected)throws Exception{
        long delta=expected*16-produced-used;
        if(delta<4800||delta>16000L*600)return;
        if(used>0&&delta>RATE*3)send(used);
        if(used==0){produced+=delta;return;}
        for(long j=0;j<delta;j++)sample(0f);
    }
    long process(Context app,Movie movie,int audioIndex)throws Exception{
        MediaExtractor input=new MediaExtractor();MediaCodec decoder=null;
        try{
            try{source(input,app,movie);}catch(Exception ex){throw new IOException("手机系统无法解码这个文件，可尝试读取画面或导入字幕");}
            int selected=-1,video=-1,ord=0;
            for(int i=0;i<input.getTrackCount();i++){
                MediaFormat f=input.getTrackFormat(i);String mime=f.getString(MediaFormat.KEY_MIME);
                duration=Math.max(duration,duration(f));
                if(mime==null)continue;
                if(mime.startsWith("audio/")){if(selected<0||ord==audioIndex)selected=i;ord++;}
                if(mime.startsWith("video/")&&video<0)video=i;
            }
            if(selected<0)throw new IOException("没有可读取的音轨，可用「识别画面」提取中英文字幕");
            long firstVideo=-1;
            if(video>=0){
                try{
                    input.selectTrack(video);firstVideo=input.getSampleTime();input.unselectTrack(video);
                }catch(Exception ignored){}
            }
            input.selectTrack(selected);
            MediaFormat fmt=input.getTrackFormat(selected);String mime=fmt.getString(MediaFormat.KEY_MIME);
            setPcm(fmt);
            long first=Math.max(0,input.getSampleTime());
            if(firstVideo>=0&&first-firstVideo>60000&&first-firstVideo<3600000000L)offset=(first-firstVideo)/1000;
            boolean raw="audio/raw".equals(mime);
            if(raw){
                ByteBuffer buf=ByteBuffer.allocateDirect(1024*1024);
                while(true){
                    sink.check();buf.clear();int n=input.readSampleData(buf,0);if(n<0)break;
                    place(Math.max(0,input.getSampleTime()-first)/1000);
                    buf.position(0);buf.limit(n);convert(buf);
                    if(!input.advance())break;
                }
            }else{
                try{
                    decoder=MediaCodec.createDecoderByType(mime);decoder.configure(fmt,null,null,0);decoder.start();
                }catch(Exception ex){throw new IOException("手机系统暂不支持这条音轨，可手动选择其他音轨或导入字幕");}
                MediaCodec.BufferInfo info=new MediaCodec.BufferInfo();
                boolean inEnd=false,outEnd=false;
                long last=SystemClock.elapsedRealtime();
                while(!outEnd){
                    sink.check();
                    if(!inEnd){
                        int k=decoder.dequeueInputBuffer(5000);
                        if(k>=0){
                            ByteBuffer buf=decoder.getInputBuffer(k);
                            if(buf==null)throw new IOException("音频解码器无法读入数据");
                            buf.clear();
                            int n=input.readSampleData(buf,0);
                            if(n<0){decoder.queueInputBuffer(k,0,0,0,MediaCodec.BUFFER_FLAG_END_OF_STREAM);inEnd=true;}
                            else{
                                decoder.queueInputBuffer(k,0,n,Math.max(0,input.getSampleTime()),0);input.advance();
                            }
                            last=SystemClock.elapsedRealtime();
                        }
                    }
                    int out=decoder.dequeueOutputBuffer(info,inEnd?10000:2000);
                    if(out==MediaCodec.INFO_OUTPUT_FORMAT_CHANGED)setPcm(decoder.getOutputFormat());
                    if(out>=0){
                        try{
                            if(info.size>0&&(info.flags&MediaCodec.BUFFER_FLAG_CODEC_CONFIG)==0){
                                ByteBuffer buf=decoder.getOutputBuffer(out);
                                if(buf!=null){
                                    buf.position(info.offset);buf.limit(info.offset+info.size);
                                    place(Math.max(0,info.presentationTimeUs-first)/1000);
                                    convert(buf);
                                }
                            }
                            outEnd=(info.flags&MediaCodec.BUFFER_FLAG_END_OF_STREAM)!=0;
                        }finally{decoder.releaseOutputBuffer(out,false);}
                        last=SystemClock.elapsedRealtime();
                    }
                    if(SystemClock.elapsedRealtime()-last>25000)throw new IOException("音轨读取超时，请重试");
                }
            }
            if(used>0)send(used);
            return Math.max(duration,offset+produced/16);
        }finally{
            if(decoder!=null){try{decoder.stop();}catch(Exception ignored){}decoder.release();}
            input.release();
        }
    }
    /** Read text tracks where the platform extractor exposes plain text samples. */
    static ArrayList<Cue> internal(Context app,Movie movie,boolean chineseOnly,String lang,Engine.State state)throws Exception{
        String name=movie.name.toLowerCase(Locale.ROOT);
        if(name.endsWith(".mkv")||name.endsWith(".webm")||name.endsWith(".mks")){
            state.update("正在检查内置字幕",2);
            try(InputStream in=movie.demo?new FileInputStream(movie.uri.getPath()):app.getContentResolver().openInputStream(movie.uri)){
                if(in instanceof FileInputStream){
                    ArrayList<Cue> found=MkvText.read(((FileInputStream)in).getChannel(),chineseOnly,lang,state::check);
                    if(!found.isEmpty())return found;
                }
            }catch(IOException|RuntimeException skipped){state.check();}
        }
        MediaExtractor input=new MediaExtractor();
        try{
            source(input,app,movie);
            int selected=-1,best=-1;String type="",tag="";
            for(int i=0;i<input.getTrackCount();i++){
                MediaFormat f=input.getTrackFormat(i);
                String mime=f.getString(MediaFormat.KEY_MIME);
                if(mime==null||!(mime.contains("subrip")||mime.contains("tx3g")||mime.equals("text/vtt")||mime.equals("text/plain")||mime.contains("x-ssa")))continue;
                String code=f.getString(MediaFormat.KEY_LANGUAGE);if(code==null)code="und";
                code=code.toLowerCase(Locale.ROOT).split("[-_]")[0];
                boolean cn=code.matches("zh|chi|zho|chs|cht|yue");
                if(chineseOnly&&!cn)continue;
                int score=(!lang.equals("auto")&&code.startsWith(lang))?5:cn?3:1;
                if(score>best){best=score;selected=i;tag=cn?"zh":code;type=mime;}
            }
            ArrayList<Cue> result=new ArrayList<>();
            if(selected<0)return result;
            input.selectTrack(selected);ByteBuffer bytes=ByteBuffer.allocate(65536);long last=0;
            while(result.size()<60000){
                state.check();bytes.clear();int len=input.readSampleData(bytes,0);if(len<0)break;
                long ms=input.getSampleTime()/1000;
                if(ms>=0&&ms>last&&!result.isEmpty()){
                    Cue prev=result.get(result.size()-1);
                    if(prev.b>ms)result.set(result.size()-1,new Cue(prev.a,ms,prev.text,prev.lang));
                }
                if(len>0&&len<65536){
                    bytes.position(0);byte[] raw=new byte[len];bytes.get(raw);
                    if(type.contains("tx3g")&&len>=2){
                        int n=((raw[0]&255)<<8)|(raw[1]&255);
                        raw=Arrays.copyOfRange(raw,2,Math.min(2+n,len));
                    }
                    String s=decode(raw).replace("\0","").trim();
                    if(type.contains("x-ssa"))s=s.replaceFirst("^(?:[^,]*,){8}","");
                    s=clean(s.replaceFirst("(?s)^\\s*(?:\\d+\\s+)?[\\d:.,]+\\s*-->\\s*[\\d:.,]+\\s*",""));
                    if(!s.isEmpty()&&s.length()<1200&&ms>=0){
                        String detected=guess(s);
                        if(!chineseOnly||chinese(detected)||detected.equals("und")){
                            result.add(new Cue(ms,ms+Math.min(4600,1300+s.length()*92L),s,tag.equals("und")?detected:tag));
                            last=ms;
                        }
                    }
                }
                if(!input.advance())break;
            }
            return timeline(result,0);
        }finally{input.release();}
    }
}
