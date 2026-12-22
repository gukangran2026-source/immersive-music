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

  // 优先要 MinecraftActivity（主界面），退化才用加载页。
  // 实测 mActivities 里同时存在 MinecraftLoadingActivity 和 MinecraftActivity，
  // ArrayMap 的顺序不保证，直接取第一个会拿到正在退场的加载页——
  // 往它上面加的 View 会随它销毁，界面上什么都留不下。
  jobject fallback = nullptr;
  jobject preferred = nullptr;
  for (jint i = 0; i < count && preferred == nullptr; ++i) {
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
        const bool isMain = name.find("MinecraftActivity") != std::string::npos &&
                            name.find("Loading") == std::string::npos;
        if (isMain) {
          preferred = env->NewGlobalRef(activity);
        } else if (fallback == nullptr) {
          fallback = env->NewGlobalRef(activity);
        }
        deleteLocal(env, activity);
      }
    } else {
      clearException(env);
    }
    deleteLocal(env, recordClass);
    deleteLocal(env, record);
  }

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