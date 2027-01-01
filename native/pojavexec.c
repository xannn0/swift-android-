// libpojavexec.so: the native side of the patched LWJGL's GLFW (Zalith Launcher 2's LWJGL build).
// The Java classes expect a library with this name. It provides the window, an OpenGL ES context
// (translated to OpenGL by gl4es) and hooks for input. This is Swift's own code, written against the
// interface of that jar; it does not copy Zalith's native sources.
#include <jni.h>
#include <dlfcn.h>
#include <pthread.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include <unistd.h>
#include <EGL/egl.h>
#include <GLES3/gl3.h>
#include <stdio.h>
#include <android/log.h>
#include <android/native_window_jni.h>

#define EXPORT __attribute__((visibility("default")))
#define LOG(...) __android_log_print(ANDROID_LOG_INFO, "swift-pojavexec", __VA_ARGS__)

typedef struct { EGLContext ctx; } Ctx;

static pthread_mutex_t lock = PTHREAD_MUTEX_INITIALIZER;
static pthread_cond_t have_window = PTHREAD_COND_INITIALIZER;
static ANativeWindow *g_win;
static EGLDisplay g_dpy = EGL_NO_DISPLAY;
static EGLConfig g_cfg;
static EGLSurface g_surf = EGL_NO_SURFACE;
static Ctx *g_cur;
static int g_es = 3;
static char g_gl4es[1024];

// ---- Called from Android (GameBridge.kt) ----

JNIEXPORT void JNICALL Java_dev_swift_android_GameBridge_nativeSetSurface(JNIEnv *env, jclass c, jobject surface) {
    (void)c;
    pthread_mutex_lock(&lock);
    if (g_win) { ANativeWindow_release(g_win); g_win = NULL; }
    if (surface) g_win = ANativeWindow_fromSurface(env, surface);
    pthread_cond_broadcast(&have_window);
    pthread_mutex_unlock(&lock);
}

JNIEXPORT void JNICALL Java_dev_swift_android_GameBridge_nativeSetGl4es(JNIEnv *env, jclass c, jstring path) {
    (void)c;
    const char *p = (*env)->GetStringUTFChars(env, path, NULL);
    strncpy(g_gl4es, p, sizeof g_gl4es - 1);
    (*env)->ReleaseStringUTFChars(env, path, p);
}

// ---- The C functions the patched LWJGL looks up by name ----

static void fb_size(int *w, int *h) {
    EGLint a = 0, b = 0;
    if (g_surf == EGL_NO_SURFACE || !eglQuerySurface(g_dpy, g_surf, EGL_WIDTH, &a) || !eglQuerySurface(g_dpy, g_surf, EGL_HEIGHT, &b)) { a = 0; b = 0; }
    *w = a; *h = b;
}

EXPORT int pojavInit(void) {
    // The window may arrive a moment after Java starts.
    pthread_mutex_lock(&lock);
    struct timespec t; clock_gettime(CLOCK_REALTIME, &t); t.tv_sec += 10;
    while (!g_win) { if (pthread_cond_timedwait(&have_window, &lock, &t) != 0) break; }
    int ok = g_win != NULL;
    pthread_mutex_unlock(&lock);
    if (!ok) { LOG("pojavInit: no window after 10 s"); return 0; }

    g_dpy = eglGetDisplay(EGL_DEFAULT_DISPLAY);
    EGLint maj, min;
    if (g_dpy == EGL_NO_DISPLAY || !eglInitialize(g_dpy, &maj, &min)) { LOG("eglInitialize failed 0x%x", eglGetError()); return 0; }
    eglBindAPI(EGL_OPENGL_ES_API);
    EGLint attrs[] = { EGL_RENDERABLE_TYPE, 0x0040, EGL_SURFACE_TYPE, EGL_WINDOW_BIT, EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8,
                       EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, 8, EGL_DEPTH_SIZE, 24, EGL_STENCIL_SIZE, 8, EGL_NONE };
    EGLint n = 0;
    if (!eglChooseConfig(g_dpy, attrs, &g_cfg, 1, &n) || n < 1) {
        g_es = 2; attrs[1] = EGL_OPENGL_ES2_BIT;
        if (!eglChooseConfig(g_dpy, attrs, &g_cfg, 1, &n) || n < 1) { LOG("no EGL config"); return 0; }
    }
    // gl4es learns where to find EGL functions and how big the screen is before its first OpenGL call.
    if (g_gl4es[0]) {
        void *h = dlopen(g_gl4es, RTLD_NOW | RTLD_GLOBAL);
        if (!h) { LOG("gl4es: %s", dlerror()); }
        else {
            void (*setproc)(void *(*)(const char *)) = (void (*)(void *(*)(const char *)))dlsym(h, "set_getprocaddress");
            void (*setfb)(void (*)(int *, int *)) = (void (*)(void (*)(int *, int *)))dlsym(h, "set_getmainfbsize");
            if (setproc) setproc((void *(*)(const char *))eglGetProcAddress);
            if (setfb) setfb(fb_size);
        }
    }
    LOG("pojavInit ok (OpenGL ES %d)", g_es);
    return 1;
}

