package cn.tingyi.player;

import java.util.*;
import java.util.regex.*;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.*;

/** Self-contained, platform-neutral subtitle parsing, search and serialization. */
final class Captions {
    static final String[] LANGS={"auto","zh","yue","ja","en","ko","ru","es","fr","de","pt","it","ar","th","vi","id","tr","uk","hi"};
    static final String[] NAMES={"自动识别","普通话","粤语","日语","英语","韩语","俄语","西班牙语","法语","德语","葡萄牙语","意大利语","阿拉伯语","泰语","越南语","印尼语","土耳其语","乌克兰语","印地语"};
    static final String[] OUTPUT={"简体中文","中外双语","仅原文"};
    static final String[] SOURCE={"识别对白","细听对白","识别画面","翻译字幕"};
    static final float[] RATES={.5f,.75f,1f,1.25f,1.5f,1.75f,2f,2.5f,3f};
    static final int LIMIT=12*1024*1024;
    static String lang(String code){
        for(int i=0;i<LANGS.length;i++)if(LANGS[i].equals(code))return NAMES[i];
        return code==null||code.isEmpty()||code.equals("und")?"原声":code.toUpperCase(Locale.ROOT);
    }
    static String fmtRate(float f){return ((f==(int)f)?String.valueOf((int)f):Float.toString(f))+"×";}
    static String clock(long ms){
        long s=Math.max(ms,0)/1000;
        String h=s>=3600?(s/3600)+":":"";
        return h+two(s/60%60)+":"+two(s%60);
    }
    static String two(long n){return n<10?"0"+n:""+n;}
    static String stamp(long ms){
        ms=Math.max(ms,0);
        return two(ms/3600000)+":"+two(ms/60000%60)+":"+two(ms/1000%60)+","+String.valueOf(1000+ms%1000).substring(1);
    }
    static final class Cue {
        final long a,b;
        final String text,lang;
        Cue(long a,long b,String text){this(a,b,text,"");}
        Cue(long a,long b,String text,String lang){this.a=a;this.b=b;this.text=text;this.lang=lang;}
        Cue with(String s){return new Cue(a,b,s,lang);}
    }
    static String ext(String name){int k=name.lastIndexOf('.');return k<0?"":name.substring(k+1).toLowerCase(Locale.ROOT);}
    static String stem(String name){int k=name.lastIndexOf('.');return k<=0?name:name.substring(0,k);}
    static boolean media(String name){
        return !name.startsWith(".") && ("|mp4|mkv|m4v|mov|ts|mts|m2ts|avi|flv|wmv|webm|3gp|mpeg|mpg|vob|ogv|rmvb|rm|f4v|asf|mxf|divx|").contains("|"+ext(name)+"|");
    }
    static boolean sub(String n){return !n.startsWith(".")&&("|srt|vtt|ass|ssa|").contains("|"+ext(n)+"|");}
    static int match(String video,String sub){
        if(!sub(sub))return Integer.MAX_VALUE;
        String v=stem(video).toLowerCase(Locale.ROOT),s=stem(sub).toLowerCase(Locale.ROOT);
        int extra=ext(sub).equals("srt")?0:1;
        if(s.equals(v))return extra;
        if(!s.startsWith(v+"."))return Integer.MAX_VALUE;
        String suffix=s.substring(v.length()+1);
        if(suffix.matches("zh([-.](cn|hans|tw|hant))?|chi|chs|cht|简中|中文|简体中文|中英|国语"))return 3+extra;
        if(suffix.matches("en|eng|ja|jpn|ko|kor|ru|rus|fr|de|es|pt|it"))return 8+extra;
        return Integer.MAX_VALUE;
    }
    // No integer conversion, including for very long numeric camera filenames.
    static int compare(String a,String b){
        int i=0,j=0,tie=0;
        while(i<a.length()&&j<b.length()){
            char ca=Character.toLowerCase(a.charAt(i)),cb=Character.toLowerCase(b.charAt(j));
            if(digit(ca)&&digit(cb)){
                int u=i,v=j;
                while(i<a.length()&&digit(a.charAt(i)))i++;
                while(j<b.length()&&digit(b.charAt(j)))j++;
                int oa=u,ob=v;
                while(u+1<i&&a.charAt(u)=='0')u++;
                while(v+1<j&&b.charAt(v)=='0')v++;
                if(i-u!=j-v)return Integer.compare(i-u,j-v);
                for(int k=0;k<i-u;k++)if(a.charAt(u+k)!=b.charAt(v+k))return a.charAt(u+k)-b.charAt(v+k);
                if(tie==0)tie=Integer.compare(i-oa,j-ob);
            }else{if(ca!=cb)return ca-cb;i++;j++;}
        }
        if(i<a.length()||j<b.length())return Integer.compare(a.length()-i,b.length()-j);
        return tie!=0?tie:a.compareTo(b);
    }
    static boolean digit(char c){return c>='0'&&c<='9';}
    static byte[] read(InputStream stream) throws IOException{
        try(InputStream in=stream;ByteArrayOutputStream out=new ByteArrayOutputStream()){
            if(in==null)throw new IOException("文件无法打开");
            byte[] bytes=new byte[32768];int n;
            while((n=in.read(bytes))!=-1){
                if(out.size()+n>LIMIT)throw new IOException("字幕文件太大");
                if(n!=0)out.write(bytes,0,n);
            }
            return out.toByteArray();
        }
    }
    static String decode(byte[] buf){
        if(buf.length>=2){
            int x=buf[0]&255,y=buf[1]&255;
            if(x==255&&y==254||x==254&&y==255)return new String(buf,StandardCharsets.UTF_16);
            if(y==0&&x!=0)return new String(buf,StandardCharsets.UTF_16LE);
            if(x==0&&y!=0)return new String(buf,StandardCharsets.UTF_16BE);
        }
        for(String n:new String[]{"UTF-8","GB18030","Big5","windows-1252"}){
            try{return Charset.forName(n).newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(buf)).toString().replace("\uFEFF","");}
            catch(Exception ignored){}
        }
        return new String(buf,StandardCharsets.UTF_8);
    }
    private static final String TIME="((?:\\d{1,4}:)?\\d{1,2}:\\d{2}[.,]\\d{1,3})";
    private static final Pattern RANGE=Pattern.compile("^[\\s\\uFEFF]*"+TIME+"\\s*-->\\s*"+TIME+".*$");
    static long parseTime(String s){
        String[] x=s.trim().replace(',','.').split("[:.]");int k=x.length;
        if(k<3||k>4)throw new IllegalArgumentException();
        int h=k==4?Integer.parseInt(x[0]):0,m=Integer.parseInt(x[k-3]),v=Integer.parseInt(x[k-2]);
        if(h>9999||h<0||m>59||m<0||v>59||v<0)throw new IllegalArgumentException();
        return ((h*60L+m)*60+v)*1000+Integer.parseInt((x[k-1]+"000").substring(0,3));
    }
    static String clean(String s){
        return s.replaceAll("(?i)<br\\s*/?>","\n").replaceAll("<[^>\\r\\n]{1,180}>","").replaceAll("\\{\\\\[^}]{1,480}\\}","")
                .replace("\\N","\n").replace("\\n","\n").replace("\\h"," ").replace("&lt;","<").replace("&gt;",">")
                .replace("&nbsp;"," ").replace("&amp;","&").replace("&quot;","\"").replaceAll("[ \\t]*\\n[\\s\\n]*","\n").trim();
    }
    private static void add(ArrayList<Cue> out,long a,long b,String text){
        if(b<=a||a<0||text.length()>10000)return;
        String s=clean(text);
        if(!s.isEmpty())out.add(new Cue(a,b,s));
    }
    static ArrayList<Cue> parse(byte[] data){
        ArrayList<Cue> out=new ArrayList<>();
        if(data.length==0||data.length>LIMIT)return out;
        String text=decode(data).replace("\r\n","\n").replace('\r','\n');
        try(BufferedReader br=new BufferedReader(new StringReader(text))){
            String line; long a=-1,b=-1;StringBuilder s=new StringBuilder();
            boolean ass=false;
            while((line=br.readLine())!=null&&out.size()<100000){
                if(line.length()>12000)continue;
                String u=line.trim();
                if(u.equalsIgnoreCase("[Events]")){ass=true;continue;}
                if((ass||u.startsWith("Dialogue:"))&&u.regionMatches(true,0,"Dialogue:",0,9)){
                    String[] q=u.substring(9).split(",",10);
                    try{if(q.length==10)add(out,parseTime(q[1]),parseTime(q[2]),q[9]);}catch(IllegalArgumentException ignored){}
                    continue;
                }
                Matcher match=RANGE.matcher(u);
                if(match.matches()){
                    if(a>=0)add(out,a,b,s.toString().replaceFirst("\\n\\d{1,7}$",""));
                    s.setLength(0);a=-1;
                    try{long start=parseTime(match.group(1));b=parseTime(match.group(2));a=start;}catch(IllegalArgumentException ignored){}
                }else if(u.isEmpty()){
                    if(a>=0)add(out,a,b,s.toString());
                    s.setLength(0);a=-1;
                }else if(a>=0 && s.length()<10000){if(s.length()>0)s.append('\n');s.append(u);}
            }
            if(a>=0)add(out,a,b,s.toString());
        }catch(IOException ignored){}
        out.sort(Comparator.comparingLong(c->c.a));return out;
    }
    static byte[] srt(List<Cue> cues){
        StringBuilder s=new StringBuilder("\uFEFF");int n=1;
        for(Cue c:cues){
            String value=c.text.trim().replace("\r","").replaceAll("\n\\s*\n","\n");
            if(c.a<0||c.b<=c.a||value.isEmpty())continue;
            s.append(n++).append("\r\n").append(stamp(c.a)).append(" --> ").append(stamp(c.b)).append("\r\n")
                .append(value.replace("\n","\r\n")).append("\r\n\r\n");
        }
        return s.toString().getBytes(StandardCharsets.UTF_8);
    }
    static int active(List<Cue> list,long ms){
        int lo=0,hi=list.size();
        while(lo<hi){int k=(lo+hi)>>>1;if(list.get(k).a<=ms)lo=k+1;else hi=k;}
        for(int i=lo-1;i>=0&&i>=lo-5;--i)if(list.get(i).b>ms)return i;
        return -1;
    }
    static String guess(String t){
        int han=0,kana=0,ko=0,ru=0,latin=0;
        for(int i=0;i<t.length();i++){
            char c=t.charAt(i); if(c>=0x3400&&c<=0x9fff)han++;else if(c>=0x3040&&c<=0x30ff)kana++;
            else if(c>=0xac00&&c<=0xd7ff)ko++;else if(c>=0x400&&c<=0x4ff)ru++;
            else if((c>='A'&&c<='Z')||(c>='a'&&c<='z'))latin++;
        }
        if(kana>0)return "ja";if(ko>0)return "ko";if(han>0&&han*4>=latin)return "zh";
        if(ru>0)return "ru";return latin>0?"en":"und";
    }
    static boolean chinese(String lang){return "zh".equals(lang)||"yue".equals(lang);}
    static String key(String t){return t.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]","");}
    static boolean speechText(String t,int p){
        String k=key(t);
        if(k.isEmpty()||k.matches("(.{1,12})\\1{4,}")||k.length()>600)return false;
        if(k.contains("amaraorg")||k.contains("字幕志愿者")||k.contains("dimatorzok"))return false;
        return p>=57||!k.matches("thanksforwatching|thankyouforwatching|ご視聴ありがとうございました|请不吝点赞订阅转发|谢谢观看|感謝觀看");
    }
    static List<long[]> voices(float[] pcm){
        ArrayList<long[]> out=new ArrayList<>();
        if(pcm.length<400)return out;
        float[] level=new float[(pcm.length+319)/320];
        for(int i=0;i<level.length;i++){
            int lo=i*320,hi=Math.min(pcm.length,lo+320);double power=0;
            for(int k=lo;k<hi;k++)power+=pcm[k]*pcm[k];
            level[i]=(float)Math.sqrt(power/Math.max(hi-lo,1));
        }
        float[] sorted=level.clone();Arrays.sort(sorted);
        float base=sorted[sorted.length/6],peak=sorted[sorted.length-1];
        float gate=Math.max(.00015f,Math.max(Math.min(base*2.45f,peak*.24f),peak*.038f));
        int begin=-1,last=-1;
        for(int i=0;i<=level.length;i++){
            if(i<level.length&&level[i]>=gate){
                if(begin<0)begin=i;
                last=i;
            }
            if(begin>=0&&(i==level.length||i-last>13)){
                if(last-begin>=4)out.add(new long[]{20L*begin,20L*(last+1)});
                begin=last=-1;
            }
        }
        return out;
    }
    private static boolean marked(String s){return s.matches("(?s).*[！？。.!?…][”’\"」]*$");}
    static List<String> sentences(String phrase){
        ArrayList<String> list=new ArrayList<>();
        int start=0;
        for(int i=0;i<phrase.length();i++){
            char c=phrase.charAt(i);
            boolean end=("。？！!?".indexOf(c)>=0||(c=='.'&&(i+1==phrase.length()||Character.isWhitespace(phrase.charAt(i+1)))));
            if(end){
                while(i+1<phrase.length()&&"。！？!?.”’\"」".indexOf(phrase.charAt(i+1))>=0)i++;
                String line=phrase.substring(start,i+1).trim();if(!key(line).isEmpty())list.add(line);start=i+1;
            }
        }
        String rest=phrase.substring(start).trim();if(!key(rest).isEmpty())list.add(rest);
        return list;
    }
    static double weight(String s){
        double w=0;
        for(int i=0;i<s.length();i++){char c=s.charAt(i);if(Character.isLetterOrDigit(c))w+=c>0x2e00?2.1:1;}
        return Math.max(3,w);
    }
    static List<Cue> speech(byte[] report,float[] audio,long offset){
        ArrayList<Cue> out=new ArrayList<>();
        if(report==null||report.length==0)return out;
        String[] lines=new String(report,StandardCharsets.UTF_8).split("\n");
        if(lines.length<2)return out;
        String code=lines[0].trim();
        long limit=audio.length/16;
        List<long[]> anchors=voices(audio);
        List<Cue> groups=new ArrayList<>();
        for(int i=1;i<lines.length;i++){
            String[] fields=lines[i].split("\t",4);if(fields.length<4)continue;
            long a=Math.max(0,Long.parseLong(fields[0])),b=Math.min(limit,Long.parseLong(fields[1]));
            String txt=fields[3].trim();if(a>=limit||!speechText(txt,Integer.parseInt(fields[2])))continue;
            if(b<=a)b=Math.min(limit,a+1200);
            if(!groups.isEmpty()){
                Cue last=groups.get(groups.size()-1);
                if(!marked(last.text)&&a-last.b<=450&&b-last.a<(code.equals("ja")?8700:15500)&&last.text.length()<132){
                    String sep=chinese(code)||code.equals("ja")?"":" ";
                    groups.set(groups.size()-1,new Cue(last.a,b,last.text+sep+txt,code));continue;
                }
            }
            groups.add(new Cue(a,b,txt,code));
        }
        ArrayList<String> all=new ArrayList<>();
        for(Cue g:groups)all.addAll(sentences(g.text));
        if(!anchors.isEmpty()&&all.size()==anchors.size()&&all.size()<=32){
            double dur=0;
            for(long[] z:anchors)dur+=z[1]-z[0];
            if(dur>all.size()*170){
                for(int i=0;i<all.size();i++)addVoice(out,offset,limit,anchors.get(i)[0],anchors.get(i)[1],all.get(i),code,true);
                return out;
            }
        }
        // Split a long model segment at actual pauses, especially across silence.
        for(Cue g:groups){
            List<String> phrases=sentences(g.text);
            if(phrases.isEmpty())continue;
            ArrayList<long[]> spans=new ArrayList<>();
            for(long[] z:anchors){
                long a=Math.max(g.a,z[0]),b=Math.min(g.b+120,z[1]);
                if(b>a+90)spans.add(new long[]{a,b});
            }
            if(spans.size()==phrases.size()){
                for(int i=0;i<spans.size();i++)addVoice(out,offset,limit,spans.get(i)[0],spans.get(i)[1],phrases.get(i),code,true);
                continue;
            }
            boolean voiced=!spans.isEmpty();
            if(!voiced)spans.add(new long[]{g.a,g.b});
            double total=0;for(String s:phrases)total+=weight(s);
            long spoken=0;for(long[] span:spans)spoken+=Math.max(1,span[1]-span[0]);
            double done=0;
            for(String text:phrases){
                long x=locate(spans,Math.round(spoken*done/total),true);
                done+=weight(text);long y=locate(spans,Math.round(spoken*done/total),false);
                if(spans.size()>1&&y-x>=3300){
                    long[] range=voiceRange(spans,x,y,text);
                    x=range[0];y=range[1];
                }
                addVoice(out,offset,limit,x,y,text,code,voiced);
            }
        }
        return out;
    }
    // Keep adjacent voiced parts of a sentence together across brief pauses.
    // Use only the part of each span that belongs to the current sentence.
    private static long[] voiceRange(List<long[]> spans,long x,long y,String text){
        boolean longSegment=y-x>9200;
        long maxGap=longSegment?(weight(text)>=24?1250:0):1650;
        long from=x,last=x,run=0,total=0,best=0,bestStart=x,bestEnd=y;
        for(long[] span:spans){
            long left=Math.max(x,span[0]),right=Math.min(y,span[1]);
            if(right<=left)continue;
            if(run==0||left-last>maxGap){from=left;run=0;}
            run+=right-left;total+=right-left;last=right;
            if(run>best){bestStart=from;bestEnd=last;best=run;}
        }
        // On normal-length captions trim only a short, isolated sound next
        // to a much stronger run. A second substantial phrase stays visible.
        if(longSegment||(best>=1800&&total-best<=500))return new long[]{bestStart,bestEnd};
        return new long[]{x,y};
    }
    static long locate(List<long[]> spans,long wanted,boolean start){
        for(long[] z:spans){
            long d=z[1]-z[0];if(wanted<d||(!start&&wanted==d))return z[0]+wanted;
            wanted-=d;
        }
        return spans.get(spans.size()-1)[1];
    }
    static void addVoice(List<Cue> out,long offset,long end,long s,long t,String text,String code,boolean voiced){
        // Only a long transcript supported by audio can extend past 8.5 s.
        // Keep one-word captions and the fallback without anchors bounded.
        long cap=8500;
        if(voiced&&t-s+270>cap)cap=Math.max(cap,Math.min(14000,Math.round(weight(text)*175)));
        long a=Math.max(0,s-90),b=Math.min(end,Math.max(a+740,Math.min(t+180,a+cap)));
        if(b>a+150)out.add(new Cue(offset+a,offset+b,text.trim(),code));
    }
    static ArrayList<Cue> timeline(Collection<Cue> source,long duration){
        ArrayList<Cue> sorted=new ArrayList<>(source);
        sorted.sort(Comparator.comparingLong(c->c.a));
        ArrayList<Cue> out=new ArrayList<>();
        long end=duration>0?duration:Long.MAX_VALUE;
        for(Cue c:sorted){
            long a=Math.max(0,c.a),b=Math.min(end,c.b);
            if(b<=a||c.text.trim().isEmpty())continue;
            if(!out.isEmpty()){
                int n=out.size()-1; Cue prev=out.get(n);
                if(c.text.equals(prev.text)&&a<=prev.b+130&&b-prev.a<7800){out.set(n,new Cue(prev.a,Math.max(prev.b,b),prev.text,prev.lang));continue;}
                if(a<prev.b){
                    long stop=Math.max(prev.a+180,a-35);
                    if(stop<prev.b){out.set(n,new Cue(prev.a,stop,prev.text,prev.lang));}
                    a=Math.max(a,Math.min(stop,prev.b));
                }
            }
            if(b>a+60)out.add(new Cue(a,b,c.text,c.lang));
        }
        return out;
    }
    static long seek(long pos,long delta,long length){return Math.max(0,Math.min(length>0?length:Long.MAX_VALUE,Math.max(0,pos)+delta));}
    static int next(int index,int count,int mode,boolean ended){
        if(count==0||index<0)return -1;
        if(ended&&mode==2)return index;
        if(index+1<count)return index+1;
        return mode==1?0:-1;
    }
}
