package cn.tingyi.player;

import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.system.Os;
import android.system.OsConstants;
import java.io.*;
import java.nio.ByteBuffer;
import java.util.Locale;
import java.util.function.BooleanSupplier;
import static cn.tingyi.player.Library.Movie;

/** Private, seekable playback copy for short single-program AVC/AAC transport
 * streams. No codecs are run. Unknown or complex streams stay with libVLC. */
final class TsRemux {
    static final int LIMIT=32*1024*1024;
    // Check the TS tables as well as Android's recognised tracks. An extractor
    // can silently omit a second program, private subtitle PID or unknown audio.
    static boolean plainPair(byte[] h,int n){
        int map=-1,program=-1;
        for(int p=0;p+188<=n;p+=188){
            int end=p+188;
            if(h[p]!=0x47||(h[p+1]&128)!=0||(h[p+3]&192)!=0)return false;
            if((h[p+1]&64)==0||(h[p+3]&16)==0)continue;
            int pid=((h[p+1]&31)<<8)|(h[p+2]&255);
            if(pid!=0&&pid!=map)continue;
            int s=p+4;
            if((h[p+3]&32)!=0)s+=1+(h[s]&255);
            if(s>=end)return false;
            s+=1+(h[s]&255);
            if(s+16>end||(h[s+5]&1)==0||h[s+6]!=0||h[s+7]!=0)return false;
            int len=((h[s+1]&15)<<8)|(h[s+2]&255);
            if(s+3+len>end)return false;
            if(pid==0){
                if(h[s]!=0||len!=13)return false;
                program=((h[s+8]&255)<<8)|(h[s+9]&255);
                map=((h[s+10]&31)<<8)|(h[s+11]&255);
                if(program==0||map<16||map>=8191)return false;
            }else{
                if(h[s]!=2||len!=23||program!=(((h[s+3]&255)<<8)|(h[s+4]&255))||
                        (h[s+10]&15)!=0||h[s+11]!=0)return false;
                if((h[s+15]&15)!=0||h[s+16]!=0||(h[s+20]&15)!=0||h[s+21]!=0)return false;
                int x=h[s+12]&255,y=h[s+17]&255;
                return (x==27&&y==15)||(x==15&&y==27);
            }
        }
        return false;
    }
    static boolean candidate(Movie m){
        return !m.demo&&m.size>0&&m.size<=LIMIT&&m.size%188==0&&m.name.toLowerCase(Locale.ROOT).endsWith(".ts");
    }
    static void close(ParcelFileDescriptor fd){
        if(fd!=null)try{fd.close();}catch(IOException ignored){}
    }
    static ParcelFileDescriptor duplicate(ParcelFileDescriptor fd){
        if(fd==null)return null;
        try{
            Os.lseek(fd.getFileDescriptor(),0,OsConstants.SEEK_SET);
            return ParcelFileDescriptor.dup(fd.getFileDescriptor());
        }catch(Exception ignore){return null;}
    }
    static ParcelFileDescriptor prepare(Library l,Movie m,BooleanSupplier cancelled){
        if(!candidate(m)||cancelled.getAsBoolean())return null;
        long deadline=SystemClock.elapsedRealtime()+4500;
        ParcelFileDescriptor fd=null;
        File temp=null;
        try{
            File dir=l.app.getCacheDir();
            if(cancelled.getAsBoolean()||dir.getUsableSpace()<m.size+134217728L)return null;
            MediaExtractor ex=new MediaExtractor();
            try{
                try(ParcelFileDescriptor source=l.cr.openFileDescriptor(m.uri,"r")){
                    if(source==null||source.getStatSize()!=m.size)return null;
                    byte[] h=new byte[188*128];
                    if(!plainPair(h,Os.pread(source.getFileDescriptor(),h,0,h.length,0)))return null;
                    ex.setDataSource(source.getFileDescriptor());
                }
                if(ex.getTrackCount()!=2)return null;
                int v=-1,a=-1;
                for(int i=0;i<2;i++){
                    String mime=ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME);
                    if("video/avc".equals(mime))v=i;
                    if("audio/mp4a-latm".equals(mime))a=i;
                }
                if(v<0||a<0||cancelled.getAsBoolean())return null;
                MediaFormat video=ex.getTrackFormat(v),audio=ex.getTrackFormat(a);
                int hz=audio.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                int channels=audio.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                if(hz<8000||hz>96000||channels<1||channels>2||
                        AudioStream.value(audio,"is-adts",0)!=1||AudioStream.value(audio,"profile",2)!=2)return null;
                long vd=video.getLong(MediaFormat.KEY_DURATION),ad=audio.getLong(MediaFormat.KEY_DURATION);
                if(vd<800000||vd>600000000||ad<800000||Math.abs(ad-vd)>1000000)return null;
                MediaFormat aac=MediaFormat.createAudioFormat("audio/mp4a-latm",hz,channels);
                aac.setByteBuffer("csd-0",audio.getByteBuffer("csd-0"));
                temp=File.createTempFile("ty-ts-", ".mp4",dir);
                fd=ParcelFileDescriptor.open(temp,ParcelFileDescriptor.MODE_READ_WRITE|ParcelFileDescriptor.MODE_TRUNCATE);
                if(!temp.delete())return null;
                temp=null; // anonymous cache file, reclaimed as soon as the last descriptor closes
                MediaMuxer mux=new MediaMuxer(fd.getFileDescriptor(),MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
                try{
                    int ov=mux.addTrack(video),oa=mux.addTrack(aac);
                    ex.selectTrack(v);ex.selectTrack(a);
                    mux.start();
                    ByteBuffer buf=ByteBuffer.allocateDirect(2*1024*1024);
                    MediaCodec.BufferInfo info=new MediaCodec.BufferInfo();
                    long lastVideo=-1,lastAudio=-1,bytes=0,firstAudio=-1,frames=0;
                    int count=0;
                    do{
                        if((count++&31)==0&&(cancelled.getAsBoolean()||SystemClock.elapsedRealtime()>deadline))return null;
                        int id=ex.getSampleTrackIndex();
                        if(id<0)break;
                        buf.clear();
                        int n=ex.readSampleData(buf,0);
                        if(n<=0||n>buf.capacity()||(bytes+=n)>LIMIT||count>50000)return null;
                        int flags=ex.getSampleFlags();
                        long pts=ex.getSampleTime();
                        if(pts<0||pts>601000000||(flags&~MediaExtractor.SAMPLE_FLAG_SYNC)!=0)return null;
                        if(id==v){
                            if(pts<=lastVideo||pts-lastVideo>1000000||
                                    (lastVideo<0&&(flags==0||pts>300000)))return null;
                            info.set(0,n,pts,flags==0?0:MediaCodec.BUFFER_FLAG_KEY_FRAME);
                            mux.writeSampleData(ov,buf,info);lastVideo=pts;
                        }else if(id==a){
                            int p=0;
                            if(firstAudio<0)firstAudio=pts;
                            // Android may batch several ADTS frames into one extractor sample.
                            while(p<n){
                                if(p+7>n||(buf.get(p)&255)!=255||(buf.get(p+1)&246)!=240||
                                        (buf.get(p+6)&3)!=0)return null;
                                int size=((buf.get(p+3)&3)<<11)|((buf.get(p+4)&255)<<3)|((buf.get(p+5)&224)>>5);
                                int header=(buf.get(p+1)&1)==0?9:7;
                                // One AAC priming frame can put the first two packet timestamps in overlap.
                                long t=firstAudio+frames++*1024000000L/hz;
                                if(size<=header||p+size>n||t-lastAudio>300000||
                                        (p==0&&Math.abs(t-pts)>1024000000L/hz+2000))return null;
                                info.set(p+header,size-header,t,MediaCodec.BUFFER_FLAG_KEY_FRAME);
                                mux.writeSampleData(oa,buf,info);
                                p+=size;lastAudio=t;
                            }
                        }else return null;
                    }while(ex.advance());
                    if(Math.abs(lastVideo-vd)>250000||Math.abs(lastAudio-ad)>450000||
                            Math.abs(lastVideo-lastAudio)>1000000)return null;
                    mux.stop();
                }finally{mux.release();}
            }finally{ex.release();}
            if(cancelled.getAsBoolean()||fd.getStatSize()<=0)return null;
            return duplicate(fd);
        }catch(Exception unsupported){return null;}
        finally{close(fd);if(temp!=null&&!temp.delete())temp.deleteOnExit();}
    }
}