EXPORT void *pojavCreateContext(void *share) {
    if (g_surf == EGL_NO_SURFACE) {
        g_surf = eglCreateWindowSurface(g_dpy, g_cfg, g_win, NULL);
        if (g_surf == EGL_NO_SURFACE) { LOG("window surface failed 0x%x", eglGetError()); return NULL; }
    }
    EGLint a[] = { EGL_CONTEXT_CLIENT_VERSION, g_es, EGL_NONE };
    Ctx *c = calloc(1, sizeof *c);
    c->ctx = eglCreateContext(g_dpy, g_cfg, share ? ((Ctx *)share)->ctx : EGL_NO_CONTEXT, a);
    if (c->ctx == EGL_NO_CONTEXT) { LOG("context failed 0x%x", eglGetError()); free(c); return NULL; }
    return c;
}

EXPORT void pojavMakeCurrent(void *window) {
    Ctx *c = (Ctx *)window;
    if (!c) { eglMakeCurrent(g_dpy, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT); g_cur = NULL; return; }
    if (!eglMakeCurrent(g_dpy, g_surf, g_surf, c->ctx)) { LOG("makeCurrent failed 0x%x", eglGetError()); return; }
    g_cur = c;
}

EXPORT void *pojavGetCurrentContext(void) { return g_cur; }
static volatile long g_frames;
// Diagnostic: now and then, read a few pixels of what is about to be shown and say what colour they are. This tells
// "the game drew black" apart from "the game drew something and the screen doesn't show it".
static void sample_pixels(void) {
    int w, h; fb_size(&w, &h);
    if (w <= 0 || h <= 0) return;
    GLint oldRead = 0; glGetIntegerv(GL_READ_FRAMEBUFFER_BINDING, &oldRead);
    glBindFramebuffer(GL_READ_FRAMEBUFFER, 0);
    const int xs[5] = { w / 2, w / 4, 3 * w / 4, w / 2, w / 2 }, ys[5] = { h / 2, h / 2, h / 2, h / 4, 3 * h / 4 };
    unsigned char px[5][4] = {{0}};
    for (int i = 0; i < 5; i++) glReadPixels(xs[i], ys[i], 1, 1, GL_RGBA, GL_UNSIGNED_BYTE, px[i]);
    glBindFramebuffer(GL_READ_FRAMEBUFFER, (GLuint)oldRead);
    fprintf(stderr, "[swift] frame %ld pixels (centre, left, right, top, bottom):", (long)g_frames);
    for (int i = 0; i < 5; i++) fprintf(stderr, " %02x%02x%02x%02x", px[i][0], px[i][1], px[i][2], px[i][3]);
    fprintf(stderr, "\n");
    // The state the game left behind at the end of its frame. A wrong value here (an empty scissor box, colours masked
    // off, a one-pixel viewport, no program) would explain a frame that draws nothing.
    GLint vp[4] = {0}, sc[4] = {0}, prog = 0, drawFbo = 0, readFbo = 0, tex = 0; GLboolean cm[4] = {0};
    glGetIntegerv(GL_VIEWPORT, vp); glGetIntegerv(GL_SCISSOR_BOX, sc); glGetIntegerv(GL_CURRENT_PROGRAM, &prog);
    glGetIntegerv(GL_DRAW_FRAMEBUFFER_BINDING, &drawFbo); glGetIntegerv(GL_TEXTURE_BINDING_2D, &tex); glGetBooleanv(GL_COLOR_WRITEMASK, cm);
    readFbo = oldRead;
    fprintf(stderr, "[swift]   viewport %d,%d %dx%d  scissor %s %d,%d %dx%d  colormask %d%d%d%d  blend %d  depth %d  cull %d  program %d  tex2d %d  drawFbo %d readFbo %d\n",
        vp[0], vp[1], vp[2], vp[3], glIsEnabled(GL_SCISSOR_TEST) ? "ON" : "off", sc[0], sc[1], sc[2], sc[3], cm[0], cm[1], cm[2], cm[3],
        glIsEnabled(GL_BLEND), glIsEnabled(GL_DEPTH_TEST), glIsEnabled(GL_CULL_FACE), prog, tex, drawFbo, readFbo);
    int errs = 0; GLenum e; while ((e = glGetError()) != GL_NO_ERROR && errs < 8) { fprintf(stderr, "[swift]   GL error 0x%x\n", e); errs++; }
    fflush(stderr);
}

