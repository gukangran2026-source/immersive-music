// 沉浸播放 6.1 — 纯本地、原 MD3 UI。
// 宿主加载原始 UI DEX（本地资产 ui.dex）+ 新 Java 后端 DEX，注册 UI 回调和 3D 桥。
#include "pl/Mod.hpp"
#include "pl/ModMenu.hpp"
#include "pl/Logger.hpp"

#include <android/log.h>
#include <dlfcn.h>
#include <jni.h>
#include <sys/stat.h>

#include <filesystem>
#include <fstream>
#include <string>
#include <vector>

#include "FontPick.hpp"
#include "JavaBridge.hpp"
#include "WorldMesh.hpp"

namespace musicmod {
void setWorldScreenSize(int width, int height);
}

namespace {
constexpr const char *kTag = "MusicModMd3";

struct State {
  JavaVM *vm = nullptr;
  std::string modRoot;
  const std::string dataDir = "/storage/emulated/0/Android/media/org.levimc.launcher/沉浸播放/data";
  std::string uiDex;
  std::string backDex;
  jobject activity = nullptr;
  jobject uiLoader = nullptr;
  jobject backLoader = nullptr;
  jclass backendCls = nullptr;
  jclass worldCls = nullptr;
  jmethodID mStart = nullptr;
  jmethodID mStop = nullptr;
  jmethodID mOnAction = nullptr;
  jmethodID mOnMounted = nullptr;
  jmethodID mOnUnmounted = nullptr;
  jmethodID mOnForm = nullptr;
  jmethodID mOnTheme = nullptr;
  bool started = false;
};
State g;

void logLine(const std::string &s) { __android_log_print(ANDROID_LOG_INFO, kTag, "%s", s.c_str()); }
JNIEnv *attachEnv(JavaVM *vm, bool &attached) {
  attached = false;
  if (vm == nullptr) return nullptr;
  JNIEnv *env = nullptr;
  if (vm->GetEnv(reinterpret_cast<void **>(&env), JNI_VERSION_1_6) == JNI_OK) return env;
  if (vm->AttachCurrentThread(&env, nullptr) != JNI_OK) return nullptr;
  attached = true;
  return env;
}
void detachEnv(JavaVM *vm, bool attached) { if (attached && vm != nullptr) vm->DetachCurrentThread(); }

bool readFile(const std::string &path, std::string &out) {
  std::ifstream in(path, std::ios::binary);
  if (!in) return false;
  in.seekg(0, std::ios::end);
  const std::streamoff n = in.tellg();
  in.seekg(0, std::ios::beg);
  if (n <= 0) return false;
  out.resize(static_cast<std::size_t>(n));
  in.read(&out[0], n);
  return static_cast<bool>(in);
}

void jniLogNative(JNIEnv *env, jclass, jstring msg) {
  if (msg == nullptr) return;
  const char *p = env->GetStringUTFChars(msg, nullptr);
  if (p != nullptr) {
    __android_log_print(ANDROID_LOG_INFO, "ImmersiveMusic", "%s", p);
    env->ReleaseStringUTFChars(msg, p);
  }
}
void jniDrainNative(JNIEnv *, jclass) {}
jboolean jniContainerNative(JNIEnv *, jclass) { return JNI_FALSE; }

void callBackendString(const char *tag, jmethodID mid, jstring s) {
  if (g.vm == nullptr || g.backendCls == nullptr || mid == nullptr) return;
  bool attached = false;
  JNIEnv *env = attachEnv(g.vm, attached);
  if (env == nullptr) return;
  env->CallStaticVoidMethod(g.backendCls, mid, s);
  if (env->ExceptionCheck()) {
    __android_log_print(ANDROID_LOG_WARN, kTag, "backend %s exception", tag);
    env->ExceptionDescribe();
    env->ExceptionClear();
  }
  detachEnv(g.vm, attached);
}
void callBackendVoid(const char *tag, jmethodID mid) {
  if (g.vm == nullptr || g.backendCls == nullptr || mid == nullptr) return;
  bool attached = false;
  JNIEnv *env = attachEnv(g.vm, attached);
  if (env == nullptr) return;
  env->CallStaticVoidMethod(g.backendCls, mid);
  if (env->ExceptionCheck()) {
    __android_log_print(ANDROID_LOG_WARN, kTag, "backend %s exception", tag);
    env->ExceptionDescribe();
    env->ExceptionClear();
  }
  detachEnv(g.vm, attached);
}
void jniSinkAction(JNIEnv *, jclass, jstring action) {
  if (action == nullptr) return;
  callBackendString("onAction", g.mOnAction, action);
}
void jniSinkMounted(JNIEnv *, jclass) { callBackendVoid("onMounted", g.mOnMounted); }
void jniSinkUnmounted(JNIEnv *, jclass) { callBackendVoid("onUnmounted", g.mOnUnmounted); }
void jniSinkForm(JNIEnv *, jclass, jstring form) {
  if (form == nullptr) return;
  callBackendString("onForm", g.mOnForm, form);
}
void jniSinkTheme(JNIEnv *env, jclass, jint dark, jstring mode) {
  if (g.vm == nullptr || g.backendCls == nullptr || g.mOnTheme == nullptr) return;
  bool attached = false;
  JNIEnv *e = attachEnv(g.vm, attached);
  if (e == nullptr) return;
  e->CallStaticVoidMethod(g.backendCls, g.mOnTheme, dark, mode);
  if (e->ExceptionCheck()) {
    e->ExceptionClear();
  }
  detachEnv(g.vm, attached);
  (void)env;
}

const JNINativeMethod kUiNatives[] = {
    {"logNative", "(Ljava/lang/String;)V", reinterpret_cast<void *>(&jniLogNative)},
    {"drainMainThreadNative", "()V", reinterpret_cast<void *>(&jniDrainNative)},
    {"containerOpenNative", "()Z", reinterpret_cast<void *>(&jniContainerNative)},
};
const JNINativeMethod kSinkNatives[] = {
    {"onAction", "(Ljava/lang/String;)V", reinterpret_cast<void *>(&jniSinkAction)},
    {"onMounted", "()V", reinterpret_cast<void *>(&jniSinkMounted)},
    {"onUnmounted", "()V", reinterpret_cast<void *>(&jniSinkUnmounted)},
    {"onFormChanged", "(Ljava/lang/String;)V", reinterpret_cast<void *>(&jniSinkForm)},
    {"onThemeModeChanged", "(ILjava/lang/String;)V", reinterpret_cast<void *>(&jniSinkTheme)},
};

// 3D 桥。
void jniWorldText(JNIEnv *env, jclass, jstring text, jlong start, jlong end) {
  if (text == nullptr) return;
  const char *p = env->GetStringUTFChars(text, nullptr);
  if (p != nullptr) {
    musicmod::setWorldTextTimed(p, start, end);
    env->ReleaseStringUTFChars(text, p);
  }
}
void jniWorldPos(JNIEnv *, jclass, jlong pos) { musicmod::setWorldPlayPos(pos); }
void jniWorldEnabled(JNIEnv *, jclass, jboolean on) { musicmod::setMeshEnabled(on == JNI_TRUE); }
void jniScreen(JNIEnv *, jclass, jint w, jint h) { musicmod::setWorldScreenSize(w, h); }
void jniWorldLayout(JNIEnv *, jclass, jfloat d, jfloat l, jfloat sh, jfloat sv, jfloat px) {
  musicmod::setWorldLayout(d, l, sh, sv, px);
}
void jniWorldRing(JNIEnv *, jclass, jfloat a, jfloat b) { musicmod::setWorldRing(a, b); }
void jniWorldFollow(JNIEnv *, jclass, jboolean a, jboolean b, jboolean c, jboolean d) {
  musicmod::setWorldFollow(a == JNI_TRUE);
  musicmod::setWorldFollowV(b == JNI_TRUE);
  musicmod::setWorldKeepInView(c == JNI_TRUE);
  musicmod::setWorldAdaptive(d == JNI_TRUE);
}
jboolean jniWorldActive(JNIEnv *, jclass) { return musicmod::worldMeshActive() ? JNI_TRUE : JNI_FALSE; }
jboolean jniWorldPresent(JNIEnv *, jclass) { return musicmod::worldPresent() ? JNI_TRUE : JNI_FALSE; }
void jniWorldChar(JNIEnv *env, jclass, jlongArray arr) {
  if (arr == nullptr) return;
  const jsize n = env->GetArrayLength(arr);
  std::vector<long long> v(static_cast<std::size_t>(n));
  if (n > 0) env->GetLongArrayRegion(arr, 0, n, reinterpret_cast<jlong *>(v.data()));
  musicmod::setWorldCharStarts(v);
}
void jniWorldReveal(JNIEnv *, jclass, jboolean on) { musicmod::setWorldRevealWords(on == JNI_TRUE); }
void jniWorldPop(JNIEnv *, jclass, jboolean on) { musicmod::setWorldWordPop(on == JNI_TRUE); }
void jniWorldPopPreset(JNIEnv *, jclass, jint v) { musicmod::setWorldPopPreset(v); }
void jniWorldExitPreset(JNIEnv *, jclass, jint v) { musicmod::setWorldExitPreset(v); }
void jniWorldScheme(JNIEnv *, jclass, jint v) { musicmod::setWorldScheme(v); }
void jniWorldGlow(JNIEnv *, jclass, jboolean on) { musicmod::setWorldGlow(on == JNI_TRUE); }
void jniWorldGlowStrength(JNIEnv *, jclass, jfloat v) { musicmod::setWorldGlowStrength(v); }
void jniWorldGroundGlow(JNIEnv *, jclass, jboolean on) { musicmod::setWorldGroundGlow(on == JNI_TRUE); }
void jniWorldMerge(JNIEnv *, jclass, jboolean on) { musicmod::setWorldMergeChars(on == JNI_TRUE); }
void jniWorldWall(JNIEnv *, jclass, jboolean on) { musicmod::setWorldThroughWall(on == JNI_TRUE); }
void jniWorldFaceLock(JNIEnv *, jclass, jboolean on) { musicmod::setWorldFaceLock(on == JNI_TRUE); }
void jniWorldWiggle(JNIEnv *, jclass, jboolean on) { musicmod::setWorldWiggle(on == JNI_TRUE); }
void jniWorldViewFollow(JNIEnv *, jclass, jboolean on) { musicmod::setWorldViewFollow(on == JNI_TRUE); }
void jniWorldInertia(JNIEnv *, jclass, jboolean on) { musicmod::setWorldInertia(on == JNI_TRUE); }
void jniWorldFontMode(JNIEnv *env, jclass, jint mode, jstring file) {
  std::string f;
  if (file != nullptr) {
    const char *p = env->GetStringUTFChars(file, nullptr);
    if (p != nullptr) {
      f = p;
      env->ReleaseStringUTFChars(file, p);
    }
  }
  musicmod::setWorldFontMode(mode, f);
}
void jniWorldAdaptiveStrength(JNIEnv *, jclass, jfloat v) { musicmod::setWorldAdaptiveStrength(v); }

const JNINativeMethod kWorldNatives[] = {
    {"setWorldText", "(Ljava/lang/String;JJ)V", reinterpret_cast<void *>(&jniWorldText)},
    {"setWorldPos", "(J)V", reinterpret_cast<void *>(&jniWorldPos)},
    {"setWorldEnabled", "(Z)V", reinterpret_cast<void *>(&jniWorldEnabled)},
    {"setScreen", "(II)V", reinterpret_cast<void *>(&jniScreen)},
    {"setWorldLayout", "(FFFFF)V", reinterpret_cast<void *>(&jniWorldLayout)},
    {"setWorldRing", "(FF)V", reinterpret_cast<void *>(&jniWorldRing)},
    {"setWorldFollow", "(ZZZZ)V", reinterpret_cast<void *>(&jniWorldFollow)},
    {"worldActive", "()Z", reinterpret_cast<void *>(&jniWorldActive)},
    {"worldPresent", "()Z", reinterpret_cast<void *>(&jniWorldPresent)},
    {"setWorldCharStarts", "([J)V", reinterpret_cast<void *>(&jniWorldChar)},
    {"setWorldReveal", "(Z)V", reinterpret_cast<void *>(&jniWorldReveal)},
    {"setWorldPop", "(Z)V", reinterpret_cast<void *>(&jniWorldPop)},
    {"setWorldPopPreset", "(I)V", reinterpret_cast<void *>(&jniWorldPopPreset)},
    {"setWorldExitPreset", "(I)V", reinterpret_cast<void *>(&jniWorldExitPreset)},
    {"setWorldScheme", "(I)V", reinterpret_cast<void *>(&jniWorldScheme)},
    {"setWorldGlow", "(Z)V", reinterpret_cast<void *>(&jniWorldGlow)},
    {"setWorldGlowStrength", "(F)V", reinterpret_cast<void *>(&jniWorldGlowStrength)},
    {"setWorldGroundGlow", "(Z)V", reinterpret_cast<void *>(&jniWorldGroundGlow)},
    {"setWorldMerge", "(Z)V", reinterpret_cast<void *>(&jniWorldMerge)},
    {"setWorldWall", "(Z)V", reinterpret_cast<void *>(&jniWorldWall)},
    {"setWorldFaceLock", "(Z)V", reinterpret_cast<void *>(&jniWorldFaceLock)},
    {"setWorldWiggle", "(Z)V", reinterpret_cast<void *>(&jniWorldWiggle)},
    {"setWorldViewFollow", "(Z)V", reinterpret_cast<void *>(&jniWorldViewFollow)},
    {"setWorldInertia", "(Z)V", reinterpret_cast<void *>(&jniWorldInertia)},
    {"setWorldFontMode", "(ILjava/lang/String;)V", reinterpret_cast<void *>(&jniWorldFontMode)},
    {"setWorldAdaptiveStrength", "(F)V", reinterpret_cast<void *>(&jniWorldAdaptiveStrength)},

};

constexpr jsize kUiNativeCount =
    static_cast<jsize>(sizeof(kUiNatives) / sizeof(kUiNatives[0]));
constexpr jsize kSinkNativeCount =
    static_cast<jsize>(sizeof(kSinkNatives) / sizeof(kSinkNatives[0]));
constexpr jsize kWorldNativeCount =
    static_cast<jsize>(sizeof(kWorldNatives) / sizeof(kWorldNatives[0]));

jclass loadOne(JNIEnv *env, jobject loader, jmethodID loadClass, const char *name) {
  jstring s = env->NewStringUTF(name);
  auto cls = static_cast<jclass>(env->CallObjectMethod(loader, loadClass, s));
  env->DeleteLocalRef(s);
  if (env->ExceptionCheck()) {
    env->ExceptionClear();
    return nullptr;
  }
  return cls;
}

bool loadDex(JNIEnv *env, const std::string &bytes, jobject parent,
             jobject &loaderOut, jmethodID &loadClassOut) {
  jclass cls = env->FindClass("dalvik/system/InMemoryDexClassLoader");
  if (cls == nullptr) { env->ExceptionClear(); return false; }
  jmethodID ctor = env->GetMethodID(cls, "<init>",
      "(Ljava/nio/ByteBuffer;Ljava/lang/ClassLoader;)V");
  jobject buf = env->NewDirectByteBuffer(const_cast<char *>(bytes.data()),
                                         static_cast<jlong>(bytes.size()));
  jobject loader = env->NewObject(cls, ctor, buf, parent);
  env->DeleteLocalRef(cls);
  env->DeleteLocalRef(buf);
  if (env->ExceptionCheck() || loader == nullptr) {
    env->ExceptionClear();
    return false;
  }
  jclass clCls = env->FindClass("java/lang/ClassLoader");
  jmethodID lc = env->GetMethodID(clCls, "loadClass", "(Ljava/lang/String;)Ljava/lang/Class;");
  env->DeleteLocalRef(clCls);
  if (lc == nullptr) { env->ExceptionClear(); env->DeleteLocalRef(loader); return false; }
  loaderOut = loader;
  loadClassOut = lc;
  return true;
}

bool loadBackend(JNIEnv *env) {
  if (g.backendCls != nullptr) return true;
  if (!readFile(g.modRoot + "/ui.dex", g.uiDex) ||
      !readFile(g.modRoot + "/classes.dex", g.backDex)) {
    logLine("missing ui.dex or classes.dex");
    return false;
  }
  if (g.activity == nullptr) {
    g.activity = musicmod::findCurrentActivity(env);
    if (g.activity == nullptr) { logLine("no Activity"); return false; }
  }
  jclass actCls = env->GetObjectClass(g.activity);
  jmethodID getCl = env->GetMethodID(actCls, "getClassLoader", "()Ljava/lang/ClassLoader;");
  jobject parent = getCl != nullptr ? env->CallObjectMethod(g.activity, getCl) : nullptr;
  env->DeleteLocalRef(actCls);
  if (env->ExceptionCheck()) env->ExceptionClear();
  if (parent == nullptr) { logLine("no ClassLoader"); return false; }

  jobject uiLoader = nullptr;
  jmethodID uiLoad = nullptr;
  if (!loadDex(env, g.uiDex, parent, uiLoader, uiLoad)) {
    env->DeleteLocalRef(parent);
    logLine("ui.dex load failed");
    return false;
  }
  jclass nativeCls = loadOne(env, uiLoader, uiLoad, "com.immersive.music.ui.Native");
  jclass sinkCls = loadOne(env, uiLoader, uiLoad, "com.immersive.music.ui.NativeSink");
  if (nativeCls == nullptr || sinkCls == nullptr) {
    logLine("UI classes missing");
    env->DeleteLocalRef(uiLoader); env->DeleteLocalRef(parent);
    return false;
  }
  if (env->RegisterNatives(nativeCls, kUiNatives, kUiNativeCount) != 0 ||
      env->RegisterNatives(sinkCls, kSinkNatives, kSinkNativeCount) != 0) {
    env->ExceptionClear();
    logLine("UI native registration failed");
  }
  env->DeleteLocalRef(nativeCls);
  env->DeleteLocalRef(sinkCls);

  jobject backLoader = nullptr;
  jmethodID backLoad = nullptr;
  if (!loadDex(env, g.backDex, uiLoader, backLoader, backLoad)) {
    logLine("classes.dex load failed");
    env->DeleteLocalRef(uiLoader); env->DeleteLocalRef(parent);
    return false;
  }
  jclass backend = loadOne(env, backLoader, backLoad, "com.immersive.rewrite.Backend");
  jclass world = loadOne(env, backLoader, backLoad, "com.immersive.rewrite.World");
  if (backend == nullptr || world == nullptr) {
    logLine("backend classes missing");
    env->DeleteLocalRef(backLoader); env->DeleteLocalRef(uiLoader); env->DeleteLocalRef(parent);
    return false;
  }
  if (env->RegisterNatives(world, kWorldNatives, kWorldNativeCount) != 0) {
    env->ExceptionClear();
    logLine("World native registration failed");
  }
  g.mStart = env->GetStaticMethodID(backend, "start",
      "(Landroid/app/Activity;Ljava/lang/String;Ljava/lang/String;)Z");
  g.mStop = env->GetStaticMethodID(backend, "stop", "()V");
  g.mOnAction = env->GetStaticMethodID(backend, "onAction", "(Ljava/lang/String;)V");
  g.mOnMounted = env->GetStaticMethodID(backend, "onMounted", "()V");
  g.mOnUnmounted = env->GetStaticMethodID(backend, "onUnmounted", "()V");
  g.mOnForm = env->GetStaticMethodID(backend, "onFormChanged", "(Ljava/lang/String;)V");
  g.mOnTheme = env->GetStaticMethodID(backend, "onThemeModeChanged", "(ILjava/lang/String;)V");
  if (env->ExceptionCheck()) {
    env->ExceptionClear();
    logLine("backend methods missing");
  }
  g.uiLoader = env->NewGlobalRef(uiLoader);
  g.backLoader = env->NewGlobalRef(backLoader);
  g.backendCls = static_cast<jclass>(env->NewGlobalRef(backend));
  g.worldCls = static_cast<jclass>(env->NewGlobalRef(world));
  env->DeleteLocalRef(world);
  env->DeleteLocalRef(backend);
  env->DeleteLocalRef(backLoader);
  env->DeleteLocalRef(uiLoader);
  env->DeleteLocalRef(parent);
  return g.backendCls != nullptr;
}

void start3d() {
  // 与上游 v5.0.3 同步：内置字体从模组根目录的 fonts/ 读取（用户字体仍在两个 user 目录）。
  musicmod::setFontDataDir(g.modRoot);
  musicmod::setUserFontDirs({g.dataDir + "/fonts/user", g.modRoot + "/fonts/user"});
  // 默认只加载内置字体；玩家字体必须由 UI 明确选择后，经 JNI 应用。
  // 旧 user_active.txt 不再在启动时自动读取，避免“默认加载自定义字体文件”。
  musicmod::setFontSelection(musicmod::FontMode::Builtin, "");
  musicmod::startWorldMesh(g.dataDir + "/world_mesh.log");
  musicmod::setMeshEnabled(true);
}

bool load(void *, pl::mod::ModContext &ctx) {
  g.vm = ctx.javaVm();
  g.modRoot = ctx.modRootPath().string();
  std::error_code error;
  std::filesystem::create_directories(g.dataDir, error);
  return true;
}

bool enable(void *, pl::mod::ModContext &ctx) {
  if (g.started) return true;
  try {
    const bool registered = pl::modmenu::ModuleBuilder("immersive_music", "沉浸播放")
        .description("夜航电台播放器、歌词与音源控制")
        .modId(ctx.id()).defaultEnabled(true).hideInHudEditor(false)
        .config("enabled", "启用面板", pl::modmenu::ConfigType::Toggle, "true")
        .registerModule();
    logLine(registered ? "Mod Menu module registered" : "Mod Menu registration failed");
  } catch (...) {
    __android_log_print(ANDROID_LOG_WARN, kTag, "Mod Menu registration failed");
  }
  if (g.started) return true;
  bool attached = false;
  JNIEnv *env = attachEnv(g.vm, attached);
  if (env == nullptr) return false;
  start3d();
  if (loadBackend(env) && g.mStart != nullptr) {
    jstring root = env->NewStringUTF(g.modRoot.c_str());
    jstring data = env->NewStringUTF(g.dataDir.c_str());
    const jboolean ok = env->CallStaticBooleanMethod(g.backendCls, g.mStart,
                                                     g.activity, root, data);
    env->DeleteLocalRef(root);
    env->DeleteLocalRef(data);
    if (env->ExceptionCheck()) {
      env->ExceptionDescribe();
      env->ExceptionClear();
      logLine("Backend.start exception");
    } else {
      logLine(ok == JNI_TRUE ? "Backend.start ok" : "Backend.start false");
    }
  }
  g.started = true;
  detachEnv(g.vm, attached);
  return true;
}

bool disable(void *, pl::mod::ModContext &) {
  if (!g.started) return true;
  bool attached = false;
  JNIEnv *env = attachEnv(g.vm, attached);
  if (env != nullptr && g.backendCls != nullptr && g.mStop != nullptr) {
    env->CallStaticVoidMethod(g.backendCls, g.mStop);
    if (env->ExceptionCheck()) env->ExceptionClear();
    detachEnv(g.vm, attached);
  }
  musicmod::stopWorldMesh();
  g.started = false;
  return true;
}

bool unload(void *self, pl::mod::ModContext &ctx) { return disable(self, ctx); }
pl::mod::ModRegistration g_registration{&g, load, enable, disable, unload};
}  // namespace

extern "C" PL_EXPORT pl::mod::ModRegistration *PLGetModRegistration() {
  return &g_registration;
}
