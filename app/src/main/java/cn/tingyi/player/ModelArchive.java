package cn.tingyi.player;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.util.*;
import static cn.tingyi.player.ModelCatalog.*;

/** Reads only the STORED model entries used in the 1.5 APK. SAF gives us an
 * open descriptor, not a filesystem path. Read its small central directory,
 * then seek to the requested payloads. Never reopen /proc/self/fd, create a
 * copy of the APK, use an entry name as a path, or load any executable code.
 * All sizes and final digests come from ModelCatalog, not the directory. */
final class ModelArchive {
    private static final int END=0x06054b50,CENTRAL=0x02014b50,LOCAL=0x04034b50;
    private static final int END_SIZE=22,CENTRAL_SIZE=46,LOCAL_SIZE=30;
    private final FileChannel in;
    private final long size;
    private final EnumMap<Part,Long> offsets=new EnumMap<>(Part.class);
    private static int u16(ByteBuffer b,int at){return b.getShort(at)&65535;}
    private static long u32(ByteBuffer b,int at){return b.getInt(at)&0xffffffffL;}
    private static void check(boolean ok)throws IOException{
        if(!ok)throw new ModelTransfer.Invalid("未找到匹配的模型，请选择 1.5 完整安装包");
    }
    private ByteBuffer read(long at,int count)throws IOException{
        check(at>=0&&count>=0&&at<=size-count);
        ByteBuffer data=ByteBuffer.allocate(count).order(ByteOrder.LITTLE_ENDIAN);
        in.position(at);
        while(data.hasRemaining())check(in.read(data)>0);
        data.rewind();return data;
    }
    private static boolean name(ByteBuffer b,int at,int n,Part part){
        byte[] expected=part.archiveEntry().getBytes(StandardCharsets.US_ASCII);
        if(expected.length!=n)return false;
        for(int i=0;i<n;i++)if(expected[i]!=b.get(at+i))return false;
        return true;
    }
    ModelArchive(FileChannel file,Kit kit,File root)throws IOException{
        this.in=file;size=in.size();
        check(size>=END_SIZE&&size<=0xffffffffL);
        int tailBytes=(int)Math.min(size,END_SIZE+65535);
        ByteBuffer tail=read(size-tailBytes,tailBytes);
        int e=tailBytes-END_SIZE;
        while(e>=0&&(tail.getInt(e)!=END||e+END_SIZE+u16(tail,e+20)!=tailBytes))e--;
        check(e>=0&&u16(tail,e+4)==0&&u16(tail,e+6)==0);
        int entries=u16(tail,e+10);
        long bytes=u32(tail,e+12),start=u32(tail,e+16);
        check(entries>0&&entries<=8192&&entries==u16(tail,e+8)&&
              bytes<=4*1024*1024&&start+bytes==size-tailBytes+e);
        ByteBuffer cd=read(start,(int)bytes);
        int p=0;
        for(int i=0;i<entries;i++){
            check(p<=bytes-CENTRAL_SIZE&&cd.getInt(p)==CENTRAL);
            int n=u16(cd,p+28);
            int next=p+CENTRAL_SIZE+n+u16(cd,p+30)+u16(cd,p+32);
            check(next<=bytes);
            if(n<=80)for(Part part:kit.parts){
                if(!name(cd,p+CENTRAL_SIZE,n,part))continue;
                check(!offsets.containsKey(part)&&u16(cd,p+10)==0&&(u16(cd,p+8)&1)==0&&
                      u32(cd,p+20)==part.installedBytes&&u32(cd,p+24)==part.installedBytes);
                long local=u32(cd,p+42);
                ByteBuffer header=read(local,LOCAL_SIZE+n);
                check(header.getInt(0)==LOCAL&&u16(header,8)==0&&(u16(header,6)&1)==0&&
                      u16(header,26)==n&&name(header,LOCAL_SIZE,n,part));
                long offset=local+LOCAL_SIZE+n+u16(header,28);
                check(offset+part.installedBytes<=start);
                offsets.put(part,offset);
            }
            p=next;
        }
        check(p==bytes);
        for(Part part:kit.parts)if(!part.ready(root))check(offsets.containsKey(part));
    }
    void seek(Part part)throws IOException{
        Long pos=offsets.get(part);check(pos!=null);
        in.position(pos);
    }
}
