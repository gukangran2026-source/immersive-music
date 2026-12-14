#pragma once

#include <jni.h>

#include <string>

// preloader 只交给模组一个 JavaVM，没有 Activity，也没有 Context。
// 要用 WebView 承载 UI，就必须先拿到游戏的 Activity——它才是能往窗口里
// addContentView 的对象。拿不到 Activity，HTML 方案根本无法落地，
// 所以这一步必须先单独验证，不然后面写的都是空中楼阁。
//
// 获取路径（Android 没有任何公开 API 能直接给到当前 Activity）：
//   Class.forName("android.app.ActivityThread")
//     → currentActivityThread()
//     → 字段 mActivities（ArrayMap）
//     → valueAt(i) 是 ActivityClientRecord
//     → 字段 activity 就是 Activity
// 这条路径依赖非公开接口，可能被不同 ROM 的 hidden-API 策略挡住，
// 因此每一步都单独判空，失败就干净地返回 nullptr。

namespace musicmod {

// 返回当前前台 Activity 的全局引用；调用方负责 DeleteGlobalRef。
// 失败返回 nullptr。
jobject findCurrentActivity(JNIEnv *env);

// 取对象的类名，用于确认探到的到底是什么，失败返回占位串。
std::string describeObject(JNIEnv *env, jobject obj);

} // namespace musicmod