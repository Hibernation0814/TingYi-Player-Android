package cn.tingyi.player;

/** Policy in MiB. A preference for two jobs never overrides system memory
 * pressure. Do not interrupt work when capacity falls; defer the next start. */
final class WorkBudget {
    static final int AUTO=0, ONE=1, TWO=2;
    static int slots(int mode,int cpus,long total,long headroom,boolean stressed,boolean light,boolean heavy){
        if(mode==ONE||stressed||total<1600)return 1;
        if(mode!=TWO&&(cpus<4||total<3400))return 1;
        if(heavy&&(total<5200||headroom<2000))return 1;
        long required=light?500:total<3400?1050:1250;
        if(headroom<required)return 1;
        return 2;
    }
    static int threads(int cpuCount,int jobs){
        return Math.min(4,Math.max(1,(cpuCount-1)/Math.max(1,jobs)));
    }
}
