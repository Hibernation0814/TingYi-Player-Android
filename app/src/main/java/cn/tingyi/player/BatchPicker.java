package cn.tingyi.player;

import android.text.TextUtils;
import android.view.*;
import android.widget.*;
import java.util.*;
import static cn.tingyi.player.Library.Movie;
import static cn.tingyi.player.SubtitleService.Job;
import static cn.tingyi.player.Ui.*;

/** A virtualized list with a fixed action bar, including in landscape.
 * File metadata is collected off the UI thread, not for every recycled row. */
final class BatchPicker {
    final MainActivity a;final Ui u;
    final ArrayList<Movie> items;
    final boolean[] existing,locked;
    final BitSet chosen=new BitSet();
    private Ui.Sheet sheet;
    private TextView next;
    private final Rows adapter=new Rows();
    private int first;
    private int firstTop;
    BatchPicker(MainActivity activity,List<Movie> list){
        a=activity;u=a.ui;items=new ArrayList<>(list);
        int n=items.size();existing=new boolean[n];locked=new boolean[n];
    }
    void read(){
        for(int i=0;i<items.size();i++){
            Movie m=items.get(i);existing[i]=a.lib.available(m);
            Job j=SubtitleService.lookup(m);locked[i]=j!=null&&j.busy();
            if(!existing[i]&&!locked[i])chosen.set(i);
        }
    }
    void select(int mode){
        chosen.clear();
        if(mode!=0)for(int i=0;i<items.size();i++)if(!locked[i]&&(mode==2||!existing[i]))chosen.set(i);
        changed();
    }
    void changed(){
        int n=chosen.cardinality();
        String label=n==0?"请选择视频":"下一步  ·  已选 "+n+" 个";
        next.setText(label);next.setContentDescription(label);
        next.setEnabled(n>0);next.setAlpha(n>0?1f:.5f);adapter.notifyDataSetChanged();
    }
    void show(){
        if(a.idle())return;
        sheet=u.sheet("批量生成字幕",null);
        LinearLayout actions=u.row();
        String[] names={"仅选缺字幕","全选","清空"};
        int[] pick={1,2,0};
        for(int i=0;i<3;i++){
            int value=pick[i];if(i>0)u.gap(actions,6);
            TextView control=u.textAction(names[i],value==1?u.palette.accent:u.palette.text,value==1?u.palette.selected:u.palette.tile,11,13,()->select(value));
            control.setPadding(u.dp(3),0,u.dp(3),0);
            u.add(actions,control,0,42,i==0?1.55f:1f);
        }
        ListView list=new ListView(a);list.setDivider(null);list.setDividerHeight(u.dp(3));
        list.setAdapter(adapter);list.setClipToPadding(false);list.setPadding(0,u.dp(5),0,u.dp(5));
        list.setOnItemClickListener((p,v,i,id)->{
            if(!locked[i]){chosen.flip(i);changed();}
        });
        list.setSelectionFromTop(first,firstTop);
        next=u.textAction("下一步",u.palette.onAccent,u.palette.accent,14,16,()->{
            if(chosen.isEmpty())return;
            first=list.getFirstVisiblePosition();firstTop=list.getChildCount()>0?list.getChildAt(0).getTop()-list.getPaddingTop():0;
            sheet.close();configure();
        });
        sheet.list(actions,list,next);changed();sheet.show();
    }
    void configure(){
        int n=chosen.cardinality(),replace=0;
        ArrayList<Movie> movies=new ArrayList<>();
        for(int k=chosen.nextSetBit(0);k>=0;k=chosen.nextSetBit(k+1)){
            movies.add(items.get(k));if(existing[k])replace++;
        }
        String note=replace==0?"完成后可在「任务」里查看翻译方式和结果。":
            "其中 "+replace+" 个已有字幕。生成成功后将使用新字幕，保留原来的视频和外部字幕文件。";
        Ui.Sheet s=u.sheet("生成 "+n+" 个视频的字幕",note);
        Menus menus=a.menus;
        s.action("list","调整选择","已选 "+n+" / "+items.size()+" 个",this::show)
         .action("audio","视频语言",menus.get("lang",Captions.NAMES),()->menus.language(this::configure))
         .action("cc","生成内容",menus.get("output",Captions.OUTPUT),()->menus.output(this::configure))
         .action("wave","翻译方式",menus.route(),()->menus.chooseRoute(this::configure,false))
         .action("order","同时生成",menus.get("workers",Menus.WORKERS),()->menus.workers(this::configure))
         .toggle("快速识别","使用轻量模型，复杂对白可能听不准",a.prefs.getBoolean("light",false),v->a.save("light",v))
         .buttonRow("star",replace>0?"确认生成 "+n+" 个视频":"开始生成 "+n+" 个视频",()->a.queueBatch(movies))
         .show();
    }
    private final class Rows extends BaseAdapter {
        @Override public int getCount(){return items.size();}
        @Override public Movie getItem(int i){return items.get(i);}
        @Override public long getItemId(int i){return i;}
        @Override public boolean areAllItemsEnabled(){return false;}
        @Override public boolean isEnabled(int i){return !locked[i];}
        @Override public View getView(int i,View old,ViewGroup parent){
            Row row=old==null?new Row():(Row)old.getTag();
            Movie movie=items.get(i);boolean on=chosen.get(i);
            row.title.setText(movie.name);row.title.setTextColor(on?u.palette.accent:u.palette.text);
            String note=locked[i]?"已在任务中":existing[i]?"已有字幕 · 选中可重新生成":"缺少字幕";
            if(!movie.subfolder.isEmpty())note+="   ·   "+movie.subfolder;
            row.detail.setText(note);row.box.setAlpha(locked[i]?.58f:1f);
            row.box.setBackground(u.round(on?u.palette.selected:0,12));
            row.check.setBackground(on?u.round(u.palette.accent,12):u.stroke(0,12,u.palette.dim));
            row.check.tint(on?u.palette.onAccent:0x00000000);
            row.box.setContentDescription(movie.name+"，"+note+(on?"，已选中":"，未选中"));
            return row.box;
        }
    }
    private final class Row {
        final LinearLayout box=u.pad(u.row(),12,11,12,11);
        final TextView title,detail;
        final Glyph check;
        Row(){
            LinearLayout words=u.add(box,u.col(),0,WRAP,1);
            title=u.fill(words,u.line("",15,u.palette.text,true));title.setEllipsize(TextUtils.TruncateAt.MIDDLE);
            u.gap(words,5);detail=u.fill(words,u.line("",12,u.palette.secondary,false));u.gap(box,12);
            check=u.add(box,u.glyph("check",u.palette.onAccent,17),23,23);
            box.setTag(this);
        }
    }
}
