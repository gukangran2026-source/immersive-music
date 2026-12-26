#include "JavaBridge.hpp"

#include <android/log.h>

namespace musicmod {
namespace {

constexpr const char *kTag = "MusicMod";

// 任何一步 JNI 调用抛异常后，后续调用都会变成空操作，
// 所以每步失败都要清掉挂起的异常。
void clearException(JNIEnv *env) {
  if (env->ExceptionCheck()) {
    env->ExceptionClear();
  }
}

void deleteLocal(JNIEnv *env, jobject obj) {
  if (obj != nullptr) {
    env->DeleteLocalRef(obj);
  }
}

} // namespace

std::string describeObject(JNIEnv *env, jobject obj) {
  if (env == nullptr || obj == nullptr) {
    return "<null>";
  }
  clearException(env);
  jclass cls = env->GetObjectClass(obj);
  if (cls == nullptr) {
    clearException(env);
    return "<no-class>";
  }
  jclass classClass = env->FindClass("java/lang/Class");
  if (classClass == nullptr) {
    clearException(env);
    deleteLocal(env, cls);
    return "<no-Class>";
  }
  jmethodID getName =
      env->GetMethodID(classClass, "getName", "()Ljava/lang/String;");
  if (getName == nullptr) {
    clearException(env);
    deleteLocal(env, classClass);
    deleteLocal(env, cls);
    return "<no-getName>";
  }
  auto name = static_cast<jstring>(env->CallObjectMethod(cls, getName));
  if (name == nullptr) {
    clearException(env);
    deleteLocal(env, classClass);
    deleteLocal(env, cls);
    return "<no-name>";
  }
  const char *chars = env->GetStringUTFChars(name, nullptr);
  std::string out = chars != nullptr ? chars : "<bad-str>";
  if (chars != nullptr) {
    env->ReleaseStringUTFChars(name, chars);
  }
  deleteLocal(env, name);
  deleteLocal(env, classClass);
  deleteLocal(env, cls);
  return out;
}

jobject findCurrentActivity(JNIEnv *env) {
  if (env == nullptr) {
    return nullptr;
  }
  clearException(env);

  jclass classClass = env->FindClass("java/lang/Class");
  if (classClass == nullptr) {
    clearException(env);
    __android_log_print(ANDROID_LOG_WARN, kTag, "Activity 探测: 找不到 java.lang.Class");
    return nullptr;
  }
  jmethodID classForName = env->GetStaticMethodID(
      classClass, "forName", "(Ljava/lang/String;)Ljava/lang/Class;");
  if (classForName == nullptr) {
    clearException(env);
    deleteLocal(env, classClass);
    __android_log_print(ANDROID_LOG_WARN, kTag, "Activity 探测: 拿不到 Class.forName");
    return nullptr;
  }

  jstring atName = env->NewStringUTF("android.app.ActivityThread");
  auto atClass = static_cast<jclass>(
      env->CallStaticObjectMethod(classClass, classForName, atName));
  deleteLocal(env, atName);
  if (atClass == nullptr) {
    clearException(env);
    deleteLocal(env, classClass);
    __android_log_print(ANDROID_LOG_WARN, kTag, "Activity 探测: 找不到 ActivityThread");
    return nullptr;
  }

  jmethodID currentThread = env->GetStaticMethodID(
      atClass, "currentActivityThread", "()Landroid/app/ActivityThread;");
  if (currentThread == nullptr) {
    clearException(env);
    deleteLocal(env, atClass);
    deleteLocal(env, classClass);
    __android_log_print(ANDROID_LOG_WARN, kTag, "Activity 探测: 拿不到 currentActivityThread");
    return nullptr;
  }
  jobject thread = env->CallStaticObjectMethod(atClass, currentThread);
  if (thread == nullptr) {
    clearException(env);
    deleteLocal(env, atClass);
    deleteLocal(env, classClass);
    __android_log_print(ANDROID_LOG_WARN, kTag, "Activity 探测: currentActivityThread 返回空");
    return nullptr;
  }

  jfieldID fields = env->GetFieldID(atClass, "mActivities", "Landroid/util/ArrayMap;");
  if (fields == nullptr) {
    clearException(env);
    deleteLocal(env, thread);
    deleteLocal(env, atClass);
    deleteLocal(env, classClass);
    __android_log_print(ANDROID_LOG_WARN, kTag, "Activity 探测: 拿不到 mActivities 字段");
    return nullptr;
  }
  jobject activities = env->GetObjectField(thread, fields);
  if (activities == nullptr) {
    clearException(env);
    deleteLocal(env, thread);
    deleteLocal(env, atClass);
    deleteLocal(env, classClass);
    __android_log_print(ANDROID_LOG_WARN, kTag, "Activity 探测: mActivities 为空");
    return nullptr;
  }

  jclass mapClass = env->GetObjectClass(activities);
  jmethodID mapSize = env->GetMethodID(mapClass, "size", "()I");
  jmethodID mapValueAt = env->GetMethodID(mapClass, "valueAt", "(I)Ljava/lang/Object;");
  if (mapSize == nullptr || mapValueAt == nullptr) {
    clearException(env);
    deleteLocal(env, mapClass);
    deleteLocal(env, activities);
    deleteLocal(env, thread);
    deleteLocal(env, atClass);
    deleteLocal(env, classClass);
    __android_log_print(ANDROID_LOG_WARN, kTag, "Activity 探测: ArrayMap 接口不可用");
    return nullptr;
  }

  const jint count = env->CallIntMethod(activities, mapSize);
  if (env->ExceptionCheck()) {
    clearException(env);
  }
  __android_log_print(ANDROID_LOG_INFO, kTag, "Activity 探测: mActivities 条目=%d",
                      static_cast<int>(count));

  // 6.5.82：必须挑 Minecraft 自己的 Activity（com.mojang.minecraftpe.MainActivity）。
  // 之前只按类名里含 "MinecraftActivity" 来认，对 com.mojang.minecraftpe.MainActivity 完全
  // 不命中，于是退化成取 mActivities 第一条 —— 常常正好是 LeviLauncher 自己的 MainActivity
  // （群里实测：UI 挂到了启动器 Activity 上）。同一进程里同时存在启动器 Activity、加载页、
  // Minecraft 主 Activity，这里按得分挑最高的，不依赖 ArrayMap 的顺序。
  auto scoreOf = [](const std::string &n) -> int {
    if (n.empty()) return -1;
    const bool loading = n.find("Loading") != std::string::npos;
    if (n == "com.mojang.minecraftpe.MainActivity") return 100;
    if (n.rfind("com.mojang.minecraftpe.", 0) == 0 && !loading) return 90;
    if (n.find("MinecraftActivity") != std::string::npos && !loading) return 80;
    if (!loading && (n.find("minecraft") != std::string::npos ||
                     n.find("mojang") != std::string::npos)) return 70;
    if (!loading && n.find("Minecraft") != std::string::npos) return 60;
    return -1;
  };
  jobject fallback = nullptr;
  jobject preferred = nullptr;
  int bestScore = -1;
  std::string bestName;
  for (jint i = 0; i < count; ++i) {
    jobject record = env->CallObjectMethod(activities, mapValueAt, i);
    if (record == nullptr) {
      clearException(env);
      continue;
    }
    jclass recordClass = env->GetObjectClass(record);
    jfieldID activityField =
        env->GetFieldID(recordClass, "activity", "Landroid/app/Activity;");
    if (activityField != nullptr) {
      jobject activity = env->GetObjectField(record, activityField);
      if (activity != nullptr) {
        const std::string name = describeObject(env, activity);
        const int sc = scoreOf(name);
        if (sc > bestScore) {
          if (preferred != nullptr) env->DeleteGlobalRef(preferred);
          preferred = env->NewGlobalRef(activity);
          bestScore = sc;
          bestName = name;
        }
        if (fallback == nullptr) fallback = env->NewGlobalRef(activity);
        deleteLocal(env, activity);
      }
    } else {
      clearException(env);
    }
    deleteLocal(env, recordClass);
    deleteLocal(env, record);
  }
  __android_log_print(ANDROID_LOG_INFO, kTag, "Activity 探测: 选中 %s (score=%d)",
                      preferred != nullptr ? bestName.c_str() : "<fallback>", bestScore);

  if (preferred != nullptr && fallback != nullptr) {
    env->DeleteGlobalRef(fallback);
    fallback = nullptr;
  }
  jobject result = preferred != nullptr ? preferred : fallback;

  deleteLocal(env, mapClass);
  deleteLocal(env, activities);
  deleteLocal(env, thread);
  deleteLocal(env, atClass);
  deleteLocal(env, classClass);
  return result;
}

} // namespace musicmod