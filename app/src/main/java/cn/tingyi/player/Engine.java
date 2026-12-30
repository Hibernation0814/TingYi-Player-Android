package cn.tingyi.player;

import android.content.*;
import static cn.tingyi.player.ModelCatalog.*;
import android.app.ActivityManager;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import static cn.tingyi.player.Captions.*;
import static cn.tingyi.player.Library.*;

final class Engine {
    static final int STANDARD=0, CAREFUL=1, SCREEN=2, TEXT=3;
    static final class Options {
        final String language;
        final int output,source,track,route;
        final boolean small,online;
        Options(String language,int output,int source,boolean fast,int track){
            this(language,output,source,fast,track,false);
        }
        Options(String language,int output,int source,boolean fast,int track,boolean online){
            this(language,output,source,fast,track,online?Online.GOOGLE:Online.LOCAL);
        }
        Options(String language,int output,int source,boolean fast,int track,int route){
            this.route=output==2?Online.LOCAL:Online.safe(route);
            this.online=this.route!=Online.LOCAL;
            this.language=language;this.output=output;this.source=source;this.small=fast&&source!=CAREFUL;
            this.track=track;
        }
        static Options settings(Library l){
            int i=Math.max(0,Math.min(LANGS.length-1,l.prefs.getInt("lang",0)));
            int o=Math.max(0,Math.min(2,l.prefs.getInt("output",0)));
            return new Options(LANGS[i],o,0,l.prefs.getBoolean("light",false),0,Online.choice(l.prefs));
        }
    }
    interface State {
        void check()throws InterruptedException;
        void update(String label,int percent);
        default void part(int part){}
        default void bind(int kind,long handle){}
        default int cpus(){return Engine.threads();}
        default Session session(){return new Session(1);}
        default void beginSave()throws InterruptedException{check();}
        default Transcript savedText(){return null;}
        default void saveText(Transcript value){}
    }
    /** Keep recognized text only in memory while a translation download is
     * pending. A retry can translate it without decoding the video again. */
    static final class Transcript {
        final List<Cue> rows;final String origin;final boolean track;
        Transcript(List<Cue> rows,String origin,boolean track){this.rows=rows;this.origin=origin;this.track=track;}
    }
    /** Small, bounded, in-memory dictionary for the lifetime of one queue.
     * Native contexts and cancellation tokens are never shared across videos. */
    static final class Session {
        private Simplify converter;
        private final LinkedHashMap<String,String> translations=new LinkedHashMap<>(128,.75f,true);
        final Online.Gate onlineGate=new Online.Gate(), indexGate=new Online.Gate();
        final java.util.concurrent.Semaphore translators;
        Session(int count){translators=new java.util.concurrent.Semaphore(Math.max(1,count),true);}
        synchronized Simplify converter(Context app)throws IOException{
            if(converter==null)converter=new Simplify(app);
            return converter;
        }
        synchronized String known(String text){return translations.get(text);}
        synchronized void store(String text,String result){
            if(result.equals(text)||text.length()>220||result.length()>500)return;
            translations.put(text,result);
            if(translations.size()>768)translations.remove(translations.keySet().iterator().next());
        }
    }
    static final class Result {
        final int count;final String note;
        Result(int count,String note){this.count=count;this.note=note;}
    }
    private static final class Model {
        final long length;final byte[] path;
        Model(File file)throws IOException{
            length=file.length();path=utf(file.getAbsolutePath());
            if(length<=0)throw new IOException("模型缺失，请从「模型管理」重新下载");
        }
    }
    static Kit speechKit(Context c,Options opt){
        return ModelCatalog.speech(ModelService.root(c),memoryLimited(c),opt.source==CAREFUL,
                opt.small,"ja".equals(opt.language)&&opt.output!=2);
    }
    static boolean satisfied(Context app,Options opt,Kit missing){
        File root=ModelService.root(app);
        if(missing==null)return false;
        if(missing.speech())return speechKit(app,opt).ready(root);
        if(missing.translation())return Kit.LITE.ready(root)||missing==Kit.PRO&&Kit.PRO.ready(root)||
                Kit.PRO.ready(root)&&localLevel(app)==FULL;
        return missing.ready(root);
    }
    static byte[] utf(String s){return s.getBytes(StandardCharsets.UTF_8);}
    static final class Simplify {
        private final HashMap<Character,String> table=new HashMap<>();
        private final HashMap<Character,List<String[]>> words=new HashMap<>();
        Simplify(Context c)throws IOException{
            for(String path:new String[]{"TSCharacters.txt","TSPhrases.txt"}){
                try(BufferedReader br=new BufferedReader(new InputStreamReader(c.getAssets().open(path),StandardCharsets.UTF_8))){
                    String ln;
                    while((ln=br.readLine())!=null){
                        int k=ln.indexOf('\t');if(k<=0||ln.startsWith("#"))continue;
                        String from=ln.substring(0,k),to=ln.substring(k+1).split(" ")[0];
                        if(from.length()==1)table.put(from.charAt(0),to);
                        else words.computeIfAbsent(from.charAt(0),q->new ArrayList<>()).add(new String[]{from,to});
                    }
                }
            }
            for(List<String[]> entries:words.values())entries.sort((x,y)->y[0].length()-x[0].length());
        }
        String convert(String input){
            StringBuilder b=new StringBuilder();
            for(int i=0;i<input.length();i++){
                char c=input.charAt(i);
                List<String[]> entries=words.get(c);boolean ok=false;
                if(entries!=null)for(String[] e:entries)if(input.startsWith(e[0],i)){b.append(e[1]);i+=e[0].length()-1;ok=true;break;}
                if(!ok){String v=table.get(c);if(v!=null)b.append(v);else b.append(c);}
            }
            return b.toString().replace(" ,",",").replace(',','，').replace('?','？').replace('!','！')
                    .replaceAll("(?<=[一-鿿，。！？])\\s+(?=[一-鿿])","").trim();
        }
    }
    static int threads(){return Math.max(1,Math.min(4,Runtime.getRuntime().availableProcessors()-1));}
    static boolean memoryLimited(Context c){
        ActivityManager a=(ActivityManager)c.getSystemService(Context.ACTIVITY_SERVICE);
        ActivityManager.MemoryInfo mi=new ActivityManager.MemoryInfo();
        if(a==null)return false;
        a.getMemoryInfo(mi);return mi.lowMemory||mi.totalMem<3400L*1024*1024;
    }
    // Measured in MiB, including space for native vocabulary, decoder
    // state and the foreground player. Consult immediately before opening
    // the model, after other videos have released the translation slot.
    static final int FULL=0,LIGHT=1,WAIT_FOR_MEMORY=2;
    static int localLevel(long total,long avail,long threshold,boolean low){
        if(total<=0||avail<=0)return LIGHT;
        long budget=avail-Math.max(64,threshold);
        if(budget<640)return WAIT_FOR_MEMORY;
        return low||total<3400||budget<1430?LIGHT:FULL;
    }
    private static int localLevel(Context app){
        ActivityManager manager=app.getSystemService(ActivityManager.class);
        if(manager==null)return LIGHT;
        ActivityManager.MemoryInfo mi=new ActivityManager.MemoryInfo();
        manager.getMemoryInfo(mi);
        return localLevel(mi.totalMem>>20,mi.availMem>>20,mi.threshold>>20,mi.lowMemory);
    }
    private static long openTranslator(Context app,boolean light,State state)throws Exception{
        state.update(light?"加载轻量精译 · Hy-MT2":"加载本地精译 · Hy-MT2",79);
        Model asset=new Model((light?Part.LIGHT:Part.FULL).file(ModelService.root(app)));
        state.part(2);state.check();
        long handle=Translation.open(asset.path,0,state.cpus());
        if(handle==0)throw new IllegalStateException("Translation load error");
        return handle;
    }
    static int pct(long at,long duration){return (int)Math.min(77,4+73.0*at/Math.max(1,Math.max(at,duration)));}
    static String progress(long at,long total){return clock(at)+(total>0?" / "+clock(total):"");}
    static Result generate(Library l,Movie m,Options opt,State state)throws Exception{
        state.check();
        Transcript saved=state.savedText();
        if(saved!=null)return render(l,m,opt,state,saved);
        state.update("正在读取视频",1);
        List<Cue> rows=new ArrayList<>();
        String origin="";
        boolean track=false;
        final boolean reading=opt.source==TEXT;
        if(reading){
            Loaded existing=l.load(m);
            if(existing.has()){
                StringBuilder text=new StringBuilder();
                for(Cue cue:existing.cues){if(text.length()>6000)break;text.append(cue.text);}
                String lc=opt.language.equals("auto")?guess(text.toString()):opt.language;
                for(Cue cue:existing.cues)rows.add(new Cue(cue.a,cue.b,cue.text,lc));
                origin="现有字幕";track=true;
            }
        }
        if(rows.isEmpty()&&(reading||(opt.source==STANDARD&&opt.output==0&&"auto".equals(opt.language)))){
            try{
                rows=AudioStream.internal(l.app,m,!reading,opt.language,state);
                if(!rows.isEmpty()){origin="内置字幕";track=true;}
            }catch(InterruptedException ex){throw ex;}catch(Exception ignored){}
        }
        if(rows.isEmpty()&&reading)throw new IOException("没有可读取的文字字幕。画面上有文字，可改用「识别画面」");
        if(opt.source==SCREEN){
            if(!Kit.SCREEN.ready(ModelService.root(l.app)))throw new Need(Kit.SCREEN,"需要画面识别模型");
            state.update("正在识别画面字幕",3);
            rows=ScreenText.extract(l.app,m,opt.language,state);
            if(rows.isEmpty())throw new IOException("画面下方未识别出清晰的中英文字幕");
            origin="画面";track=true;
        }
        state.check();
        if(rows.isEmpty()){
            File files=ModelService.root(l.app);
            Kit selected=speechKit(l.app,opt);
            if(!selected.ready(files))throw new Need(selected,"需要"+selected.title+"模型");
            boolean tiny=selected==Kit.FAST;
            boolean detailed=selected==Kit.DETAIL;
            boolean mayReview=!detailed&&!memoryLimited(l.app)&&opt.output!=2&&Kit.DETAIL.ready(files);
            state.update(tiny?"正在加载快速语音模型":detailed?"正在准备细听对白":"正在加载语音模型",3);
            Model asr=new Model(selected.parts[1].file(files));
            File vad=Part.VAD.file(files);
            List<Cue> speech=new ArrayList<>();
            long[] model={0};
            final String[] language={"yue".equals(opt.language)?"zh":opt.language};
            try{
                AudioStream.Sink sink=new AudioStream.Sink(){
                    boolean reviewing=detailed;
                    void release(){
                        state.bind(0,0);
                        if(model[0]!=0){Speech.free(model[0]);model[0]=0;}
                    }
                    boolean open(Model asset)throws InterruptedException{
                        state.check();state.part(1);
                        model[0]=Speech.open(asset.path,0,asset.length,state.cpus());
                        state.bind(1,model[0]);state.check();
                        return model[0]!=0;
                    }
                    public void check() throws InterruptedException{state.check();}
                    public void window(float[] mono,long start,long duration)throws Exception{
                        state.check();
                        if(mono.length<1600)return;
                        float max=0; for(int k=0;k<mono.length;k+=8)max=Math.max(max,Math.abs(mono[k]));
                        if(max<.00016f)return;
                        if(model[0]==0&&!open(asr))throw new IOException("语音模型未能加载");
                        long end=start+mono.length/16;
                        String msg=(reviewing?"细听对白":tiny?"快速识别":"识别对白")+"   "+progress(start,duration);
                        state.update(msg,pct(start,duration));
                        byte[] result=Speech.decode(model[0],mono,utf(language[0]),utf(vad.getPath()),reviewing);
                        state.check();
                        List<Cue> part=Captions.speech(result,mono,start);
                        if(mayReview&&!reviewing&&Phrases.recheck(part)){
                            state.update("复核日语数字与术语   "+progress(start,duration),pct(start,duration));
                            // One native ASR context at a time. Keep the first transcript
                            // until a nonempty second pass has arrived.
                            Model large=new Model(Part.SMALL.file(files));
                            release();
                            if(open(large)){
                                reviewing=true;
                                byte[] verified=Speech.decode(model[0],mono,utf("ja"),utf(vad.getPath()),true);
                                state.check();
                                List<Cue> retry=Captions.speech(verified,mono,start);
                                if(!retry.isEmpty())part=retry;
                            }
                        }
                        if(!part.isEmpty()){
                            speech.addAll(part);
                            if("auto".equals(language[0])&&part.size()>=3&&mono.length>240000){
                                String detected=part.get(0).lang;
                                if(!"und".equals(detected)&&!detected.isEmpty())language[0]=detected;
                            }
                            state.update(lang(part.get(0).lang)+"   "+progress(end,duration),pct(end,duration));
                        }
                    }
                };
                long duration;
                boolean overlap=Runtime.getRuntime().availableProcessors()>=4&&!memoryLimited(l.app)&&
                        Runtime.getRuntime().maxMemory()>=160L*1024*1024;
                try(SpeechPipe pipe=new SpeechPipe(sink,overlap)){
                    duration=new AudioStream(pipe).process(l.app,m,opt.track);
                }
                rows=timeline(speech,duration);
            }finally{
                state.bind(0,0);
                if(model[0]!=0)Speech.free(model[0]);state.part(0);
            }
            if(rows.isEmpty())throw new IOException("未听清对白，试试指定语言或「细听对白」");
            origin=lang(rows.get(0).lang);
        }
        state.check();
        state.update("正在整理字幕",78);
        rows=timeline(rows,0);
        if(rows.isEmpty())throw new IOException("没有找到有效的字幕时间轴");
        return render(l,m,opt,state,new Transcript(rows,origin,track));
    }
    private static Result render(Library l,Movie m,Options opt,State state,Transcript text)throws Exception{
        final List<Cue> rows=text.rows;
        final boolean track=text.track,reading=opt.source==TEXT;
        final String origin=text.origin;
        ArrayList<Cue> output=new ArrayList<>(rows.size());
        Session session=state.session();
        Simplify simp=opt.output==2?null:session.converter(l.app);
        int fallback=0;
        String route="";
        if(opt.output==2)output.addAll(rows);
        else{
            List<Phrases.Group> units=Phrases.group(rows,track,
                    reading&&!"auto".equals(opt.language)?opt.language:null);
            Map<String,LinkedHashMap<String,String>> targets=new LinkedHashMap<>();
            int required=0;
            for(Phrases.Group g:units){
                state.check();
                if(!g.needsTranslation())continue;
                LinkedHashMap<String,String> bucket=targets.computeIfAbsent(g.lang,k->new LinkedHashMap<>());
                if(!bucket.containsKey(g.source)){bucket.put(g.source,null);required++;}
            }
            int hits=0;
            ArrayList<String> providers=new ArrayList<>(),reasons=new ArrayList<>();
            for(int provider:Online.order(opt.route)){
                if(hits==required)break;
                state.check();
                if(!Online.allowed(Online.choice(l.prefs),provider)){reasons.add("翻译方式已更改");continue;}
                String name=Online.service(provider);
                Online cloud=new Online(provider==Online.INDEX?session.indexGate:session.onlineGate,provider);
                state.update("联网翻译 · "+name,79);
                for(Map.Entry<String,LinkedHashMap<String,String>> e:targets.entrySet()){
                    state.check();
                    cloud.translate(l,e.getKey(),e.getValue(),simp,state);
                    if(!cloud.reason.isEmpty())break;
                }
                hits+=cloud.hits;
                if(cloud.hits>0)providers.add(name);
                if(hits<required){
                    reasons.add(name+" "+(cloud.reason.isEmpty()?"部分译文需复核":cloud.reason));
                    if(!Online.connected(l.app))break;
                }
            }
            String modelName="Hy-MT2";
            LinkedHashMap<String,String> local=new LinkedHashMap<>();
            if(required>hits){
                if(opt.online){
                    String last=reasons.isEmpty()?"部分译文需复核":reasons.get(reasons.size()-1);
                    state.update(last+"，转本地精译",80);
                }
                // Only local results may enter or leave this cache.
                for(LinkedHashMap<String,String> bucket:targets.values()){
                    for(Map.Entry<String,String> pair:bucket.entrySet())if(pair.getValue()==null){
                        String src=pair.getKey();
                        if(!local.containsKey(src))local.put(src,session.known(src));
                    }
                }
                if(local.containsValue(null)){
                    try{modelName=translateDistinct(l,session,local,simp,state);}
                    catch(Need need){
                        state.saveText(text);
                        String why=opt.online?(reasons.isEmpty()?"联网翻译未完成":reasons.get(reasons.size()-1))+" · ":"";
                        throw new Need(need.kit,why+need.getMessage());
                    }
                }
            }
            if(required>0){
                route=hits==required?"联网翻译":hits>0?"联网 + 本地":opt.online?"已转本地":"仅本地";
                if(!providers.isEmpty())route+=" · "+String.join(" + ",providers);
                if(required>hits)route+=" · "+modelName;
                if(!reasons.isEmpty())route+=" · "+String.join(" / ",reasons);
                route+=" · ";
            }
            for(Phrases.Group g:units){
                state.check();
                if(chinese(g.lang)){
                    for(Cue cue:g.rows){
                        String s=cue.text.trim();
                        if(track&&opt.output==0&&s.indexOf('\n')!=-1){
                            StringBuilder han=new StringBuilder();
                            for(String line:s.split("\n"))if(chinese(guess(line))){if(han.length()>0)han.append('\n');han.append(line);}
                            if(han.length()>0)s=han.toString();
                        }
                        output.add(cue.with(simp.convert(s)));
                    }
                    continue;
                }
                if(!g.needsTranslation()){output.addAll(g.rows);continue;}
                String result=targets.get(g.lang).get(g.source);
                if(result==null)result=Phrases.polish(g.source,local.get(g.source),g.lang);
                if(Phrases.invalid(g.source,result,g.lang)){fallback+=g.rows.size();output.addAll(g.rows);continue;}
                List<Cue> pieces=g.display(result,track);
                List<String> split=Phrases.divide(result,pieces);
                if(split==null){fallback+=g.rows.size();output.addAll(g.rows);continue;}
                for(int i=0;i<split.size();i++){
                    Cue item=pieces.get(i);
                    output.add(item.with(opt.output==1?split.get(i)+"\n"+item.text.trim():split.get(i)));
                }
            }
        }
        state.check();
        state.update("保存字幕并检查时间轴",98);
        state.beginSave();
        String note=l.save(m,output,true);
        return new Result(output.size(),origin+" · "+route+output.size()+" 条 · "+note+(fallback>0?" · "+fallback+" 条保留原文":""));
    }
    static String translateDistinct(Library library,Session session,LinkedHashMap<String,String> memo,
                                   Simplify simp,State state)throws Exception{
        long mt=0;
        state.update("准备本地精译 · Hy-MT2",79);
        while(!session.translators.tryAcquire(300,java.util.concurrent.TimeUnit.MILLISECONDS)){
            state.check();state.update("等待翻译模型释放内存",79);
        }
        try{
            state.check();
            ArrayList<String> work=new ArrayList<>();
            for(Map.Entry<String,String> entry:memo.entrySet())if(entry.getValue()==null){
                String known=session.known(entry.getKey());
                if(known!=null)entry.setValue(known);else work.add(entry.getKey());
            }
            if(work.isEmpty())return "Hy-MT2";
            File root=ModelService.root(library.app);
            boolean hasFull=Kit.PRO.ready(root),hasLight=Kit.LITE.ready(root);
            if(!hasFull&&!hasLight)throw new Need(Kit.LITE,"需要离线翻译模型");
            int level=localLevel(library.app);
            if(level==WAIT_FOR_MEMORY){
                state.update("等待更多可用内存",79);
                for(int attempt=0;attempt<8&&level==WAIT_FOR_MEMORY;attempt++){
                    state.check();Thread.sleep(350);level=localLevel(library.app);
                }
                if(level==WAIT_FOR_MEMORY)throw new IOException("内存暂时不足，请关闭其他应用后重试。已保留原字幕");
            }
            boolean light=level==LIGHT||!hasFull;
            if(light&&!hasLight)throw new Need(Kit.LITE,"内存有限，需轻量翻译模型");
            if(!light){
                try{mt=openTranslator(library.app,false,state);}
                catch(IOException|IllegalStateException ex){
                    state.check();
                    if(localLevel(library.app)==WAIT_FOR_MEMORY)throw new IOException("内存不足，已保留原字幕");
                    light=true;
                }
            }
            if(light){
                if(!hasLight)throw new Need(Kit.LITE,"高精度翻译无法加载，需轻量翻译模型");
                try{mt=openTranslator(library.app,true,state);}
                catch(IllegalStateException ex){throw new IOException("翻译模型未能加载，可切换到「仅原文」");}
            }
            state.bind(2,mt);
            for(int i=0;i<work.size();){
                state.check();
                // Preserve sentence boundaries and positions. Longer lines use the
                // original chunked translator. Independent short sentences can
                // share a model pass, including the cached prompt.
                int n=0,capacity=0;
                while(i+n<work.size()&&n<4){
                    String line=work.get(i+n);
                    if(line.length()>95||capacity+line.length()>195)break;
                    capacity+=line.length();n++;
                }
                n=Math.max(1,n);
                state.update((light?"轻量精译   ":"本地精译   ")+(i+1)+" / "+work.size(),80+(int)(17.0*i/work.size()));
                byte[][] result=null;
                if(n>1){
                    byte[][] inputs=new byte[n][];int[] limits=new int[n];
                    for(int j=0;j<n;j++){
                        String item=work.get(i+j);inputs[j]=utf(item);limits[j]=limit(item);
                    }
                    result=Translation.runBatch(mt,inputs,limits);
                }
                for(int j=0;j<n;j++){
                    state.check();
                    String item=work.get(i+j);
                    String value=result==null?null:clean(item,result[j]);
                    if(value==null)value=translate(mt,item,state);
                    if(value!=null)value=simp.convert(value);
                    if(value==null||value.isEmpty())value=item;
                    memo.put(item,value);session.store(item,value);
                }
                i+=n;
            }
            return light?"Hy-MT2 轻量":"Hy-MT2";
        }finally{
            state.bind(0,0);
            try{if(mt!=0)Translation.free(mt);}
            finally{session.translators.release();state.part(0);}
        }
    }
    static int limit(String part){return Math.min(210,Math.max(36,part.length()*2+18));}
    private static String clean(String part,byte[] text){
        if(text==null)return null;
        String r=new String(text,StandardCharsets.UTF_8).trim();
        r=r.replaceFirst("^(中文翻译|中文译文|译文|翻译结果|翻译|简体中文)[：:]\\s*","").trim();
        if(r.length()>1&&r.startsWith("“")&&r.endsWith("”")&&!part.startsWith("“"))r=r.substring(1,r.length()-1);
        if(r.isEmpty()||r.contains("<｜")||r.contains("-->")||r.contains("\uFFFD")||r.length()>Math.max(32,part.length()*3))return null;
        if(!r.matches("(?s).*[\u3400-\u9fff].*")&&part.length()>4)return null;
        return r;
    }
    static String translate(long mt,String input,State state)throws InterruptedException{
        ArrayList<String> parts=new ArrayList<>();
        String txt=input;
        while(txt.length()>220){
            int pos=220;
            while(pos>130&&"，。！？.,!? ".indexOf(txt.charAt(pos-1))<0)pos--;
            if(Character.isHighSurrogate(txt.charAt(pos-1)))pos--;
            parts.add(txt.substring(0,pos).trim());txt=txt.substring(pos).trim();
        }
        if(!txt.isEmpty())parts.add(txt);
        StringBuilder result=new StringBuilder();
        for(String part:parts){
            state.check();
            String r=clean(part,Translation.run(mt,utf(part),limit(part)));
            state.check();
            if(r==null)return null;
            result.append(r);
        }
        return result.toString();
    }
}
