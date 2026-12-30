package cn.tingyi.player;

import java.io.*;
import java.nio.*;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.util.*;
import static cn.tingyi.player.Captions.*;

/**
 * Some Android extractors omit Matroska subtitles. Read just the uncompressed
 * text track, with block duration, on the generation worker. Ignore media and
 * attachments. Unsupported layouts fall back to platform extraction / libVLC.
 * https://www.matroska.org/technical/elements.html
 * https://www.matroska.org/technical/subtitles.html
 */
final class MkvText {
    interface Cancellation {void check()throws InterruptedException;}
    private final FileChannel file;
    private final Cancellation cancel;
    private final boolean chineseOnly;
    private final String requested;
    private final ByteBuffer buf=ByteBuffer.allocate(16384);
    private final ArrayList<Cue> rows=new ArrayList<>();
    private long window=-1,at,end;
    private long track,scale=1000000,defaultMs;
    private String lang="";
    private boolean styled;
    private int count,score,textSize;
    private MkvText(FileChannel f,Cancellation c,boolean cn,String preferred){
        file=f;cancel=c;chineseOnly=cn;requested=preferred;buf.limit(0);
    }
    static ArrayList<Cue> read(FileChannel file,boolean cn,String preferred,Cancellation c)throws IOException,InterruptedException{
        MkvText m=new MkvText(file,c,cn,preferred);c.check();m.parse(file.size());
        return timeline(m.rows,0);
    }
    private int octet()throws IOException{
        if(at<window||at>=window+buf.limit()){
            window=at;buf.clear();if(file.read(buf,window)<=0)throw new EOFException();buf.flip();
        }
        return buf.get((int)(at++-window))&255;
    }
    private long vint(boolean id,boolean length)throws IOException{
        int first=octet(),w=Integer.numberOfLeadingZeros(first)-23;
        if(w>(id?4:8))throw new IOException("Invalid EBML integer");
        long v=id?first:first&(255>>w);
        for(int i=1;i<w;i++)v=(v<<8)|octet();
        return length&&v==(1L<<(7*w))-1?-1:v;
    }
    private int next(long limit)throws IOException,InterruptedException{
        if((count++&255)==0)cancel.check();
        if(count>6000000)throw new IOException("Too many elements");
        int id=(int)vint(true,false);
        long n=vint(false,true);
        if(at>limit||n>limit-at||n<0&&id!=0x18538067)throw new IOException("Invalid element boundary");
        end=n<0?limit:at+n;
        return id;
    }
    private long number()throws IOException{
        if(end-at>8)throw new IOException("Invalid integer");
        long v=0;while(at<end)v=(v<<8)|octet();
        if(v<0)throw new IOException("Integer out of range");
        return v;
    }
    private String string(long stop,int limit)throws IOException{
        if(stop<=at||stop-at>limit)return "";
        byte[] b=new byte[(int)(stop-at)];
        for(int j=0;j<b.length;j++)b[j]=(byte)octet();
        return new String(b,StandardCharsets.UTF_8).replace("\0","").trim();
    }
    private void parse(long size)throws IOException,InterruptedException{
        if(size<12||octet()!=0x1A||octet()!=0x45||octet()!=0xDF||octet()!=0xA3)return;
        at=0;next(size);
        at=end;
        while(at<size){
            int key=next(size);
            if(key==0x18538067){segment(end);return;}
            at=end;
        }
    }
    private void segment(long limit)throws IOException,InterruptedException{
        while(at<limit){
            int key=next(limit);long stop=end;
            if(key==0x1549A966){
                while(at<stop){
                    if(next(stop)==0x2AD7B1){
                        scale=number();
                        if(scale==0||scale>1000000000)throw new IOException("Invalid timestamp scale");
                    }
                    at=end;
                }
            }else if(key==0x1654AE6B){
                while(at<stop){
                    int field=next(stop);long item=end;
                    if(field==0xAE)inspect(item);
                    at=item;
                }
                if(track==0)return;
            }else if(key==0x1F43B675){
                if(track==0)return;
                cluster(stop);
            }
            at=stop;
        }
    }
    private void inspect(long limit)throws IOException,InterruptedException{
        long id=0,kind=0,duration=0;boolean enabled=true,forced=false;
        String codec="",tag="",ietf="",name="";
        while(at<limit){
            switch(next(limit)){
                case 0xD7:id=number();break;
                case 0x83:kind=number();break;
                case 0xB9:if(number()==0)enabled=false;break;
                case 0x55AA:forced=number()>0;break;
                case 0x86:codec=string(end,90);break;
                case 0x22B59C:tag=string(end,60);break;
                case 0x22B59D:ietf=string(end,80);break;
                case 0x536E:name=string(end,512);break;
                case 0x23E383:duration=number()/1000000;break;
                case 0x6D80:enabled=false;break; // compressed or encrypted
            }
            at=end;
        }
        if(!enabled||kind!=17||id<=0||!codec.matches("S_TEXT/(UTF8|ASS|SSA|WEBVTT)|S_ASS|S_SSA"))return;
        String code=(ietf.isEmpty()?tag:ietf).toLowerCase(Locale.ROOT).split("[-_]",2)[0];
        if(code.matches("zh|chi|zho|chs|cht|yue|cmn")||name.matches(".*(中文|简体|繁体|簡體|繁體).*"))code="zh";
        else if(code.equals("jpn"))code="ja";else if(code.equals("kor"))code="ko";
        else if(code.equals("eng"))code="en";else if(code.equals("fra"))code="fr";
        else if(code.equals("spa"))code="es";else if(code.equals("deu"))code="de";
        if(chineseOnly&&(!chinese(code)||forced))return;
        int rank=!requested.equals("auto")&&code.startsWith(requested)?9:chinese(code)?6:3;
        if(forced)rank-=2;
        if(rank<=score)return;
        track=id;lang=code;score=rank;defaultMs=duration;
        styled=codec.endsWith("ASS")||codec.endsWith("SSA");
    }
    private void cluster(long limit)throws IOException,InterruptedException{
        long base=0;
        while(at<limit){
            int id=next(limit);long stop=end;
            if(id==0xE7)base=number();
            else if(id==0xA0)group(stop,base);
            else if(id==0xA3)block(stop,base,0);
            at=stop;
        }
    }
    private void group(long limit,long base)throws IOException,InterruptedException{
        long from=-1,to=0,len=0;
        while(at<limit){
            int id=next(limit);
            if(id==0xA1){from=at;to=end;}
            else if(id==0x9B)len=number();
            at=end;
        }
        if(from>=0){
            at=from;block(to,base,len);at=limit;
        }
    }
    private void block(long stop,long base,long duration)throws IOException{
        if(stop-at<4||vint(false,false)!=track||stop-at<3)return;
        int relative=(short)((octet()<<8)|octet());
        if((octet()&6)!=0)return; // laced blocks have multiple frames
        long ms=Math.round((base+(double)relative)*scale/1000000.0);
        if(ms<0||ms>3600000000L)return;
        String s=string(stop,12000);
        if(styled){
            int index=-1;
            for(int i=0;i<8;i++){index=s.indexOf(',',index+1);if(index<0)return;}
            s=s.substring(index+1);
        }
        s=clean(s.replace("\r",""));
        if(s.isEmpty()||s.length()>1600||s.contains("\ufffd"))return;
        long len=duration>0?Math.round(duration*(double)scale/1000000.0):defaultMs;
        if(len<=0)len=Math.min(4600,1300+s.length()*92L);
        if(len>3600000L)return;
        if((textSize+=s.length())>3*1024*1024||rows.size()>=60000)throw new IOException("Subtitle limit");
        rows.add(new Cue(ms,ms+len,s,lang.isEmpty()||lang.equals("und")?guess(s):lang));
    }
}
