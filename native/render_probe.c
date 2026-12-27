// Render probe: proves, on the real phone, that a window surface, an EGL context and the gl4es
// OpenGL layer all work before Minecraft is involved. Each step reports its own result, so a
// failure names the exact step. The same pieces become the game's graphics bridge later.
#include <jni.h>
#include <dlfcn.h>
#include <stdarg.h>
#include <stdio.h>
#include <string.h>
#include <EGL/egl.h>
#include <GLES2/gl2.h>
#include <android/native_window_jni.h>

#define BUF 4096
static void say(char *out, const char *fmt, ...) {
    size_t n = strlen(out);
    va_list ap; va_start(ap, fmt);
    vsnprintf(out + n, BUF - n, fmt, ap);
    va_end(ap);
}

typedef const unsigned char *(*GetString)(unsigned int);
typedef void (*ClearColor)(float, float, float, float);
typedef void (*Clear)(unsigned int);
typedef void *(*ProcLoader)(const char *);
typedef void (*SetGetProc)(ProcLoader);

static EGLDisplay g_dpy; static EGLSurface g_surf;
// gl4es asks for the size of the main framebuffer; answer from the real surface.
static void fb_size(int *w, int *h) {
    EGLint a = 0, b = 0;
    if (!eglQuerySurface(g_dpy, g_surf, EGL_WIDTH, &a) || !eglQuerySurface(g_dpy, g_surf, EGL_HEIGHT, &b)) { a = 0; b = 0; }
    *w = a; *h = b;
}
typedef void (*SetFbSize)(void (*)(int *, int *));

static const char *str(const unsigned char *s) { return s ? (const char *)s : "(null)"; }

static void run(ANativeWindow *win, const char *gl4es, char *out) {
    EGLDisplay dpy = eglGetDisplay(EGL_DEFAULT_DISPLAY);
    EGLint major = 0, minor = 0;
    if (dpy == EGL_NO_DISPLAY || !eglInitialize(dpy, &major, &minor)) { say(out, "FAIL EGL: eglInitialize (0x%x)\n", eglGetError()); return; }
    say(out, "OK   EGL %d.%d\n", major, minor);
    eglBindAPI(EGL_OPENGL_ES_API);

    EGLConfig cfg = NULL; EGLint n = 0; int es = 3;
    EGLint attrs[] = { EGL_RENDERABLE_TYPE, 0x0040 /* ES3 */, EGL_SURFACE_TYPE, EGL_WINDOW_BIT,
                       EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, 8, EGL_DEPTH_SIZE, 24, EGL_NONE };
    if (!eglChooseConfig(dpy, attrs, &cfg, 1, &n) || n < 1) {
        es = 2; attrs[1] = EGL_OPENGL_ES2_BIT;
        if (!eglChooseConfig(dpy, attrs, &cfg, 1, &n) || n < 1) { say(out, "FAIL EGL: no usable config\n"); return; }
    }
    say(out, "OK   EGL config (OpenGL ES %d, 24-bit depth)\n", es);

    EGLSurface surf = eglCreateWindowSurface(dpy, cfg, win, NULL);
    if (surf == EGL_NO_SURFACE) { say(out, "FAIL EGL: window surface (0x%x)\n", eglGetError()); return; }
    EGLint ctxa[] = { EGL_CONTEXT_CLIENT_VERSION, es, EGL_NONE };
    EGLContext ctx = eglCreateContext(dpy, cfg, EGL_NO_CONTEXT, ctxa);
    if (ctx == EGL_NO_CONTEXT) { say(out, "FAIL EGL: context (0x%x)\n", eglGetError()); return; }
    if (!eglMakeCurrent(dpy, surf, surf, ctx)) { say(out, "FAIL EGL: makeCurrent (0x%x)\n", eglGetError()); return; }
    say(out, "OK   GPU %s\n     %s\n", str(glGetString(GL_RENDERER)), str(glGetString(GL_VERSION)));

    void *h = dlopen(gl4es, RTLD_NOW | RTLD_GLOBAL);
    if (!h) { say(out, "FAIL gl4es: %s\n", dlerror()); return; }
    g_dpy = dpy; g_surf = surf;
    // This gl4es build has no explicit init: it starts on the first OpenGL call, with the EGL context current.
    SetGetProc setproc = (SetGetProc)dlsym(h, "set_getprocaddress");
    SetFbSize setfb = (SetFbSize)dlsym(h, "set_getmainfbsize");
    if (setproc) setproc((ProcLoader)eglGetProcAddress);
    if (setfb) setfb(fb_size);
    say(out, "OK   gl4es loaded (%s%s)\n", setproc ? "proc loader set" : "no proc loader hook", setfb ? ", framebuffer size hook set" : "");
    GetString gs = (GetString)dlsym(h, "glGetString");
    ClearColor cc = (ClearColor)dlsym(h, "glClearColor");
    Clear cl = (Clear)dlsym(h, "glClear");
    if (!gs || !cc || !cl) { say(out, "FAIL gl4es: OpenGL functions not found\n"); return; }
    say(out, "OK   gl4es answers\n     OpenGL %s\n     %s\n", str(gs(GL_VERSION)), str(gs(GL_RENDERER)));
    cc(0.08f, 0.39f, 1.0f, 1.0f);
    cl(GL_COLOR_BUFFER_BIT);
    if (eglSwapBuffers(dpy, surf)) say(out, "OK   drew a frame through gl4es (the screen should be blue)\n");
    else say(out, "FAIL EGL: swapBuffers (0x%x)\n", eglGetError());
    // The surface and context stay alive until the process ends, so the frame stays visible.
}

JNIEXPORT jstring JNICALL
Java_dev_swift_android_NativeProbe_nativeRenderProbe(JNIEnv *env, jclass cls, jobject surface, jstring gl4esPath) {
    (void)cls;
    char out[BUF]; out[0] = 0;
    ANativeWindow *win = ANativeWindow_fromSurface(env, surface);
    if (!win) return (*env)->NewStringUTF(env, "FAIL no window surface\n");
    const char *path = (*env)->GetStringUTFChars(env, gl4esPath, NULL);
    run(win, path, out);
    (*env)->ReleaseStringUTFChars(env, gl4esPath, path);
    return (*env)->NewStringUTF(env, out);
}
