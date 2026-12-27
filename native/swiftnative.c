// Swift Android native layer (C). This first version only proves the C toolchain, the library
// packaging and loading work on the phone. The graphics bridge (EGL/GL, window surface, input)
// is added here step by step. See docs/ROADMAP.md.
#include <jni.h>

JNIEXPORT jstring JNICALL
Java_dev_swift_android_NativeProbe_nativeDescribe(JNIEnv *env, jclass cls) {
    (void)cls;
#if defined(__clang__)
    return (*env)->NewStringUTF(env, "clang " __clang_version__);
#else
    return (*env)->NewStringUTF(env, "unknown compiler");
#endif
}
