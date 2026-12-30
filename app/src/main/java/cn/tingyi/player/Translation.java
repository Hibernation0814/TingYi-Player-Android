package cn.tingyi.player;

final class Translation {
    static { NativeCpu.load("tylang"); }
    private Translation() {}
    static native long open(byte[] path,long offset,int threads);
    static native byte[] run(long handle,byte[] text,int max);
    static native byte[][] runBatch(long handle,byte[][] input,int[] limits);
    static native void cancel(long handle);
    static native void free(long handle);
}
