#include "AudioPlayer.hpp"

#include "JavaBridge.hpp"
#include <android/log.h>
#include <cstdarg>
#include <cstdio>
#include <mutex>

namespace musicmod {
namespace {

constexpr const char *kTag = "MusicMod";

// 各家 CDN 对 Referer 的要求不同。缺 Referer 时酷狗会 403 或长时间挂起，
// 表现成 MediaPlayer「准备超时」；网易云不校验，所以只有网易云能播。
std::string refererForUri(const std::string &uri) {
  if (uri.find("kugou.com") != std::string::npos) {
    return "https://www.kugou.com/";
  }
  if (uri.find("126.net") != std::string::npos ||
      uri.find("163.com") != std::string::npos) {
    return "https://music.163.com/";
  }
  if (uri.find("qq.com") != std::string::npos) {
    return "https://y.qq.com/";
  }
  return {};
}

// 播放地址诊断：只走 logcat 前 180 字符。
// 原来写 /storage/emulated/0/Download/musicmod_playurl.log：
// 别人设备上会污染下载目录，且 app 无公共目录写权限时必然静默失败。
// 完整 URL 在 audio.log（data 目录内）里已有记录，这里不再重复落盘。
void dumpPlayUrl(const std::string &uri) {
  if (uri.size() <= 180) {
    __android_log_print(ANDROID_LOG_INFO, kTag, "播放地址 %s", uri.c_str());
  } else {
    __android_log_print(ANDROID_LOG_INFO, kTag, "播放地址 %.180s...(len=%zu)",
                        uri.c_str(), uri.size());
  }
}

bool drainException(JNIEnv *env, const char *where) {
  if (env->ExceptionCheck() == JNI_FALSE) {
    return false;
  }
  __android_log_print(ANDROID_LOG_ERROR, kTag, "%s: Java 侧抛异常", where);
  audioLog("Java 异常 阶段=%s（详情见 logcat ExceptionDescribe）", where);
  env->ExceptionDescribe();
  env->ExceptionClear();
  return true;
}

// 取得当前线程 JNIEnv，析构时按需 detach。
class EnvGuard {
public:
  explicit EnvGuard(JavaVM *vm) : mVm(vm) {
    if (mVm == nullptr) {
      return;
    }
    if (mVm->GetEnv(reinterpret_cast<void **>(&mEnv), JNI_VERSION_1_6) == JNI_OK) {
      return;
    }
    if (mVm->AttachCurrentThread(&mEnv, nullptr) == JNI_OK) {
      mAttached = true;
    } else {
      mEnv = nullptr;
    }
  }

  ~EnvGuard() {
    if (mAttached && mVm != nullptr) {
      mVm->DetachCurrentThread();
    }
  }

  EnvGuard(const EnvGuard &) = delete;
  EnvGuard &operator=(const EnvGuard &) = delete;