EXPORT void pojavSwapBuffers(void) {
    if (g_surf == EGL_NO_SURFACE) return;
    if (g_frames == 120 || (g_frames > 0 && g_frames % 600 == 0 && g_frames <= 6000)) sample_pixels();
    if (!eglSwapBuffers(g_dpy, g_surf)) {
        static int reported;
        if (!reported++) { fprintf(stderr, "[swift] eglSwapBuffers failed: 0x%x\n", eglGetError()); fflush(stderr); }
    }
    g_frames++;
}
EXPORT void pojavSwapInterval(int i) { eglSwapInterval(g_dpy, i); }
EXPORT void pojavSetWindowHint(int hint, int value) { (void)hint; (void)value; }
EXPORT void pojavPumpEvents(void *window) { (void)window; }
EXPORT void pojavStartPumping(void) {}
EXPORT void pojavStopPumping(void) {}
EXPORT void pojavTerminate(void) {}

// ---- JNI natives of org.lwjgl.glfw.GLFW and CallbackBridge. Input comes in a later step; these are quiet stubs. ----

#define GLFW(ret, name, ...) JNIEXPORT ret JNICALL Java_org_lwjgl_glfw_GLFW_##name(JNIEnv *env, jclass cls, ##__VA_ARGS__)
#define BRIDGE(ret, name, ...) JNIEXPORT ret JNICALL Java_org_lwjgl_glfw_CallbackBridge_##name(JNIEnv *env, jclass cls, ##__VA_ARGS__)

// Callbacks LWJGL registers (function pointers into Java), the window they belong to and a virtual cursor.
// Events come from the Android UI thread and are delivered straight to those callbacks, as GLFW would from its event loop.
enum { CB_KEY, CB_CHAR, CB_CHARMODS, CB_ENTER, CB_POS, CB_BUTTON, CB_SCROLL };
static void *g_cb[7];
static jlong g_cbwin;
static volatile int g_ready, g_grab;
static double g_cx, g_cy;
static int g_inlog;
// First few input events (and any that get dropped) go to the game log, so a "touch does nothing" report can be diagnosed.
#define INLOG(what, cbidx) do { if (g_inlog < 14) { g_inlog++; fprintf(stderr, "[swift] input %s: ready=%d callback=%s grab=%d\n", what, (int)g_ready, g_cb[cbidx] ? "set" : "MISSING", (int)g_grab); fflush(stderr); } } while (0)

