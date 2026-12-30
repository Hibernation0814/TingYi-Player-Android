package cn.tingyi.player;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.net.*;
import android.os.*;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import javax.net.ssl.HttpsURLConnection;
import static cn.tingyi.player.ModelCatalog.*;

/** A transfer must be explicitly started from the visible model sheet.
 * Models use dataSync, independent of foreground subtitle processing. */
public final class ModelService extends Service {
    static final String PANEL="cn.tingyi.player.MODELS";
    private static final String CHANNEL="offline_models16",STOP="cn.tingyi.player.PAUSE_MODEL";
    private static final int ID=163;
    private static final Object WRITER=new Object();
    private static volatile Transfer last;
    static File root(Context c){return new File(c.getNoBackupFilesDir(),"models16");}
    static Transfer last(){return last;}
    static Transfer active(){Transfer x=last;return x!=null&&x.running?x:null;}
    private static Network wifiNetwork(Context c){
        try{
            ConnectivityManager cm=c.getSystemService(ConnectivityManager.class);
            if(cm==null)return null;
            Network current=cm.getActiveNetwork();
            NetworkCapabilities cap=cm.getNetworkCapabilities(current);
            if(cap!=null&&!cap.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)&&
                    (cap.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)||cap.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)))
                return current;
        }catch(RuntimeException ignored){}
        return null;
    }
    static boolean wifi(Context c){return wifiNetwork(c)!=null;}
    static final class Transfer implements ModelTransfer.Monitor {
        final Context app;
        final Kit kit;
        final boolean wifiOnly;
        final Uri archive;
        final long ticket=SystemClock.elapsedRealtimeNanos();
        volatile boolean cancel,running=true,ok;
        volatile String stage="正在准备",failure="";
        volatile long done,total;
        private long checked,lastEvent;
        private volatile HttpURLConnection socket;
        Transfer(Context c,Kit kit,boolean wifiOnly,Uri archive){
            this.app=c.getApplicationContext();this.kit=kit;this.wifiOnly=wifiOnly;this.archive=archive;
        }
        public void check(boolean network)throws IOException{
            if(cancel||Thread.currentThread().isInterrupted())throw new ModelTransfer.Paused("已暂停");
            if(!network)return;
            long now=SystemClock.elapsedRealtime();
            if(checked!=0&&now-checked<320)return;
            if(wifiOnly&&!wifi(app))throw new ModelTransfer.Paused("等待 Wi-Fi，请连接后点继续");
            checked=now;
        }
        public void progress(String next,long n,long bytes){
            long now=SystemClock.elapsedRealtime();
            if(now-lastEvent>=180||n==bytes||!next.equals(stage)){
                done=n;total=bytes;stage=next;lastEvent=now;
            }
        }
        public HttpsURLConnection connect(URL url)throws IOException{
            if(!wifiOnly)return ModelTransfer.Monitor.super.connect(url);
            // Bind each request (including redirects) to the network just
            // checked. Never reconnect on cellular after a Wi-Fi handover.
            Network permitted=wifiNetwork(app);
            if(permitted==null)throw new ModelTransfer.Paused("等待 Wi-Fi，请连接后点继续");
            return (HttpsURLConnection)permitted.openConnection(url);
        }
        public void socket(HttpURLConnection value){socket=value;}
        void pause(){
            if(!running||cancel)return;
            cancel=true;
            HttpURLConnection conn=socket;
            if(conn!=null)new Thread(()->{try{conn.disconnect();}catch(Exception ignored){}},"TingYi-Disconnect").start();
        }
        int percent(){return (int)Math.min(100,100*done/Math.max(1,total));}
        String status(){return cancel&&running?"正在暂停…":stage+(running&&total>0?"  "+percent()+"%":"");}
    }
    static synchronized boolean start(Context c,Kit kit,boolean wifiOnly,Uri source){
        if(active()!=null||kit.ready(root(c)))return false;
        if(source!=null&&!"content".equals(source.getScheme()))return false;
        Transfer t=new Transfer(c,kit,wifiOnly,source);last=t;
        Intent i=new Intent(c,ModelService.class).putExtra("transfer",t.ticket);
        if(source!=null)i.setData(source).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try{c.startForegroundService(i);return true;}
        catch(RuntimeException ex){t.stage="请在应用前台重试";t.running=false;return false;}
    }
    static synchronized void clear(Kit kit){if(last!=null&&!last.running&&last.kit==kit)last=null;}
    private final Handler handler=new Handler(Looper.getMainLooper());
    private NotificationManager manager;
    private Transfer owned;
    private int latest;
    private PowerManager.WakeLock wake;
    private final Runnable refresh=new Runnable(){
        public void run(){
            if(owned==null||!owned.running)return;
            try{manager.notify(ID,notification(owned));}catch(RuntimeException ignored){}
            handler.postDelayed(this,1200);
        }
    };
    private Notification notification(Transfer t){
        PendingIntent open=PendingIntent.getActivity(this,ID,new Intent(this,MainActivity.class).setAction(PANEL)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stop=PendingIntent.getService(this,ID,new Intent(this,ModelService.class).setAction(STOP)
                .putExtra("transfer",t.ticket),PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this,CHANNEL).setSmallIcon(R.drawable.notify).setOnlyAlertOnce(true)
                .setContentTitle(t.kit.title+(t.archive==null?" · 模型下载":" · 导入模型"))
                .setContentIntent(open).setOngoing(true).setContentText(t.status()).setProgress(100,t.percent(),t.total==0)
                .addAction(new Notification.Action.Builder(android.graphics.drawable.Icon.createWithResource(this,R.drawable.notify),
                        t.archive==null?"暂停":"取消导入",stop).build()).build();
    }
    @Override public void onCreate(){
        super.onCreate();
        manager=getSystemService(NotificationManager.class);
        NotificationChannel channel=new NotificationChannel(CHANNEL,"模型下载",NotificationManager.IMPORTANCE_LOW);
        channel.setShowBadge(false);manager.createNotificationChannel(channel);
    }
    @Override public int onStartCommand(Intent intent,int flags,int startId){
        latest=startId;
        Transfer t=active();
        if(intent==null||t==null||intent.getLongExtra("transfer",-1)!=t.ticket){
            if(owned==null)stopSelfResult(startId);return START_NOT_STICKY;
        }
        if(STOP.equals(intent.getAction())){t.pause();return START_NOT_STICKY;}
        if(owned!=null)return START_NOT_STICKY;
        owned=t;
        try{
            Notification n=notification(t);
            if(Build.VERSION.SDK_INT>=29)startForeground(ID,n,ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
            else startForeground(ID,n);
            PowerManager power=getSystemService(PowerManager.class);
            if(power!=null){
                wake=power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"TingYi:models");wake.setReferenceCounted(false);
                wake.acquire(90*60*1000L);
            }
        }catch(RuntimeException e){finish(t,"请保持应用在前台后重试",false);return START_NOT_STICKY;}
        handler.post(refresh);
        new Thread(()->work(t),"TingYi-Models").start();
        return START_NOT_STICKY;
    }
    private void work(Transfer t){
        String result;boolean success=false;
        try{
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
            synchronized(WRITER){
                t.check(false);
                ModelTransfer task=new ModelTransfer(root(this),t);
                if(t.archive==null)task.download(t.kit);
                else{
                    t.progress("正在打开旧版安装包",0,0);
                    ParcelFileDescriptor fd=getContentResolver().openFileDescriptor(t.archive,"r");
                    if(fd==null)throw new IOException("无法读取，请将 1.5 完整安装包保存到手机后重试");
                    try(FileInputStream stream=new ParcelFileDescriptor.AutoCloseInputStream(fd)){
                        task.fromArchive(t.kit,stream);
                    }
                }
                if(!t.kit.ready(root(this)))throw new IOException("模型尚未准备好");
            }
            result="已安装";success=true;
        }catch(Exception e){
            t.failure=e.getClass().getSimpleName();
            String msg=e.getMessage();
            if(t.cancel)result=t.archive==null?"已暂停，点击继续下载":"已取消导入";
            else if(e instanceof IOException&&msg!=null&&msg.matches("(?s).*[一-鿿].*"))result=msg;
            else result=t.archive==null?"下载中断，请检查网络和存储空间":"请从手机存储中选择 1.5 完整 APK 文件";
        }catch(OutOfMemoryError e){result="可用内存不足，请关闭其他应用后重试";}
        final String message=result;
        final boolean ok=success;
        handler.post(()->finish(t,message,ok));
    }
    private void release(){
        handler.removeCallbacks(refresh);
        if(wake!=null&&wake.isHeld())wake.release();
        wake=null;
    }
    private void finish(Transfer t,String message,boolean ok){
        if(t!=owned)return;
        release();owned=null;
        t.stage=message;t.ok=ok;t.running=false;
        stopForeground(STOP_FOREGROUND_REMOVE);stopSelfResult(latest);
    }
    @Override public void onTimeout(int startId,int type){
        if(owned!=null)owned.pause();
        stopForeground(STOP_FOREGROUND_REMOVE);stopSelf();
    }
    @Override public void onDestroy(){
        if(owned!=null){
            owned.pause();owned.stage="任务中断，请重新开始";owned.running=false;owned=null;
        }
        release();super.onDestroy();
    }
    @Override public IBinder onBind(Intent intent){return null;}
}
