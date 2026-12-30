package cn.tingyi.player;

import java.util.concurrent.*;

/**
 * Decode/resample the next slice while recognizing the previous one.
 * Never queue a second inference on the same Speech handle. No extra thread
 * for short videos or memory-constrained devices. Audio stays in RAM.
 */
final class SpeechPipe implements AudioStream.Sink,AutoCloseable {
    private final AudioStream.Sink output;
    private final boolean allowed;
    private ExecutorService worker;
    private Future<?> prior;
    SpeechPipe(AudioStream.Sink sink,boolean enabled){output=sink;allowed=enabled;}
    @Override public void check()throws InterruptedException{output.check();}
    @Override public void window(float[] mono,long at,long duration)throws Exception{
        finish();
        output.check();
        if(!allowed||(worker==null&&(mono.length<50*16000||duration>0&&at+mono.length/16+1000>=duration))){
            output.window(mono,at,duration);return;
        }
        if(worker==null)worker=Executors.newSingleThreadExecutor(r->new Thread(r,"TingYi-Speech"));
        prior=worker.submit(()->{
            output.check();output.window(mono,at,duration);return null;
        });
    }
    private void finish()throws Exception{
        Future<?> current=prior;if(current==null)return;
        prior=null;
        // Cancellation uses the native token. A Java interruption must never
        // race a pending native call with free() in Engine's finally block.
        boolean interrupted=false;
        try{
            for(;;){
                try{current.get();break;}
                catch(InterruptedException e){interrupted=true;}
                catch(ExecutionException e){
                    Throwable cause=e.getCause();
                    if(cause instanceof Exception)throw (Exception)cause;
                    if(cause instanceof Error)throw (Error)cause;
                    throw new IllegalStateException(cause);
                }
            }
        }finally{if(interrupted)Thread.currentThread().interrupt();}
        if(interrupted)throw new InterruptedException();
    }
    @Override public void close()throws Exception{
        try{finish();}finally{if(worker!=null)worker.shutdown();}
    }
}