// Runs while the patched GLFW class is still initialising. It reads the window size from a static that only the
// launcher can set, through GLFW.internalChangeMonitorSize. Without this the size stays 0 and Minecraft ends up with a
// 1x1 viewport: it runs and plays sound but draws nothing.
GLFW(void, nativeInitializeGLFWNativeBridge) {
    int w = 0, h = 0;
    pthread_mutex_lock(&lock);
    if (g_win) { w = ANativeWindow_getWidth(g_win); h = ANativeWindow_getHeight(g_win); }
    pthread_mutex_unlock(&lock);
    if (w <= 0 || h <= 0) { LOG("window size unknown when GLFW started"); return; }
    jmethodID m = (*env)->GetStaticMethodID(env, cls, "internalChangeMonitorSize", "(II)V");
    if (!m) { (*env)->ExceptionClear(env); LOG("GLFW.internalChangeMonitorSize not found"); return; }
    (*env)->CallStaticVoidMethod(env, cls, m, (jint)w, (jint)h);
    if ((*env)->ExceptionCheck(env)) { (*env)->ExceptionDescribe(env); (*env)->ExceptionClear(env); }
    LOG("window size %dx%d", w, h);
}
GLFW(jlong, nglfwSetCharCallback, jlong w, jlong f) { (void)env; (void)cls; g_cbwin = w; jlong old = (jlong)g_cb[1]; g_cb[1] = (void *)f; return old; }
GLFW(jlong, nglfwSetCharModsCallback, jlong w, jlong f) { (void)env; (void)cls; g_cbwin = w; jlong old = (jlong)g_cb[2]; g_cb[2] = (void *)f; return old; }
GLFW(jlong, nglfwSetCursorEnterCallback, jlong w, jlong f) { (void)env; (void)cls; g_cbwin = w; jlong old = (jlong)g_cb[3]; g_cb[3] = (void *)f; return old; }
GLFW(jlong, nglfwSetCursorPosCallback, jlong w, jlong f) { (void)env; (void)cls; g_cbwin = w; jlong old = (jlong)g_cb[4]; g_cb[4] = (void *)f; return old; }
GLFW(jlong, nglfwSetKeyCallback, jlong w, jlong f) { (void)env; (void)cls; g_cbwin = w; jlong old = (jlong)g_cb[0]; g_cb[0] = (void *)f; return old; }
GLFW(jlong, nglfwSetMouseButtonCallback, jlong w, jlong f) { (void)env; (void)cls; g_cbwin = w; jlong old = (jlong)g_cb[5]; g_cb[5] = (void *)f; return old; }
GLFW(jlong, nglfwSetScrollCallback, jlong w, jlong f) { (void)env; (void)cls; g_cbwin = w; jlong old = (jlong)g_cb[6]; g_cb[6] = (void *)f; return old; }
GLFW(void, nglfwSetShowingWindow, jlong w) { (void)env; (void)cls; (void)w; }
GLFW(void, gwResetEventWait) { (void)env; (void)cls; }
GLFW(void, gwStopEventWait) { (void)env; (void)cls; }
GLFW(jint, gwWaitEvents, jdouble timeout, jboolean b) {
    (void)env; (void)cls; (void)b;
    useconds_t us = timeout > 0 && timeout < 0.05 ? (useconds_t)(timeout * 1e6) : 10000;
    usleep(us);
    return 0;
}
GLFW(jint, gwPostEmptyEvent) { (void)env; (void)cls; return 0; }
GLFW(void, nglfwGetCursorPos, jlong w, jobject x, jobject y) {
    (void)cls; (void)w;
    double *px = (*env)->GetDirectBufferAddress(env, x), *py = (*env)->GetDirectBufferAddress(env, y);
    if (px) *px = g_cx;
    if (py) *py = g_cy;
}
GLFW(void, nglfwGetCursorPosA, jlong w, jdoubleArray x, jdoubleArray y) {
    (void)cls; (void)w;
    jdouble cx = g_cx, cy = g_cy;
    (*env)->SetDoubleArrayRegion(env, x, 0, 1, &cx);
    (*env)->SetDoubleArrayRegion(env, y, 0, 1, &cy);
}
GLFW(void, glfwSetCursorPos, jlong w, jdouble x, jdouble y) { (void)env; (void)cls; (void)w; g_cx = x; g_cy = y; }

BRIDGE(void, nativeSendData, jboolean a, jint t, jstring s) { (void)env; (void)cls; (void)a; (void)t; (void)s; }
BRIDGE(jboolean, nativeSetInputReady, jboolean r) { (void)env; (void)cls; g_ready = r; return JNI_TRUE; }
BRIDGE(jstring, nativeClipboard, jint a, jbyteArray b) { (void)env; (void)cls; (void)a; (void)b; return NULL; }

