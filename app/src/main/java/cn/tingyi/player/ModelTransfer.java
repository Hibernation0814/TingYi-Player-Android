package cn.tingyi.player;

import java.io.*;
import java.net.URL;
import java.net.HttpURLConnection;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.regex.*;
import javax.net.ssl.HttpsURLConnection;
import static cn.tingyi.player.ModelCatalog.*;

/** Downloads are append-only until exact size and SHA-256 match. Only finalized
 * files are visible to the recognizer. Each job can be paused, even during I/O.
 * The only persistent state needed to resume is the verified-prefix candidate
 * in the application's private directory. The entire file is verified at EOF. */
final class ModelTransfer {
    interface Monitor {
        void check(boolean needsNetwork)throws IOException;
        void progress(String stage,long done,long total);
        default HttpsURLConnection connect(URL url)throws IOException{
            return (HttpsURLConnection)url.openConnection();
        }
        default void socket(HttpURLConnection conn){}
    }
    static final class Paused extends IOException {
        Paused(String message){super(message);}
    }
    static final class Invalid extends IOException {
        Invalid(String message){super(message);}
    }
    private static final Pattern RANGE=Pattern.compile("bytes (\\d+)-(\\d+)/(\\d+)",Pattern.CASE_INSENSITIVE);
    private static final int BUFFER=128*1024;
    private static final long ROOM=12L*1024*1024;
    private final File root;
    private final Monitor m;
    private long total,complete;
    ModelTransfer(File root,Monitor monitor){this.root=root;m=monitor;}
    private void prepare(Kit kit,boolean importing)throws IOException{
        if(!root.isDirectory()&&!root.mkdirs())throw new IOException("无法打开模型目录");
        total=0;complete=0;
        for(Part p:kit.parts)if(!p.ready(root)){
            remove(p.staging(root));
            if(p.partial(root).length()>p.bytes)remove(p.partial(root));
            total+=importing?p.installedBytes:p.bytes;
        }
        long required=kit.storage(root,importing)+ROOM;
        if(root.getUsableSpace()<required)throw new IOException("存储空间不足，至少需 "+size(required)+" 空闲空间");
    }
    void download(Kit kit)throws IOException{
        prepare(kit,false);
        for(Part p:kit.parts){
            if(p.ready(root))continue;
            File partial=p.partial(root);
            byte[] buffer=new byte[BUFFER];
            IOException failure=null;
            String[] urls=p.urls();
            int attempts=0;
            for(String endpoint:urls){
                m.check(false);
                try{
                    if(partial.length()<p.bytes){
                        m.progress((attempts==0?"正在连接 · ":"切换下载源 · ")+p.label,complete+partial.length(),total);
                        m.check(true);
                        transfer(p,partial,new URL(endpoint),buffer);
                    }
                    if(!matches(partial,p.bytes,p.hash,p.label)){
                        remove(partial);
                        throw new Invalid("模型校验未通过，已丢弃错误文件");
                    }
                    failure=null;break;
                }catch(Paused ex){throw ex;}
                catch(IOException ex){
                    m.check(false);failure=ex;attempts++;
                }
            }
            if(failure!=null){
                if(failure instanceof Invalid)throw failure;
                throw new IOException("下载中断，已保留进度。请检查网络后继续",failure);
            }
            m.check(false);
            if(p==Part.LIGHT){
                File tmp=p.staging(root);
                try{
                    TernaryPack.write(partial,tmp,(done,sum)->{m.check(false);m.progress("正在准备轻量翻译",done,sum);});
                    if(!matches(tmp,p.installedBytes,p.installedHash,p.label))throw new Invalid("转换校验失败，可重新准备");
                    publish(p,tmp);
                    remove(partial);
                }finally{if(tmp.exists())tmp.delete();}
            }else publish(p,partial);
            complete+=p.bytes;
        }
    }
    // Never run or install an APK supplied through the system file picker.
    // Read only named entries. No archive-supplied path is used on disk.
    void fromArchive(Kit kit,FileInputStream stream)throws IOException{
        prepare(kit,true);
        m.check(false);
        ModelArchive zip=new ModelArchive(stream.getChannel(),kit,root);
        byte[] buffer=new byte[BUFFER];
        for(Part p:kit.parts)if(!p.ready(root)){
            m.check(false);
            File tmp=p.staging(root);
            try{
                zip.seek(p);
                try(FileOutputStream out=new FileOutputStream(tmp)){
                    copy(stream,out,buffer,p.installedBytes,0,false,"正在导入 · "+p.label);
                    out.getFD().sync();
                }
                if(!matches(tmp,p.installedBytes,p.installedHash,p.label))throw new Invalid("模型校验未通过，请选择原版 1.5 安装包");
                publish(p,tmp);
                remove(p.partial(root));
                complete+=p.installedBytes;
            }finally{if(tmp.exists())tmp.delete();}
        }
    }
    private void publish(Part p,File staged)throws IOException{
        m.check(false);
        if(staged.length()!=p.installedBytes)throw new Invalid("文件不完整");
        // Same directory, so the switch never exposes a half-written model.
        Files.move(staged.toPath(),p.file(root).toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
    }
    private boolean matches(File file,long expected,String hash,String label)throws IOException{
        if(file.length()!=expected)return false;
        MessageDigest digest;
        try{digest=MessageDigest.getInstance("SHA-256");}catch(NoSuchAlgorithmException ex){throw new AssertionError(ex);}
        byte[] buf=new byte[BUFFER];
        try(InputStream in=new FileInputStream(file)){
            long seen=0;
            for(int read;(read=in.read(buf))>=0;){
                m.check(false);
                digest.update(buf,0,read);seen+=read;
                m.progress("校验文件 · "+label,seen,expected);
            }
        }
        StringBuilder sb=new StringBuilder();
        for(byte b:digest.digest()){sb.append(Character.forDigit((b>>4)&15,16));sb.append(Character.forDigit(b&15,16));}
        return sb.toString().equals(hash);
    }
    static boolean permitted(URL url){
        String host=url.getHost().toLowerCase(Locale.ROOT);
        return "https".equalsIgnoreCase(url.getProtocol())&&(url.getPort()==-1||url.getPort()==443)&&
                url.getUserInfo()==null&&(host.equals("modelscope.cn")||host.endsWith(".modelscope.cn"));
    }
    private HttpsURLConnection open(URL url,long start)throws IOException{
        for(int count=0;count<6;count++){
            m.check(true);
            if(!permitted(url))throw new Invalid("下载地址超出受信任范围");
            HttpsURLConnection c=m.connect(url);
            boolean keep=false;
            try{
                m.socket(c);
                c.setInstanceFollowRedirects(false);
                c.setConnectTimeout(12000);c.setReadTimeout(25000);c.setUseCaches(false);
                c.setRequestProperty("Accept-Encoding","identity");
                c.setRequestProperty("User-Agent","TingYi/1.6 Android");
                c.setRequestProperty("Range","bytes="+start+"-");
                int status=c.getResponseCode();
                if(status==301||status==302||status==303||status==307||status==308){
                    String loc=c.getHeaderField("Location");
                    if(loc==null)throw new IOException("缺少下载地址");
                    url=new URL(url,loc);continue;
                }
                keep=true;return c;
            }finally{if(!keep){m.socket(null);c.disconnect();}}
        }
        throw new IOException("下载跳转次数过多");
    }
    static long expectedCount(int status,String range,long position,long expected,long length)throws IOException{
        if(status==200){
            if(length>=0&&length!=expected)throw new Invalid("下载文件大小不符");
            return expected;
        }
        if(status!=206)throw new IOException("下载服务暂不可用");
        Matcher matcher=RANGE.matcher(range==null?"":range.trim());
        if(!matcher.matches())throw new Invalid("下载范围缺失");
        try{
            long first=Long.parseLong(matcher.group(1)),last=Long.parseLong(matcher.group(2)),size=Long.parseLong(matcher.group(3));
            if(size!=expected||first!=position||last<first||last>=size||(length>=0&&length!=last-first+1))
                throw new Invalid("续传位置不一致，已保留之前的进度");
            return last-first+1;
        }catch(NumberFormatException e){throw new Invalid("下载范围错误");}
    }
    private void transfer(Part p,File file,URL url,byte[] buf)throws IOException{
        int rounds=0;
        while(file.length()<p.bytes){
            if(++rounds>2048)throw new IOException("下载未完成");
            long start=file.length();
            HttpsURLConnection c=open(url,start);
            try{
                int status=c.getResponseCode();
                if(c.getContentEncoding()!=null&&!"identity".equalsIgnoreCase(c.getContentEncoding()))throw new Invalid("下载编码异常");
                long span=expectedCount(status,c.getHeaderField("Content-Range"),start,p.bytes,c.getContentLengthLong());
                if(status==200)start=0; // never append a complete response to a partial file
                m.check(true);
                try(InputStream input=c.getInputStream();FileOutputStream out=new FileOutputStream(file,start>0)){
                    copy(input,out,buf,span,start,true,"正在下载 · "+p.label);
                    if(input.read()!=-1)throw new Invalid("下载内容超出预期大小");
                    out.getFD().sync();
                }
            }finally{m.socket(null);c.disconnect();}
        }
    }
    private void copy(InputStream in,FileOutputStream out,byte[] buf,long bytes,long offset,boolean net,String stage)throws IOException{
        long received=0;
        while(received<bytes){
            m.check(net);
            int n=in.read(buf,0,(int)Math.min(bytes-received,buf.length));
            if(n<0)throw new EOFException("文件接收中断");
            if(n==0)continue;
            out.write(buf,0,n);received+=n;
            m.progress(stage,complete+offset+received,total);
        }
    }
}
