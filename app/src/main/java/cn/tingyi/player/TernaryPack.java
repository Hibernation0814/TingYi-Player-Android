package cn.tingyi.player;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * Repack only the verified Tencent 1.25-bit GGUF to the TQ1_0 layout used
 * by the bundled llama.cpp. Same layout as repack-light.py. No network,
 * model-sized allocations or extra quantization. Validate the output hash
 * before publishing it. The caller owns and removes the temporary file.
 */
final class TernaryPack {
    private TernaryPack(){}
    interface Progress {void at(long done,long total)throws IOException;}
    private static final int[] SIZE={1,1,2,2,4,4,4,1,-1,-1,8,8,8};
    private static final byte[][] TRITS=new byte[32][4];
    static {
        for(int slot=0;slot<32;slot++){
            int sign=(slot&16)==0?1:-1,zero=(slot>>>2)&3,n=0;
            for(int j=0;j<4;j++){
                int v=0;
                if(j!=zero){v=n==0||(slot&(1<<(n-1)))==0?sign:-sign;n++;}
                TRITS[slot][j]=(byte)(1+v);
            }
        }
    }
    private static int count(ByteBuffer b)throws IOException{
        long n=b.getLong();
        if(n<0||n>6400000)throw bad();
        return (int)n;
    }
    private static IOException bad(){return new IOException("轻量翻译文件格式不匹配，请重新下载");}
    private static void skip(ByteBuffer b,int type,int depth)throws IOException{
        if(type<0||type>=SIZE.length||depth>3)throw bad();
        if(type==9){
            int elem=b.getInt(),n=count(b);
            for(int i=0;i<n;i++)skip(b,elem,depth+1);
        }else{
            int size=type==8?count(b):SIZE[type];
            b.position(b.position()+size);
        }
    }
    private static class Entry {
        int pos,type;
        long length,source,target;
    }
    private static long align(long n){return (n+31L)&~31L;}
    static void write(File source,File destination,Progress progress)throws IOException{
        byte[] header=new byte[6400000];
        try(RandomAccessFile f=new RandomAccessFile(source,"r")){
            progress.at(0,source.length());
            f.readFully(header);
            ByteBuffer b=ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN);
            if(b.getInt()!=0x46554747||b.getInt()!=3)throw bad();
            int nt=count(b),keys=count(b),ft=-1;
            if(nt>8192||keys>16384)throw bad();
            for(int i=0;i<keys;i++){
                int length=count(b);
                if(length>2048)throw bad();
                String field=new String(header,b.position(),length,StandardCharsets.UTF_8);
                b.position(b.position()+length);
                int t=b.getInt();
                if("general.file_type".equals(field)){
                    if(t!=4||b.getInt(b.position())!=41)throw bad();
                    ft=b.position();
                }
                skip(b,t,0);
            }
            if(ft<0)throw bad();
            b.putInt(ft,36);
            List<Entry> entries=new ArrayList<>();
            for(int i=0;i<nt;i++){
                skip(b,8,0);
                int dim=b.getInt();
                if(dim<1||dim>4)throw bad();
                long n=1;
                for(int k=0;k<dim;k++){
                    long len=b.getLong();
                    if(len<1||len>1000000)throw bad();
                    n=Math.multiplyExact(n,len);
                }
                Entry e=new Entry();
                e.pos=b.position();e.type=b.getInt();e.source=b.getLong();
                if(e.type==0)e.length=n*4;
                else if((e.type==14||e.type==42)&&n%256==0)e.length=n/256*(e.type==42?42:210);
                else throw bad();
                entries.add(e);
            }
            int first=(int)align(b.position());
            entries.sort(Comparator.comparingLong(e->e.source));
            long next=0;
            for(Entry e:entries){
                e.target=first+next;
                b.putInt(e.pos,e.type==42?34:e.type);
                b.putLong(e.pos+4,next);
                if(e.source<0||e.length<1||first+e.source+e.length>source.length())throw bad();
                next=align(next+(e.type==42?e.length/42*54:e.length));
            }
            byte[] trits=new byte[256],in=new byte[42*8192],out=new byte[54*8192],zero=new byte[32];
            try(FileOutputStream raw=new FileOutputStream(destination);
                BufferedOutputStream sink=new BufferedOutputStream(raw,128*1024)){
                sink.write(header,0,first);
                long cursor=first;
                for(Entry e:entries){
                    long pad=e.target-cursor;
                    if(pad<0||pad>31)throw bad();
                    sink.write(zero,0,(int)pad);cursor=e.target;
                    f.seek(first+e.source);
                    long left=e.length;
                    while(left>0){
                        int bytes=(int)Math.min(left,in.length);
                        f.readFully(in,0,bytes);
                        if(e.type==42){
                            int end=blocks(in,bytes,out,trits);
                            sink.write(out,0,end);cursor+=end;
                        }else{sink.write(in,0,bytes);cursor+=bytes;}
                        left-=bytes;
                        progress.at(f.getFilePointer(),source.length());
                    }
                }
                sink.write(zero,0,(int)(align(cursor)-cursor));
                sink.flush();raw.getFD().sync();
            }
        }catch(ArithmeticException|IndexOutOfBoundsException|IllegalArgumentException|java.nio.BufferUnderflowException e){
            throw bad();
        }
    }
    private static int blocks(byte[] in,int bytes,byte[] out,byte[] v){
        int p=0;
        for(int start=0;start<bytes;start+=42){
            for(int i=0;i<64;i++){
                int code=((in[start+(i>>1)]>>>((i&1)*4))&15)|(((in[start+32+(i>>3)]>>>(i&7))&1)<<4);
                int k=(i&0x30)*4+(i&15);
                byte[] group=TRITS[code];
                v[k]=group[0];v[k+16]=group[1];v[k+32]=group[2];v[k+48]=group[3];
            }
            for(int i=0;i<32;i++){
                int value=v[i]*81+v[i+32]*27+v[i+64]*9+v[i+96]*3+v[i+128];
                out[p++]=(byte)((value*256+242)/243);
            }
            for(int i=160;i<176;i++){
                int value=v[i]*81+v[i+16]*27+v[i+32]*9+v[i+48]*3+v[i+64];
                out[p++]=(byte)((value*256+242)/243);
            }
            for(int i=240;i<244;i++){
                int value=v[i]*27+v[i+4]*9+v[i+8]*3+v[i+12];
                out[p++]=(byte)((value*256+80)/81);
            }
            out[p++]=in[start+40];out[p++]=in[start+41];
        }
        return p;
    }
}
