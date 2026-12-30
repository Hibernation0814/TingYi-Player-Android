package cn.tingyi.player;

import java.io.*;
import java.util.*;

/** All download locations and both input/output digests are part of the signed app.
 * HTTP never supplies filenames, destinations, checksums, code or metadata for the UI. */
final class ModelCatalog {
    private ModelCatalog(){}
    private static final String MIRROR="https://modelscope.cn/models/";
    private static final String REPO="https://modelscope.cn/api/v1/models/";
    private static final String ASR="cloudlnk/whisper.cpp",BACKUP="viggocx/whisper.cpp";
    private static final String OCR="RapidAI/RapidOCR",TENCENT="Tencent-Hunyuan/Hy-MT2-1.8B-";
    enum Part {
        VAD("silero.bin","语音检测",885098,"2aa269b785eeb53a82983a20501ddf7c1d9c48e33ab63a41391ac6c9f7fb6987",ASR,"ggml-silero-v6.2.0.bin"),
        TINY("quick.bin","快速识别",32152673,"818710568da3ca15689e31a743197b520007872ff9576237bda97bd1b469c3d7",ASR,"ggml-tiny-q5_1.bin"),
        BASE("balanced.bin","标准识别",59707625,"422f1ae452ade6f30a004d7e5c6a43195e4433bc370bf23fac9cc591f01a8898",ASR,"ggml-base-q5_1.bin"),
        SMALL("speech.bin","细听对白",190085487,"ae85e4a935d7a567bd102fe55afc16bb595bdb618e11b2fc7591bc08120411bb",ASR,"ggml-small-q5_1.bin"),
        LIGHT("translate-small.gguf","轻量翻译",461860800,"cc497fe8f033b52b3b8b00a7669e9661435432f9d4cd43f7ed24400c01507a93",
                TENCENT+"1.25Bit-GGUF","Hy-MT2-1.8B-1.25Bit.gguf",534212544,"d50fd43d49e3ff35de00146cae5555aed9b8afdf587c1c53aa04960e25014bf9"),
        FULL("translate.gguf","高精度翻译",1133080448,"dc5f44fcf1fa496ee7ad725982c0c8c553a4de00259b53af84c4b89fb0c06699",
                TENCENT+"GGUF","Hy-MT2-1.8B-Q4_K_M.gguf"),
        DET("det.onnx","文字检测",4745517,"d2a7720d45a54257208b1e13e36a8479894cb74155a5efe29462512d42f49da9",
                OCR,"onnx/PP-OCRv4/det/ch_PP-OCRv4_det_mobile.onnx"),
        REC("rec.onnx","文字识别",10857958,"48fc40f24f6d2a207a2b1091d3437eb3cc3eb6b676dc3ef9c37384005483683b",
                OCR,"onnx/PP-OCRv4/rec/ch_PP-OCRv4_rec_mobile.onnx");
        final String name,label,hash,installedHash,repo,object;
        final long bytes,installedBytes;
        Part(String name,String label,long bytes,String hash,String repo,String object){
            this(name,label,bytes,hash,repo,object,bytes,hash);
        }
        Part(String name,String label,long bytes,String hash,String repo,String object,long installed,String expected){
            this.name=name;this.label=label;this.bytes=bytes;this.hash=hash;this.repo=repo;this.object=object;
            installedBytes=installed;installedHash=expected;
        }
        String[] urls(){
            String primary=MIRROR+repo+"/resolve/master/"+object;
            if(this==TINY||this==BASE||this==SMALL)return new String[]{primary,MIRROR+BACKUP+"/resolve/master/"+object};
            return new String[]{primary,REPO+repo+"/repo?Revision=master&FilePath="+object};
        }
        String archiveEntry(){return "assets/"+((this==VAD||this==DET||this==REC)?"":"models/")+name;}
        File file(File root){return new File(root,installedHash.substring(0,16)+"-"+name);}
        File partial(File root){return new File(root,hash.substring(0,16)+"-"+name+".part");}
        File staging(File root){return new File(root,file(root).getName()+".tmp");}
        boolean ready(File root){
            File target=file(root);
            return target.isFile()&&target.length()==installedBytes;
        }
        long held(File root){
            long n=partial(root).length();
            return n<=bytes?n:0;
        }
    }
    enum Kit {
        STANDARD("标准识别","日常视频，兼顾速度和准确度","Whisper Base",Part.VAD,Part.BASE),
        FAST("快速识别","节省流量，适合简单对白","Whisper Tiny",Part.VAD,Part.TINY),
        DETAIL("细听对白","适合日语、弱音和复杂对白","Whisper Small",Part.VAD,Part.SMALL),
        LITE("轻量翻译","离线使用，占用内存较少","腾讯 Hy-MT2 1.8B",Part.LIGHT),
        PRO("高精度翻译","离线使用，建议内存充足时下载","腾讯 Hy-MT2 1.8B · Q4",Part.FULL),
        SCREEN("画面识别","读取画面下方的中英文硬字幕","RapidOCR · PP-OCRv4",Part.DET,Part.REC);
        final String title,hint,model;
        final Part[] parts;
        Kit(String title,String hint,String model,Part... parts){this.title=title;this.hint=hint;this.model=model;this.parts=parts;}
        boolean speech(){return this==FAST||this==STANDARD||this==DETAIL;}
        boolean translation(){return this==LITE||this==PRO;}
        boolean ready(File root){for(Part p:parts)if(!p.ready(root))return false;return true;}
        long pendingBytes(File root){
            long bytes=0;
            for(Part p:parts)if(!p.ready(root))bytes+=p.bytes-p.held(root);
            return bytes;
        }
        long heldBytes(File root){
            long bytes=0;
            for(Part p:parts)if(!p.ready(root))bytes+=p.held(root);
            return bytes;
        }
        long storage(File root,boolean importing){
            long bytes=0;
            for(Part p:parts)if(!p.ready(root)){
                if(importing)bytes+=p.installedBytes;
                else bytes+=p.bytes-p.held(root)+(p==Part.LIGHT?p.installedBytes:0);
            }
            return bytes;
        }
        long releaseBytes(File root){
            long n=0;
            for(Part p:owned(root))n+=p.file(root).length()+p.partial(root).length()+p.staging(root).length();
            return n;
        }
        private List<Part> owned(File root){
            boolean shared=false;
            if(speech()){
                for(Kit k:values())if(k!=this&&k.speech()){
                    Part p=k.parts[1];
                    if(p.ready(root)||p.partial(root).isFile())shared=true;
                }
            }
            ArrayList<Part> list=new ArrayList<>();
            for(Part p:parts)if(p!=Part.VAD||!shared)list.add(p);
            return list;
        }
        void delete(File root)throws IOException{
            for(Part p:owned(root)){
                remove(p.staging(root));remove(p.partial(root));remove(p.file(root));
            }
        }
    }
    static long disk(File root){
        long size=0;
        for(Part p:Part.values())size+=p.file(root).length()+p.partial(root).length()+p.staging(root).length();
        return size;
    }
    static void remove(File f)throws IOException{
        if(f.exists()&&!f.delete())throw new IOException("无法清理模型文件，请关闭正在生成的任务后重试");
    }
    static String size(long n){
        if(n>=1000000000L)return String.format(Locale.ROOT,"%.2f GB",n/1e9);
        if(n>=1000000)return String.format(Locale.ROOT,"%.1f MB",n/1e6);
        if(n>0)return Math.max(1,(n+999)/1000)+" KB";
        return "0 MB";
    }
    static final class Need extends IOException {
        final Kit kit;
        Need(Kit kit,String reason){super(reason);this.kit=kit;}
    }
    // A single installed speech model can serve all ordinary audio tasks.
    // Explicit detailed recognition is the only mode that requires Small.
    static Kit speech(File root,boolean limited,boolean detailed,boolean fast,boolean japanese){
        if(detailed)return Kit.DETAIL;
        Kit preferred=fast||limited?Kit.FAST:japanese?Kit.DETAIL:Kit.STANDARD;
        if(preferred.ready(root))return preferred;
        if(Kit.STANDARD.ready(root))return Kit.STANDARD;
        if(!limited&&Kit.DETAIL.ready(root))return Kit.DETAIL;
        if(Kit.FAST.ready(root))return Kit.FAST;
        return preferred;
    }
}