  JNIEnv *env() const { return mEnv; }
  bool ok() const { return mEnv != nullptr; }

private:
  JavaVM *mVm{nullptr};
  JNIEnv *mEnv{nullptr};
  bool mAttached{false};
};

} // namespace

namespace {
std::mutex gAudioLogMutex;
std::string gAudioLogPath;
} // namespace

void setAudioLogPath(const std::string &path) {
  std::lock_guard<std::mutex> lk(gAudioLogMutex);
  gAudioLogPath = path;
}

void audioLog(const char *fmt, ...) {
  char buf[512];
  va_list ap;
  va_start(ap, fmt);
  std::vsnprintf(buf, sizeof(buf), fmt, ap);
  va_end(ap);
  __android_log_print(ANDROID_LOG_INFO, kTag, "%s", buf);
  std::string path;
  {
    std::lock_guard<std::mutex> lk(gAudioLogMutex);
    path = gAudioLogPath;
  }
  if (path.empty()) {
    return;
  }
  std::FILE *fp = std::fopen(path.c_str(), "a");
  if (fp == nullptr) {
    return;
  }
  std::fprintf(fp, "%s\n", buf);
  std::fclose(fp);
}

AudioPlayer::~AudioPlayer() { stop(); }

bool AudioPlayer::play(const std::string &uri) {
  if (mJavaVm == nullptr) {
    __android_log_print(ANDROID_LOG_ERROR, kTag, "播放失败: JavaVM 为空");
    return false;
  }

  stop();

  EnvGuard guard(mJavaVm);
  if (!guard.ok()) {
    __android_log_print(ANDROID_LOG_ERROR, kTag, "播放失败: 线程附加失败");
    return false;
  }
  JNIEnv *env = guard.env();

  bool ok = false;
  jclass playerClass = nullptr;
  jobject player = nullptr;
  jmethodID releaseMethod = nullptr;

  do {
    playerClass = env->FindClass("android/media/MediaPlayer");
    if (playerClass == nullptr) {
      __android_log_print(ANDROID_LOG_ERROR, kTag, "播放失败: 找不到 MediaPlayer");
      drainException(env, "FindClass");
      break;
    }

    jmethodID ctor = env->GetMethodID(playerClass, "<init>", "()V");
    if (ctor == nullptr) {
      drainException(env, "GetMethodID <init>");
      break;
    }

    player = env->NewObject(playerClass, ctor);
    if (player == nullptr) {
      drainException(env, "NewObject MediaPlayer");
      break;
    }

    releaseMethod = env->GetMethodID(playerClass, "release", "()V");
    jmethodID setDataSource =
        env->GetMethodID(playerClass, "setDataSource", "(Ljava/lang/String;)V");
    jmethodID prepare = env->GetMethodID(playerClass, "prepare", "()V");
    jmethodID start = env->GetMethodID(playerClass, "start", "()V");
    if (releaseMethod == nullptr || setDataSource == nullptr ||
        prepare == nullptr || start == nullptr) {
      drainException(env, "GetMethodID 播放方法");
      break;
    }

    jstring jUri = env->NewStringUTF(uri.c_str());
    if (jUri == nullptr) {
      drainException(env, "NewStringUTF");
      break;
    }
    env->CallVoidMethod(player, setDataSource, jUri);
    env->DeleteLocalRef(jUri);
    if (drainException(env, "setDataSource")) {
      break;
    }

    env->CallVoidMethod(player, prepare);
    if (drainException(env, "prepare")) {
      break;
    }

    env->CallVoidMethod(player, start);
    if (drainException(env, "start")) {
      break;
    }

    mPlayer = env->NewGlobalRef(player);
    if (mPlayer == nullptr) {
      drainException(env, "NewGlobalRef");
      break;
    }
    ok = true;
  } while (false);

  // 已创建但未成功接管的播放器必须 release，避免留下无人控制的实例。
  if (!ok && player != nullptr && releaseMethod != nullptr) {
    env->CallVoidMethod(player, releaseMethod);
    drainException(env, "release 清理");
  }
  if (player != nullptr) {
    env->DeleteLocalRef(player);
  }
  if (playerClass != nullptr) {
    env->DeleteLocalRef(playerClass);
  }
  if (!ok) {
    audioLog("play 同步失败 uri=%.120s", uri.c_str());
  }
  return ok;
}

bool AudioPlayer::beginPrepare(const std::string &uri) {
  if (mJavaVm == nullptr) {
    return false;
  }

  stop();

  EnvGuard guard(mJavaVm);
  if (!guard.ok()) {
    return false;
  }
  JNIEnv *env = guard.env();

  bool ok = false;
  jclass playerClass = nullptr;
  jobject player = nullptr;
  jmethodID releaseMethod = nullptr;

  do {
    playerClass = env->FindClass("android/media/MediaPlayer");
    if (playerClass == nullptr) {
      drainException(env, "FindClass");
      break;
    }

    jmethodID ctor = env->GetMethodID(playerClass, "<init>", "()V");
    if (ctor == nullptr) {
      drainException(env, "GetMethodID <init>");
      break;
    }

    player = env->NewObject(playerClass, ctor);
    if (player == nullptr) {
      drainException(env, "NewObject MediaPlayer");
      break;
    }

    releaseMethod = env->GetMethodID(playerClass, "release", "()V");
    jmethodID setDataSource =
        env->GetMethodID(playerClass, "setDataSource", "(Ljava/lang/String;)V");
    jmethodID prepareAsync = env->GetMethodID(playerClass, "prepareAsync", "()V");
    if (releaseMethod == nullptr || setDataSource == nullptr ||
        prepareAsync == nullptr) {
      drainException(env, "GetMethodID 异步准备方法");
      break;
    }

    jstring jUri = env->NewStringUTF(uri.c_str());
    if (jUri == nullptr) {
      drainException(env, "NewStringUTF");
      break;
    }
    dumpPlayUrl(uri);
    // 先试带请求头的三参重载：setDataSource(Context, Uri, Map)。
    // 拿不到 Context 或该重载不可用时，回退两参版本，行为与以前一致。
    bool dataSourceOk = false;
    {
      const std::string referer = refererForUri(uri);
      if (!referer.empty()) {
        jclass uriClass = env->FindClass("android/net/Uri");
        jclass mapClass = env->FindClass("java/util/HashMap");
        jmethodID parse =
            (uriClass != nullptr)
                ? env->GetStaticMethodID(
                      uriClass, "parse",
                      "(Ljava/lang/String;)Landroid/net/Uri;")
                : nullptr;
        jobject juri = (parse != nullptr)
                           ? env->CallStaticObjectMethod(uriClass, parse, jUri)
                           : nullptr;
        jmethodID mapCtor =
            (mapClass != nullptr) ? env->GetMethodID(mapClass, "<init>", "()V")
                                  : nullptr;
        jobject headers = (mapCtor != nullptr)
                              ? env->NewObject(mapClass, mapCtor)
                              : nullptr;
        if (juri != nullptr && headers != nullptr) {
          jmethodID put = env->GetMethodID(
              mapClass, "put",
              "(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;");
          if (put != nullptr) {
            jstring jk = env->NewStringUTF("Referer");
            jstring jv = env->NewStringUTF(referer.c_str());
            env->CallObjectMethod(headers, put, jk, jv);
            env->DeleteLocalRef(jk);
            env->DeleteLocalRef(jv);
            jk = env->NewStringUTF("User-Agent");
            jv = env->NewStringUTF(
                "Mozilla/5.0 (Linux; Android 13; Redmi K40) "
                "AppleWebKit/537.36 (KHTML, like Gecko) "
                "Chrome/120.0.0.0 Mobile Safari/537.36");
            env->CallObjectMethod(headers, put, jk, jv);
            env->DeleteLocalRef(jk);
            env->DeleteLocalRef(jv);
          }
          jmethodID setDs3 = env->GetMethodID(
              playerClass, "setDataSource",
              "(Landroid/content/Context;Landroid/net/Uri;Ljava/util/Map;)V");
          if (setDs3 != nullptr) {
            jobject act = musicmod::findCurrentActivity(env);
            if (act != nullptr) {
              env->CallVoidMethod(player, setDs3, act, juri, headers);
              dataSourceOk = !drainException(env, "setDataSource(headers)");
              env->DeleteGlobalRef(act);
            }
          }
        }
        if (headers != nullptr) {
          env->DeleteLocalRef(headers);
        }
        if (juri != nullptr) {
          env->DeleteLocalRef(juri);
        }
        if (mapClass != nullptr) {
          env->DeleteLocalRef(mapClass);
        }
        if (uriClass != nullptr) {
          env->DeleteLocalRef(uriClass);
        }
      }
    }
    if (!dataSourceOk) {
      env->CallVoidMethod(player, setDataSource, jUri);
      if (drainException(env, "setDataSource")) {
        env->DeleteLocalRef(jUri);
        break;
      }
    }
    env->DeleteLocalRef(jUri);

    // 异步准备不阻塞调用线程，网络源卡住也不会拖死工作线程。
    env->CallVoidMethod(player, prepareAsync);
    if (drainException(env, "prepareAsync")) {
      break;
    }

    mPlayer = env->NewGlobalRef(player);
    if (mPlayer == nullptr) {
      drainException(env, "NewGlobalRef");
      break;
    }
    ok = true;
  } while (false);

  if (!ok && player != nullptr && releaseMethod != nullptr) {
    env->CallVoidMethod(player, releaseMethod);
    drainException(env, "release 清理");
  }
  if (player != nullptr) {
    env->DeleteLocalRef(player);
  }
  if (playerClass != nullptr) {
    env->DeleteLocalRef(playerClass);
  }
  audioLog("beginPrepare %s uri=%.120s", ok ? "已发起" : "失败", uri.c_str());
  return ok;
}

bool AudioPlayer::isPrepared() const {
  // MediaPlayer 没有直接查询 prepared 状态的接口，
  // 时长可知就说明异步准备已经完成。
  return durationMs() > 0;
}

bool AudioPlayer::startPlayback() {
  if (mPlayer == nullptr || mJavaVm == nullptr) {
    return false;
  }
  EnvGuard guard(mJavaVm);
  if (!guard.ok()) {
    return false;
  }
  JNIEnv *env = guard.env();
  jclass cls = env->GetObjectClass(mPlayer);
  if (cls == nullptr) {
    return false;
  }
  bool ok = false;
  jmethodID startMethod = env->GetMethodID(cls, "start", "()V");
  if (startMethod != nullptr) {
    env->CallVoidMethod(mPlayer, startMethod);
    ok = !drainException(env, "start");
  }
  env->DeleteLocalRef(cls);
  return ok;
}

void AudioPlayer::pause() {
  if (mPlayer == nullptr || mJavaVm == nullptr) {
    return;
  }
  EnvGuard guard(mJavaVm);
  if (!guard.ok()) {
    return;
  }
  JNIEnv *env = guard.env();
  jclass cls = env->GetObjectClass(mPlayer);
  if (cls == nullptr) {
    return;
  }
  jmethodID pauseMethod = env->GetMethodID(cls, "pause", "()V");
  if (pauseMethod != nullptr) {
    env->CallVoidMethod(mPlayer, pauseMethod);
    drainException(env, "pause");
  }
  env->DeleteLocalRef(cls);
}

void AudioPlayer::resume() {
  if (mPlayer == nullptr || mJavaVm == nullptr) {
    return;
  }
  EnvGuard guard(mJavaVm);
  if (!guard.ok()) {
    return;
  }
  JNIEnv *env = guard.env();
  jclass cls = env->GetObjectClass(mPlayer);
  if (cls == nullptr) {
    return;
  }
  jmethodID startMethod = env->GetMethodID(cls, "start", "()V");
  if (startMethod != nullptr) {
    env->CallVoidMethod(mPlayer, startMethod);
    drainException(env, "resume");
  }
  env->DeleteLocalRef(cls);
}

void AudioPlayer::setVolume(float volume) {
  if (mPlayer == nullptr || mJavaVm == nullptr) {
    return;
  }
  if (volume < 0.0f) {
    volume = 0.0f;
  }
  if (volume > 1.0f) {
    volume = 1.0f;
  }
  EnvGuard guard(mJavaVm);
  if (!guard.ok()) {
    return;
  }
  JNIEnv *env = guard.env();
  jclass cls = env->GetObjectClass(mPlayer);
  if (cls == nullptr) {
    return;
  }
  jmethodID method = env->GetMethodID(cls, "setVolume", "(FF)V");
  if (method != nullptr) {
    env->CallVoidMethod(mPlayer, method, volume, volume);
    drainException(env, "setVolume");
  }
  env->DeleteLocalRef(cls);
}

void AudioPlayer::stop() {
  if (mPlayer == nullptr || mJavaVm == nullptr) {
    return;
  }

  EnvGuard guard(mJavaVm);
  if (!guard.ok()) {
    __android_log_print(ANDROID_LOG_ERROR, kTag, "停止失败: 线程附加失败，保留现状");
    return;
  }
  JNIEnv *env = guard.env();

  jclass cls = env->GetObjectClass(mPlayer);
  if (cls != nullptr) {
    jmethodID stopMethod = env->GetMethodID(cls, "stop", "()V");
    jmethodID releaseMethod = env->GetMethodID(cls, "release", "()V");
    if (stopMethod != nullptr) {
      env->CallVoidMethod(mPlayer, stopMethod);
      drainException(env, "stop");
    }
    if (releaseMethod != nullptr) {
      env->CallVoidMethod(mPlayer, releaseMethod);
      drainException(env, "release");
    }
    env->DeleteLocalRef(cls);
  }

  env->DeleteGlobalRef(mPlayer);
  mPlayer = nullptr;
}

void AudioPlayer::seekTo(long long positionMs) {
  if (mPlayer == nullptr || mJavaVm == nullptr || positionMs < 0) {
    return;
  }
  EnvGuard guard(mJavaVm);
  if (!guard.ok()) {
    return;
  }
  JNIEnv *env = guard.env();
  jclass cls = env->GetObjectClass(mPlayer);
  if (cls == nullptr) {
    return;
  }
  jmethodID seekMethod = env->GetMethodID(cls, "seekTo", "(I)V");
  if (seekMethod != nullptr) {
    env->CallVoidMethod(mPlayer, seekMethod, static_cast<jint>(positionMs));
    drainException(env, "seekTo");
  }
  env->DeleteLocalRef(cls);
}

bool AudioPlayer::isPlayingNow() const {
  if (mPlayer == nullptr || mJavaVm == nullptr) {
    return false;
  }
  EnvGuard guard(mJavaVm);
  if (!guard.ok()) {
    return false;
  }
  JNIEnv *env = guard.env();
  jclass cls = env->GetObjectClass(mPlayer);
  if (cls == nullptr) {
    return false;
  }
  bool playing = false;
  jmethodID method = env->GetMethodID(cls, "isPlaying", "()Z");
  if (method != nullptr) {
    playing = env->CallBooleanMethod(mPlayer, method) == JNI_TRUE;
    drainException(env, "isPlaying");
  }
  env->DeleteLocalRef(cls);
  return playing;
}

long long AudioPlayer::callLong(const char *method) const {
  if (mPlayer == nullptr || mJavaVm == nullptr || method == nullptr) {
    return -1;
  }
  EnvGuard guard(mJavaVm);
  if (!guard.ok()) {
    return -1;
  }
  JNIEnv *env = guard.env();
  jclass cls = env->GetObjectClass(mPlayer);
  if (cls == nullptr) {
    return -1;
  }
  long long value = -1;
  jmethodID fn = env->GetMethodID(cls, method, "()I");
  if (fn != nullptr) {
    value = static_cast<long long>(env->CallIntMethod(mPlayer, fn));
    drainException(env, method);
  }
  env->DeleteLocalRef(cls);
  return value;
}

long long AudioPlayer::positionMs() const { return callLong("getCurrentPosition"); }

long long AudioPlayer::durationMs() const { return callLong("getDuration"); }

} // namespace musicmod