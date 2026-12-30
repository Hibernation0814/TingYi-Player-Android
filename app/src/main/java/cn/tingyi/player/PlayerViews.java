package cn.tingyi.player;

import android.annotation.SuppressLint;
import android.content.SharedPreferences;
import android.graphics.*;
import cn.tingyi.player.Library.Movie;
import android.graphics.drawable.*;
import android.os.SystemClock;
import android.view.*;
import android.view.accessibility.AccessibilityManager;
import android.widget.*;
import java.util.*;
import org.videolan.libvlc.util.VLCVideoLayout;
import static cn.tingyi.player.Ui.*;
import static cn.tingyi.player.Library.*;
import static cn.tingyi.player.Captions.*;
import static cn.tingyi.player.SubtitleService.Job;
import static android.view.Gravity.*;
import static android.view.View.*;

final class PlayerViews {
    final MainActivity a; final Ui u;final Menus menus;final SharedPreferences prefs;
    final FrameLayout screen,home,stage,busy;
    final LinearLayout homeBody,header,tools,lower,tabs,waitBox,meta;
    final VideoText title,rate,elapsed,total,tip;
    final TextView caption,status,mainAction,waitNote,waitTitle;
    TextView listLabel,subtitleLabel,homeTasks,trySample;
    final Glyph play,expand,rotate,cc,jobs,folderButton,moreButton,metaWave;
    final View divider;
    final SeekBar bar;final ProgressBar progress;
    final ListView rows;final VideoAdapter adapter=new VideoAdapter();
    VLCVideoLayout video;
    final View touch;
    final ScrubPreview scrub;
    private float swipeFrom,swipeY;
    private boolean motionPending,tracking;
    private final Runnable holdAfterDelivery=this::beginHold;
    boolean holdFromPause;
    private Transport gesturePlayer;
    boolean subPage=false,autoFollow=true,holding,controlsShown=true;
    int savedQueue=-1,savedLine=-1,taskCount=-1;
    int screenW,screenH,lastCcIndex=-2;
    String lastNote="",activeTitle="";
    int dp(int n){return u.dp(n);}
    void set(TextView t,String label){if(!label.contentEquals(t.getText()))t.setText(label);}
    void show(View v,boolean yes){if(v.getVisibility()!=(yes?VISIBLE:GONE))v.setVisibility(yes?VISIBLE:GONE);}
    void alpha(View v,float value){if(v.getAlpha()!=value)v.setAlpha(value);}
    void layout(View view,int w,int h,int gravity,int left,int top,int right,int bottom){
        FrameLayout.LayoutParams p=new FrameLayout.LayoutParams(w,h,gravity);p.setMargins(left,top,right,bottom);view.setLayoutParams(p);
    }
    PlayerViews(MainActivity a){
        this.a=a;u=a.ui;menus=a.menus;prefs=a.prefs;
        home=u.layer(a.root,new FrameLayout(a),MATCH,MATCH,CENTER);
        ScrollView scroll=u.layer(home,new ScrollView(a),MATCH,MATCH,CENTER_HORIZONTAL);
        homeBody=u.pad(u.col(),19,10,19,26);
        scroll.addView(homeBody,new ScrollView.LayoutParams(MATCH,WRAP,CENTER_HORIZONTAL));
        home.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{
            if(r-l!=or-ol)layout(scroll,Math.min(dp(580),r-l),MATCH,CENTER_HORIZONTAL,0,0,0,0);
        });
        screen=u.layer(a.root,new FrameLayout(a),MATCH,MATCH,CENTER);screen.setVisibility(GONE);
        stage=u.layer(screen,new FrameLayout(a),MATCH,MATCH,TOP);stage.setBackgroundColor(Color.BLACK);
        video=u.layer(stage,new VLCVideoLayout(a),MATCH,MATCH,CENTER);
        touch=u.layer(stage,new View(a),MATCH,MATCH,CENTER);gestures();
        caption=u.layer(stage,u.pad(u.label("",17,Color.WHITE,true),9,4,9,4),WRAP,WRAP,BOTTOM|CENTER_HORIZONTAL);
        caption.setGravity(CENTER);caption.setVisibility(GONE);caption.setMaxLines(5);
        caption.setShadowLayer(dp(2),0,dp(1),0xcc000000);caption.setLineSpacing(dp(1),1);
        waitBox=u.layer(stage,u.pad(u.col(),14,8,14,8),MATCH,WRAP,CENTER);
        waitBox.setGravity(CENTER_HORIZONTAL);
        waitTitle=u.add(waitBox,u.center("正在读取视频",16,Appearance.DARK.text,true),MATCH,28);
        waitNote=u.add(waitBox,u.center("",13,Appearance.DARK.secondary,false),MATCH,26);
        progress=new ProgressBar(a,null,android.R.attr.progressBarStyleHorizontal);
        Appearance.DARK.spinner(progress);progress.setMax(100);u.add(waitBox,progress,205,16);u.gap(waitBox,7);
        LinearLayout actions=u.add(waitBox,u.row(),WRAP,44);
        u.add(actions,u.textAction("查看任务",Appearance.DARK.secondary,Appearance.DARK.tile,13,13,menus::jobs),WRAP,42);u.gap(actions,10);
        u.add(actions,u.textAction("先播放",Appearance.DARK.onAccent,Appearance.DARK.accent,13,13,a::toggle),94,42);
        tip=u.layer(stage,u.pad(u.videoText("",14,Color.WHITE,true,true),8,4,8,4),WRAP,WRAP,TOP|CENTER_HORIZONTAL);
        tip.outline(true);tip.setVisibility(GONE);
        lower=u.layer(screen,u.col(),MATCH,MATCH,TOP);
        meta=u.pad(u.row(),14,4,11,4);u.add(lower,meta,MATCH,57);
        metaWave=u.add(meta,u.glyph("wave",u.palette.accent,18),20,24);u.gap(meta,8);
        status=u.add(meta,u.line("",13,u.palette.secondary,false),0,42,1);
        u.tap(status,"字幕状态与任务",()->{Job j=SubtitleService.lookup(a.movie());
            if(j!=null&&j.needsModel())a.models.offer(j);
            else if(a.watched!=null||j!=null&&j.status==SubtitleService.ERROR)menus.jobs();else menus.subtitles();},0,9);
        u.gap(meta,4);
        mainAction=u.add(meta,u.textAction("生成字幕",u.palette.accent,u.palette.selected,12,13,()->{
            Job pending=SubtitleService.lookup(a.movie());
            if(pending!=null&&pending.needsModel())a.models.offer(pending);
            else if(a.watched!=null)menus.jobs();else menus.generate();
        }),WRAP,40);
        divider=u.rule(lower);
        tabs=u.add(lower,u.pad(u.row(),11,0,8,0),MATCH,50);
        listLabel=u.add(tabs,u.tap(u.center("播放列表",15,u.palette.accent,true),"播放列表",()->page(false),0,9),WRAP,44);
        u.pad(listLabel,7,0,7,0);u.gap(tabs,5);
        subtitleLabel=u.add(tabs,u.tap(u.center("字幕",15,u.palette.dim,true),"查看字幕并点击跳转",()->page(true),0,9),WRAP,44);
        u.pad(subtitleLabel,7,0,7,0);u.flex(tabs);
        folderButton=u.add(tabs,u.button("folder","选择常用文件夹",u.palette.secondary,22,a::pickFolder),44,44);
        moreButton=u.add(tabs,u.button("more","列表与字幕操作",u.palette.secondary,23,()->{if(subPage)menus.subtitles();else menus.playlist();}),44,44);
        rows=u.add(lower,new ListView(a),MATCH,0,1);
        rows.setDivider(null);rows.setDividerHeight(dp(3));rows.setCacheColorHint(Color.TRANSPARENT);
        rows.setClipToPadding(false);u.pad(rows,11,2,11,18);
        rows.setAdapter(adapter);
        rows.setOnItemClickListener((p,v,pos,id)->{
            if(subPage){
                if(a.cues.isEmpty()){menus.subtitles();return;}
                if(pos<a.cues.size()){autoFollow=true;a.go(a.cues.get(pos).a+a.delay);}
            }else if(pos==a.current){a.toggle();}else a.select(pos,true);
        });
        rows.setOnItemLongClickListener((p,v,pos,id)->{
            if(subPage&&pos<a.cues.size())menus.edit(pos);
            else if(!subPage&&pos<a.selection.items.size())menus.movie(pos);
            return true;
        });
        rows.setOnScrollListener(new AbsListView.OnScrollListener(){
            public void onScrollStateChanged(AbsListView v,int s){if(s==SCROLL_STATE_TOUCH_SCROLL&&subPage)autoFollow=false;}
            public void onScroll(AbsListView v,int first,int count,int total){}
        });
        tools=u.layer(screen,u.pad(u.col(),9,0,9,0),MATCH,92,TOP);
        LinearLayout timeline=u.add(tools,u.pad(u.row(),7,0,7,0),MATCH,37);
        elapsed=u.add(timeline,u.videoText("00:00",12,u.palette.secondary,true,true),WRAP,34);
        bar=u.add(timeline,new SeekBar(a),0,37,1);
        bar.setContentDescription("拖动调整播放进度");bar.setMax(10000);bar.setSplitTrack(false);
        total=u.add(timeline,u.videoText("00:00",12,u.palette.secondary,false,true),WRAP,34);
        LinearLayout strip=u.add(tools,u.row(),MATCH,52);
        u.add(strip,u.button("prev","上一条",u.palette.text,24,()->a.step(-1)),0,48,1);
        u.add(strip,u.button("back10","快退 10 秒",u.palette.text,28,()->a.jump(-10000)),0,48,1);
        FrameLayout middle=u.add(strip,new FrameLayout(a),0,52,1.22f);
        play=u.layer(middle,u.button("play","播放",u.palette.onAccent,23,a::toggle),46,46,CENTER);
        u.tap(play,"播放",a::toggle,u.palette.accent,25);
        u.add(strip,u.button("ahead10","快进 10 秒",u.palette.text,28,()->a.jump(10000)),0,48,1);
        u.add(strip,u.button("next","下一条",u.palette.text,24,()->a.step(1)),0,48,1);
        rate=u.add(strip,u.tap(u.videoText("1×",14,u.palette.accent,true,true),"选择播放倍速或长按倍速",menus::speed,0,15),0,48,1.21f);
        rate.setHorizontallyScrolling(false);
        rate.setAutoSizeTextTypeUniformWithConfiguration(10,14,1,android.util.TypedValue.COMPLEX_UNIT_SP);
        expand=u.add(strip,u.button("expand","全屏播放",u.palette.text,25,()->a.fullscreen(!a.full)),0,48,1);
        header=u.layer(screen,u.pad(u.row(),2,0,4,0),MATCH,53,TOP);
        u.add(header,u.button("back","返回",u.palette.text,23,a::back),46,46);
        title=u.add(header,u.videoText("",16,u.palette.text,true,false),0,46,1);
        u.tap(title,"当前播放列表",menus::playlist,0,9);
        rotate=u.add(header,u.button("rotate","切换横竖屏",u.palette.text,23,()->a.rotate(true)),44,46);
        cc=u.add(header,u.button("cc","字幕设置与导入",u.palette.accent,25,menus::subtitles),45,46);
        jobs=u.add(header,u.button("list","生成任务",u.palette.secondary,22,menus::jobs),44,46);
        u.add(header,u.button("gear","播放器设置",u.palette.secondary,21,menus::settings),44,46);
        screen.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{
            if(r-l!=or-ol||b-t!=ob-ot)resize();
        });
        scrub=new ScrubPreview(this);
        busy=u.layer(a.root,new FrameLayout(a),MATCH,MATCH,CENTER);
        busy.setClickable(true);busy.setVisibility(GONE);
        renderBusy();colorTransport();
    }

    private void renderBusy(){
        busy.removeAllViews();
        busy.setBackgroundColor(u.palette.dark?0xcc0d0f12:0x6b162535);
        LinearLayout holder=u.layer(busy,u.pad(u.col(),24,24,24,20),230,WRAP,CENTER);
        holder.setBackground(u.round(u.palette.card,22));holder.setGravity(CENTER);
        ProgressBar spinner=u.add(holder,new ProgressBar(a),36,36);
        u.palette.spinner(spinner);
        u.gap(holder,14);u.fill(holder,u.center("正在读取视频…",16,u.palette.text,true));
        u.gap(holder,16);u.fill(holder,u.textAction("取消",u.palette.accent,u.palette.selected,12,14,a::cancelScan));
    }
    private Appearance transportColors(){return a.full?Appearance.DARK:u.palette;}
    private void controlsColor(View view,Appearance ink){
        if(view instanceof Glyph){
            Glyph icon=(Glyph)view;
            icon.tint(icon==play?ink.onAccent:icon==cc?ink.accent:
                    icon==jobs||"gear".equals(icon.kind)?ink.secondary:ink.text);
        }else if(view instanceof ViewGroup){
            ViewGroup parent=(ViewGroup)view;
            for(int i=0;i<parent.getChildCount();i++)controlsColor(parent.getChildAt(i),ink);
        }
    }
    private void colorTransport(){
        boolean full=a.full;
        Appearance ink=transportColors();
        // The controls are views drawn above the original video. No scrim or
        // bright page background should ever cover a full-screen frame.
        header.setBackground(full?null:new ColorDrawable(ink.bg));
        tools.setBackground(full?null:new ColorDrawable(ink.card));
        screen.setBackgroundColor(full?Color.BLACK:ink.bg);
        a.root.setBackgroundColor(full?Color.BLACK:ink.bg);
        controlsColor(header,ink);controlsColor(tools,ink);
        title.setTextColor(full?Color.WHITE:ink.text);
        elapsed.setTextColor(full?Color.WHITE:ink.secondary);
        total.setTextColor(full?Color.WHITE:ink.secondary);
        rate.setTextColor(ink.accent);
        u.retintButton(play,ink.accent,25);
        ink.slider(bar,full);
        jobs.tint(SubtitleService.size()==0?ink.secondary:ink.accent);
        updateCC();
    }
    private void updateCC(){
        Appearance ink=transportColors();
        cc.tint(a.ccOn&&(!a.cues.isEmpty()||a.t!=null&&a.t.embedded>=0)?ink.accent:ink.secondary);
    }
    void appearance(){
        colorTransport();
        renderBusy();
        metaWave.tint(u.palette.accent);divider.setBackgroundColor(u.palette.line);
        mainAction.setTextColor(u.palette.accent);
        u.retintButton(mainAction,u.palette.selected,12);
        folderButton.tint(u.palette.secondary);moreButton.tint(u.palette.secondary);
        status.setTextColor(u.palette.secondary);
        if(!a.inPlayer)homeContents();
        rowsChanged();jobsChanged();updateInfo();
    }

    // Keep controls and the independent subtitle overlay in place. LibVLC's old
    // VideoHelper can still own listeners on the discarded SurfaceView hierarchy.
    VLCVideoLayout freshVideo(){
        int slot=stage.indexOfChild(video);
        FrameLayout.LayoutParams params=(FrameLayout.LayoutParams)video.getLayoutParams();
        if(slot>=0)stage.removeViewAt(slot);
        video=new VLCVideoLayout(a);
        stage.addView(video,Math.max(0,slot),params);
        return video;
    }
    void showHome(){
        show(screen,false);show(home,true);homeContents();
        caption.setVisibility(GONE);waitBox.setVisibility(GONE);
    }
    void homeContents(){
        LinearLayout l=homeBody;l.removeAllViews();
        LinearLayout top=u.add(l,u.row(),MATCH,53);
        u.add(top,u.glyph("mark",u.palette.accent,28),29,33);u.gap(top,7);
        TextView brand=u.add(top,u.line("听译播放器",20,u.palette.text,true),0,45,1);
        brand.setHorizontallyScrolling(false);
        brand.setAutoSizeTextTypeUniformWithConfiguration(12,20,1,android.util.TypedValue.COMPLEX_UNIT_SP);
        u.add(top,u.appearanceButton(()->a.appearance(!u.palette.dark)),68,46);
        homeTasks=u.add(top,u.textAction("任务",u.palette.secondary,0,12,14,menus::jobs),WRAP,44);
        u.pad(homeTasks,9,0,6,0);
        u.add(top,u.button("gear","设置",u.palette.secondary,22,menus::settings),42,46);
        u.gap(l,13);
        FrameLayout hero=u.add(l,new FrameLayout(a),MATCH,WRAP);
        hero.setBackground(u.gradient(u.palette.heroStart,u.palette.heroEnd,23,GradientDrawable.Orientation.TL_BR));hero.setClipToOutline(true);
        u.layer(hero,new Wave(a,u.palette.dark),MATCH,134,TOP);
        LinearLayout within=u.layer(hero,u.pad(u.col(),19,22,19,18),MATCH,WRAP,TOP);
        String lead=prefs.getBoolean("auto",true)?"自动生成"+new String[]{"中文字幕","双语字幕","原文字幕"}[prefs.getInt("output",0)]:"播放本地视频";
        u.fill(within,u.label(lead,23,u.palette.text,true));u.gap(within,9);
        if(prefs.getBoolean("auto",true)&&prefs.getInt("output",0)!=2){
            String route=menus.route();
            String privacy=Online.choice(prefs)==Online.LOCAL?"识别和翻译均在手机上完成":"联网只发送待译文字和语言";
            LinearLayout info=u.col();
            u.fill(info,u.label(route+"  ›",14,u.palette.accent,true));u.gap(info,3);
            u.fill(info,u.label(privacy,12,u.palette.secondary,false));
            u.fill(within,u.tap(info,"翻译方式，"+route+"，"+privacy,()->menus.chooseRoute(()->{},false),0,9));
            u.gap(within,24);
        }else{
            u.fill(within,u.label(prefs.getBoolean("auto",true)?"本机识别原文":"已关闭自动生成，可手动添加字幕",13,u.palette.secondary,false));
            u.gap(within,48);
        }
        u.fill(within,u.action("film","打开视频",true,()->a.pick(false)));
        u.gap(l,10);
        tile("star","批量生成字幕","多选视频，最多同时生成 2 个","批量生成字幕",a::pickBatch);
        u.gap(l,8);tile("download","模型管理",a.models.summary(),"模型管理",a.models::show);
        u.gap(l,18);
        LinearLayout folderTitle=u.add(l,u.row(),MATCH,37);
        u.add(folderTitle,u.line("常用文件夹",16,u.palette.text,true),0,WRAP,1);
        if(a.hasFolder())u.add(folderTitle,u.textAction("更换",u.palette.accent,0,10,13,a::pickFolder),WRAP,37);
        u.gap(l,4);
        if(a.hasFolder()){
            int count=prefs.getInt("folderCount",0);
            tile("folder",prefs.getString("folderName","常用文件夹"),count+" 个视频  ·  "+Menus.MODES[a.mode()],"打开常用文件夹",()->a.openFolder(null,true));
        }else tile("folder","选择文件夹","记住位置，按文件名顺序连播","选择常用文件夹",a::pickFolder);
        String last=prefs.getString("lastTitle","");
        if(!last.isEmpty()&&!prefs.getBoolean("lastDemo",false)){
            u.gap(l,20);u.add(l,u.line("继续观看",16,u.palette.text,true),MATCH,34);u.gap(l,5);
            long p=prefs.getLong("lastPosition",0);
            tile("history",last,p>0&&prefs.getBoolean("resume",true)?"上次看到 "+clock(p):"从头播放","继续观看 "+last,a::lastMovie);
        }
        u.gap(l,20);u.add(l,u.line("快速上手",16,u.palette.text,true),MATCH,34);u.gap(l,5);
        LinearLayout example=u.pad(u.row(),12,12,10,12);
        ImageView cover=u.add(example,new ImageView(a),88,53);cover.setImageResource(R.drawable.morning);
        cover.setScaleType(ImageView.ScaleType.CENTER_CROP);cover.setBackground(u.round(u.palette.tile,9));cover.setClipToOutline(true);
        u.gap(example,13);LinearLayout sample=u.add(example,u.col(),0,WRAP,1);
        u.fill(sample,u.line("清晨列车",15,u.palette.text,true));u.gap(sample,6);
        trySample=u.fill(sample,u.line("12 秒英语样片",12,u.palette.secondary,false));
        u.add(example,u.glyph("play",u.palette.accent,20),28,30);
        u.fill(l,u.tap(example,"播放英语示例视频",a::sample,u.stroke(u.palette.card,17,u.palette.line),17));
        u.gap(l,7);
        u.add(l,u.textAction("如何加字幕和使用手势",u.palette.secondary,0,12,13,menus::help),MATCH,46);
        jobsChanged();
    }
    void tile(String icon,String name,String detail,String desc,Runnable go){
        LinearLayout box=u.pad(u.row(),15,15,11,15);Glyph g=u.add(box,u.glyph(icon,u.palette.accent,23),44,44);g.setBackground(u.round(u.palette.selected,14));
        u.gap(box,13);LinearLayout words=u.add(box,u.col(),0,WRAP,1);
        u.fill(words,u.line(name,16,u.palette.text,true));u.gap(words,6);u.fill(words,u.line(detail,12,u.palette.secondary,false));
        u.add(box,u.glyph("right",u.palette.dim,18),25,30);u.fill(homeBody,u.tap(box,desc,go,u.stroke(u.palette.card,17,u.palette.line),17));
    }
    void showPlayer(){
        show(home,false);show(screen,true);subPage=false;
        fullscreen();screen.post(this::resize);
    }
    void resize(){
        int w=screen.getWidth(),h=screen.getHeight();if(w<=0||h<=0)return;
        screenW=w;screenH=h;
        int hh=dp(52),ch=dp(a.full?104:92);
        int vh=a.full?h:Math.max(dp(114),Math.min(Math.min(w*9/16,(int)(h*.42f)),h-dp(345)));
        if(!a.full&&w>h*1.1&&h>=dp(300)){
            // Split view for tablets and freeform landscape windows.
            int side=Math.max(dp(274),Math.min(w*4/10,dp(406)));
            layout(stage,w-side,h-hh-ch,TOP|LEFT,0,hh,0,0);
            layout(tools,w-side,ch,BOTTOM|LEFT,0,0,0,0);
            layout(lower,side,h-hh,TOP|RIGHT,0,hh,0,0);
        }else{
            layout(stage,MATCH,vh,TOP,0,a.full?0:hh,0,0);
            layout(tools,MATCH,ch,a.full?BOTTOM:TOP,0,a.full?0:vh+hh,0,0);
            layout(lower,MATCH,MATCH,TOP,0,a.full?0:vh+hh+ch,0,0);
        }
        int tabsWidth=(w>h*1.1&&h>=dp(300))?Math.max(dp(274),Math.min(w*4/10,dp(406))):w;
        int space=Math.max(0,tabsWidth-dp(112));
        listLabel.setMaxWidth((int)(space*.57));
        subtitleLabel.setMaxWidth((int)(space*.43));
        layout(header,MATCH,hh,TOP,0,0,0,0);
        layout(tip,WRAP,WRAP,TOP|CENTER_HORIZONTAL,dp(4),dp(a.full?60:12),dp(4),0);
        int inset=a.full?Math.max(dp(16),(w-dp(730))/2):dp(8);
        tools.setPadding(inset,0,inset,0);style();
        if(a.t!=null&&a.t.loaded)stage.post(()->{if(!a.idle()&&a.t!=null)a.t.resize();});
    }
    void style(){
        int adjust=prefs.getInt("ccSize",1);
        float sz=(a.full?(screenW>screenH?22:20):16)+new int[]{-3,0,3,6}[adjust];
        caption.setTextSize(sz);caption.setMaxLines(a.full?5:4);
        caption.setTextColor(prefs.getBoolean("ccGold",false)?0xffffe297:Color.WHITE);
        caption.setBackground(u.round(prefs.getBoolean("ccBg",true)?0x9904090f:0,6));
        placeCaption();
    }
    void placeCaption(){
        int margin=a.full?(controlsShown?100:25):8;
        if(prefs.getBoolean("ccUp",false))margin+=a.full?36:18;
        layout(caption,WRAP,WRAP,BOTTOM|CENTER_HORIZONTAL,dp(9),0,dp(9),dp(margin));
    }
    private void outlineControls(View view,boolean on){
        if(view instanceof VideoText)((VideoText)view).outline(on);
        else if(view instanceof Glyph&&view!=play)((Glyph)view).outline(on);
        else if(view instanceof ViewGroup){
            ViewGroup group=(ViewGroup)view;
            for(int i=0;i<group.getChildCount();i++)outlineControls(group.getChildAt(i),on);
        }
    }
    void fullscreen(){
        boolean f=a.full;
        show(lower,!f);show(rotate,f);show(jobs,!f);
        colorTransport();
        outlineControls(header,f);outlineControls(tools,f);
        expand.icon(f?"collapse":"expand");expand.setContentDescription(f?"退出全屏":"全屏播放");
        controls(true);resize();
    }
    void onSelect(){
        Movie m=a.movie();if(m==null)return;
        set(title,m.name);progress(0,0);caption.setVisibility(GONE);tip.setVisibility(GONE);
        lastCcIndex=-2;set(waitTitle,"正在打开视频");set(waitNote,"读取字幕…");progress.setProgress(0);
        show(waitBox,true);autoFollow=true;updateInfo();updateSpeed();rowsChanged();
        if(!subPage)ensureCurrent();controls(true);
    }
    int runningCount=-1;
    void jobsChanged(){
        int n=SubtitleService.size()+SubtitleService.missing(),running=SubtitleService.running();
        if(homeTasks!=null){
            set(homeTasks,n==0?"任务":"任务 "+n);
            homeTasks.setTextColor(n==0?u.palette.secondary:u.palette.accent);
        }
        jobs.tint(n==0?transportColors().secondary:transportColors().accent);
        if(taskCount!=n||runningCount!=running){taskCount=n;runningCount=running;if(!subPage)adapter.notifyDataSetChanged();}
    }
    void updateInfo(){
        Movie m=a.movie();if(!a.inPlayer||m==null)return;
        Job j=a.watched;boolean work=j!=null&&j.busy();
        boolean wait=a.waiting||a.reading;
        show(waitBox,wait);show(progress,!a.reading);show(waitBox.getChildAt(4),!a.reading);
        if(work&&wait){
            set(waitTitle,j.status==SubtitleService.WAITING?"已加入队列":"生成字幕   "+j.percent+"%");
            String when=j.begun==0?"":"   ·   已用 "+clock(SystemClock.elapsedRealtime()-j.begun);
            set(waitNote,SubtitleService.hold&&j.status==SubtitleService.WAITING?"队列已暂停":j.note+when);
            progress.setProgress(j.percent);
        }
        String src=a.origin;
        if(a.track>=0||a.cues.isEmpty()&&a.t!=null&&a.t.embedded>=0)src="内置字幕";
        if(src.isEmpty())src=a.reading?"检查字幕…":"暂无字幕";
        else if(!a.cues.isEmpty()&&a.track==-2)src+="  ·  "+a.cues.size()+" 条";
        if(!a.ccOn&&!a.reading)src="字幕已关闭";
        Job last=SubtitleService.lookup(m);
        boolean blocked=last!=null&&last.needsModel()&&!a.reading;
        ModelService.Transfer transfer=ModelService.active();
        boolean getting=blocked&&ModelCenter.covers(transfer,last);
        if(blocked)src=getting?transfer.status():"需要"+last.needed.title+"模型";
        else if(work)src=j.status==SubtitleService.WAITING?"等待生成字幕":"生成中  "+j.percent+"%";
        else if(a.cues.isEmpty()&&a.ccOn&&!a.reading){
            Job prior=SubtitleService.lookup(m);
            if(prior!=null&&prior.status==SubtitleService.ERROR)src="未生成  ·  查看原因";
        }
        set(status,src);status.setTextColor(work?u.palette.accent:u.palette.secondary);
        set(mainAction,blocked?(getting?"查看进度":"选择模型"):work?"查看任务":a.cues.isEmpty()?"生成字幕":"重新生成");
        mainAction.setContentDescription(mainAction.getText());
        updateCC();
        show(caption,!wait&&a.ccOn&&a.track==-2&&a.activeLine>=0&&a.activeLine<a.cues.size());
    }
    void updateSpeed(){
        String text=fmtRate(holding?a.holdSpeed():a.t==null?prefs.getFloat("rate",1f):a.t.rate);
        set(rate,text);rate.setContentDescription("倍速 "+text);
    }
    void updatePlay(boolean playing){
        play.icon(playing?"pause":"play");play.setContentDescription(playing?"暂停":"播放");
        if(!playing){releaseHold();controls(true);}else hideLater();
        if(!subPage)adapter.notifyDataSetChanged();
    }
    void progress(long m,long length){
        set(elapsed,clock(m));set(total,clock(length));bar.setEnabled(length>0);
        if(!a.dragging)bar.setProgress(length<=0?0:(int)Math.min(10000,10000*m/length));
    }
    void drawCC(long now,boolean force){
        int line=active(a.cues,now-a.delay);
        if(!force&&line==a.activeLine&&line==lastCcIndex)return;
        lastCcIndex=line;a.activeLine=line;
        if(line>=0)set(caption,a.cues.get(line).text);
        show(caption,line>=0&&a.ccOn&&a.track==-2&&!a.waiting&&!a.reading);
        if(subPage){
            adapter.notifyDataSetChanged();
            if(autoFollow&&line>=0&&(line<rows.getFirstVisiblePosition()||line>=rows.getLastVisiblePosition()-1))
                rows.setSelection(Math.max(0,line-1));
        }
    }
    void page(boolean lines){
        subPage=lines;autoFollow=true;rowsChanged();ensureCurrent();
    }
    void ensureCurrent(){
        int index=subPage?a.activeLine:a.current;rows.setSelection(Math.max(0,index-1));
    }
    void rowsChanged(){
        int n=a.selection.items.size(),k=a.cues.size();
        set(listLabel,"播放列表"+(n==0?"":"  "+n));
        listLabel.setContentDescription("播放列表，共 "+n+" 项");
        set(subtitleLabel,"字幕"+(k==0?"":"  "+k));
        subtitleLabel.setContentDescription("字幕，共 "+k+" 条，点击查看");
        listLabel.setTextColor(subPage?u.palette.dim:u.palette.accent);subtitleLabel.setTextColor(subPage?u.palette.accent:u.palette.dim);
        show(folderButton,!subPage);adapter.notifyDataSetChanged();
    }
    final Runnable fade=()->controls(false);
    void resetTip(){if(!holding)tip.setVisibility(GONE);}
    final Runnable hideTip=this::resetTip;
    void hint(String text,long life){
        if(holding&&life>0)return;
        tip.removeCallbacks(hideTip);set(tip,text);tip.setVisibility(VISIBLE);
        if(life>0)tip.postDelayed(hideTip,life);
    }
    void controls(boolean on){
        tools.removeCallbacks(fade);controlsShown=!a.full||on;
        show(header,controlsShown);show(tools,controlsShown);placeCaption();
        if(on)hideLater();
    }
    void hideLater(){
        tools.removeCallbacks(fade);
        if(!a.full||holding||a.dragging||a.t==null||!a.t.playing||a.waiting)return;
        AccessibilityManager m=(AccessibilityManager)a.getSystemService(android.content.Context.ACCESSIBILITY_SERVICE);
        if(m==null||!m.isTouchExplorationEnabled())tools.postDelayed(fade,3200);
    }
    void describeGesture(){
        touch.setContentDescription("左右滑动预览和跳转，双击左右快退或快进十秒，长按临时 "+
                fmtRate(a.holdSpeed())+"，松手恢复");
    }
    private void clearMotion(){
        touch.removeCallbacks(holdAfterDelivery);
        motionPending=tracking=false;touch.setPressed(false);
    }
    void releaseGesture(){
        clearMotion();
        scrub.interrupt();releaseHold();gesturePlayer=null;
    }
    private void beginHold(){
        Transport player=gesturePlayer;
        if(!motionPending||holding||a.dragging||!a.visible||!a.inPlayer||a.reading||a.waiting||
                player==null||player!=a.t||!player.readyToHold()||!touch.isPressed()||!a.hasWindowFocus())return;
        boolean paused=player.paused;
        if(paused){
            player.resume();
            if(player!=a.t||player.paused||!motionPending||!a.visible)return;
        }
        tracking=false;holding=true;holdFromPause=paused;
        controls(false);player.boost(true);updateSpeed();
        hint(fmtRate(a.holdSpeed())+(paused?"  ·  松手暂停":"  ·  松手恢复"),0);
        touch.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
    }
    private void releaseHold(){
        if(!holding)return;
        boolean pause=holdFromPause;
        holding=holdFromPause=false;
        tip.removeCallbacks(hideTip);tip.setVisibility(GONE);
        Transport player=gesturePlayer;
        if(player!=null&&player==a.t){
            player.boost(false);
            if(pause&&!player.paused&&!player.ended)player.pause(true);
        }
        updateSpeed();hideLater();
    }
    @SuppressLint("ClickableViewAccessibility")
    private void gestures(){
        final int threshold=Math.max(dp(9),ViewConfiguration.get(a).getScaledTouchSlop());
        GestureDetector detector=new GestureDetector(a,new GestureDetector.SimpleOnGestureListener(){
            private boolean ignore;
            private long holdNotBefore;
            @Override public boolean onDown(MotionEvent e){
                ignore=a.dragging;
                // After rotation or a busy frame, DOWN may arrive with an old
                // event timestamp. Give the next MOVE a full chance to claim
                // a swipe even if the system's long-press timer already expired.
                holdNotBefore=SystemClock.uptimeMillis()+ViewConfiguration.getLongPressTimeout();
                return true;
            }
            @Override public void onLongPress(MotionEvent e){
                if(!ignore&&motionPending){
                    touch.postDelayed(holdAfterDelivery,Math.max(0L,holdNotBefore-SystemClock.uptimeMillis()));
                }
                ignore=true;
            }
            @Override public boolean onSingleTapConfirmed(MotionEvent e){
                if(!ignore&&!a.dragging&&a.visible&&a.inPlayer)touch.performClick();
                return true;
            }
            @Override public boolean onDoubleTap(MotionEvent e){
                if(a.dragging)return true;
                float x=e.getX()/Math.max(1,touch.getWidth());
                if(x<.36f)a.jump(-10000);else if(x>.64f)a.jump(10000);else a.toggle();
                return true;
            }
        });
        describeGesture();
        touch.setOnClickListener(v->{if(a.full)controls(!controlsShown);else a.toggle();});
        touch.setOnTouchListener((v,e)->{
            int action=e.getActionMasked();
            if(action==MotionEvent.ACTION_DOWN){
                touch.removeCallbacks(holdAfterDelivery);
                releaseHold();gesturePlayer=a.t;
                touch.setPressed(true);swipeFrom=e.getX();swipeY=e.getY();
                tracking=motionPending=!a.dragging;
            }
            // The first horizontal drag claims the gesture before the hold timeout.
            // Once a hold is active it cannot turn into a seek.
            if(action==MotionEvent.ACTION_MOVE&&tracking&&!holding&&e.getPointerCount()==1){
                float dx=e.getX()-swipeFrom,dy=e.getY()-swipeY;
                if(motionPending&&Math.max(Math.abs(dx),Math.abs(dy))>=threshold){
                    motionPending=false;
                    touch.removeCallbacks(holdAfterDelivery);
                    MotionEvent cancel=MotionEvent.obtain(e);
                    cancel.setAction(MotionEvent.ACTION_CANCEL);
                    detector.onTouchEvent(cancel);cancel.recycle();
                    tracking=Math.abs(dx)>=1.3f*Math.abs(dy)&&scrub.begin(true);
                }
                if(scrub.swiping())scrub.slide(dx);
            }
            if(motionPending||action==MotionEvent.ACTION_CANCEL||action==MotionEvent.ACTION_POINTER_DOWN)
                detector.onTouchEvent(e);
            if(action==MotionEvent.ACTION_CANCEL||action==MotionEvent.ACTION_UP||action==MotionEvent.ACTION_POINTER_DOWN){
                boolean commit=action==MotionEvent.ACTION_UP;
                if(scrub.swiping()){
                    if(commit)scrub.slide(e.getX()-swipeFrom);
                    scrub.finish(commit,true);
                }
                clearMotion();releaseHold();gesturePlayer=null;
            }
            return true;
        });
    }
    final class Holder {
        LinearLayout wrap;TextView num,name,small,badge;
        Holder(){
            wrap=u.pad(u.row(),8,9,10,9);wrap.setMinimumHeight(dp(59));
            num=u.add(wrap,u.center("",13,u.palette.dim,false),36,WRAP);
            u.gap(wrap,6);LinearLayout content=u.add(wrap,u.col(),0,WRAP,1);
            name=u.fill(content,u.label("",15,u.palette.text,false));
            small=u.fill(content,u.pad(u.line("",12,u.palette.dim,false),0,4,0,0));
            badge=u.add(wrap,u.pad(u.center("",11,u.palette.accent,false),7,4,7,4),WRAP,WRAP);
            wrap.setTag(this);
        }
    }
    final class VideoAdapter extends BaseAdapter {
        @Override public int getCount(){return subPage?Math.max(1,a.cues.size()):a.selection.items.size();}
        @Override public Object getItem(int p){return subPage?(a.cues.isEmpty()?null:a.cues.get(p)):a.selection.items.get(p);}
        @Override public long getItemId(int p){return p;}
        @Override public View getView(int pos,View convert,ViewGroup parent){
            Holder h=convert==null?new Holder():(Holder)convert.getTag();
            boolean selected=subPage?a.activeLine==pos:pos==a.current;
            String prefix="",text="",detail="",badge="";
            if(subPage){
                if(a.cues.isEmpty()){
                    text="还没有可查看的文字字幕";detail="点这里生成或导入字幕";prefix="CC";
                }else{
                    Cue cue=a.cues.get(pos);text=cue.text;prefix=clock(cue.a);
                }
            }else{
                Movie m=a.selection.items.get(pos);text=m.name;
                prefix=selected&&a.t!=null&&a.t.playing?"▶":String.valueOf(pos+1);
                Job j=SubtitleService.lookup(m);
                if(j!=null&&j.busy())badge=j.status==SubtitleService.WAITING?"排队":"生成中";
                else if(j!=null&&j.needsModel())badge="待下载";
                else if(a.lib.available(m)||selected&&!a.cues.isEmpty())badge="字幕";
                else if(j!=null&&j.status==SubtitleService.ERROR)badge="重试";
                detail=m.subfolder;
                if(!selected&&prefs.getBoolean("resume",true)){
                    long last=prefs.getLong(a.lib.positionKey(m),0);
                    if(last>0)detail+=(detail.isEmpty()?"":"  ·  ")+"上次看到 "+clock(last);
                }
                if(selected&&detail.isEmpty())detail= a.waiting?"准备播放":a.t!=null&&a.t.playing?"正在播放":"已选中";
            }
            h.small.setTextColor(u.palette.dim);h.badge.setTextColor(u.palette.accent);
            h.wrap.setBackground(u.round(selected?u.palette.selected:0,12));
            h.num.setLayoutParams(new LinearLayout.LayoutParams(dp(subPage?(prefix.length()>5?63:49):31),WRAP));
            h.num.setTextColor(selected?u.palette.accent:u.palette.dim);h.num.setText(prefix);h.num.setTextSize(subPage?12:13);
            h.name.setText(text);h.name.setTextColor(selected?u.palette.accent:u.palette.text);h.name.setMaxLines(subPage?9:1);
            h.name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            show(h.small,!detail.isEmpty());h.small.setText(detail);
            show(h.badge,!badge.isEmpty());h.badge.setText(badge);h.badge.setBackground(u.round(selected?0x2214cbae:u.palette.tile,7));
            return h.wrap;
        }
    }
}
