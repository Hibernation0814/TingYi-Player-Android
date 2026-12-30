package cn.tingyi.player;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.os.*;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.*;
import static cn.tingyi.player.Library.*;

/** User-started offline queue. Queue membership is guarded, decoding never
 * runs under the queue lock, and each movie owns its native cancellation. */
public final class SubtitleService extends Service {
    static final String CHANNEL="captions";
    static final int NOTIFY_ID=126;
    static final int WAITING=0, RUNNING=1, DONE=2, ERROR=3, CANCELLED=4, NEEDS_MODEL=5;
    static final Object guard=new Object();
    static final ArrayDeque<Job> pending=new ArrayDeque<>();
    static final LinkedHashMap<String,Job> jobs=new LinkedHashMap<>();
    private static final LinkedHashSet<Job> active=new LinkedHashSet<>();
    private static final LinkedHashSet<Job> blocked=new LinkedHashSet<>();
    static volatile boolean hold;
    private static SubtitleService current;
    static final class Job implements Engine.State {
        final Movie movie;final Engine.Options options;
        volatile int status=WAITING,percent,count,lastPart;
        volatile boolean cancelled,saving;
        volatile long begun,finished;
        volatile String note="等待生成";
        volatile ModelCatalog.Kit needed;
        private volatile Engine.Transcript transcript;
        public Engine.Transcript savedText(){return transcript;}
        public void saveText(Engine.Transcript value){transcript=value;}
        boolean needsModel(){return status==NEEDS_MODEL&&needed!=null;}
        private long nativeHandle;
        private int nativeKind;
        private Engine.Session batch;
        Job(Movie m,Engine.Options o){movie=m;options=o;}
        boolean busy(){return status==WAITING||status==RUNNING;}
        public Engine.Session session(){return batch!=null?batch:new Engine.Session(1);}
        public int cpus(){return WorkBudget.threads(Runtime.getRuntime().availableProcessors(),running());}
        public void check() throws InterruptedException{
            if(cancelled||Thread.currentThread().isInterrupted())throw new InterruptedException();
        }
        public void update(String n,int pc){if(!cancelled)note=n;percent=Math.max(percent,Math.min(100,pc));}
        public void part(int kind){if(kind!=0)lastPart=kind;}
        // bind(0,0) must happen BEFORE freeing the context. The monitor
        // protects a UI cancellation racing the end of native inference.
        public synchronized void bind(int kind,long handle){
            nativeKind=kind;nativeHandle=handle;
            if(cancelled)abort();
        }
        public synchronized void beginSave()throws InterruptedException{check();saving=true;}
        private void abort(){
            if(nativeHandle==0)return;
            try{
                if(nativeKind==1)Speech.cancel(nativeHandle);
                if(nativeKind==2)Translation.cancel(nativeHandle);
            }catch(LinkageError ignored){}
        }
        synchronized void cancel(){
            if(!busy()||saving||cancelled)return;
            cancelled=true;
            if(status==WAITING){note="已取消";status=CANCELLED;}
            else{note="正在取消…";abort();}
        }
    }
    static Job lookup(Movie m){synchronized(guard){return m==null?null:jobs.get(m.id);}}
    static int size(){synchronized(guard){return pending.size()+active.size();}}
    static int running(){synchronized(guard){return active.size();}}
    static ArrayList<Job> all(){synchronized(guard){return new ArrayList<>(jobs.values());}}
    static int missing(){synchronized(guard){return blocked.size();}}
    static ArrayList<Job> deferred(){synchronized(guard){return new ArrayList<>(blocked);}}
    static void prune(){synchronized(guard){jobs.values().removeIf(j->!j.busy()&&!j.needsModel());}}
    private static void forget(Job j){
        blocked.remove(j);j.transcript=null;j.needed=null;j.status=CANCELLED;j.note="已取消";
    }
    // No CPU slot, wake lock or foreground service is held just to wait
    // for a user choice. Only a visible activity restarts a deferred job.
    static int resume(Context c,Job only,Engine.Options override){
        int added=0;
        synchronized(guard){
            for(Job old:new ArrayList<>(blocked)){
                if(old!=only&&only!=null)continue;
                if(only==null&&!Engine.satisfied(c,old.options,old.needed))continue;
                if(jobs.get(old.movie.id)!=old){forget(old);continue;}
                Job next=new Job(old.movie,override==null?old.options:override);
                next.transcript=old.transcript;
                forget(old);
                jobs.put(next.movie.id,next);
                if(only!=null)pending.addFirst(next);else pending.addLast(next);
                added++;
            }
        }
        if(added>0&&!hold)launch(c);
        return added;
    }
    private static void failWaiting(String note){
        synchronized(guard){
            for(Job j:pending){j.note=note;j.status=ERROR;}
            pending.clear();
        }
    }
    static void launch(Context c){
        try{c.startForegroundService(new Intent(c,SubtitleService.class));}
        catch(RuntimeException e){failWaiting("请保持应用在前台，再点「生成字幕」");}
    }
    static int enqueue(Context c,List<Movie> movies,Engine.Options opt,boolean front){
        int added=0;
        synchronized(guard){
            for(Movie m:movies){
                Job old=jobs.get(m.id);
                if(old!=null&&old.busy()){
                    if(front&&old.status==WAITING){pending.remove(old);pending.addFirst(old);}
                    continue;
                }
                if(old!=null&&old.needsModel())forget(old);
                Job j=new Job(m,opt);jobs.put(m.id,j);
                if(front)pending.addFirst(j);else pending.addLast(j);added++;
            }
            if(front)hold=false;
        }
        if(!hold&&size()>0)launch(c);return added;
    }
    static void cancel(Job job){
        synchronized(guard){
            if(job!=null){
                if(job.needsModel())forget(job);
                else{pending.remove(job);job.cancel();}
            }
            if(pending.isEmpty())hold=false;
        }
    }
    static void clearQueue(){
        synchronized(guard){
            hold=false;for(Job j:pending)j.cancel();pending.clear();
            for(Job j:active)j.cancel();
            for(Job j:new ArrayList<>(blocked))forget(j);
        }
    }
    static void togglePause(Context c){
        hold=!hold;
        if(!hold&&size()>0)launch(c);
    }
    static void recheck(Context c){if(!hold&&size()>0)launch(c);}
    private final ExecutorService workers=Executors.newFixedThreadPool(2,r->new Thread(r,"TingYi-Captions"));
    private final Handler main=new Handler(Looper.getMainLooper());
    private PowerManager.WakeLock lock;
    private Library library;
    private Engine.Session batch;
    private boolean disposed;
    private int latest;
    private NotificationManager notifier;
    private final Runnable tick=new Runnable(){
        @Override public void run(){
            if(disposed||running()==0)return;
            if(!hold&&running()<2&&size()>running())fillSlots();
            try{notifier.notify(NOTIFY_ID,notification());}catch(RuntimeException ignored){}
            main.postDelayed(this,1700);
        }
    };
    private Notification notification(){
        Intent i=new Intent(this,MainActivity.class).setAction("cn.tingyi.player.TASKS").addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent action=PendingIntent.getActivity(this,0,i,PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
        int n,progress=0;String title="听译播放器 · 生成字幕",note="正在准备…";
        synchronized(guard){
            n=active.size();
            if(n==1){Job j=active.iterator().next();progress=j.percent;note=j.note;}
            if(n>1){
                title="听译播放器 · 同时生成 "+n+" 个视频";
                StringBuilder b=new StringBuilder();
                for(Job j:active){
                    if(b.length()>0)b.append("  ·  ");
                    b.append(j.percent).append('%');progress+=j.percent;
                }
                note=b.toString();progress/=n;
            }
            if(!pending.isEmpty())note+="  ·  "+(hold?"已暂停排队 ":"等待 ")+pending.size()+" 个";
        }
        return new Notification.Builder(this,CHANNEL)
                .setOngoing(true).setOnlyAlertOnce(true).setSmallIcon(R.drawable.notify)
                .setContentTitle(title).setVisibility(Notification.VISIBILITY_PRIVATE)
                .setContentText(note).setProgress(100,progress,n==0).setContentIntent(action).build();
    }
    private ActivityManager.MemoryInfo memory(){
        ActivityManager mgr=getSystemService(ActivityManager.class);
        ActivityManager.MemoryInfo info=new ActivityManager.MemoryInfo();
        if(mgr!=null)mgr.getMemoryInfo(info);
        return info;
    }
    @Override public void onCreate(){
        super.onCreate();library=new Library(this);current=this;
        // Lower-memory phones can still overlap recognition with translation.
        // Serialize only the large translation step there.
        batch=new Engine.Session(memory().totalMem>=5200L*1024*1024?2:1);
        notifier=getSystemService(NotificationManager.class);
        NotificationChannel channel=new NotificationChannel(CHANNEL,"字幕进度",NotificationManager.IMPORTANCE_LOW);
        channel.setShowBadge(false);notifier.createNotificationChannel(channel);
        PowerManager p=getSystemService(PowerManager.class);
        if(p!=null){lock=p.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"TingYi:captions");lock.setReferenceCounted(false);}
    }
    @Override public int onStartCommand(Intent intent,int flags,int startId){
        latest=startId;
        try{
            Notification n=notification();
            if(Build.VERSION.SDK_INT>=35)startForeground(NOTIFY_ID,n,ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING);
            else if(Build.VERSION.SDK_INT>=29)startForeground(NOTIFY_ID,n,ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
            else startForeground(NOTIFY_ID,n);
        }catch(RuntimeException e){
            failWaiting("请让播放器保持在前台后重试");stopSelf(startId);return START_NOT_STICKY;
        }
        dispatch();return START_NOT_STICKY;
    }
    private boolean stressed(){
        PowerManager p=getSystemService(PowerManager.class);
        return p!=null&&(p.isPowerSaveMode()||(Build.VERSION.SDK_INT>=29&&
                p.getCurrentThermalStatus()>=PowerManager.THERMAL_STATUS_SEVERE));
    }
    private void fillSlots(){
        if(disposed||hold||running()>=2||size()<=running())return;
        ActivityManager.MemoryInfo mi=memory();
        boolean stressed=stressed()||mi.lowMemory;
        int mode=library.prefs.getInt("workers",WorkBudget.AUTO);
        ArrayList<Job> start=new ArrayList<>(2);
        synchronized(guard){
            while(!hold&&!pending.isEmpty()&&active.size()<2){
                Job next=pending.peekFirst();
                if(!active.isEmpty()){
                    Job first=active.iterator().next();
                    boolean heavy=first.options.source==Engine.CAREFUL||next.options.source==Engine.CAREFUL||
                            first.options.source==Engine.SCREEN||next.options.source==Engine.SCREEN;
                    boolean light=first.options.output==2&&next.options.output==2;
                    int max=WorkBudget.slots(mode,Runtime.getRuntime().availableProcessors(),
                            mi.totalMem>>20,(mi.availMem-mi.threshold)>>20,stressed,light,heavy);
                    if(max<=active.size())break;
                }
                pending.removeFirst();active.add(next);next.batch=batch;next.begun=SystemClock.elapsedRealtime();
                next.note="正在准备";next.status=RUNNING;start.add(next);
            }
        }
        for(Job j:start)workers.execute(()->runJob(j));
    }
    private void dispatch(){
        if(disposed)return;
        fillSlots();
        if(running()==0){
            synchronized(guard){if(pending.isEmpty())hold=false;}
            main.removeCallbacks(tick);releaseLock();
            stopForeground(STOP_FOREGROUND_REMOVE);stopSelfResult(latest);return;
        }
        if(lock!=null&&!lock.isHeld())lock.acquire(6L*60*60*1000);
        main.removeCallbacks(tick);main.post(tick);
    }
    private void runJob(Job job){
        int finalState;
        try{
            // Do not force an interactive foreground job into Android's
            // background CPU group. Leave display/audio ahead of inference.
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_LESS_FAVORABLE);
            Engine.Result result=Engine.generate(library,job.movie,job.options,job);
            job.percent=100;job.note=result.note;job.count=result.count;finalState=DONE;
        }catch(InterruptedException ex){job.note="已取消";finalState=CANCELLED;}
        catch(ModelCatalog.Need e){job.needed=e.kit;job.note=e.getMessage();finalState=NEEDS_MODEL;}
        catch(OutOfMemoryError oom){job.note="内存不足，请改为一次一个并开启快速识别";finalState=ERROR;}
        catch(LinkageError ex){job.note="设备不支持这个本地模型，仍可加载字幕播放";finalState=ERROR;}
        catch(Throwable ex){
            finalState=job.cancelled?CANCELLED:ERROR;
            if(job.cancelled)job.note="已取消";
            else if(ex instanceof IOException&&ex.getMessage()!=null&&ex.getMessage().matches("(?s).*[一-鿿].*"))job.note=ex.getMessage();
            else if(job.lastPart==2)job.note="翻译未完成，可试试仅原文";
            else job.note="生成未完成，请尝试其他识别方式或导入字幕";
        }
        synchronized(guard){
            job.batch=null;job.finished=SystemClock.elapsedRealtime();
            if(job.cancelled&&finalState!=DONE){job.note="已取消";finalState=CANCELLED;}
            if(finalState==NEEDS_MODEL){
                // Bound in-memory retries on a long disconnected playlist.
                int left=32000;
                if(job.transcript!=null){
                    if(job.transcript.rows.size()>left)job.transcript=null;
                    else left-=job.transcript.rows.size();
                }
                for(Job prior:blocked)if(prior.transcript!=null){
                    int n=prior.transcript.rows.size();
                    if(n>left)prior.transcript=null;else left-=n;
                }
                blocked.add(job);
            }else{job.transcript=null;job.needed=null;}
            job.status=finalState;active.remove(job);
        }
        main.post(()->{if(current!=null)current.dispatch();});
    }
    private void releaseLock(){if(lock!=null&&lock.isHeld())lock.release();}
    @Override public void onTimeout(int startId,int type){
        clearQueue();stopForeground(STOP_FOREGROUND_REMOVE);stopSelf();
    }
    @Override public void onDestroy(){
        disposed=true;main.removeCallbacks(tick);releaseLock();
        if(current==this)current=null;
        synchronized(guard){for(Job j:active)if(j.batch==batch)j.cancel();}
        workers.shutdown();super.onDestroy();
    }
    @Override public IBinder onBind(Intent i){return null;}
}
