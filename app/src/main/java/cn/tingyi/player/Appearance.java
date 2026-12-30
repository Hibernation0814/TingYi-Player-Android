package cn.tingyi.player;

import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.ClipDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.view.Gravity;
import android.os.Build;
import android.view.View;
import android.view.Window;
import android.view.WindowInsetsController;
import android.widget.ProgressBar;
import android.widget.SeekBar;
import android.widget.Switch;

/** Only the UI around the movie changes. Video, previews and captions use
 * an independent, fixed palette so their contrast never depends on the page. */
final class Appearance {
    static final String KEY="darkAppearance15";
    static final Appearance LIGHT=new Appearance(false), DARK=new Appearance(true);
    final boolean dark;
    final int bg,card,tile,line,text,secondary,dim,accent,onAccent,selected,warning,blue,
            heroStart,heroEnd,track,outline,sheet;
    private Appearance(boolean night){
        dark=night;
        bg=night?0xff0d0f12:0xfff5f7f9;
        card=night?0xff191c21:Color.WHITE;
        tile=night?0xff272d35:0xffeef2f5;
        sheet=night?0xff1b1e23:Color.WHITE;
        line=night?0xff2b3038:0xffdee5ea;
        text=night?0xfff3f6fa:0xff15212c;
        secondary=night?0xffa9b6c5:0xff56687b;
        dim=night?0xff98a7b7:0xff627486;
        accent=night?0xff68e7c1:0xff007964;
        onAccent=night?0xff08271e:Color.WHITE;
        selected=night?0xff153a33:0xffe0f5ee;
        warning=night?0xffffb38e:0xffab4427;
        blue=night?0xff95c5fa:0xff205fa2;
        heroStart=night?0xff1c3435:0xffdcf5ed;
        heroEnd=night?0xff19222f:0xffedf4fe;
        track=night?0xff424d5b:0xffcedae1;
        outline=night?0xff3b424d:0xffcbd6df;
    }
    static Appearance of(boolean dark){return dark?DARK:LIGHT;}
    private static GradientDrawable line(int thickness,int color){
        GradientDrawable line=new GradientDrawable();
        line.setSize(thickness,thickness);
        line.setCornerRadius(thickness/2f);
        line.setColor(color);
        return line;
    }
    void slider(SeekBar bar,boolean full){
        // System tracks often attenuate the requested color twice. Draw only
        // the rails at their target contrast, retaining the native SeekBar
        // thumb, focus, keyboard and touch behavior.
        int fill=full?DARK.accent:accent;
        int rest=full?0x79e3edf5:dark?0xff617384:0xff8194a3;
        int px=Math.max(2,Math.round(bar.getResources().getDisplayMetrics().density*2.6f));
        LayerDrawable tracks=new LayerDrawable(new Drawable[]{
            line(px,rest),new ClipDrawable(line(px,fill),Gravity.START,ClipDrawable.HORIZONTAL)
        });
        tracks.setId(0,android.R.id.background);
        tracks.setId(1,android.R.id.progress);
        for(int i=0;i<2;i++){
            tracks.setLayerHeight(i,px);
            tracks.setLayerGravity(i,Gravity.FILL_HORIZONTAL|Gravity.CENTER_VERTICAL);
        }
        bar.setProgressDrawable(tracks);
        bar.setProgressTintList(ColorStateList.valueOf(fill));
        bar.setThumbTintList(ColorStateList.valueOf(fill));
        bar.setProgressBackgroundTintList(ColorStateList.valueOf(rest));
    }
    void spinner(ProgressBar bar){
        bar.setIndeterminateTintList(ColorStateList.valueOf(accent));
        bar.setProgressTintList(ColorStateList.valueOf(accent));
        bar.setProgressBackgroundTintList(ColorStateList.valueOf(track));
    }
    private static ColorStateList toggle(int on,int off){
        return new ColorStateList(new int[][]{new int[]{android.R.attr.state_checked},new int[]{}},new int[]{on,off});
    }
    void tint(Switch sw){
        sw.setThumbTintList(toggle(accent,dark?0xffbfc9d4:0xfffefefe));
        sw.setTrackTintList(toggle(dark?0xff31695d:0xff8ed8c5,dark?0xff515963:0xffa3b1bf));
    }
    @SuppressWarnings("deprecation")
    void bars(Window w,boolean full,boolean dialog){
        boolean light=!dark&&!full;
        if(Build.VERSION.SDK_INT>=29){
            w.setNavigationBarContrastEnforced(false);
            w.setStatusBarContrastEnforced(false);
        }
        w.setStatusBarColor(Build.VERSION.SDK_INT>=30||full||dialog?Color.TRANSPARENT:bg);
        w.setNavigationBarColor(Build.VERSION.SDK_INT>=30||full?Color.TRANSPARENT:dialog?sheet:bg);
        if(Build.VERSION.SDK_INT>=30){
            WindowInsetsController c=w.getInsetsController();
            if(c!=null){
                int top=WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS;
                int bottom=WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                c.setSystemBarsAppearance(light?bottom|(dialog?0:top):0,top|bottom);
            }
        }
        if(Build.VERSION.SDK_INT<=30){
            View root=w.getDecorView();
            int f=root.getSystemUiVisibility()&~(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR|View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
            if(light)f|=View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR|(dialog?0:View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
            root.setSystemUiVisibility(f);
        }
    }
}
