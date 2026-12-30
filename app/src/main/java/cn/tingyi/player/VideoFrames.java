package cn.tingyi.player;

import android.content.Context;
import android.graphics.Bitmap;
import android.media.MediaMetadataRetriever;
import android.os.Build;
import android.os.ParcelFileDescriptor;
import java.io.File;
import java.io.IOException;
import static cn.tingyi.player.Library.Movie;

/** Decode a small frame without moving the playback descriptor or storing pictures on disk.
 * Construct on the UI thread, then use and dispose of the retriever on one worker only. */
final class VideoFrames {
    final Movie movie;
    final ParcelFileDescriptor source;
    private final Context app;
    private ParcelFileDescriptor index;
    private MediaMetadataRetriever decoder;
    private boolean failed;
    volatile boolean cancelled;

    VideoFrames(MainActivity a,Movie movie){
        this.movie=movie;app=a.getApplicationContext();source=a.tsFd;
        // An indexed TS is an unlinked private MP4. Keep it alive through an in-flight
        // decode. Never call TsRemux.duplicate here, since that rewinds the live file.
        if(source!=null)try{index=ParcelFileDescriptor.dup(source.getFileDescriptor());}
        catch(IOException|RuntimeException ignored){}
    }
    private boolean open(){
        if(decoder!=null)return true;
        if(failed||cancelled)return false;
        MediaMetadataRetriever mm=null;
        try{
            mm=new MediaMetadataRetriever();
            if(index!=null){
                // Reopen the app's own file with an independent offset. Retriever reads
                // by absolute offset, so a plain read-only duplicate also works.
                try(ParcelFileDescriptor copy=ParcelFileDescriptor.open(
                        new File("/proc/self/fd/"+index.getFd()),ParcelFileDescriptor.MODE_READ_ONLY)){
                    mm.setDataSource(copy.getFileDescriptor());
                }catch(IOException|RuntimeException ex){mm.setDataSource(index.getFileDescriptor());}
            }else{
                try(ParcelFileDescriptor file=app.getContentResolver().openFileDescriptor(movie.uri,"r")){
                    if(file==null)throw new IOException("No file for preview");
                    mm.setDataSource(file.getFileDescriptor());
                }
            }
            decoder=mm;return true;
        }catch(IOException|RuntimeException|LinkageError|OutOfMemoryError ex){
            failed=true;release(mm);return false;
        }finally{TsRemux.close(index);index=null;}
    }
    private Bitmap read(long us,int mode){
        if(cancelled)return null;
        try{
            if(Build.VERSION.SDK_INT>=27)return decoder.getScaledFrameAtTime(us,mode,384,320);
            Bitmap original=decoder.getFrameAtTime(us,mode);
            if(original==null)return null;
            int w=original.getWidth(),h=original.getHeight();
            float scale=Math.min(384f/w,320f/h);
            if(scale>=1)return original;
            try{
                return Bitmap.createScaledBitmap(original,Math.max(1,Math.round(w*scale)),Math.max(1,Math.round(h*scale)),true);
            }finally{original.recycle();}
        }catch(IllegalArgumentException|IllegalStateException ex){return null;}
    }
    Bitmap frame(long ms){
        if(!open()||cancelled)return null;
        try{
            Bitmap result=read(ms*1000L,MediaMetadataRetriever.OPTION_CLOSEST);
            if(result==null&&!cancelled)result=read(ms*1000L,MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
            return result;
        }catch(RuntimeException|LinkageError|OutOfMemoryError ex){
            failed=true;close();return null;
        }
    }
    private static void release(MediaMetadataRetriever r){
        if(r!=null)try{r.release();}catch(Exception ignored){}
    }
    void close(){
        TsRemux.close(index);index=null;
        release(decoder);decoder=null;
    }
}
