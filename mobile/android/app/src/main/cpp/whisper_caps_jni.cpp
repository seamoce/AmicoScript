#include <jni.h>
#include <asm/hwcap.h>
#include <sys/auxv.h>

extern "C" JNIEXPORT jboolean JNICALL
Java_org_amicoscript_phase0_WhisperCpu_hasDotprod(JNIEnv *, jobject) {
    // Check the kernel's process-wide capability, not a CPU name or /proc/cpuinfo.
    return (getauxval(AT_HWCAP) & HWCAP_ASIMDDP) != 0 ? JNI_TRUE : JNI_FALSE;
}
