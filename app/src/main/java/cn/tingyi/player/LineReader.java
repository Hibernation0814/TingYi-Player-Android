package cn.tingyi.player;
import ai.onnxruntime.*;
import java.nio.*;
import java.util.*;
import static cn.tingyi.player.Captions.*;

/** Two bundled OCR networks. Input is a crop of the bottom of the frame in ARGB. */
final class LineReader implements AutoCloseable {
    private final OrtEnvironment env=OrtEnvironment.getEnvironment();
    private final OrtSession detector,reader;
    private final String[] dict;
    LineReader(byte[] det,byte[] rec,String alphabet)throws OrtException{
        String[] chars=alphabet.replace("\r","").split("\n");
        dict=new String[chars.length+2];System.arraycopy(chars,0,dict,1,chars.length);dict[dict.length-1]=" ";
        try(OrtSession.SessionOptions options=new OrtSession.SessionOptions()){
            options.setIntraOpNumThreads(2);options.setInterOpNumThreads(1);
            options.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT);
            detector=env.createSession(det,options);
            try{reader=env.createSession(rec,options);}catch(OrtException e){detector.close();throw e;}
        }
    }
    public void close()throws OrtException{
        try{reader.close();}finally{detector.close();}
    }
    static final class Box {
        int l,t,r,b,n;float score;
        Box(int x,int y){l=r=x;t=b=y;}
        int w(){return r-l+1;}int h(){return b-t+1;}
        void push(int x,int y,float p){l=Math.min(l,x);r=Math.max(r,x);b=Math.max(b,y);t=Math.min(t,y);score+=p;n++;}
        void join(Box o){l=Math.min(l,o.l);r=Math.max(r,o.r);t=Math.min(t,o.t);b=Math.max(b,o.b);n+=o.n;score+=o.score;}
        float priority(int W){float diff=Math.abs((l+r)*.5f/W-.5f);return (1-diff*2)*Math.min(w(),W*.57f)*(score/Math.max(n,1));}
    }
    static final class Guess {
        String text,language;float score;
        Guess(String s,float conf){text=s;language=guess(s);score=conf;}
    }
    private static int near32(int n){return Math.max(32,(n+16)/32*32);}
    static float mix(int a,int b,int c,int d,int shift,float fx,float fy){
        float u=((a>>shift)&255)*(1-fx)+((b>>shift)&255)*fx;
        float v=((c>>shift)&255)*(1-fx)+((d>>shift)&255)*fx;
        return (u*(1-fy)+v*fy)/255f;
    }
    static float[] normalized(int[] argb,int stride,int x0,int y0,int w,int h,int tw,int th,boolean detect){
        int n=tw*th;float[] dst=new float[n*3];
        for(int y=0; y<th;y++){
            float sy=Math.max(0,(y+.5f)*h/th-.5f);int ylo=(int)sy,yi=(y0+ylo)*stride,yn=(y0+Math.min(h-1,ylo+1))*stride;
            float fy=sy-ylo;
            for(int x=0;x<tw;x++){
                float sx=Math.max(0,(x+.5f)*w/tw-.5f);int lo=(int)sx,xn=x0+Math.min(w-1,lo+1);
                float fx=sx-lo;
                int aa=argb[yi+x0+lo],bb=argb[yi+xn],cc=argb[yn+x0+lo],dd=argb[yn+xn];
                float b=mix(aa,bb,cc,dd,0,fx,fy),g=mix(aa,bb,cc,dd,8,fx,fy),r=mix(aa,bb,cc,dd,16,fx,fy);
                int idx=y*tw+x;
                if(detect){
                    dst[idx]=(b-.485f)/.229f;dst[n+idx]=(g-.456f)/.224f;dst[n*2+idx]=(r-.406f)/.225f;
                }else{dst[idx]=2*b-1;dst[n+idx]=2*g-1;dst[n*2+idx]=2*r-1;}
            }
        }
        return dst;
    }
    float[] infer(OrtSession session,float[] x,int w,int h)throws OrtException{
        try(OnnxTensor t=OnnxTensor.createTensor(env,FloatBuffer.wrap(x),new long[]{1,3,h,w});
            OrtSession.Result res=session.run(Collections.singletonMap(session.getInputNames().iterator().next(),t))){
            FloatBuffer b=((OnnxTensor)res.get(0)).getFloatBuffer();float[] out=new float[b.remaining()];b.get(out);return out;
        }
    }
    static ArrayList<Box> regions(float[] probs,int w,int h){
        ArrayList<Box> boxes=new ArrayList<>();
        if(probs.length!=w*h)return boxes;
        byte[] visited=new byte[probs.length];int[] q=new int[probs.length];
        for(int i=0;i<probs.length;i++){
            if(visited[i]!=0||probs[i]<.31f)continue;
            int head=0,tail=1;q[0]=i;visited[i]=1;Box b=new Box(i%w,i/w);
            while(head<tail){
                int k=q[head++],x=k%w,y=k/w;b.push(x,y,probs[k]);
                for(int row=Math.max(0,y-1);row<=Math.min(h-1,y+1);row++)
                    for(int col=Math.max(0,x-1);col<=Math.min(w-1,x+1);col++){
                        int idx=row*w+col;
                        if(visited[idx]==0&&probs[idx]>=.31f){visited[idx]=1;q[tail++]=idx;}
                    }
            }
            if(b.h()>=4&&b.h()<h*.58&&b.w()>=4&&b.n>24&&b.score/b.n>.48f)boxes.add(b);
        }
        boxes.sort(Comparator.comparingInt(b->b.l));
        List<Box> joined=new ArrayList<>();
        for(Box b:boxes){
            boolean merged=false;
            for(Box prior:joined){
                if(Math.abs(b.b+b.t-prior.b-prior.t)<=Math.max(prior.h(),b.h())*.9f
                    &&b.l-prior.r<Math.max(prior.h(),b.h())*2.45f){
                    prior.join(b);merged=true;break;
                }
            }
            if(!merged)joined.add(b);
        }
        boxes.clear();
        for(Box b:joined){
            if(b.w()>=8&&b.w()>=b.h()*.52&&Math.abs((b.r+b.l)*.5f/w-.5)<.24&&b.h()<=h*.58)boxes.add(b);
        }
        boxes.sort((a,b)->Float.compare(b.priority(w),a.priority(w)));
        return boxes;
    }
    Guess recognize(int[] rgb,int W,int H,int w,int h,Box b)throws OrtException{
        int ex=Math.max(3,Math.round(.78f*b.h())),ey=Math.max(3,Math.round(.58f*b.h()));
        int x0=Math.max(0,(b.l-ex)*W/w),y0=Math.max(0,(b.t-ey)*H/h);
        int x1=Math.min(W,(b.r+ex+1)*W/w),y1=Math.min(H,(b.b+ey+1)*H/h);
        if(x1-x0<5||y1-y0<7)return null;
        int rw=Math.min(1152,Math.max(28,Math.round((x1-x0)*48f/(y1-y0))));
        float[] result=infer(reader,normalized(rgb,W,x0,y0,x1-x0,y1-y0,rw,48,false),rw,48);
        int prev=-1,count=0;double total=0;
        StringBuilder value=new StringBuilder();
        for(int i=0;i+dict.length<=result.length;i+=dict.length){
            int best=0;
            for(int k=1;k<dict.length;k++)if(result[i+k]>result[i+best])best=k;
            if(best!=prev&&best>0){value.append(dict[best]);count++;total+=result[i+best];}
            prev=best;
        }
        if(count==0||total/count<.72)return null;
        String s=value.toString().replace('’','\'').replaceAll("\\s+"," ").trim();
        if(key(s).length()<2||s.matches("(?i).*(?:www\\.|\\.com|\\.net|微信|扫码|公众号|https?:|抖音号|@).*"))return null;
        Guess g=new Guess(s,(float)(total/count));return g.language.matches("zh|en")?g:null;
    }
    Guess read(int[] rgb,int W,int H,String language)throws OrtException{
        float s=Math.min(1,Math.min(768f/W,352f/H));
        int w=near32(Math.round(W*s)),h=near32(Math.round(H*s));
        float[] result=infer(detector,normalized(rgb,W,0,0,W,H,w,h,true),w,h);
        ArrayList<Box> boxes=regions(result,w,h);Guess winner=null;Box best=null;
        for(int i=0;i<Math.min(4,boxes.size());i++){
            Box b=boxes.get(i);
            Guess g=recognize(rgb,W,H,w,h,b);
            if(g==null||(!language.equals("auto")&&!g.language.equals(language)))continue;
            if(winner==null||(!winner.language.equals("zh")&&g.language.equals("zh")&&g.score>.87)){
                winner=g;best=b;continue;
            }
            if(winner.language.equals(g.language)&&Math.abs(best.t-b.t)<Math.max(best.h(),b.h())*2.6f){
                String gap=g.language.equals("zh")?"":" ";
                String text=b.t<best.t?g.text+gap+winner.text:winner.text+gap+g.text;
                winner=new Guess(text,(g.score+winner.score)*.5f);break;
            }
        }
        return winner;
    }
}
