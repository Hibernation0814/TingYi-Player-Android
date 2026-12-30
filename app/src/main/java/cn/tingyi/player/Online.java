package cn.tingyi.player;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.*;
import org.json.JSONArray;
import org.json.JSONException;
import java.io.*;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import javax.net.ssl.HttpsURLConnection;

/** Optional text-only translation. Fixed HTTPS origin, no cookies or credentials.
 * Failure stops network attempts for this movie, and briefly for parallel jobs.
 * All blocking work, including DNS, is bounded from the engine's perspective. */
final class Online {
    static final int LOCAL=0, GOOGLE=1, INDEX=2, AUTO=3;
    static int safe(int value){return value>=LOCAL&&value<=AUTO?value:LOCAL;}
    static int choice(SharedPreferences p){
        try{
            if(p.contains("route14"))return safe(p.getInt("route14",LOCAL));
            if(p.contains("online13"))return p.getBoolean("online13",false)?GOOGLE:LOCAL;
            // New installs use domestic text translation. Never opt a previously
            // local user into uploads and never silently add a second provider.
            return INDEX;
        }catch(ClassCastException e){return LOCAL;}
    }
    static boolean ask(SharedPreferences p){
        return !p.contains("route14")&&p.contains("online13")&&choice(p)==GOOGLE;
    }
    static void select(SharedPreferences p,int id){
        id=safe(id);
        p.edit().putInt("route14",id).putBoolean("online13",id==GOOGLE).apply();
    }
    static String label(int id){
        switch(id){
            case INDEX:return "国内直连";
            case GOOGLE:return "Google 翻译";
            case AUTO:return "自动切换";
            default:return "仅本地";
        }
    }
    static String service(int id){return id==INDEX?"B站 35B":"Google";}
    static int[] order(int id){
        switch(id){
            case INDEX:return new int[]{INDEX};
            case GOOGLE:return new int[]{GOOGLE};
            case AUTO:return new int[]{INDEX,GOOGLE};
            default:return new int[0];
        }
    }
    static boolean allowed(int current,int service){
        for(int id:order(current))if(id==service)return true;
        return false;
    }
    private static final String ENDPOINT="https://translate.googleapis.com/translate_a/single?client=gtx&tl=zh-CN&dt=t&sl=";
    private static final int LIMIT=512*1024;
    private static final Set<String> ALLOWED=new HashSet<>(Arrays.asList(
        "ja en ko ru es fr de pt it ar th vi id tr uk hi nl ta ms el sv no da fi pl he cs hu ro bg fa bn hr tl ca sk sl ur sr et lt lv ml te nn ne eu az cy be sw km gl ka hy af kk is mr bs si mk sq gu pa mn uz yo so mt lo sd am my ps bo ha".split(" ")));
    static final class Gate {
        private long until,next;private String last="";
        synchronized String reason(){return System.nanoTime()<until?last:"";}
        synchronized void fail(String why){
            last=why;until=System.nanoTime()+TimeUnit.SECONDS.toNanos(why.equals("联网服务限流")?180:35);
        }
        synchronized long waitMs(){
            long now=System.nanoTime(),start=Math.max(now,next);
            next=start+350000000L;
            return Math.max(0,(start-now)/1000000L);
        }
    }
    static final class Reply {
        final List<String> lines;final String error;
        Reply(List<String> lines,String error){this.lines=lines;this.error=error;}
        static Reply fail(String reason){return new Reply(null,reason);}
    }
    private static final ThreadPoolExecutor NETWORK=new ThreadPoolExecutor(0,4,12,TimeUnit.SECONDS,
            new SynchronousQueue<>(),r->{Thread t=new Thread(r,"TingYi-text");t.setDaemon(true);return t;});
    private final Gate gate;
    String reason="";
    int hits;
    private final int provider;
    Online(Gate g,int provider){gate=g;this.provider=provider;}
    static boolean connected(Context app){
        try{
            ConnectivityManager service=(ConnectivityManager)app.getSystemService(Context.CONNECTIVITY_SERVICE);
            if(service==null)return true;
            Network n=service.getActiveNetwork();
            if(n==null)return false;
            NetworkCapabilities c=service.getNetworkCapabilities(n);
            return c!=null&&c.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
        }catch(RuntimeException ignored){return true;}
    }
    static List<String> parse(String json,List<String> source)throws JSONException{
        JSONArray rows=new JSONArray(json).getJSONArray(0);
        StringBuilder original=new StringBuilder(),translated=new StringBuilder();
        for(int k=0;k<rows.length();k++){
            JSONArray entry=rows.getJSONArray(k);
            if(!(entry.get(0) instanceof String)||!(entry.get(1) instanceof String))return null;
            translated.append(entry.getString(0));original.append(entry.getString(1));
        }
        String[] echo=original.toString().replace("\r\n","\n").trim().split("\n",-1);
        String[] values=translated.toString().replace("\r\n","\n").trim().split("\n",-1);
        if(echo.length!=source.size()||values.length!=source.size())return null;
        for(int k=0;k<echo.length;k++){
            if(!echo[k].trim().equals(source.get(k)))return null;
            values[k]=values[k].trim();
        }
        return Arrays.asList(values);
    }
    static Reply request(String code,List<String> lines){return send(GOOGLE,code,lines);}
    static Reply send(int provider,String code,List<String> lines){
        if((provider!=INDEX&&provider!=GOOGLE)||!ALLOWED.contains(code)||lines.isEmpty()||lines.size()>24)return Reply.fail("改用本地语言模型");
        boolean index=provider==INDEX;
        HttpsURLConnection h=null;
        try{
            byte[] data=index?IndexTranslate.encode(code,lines):
                    ("q="+URLEncoder.encode(String.join("\n",lines),"UTF-8")).getBytes(StandardCharsets.US_ASCII);
            if(data.length>32000)return Reply.fail("字幕过长");
            h=(HttpsURLConnection)new URL(index?IndexTranslate.ENDPOINT:ENDPOINT+code).openConnection();
            h.setRequestMethod("POST");h.setUseCaches(false);h.setInstanceFollowRedirects(false);
            h.setConnectTimeout(4600);h.setReadTimeout(index?29000:5000);h.setDoOutput(true);
            h.setFixedLengthStreamingMode(data.length);
            h.setRequestProperty("Content-Type",index?"application/json; charset=UTF-8":"application/x-www-form-urlencoded; charset=UTF-8");
            h.setRequestProperty("Accept","application/json");h.setRequestProperty("User-Agent","TingYi/1.4");
            h.setRequestProperty("Cache-Control","no-store");
            if(Thread.currentThread().isInterrupted())return Reply.fail("已取消");
            try(OutputStream os=h.getOutputStream()){
                if(Thread.currentThread().isInterrupted())return Reply.fail("已取消");
                os.write(data);
            }
            int status=h.getResponseCode();
            if(status!=200)return Reply.fail(status==429?"联网服务限流":"联网服务不可用");
            ByteArrayOutputStream bytes=new ByteArrayOutputStream();
            try(InputStream in=h.getInputStream()){
                byte[] buf=new byte[8192];int n;
                while((n=in.read(buf))!=-1){
                    if(Thread.currentThread().isInterrupted())return Reply.fail("已取消");
                    if(bytes.size()+n>LIMIT)return Reply.fail("译文格式异常");
                    bytes.write(buf,0,n);
                }
            }
            String json=new String(bytes.toByteArray(),StandardCharsets.UTF_8);
            List<String> values=index?IndexTranslate.parse(json,lines.size()):parse(json,lines);
            return values==null?Reply.fail("译文格式异常"):new Reply(values,"");
        }catch(JSONException e){return Reply.fail("译文格式异常");}
        catch(java.net.SocketTimeoutException e){return Reply.fail("联网超时");}
        catch(IOException|RuntimeException e){return Reply.fail("网络不可用");}
        finally{if(h!=null)h.disconnect();}
    }
    interface Sender {Reply send(String lc,List<String> lines);}
    static Reply bounded(Sender sender,String lc,List<String> lines,Engine.State state,long limit)throws InterruptedException{
        Future<Reply> f;
        try{f=NETWORK.submit(()->sender.send(lc,lines));}
        catch(RejectedExecutionException busy){return Reply.fail("联网服务忙");}
        try{
            long end=System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(limit);
            while(System.nanoTime()<end){
                state.check();
                try{return f.get(150,TimeUnit.MILLISECONDS);}
                catch(TimeoutException ignored){}
            }
            return Reply.fail("联网超时");
        }catch(ExecutionException|CancellationException e){return Reply.fail("联网服务不可用");}
        finally{if(!f.isDone())f.cancel(true);}
    }
    static String probe(int id){
        if(id!=INDEX&&id!=GOOGLE)return "请选择服务";
        long start=System.nanoTime();
        try{
            Engine.State test=new Engine.State(){
                public void check()throws InterruptedException{if(Thread.interrupted())throw new InterruptedException();}
                public void update(String note,int percent){}
            };
            Reply reply=bounded((lc,rows)->send(id,lc,rows),"ja",Collections.singletonList(IndexTranslate.SAMPLE),test,id==INDEX?12000:6500);
            if(!reply.error.isEmpty())return service(id)+" · "+reply.error+"\n可稍后重试或选择其他翻译方式。";
            String value=reply.lines.get(0);
            if(!Phrases.invalid(IndexTranslate.SAMPLE,value,"ja")&&value.contains("车")&&value.contains("8")&&value.contains("20")){
                return service(id)+" 可用  ·  "+String.format(Locale.ROOT,"%.1f",(System.nanoTime()-start)/1e9)+" 秒\n"+value;
            }
            return service(id)+" · 样句未通过校验，请稍后重试。";
        }catch(InterruptedException e){Thread.currentThread().interrupt();return "已取消";}
        catch(RuntimeException e){return "测试未完成，请稍后重试。";}
    }
    void translate(Library lib,String lc,LinkedHashMap<String,String> map,Engine.Simplify simp,Engine.State state)throws InterruptedException{
        if(!reason.isEmpty()||!ALLOWED.contains(lc))return;
        if(!connected(lib.app)){reason="网络不可用";return;}
        boolean index=provider==INDEX;
        ArrayList<String> sources=new ArrayList<>();
        for(Map.Entry<String,String> row:map.entrySet())if(row.getValue()==null)sources.add(row.getKey());
        for(int pos=0;pos<sources.size();){
            state.check();
            ArrayList<String> batch=new ArrayList<>();
            int count=0;
            while(pos<sources.size()&&batch.size()<(index?12:24)){
                String s=sources.get(pos);
                if(s.length()>420||s.isEmpty()||s.contains("\n")||s.contains("\r")||(index&&!IndexTranslate.eligible(s))){pos++;continue;}
                int cost=index?IndexTranslate.cost(s):s.length()+1;
                if(!batch.isEmpty()&&count+cost>(index?420:1850))break;
                batch.add(s);count+=cost;pos++;
            }
            if(batch.isEmpty())continue;
            reason=gate.reason();if(!reason.isEmpty())return;
            long wait=gate.waitMs();if(wait>0)Thread.sleep(wait);
            state.check();
            if(!allowed(choice(lib.prefs),provider)){reason="翻译方式已更改";return;}
            reason=gate.reason();if(!reason.isEmpty())return;
            state.update(service(provider)+" · 仅发送待译文字   "+pos+" / "+sources.size(),79+(int)(8.0*pos/sources.size()));
            Reply reply=bounded((language,rows)->allowed(choice(lib.prefs),provider)?send(provider,language,rows):Reply.fail("翻译方式已更改"),
                lc,batch,state,index?IndexTranslate.timeout(batch):6500);
            state.check();
            if(!reply.error.isEmpty()){
                reason=reply.error;
                if(!"翻译方式已更改".equals(reason))gate.fail(reason);
                return;
            }
            for(int i=0;i<batch.size();i++){
                String src=batch.get(i),value=reply.lines.get(i);
                if(value.isEmpty()||value.length()>1400)continue;
                value=Phrases.polish(src,simp.convert(value),lc);
                if(!Phrases.invalid(src,value,lc)){map.put(src,value);hits++;}
            }
        }
    }
}
