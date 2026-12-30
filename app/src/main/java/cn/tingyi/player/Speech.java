package cn.tingyi.player;

final class Speech {
    static { NativeCpu.load("tywhisper"); }
    private Speech() {}
    static native long open(byte[] path,long offset,long size,int threads);
    static native byte[] decode(long handle,float[] pcm,byte[] language,byte[] vadPath,boolean detail);
    static native void cancel(long handle);
    static native void free(long h);
}
