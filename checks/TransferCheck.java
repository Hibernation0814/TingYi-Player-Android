package cn.tingyi.player;

import java.io.*;
import java.net.URL;
import java.nio.file.*;
import java.util.zip.ZipFile;
import static cn.tingyi.player.ModelCatalog.*;

/** Standalone host checks. Use a new, disposable directory for each run. */
public class TransferCheck {
    static void require(boolean ok){if(!ok)throw new AssertionError();}
    static void badRange(int code,String range,long first,long length)throws Exception{
        try{ModelTransfer.expectedCount(code,range,first,1024,length);throw new AssertionError(range);}
        catch(IOException expected){}
    }
    static class Log implements ModelTransfer.Monitor {
        boolean paused;
        long at;
        String last="";
        public void check(boolean net)throws IOException{if(paused)throw new ModelTransfer.Paused("pause test");}
        public void progress(String stage,long done,long all){
            if(!stage.equals(last)){System.out.println(stage+" "+done+" of "+all);last=stage;}
            if(at>0&&stage.startsWith("正在下载")&&done>=at)paused=true;
            require(done<=all&&done>=0);
        }
    }
    static void read(ModelTransfer transfer, Kit kit,ZipFile zip)throws Exception{
        try(FileInputStream in=new FileInputStream(zip.getName())){transfer.fromArchive(kit,in);}
    }
    static void corruptArchive(File dir,ZipFile zip)throws Exception{
        // Same length, wrong content. It must fail the digest and leave no model.
        File test=File.createTempFile("invalid",".zip",dir);
        try{
            try(java.util.zip.ZipOutputStream z=new java.util.zip.ZipOutputStream(new FileOutputStream(test))){
                for(Part p:Kit.SCREEN.parts){
                    byte[] zero=new byte[32768];
                    java.util.zip.CRC32 sum=new java.util.zip.CRC32();
                    for(long left=p.installedBytes;left>0;left-=zero.length)sum.update(zero,0,(int)Math.min(left,zero.length));
                    java.util.zip.ZipEntry entry=new java.util.zip.ZipEntry(p.archiveEntry());
                    entry.setMethod(java.util.zip.ZipEntry.STORED);entry.setSize(p.installedBytes);
                    entry.setCompressedSize(p.installedBytes);entry.setCrc(sum.getValue());z.putNextEntry(entry);
                    for(long left=p.installedBytes;left>0;left-=zero.length)z.write(zero,0,(int)Math.min(left,zero.length));
                    z.closeEntry();
                }
            }
            try(ZipFile wrong=new ZipFile(test)){
                try{read(new ModelTransfer(dir,new Log()),Kit.SCREEN,wrong);throw new AssertionError();}
                catch(ModelTransfer.Invalid expected){require(expected.getMessage().contains("校验"));}
            }
            require(!Kit.SCREEN.ready(dir)&&ModelCatalog.disk(dir)==0);
            // Do not replace partials on interruption, never publish staging files.
            try{
                read(new ModelTransfer(dir,new Log(){
                    public void progress(String stage,long n,long all){if(n>200000)paused=true;}
                }),Kit.STANDARD,zip);
                throw new AssertionError();
            }catch(ModelTransfer.Paused expected){}
            require(ModelCatalog.disk(dir)==0&&!Kit.STANDARD.ready(dir));
            System.out.println("PASS invalid archive, cancelled import and cleanup");
        }finally{Files.deleteIfExists(test.toPath());}
    }
    public static void main(String[] args)throws Exception{
        File dir=new File(args[0]);
        require(dir.mkdirs());
        require(ModelTransfer.expectedCount(206,"bytes 20-1023/1024",20,1024,1004)==1004);
        require(ModelTransfer.expectedCount(206,"bytes 20-255/1024",20,1024,-1)==236);
        require(ModelTransfer.expectedCount(200,null,20,1024,1024)==1024);
        badRange(206,null,20,1024);badRange(206,"bytes 30-1023/1024",20,994);
        badRange(206,"bytes 20-1024/1024",20,1005);badRange(206,"bytes 0-100/101",0,101);
        badRange(206,"bytes 20-1023/1024",20,999);badRange(416,null,0,-1);badRange(200,null,30,4);
        require(ModelTransfer.permitted(new URL("https://cdn-lfs-cn-1.modelscope.cn/foo")));
        for(String s:new String[]{"https://badmodelscope.cn/","https://modelscope.cn.example/","http://modelscope.cn","https://user@modelscope.cn/","https://modelscope.cn:100/test"})
            require(!ModelTransfer.permitted(new URL(s)));
        require(Kit.STANDARD.pendingBytes(dir)==60592723);
        require(Kit.LITE.storage(dir,false)==996073344);
        require(ModelCatalog.speech(dir,false,false,false,false)==Kit.STANDARD);
        require(ModelCatalog.speech(dir,false,false,false,true)==Kit.DETAIL);
        require(ModelCatalog.speech(dir,true,false,false,false)==Kit.FAST);
        require(ModelCatalog.speech(dir,true,true,false,false)==Kit.DETAIL);
        System.out.println("PASS policy, origins, ranges");
        try(ZipFile zip=new ZipFile(args[1])){
            if(args[2].equals("net")){
                Log pause=new Log();pause.at=2400000;
                try{new ModelTransfer(dir,pause).download(Kit.STANDARD);throw new AssertionError();}
                catch(ModelTransfer.Paused expected){}
                require(!Kit.STANDARD.ready(dir)&&Part.VAD.ready(dir)&&Part.BASE.held(dir)>0);
                System.out.println("PASS paused "+Part.BASE.held(dir));
                new ModelTransfer(dir,new Log()).download(Kit.STANDARD);
                require(Kit.STANDARD.ready(dir)&&Part.BASE.held(dir)==0);
                new ModelTransfer(dir,new Log()).download(Kit.SCREEN);
                require(Kit.SCREEN.ready(dir)&&ModelCatalog.disk(dir)==76196198);
            }else if(args[2].equals("edges")){
                for(Kit k:new Kit[]{Kit.LITE,Kit.PRO,Kit.FAST,Kit.DETAIL}){
                    for(Part p:k.parts)if(!p.ready(dir)){
                        try(InputStream in=p==Part.LIGHT?new FileInputStream(args[3]):zip.getInputStream(zip.getEntry(p.archiveEntry()));
                            OutputStream out=new BufferedOutputStream(new FileOutputStream(p.partial(dir)))){
                            long left=p.bytes-196608;
                            byte[] block=new byte[128*1024];
                            while(left>0){
                                int count=in.read(block,0,(int)Math.min(block.length,left));require(count>0);
                                out.write(block,0,count);left-=count;
                            }
                        }
                    }
                    new ModelTransfer(dir,new Log()).download(k);
                    require(k.ready(dir));
                    System.out.println("PASS remote tail + complete SHA "+k);
                }
            }else{
                corruptArchive(dir,zip);
                try(ZipFile base=new ZipFile(args[3])){
                    try{read(new ModelTransfer(dir,new Log()),Kit.FAST,base);throw new AssertionError();}
                    catch(ModelTransfer.Invalid expected){}
                    require(ModelCatalog.disk(dir)==0);
                }
                for(Kit k:Kit.values()){
                    read(new ModelTransfer(dir,new Log()),k,zip);require(k.ready(dir));
                }
                require(ModelCatalog.disk(dir)==1965727350L);
                new ModelTransfer(dir,new Log()).download(Kit.PRO);
                require(ModelCatalog.speech(dir,false,false,false,true)==Kit.DETAIL);
                Kit.FAST.delete(dir);require(Kit.STANDARD.ready(dir)&&Kit.DETAIL.ready(dir));
                Kit.DETAIL.delete(dir);require(Kit.STANDARD.ready(dir));
                Kit.STANDARD.delete(dir);require(!Part.VAD.ready(dir));
                for(Kit k:Kit.values())k.delete(dir);
                require(ModelCatalog.disk(dir)==0);
            }
            for(Kit k:Kit.values())k.delete(dir);
            require(ModelCatalog.disk(dir)==0);
            System.out.println("PASS "+args[2]);
        }
    }
}