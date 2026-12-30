package cn.tingyi.player;

import android.content.Intent;
import android.content.res.ColorStateList;
import android.net.Uri;
import android.view.Gravity;
import android.widget.*;
import java.io.*;
import java.util.EnumSet;
import static cn.tingyi.player.ModelCatalog.*;
import static cn.tingyi.player.Ui.*;
import cn.tingyi.player.SubtitleService.Job;
import cn.tingyi.player.ModelService.Transfer;

/** Explicit consent for every transfer. Playback and captions that already
 * exist never depend on this screen or on a network connection. */
final class ModelCenter {
    private final MainActivity a;
    private final Ui u;
    private final File root;
    private final EnumSet<Kit> offered=EnumSet.noneOf(Kit.class);
    private long observed=Long.MIN_VALUE;
    private Ui.Sheet showing,progressSheet;
    private String completedNote="";

    ModelCenter(MainActivity activity){
        a=activity;u=a.ui;root=ModelService.root(a);
    }
    String summary(){
        Transfer t=ModelService.active();
        if(t!=null)return t.kit.title+" · 查看进度";
        long used=disk(root);
        if(used==0)return "按需下载，播放视频无需模型";
        int count=0;
        for(Kit k:Kit.values())if(k.ready(root))count++;
        return (count==0?"继续下载":"已安装 "+count+" 项")+"  ·  占用 "+size(used);
    }
    private void display(Ui.Sheet s){
        if(showing!=null)showing.close();
        showing=s;
        s.dialog.setOnDismissListener(d->{if(showing==s)showing=null;if(progressSheet==s)progressSheet=null;});
        s.show();
    }
    private void changed(){
        if(a.idle())return;
        if(!a.inPlayer)a.v.homeContents();
        a.watchCurrent();
    }
    // Called by the visible activity, never by a background service. Avoid
    // restarting a failed translation loop when a larger model won't load.
    void pulse(){
        if(!a.visible||a.idle())return;
        Transfer t=ModelService.last();
        if(t!=null&&!t.running&&t.ticket!=observed){
            observed=t.ticket;
            int count=t.ok?SubtitleService.resume(a,null,null):0;
            changed();
            completedNote=count==0?"":SubtitleService.hold?"模型已就绪，请继续队列":
                    count==1?"正在继续生成字幕":"正在继续为 "+count+" 个视频生成字幕";
            if(showing==null||showing!=progressSheet)
                a.toast(count==0?t.kit.title+" · "+t.status():completedNote);
        }
        if(!a.inPlayer||a.full||a.reading||!a.hasWindowFocus()||showing!=null||ModelService.active()!=null)return;
        Job j=SubtitleService.lookup(a.movie());
        Kit k=j==null?null:j.needed;
        if(k!=null&&j.needsModel()&&offered.add(k))details(k,j);
    }
    void panel(){
        Transfer t=ModelService.active();
        if(t!=null)progress(t);else show();
    }
    void show(){
        Ui.Sheet s=u.sheet("模型管理",summary());
        Transfer current=ModelService.active();
        if(current!=null)s.action("download",current.kit.title+" · "+current.status(),"查看进度或暂停",()->progress(current));
        s.action("wave","翻译方式",a.menus.route()+"  ·  联网时只发送待译文字和语言",()->a.menus.chooseRoute(this::show,false));
        u.rule(s.body);
        s.header("语音识别  ·  听写对白，通常只需一个");
        for(Kit k:new Kit[]{Kit.STANDARD,Kit.FAST,Kit.DETAIL})card(s,k);
        s.header("离线翻译  ·  联网翻译可跳过");
        card(s,Kit.LITE);card(s,Kit.PRO);
        s.header("画面文字  ·  可选");card(s,Kit.SCREEN);
        u.gap(s.body,10);u.rule(s.body);
        s.info("点选后可下载、从 1.5 完整安装包导入或删除。语音模型共用的文件只保存一份。");
        display(s);
    }
    private void card(Ui.Sheet s,Kit k){
        boolean ready=k.ready(root);
        Transfer t=ModelService.active();
        boolean active=t!=null&&t.kit==k;
        long left=k.pendingBytes(root);
        String suffix=active?"进度":ready?"已安装":left==0?"校验":k.heldBytes(root)>0?"继续":"下载";
        LinearLayout row=u.pad(u.row(),12,11,10,11);row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout group=u.add(row,u.col(),0,WRAP,1);
        u.fill(group,u.label(k.title+"  ·  "+size(ready?k.releaseBytes(root):left),14,u.palette.text,true));
        u.gap(group,4);u.fill(group,u.label(k.hint,12,u.palette.secondary,false));u.gap(row,7);
        TextView badge=u.pad(u.center(suffix,12,ready?u.palette.secondary:u.palette.accent,true),9,0,9,0);
        badge.setBackground(u.round(ready?u.palette.sheet:u.palette.selected,10));
        u.add(row,badge,WRAP,33);
        u.fill(s.body,u.tap(row,k.title+"，"+suffix,()->{s.close();details(k,null);},u.palette.tile,14));u.gap(s.body,6);
    }
    static boolean covers(Transfer t,Job j){
        Kit k=j==null?null:j.needed;
        if(t==null||k==null)return false;
        return t.kit==k||k.speech()&&j.options.source!=Engine.CAREFUL&&t.kit.speech()||
            k.translation()&&t.kit.translation();
    }
    void offer(Job j){
        Kit k=j==null?null:j.needed;
        if(k==null||!j.needsModel()){show();return;}
        offered.add(k);
        details(k,j);
    }
    private void details(Kit k,Job job){
        Transfer current=ModelService.active();
        if(current!=null&&(current.kit==k||job!=null&&covers(current,job))){progress(current);return;}
        boolean ready=k.ready(root),waiting=job!=null&&job.needsModel();
        long bytes=k.pendingBytes(root),held=k.heldBytes(root),removable=k.releaseBytes(root);
        // The manager and the transfer retry button have no subtitle job.
        // Only read task-specific text when opened from a waiting job.
        String note=k.hint+"。";
        if(waiting){
            String need;
            if(k.speech())need="语音在手机上识别。下载一次，以后的视频也能用。";
            else if(k.translation())need=job.options.online?job.note+"。":
                    "当前为「仅本地」。要在手机上翻译，需准备离线模型。";
            else need="先下载画面识别模型，才能读取印在画面上的文字。";
            note=need+"也可以先看视频，稍后在「任务」中继续。";
        }
        Ui.Sheet s=u.sheet(waiting?"生成字幕需要模型":k.title,note);
        if(waiting&&k.translation()){
            int route=Online.choice(a.prefs);
            if(job.options.online&&route==job.options.route){
                s.action("refresh","重试联网翻译",job.savedText()==null?"沿用当前的翻译方式":"原文已保留，无需重新听写",()->retry(job,job.options));
            }else{
                s.action("wave","切换翻译方式","选联网服务后重试此视频，并记住新选择",()->a.menus.chooseRoute(()->{
                    int selected=Online.choice(a.prefs);
                    if(selected==Online.LOCAL){offer(job);return;}
                    Engine.Options o=job.options;
                    retry(job,new Engine.Options(o.language,o.output,o.source,o.small,o.track,selected));
                },false));
            }
        }
        if(ready){
            s.header("已安装  ·  "+k.title);
            if(waiting)s.buttonRow("refresh","继续生成",()->retry(job,job.options));
        }else if(current!=null){
            s.action("download","查看当前进度",current.kit.title+" 正在处理，完成后可添加其他模型",()->progress(current));
        }else{
            Transfer last=ModelService.last();
            s.header((waiting?k.title+"  ·  ":"")+k.model+"  ·  "+(bytes==0?"等待校验":(held>0?"还需 ":"")+size(bytes)));
            if(last!=null&&last.kit==k&&!last.running&&!last.ok){
                u.fill(s.body,u.pad(u.label(last.status(),13,u.palette.warning,false),4,2,4,6));
            }
            if(k==Kit.LITE)s.info("首次下载并转换，建议预留 "+size(k.storage(root,false)+64000000L)+" 可用空间。");
            boolean[] wifi={true};
            if(bytes>0)s.toggle("仅 Wi-Fi 下载","来自魔搭社区。关闭后可用移动流量。",true,v->wifi[0]=v);
            String action=bytes==0?"校验并安装":held>0?"继续下载":waiting?"下载并继续":"下载模型";
            s.buttonRow("download",action+(bytes==0?"":"  ·  "+size(bytes)),()->begin(k,wifi[0]&&bytes>0,null));
            if(waiting&&k.speech()&&k!=Kit.FAST&&job.options.source!=Engine.CAREFUL)
                s.action("speed","改用快速识别","约 "+size(Kit.FAST.pendingBytes(root))+"，适合简单对白",()->details(Kit.FAST,job));
            if(waiting&&k.translation()&&job.savedText()!=null){
                Engine.Options o=job.options;
                s.action("cc","只生成原文字幕","使用本次识别结果，不联网翻译",()->
                    retry(job,new Engine.Options(o.language,2,o.source,o.small,o.track,Online.LOCAL)));
            }
            s.action("folder","从旧版安装包导入","选择手机上的 1.5 完整 APK，只读取这一项",()->pick(k));
        }
        if(waiting){
            s.action("play","暂不下载","本次使用期间可从「任务」继续",()->{});
            s.action("close","取消这条字幕任务","保留已有字幕",()->{SubtitleService.cancel(job);changed();});
        }
        if(removable>0&&current==null)s.action("close",ready?"删除模型":"清理下载文件","可释放 "+size(removable),()->confirmDelete(k));
        s.action("list","查看全部模型",null,this::show);
        display(s);
    }
    private void retry(Job job,Engine.Options options){
        if(SubtitleService.resume(a,job,options)>0){changed();a.toast("已重新加入字幕队列");}
        else a.toast("任务已更新，请查看任务列表");
    }
    private void pick(Kit k){
        a.save("pendingModel16",k.name());
        Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .setType("*/*").putExtra(Intent.EXTRA_LOCAL_ONLY,true).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        a.launchPicker(i,MainActivity.MODEL_FILE);
    }
    void receive(Uri uri){
        String key=a.prefs.getString("pendingModel16","");
        a.prefs.edit().remove("pendingModel16").apply();
        if(uri==null)return;
        try{begin(Kit.valueOf(key),false,uri);}
        catch(IllegalArgumentException e){a.toast("请重新选择要导入的模型");}
    }
    private void begin(Kit k,boolean wifi,Uri source){
        Transfer running=ModelService.active();
        if(running!=null){progress(running);return;}
        if(k.ready(root)){SubtitleService.resume(a,null,null);a.toast("模型已安装");changed();return;}
        if(wifi&&!ModelService.wifi(a)){
            Ui.Sheet s=u.sheet("尚未连接 Wi-Fi","本次还需下载 "+size(k.pendingBytes(root))+"。仅在你同意时使用移动网络。");
            s.buttonRow("download","本次允许移动流量",()->begin(k,false,null));
            s.action("back","稍后再下载",null,()->{});display(s);return;
        }
        if(ModelService.start(a,k,wifi,source)){
            changed();progress(ModelService.last());
        }else a.toast("无法启动，请回到模型管理重试");
    }
    private void progress(Transfer t){
        boolean importing=t.archive!=null;
        Job target=SubtitleService.lookup(a.movie());
        boolean fromPlayer=a.inPlayer&&target!=null&&target.needsModel()&&covers(t,target);
        Ui.Sheet s=u.sheet(t.kit.title,importing?"从 1.5 安装包读取，校验通过后生效。":
            (t.wifiOnly?"仅 Wi-Fi":"本次允许移动流量")+"  ·  下载完成后自动校验");
        progressSheet=s;
        TextView label=u.fill(s.body,u.pad(u.label("",15,u.palette.accent,true),4,13,4,3));
        ProgressBar bar=new ProgressBar(a,null,android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);bar.setProgressTintList(ColorStateList.valueOf(u.palette.accent));
        bar.setProgressBackgroundTintList(ColorStateList.valueOf(u.palette.line));
        u.add(s.body,bar,MATCH,22);
        TextView sub=u.fill(s.body,u.pad(u.label("",13,u.palette.secondary,false),4,3,4,11));
        LinearLayout actions=u.fill(s.body,u.col());
        u.fill(actions,u.action("check","后台继续",true,s::close));
        u.gap(actions,7);
        u.fill(actions,u.action("pause",importing?"取消导入":"暂停下载",false,t::pause));
        Runnable tick=new Runnable(){
            public void run(){
                if(!s.dialog.isShowing()||a.idle())return;
                label.setText(t.status());bar.setProgress(t.ok?100:t.percent());
                if(t.running){
                    sub.setText(t.total>0?size(t.done)+"  /  "+size(t.total):"正在准备文件…");
                    s.body.postDelayed(this,390);return;
                }
                pulse();
                actions.removeAllViews();
                if(t.ok){
                    label.setText("模型已就绪");
                    sub.setText(completedNote.isEmpty()?"文件已通过校验，可以使用。":completedNote);
                    if(fromPlayer&&!completedNote.isEmpty()&&!SubtitleService.hold)
                        s.body.postDelayed(s::close,1550);
                    u.fill(actions,u.action("check","完成",true,s::close));
                }else{
                    label.setTextColor(t.cancel?u.palette.accent:u.palette.warning);
                    long bytes=t.kit.heldBytes(root);
                    sub.setText(bytes>0?"已保留 "+size(bytes)+" 下载进度":"可以稍后在模型管理中重试。");
                    u.fill(actions,u.action("refresh",importing?"重新选择":"返回下载",true,()->{s.close();details(t.kit,null);}));
                }
                u.gap(actions,7);
                u.fill(actions,u.action("list","模型管理",false,()->{s.close();show();}));
            }
        };
        display(s);tick.run();
    }
    private void confirmDelete(Kit k){
        Ui.Sheet s=u.sheet("删除「"+k.title+"」？","可释放 "+size(k.releaseBytes(root))+"。保留视频、已有字幕和其他模型。需要时可重新下载。");
        s.buttonRow("close","确认删除",()->{
            if(ModelService.active()!=null||SubtitleService.size()>0){
                a.toast("请等模型下载和字幕任务结束后再删除");return;
            }
            try{
                k.delete(root);ModelService.clear(k);offered.remove(k);
                a.toast("已清理"+k.title);
            }catch(IOException e){a.toast(e.getMessage());}
            changed();show();
        });
        s.action("back","保留",null,this::show);display(s);
    }
}
