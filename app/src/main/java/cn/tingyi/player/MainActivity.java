package cn.tingyi.player;

import android.app.Activity;
import android.content.*;
import android.content.pm.ActivityInfo;
import android.content.res.Configuration;
import android.graphics.Color;
import android.media.AudioManager;
import android.net.Uri;
import android.os.*;
import android.provider.DocumentsContract;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import static cn.tingyi.player.Captions.*;
import static cn.tingyi.player.Library.*;
import static cn.tingyi.player.SubtitleService.Job;

/** Single activity. Navigation and playback decisions are kept on the main thread. */
public final class MainActivity extends Activity {
    static final int OPEN=10, FOLDER=11, SUB=12, SAVE=13, BATCH=16, MODEL_FILE=30;
    private int pendingCreate=-1;
    final ExecutorService io=Executors.newSingleThreadExecutor();
    final Handler main=new Handler(Looper.getMainLooper());
    FrameLayout root; Library lib; SharedPreferences prefs; Ui ui; PlayerViews v; Menus menus; ModelCenter models;
    Transport t;
    boolean temporarySoftware,preferHardware;
    Selection selection=new Selection();
    ArrayList<Cue> cues=new ArrayList<>();
    int current=-1,activeLine=-1,track=-2,audioIndex,loadId;
    volatile int ccId;
    ParcelFileDescriptor tsFd;
    void clearIndex(){TsRemux.close(tsFd);tsFd=null;}
    long delay,startPos,lastSaved,lastJobTick;
    boolean visible,full,waiting,readyToPlay,reading,ccOn=true,portraitFull;
    boolean inPlayer,dragging,userRotated;
    String origin="";
    Job watched;
    Movie forSubtitle;
    byte[] forExport;
    Toast lastToast;
    Future<?> scanning;
    String lastTitle="";
    boolean idle(){return isFinishing()||isDestroyed();}
    Movie movie(){return current<0||current>=selection.items.size()?null:selection.items.get(current);}
    int mode(){return prefs.getInt("mode",0);}
    float holdSpeed(){
        float saved=prefs.getFloat("holdSpeed",2f);
        for(float speed:RATES)if(speed==saved)return speed;
        return 2f;
    }
    void setHoldSpeed(float value){
        prefs.edit().putFloat("holdSpeed",value).apply();
        v.describeGesture();
        String note="长按倍速 "+fmtRate(holdSpeed());
        if(inPlayer)v.hint(note,1200);else toast(note);
    }
    int dp(int n){return ui.dp(n);}
    void toast(String text){
        if(idle()||text==null||text.isEmpty())return;
        if(lastToast!=null)lastToast.cancel();
        lastToast=Toast.makeText(this,text,text.length()>20?Toast.LENGTH_LONG:Toast.LENGTH_SHORT);lastToast.show();
    }
    void save(String name,boolean value){prefs.edit().putBoolean(name,value).apply();}
    void save(String name,int value){prefs.edit().putInt(name,value).apply();}
    void save(String name,String value){prefs.edit().putString(name,value).apply();}
    @Override public void onCreate(Bundle state){
        boolean dark=getSharedPreferences("tingyi",MODE_PRIVATE).getBoolean(Appearance.KEY,false);
        setTheme(dark?R.style.TingYiDark:R.style.TingYiTheme);
        super.onCreate(state);setVolumeControlStream(AudioManager.STREAM_MUSIC);
        if(state!=null)pendingCreate=state.getInt("creating",-1);
        lib=new Library(this);prefs=lib.prefs;ui=new Ui(this,dark);
        root=new FrameLayout(this);root.setBackgroundColor(ui.palette.bg);
        if(Build.VERSION.SDK_INT>=29)root.setForceDarkAllowed(false);
        if(Build.VERSION.SDK_INT>=30){
            Window w=getWindow();w.setDecorFitsSystemWindows(false);
            w.setStatusBarColor(Color.TRANSPARENT);w.setNavigationBarColor(Color.TRANSPARENT);
            root.setOnApplyWindowInsetsListener((view,in)->{
                android.graphics.Insets pad=in.getInsets((full?0:WindowInsets.Type.systemBars())|WindowInsets.Type.displayCutout()|WindowInsets.Type.ime());
                view.setPadding(pad.left,pad.top,pad.right,pad.bottom);return in;
            });
        }
        setContentView(root);menus=new Menus(this);models=new ModelCenter(this);v=new PlayerViews(this);
        showHome();bars();
        if(Build.VERSION.SDK_INT>=33){
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,this::back);
        }
        if(Online.ask(prefs))menus.chooseRoute(()->startAfterRoute(state),true);
        else startAfterRoute(state);
    }
    private void startAfterRoute(Bundle state){
        boolean fromOutside=intent(getIntent());
        if(!fromOutside&&state!=null&&state.getBoolean("player"))root.post(this::lastMovie);
        else if(!fromOutside&&state==null&&prefs.getBoolean("autoFolder",false)&&hasFolder())root.post(()->openFolder(null,true));
    }
    @Override protected void onNewIntent(Intent intent){super.onNewIntent(intent);setIntent(intent);intent(intent);}
    private boolean intent(Intent data){
        if(data==null)return false;
        String kind=data.getAction();
        if(ModelService.PANEL.equals(kind)){root.post(models::panel);return true;}
        if("cn.tingyi.player.TASKS".equals(kind)){root.post(menus::jobs);return true;}
        if(Intent.ACTION_SEND.equals(kind)||Intent.ACTION_SEND_MULTIPLE.equals(kind)||Intent.ACTION_VIEW.equals(kind)){
            ArrayList<Uri> files=uris(data);
            if(!files.isEmpty()){readFiles(files);return true;}
        }
        return false;
    }
    @SuppressWarnings("deprecation")
    ArrayList<Uri> uris(Intent data){
        LinkedHashSet<Uri> out=new LinkedHashSet<>();
        try{
            if(data.getData()!=null)out.add(data.getData());
            ClipData c=data.getClipData();
            if(c!=null)for(int k=0;k<c.getItemCount();k++)out.add(c.getItemAt(k).getUri());
            if(Intent.ACTION_SEND.equals(data.getAction()))out.add(data.<Uri>getParcelableExtra(Intent.EXTRA_STREAM));
            if(Intent.ACTION_SEND_MULTIPLE.equals(data.getAction())){
                List<Uri> extras=data.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
                if(extras!=null)out.addAll(extras);
            }
        }catch(RuntimeException ignored){}
        out.removeIf(u->u==null||!"content".equals(u.getScheme()));
        for(Uri u:out)lib.rememberPermission(u,data.getFlags());
        return new ArrayList<>(out);
    }
    @Override protected void onSaveInstanceState(Bundle bundle){
        super.onSaveInstanceState(bundle);bundle.putBoolean("player",inPlayer);bundle.putInt("creating",pendingCreate);
    }
    @Override protected void onResume(){
        super.onResume();visible=true;bars();main.removeCallbacks(tick);main.post(tick);
        if(readyToPlay&&inPlayer&&!waiting&&!reading)playNow(startPos);
        else if(inPlayer&&t!=null&&t.loaded&&t.started)syncCC();
    }
    @Override protected void onPause(){
        visible=false;main.removeCallbacks(tick);v.releaseGesture();v.scrub.forget();remember(false);
        if(t!=null&&t.loaded)t.pause(true);
        super.onPause();
    }
    @Override protected void onDestroy(){
        v.scrub.close();loadId++;ccId++;io.shutdownNow();main.removeCallbacksAndMessages(null);
        if(t!=null)t.release();clearIndex();super.onDestroy();
    }
    @Override public void onWindowFocusChanged(boolean yes){
        super.onWindowFocusChanged(yes);
        if(v==null)return;
        if(!yes)v.releaseGesture();
        else if(full){bars();v.hideLater();}
        else ui.palette.bars(getWindow(),false,false);
    }
    @Override public void onConfigurationChanged(Configuration configuration){
        super.onConfigurationChanged(configuration);
        if(v!=null){if(dragging)v.scrub.finish(false,true);v.releaseGesture();}
        ui.density=getResources().getDisplayMetrics().density;
        root.post(()->{v.resize();if(t!=null)t.resize();
            if(Build.VERSION.SDK_INT==30&&full)bars();
        });
    }
    @Override public void onBackPressed(){back();}
    void back(){
        if(dragging){v.scrub.finish(false,true);return;}
        if(v.busy.getVisibility()==View.VISIBLE){cancelScan();return;}
        if(full){fullscreen(false);return;}if(inPlayer){showHome();return;}
        if(isTaskRoot())moveTaskToBack(true);else finish();
    }
    @Override public boolean onKeyDown(int code,KeyEvent e){
        if(inPlayer&&e.getRepeatCount()==0){
            switch(code){
                case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE: case KeyEvent.KEYCODE_SPACE:toggle();return true;
                case KeyEvent.KEYCODE_MEDIA_NEXT:step(1);return true;
                case KeyEvent.KEYCODE_MEDIA_PREVIOUS:step(-1);return true;
                case KeyEvent.KEYCODE_DPAD_LEFT:case KeyEvent.KEYCODE_MEDIA_REWIND:jump(-10000);return true;
                case KeyEvent.KEYCODE_DPAD_RIGHT:case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD:jump(10000);return true;
            }
        }
        return super.onKeyDown(code,e);
    }
    @SuppressWarnings("deprecation")
    void bars(){
        if(Build.VERSION.SDK_INT>=30){
            WindowInsetsController c=getWindow().getInsetsController();
            if(c!=null){
                c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                if(full)c.hide(WindowInsets.Type.systemBars());else c.show(WindowInsets.Type.systemBars());
            }
            root.requestApplyInsets();
        }
        // On Android 11 the navigation input consumer can take the first touch
        // even with transient bars requested through WindowInsetsController.
        if(Build.VERSION.SDK_INT<=30)getWindow().getDecorView().setSystemUiVisibility(full?
            View.SYSTEM_UI_FLAG_FULLSCREEN|View.SYSTEM_UI_FLAG_HIDE_NAVIGATION|View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY:0);
        ui.palette.bars(getWindow(),full,false);
    }
    void appearance(boolean dark){
        if(ui.palette.dark==dark)return;
        save(Appearance.KEY,dark);
        ui.palette=Appearance.of(dark);
        setTheme(dark?R.style.TingYiDark:R.style.TingYiTheme);
        // No Activity recreation or video surface change during a theme switch.
        v.appearance();
        bars();
    }
    void fullscreen(boolean into){
        if(into&&!inPlayer)return;v.releaseGesture();
        full=into;
        userRotated=false;portraitFull=into&&t!=null&&t.loaded&&t.portrait;
        if(into)rotate(false);
        else orientHome();
        bars();v.fullscreen();
        if(into&&!prefs.getBoolean("gestureHint",false)){
            save("gestureHint",true);v.hint("左右滑动调进度   ·   长按临时 "+fmtRate(holdSpeed()),3300);
        }
    }
    void orientHome(){
        setRequestedOrientation(getResources().getConfiguration().smallestScreenWidthDp>=600?
                ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED:ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
    }
    void rotate(boolean flip){
        if(flip){v.releaseGesture();userRotated=true;portraitFull=!portraitFull;}
        setRequestedOrientation(portraitFull?ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT:
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
        v.controls(true);
    }
    void showHome(){
        cancelScan();remember(false);waiting=false;reading=false;readyToPlay=false;watched=null;ccId++;
        if(full)fullscreen(false);else orientHome();
        v.releaseGesture();dropPlayer();
        clearIndex();inPlayer=false;temporarySoftware=preferHardware=false;activeLine=-1;current=-1;selection=new Selection();cues.clear();
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        v.showHome();v.jobsChanged();
    }
    boolean hasFolder(){return !prefs.getString("tree","").isEmpty();}
    void launchPicker(Intent intent,int code){
        pendingCreate=Intent.ACTION_CREATE_DOCUMENT.equals(intent.getAction())?code:-1;
        try{startActivityForResult(intent,code);}catch(RuntimeException ex){pendingCreate=-1;toast("请启用手机的系统文件选择器");}
    }
    void pickFolder(){
        Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(
            Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION|
            Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION|Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);
        if(hasFolder())i.putExtra(DocumentsContract.EXTRA_INITIAL_URI,Uri.parse(prefs.getString("tree","")));
        launchPicker(i,FOLDER);
    }
    void pick(boolean subtitle){
        if(subtitle)forSubtitle=movie();
        Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        i.setType(subtitle?"*/*":"video/*");
        if(!subtitle)i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE,true);
        launchPicker(i,subtitle?SUB:OPEN);
    }
    void pickBatch(){
        Intent request=new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
                .setType("video/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE,true);
        launchPicker(request,BATCH);
    }
    void prepareBatch(List<Movie> libraryItems,List<Uri> files){
        cancelScan();int token=loadId;
        ArrayList<Movie> snapshot=libraryItems==null?null:new ArrayList<>(libraryItems);
        v.busy.setVisibility(View.VISIBLE);
        scanning=io.submit(()->{
            try{
                List<Movie> items=snapshot==null?lib.collect(files).items:snapshot;
                BatchPicker picker=new BatchPicker(this,items);
                picker.read();
                main.post(()->{
                    if(token!=loadId||idle())return;
                    scanning=null;v.busy.setVisibility(View.GONE);
                    if(items.isEmpty()){toast("请选择可读取的视频文件");return;}
                    picker.show();
                });
            }catch(Exception err){
                main.post(()->{
                    if(token!=loadId||idle())return;
                    scanning=null;v.busy.setVisibility(View.GONE);toast("读取失败，请重新选择视频");
                });
            }
        });
    }
    void queueBatch(List<Movie> movies){
        int added=SubtitleService.enqueue(this,movies,Engine.Options.settings(lib),false);
        if(!inPlayer)v.homeContents();
        watchCurrent();toast(added>0?"已加入 "+added+" 个视频":"这些视频已在任务中");
        menus.jobs();
    }
    void export(){
        if(movie()==null||cues.isEmpty())return;forExport=srt(cues);
        Intent i=new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("application/x-subrip");i.putExtra(Intent.EXTRA_TITLE,movie().sideTitle());launchPicker(i,SAVE);
    }
    @Override protected void onActivityResult(int which,int result,Intent data){
        super.onActivityResult(which,result,data);
        boolean creating=which==pendingCreate;pendingCreate=-1;
        if(result!=RESULT_OK||data==null){forExport=null;forSubtitle=null;return;}
        Uri uri=data.getData();
        // Keep the distinct request codes in one switch so collisions are
        // compiler errors. Only an explicit CREATE result can trigger a write.
        switch(which){
            case MODEL_FILE:models.receive(uri);break;
            case FOLDER:
                if(uri!=null){lib.rememberPermission(uri,data.getFlags());openFolder(uri,false);}
                break;
            case OPEN:readFiles(uris(data));break;
            case BATCH:prepareBatch(null,uris(data));break;
            case SUB:
                if(uri!=null&&forSubtitle!=null){
                    lib.rememberPermission(uri,data.getFlags());linkSubtitle(forSubtitle,uri);
                }
                forSubtitle=null;break;
            case Support.WECHAT:case Support.ALIPAY:
                if(creating&&uri!=null)Support.save(this,which,uri);
                break;
            case SAVE:
                byte[] bytes=forExport;forExport=null;
                if(creating&&uri!=null&&bytes!=null)io.execute(()->{
                    try{lib.export(uri,bytes);message("已导出 SRT 字幕");}
                    catch(Exception ex){message("导出失败，请选择可写位置");}
                });
                break;
        }
    }
    void message(String msg){main.post(()->toast(msg));}
    interface Reader {Selection get()throws Exception;}
    void cancelScan(){
        loadId++;
        if(scanning!=null)scanning.cancel(true);scanning=null;
        v.busy.setVisibility(View.GONE);
    }
    void read(Reader source,String resumeId){
        cancelScan();int token=loadId;
        if(t!=null&&t.playing)t.pause(true);
        v.busy.setVisibility(View.VISIBLE);
        scanning=io.submit(()->{
            try{
                Selection s=source.get();
                main.post(()->{
                    if(token!=loadId||idle())return;
                    scanning=null;v.busy.setVisibility(View.GONE);
                    if(s.tree!=null){
                        prefs.edit().putString("tree",address(s.tree)).putString("folderName",s.title)
                            .putInt("folderCount",s.items.size()).apply();
                        if(!inPlayer)v.homeContents();
                    }
                    if(s.items.isEmpty()){toast(s.tree!=null?"这个文件夹里没有视频，可在设置中包含子文件夹":"请选择可读的视频文件");return;}
                    int start=0;
                    if(!resumeId.isEmpty())for(int k=0;k<s.items.size();k++)if(s.items.get(k).id.equals(resumeId)){start=k;break;}
                    if(s.warning||s.skipped>0)toast("已跳过空文件或无权访问的内容");
                    remember(false);current=-1;selection=s;inPlayer=true;v.showPlayer();select(start,true);
                });
            }catch(Exception ex){
                main.post(()->{
                    if(token!=loadId||idle())return;
                    scanning=null;v.busy.setVisibility(View.GONE);
                    toast("无法读取，请重新选择视频或文件夹");
                });
            }
        });
    }
    void readFiles(List<Uri> files){if(!files.isEmpty())read(()->lib.collect(files),"");else toast("请从手机文件管理器选择视频");}
    void openFolder(Uri input,boolean resume){
        if(input==null&&!hasFolder()){pickFolder();return;}
        Uri tree=input==null?Uri.parse(prefs.getString("tree","")):input;
        read(()->lib.scan(tree,prefs.getBoolean("recursive",false)),resume?prefs.getString("folderLast",""):"");
    }
    void sample(){
        read(()->{Selection s=new Selection();s.title="体验样片";s.items.add(lib.sample());return s;},"");
    }
    void lastMovie(){
        if(prefs.getBoolean("lastDemo",false)){sample();return;}
        String id=prefs.getString("lastId",""),source=prefs.getString("lastTree","");
        if(!source.isEmpty()&&source.equals(prefs.getString("tree",""))){read(()->lib.scan(Uri.parse(source),prefs.getBoolean("recursive",false)),id);return;}
        String who=prefs.getString("lastVideo","");
        if(!who.isEmpty())read(()->lib.collect(Collections.singletonList(Uri.parse(who))),id);
        else if(hasFolder())openFolder(null,true);else v.homeContents();
    }
    void remember(boolean ended){
        Movie m=movie();
        if(m==null||t==null||!t.loaded||(!t.started&&!ended))return;
        long l=t.duration(),p=t.time();
        long point=(ended||t.ended||p<2000||(l>0&&p>l-2200))?0:p;
        prefs.edit().putLong(lib.positionKey(m),point).putLong("lastPosition",point).apply();
        lastSaved=SystemClock.elapsedRealtime();
    }
    void select(int index,boolean canResume){
        if(index<0||index>=selection.items.size())return;
        v.releaseGesture();v.scrub.forget();remember(false);
        if(t!=null&&t.keyFramesOnly)dropPlayer();
        else if(t!=null)t.stop();
        clearIndex();current=index;temporarySoftware=preferHardware=false;userRotated=false;Movie m=movie();
        audioIndex=0;waiting=false;watched=null;activeLine=-1;
        origin="";track=-2;ccOn=prefs.getBoolean("showCC",true);
        delay=prefs.getLong("delay."+m.id,0);
        cues=new ArrayList<>();reading=true;readyToPlay=true;
        startPos=canResume&&prefs.getBoolean("resume",true)?prefs.getLong(lib.positionKey(m),0):0;
        SharedPreferences.Editor edit=prefs.edit().putString("lastTitle",m.name).putString("lastId",m.id)
            .putString("lastVideo",address(m.uri)).putBoolean("lastDemo",m.demo)
            .putLong("lastPosition",startPos).putString("lastTree",address(selection.tree));
        if(selection.tree!=null)edit.putString("folderLast",m.id);
        edit.apply();
        v.onSelect();updatePlay();int tag=++ccId;
        if(TsRemux.candidate(m))v.waitNote.setText("准备播放和跳转…");
        io.execute(()->{
            Loaded data=lib.load(m);
            ParcelFileDescriptor indexFd=TsRemux.prepare(lib,m,()->tag!=ccId||Thread.currentThread().isInterrupted());
            // Use Activity's handler so onDestroy's cancellation of UI ticks never discards a pending descriptor.
            runOnUiThread(()->{
                if(idle()||tag!=ccId||movie()!=m){TsRemux.close(indexFd);return;}
                tsFd=indexFd;reading=false;setCues(data);
                Job existing=SubtitleService.lookup(m);
                if(existing!=null&&existing.busy())watched=existing;
                else if(!data.has()&&existing!=null&&existing.status==SubtitleService.DONE&&lib.hasLocal(m)){
                    // The job finished between this selection's disk read and the UI callback.
                    refreshCues(m,true);return;
                }
                boolean automatic=prefs.getBoolean("auto",true)&&!prefs.getBoolean("skip."+m.id,false);
                if(!data.has()&&automatic&&watched==null&&existing==null){
                    SubtitleService.enqueue(this,Collections.singletonList(m),Engine.Options.settings(lib),true);
                    watched=SubtitleService.lookup(m);
                }
                if(!data.has()&&watched!=null&&watched.busy()&&prefs.getBoolean("wait",true)
                        &&!(SubtitleService.hold&&watched.status==SubtitleService.WAITING))waiting=true;
                if(waiting){v.controls(true);v.updateInfo();updatePlay();}
                else if(readyToPlay)playNow(startPos);
                if(!data.note.isEmpty())toast(data.note);
            });
        });
    }
    void setCues(Loaded data){
        cues=data.cues;origin=data.source;activeLine=-1;track=-2;
        syncCC();v.updateInfo();v.rowsChanged();
    }
    void refreshCues(Movie m,boolean start){
        if(m!=movie())return;
        int token=++ccId;
        io.execute(()->{
            Loaded data=lib.load(m);
            main.post(()->{
                if(idle()||movie()!=m||token!=ccId)return;
                if(data.has())ccOn=prefs.getBoolean("showCC",true);
                setCues(data);
                if(start&&readyToPlay)playNow(startPos);
            });
        });
    }
    void linkSubtitle(Movie m,Uri uri){
        io.execute(()->{
            try{
                ArrayList<Cue> cc=lib.external(uri);
                if(!cc.isEmpty())save("link."+m.id,uri.toString());
                main.post(()->{
                    if(m!=movie()||idle())return;
                    Job pending=SubtitleService.lookup(m);
                    if(pending!=null&&(pending.busy()||pending.needsModel()))SubtitleService.cancel(pending);
                    watched=null;waiting=false;ccOn=true;save("showCC",true);Loaded d=new Loaded();
                    d.cues=cc;d.source="手动字幕";++ccId;reading=false;setCues(d);
                    if(readyToPlay)playNow(startPos);
                    toast("已载入 "+cc.size()+" 条字幕");
                });
            }catch(Exception ex){message("未读到有效字幕，请选择 SRT、VTT、ASS 或 SSA");}
        });
    }
    void edit(Movie m,ArrayList<Cue> copy,boolean restore){
        // A delayed translation must never replace a newly edited subtitle.
        Job pending=SubtitleService.lookup(m);
        if(pending!=null&&pending.needsModel())SubtitleService.cancel(pending);
        io.execute(()->{
            try{
                if(restore)lib.restore(m);else lib.save(m,copy,false);
                main.post(()->{
                    if(idle())return;
                    if(m==movie())refreshCues(m,false);
                    toast(restore?"已恢复上次字幕":"已保存修改，可另行导出");
                });
            }catch(Exception ex){message("保存失败，原字幕已保留");}
        });
    }
    void generate(Engine.Options opt){
        Movie m=movie();if(m==null)return;
        save("skip."+m.id,false);save("showCC",true);
        int n=SubtitleService.enqueue(this,Collections.singletonList(m),opt,true);
        watchCurrent();toast(n==0?"已在生成队列中":"字幕生成已开始");
    }
    void watchCurrent(){
        Job j=SubtitleService.lookup(movie());
        if(j!=null&&j.busy())watched=j;
        v.updateInfo();v.rowsChanged();v.jobsChanged();
    }
    void checkJobs(){
        Job j=SubtitleService.lookup(movie());
        if(!reading&&watched==null&&j!=null&&j.busy())watched=j;
        if(watched!=null){
            Job w=watched;
            if(waiting&&SubtitleService.hold&&w.status==SubtitleService.WAITING){
                waiting=false;
                if(readyToPlay)playNow(startPos);
            }
            if(!w.busy()){
                watched=null;boolean start=waiting;waiting=false;
                if(w.status==SubtitleService.DONE){
                    // A rescan gives the current document a new Movie object. Match its stable key.
                    Movie currentMovie=movie();
                    if(currentMovie!=null&&w.movie.id.equals(currentMovie.id))refreshCues(currentMovie,start);
                    toast(w.note);
                }else{
                    if(w.status!=SubtitleService.CANCELLED&&!w.needsModel())toast(w.note);
                    if(start&&readyToPlay)playNow(startPos);
                }
                v.rowsChanged();updatePlay();
            }
        }
        models.pulse();
        if(inPlayer)v.updateInfo();v.jobsChanged();
    }
    void syncCC(){
        if(t==null)return;
        t.subtitles(ccOn,!cues.isEmpty()&&track==-2,track,delay);
        v.drawCC(t.time(),true);
    }
    void shift(long value){
        Movie m=movie();if(m==null)return;
        delay=Math.max(-60000,Math.min(60000,value));
        prefs.edit().putLong("delay."+m.id,delay).apply();syncCC();
    }
    void setRate(float f){
        if(t!=null){
            if(t.keyFramesOnly&&visible&&!idle()&&canRecover()){
                long at=t.time();t.rate=f;
                reopenVideo(false,at,false);
                if(t!=null)t.repeatJump=true;
            }else t.speed(f);
        }
        prefs.edit().putFloat("rate",f).apply();v.updateSpeed();v.hint(fmtRate(f)+" 倍速",900);v.hideLater();
    }
    boolean canRecover(){
        return inPlayer&&movie()!=null&&t!=null&&t.loaded&&!t.ended&&!reading&&!waiting;
    }
    void dropPlayer(){
        if(t==null)return;
        v.releaseGesture();v.scrub.forget();
        Transport old=t;t=null;
        old.release();
        v.freshVideo();
    }
    // No new selection, file scan or subtitle job. Keep the current document,
    // queue, local captions, active tracks, CC offset, playback rate and pause state.
    boolean software(){return temporarySoftware||prefs.getBoolean("soft",false);}
    void recoverPicture(boolean manual){
        if(visible&&!idle()&&canRecover())reopenVideo(manual,t.time(),false);
    }
    boolean switchSeekDecoder(Transport source,long at,boolean resumeAfter){
        if(t!=source||!visible||idle()||dragging||!canRecover()||software()||preferHardware)return false;
        // A new selection uses the saved decoder preference again. Turning
        // compatibility off manually disables this fallback for this playback.
        temporarySoftware=true;
        reopenVideo(false,at,resumeAfter);
        return true;
    }
    boolean useKeyFrames(Transport source,long at){
        if(t!=source||!visible||idle()||dragging||!canRecover()||!software()||
                preferHardware||t.keyFramesOnly||t.paused||t.rate<2f)return false;
        reopenVideo(false,at,true,true);
        if(t!=null){
            t.repeatJump=true;
            v.hint("高清倍速跟不上，暂用关键帧快看。调低倍速可恢复。",3600);
        }
        return true;
    }
    boolean retargetInput(Transport source,long at,boolean resumeAfter){
        if(t!=source||!visible||idle()||dragging||!canRecover())return false;
        reopenVideo(false,at,resumeAfter);
        if(t!=null)t.repeatJump=true;
        return true;
    }
    boolean restartHighRate(Transport source,long at,boolean resumeAfter){
        if(t!=source||!visible||idle()||dragging||!canRecover()||!software()||preferHardware)return false;
        // The old input can have many full-resolution reference frames queued.
        // Recreate video output and input together, retaining all other state.
        reopenVideo(false,at,resumeAfter);
        if(t!=null)t.repeatJump=true;
        return true;
    }
    private void reopenVideo(boolean manual,long at,boolean resumeAfter){
        reopenVideo(manual,at,resumeAfter,false);
    }
    private void reopenVideo(boolean manual,long at,boolean resumeAfter,boolean keys){
        Movie m=movie();
        long length=t.transferableLength();
        int audio=t.restoreAudio>=0?t.restoreAudio:t.player.getAudioTrack();
        boolean paused=!resumeAfter&&(t.paused||t.pauseOnStart), text=t.textRenderer;
        float rate=t.rate;
        dropPlayer();
        startPos=at;
        try{
            t=new Transport(this,v.video,text,keys);
            t.rate=rate;
            t.open(m,at,paused);t.restoreAudio=audio;t.keepStart=true;
            t.keepTimeline(length,at);
            v.updateSpeed();v.drawCC(at,true);
            if(manual)v.hint("正在恢复画面",1600);
        }catch(Exception|LinkageError ex){
            dropPlayer();onPlayerError();
        }
    }
    void playNow(long pos){
        Movie m=movie();if(m==null)return;
        waiting=false;startPos=pos;
        if(!visible){readyToPlay=true;return;}
        readyToPlay=false;v.updateInfo();
        if(t!=null&&t.keyFramesOnly)dropPlayer();
        try{
            if(t==null){
                t=new Transport(this,v.video);
                t.rate=prefs.getFloat("rate",1f);
            }
            t.open(m,Math.max(0,pos));v.updateSpeed();v.drawCC(pos,true);
        }catch(Exception|LinkageError ex){
            if(t!=null)t.stop();onPlayerError();
        }
    }
    // Only selecting an actual embedded track needs the native font renderer. The
    // Android overlay stays available before and after switching, with the same delay.
    void enableEmbeddedText(Transport previous){
        Movie m=movie();
        if(idle()||!visible||!inPlayer||m==null||waiting||reading||previous!=t)return;
        long at=previous.time();
        boolean paused=previous.paused;
        int audio=previous.player.getAudioTrack();
        v.releaseGesture();
        dropPlayer();
        try{
            t=new Transport(this,v.video,true);
            t.rate=previous.rate;
            t.open(m,at,paused);t.restoreAudio=audio;
            v.updateSpeed();v.hint("正在载入内置字幕",2300);
        }catch(Exception|LinkageError ex){
            dropPlayer();
            track=-2;ccOn=!cues.isEmpty();
            playNow(at);
            if(t!=null&&t.loaded){t.pauseOnStart=paused;t.restoreAudio=audio;}
            toast("内置字幕暂时无法载入，可从 CC 导入字幕");
        }
    }
    void toggle(){
        if(movie()==null||reading)return;
        v.controls(true);
        if(waiting||t==null||!t.loaded){playNow(startPos);return;}
        t.toggle();v.hideLater();
    }
    void jump(long delta){
        if(t==null||!t.loaded){toggle();return;}
        long ms=seek(t.time(),delta,t.duration());
        t.seek(ms);v.hint((delta<0?"−10 秒":"＋10 秒")+"   "+clock(ms),1000);v.hideLater();v.drawCC(ms,true);
    }
    void go(long ms){
        if(t==null||!t.loaded){playNow(Math.max(0,ms));return;}
        t.seek(Math.max(0,ms));if(!t.playing&&!t.ended)t.resume();
    }
    void step(int dir){
        int n=selection.items.size();
        int index=dir==1?next(current,n,mode(),false):current-1;
        if(dir<0&&index<0&&mode()==1)index=n-1;
        if(index<0){toast(dir<0?"已经是第一条":"已经是最后一条");return;}
        select(index,false);
    }
    void updatePlay(){
        boolean playing=t!=null&&t.loaded&&!t.paused&&!t.ended;
        if(playing||waiting)getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if(v!=null)v.updatePlay(playing);
    }
    void onPlaying(){
        v.updateInfo();
        if(full)v.hideLater();
        if(startPos>=2000&&t!=null&&!t.repeatJump)v.hint((temporarySoftware?"已切换兼容解码  ·  ":"已续播到 ")+clock(startPos),1600);
    }
    void onEnded(){
        v.scrub.interrupt();remember(true);updatePlay();
        if(!visible||movie()==null)return;
        int dst=next(current,selection.items.size(),mode(),true);
        if(dst<0||mode()==3){
            if(dst<0&&mode()==0&&selection.tree!=null)prefs.edit().remove("folderLast").apply();
            v.controls(true);v.hint(mode()==3?"播放完毕":"列表已播完",2300);return;
        }
        if(dst==current){playNow(0);return;}
        select(dst,false);
    }
    void onPlayerError(){
        v.scrub.interrupt();
        if(tsFd!=null){
            // Retry the original stream exactly once and outside the libVLC callback.
            ParcelFileDescriptor failed=tsFd;
            main.post(()->{
                if(tsFd!=failed||idle())return;
                clearIndex();playNow(startPos);
            });
            return;
        }
        updatePlay();v.controls(true);v.hint("打开失败，试试兼容解码或重新选择文件",3600);
    }
    final Runnable tick=new Runnable(){
        public void run(){
            if(!visible||idle())return;
            long now=SystemClock.elapsedRealtime();
            if(now-lastJobTick>390){lastJobTick=now;checkJobs();}
            if(inPlayer&&t!=null&&t.loaded&&!dragging)t.checkDisplay(now);
            if(inPlayer&&t!=null&&t.loaded&&!dragging){
                long p=t.time();v.progress(p,t.duration());v.drawCC(p,false);
                if(now-lastSaved>4300&&t.playing)remember(false);
            }
            main.postDelayed(this,inPlayer&&t!=null&&t.playing?94:350);
        }
    };
}
