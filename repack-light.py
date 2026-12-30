"""Repack the published Tencent Hy-MT2-1.8B-1.25Bit weights for llama.cpp TQ1_0.
Only changes ternary storage. Validate every repacked block, including fp16 scales.
Layout references: ggml-org/llama.cpp PR 22836 (stride 16) and ggml-quants.c TQ1_0.
Run with Python 3.11 or newer and NumPy. Inputs are strictly pinned.
"""
from pathlib import Path
import numpy as np
import sys,struct,math,hashlib,io,shutil
SHA="cc497fe8f033b52b3b8b00a7669e9661435432f9d4cd43f7ed24400c01507a93"
def digest(file):
    with file.open("rb") as f:return hashlib.file_digest(f,"sha256").hexdigest()

def ternary(index):
    # The upper two index bits select the zero lane. The remaining nonzero
    # values are relative to the first. This returns trits in {0,1,2}.
    s=-1 if index&16 else 1
    vals=[s,-s if index&1 else s,-s if index&2 else s]
    vals.insert((index//4)%4,0)
    return [x+1 for x in vals]

TABLE=np.array([ternary(i) for i in range(32)],dtype=np.uint8)
def pack_section(mat,n,width):
    v=mat.reshape(-1,n,width)
    k=np.zeros((len(v),width),np.uint16)
    for i in range(n):k=k*3+v[:,i]
    packed=((k*256+3**n-1)//(3**n)).astype(np.uint8)
    # Read back in the order that GGML uses, separate from the encoder.
    for j in range(n):
        x=((packed.astype(np.uint16)*3**j)&255)*3>>8
        if not np.array_equal(x,v[:,j]):raise ValueError("Truncated trit")
    return packed
def convert(chunk):
    w=np.frombuffer(chunk,np.uint8).reshape(-1,42)
    slot=np.empty((len(w),64),np.uint8)
    slot[:,0::2]=w[:,:32]&15
    slot[:,1::2]=w[:,:32]>>4
    slot+=np.unpackbits(w[:,32:40],axis=1,bitorder='little')*16
    values=TABLE[slot].reshape(-1,4,16,4).transpose(0,1,3,2).reshape(-1,256)
    return np.concatenate([pack_section(values[:,:160],5,32),
                           pack_section(values[:,160:240],5,16),
                           pack_section(values[:,240:],4,4),w[:,40:]],axis=1).tobytes()

def main(src,dst):
    if digest(src)!=SHA:raise ValueError('Use the pinned original tensor file')
    if dst.exists() or src.resolve()==dst.resolve():raise FileExistsError(dst)
    with src.open('rb') as f:
        data=io.BytesIO(f.read(6400000))
        def num(fmt):return struct.unpack('<'+fmt,data.read(struct.calcsize('<'+fmt)))[0]
        def string():return data.read(num('Q')).decode('utf8')
        def item(t):
            if t==8:return string()
            if t==9:
                tv=num('I')
                for _ in range(num('Q')):item(tv)
                return
            return num('BbHhIif?xxQqd'[t])
        assert data.read(4)==b'GGUF' and num('I')==3
        count,nk=num('Q'),num('Q')
        ftype=None;records=[]
        for _ in range(nk):
            name=string()
            t=num('I');pos=data.tell()
            value=item(t)
            if name=='general.file_type':
                assert t==4 and value==41
                ftype=pos
        for _ in range(count):
            key=string()
            n=math.prod(num('Q') for x in range(num('I')))
            j=data.tell()
            t=num('I');offset=num('Q')
            if t==42:
                assert n%256==0
                length=n//256*42
                new=n//256*54
            elif t==0:
                length=new=n*4
            elif t==14:
                assert n%256==0
                length=new=n//256*210
            else:raise ValueError(key)
            records.append((offset,j,key,t,length,new))
        start=(data.tell()+31)&~31
        header=bytearray(data.getbuffer()[:start])
        assert ftype is not None
        struct.pack_into('<I',header,ftype,36)
        off=0
        entries=[]
        for offset,j,key,t,length,new in sorted(records):
            struct.pack_into('<IQ',header,j,34 if t==42 else t,off)
            entries.append((start+offset,start+off,length,t))
            off=(off+new+31)&~31
        print("Repacking",len(entries),"tensors to",start+off,"bytes")
        with dst.open('xb') as out:
            out.write(header)
            for orig,at,length,t in entries:
                assert 0<=at-out.tell()<=31
                out.write(bytes(at-out.tell()))
                f.seek(orig)
                while length:
                    buf=f.read(min(length,42*32768 if t==42 else 4<<20))
                    if not buf:raise EOFError()
                    length-=len(buf)
                    out.write(convert(buf) if t==42 else buf)
            out.write(bytes(start+off-out.tell()))
    print(digest(dst),dst.name)
if __name__=="__main__":
    main(Path(sys.argv[1]),Path(sys.argv[2]))