// LWJGL 3.4's GLFW reports a gamepad as always present and reads its state from these shared buffers.
// There is no physical controller behind them: buttons stay released and sticks centred.
static unsigned char g_pad_buttons[32];
static float g_pad_axes[8];
GLFW(jlong, internalGetGamepadDataPointer) { (void)env; (void)cls; return (jlong)(intptr_t)g_pad_buttons; }
BRIDGE(jobject, nativeCreateGamepadButtonBuffer) { (void)cls; return (*env)->NewDirectByteBuffer(env, g_pad_buttons, 15); }
BRIDGE(jobject, nativeCreateGamepadAxisBuffer) { (void)cls; return (*env)->NewDirectByteBuffer(env, g_pad_axes, 6 * sizeof(float)); }
BRIDGE(jboolean, nativeEnableGamepadDirectInput) { (void)env; (void)cls; return JNI_TRUE; }
BRIDGE(jboolean, nativeNotifyLauncher, jint a, jintArray b) { (void)env; (void)cls; (void)a; (void)b; return JNI_FALSE; }
BRIDGE(void, nativeSetGrabbing, jboolean g) { (void)env; (void)cls; g_grab = g; }
BRIDGE(void, nativeSetCursorShape, jint s) { (void)env; (void)cls; (void)s; }

// The patched LWJGL calls this after loading gl4es, to let the renderer adjust internals. Nothing is needed yet.
JNIEXPORT void JNICALL Java_org_lwjgl_opengl_PojavRendererInit_nativeInitGl4esInternals(JNIEnv *env, jclass cls, jobject provider) {
    (void)env; (void)cls; (void)provider;
}

// ---- Input from the Android side (dev.swift.android.GameBridge). ----

typedef void (*KeyCb)(jlong, int, int, int, int);
typedef void (*CharCb)(jlong, unsigned);
typedef void (*CharModsCb)(jlong, unsigned, int);
typedef void (*PosCb)(jlong, double, double);
typedef void (*ButtonCb)(jlong, int, int, int);

#define GB(ret, name, ...) JNIEXPORT ret JNICALL Java_dev_swift_android_GameBridge_##name(JNIEnv *env, jclass c, ##__VA_ARGS__)

GB(jboolean, nativeIsGrabbing) { (void)env; (void)c; return g_grab ? JNI_TRUE : JNI_FALSE; }
GB(void, nativeSendKey, jint key, jint scancode, jint action, jint mods) {
    (void)env; (void)c;
    INLOG("key", CB_KEY);
    if (g_ready && g_cb[CB_KEY]) ((KeyCb)g_cb[CB_KEY])(g_cbwin, key, scancode, action, mods);
}
GB(void, nativeSendChar, jint cp) {
    (void)env; (void)c;
    if (!g_ready) return;
    if (g_cb[CB_CHAR]) ((CharCb)g_cb[CB_CHAR])(g_cbwin, (unsigned)cp);
    if (g_cb[CB_CHARMODS]) ((CharModsCb)g_cb[CB_CHARMODS])(g_cbwin, (unsigned)cp, 0);
}
GB(void, nativeSendButton, jint button, jint action, jint mods) {
    (void)env; (void)c;
    INLOG(action ? "mouse-down" : "mouse-up", CB_BUTTON);
    if (g_ready && g_cb[CB_BUTTON]) ((ButtonCb)g_cb[CB_BUTTON])(g_cbwin, button, action, mods);
}
GB(void, nativeSendCursor, jdouble x, jdouble y) {
    (void)env; (void)c;
    g_cx = x; g_cy = y;
    INLOG("cursor", CB_POS);
    if (g_ready && g_cb[CB_POS]) ((PosCb)g_cb[CB_POS])(g_cbwin, x, y);
}
GB(void, nativeMoveCursor, jdouble dx, jdouble dy) {
    (void)env; (void)c;
    g_cx += dx; g_cy += dy;
    if (g_ready && g_cb[CB_POS]) ((PosCb)g_cb[CB_POS])(g_cbwin, g_cx, g_cy);
}
GB(void, nativeSendScroll, jdouble dx, jdouble dy) {
    (void)env; (void)c;
    if (g_ready && g_cb[CB_SCROLL]) ((PosCb)g_cb[CB_SCROLL])(g_cbwin, dx, dy);
}
GB(jlong, nativeFrames) { (void)env; (void)c; return g_frames; }
