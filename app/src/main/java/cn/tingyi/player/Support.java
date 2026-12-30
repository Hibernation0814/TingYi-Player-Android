package cn.tingyi.player;

import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.net.Uri;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import static cn.tingyi.player.Ui.*;

/** A voluntary, local-only support sheet. No payment SDK, network access, or gate on playback. */
final class Support {
    static final int WECHAT=14, ALIPAY=15;
    private static int source(int which){
        if(which==WECHAT)return R.raw.ty_wechat;
        if(which==ALIPAY)return R.raw.ty_alipay;
        throw new IllegalArgumentException();
    }
    private static String label(int which){return which==WECHAT?"微信支付":"支付宝";}
    private final MainActivity a;
    private final Ui u;
    private final TextView wechat,alipay,note;
    private final CodeView code;
    private int selected;
    static void show(MainActivity a){
        try{new Support(a);}catch(IOException|RuntimeException ex){a.toast("暂时无法加载赞助码");}
    }
    private Support(MainActivity a)throws IOException{
        this.a=a;u=a.ui;
        Ui.Sheet s=u.sheet("自愿赞助","所有功能都能免费使用。谢谢你支持听译播放器。");
        LinearLayout tabs=u.pad(u.row(),3,3,3,3);tabs.setBackground(u.round(u.palette.bg,14));
        u.add(s.body,tabs,MATCH,47);
        wechat=u.add(tabs,u.center("微信支付",14,u.palette.secondary,true),0,MATCH,1);
        alipay=u.add(tabs,u.center("支付宝",14,u.palette.secondary,true),0,MATCH,1);
        u.tap(wechat,"微信支付",()->switchTo(WECHAT),0,10);
        u.tap(alipay,"支付宝",()->switchTo(ALIPAY),0,10);
        u.gap(s.body,16);
        code=new CodeView(a);
        int shortSide=Math.min(a.getResources().getDisplayMetrics().widthPixels,a.getResources().getDisplayMetrics().heightPixels);
        int edge=Math.min(u.dp(232),Math.max(u.dp(150),shortSide-u.dp(64)));
        LinearLayout.LayoutParams dims=new LinearLayout.LayoutParams(edge,edge);
        dims.gravity=Gravity.CENTER_HORIZONTAL;s.body.addView(code,dims);
        u.gap(s.body,12);
        note=u.fill(s.body,u.label("",13,u.palette.secondary,false));note.setGravity(Gravity.CENTER);
        u.gap(s.body,14);
        u.add(s.body,u.textAction("保存二维码",u.palette.accent,u.palette.selected,12,14,()->{
            Intent create=new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE);
            create.setType("image/png");
            create.putExtra(Intent.EXTRA_TITLE,"听译播放器-"+label(selected)+"赞助码.png");
            a.launchPicker(create,selected);
        }),MATCH,45);
        u.gap(s.body,8);
        TextView line=u.fill(s.body,u.label("请在付款页面核对收款方和金额。",12,u.palette.dim,false));line.setGravity(Gravity.CENTER);
        select(WECHAT);s.show();
    }
    private void switchTo(int which){
        if(which==selected)return;
        try{select(which);}catch(IOException|RuntimeException ex){a.toast("暂时无法切换赞助码");}
    }
    private void select(int which)throws IOException{
        String[] data=read(a,which);
        selected=which;code.rows=data;code.invalidate();
        code.setContentDescription(label(which)+"赞助码");
        tab(wechat,which==WECHAT);tab(alipay,which==ALIPAY);
        note.setText(which==WECHAT?"用微信扫一扫，或保存后从相册识别":"用支付宝扫一扫，或保存后从相册识别");
    }
    private void tab(TextView v,boolean chosen){
        v.setSelected(chosen);v.setTextColor(chosen?u.palette.accent:u.palette.secondary);v.setBackground(u.round(chosen?u.palette.selected:0,10));
    }
    private static String[] read(Context app,int which)throws IOException{
        ArrayList<String> rows=new ArrayList<>();
        try(BufferedReader r=new BufferedReader(new InputStreamReader(
                app.getResources().openRawResource(source(which)),StandardCharsets.US_ASCII))){
            String line;while((line=r.readLine())!=null)rows.add(line);
        }
        if(rows.size()<29||rows.size()>200)throw new IOException();
        for(String row:rows)if(row.length()!=rows.size()||!row.matches("[01]+"))throw new IOException();
        return rows.toArray(new String[0]);
    }
    // Paint integer modules with a five-module white margin. Include no avatar or overlay.
    private static void drawCode(Canvas canvas,Paint ink,String[] rows,int width,int height){
        canvas.drawColor(Color.WHITE);
        if(rows==null)return;
        int n=rows.length,unit=Math.min(width,height)/n;
        int left=(width-unit*n)/2,top=(height-unit*n)/2;
        for(int y=0;y<n;y++)for(int x=0;x<n;){
            if(rows[y].charAt(x)=='0'){x++;continue;}
            int first=x;while(x<n&&rows[y].charAt(x)=='1')x++;
            canvas.drawRect(left+first*unit,top+y*unit,left+x*unit,top+(y+1)*unit,ink);
        }
    }
    private static final class CodeView extends View {
        final Paint ink=new Paint(0);
        String[] rows;
        CodeView(Context c){super(c);ink.setColor(Color.BLACK);}
        @Override protected void onDraw(Canvas canvas){drawCode(canvas,ink,rows,getWidth(),getHeight());}
    }
    static byte[] png(Context app,int which)throws IOException{
        String[] rows=read(app,which);
        int size=rows.length*18;
        Bitmap bitmap=Bitmap.createBitmap(size,size,Bitmap.Config.ARGB_8888);
        try(ByteArrayOutputStream out=new ByteArrayOutputStream()){
            drawCode(new Canvas(bitmap),new Paint(0),rows,size,size);
            if(!bitmap.compress(Bitmap.CompressFormat.PNG,100,out))throw new IOException();
            return out.toByteArray();
        }finally{bitmap.recycle();}
    }
    static void save(MainActivity a,int which,Uri uri){
        a.io.execute(()->{
            try{
                byte[] data=png(a.getApplicationContext(),which);
                a.lib.export(uri,data);a.message("已保存"+label(which)+"二维码");
            }catch(IOException|RuntimeException|OutOfMemoryError ex){a.message("保存失败，请选择可写位置");}
        });
    }
}
