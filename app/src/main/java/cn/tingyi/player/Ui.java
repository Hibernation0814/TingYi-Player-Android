package cn.tingyi.player;

import android.app.*;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.*;
import android.os.Build;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.*;
import android.widget.*;

/** Small, native views shared by the library, controls and sheets. */
final class Ui {
    Appearance palette;
    static final int MATCH=-1,WRAP=-2;
    final Activity a;float density;
    Ui(Activity context,boolean dark){a=context;palette=Appearance.of(dark);density=a.getResources().getDisplayMetrics().density;}
    int dp(float f){return Math.round(f*density);}
    int unit(int n){return n<0?n:dp(n);}
    static GradientDrawable solid(int color,float radius){
        GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(radius);return d;
    }
    GradientDrawable round(int color,float radius){return solid(color,dp(radius));}
    GradientDrawable stroke(int color,float radius,int edge){
        GradientDrawable d=round(color,radius);d.setStroke(Math.max(1,dp(.8f)),edge);return d;
    }
    GradientDrawable gradient(int c1,int c2,float radius,GradientDrawable.Orientation direction){
        GradientDrawable g=new GradientDrawable(direction,new int[]{c1,c2});g.setCornerRadius(dp(radius));return g;
    }
    LinearLayout row(){
        LinearLayout l=new LinearLayout(a);l.setOrientation(LinearLayout.HORIZONTAL);l.setGravity(Gravity.CENTER_VERTICAL);return l;
    }
    LinearLayout col(){
        LinearLayout l=new LinearLayout(a);l.setOrientation(LinearLayout.VERTICAL);return l;
    }
    TextView label(String s,int sp,int color,boolean bold){
        return styleLabel(new TextView(a),s,sp,color,bold);
    }
    private TextView styleLabel(TextView t,String s,int sp,int color,boolean bold){
        t.setText(s);t.setTextSize(TypedValue.COMPLEX_UNIT_SP,sp);
        t.setTextColor(color);t.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);
        t.setIncludeFontPadding(false);t.setLineSpacing(dp(2),1f);
        if(bold)t.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL),Typeface.BOLD);
        return t;
    }
    // A fine contour touches only the glyphs. Video should stay visible between
    // words and buttons, even against white frames or letterboxed material.
    static final int EDGE=0xbb071019;
    static class VideoText extends TextView {
        boolean edge;
        VideoText(Context context){super(context);}
        void outline(boolean on){if(edge!=on){edge=on;invalidate();}}
        @Override protected void onDraw(Canvas c){
            android.text.Layout l=getLayout();
            if(edge&&l!=null&&l.getLineCount()>0&&length()>0){
                Paint pen=l.getPaint();
                int color=pen.getColor();float width=pen.getStrokeWidth();
                Paint.Style style=pen.getStyle();Paint.Join join=pen.getStrokeJoin();
                int save=c.save();
                try{
                    pen.setColor(EDGE);pen.setStrokeWidth(1.18f*getResources().getDisplayMetrics().density);
                    pen.setStyle(Paint.Style.STROKE);pen.setStrokeJoin(Paint.Join.ROUND);
                    c.translate(getCompoundPaddingLeft(),getBaseline()-l.getLineBaseline(0));
                    l.draw(c);
                }finally{
                    c.restoreToCount(save);
                    pen.setColor(color);pen.setStrokeWidth(width);pen.setStrokeJoin(join);pen.setStyle(style);
                }
            }
            super.onDraw(c);
        }
    }
    VideoText videoText(String s,int sp,int color,boolean bold,boolean center){
        VideoText v=new VideoText(a);
        styleLabel(v,s,sp,color,bold);v.setSingleLine();v.setEllipsize(TextUtils.TruncateAt.END);
        if(center)v.setGravity(Gravity.CENTER);
        return v;
    }
    TextView line(String s,int sp,int color,boolean bold){
        TextView v=label(s,sp,color,bold);v.setMaxLines(1);v.setSingleLine();v.setEllipsize(TextUtils.TruncateAt.END);return v;
    }
    TextView center(String text,int size,int color,boolean bold){
        TextView v=line(text,size,color,bold);v.setGravity(Gravity.CENTER);return v;
    }
    <T extends View> T pad(T v,int l,int t,int r,int b){v.setPadding(dp(l),dp(t),dp(r),dp(b));return v;}
    <T extends View> T add(LinearLayout l,T v,int w,int h,float wt){
        l.addView(v,new LinearLayout.LayoutParams(unit(w),unit(h),wt));return v;
    }
    <T extends View> T add(LinearLayout l,T v,int w,int h){return add(l,v,w,h,0);}
    <T extends View> T fill(LinearLayout l,T v){return add(l,v,MATCH,WRAP);}
    <T extends View> T layer(FrameLayout f,T v,int w,int h,int gravity){
        f.addView(v,new FrameLayout.LayoutParams(unit(w),unit(h),gravity));return v;
    }
    void gap(LinearLayout parent,int n){add(parent,new Space(a),parent.getOrientation()==LinearLayout.HORIZONTAL?n:1,parent.getOrientation()==LinearLayout.HORIZONTAL?1:n);}
    void flex(LinearLayout parent){add(parent,new Space(a),0,0,1);}
    View rule(LinearLayout l){
        View h=new View(a);h.setBackgroundColor(palette.line);l.addView(h,new LinearLayout.LayoutParams(MATCH,Math.max(1,dp(.65f))));return h;
    }
    <T extends View> T tap(T v,String desc,Runnable action,int bg,int corner){
        return tap(v,desc,action,round(bg,corner),corner);
    }
    <T extends View> T tap(T v,String desc,Runnable action,Drawable bg,int corner){
        RippleDrawable ripple=new RippleDrawable(ColorStateList.valueOf(palette.dark?0x336feace:0x20007964),bg,round(Color.WHITE,corner));
        v.setBackground(ripple);
        v.setContentDescription(desc);v.setFocusable(true);
        v.setOnClickListener(view->action.run());return v;
    }
    TextView textAction(String s,int color,int bg,int radius,int size,Runnable action){
        TextView t=pad(center(s,size,color,true),12,0,12,0);t.setMinHeight(dp(44));return tap(t,s,action,bg,radius);
    }
    Glyph glyph(String name,int color,int size){return new Glyph(a,name,color,dp(size));}
    Glyph button(String icon,String desc,int color,int size,Runnable action){
        Glyph g=glyph(icon,color,size);g.setMinimumHeight(dp(44));g.setMinimumWidth(dp(44));return tap(g,desc,action,0x00000000,26);
    }
    LinearLayout action(String icon,String name,boolean primary,Runnable run){
        LinearLayout l=row();l.setGravity(Gravity.CENTER);int color=primary?palette.onAccent:palette.text;
        add(l,glyph(icon,color,21),24,28);gap(l,7);add(l,center(name,16,color,true),WRAP,WRAP);
        l.setMinimumHeight(dp(52));return tap(l,name,run,primary?palette.accent:palette.tile,15);
    }
    View appearanceButton(Runnable act){
        FrameLayout touch=new FrameLayout(a);
        LinearLayout track=row();
        track.setGravity(Gravity.CENTER);
        track.setBackground(stroke(palette.card,18,palette.outline));
        for(int i=0;i<2;i++){
            boolean selected=palette.dark==(i==1);
            if(i==1)gap(track,4);
            Glyph glyph=glyph(i==0?"sun":"moon",selected?palette.onAccent:palette.secondary,17);
            if(selected)glyph.setBackground(round(palette.accent,16));
            add(track,glyph,27,27);
        }
        layer(touch,track,66,35,Gravity.CENTER);
        String label=palette.dark?"切换到浅色模式":"切换到深色模式";
        if(Build.VERSION.SDK_INT>=30)touch.setStateDescription(palette.dark?"深色模式":"浅色模式");
        touch.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        return tap(touch,label,act,0,23);
    }
    void retintButton(View view,int color,int radius){
        view.setBackground(new RippleDrawable(ColorStateList.valueOf(palette.dark?0x336feace:0x20007964),
                round(color,radius),round(Color.WHITE,radius)));
    }
    static class Glyph extends View {
        String kind;int color,size;
        private boolean edge;
        void outline(boolean on){if(edge!=on){edge=on;invalidate();}}
        final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        final Path path=new Path();
        Glyph(Context c){this(c,"film",Appearance.DARK.text,Math.round(24*c.getResources().getDisplayMetrics().density));}
        Glyph(Context c,String kind,int color,int px){super(c);this.kind=kind;this.color=color;this.size=px;setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);}
        void icon(String value){if(!value.equals(kind)){kind=value;invalidate();}}
        void tint(int value){if(color!=value){color=value;invalidate();}}
        @Override public void setContentDescription(CharSequence s){
            super.setContentDescription(s);setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        }
        private void lines(Canvas c,float... pts){
            path.reset();path.moveTo(pts[0],pts[1]);for(int k=2;k<pts.length;k+=2)path.lineTo(pts[k],pts[k+1]);c.drawPath(path,p);
        }
        private void triangle(Canvas c,float x,float y,float r){
            path.reset();path.moveTo(x-r*.55f,y-r*.8f);path.lineTo(x+r*.75f,y);path.lineTo(x-r*.55f,y+r*.8f);path.close();
            p.setStyle(Paint.Style.FILL_AND_STROKE);c.drawPath(path,p);p.setStyle(Paint.Style.STROKE);
        }
        private void box(Canvas c,float x,float y,float w,float h,float r){c.drawRoundRect(x,y,x+w,y+h,r,r,p);}
        @Override protected void onDraw(Canvas c){
            super.onDraw(c);
            if(edge)drawIcon(c,EDGE,1.12f);
            drawIcon(c,color,0);
        }
        private void drawIcon(Canvas c,int ink,float extra){
            float unit=Math.min(size,Math.min(getWidth(),getHeight()))/24f;
            c.save();c.translate((getWidth()-24*unit)/2f,(getHeight()-24*unit)/2f);c.scale(unit,unit);
            p.reset();p.setAntiAlias(true);p.setColor(ink);p.setStrokeWidth(1.8f+extra);p.setStyle(Paint.Style.STROKE);
            p.setStrokeCap(Paint.Cap.ROUND);p.setStrokeJoin(Paint.Join.ROUND);
            switch(kind){
                case "sun":
                    c.drawCircle(12,12,4,p);
                    for(int k=0;k<8;k++){
                        double angle=k*Math.PI/4;
                        float ax=(float)Math.cos(angle),ay=(float)Math.sin(angle);
                        c.drawLine(12+7.6f*ax,12+7.6f*ay,12+10*ax,12+10*ay,p);
                    }
                    break;
                case "moon":
                    path.reset();path.moveTo(20.6f,14.3f);
                    path.cubicTo(13.7f,16.4f,7.6f,10.3f,9.7f,3.4f);
                    path.cubicTo(4.1f,4.8f,1.2f,11.3f,4.2f,16.5f);
                    path.cubicTo(8.2f,23.4f,18.4f,22.2f,20.6f,14.3f);
                    path.close();c.drawPath(path,p);break;
                case "mark":
                    p.setStyle(Paint.Style.FILL);box(c,1,1,22,20,6);lines(c,8,19,8,24,14,19);p.setStyle(Paint.Style.STROKE);p.setColor(ink==Appearance.DARK.accent?Appearance.DARK.onAccent:Appearance.LIGHT.onAccent);p.setStrokeWidth(1.55f);
                    for(int k=0;k<5;k++){float len=5-Math.abs(k-2)*1.8f;lines(c,5+3.5f*k,11-len,5+3.5f*k,11+len);}break;
                case "wave":
                    for(int k=0;k<5;k++){float len=9-Math.abs(k-2)*3.2f;lines(c,3+k*4.5f,12-len,3+k*4.5f,12+len);}break;
                case "play":triangle(c,12.5f,12,8);break;
                case "pause":p.setStyle(Paint.Style.FILL);box(c,5,4,5,16,1.6f);box(c,14,4,5,16,1.6f);break;
                case "prev":c.rotate(180,12,12);
                case "next":triangle(c,10,12,7.2f);p.setStrokeWidth(2.8f+extra);lines(c,18,5.5f,18,18.5f);break;
                case "back10":case "ahead10":
                    c.save();if(kind.equals("ahead10"))c.scale(-1,1,12,12);
                    c.drawArc(3,4,21,22,212,304,false,p);lines(c,4,2,4,8,10,8);c.restore();
                    p.setStyle(extra>0?Paint.Style.FILL_AND_STROKE:Paint.Style.FILL);p.setStrokeWidth(extra);p.setTextAlign(Paint.Align.CENTER);p.setTextSize(8.8f);p.setTypeface(Typeface.DEFAULT_BOLD);c.drawText("10",12.1f,16.7f,p);break;
                case "expand":case "collapse":
                    for(int i=0;i<4;i++){
                        if(kind.equals("expand"))lines(c,3,9,3,4,8,4);else lines(c,3,8,8,8,8,3);
                        c.rotate(90,12,12);
                    }break;
                case "cc":
                    box(c,2,4.5f,20,15,3);p.setStyle(extra>0?Paint.Style.FILL_AND_STROKE:Paint.Style.FILL);p.setStrokeWidth(extra);p.setTextAlign(Paint.Align.CENTER);
                    p.setTextSize(10.7f);p.setTypeface(Typeface.DEFAULT_BOLD);c.drawText("CC",12,15.8f,p);break;
                case "gear":
                    c.drawCircle(12,12,7.2f,p);c.drawCircle(12,12,2.7f,p);p.setStrokeWidth(3+extra);
                    for(int i=0;i<8;i++){lines(c,12,3,12,4.6f);c.rotate(45,12,12);}break;
                case "folder":
                    lines(c,4,5,9,5,11,7.5f,20,7.5f,21,8.5f,21,18,19,20,4,20,2.5f,18,2.5f,6.5f,4,5);lines(c,3,11,21,11);break;
                case "film":
                    box(c,2,4,20,16,3);p.setStrokeWidth(1.25f);triangle(c,12.5f,12,4.7f);break;
                case "list":
                    for(int i=0;i<3;i++){lines(c,4,6+i*6,4.5f,6+i*6);lines(c,9,6+i*6,20,6+i*6);}break;
                case "open": case "add":
                    lines(c,5,12,19,12);lines(c,12,5,12,19);break;
                case "back":lines(c,11,5,4,12,11,19);lines(c,5,12,20,12);break;
                case "right":lines(c,9,6,15,12,9,18);break;
                case "down":lines(c,6,9,12,15,18,9);break;
                case "check":lines(c,4,13,9,18,20,6);break;
                case "more":
                    p.setStyle(Paint.Style.FILL);for(int k=0;k<3;k++)c.drawCircle(5+7*k,12,1.7f,p);break;
                case "close":lines(c,6,6,18,18);lines(c,6,18,18,6);break;
                case "edit":lines(c,4,20,5,15,16,4,20,8,9,19,4,20);lines(c,13,7,17,11);break;
                case "download":
                    lines(c,3,16,3,20,21,20,21,16);
                    lines(c,12,3,12,15);lines(c,7,10,12,15,17,10);break;
                case "export":lines(c,3,15,3,20,21,20,21,15);lines(c,12,3,12,15);lines(c,7,8,12,3,17,8);break;
                case "order":lines(c,4,5,20,5);lines(c,4,11,16,11);lines(c,4,17,19,17);lines(c,15,13,19,17,15,21);break;
                case "refresh":c.drawArc(3,3,21,21,-45,280,false,p);lines(c,14,2,19,5,15,9);break;
                case "rotate":c.save();c.rotate(-35,12,12);box(c,7,4,10,16,2);c.restore();lines(c,15,3,21,3,21,9);lines(c,9,21,3,21,3,15);break;
                case "heart":
                    path.reset();path.moveTo(12,21);path.cubicTo(9,18,2.5f,13.6f,2.5f,8.6f);
                    path.cubicTo(2.5f,3,8.6f,1.7f,12,6.1f);path.cubicTo(15.4f,1.7f,21.5f,3,21.5f,8.6f);
                    path.cubicTo(21.5f,13.6f,15,18,12,21);path.close();c.drawPath(path,p);break;
                case "speed":
                    c.drawArc(2,3,22,23,145,250,false,p);lines(c,12,13,17.4f,7.6f);
                    c.drawCircle(12,13,1.35f,p);lines(c,4,13,5,13);lines(c,6.3f,7.5f,7.2f,8.4f);lines(c,12,5,12,6);
                    lines(c,19,13,20,13);break;
                case "history":c.drawCircle(12,12,9,p);lines(c,12,6,12,12,16,14);break;
                case "sliders":lines(c,3,7,9,7);lines(c,15,7,21,7);c.drawCircle(12,7,3,p);lines(c,3,17,12,17);lines(c,18,17,21,17);c.drawCircle(15,17,3,p);break;
                case "audio":lines(c,3,9,7,9,12,5,12,19,7,15,3,15,3,9);c.drawArc(7,7,17,17,-54,108,false,p);c.drawArc(3,3,21,21,-51,102,false,p);break;
                case "star":lines(c,13,2,10,10,3,12,10,15,12,22,15,15,22,12,15,9,13,2);break;
                default:c.drawCircle(12,12,8,p);
            }
            c.restore();
        }
    }
    static class Wave extends View {
        final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        final Path path=new Path();
        final boolean dark;
        public Wave(Context c){this(c,false);}
        Wave(Context c,boolean dark){super(c);this.dark=dark;setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);}
        @Override protected void onSizeChanged(int w,int h,int oldW,int oldH){
            super.onSizeChanged(w,h,oldW,oldH);
            path.reset();if(w<1||h<1)return;
            p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(Math.max(1,getResources().getDisplayMetrics().density*.78f));
            p.setShader(new LinearGradient(0,0,w,0,dark?new int[]{0x0066dbc0,0x2066dbc0,0x8966dbc0,0x3166dbc0}:new int[]{0x00007964,0x0b007964,0x62008879,0x2519929c},new float[]{0,.35f,.77f,1},Shader.TileMode.CLAMP));
            for(int i=0;i<21;i++){
                float k=i/20f;
                for(int j=0;j<=135;j++){
                    double x=j/135.0;
                    double envelope=Math.exp(-Math.pow((x-.72)/.35,2));
                    float yy=(float)(.68+.13*(k-.5)+envelope*(.115*Math.sin(11*x+1.4*k+1.6)+.16*Math.sin(6*x-3.1*k+1)+.09*Math.sin(x*19-1.6*k)));
                    if(j==0)path.moveTo(0,h*yy);else path.lineTo((float)(x*w),h*yy);
                }
            }
        }
        @Override protected void onDraw(Canvas canvas){
            canvas.drawPath(path,p);
        }
    }
    final class Sheet {
        final Dialog dialog;final LinearLayout body,whole;
        final ScrollView sv;
        private int listHeight;
        Sheet(String title,String desc){
            dialog=new Dialog(a,palette.dark?R.style.TingYiDark:R.style.TingYiTheme);
            dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
            Window window=dialog.getWindow();
            if(window==null)throw new IllegalStateException();
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));window.setGravity(Gravity.BOTTOM|Gravity.CENTER_HORIZONTAL);
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);window.setDimAmount(palette.dark?.56f:.33f);
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
            whole=pad(col(),18,8,18,16);
            // On edge-to-edge dialogs the last row must scroll clear of the system
            // navigation buttons (or gesture handle), in both screen orientations.
            if(Build.VERSION.SDK_INT>=30){
                whole.setOnApplyWindowInsetsListener((view,insets)->{
                    android.graphics.Insets safe=insets.getInsets(WindowInsets.Type.navigationBars()|WindowInsets.Type.displayCutout());
                    view.setPadding(dp(18)+safe.left,dp(8),dp(18)+safe.right,dp(16)+safe.bottom);
                    return insets;
                });
            }
            GradientDrawable surface=round(palette.sheet,23);
            float r=dp(23);surface.setCornerRadii(new float[]{r,r,r,r,0,0,0,0});whole.setBackground(surface);
            LinearLayout titleRow=row();add(titleRow,line(title,19,palette.text,true),0,52,1);
            add(titleRow,button("close","关闭",palette.secondary,21,this::close),44,44);fill(whole,titleRow);
            if(desc!=null&&!desc.isEmpty()){fill(whole,label(desc,13,palette.secondary,false));gap(whole,10);}
            sv=new ScrollView(a);sv.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
            body=col();sv.addView(body,new ScrollView.LayoutParams(MATCH,WRAP));
            whole.addView(sv,new LinearLayout.LayoutParams(MATCH,WRAP));
            dialog.setContentView(whole);
            if(Build.VERSION.SDK_INT>=29)whole.setForceDarkAllowed(false);
            dialog.setCanceledOnTouchOutside(true);
            dialog.setOnShowListener(d->{
                palette.bars(window,false,true);
                int height=a.getWindow().getDecorView().getHeight(),width=a.getWindow().getDecorView().getWidth();
                int max=(int)(height*.88f);
                window.setLayout(width>0?Math.min(width,dp(560)):MATCH,listHeight>0&&max>0?Math.min(max,listHeight):WRAP);
                if(listHeight>0)return;
                whole.post(()->{
                    if(max>dp(130)&&whole.getHeight()>=max)window.setLayout(Math.min(width,dp(560)),max);
                });
            });
        }
        void list(View header,ListView items,View action){
            listHeight=dp(216+Math.min(14,items.getCount())*70);whole.removeView(sv);
            fill(whole,header);gap(whole,5);add(whole,items,MATCH,0,1);
            gap(whole,6);add(whole,action,MATCH,48);
        }
        void close(){if(dialog.isShowing())dialog.dismiss();}
        Sheet header(String s){fill(body,pad(label(s,13,palette.accent,true),4,14,0,6));return this;}
        Sheet item(String icon,String name,String subtitle,boolean checked,Runnable action){
            LinearLayout r=pad(row(),6,8,6,8);r.setMinimumHeight(dp(52));
            if(icon!=null&&!icon.isEmpty()){add(r,glyph(icon,checked?palette.accent:palette.secondary,21),26,26);gap(r,12);}
            LinearLayout group=col();fill(group,label(name,15,checked?palette.accent:palette.text,checked));
            if(subtitle!=null&&!subtitle.isEmpty()){gap(group,4);fill(group,label(subtitle,12,palette.secondary,false));}
            add(r,group,0,WRAP,1);
            if(checked)add(r,glyph("check",palette.accent,21),26,26);
            else if(icon!=null)add(r,glyph("right",palette.dim,17),20,24);
            fill(body,tap(r,name+(checked?"，已选择":""),()->{close();action.run();},checked?palette.selected:0,12));gap(body,2);return this;
        }
        Sheet action(String icon,String name,String detail,Runnable run){return item(icon,name,detail,false,run);}
        Sheet choice(String name,boolean checked,Runnable run){return item(null,name,null,checked,run);}
        Sheet info(String text){fill(body,pad(label(text,14,palette.secondary,false),4,9,4,14));return this;}
        Sheet buttonRow(String icon,String text,Runnable task){
            gap(body,10);fill(body,actionView(icon,text,task));return this;
        }
        private View actionView(String icon,String text,Runnable task){return Ui.this.action(icon,text,true,()->{close();task.run();});}
        Sheet toggle(String name,String detail,boolean on,java.util.function.Consumer<Boolean> setter){
            LinearLayout r=pad(row(),4,8,4,8);LinearLayout left=col();fill(left,label(name,15,palette.text,false));
            if(detail!=null&&!detail.isEmpty()){gap(left,4);fill(left,label(detail,12,palette.secondary,false));}
            add(r,left,0,WRAP,1);gap(r,14);Switch sw=new Switch(a);palette.tint(sw);sw.setChecked(on);sw.setContentDescription(name);
            sw.setOnCheckedChangeListener((b,v)->setter.accept(v));add(r,sw,WRAP,46);r.setOnClickListener(v->sw.toggle());fill(body,r);return this;
        }
        void show(){if(!a.isFinishing()&&!a.isDestroyed())dialog.show();}
    }
    Sheet sheet(String title,String note){return new Sheet(title,note);}
}
