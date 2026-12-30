package cn.tingyi.player;

/** Dispatch by the OS-reported instruction set. Other CPUs keep the original ABI. */
final class NativeCpu {
    private NativeCpu(){}
    private static native boolean hasDotProduct();
    private static boolean supported(){
        String arch=System.getProperty("os.arch","");
        if(!"aarch64".equalsIgnoreCase(arch)&&!"arm64".equalsIgnoreCase(arch))return false;
        try{System.loadLibrary("tycaps");return hasDotProduct();}
        catch(UnsatisfiedLinkError ignored){return false;}
    }
    static final boolean DOT=supported();
    static void load(String base){
        if(DOT)try{System.loadLibrary(base+"_dot");return;}
        catch(UnsatisfiedLinkError ignored){/* Keep the baseline library usable. */}
        System.loadLibrary(base);
    }
}
