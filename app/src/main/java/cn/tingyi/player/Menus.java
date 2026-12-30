package cn.tingyi.player;
import android.content.*;
import android.graphics.*;
import cn.tingyi.player.Library.Movie;
import android.net.Uri;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.IntConsumer;
import org.videolan.libvlc.MediaPlayer;
import static cn.tingyi.player.Ui.*;
import static cn.tingyi.player.Library.*;
import static cn.tingyi.player.Captions.*;
import static cn.tingyi.player.SubtitleService.Job;

final class Menus {
    final MainActivity a;final SharedPreferences p;final Ui u;
    static final String[] MODES={"顺序播放","列表循环","单条循环","播完暂停"};
    static final String[] SORT={"文件名正序","文件名倒序","最近修改在前"};
    static final String[] WORKERS={"自动 · 最多 2 个","一次 1 个","同时 2 个"};
    static final String[] SIZE={"小号","标准","大号","特大"};
    Menus(MainActivity activity){a=activity;p=a.prefs;u=a.ui;}
    void pick(String name,String note,String[] values,int current,IntConsumer run){
        Ui.Sheet s=u.sheet(name,note);
        for(int k=0;k<values.length;k++){int n=k;s.choice(values[k],current==k,()->run.accept(n));}
        s.show();
    }
    String get(String key,String[] labels){return labels[p.getInt(key,0)];}
    void option(String key,String title,String[] names,String note,Runnable after){
        pick(title,note,names,p.getInt(key,0),idx->{a.save(key,idx);if(!a.inPlayer)a.v.homeContents();if(after!=null)after.run();});
    }
    void speed(){speedSheet(false);}
    void speedSheet(boolean hold){
        Ui.Sheet s=u.sheet("倍速设置",null);
        drawSpeeds(s,hold);s.show();
    }
    void drawSpeeds(Ui.Sheet s,boolean hold){
        s.body.removeAllViews();
        float normal=p.getFloat("rate",1f),temporary=a.holdSpeed();
        LinearLayout tabs=u.row();
        for(int i=0;i<2;++i){
            boolean target=i==1,selected=target==hold;
            String label=target?"长按倍速":"播放倍速";
            TextView tab=u.textAction(label,selected?u.palette.accent:u.palette.secondary,selected?u.palette.selected:0,12,15,
                    ()->{if(!selected)drawSpeeds(s,target);});
            tab.setSelected(selected);
            if(target)u.gap(tabs,8);
            u.add(tabs,tab,0,44,1);
        }
        u.fill(s.body,tabs);
        String note=hold?"长按画面用 "+fmtRate(temporary)+"，松手恢复 "+fmtRate(normal)+"。横竖屏都可用。":
                a.t!=null&&a.t.keyFramesOnly?"调低倍速或重新选择速度可恢复连续画面。":
                "当前播放 "+fmtRate(normal)+"，按住画面时临时切到 "+fmtRate(temporary)+"。";
        u.fill(s.body,u.pad(u.label(note,13,u.palette.secondary,false),3,10,3,1));
        float selected=hold?temporary:normal;
        for(int i=0;i<RATES.length;i+=3){
            LinearLayout row=u.row();
            for(int k=i;k<i+3;k++){
                if(k>i)u.gap(row,9);
                if(k>=RATES.length){u.flex(row);continue;}
                float rate=RATES[k];boolean on=rate==selected;
                TextView t=u.textAction(fmtRate(rate),on?u.palette.onAccent:u.palette.text,on?u.palette.accent:u.palette.tile,12,16,()->{
                    s.close();if(hold)a.setHoldSpeed(rate);else a.setRate(rate);
                });
                t.setSelected(on);u.add(row,t,0,48,1);
            }
            u.gap(s.body,9);u.fill(s.body,row);
        }
    }
    void mode(){
        option("mode","播放方式",MODES,"顺序播放会自动接着播下一条，最后一条播完后停止。",null);
    }
    void playlist(){
        Selection selection=a.selection;
        Ui.Sheet s=u.sheet(selection.title,"共 "+selection.items.size()+" 个视频  ·  正在播放第 "+(a.current+1)+" 条");
        s.action("order","播放方式",MODES[a.mode()],this::mode)
         .action("list","排序",get("sort",SORT),()->option("sort","排列顺序",SORT,"正序时第 2 集排在第 10 集之前。",()->{
             Movie m=a.movie();a.lib.sort(a.selection.items,p.getInt("sort",0));a.current=a.selection.items.indexOf(m);
             a.v.page(false);
         }));
        if(selection.items.size()>1){
            s.action("play","从第一条播放",null,()->a.select(0,false));
            s.action("star","批量生成字幕","可多选，默认只选缺字幕的视频",()->a.prepareBatch(selection.items,null));
        }
        if(selection.tree!=null)s.action("refresh","重新扫描文件夹",p.getBoolean("recursive",false)?"包括子文件夹":"只扫描当前层",()->a.openFolder(null,true));
        s.action("folder",a.hasFolder()?"更换常用文件夹":"选择常用文件夹",null,a::pickFolder)
         .action("film","打开其他视频",null,()->a.pick(false)).show();
    }
    void movie(int pos){
        Movie m=a.selection.items.get(pos);
        Ui.Sheet s=u.sheet(m.name,m.subfolder);
        s.action("play","从头播放",null,()->a.select(pos,false));
        if(pos==a.current)s.action("cc","字幕设置",null,this::subtitles);
        Job job=SubtitleService.lookup(m);
        if(job!=null&&job.needsModel())s.action("download","选择模型",job.note,()->a.models.offer(job));
        else if(job!=null&&job.busy())s.action("list","查看任务",job.note,this::jobs);
        else if(!a.lib.available(m))s.action("star","开始生成字幕",get("output",OUTPUT),()->{
            SubtitleService.enqueue(a,Collections.singletonList(m),Engine.Options.settings(a.lib),false);a.v.jobsChanged();a.toast("已加入字幕队列");
        });
        s.toggle("跳过自动生成","适合没有对白的视频，仅对这一条生效",p.getBoolean("skip."+m.id,false),val->{
            a.save("skip."+m.id,val);
            if(val&&job!=null&&job.needsModel()){SubtitleService.cancel(job);a.watchCurrent();}
        });
        s.show();
    }
    void workers(Runnable back){
        Ui.Sheet s=u.sheet("同时生成","内存不足、手机过热或开启省电模式时，会自动改为逐个生成。已开始的任务会继续。");
        String[] detail={"根据可用内存和处理器自动安排","边看边生成时，给播放留更多资源","优先并行处理两个视频，其余排队"};
        for(int i=0;i<WORKERS.length;i++){
            int n=i;
            s.item("order",WORKERS[i],detail[i],p.getInt("workers",0)==i,()->{
                a.save("workers",n);SubtitleService.recheck(a);back.run();
            });
        }
        s.show();
    }
    String route(){
        switch(Online.choice(p)){
            case Online.INDEX:return "国内直连 · B站 35B";
            case Online.GOOGLE:return "Google 翻译 · 失败转本地";
            case Online.AUTO:return "自动切换 · 优先 B站 35B";
            default:return "仅本地 · Hy-MT2";
        }
    }
    void chooseRoute(Runnable next,boolean first){
        int current=Online.choice(p);
        Ui.Sheet s=u.sheet("外语字幕怎么翻译？","语音在手机识别。联网只发送待译文字和语言，不上传音视频和文件名。");
        IntConsumer pick=id->{
            Online.select(p,id);
            if(!a.idle()&&!a.inPlayer)a.v.homeContents();
            if(!first)next.run();
        };
        s.item("wave","国内直连","默认 · 哔哩哔哩 Index-Translate 35B，免密钥。不可用时优先使用已下载的离线模型。",current==Online.INDEX,()->pick.accept(Online.INDEX));
        s.item("order","自动切换","先用 B 站，缺失部分依次尝试 Google 和已下载的离线模型。",current==Online.AUTO,()->pick.accept(Online.AUTO));
        s.item("audio","Google 翻译","只发给 Google 翻译，失败时尝试已下载的离线模型。",current==Online.GOOGLE,()->pick.accept(Online.GOOGLE));
        s.item("cc","仅本地","语音识别和翻译都在手机上完成。首次使用需准备对应的模型。",current==Online.LOCAL,()->pick.accept(Online.LOCAL));
        s.header("测试连接");
        LinearLayout row=u.row();
        TextView result=u.pad(u.label("测试只发送内置日语例句，不读取你的视频，也不更改翻译方式。",12,u.palette.secondary,false),4,9,4,12);
        result.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        TextView[] buttons=new TextView[2];
        Thread[] thread=new Thread[1];
        IntConsumer test=id->{
            if(thread[0]!=null)return;
            for(TextView button:buttons){button.setEnabled(false);button.setAlpha(.6f);}
            result.setText(a.getString(R.string.probe_in_progress,Online.service(id)));
            thread[0]=new Thread(()->{
                String note=Online.connected(a.getApplicationContext())?Online.probe(id):"未连接网络，可使用本地翻译。";
                a.root.post(()->{
                    if(a.idle()||!s.dialog.isShowing())return;
                    thread[0]=null;
                    result.setText(note);
                    for(TextView button:buttons){button.setEnabled(true);button.setAlpha(1);}
                });
            },"TingYi-probe");
            thread[0].start();
        };
        buttons[0]=u.textAction("测试 B站 35B",u.palette.text,u.palette.tile,11,13,()->test.accept(Online.INDEX));
        buttons[1]=u.textAction("测试 Google",u.palette.text,u.palette.tile,11,13,()->test.accept(Online.GOOGLE));
        u.add(row,buttons[0],0,WRAP,1);u.gap(row,8);u.add(row,buttons[1],0,WRAP,1);
        u.fill(s.body,row);u.fill(s.body,result);
        u.rule(s.body);u.fill(s.body,u.pad(u.label("点选即保存。已有字幕请点「重新生成」。",12,u.palette.secondary,false),4,11,4,5));
        s.dialog.setOnDismissListener(d->{
            if(thread[0]!=null)thread[0].interrupt();
            if(first)a.root.post(()->{if(!a.idle())next.run();});
        });
        s.show();
    }
    void generate(){generate(0);}
    void generate(int method){
        Movie m=a.movie();if(m==null)return;
        Job j=SubtitleService.lookup(m);if(j!=null&&j.busy()){jobs();return;}
        String desc=a.cues.isEmpty()?"语音在手机识别，可选择翻译方式。":"生成成功后使用新字幕，原视频和已有的外部字幕会保留。";
        Ui.Sheet s=u.sheet("生成字幕",desc);
        final Runnable again=()->generate(method);
        s.action("wave","来源",SOURCE[method],()->{
            Ui.Sheet chooser=u.sheet("字幕来源","根据视频内容选择一种方式。");
            String[] info={"自动听取对白，优先读取可用的内置中文","嘈杂或轻声对白，可配合指定语言","读取画面下方清晰的中英文硬字幕","翻译当前字幕，或读取可提取的内置文字轨"};
            for(int i=0;i<SOURCE.length;i++){int k=i;chooser.item(new String[]{"wave","audio","film","cc"}[i],SOURCE[i],info[i],i==method,()->generate(k));}
            chooser.show();
        });
        if(method!=Engine.SCREEN)s.action("audio",method==Engine.TEXT?"字幕原语言":"视频语言",get("lang",NAMES),()->language(again));
        s.action("cc","生成内容",get("output",OUTPUT),()->output(again));
        if(p.getInt("output",0)!=2)s.action("wave","翻译方式",route(),()->chooseRoute(again,false));
        if(method==Engine.STANDARD)s.toggle("快速识别","更省资源，复杂对白准确度可能下降",p.getBoolean("light",false),val->a.save("light",val));
        if(method==Engine.TEXT&&p.getInt("output",0)==2)s.info("要翻译成中文，请把生成内容改为简体中文或中外双语。");
        if(method==Engine.CAREFUL)s.info("细听会使用较大的模型，处理时间更长。");
        if(a.audioIndex>0&&method<=1)s.info("将识别所选的第 "+(a.audioIndex+1)+" 条音轨。");
        s.buttonRow("star","开始生成",()->{
            if(a.movie()!=m)return;
            Engine.Options opt=Engine.Options.settings(a.lib);
            a.generate(new Engine.Options(opt.language,opt.output,method,opt.small,a.audioIndex,opt.route));
        }).show();
    }
    void language(Runnable next){option("lang","原语言",NAMES,"自动识别出错时，手动选定对白语言再生成。粤语会按中文识别。",next);}
    void output(Runnable next){option("output","生成内容",OUTPUT,"选择后也会用于下次自动生成。",next);}
    void subtitles(){
        Movie m=a.movie();if(m==null)return;
        Ui.Sheet s=u.sheet("字幕",a.cues.isEmpty()?m.name:a.origin+"  ·  "+a.cues.size()+" 条，点字幕可跳转，长按可修改。");
        s.toggle("显示字幕",null,a.ccOn,val->{a.ccOn=val;a.save("showCC",val);a.syncCC();a.v.updateInfo();});
        s.action("star",a.watched!=null?"查看生成任务":a.cues.isEmpty()?"生成字幕":"重新生成或翻译字幕",null,this::generate);
        s.action("folder","导入字幕","SRT、VTT、ASS、SSA",()->a.pick(true));
        if(!a.cues.isEmpty()){
            if(!Captions.chinese(guess(a.cues.get(0).text))&&a.watched==null){
                s.action("wave","把当前字幕翻成中文","沿用原有时间轴",()->{
                    if(a.movie()!=m)return;
                    a.generate(new Engine.Options("auto",0,Engine.TEXT,false,0,Online.choice(p)));
                });
            }
            s.action("list","查看与修改字幕","点一句跳转，长按编辑",()->{if(a.full)a.fullscreen(false);a.v.page(true);});
            s.action("export","导出 SRT",m.sideTitle(),a::export);
        }
        s.action("sliders","字幕样式与时间",SIZE[p.getInt("ccSize",1)]+"  ·  "+delay(),this::style);
        if(!a.cues.isEmpty()||m.side!=null||a.lib.hasLocal(m)){
            s.header("字幕轨道");
            if(!a.cues.isEmpty())s.item("cc",a.origin,null,a.track==-2&&a.ccOn,()->choose(-2));
            if(m.side!=null&&!"同名字幕".equals(a.origin))s.action("film","使用同名字幕",m.sideName,()->a.linkSubtitle(m,m.side));
            if(p.contains("link."+m.id)&&a.lib.hasLocal(m))s.action("history","改用本机字幕",null,()->{
                p.edit().remove("link."+m.id).apply();a.refreshCues(m,false);
            });
        }
        if(a.t!=null&&a.t.loaded){
            MediaPlayer.TrackDescription[] tracks=a.t.player.getSpuTracks();
            if(tracks!=null)for(MediaPlayer.TrackDescription t:tracks)if(t.id>=0){
                s.item("cc","内置  ·  "+t.name,null,a.t.embedded==t.id,()->choose(t.id));
            }
        }
        if(a.lib.prior(m).isFile())s.action("history","恢复上一版本机字幕","同时保存当前版本",()->a.edit(m,null,true));
        s.show();
    }
    void choose(int id){a.track=id;a.ccOn=true;a.save("showCC",true);a.syncCC();a.v.updateInfo();}
    String delay(){
        if(a.delay==0)return "时间同步";
        return (a.delay<0?"提前 ":"延后 ")+String.format(Locale.ROOT,"%.1f 秒",Math.abs(a.delay)/1000f);
    }
    void style(){
        Ui.Sheet s=u.sheet("字幕样式",null);
        s.action("cc","字号",SIZE[p.getInt("ccSize",1)],()->pick("字幕字号",null,SIZE,p.getInt("ccSize",1),n->{
            a.save("ccSize",n);a.v.style();
        }));
        s.toggle("浅黄文字","关闭后使用白色",p.getBoolean("ccGold",false),val->{a.save("ccGold",val);a.v.style();})
         .toggle("深色底衬",null,p.getBoolean("ccBg",true),val->{a.save("ccBg",val);a.v.style();})
         .toggle("上移字幕","避开视频底部的文字",p.getBoolean("ccUp",false),val->{a.save("ccUp",val);a.v.style();});
        if(a.movie()!=null){
            s.header("当前视频的字幕时间");
            TextView value=u.add(s.body,u.center(delay(),15,u.palette.text,true),MATCH,37);
            LinearLayout controls=u.add(s.body,u.row(),MATCH,52);
            for(int k=-1;k<=1;k++){
                final int dir=k;
                if(k>-1)u.gap(controls,6);
                u.add(controls,u.textAction(new String[]{"提前 0.5 秒","重置","延后 0.5 秒"}[k+1],u.palette.accent,u.palette.selected,10,13,()->{
                    a.shift(dir==0?0:a.delay+dir*500L);value.setText(delay());
                }),0,44,k==0?.72f:1.12f);
            }
        }
        s.info("样式适用于导入和生成的文字字幕。视频自带字幕沿用原有样式。").show();
    }
    void edit(int pos){
        Movie m=a.movie();if(m==null||pos>=a.cues.size())return;
        Job job=SubtitleService.lookup(m);if(job!=null&&job.busy()){a.toast("请等当前字幕生成完成再修改");return;}
        if(a.t!=null&&a.t.playing)a.t.pause(true);
        Cue item=a.cues.get(pos);ArrayList<Cue> copy=new ArrayList<>(a.cues);
        Ui.Sheet s=u.sheet("修改第 "+(pos+1)+" 条",stamp(item.a)+"  —  "+stamp(item.b));
        EditText editor=new EditText(a);editor.setBackgroundTintList(android.content.res.ColorStateList.valueOf(u.palette.accent));editor.setHighlightColor(u.palette.dark?0x8068e7c1:0x55007964);editor.setTextColor(u.palette.text);editor.setTextSize(16);editor.setText(item.text);editor.setMinLines(2);
        editor.setMaxLines(7);editor.setSelection(item.text.length());editor.setContentDescription("修改字幕文字");
        u.fill(s.body,editor);s.buttonRow("check","保存",()->{
            String updated=clean(editor.getText().toString());
            if(updated.isEmpty()){a.toast("字幕不能为空，已保留原句");return;}
            copy.set(pos,item.with(updated));a.edit(m,copy,false);
        }).show();
    }
    void audio(){
        if(a.t==null||!a.t.loaded)return;
        MediaPlayer.TrackDescription[] tracks=a.t.player.getAudioTracks();
        if(tracks==null)return;
        Ui.Sheet s=u.sheet("音轨","所选音轨会用于本次播放和手动识别对白。");int idx=0;
        for(MediaPlayer.TrackDescription t:tracks){
            if(t.id<0)continue;int n=idx++;
            s.item("audio",t.name,null,a.t.player.getAudioTrack()==t.id,()->{
                if(a.t.player.setAudioTrack(t.id))a.audioIndex=n;else a.toast("切换音轨失败");
            });
        }
        if(idx==0)s.info("未发现可切换的音轨");s.show();
    }
    void jobs(){jobs(0);}
    void jobs(int page){
        ArrayList<Job> jobs=SubtitleService.all();
        Ui.Sheet s=u.sheet("字幕任务",jobs.isEmpty()?"打开一条没有字幕的视频，就可以自动生成。":null);
        int n=SubtitleService.size(),missing=SubtitleService.missing();
        TextView summary=u.fill(s.body,u.pad(u.label("",14,u.palette.accent,true),6,4,6,10));
        if(jobs.isEmpty())summary.setVisibility(View.GONE);
        if(missing>0){
            ArrayList<Job> blocked=SubtitleService.deferred();
            if(!blocked.isEmpty()){
                Job first=blocked.get(0);
                s.action("download","选择模型  ·  "+missing+" 个任务等待中","模型就绪后自动继续，可先播放视频",()->a.models.offer(first));
            }
        }
        if(n>0){
            s.action("order","同时生成",get("workers",WORKERS),()->workers(this::jobs));
            s.action(SubtitleService.hold?"play":"pause",SubtitleService.hold?"继续队列":"暂停队列",SubtitleService.hold?"继续等待中的任务":"已开始的视频会继续生成",()->{
                SubtitleService.togglePause(a);jobs();
            });
        }
        if(Build.VERSION.SDK_INT>=33&&a.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED)
            s.action("list","在通知栏显示进度","可选，仅在生成期间显示",()->a.requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS},24));
        s.action("star","批量生成字幕","从手机选择多个视频",a::pickBatch);
        if(a.inPlayer&&a.selection.items.size()>1)s.action("list","从播放列表选择",null,()->a.prepareBatch(a.selection.items,null));
        jobs.sort((x,y)->Integer.compare(order(x),order(y)));
        ArrayList<Job> shown=new ArrayList<>();ArrayList<TextView> labels=new ArrayList<>();
        int start=Math.min(Math.max(0,(jobs.size()-1)/40),page)*40;
        if(start>0)s.action("list","上一页",null,()->jobs(page-1));
        for(Job job:jobs.subList(start,Math.min(start+40,jobs.size()))){
            LinearLayout box=u.pad(u.col(),8,10,8,10);u.fill(box,u.line(job.movie.name,15,u.palette.text,true));u.gap(box,6);
            TextView note=u.fill(box,u.label(job.note,13,u.palette.secondary,false));
            shown.add(job);labels.add(note);
            u.fill(s.body,u.tap(box,job.movie.name+"，"+job.note,()->{s.close();jobDetail(job);},0,11));
        }
        if(start+40<jobs.size())s.action("list","下一页","共 "+jobs.size()+" 个视频",()->jobs(page+1));
        if(jobs.size()>n+missing)s.action("check","清理已结束记录","保留已生成的字幕",()->{SubtitleService.prune();jobs();});
        if(n+missing>0)s.action("close","取消全部任务",null,()->u.sheet("取消全部任务？","之前保存的字幕会保留。")
            .buttonRow("close","确认取消",()->{SubtitleService.clearQueue();a.toast("已取消队列");}).show());
        s.show();
        if(shown.isEmpty())return;
        Runnable live=new Runnable(){
            public void run(){
                if(a.idle()||!s.dialog.isShowing())return;
                int run=0,wait=0,done=0,error=0,cancelled=0;
                for(Job j:jobs){
                    switch(j.status){
                        case SubtitleService.RUNNING:run++;break;
                        case SubtitleService.WAITING:wait++;break;
                        case SubtitleService.DONE:done++;break;
                        case SubtitleService.ERROR:error++;break;
                        case SubtitleService.CANCELLED:cancelled++;break;
                    }
                }
                String counts="生成中 "+run+"   ·   等待 "+wait+"   ·   完成 "+done+
                    (error>0?"   ·   失败 "+error:"")+(cancelled>0?"   ·   取消 "+cancelled:"");
                if(SubtitleService.missing()>0)counts+="   ·   待安装模型 "+SubtitleService.missing();
                if((missing==0)!=(SubtitleService.missing()==0)||n>0&&run+wait==0&&SubtitleService.size()==0||
                        missing>0&&missing!=SubtitleService.missing()&&n==0){
                    s.close();jobs(page);return;
                }
                if(run==1&&wait>0&&!SubtitleService.hold&&p.getInt("workers",0)!=WorkBudget.ONE){
                    counts+="\n当前资源有限，暂时逐个生成";
                }
                summary.setText(counts);
                for(int i=0;i<shown.size();i++){
                    Job j=shown.get(i);
                    TextView t=labels.get(i);
                    if(j.status==SubtitleService.RUNNING){
                        t.setTextColor(u.palette.accent);t.setText(String.format(Locale.ROOT,"%d%%  ·  %s  ·  %s",j.percent,j.note,clock(SystemClock.elapsedRealtime()-j.begun)));
                    }else{
                        t.setTextColor(j.needsModel()?u.palette.accent:j.status==SubtitleService.ERROR?u.palette.warning:u.palette.secondary);
                        String detail=j.note+(j.status==SubtitleService.DONE&&j.finished>0?"  ·  用时 "+clock(j.finished-j.begun):"");
                        t.setText(detail);
                    }
                }
                if(run+wait+missing>0)s.body.postDelayed(this,700);
            }
        };
        live.run();s.dialog.setOnDismissListener(d->s.body.removeCallbacks(live));
    }
    int order(Job j){return j.status==SubtitleService.RUNNING?0:j.needsModel()?1:j.busy()?2:j.status==SubtitleService.ERROR?3:4;}
    void jobDetail(Job job){
        Ui.Sheet s=u.sheet(job.movie.name,job.note);
        if(job.needsModel()){
            s.action("download","选择模型","准备好后自动继续",()->a.models.offer(job));
            s.action("close","取消这一条","保留已有字幕",()->{SubtitleService.cancel(job);jobs();});
        }else if(job.busy()&&job.saving)s.info("正在保存字幕，请稍候。");
        else if(job.busy())s.action("close","取消这一条","其他视频会继续，已保存的字幕会保留",()->{SubtitleService.cancel(job);a.toast("已请求取消");jobs();});
        else if(job.status!=SubtitleService.DONE)s.action("refresh","重新尝试",null,()->{
            SubtitleService.enqueue(a,Collections.singletonList(job.movie),job.options,true);jobs();
        });
        s.action("play","播放视频",null,()->{
            for(int idx=0;idx<a.selection.items.size();idx++){
                if(a.selection.items.get(idx).id.equals(job.movie.id)){
                    if(idx==a.current)a.playNow(a.t!=null&&a.t.loaded?a.t.time():a.startPos);else a.select(idx,true);return;
                }
            }
            a.read(()->{Selection sel=new Selection();sel.items.add(job.movie);return sel;},"");
        });
        s.action("list","返回任务列表",null,this::jobs).show();
    }
    void settings(){
        Ui.Sheet s=u.sheet("设置",null);
        s.toggle("深色模式",u.palette.dark?"当前为深色，关闭后切换为浅色":"当前为浅色，开启后切换为深色",u.palette.dark,val->{
            s.close();
            a.appearance(val);
            settings();
        });
        boolean watching=a.canRecover();
        if(watching){
            s.action("refresh","恢复画面","黑屏或拖动后花屏时使用，保留进度和字幕",()->a.recoverPicture(true));
            s.toggle("兼容解码",a.temporarySoftware?"本次播放已自动开启，关闭可改回硬件解码":"仍有马赛克时切换到软件解码，保留进度",a.software(),val->{
                a.temporarySoftware=false;a.preferHardware=!val;a.save("soft",val);s.close();a.recoverPicture(true);
            });
        }
        s.action("speed","长按倍速",fmtRate(a.holdSpeed())+"  ·  横竖屏长按画面，松手恢复",()->speedSheet(true));
        s.header("字幕");
        s.toggle("自动生成字幕","已有字幕时直接使用",p.getBoolean("auto",true),val->{a.save("auto",val);if(!a.inPlayer)a.v.homeContents();})
         .toggle("生成完成后再播放","关闭后边生成边播放，完成后自动加载",p.getBoolean("wait",true),val->a.save("wait",val))
         .action("audio","视频语言",get("lang",NAMES),()->language(this::settings))
         .action("cc","生成内容",get("output",OUTPUT),()->output(this::settings))
         .action("wave","翻译方式",route(),()->chooseRoute(this::settings,false))
         .action("download","模型管理",a.models.summary(),a.models::show)
         .action("sliders","字幕样式",SIZE[p.getInt("ccSize",1)],this::style)
         .toggle("快速识别","优先使用已安装的快速识别模型，适合简单对白",p.getBoolean("light",false),val->a.save("light",val))
         .action("order","同时生成",get("workers",WORKERS),()->workers(this::settings))
         .toggle("在视频旁保存 SRT","仅在已授权的文件夹中写入，保留已有同名文件",p.getBoolean("sibling",true),val->a.save("sibling",val));
        s.header("播放");
        s.action("order","播放方式",MODES[a.mode()],this::mode)
         .toggle("记住播放进度",null,p.getBoolean("resume",true),val->a.save("resume",val));
        if(a.t!=null&&a.t.loaded)s.action("audio","选择音轨",null,this::audio);
        if(!watching)s.toggle("兼容解码","遇到花屏或黑屏时开启，下次播放生效",p.getBoolean("soft",false),val->a.save("soft",val));
        s.header("常用文件夹");
        s.action("folder",a.hasFolder()?p.getString("folderName","更换文件夹"):"选择文件夹",a.hasFolder()?"点这里更换":null,a::pickFolder)
         .toggle("包含子文件夹","下次打开文件夹时生效",p.getBoolean("recursive",false),val->a.save("recursive",val))
         .toggle("启动时打开常用文件夹","自动从上次观看的位置继续",p.getBoolean("autoFolder",false),val->a.save("autoFolder",val));
        s.header("其他");
        s.action("history","清除播放记录","保留字幕和常用文件夹",()->{
            SharedPreferences.Editor e=p.edit();
            for(String k:p.getAll().keySet())if(k.startsWith("last")||k.startsWith("point.")||k.equals("folderLast"))e.remove(k);
            e.apply();if(!a.inPlayer)a.v.homeContents();a.toast("已清除播放记录");
        });
        s.action("film","使用帮助",null,this::help).action("mark","关于听译播放器","1.6  ·  "+route(),this::about)
         .action("heart","自愿赞助",null,()->Support.show(a)).show();
    }
    void help(){
        u.sheet("快速上手",null)
        .header("外观").info("默认使用浅色。点首页的日月开关，或打开设置切换「深色模式」。下次打开会记住选择，视频和字幕颜色保持不变。")
        .header("模型按需下载").info("播放和加载已有字幕无需模型。无字幕视频先在手机听写，通常下载「标准识别」即可。使用「模型管理」可以暂停、继续、删除，或从手机上的 1.5 完整 APK 中导入。")
        .header("生成中文字幕").info("点「打开视频」，可一次选多个。没有字幕时会自动识别，想先看就点「先播放」。听错时试试指定语言，或点「重新生成」选「细听对白」。")
        .header("翻译方式").info("在设置、生成字幕或批量生成中选择。默认「国内直连」使用哔哩哔哩 35B。断网时尝试已安装的离线模型，缺少模型时可以重试联网或在「任务」中继续。「自动切换」先用 B 站，失败时尝试 Google，再转本地。也可单选 Google 或「仅本地」。用「测试连接」检查服务，测试时只发送固定例句。")
        .header("批量生成").info("首页点「批量生成字幕」，或在播放列表的「…」里勾选视频。默认跳过已有字幕的视频。点「任务」查看每条进度，点文件名可单独取消或重试。")
        .header("文件夹和同名字幕").info("点「选择文件夹」，进入存放视频的子文件夹并授权。视频和同名字幕放在一起即可自动加载。系统单选视频时也可以点 CC 导入字幕。")
        .header("顺序连播").info("默认按文件名中的数字排序。点播放列表旁的「…」可切换循环方式、调整顺序或批量生成。长按列表中的文件名可跳过自动生成。")
        .header("滑动和预览").info("在画面上向右滑快进，向左滑快退。拖动进度条可以看小窗预览，松手跳到选中的时间。取帧较慢时，请在目标位置稍停一下。")
        .header("手势和倍速").info("点右下角进入全屏，连播时按画面横竖自动调整。轻点画面可显示按钮，点顶部旋转图标也能手动切换。竖屏和全屏都可以长按画面，默认临时用 2×，松手恢复。暂停时按住播放，松手停在新位置。点倍速按钮，可分别设置「播放倍速」和「长按倍速」，两者均可选 0.5× 至 3×。双击画面左右两侧快退或快进 10 秒，中间暂停。")
        .header("字幕与导出").info("点 CC 可调字号、校准字幕时间和导出 SRT。字幕列表里点一句就能跳转，长按修改。视频文件保持原样。")
        .header("倍速跳转").info("画面就绪后恢复所选倍速。如果高清解码持续跟不上，播放器会提示并暂用关键帧快看。调低倍速可恢复连续画面。个别视频仍花屏时，可点齿轮开启「兼容解码」。")
        .header("有字幕但没有画面").info("回到播放器后，暂停的视频可点播放继续。若仍黑屏，点右上角齿轮，再点「恢复画面」。也可以开启「兼容解码」，无需重新生成字幕。")
        .header("识别不清时").info("如果是画面中已有的中英文硬字幕，可用「识别画面」。音轨和识别方式取决于手机的解码能力。处理长视频建议接通电源，若系统结束后台任务，请回到前台重试。").show();
    }
    @SuppressWarnings("deprecation")
    void about(){
        String name="听译播放器";
        try{
            android.content.pm.PackageInfo info=a.getPackageManager().getPackageInfo(a.getPackageName(),0);
            name+="  "+info.versionName+"  ·  "+info.versionCode;
        }catch(android.content.pm.PackageManager.NameNotFoundException ignored){}
        Ui.Sheet s=u.sheet(name,"视频和音频留在本机。联网仅将待译文字和语言发送至所选服务。可切换为仅本地。");
        s.info("语音识别与视频播放在本机完成。离线翻译使用腾讯 Hy-MT2 1.8B，内存紧张时自动使用轻量模型。国内服务使用哔哩哔哩 Index-Translate-35B-A3B 的免费接口。也可使用 Google 翻译。服务不可用时会尝试已安装的本地模型。模型按需从魔搭社区下载，安装前在本地校验。");
        s.header("本机许可与声明");
        try{
            String[] list=a.getAssets().list("licenses");
            if(list!=null)for(String f:list)s.action("list",f,null,()->license(f));
        }catch(IOException ignored){}
        s.show();
    }
    void license(String f){
        try(InputStream in=a.getAssets().open("licenses/"+f)){
            String detail=new String(Captions.read(in),StandardCharsets.UTF_8);
            Ui.Sheet s=u.sheet(f,null);TextView t=u.fill(s.body,u.label(detail,13,u.palette.secondary,false));t.setTextIsSelectable(true);s.show();
        }catch(Exception ex){a.toast("无法读取许可");}
    }
}
