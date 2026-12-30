#include <jni.h>
#include <sys/auxv.h>
#include <asm/hwcap.h>

// This tiny dispatch library itself targets generic armv8-a. The optional
// models use only the extra SDOT/UDOT extension, never a device name.
JNIEXPORT jboolean JNICALL Java_cn_tingyi_player_NativeCpu_hasDotProduct(JNIEnv *env,jclass cls){
    (void)env;(void)cls;
    return (getauxval(AT_HWCAP)&HWCAP_ASIMDDP)!=0?JNI_TRUE:JNI_FALSE;
}
