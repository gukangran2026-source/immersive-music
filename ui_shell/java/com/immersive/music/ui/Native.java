// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 immersive-music-v2
package com.immersive.music.ui;

/**
 * 极小的日志桥。
 *
 * <p>dex 侧不直接用 android.util.Log 作为主通道，是为了让 native 与 dex 的日志
 * 落在**同一条链路、同一个 tag** 上：一次 {@code logcat -s ImmersiveMusic} 就能
 * 同时看到两边，排障时不用在两个 tag 之间来回切。
 *
 * <p>链路：{@link #log(String)} → native 注册的 {@code logNative} → C++ 的
 * {@code im::core::logLine}。若 native 未注册（例如单独跑 dex 做单测），自动
 * 退化为 {@code android.util.Log}。
 *
 * <p><b>为什么用 RegisterNatives 而不是 native 实现一个 Java 接口</b>：
 * native 侧没法在 Java 里实现接口（要么用 Proxy 反射，要么生成字节码，都太重）。
 * {@code RegisterNatives} 由 native 在加载 dex 后一次性绑定，零反射、零代理。
 */
final class Native {

    private Native() {}

    /**
     * 由 native 侧 RegisterNatives 绑定。名字刻意带 Native 后缀，
     * 避免和 Java 侧同签名方法混淆。
     */
    private static native void logNative(String message);

    /**
     * 由 native 侧 RegisterNatives 绑定：在主线程执行 native 投递的任务队列。
     *
     * <p>为什么放在这一层：native 的 `MainThread` 队列需要「在主线程跑一次 drain」，
     * 而只有 Java 的 Handler 能保证在主线程执行。通过这里回调 native 是最短的一条路。
     */
    private static native void drainMainThreadNative();

    /**
     * 请求 native 在主线程 drain 一次任务队列。
     *
     * <p>native 未绑定（单测环境）时静默忽略：那时也不会有任务入队。
     */
    static void drainMainThread() {
        if (!sNativeAvailable) {
            return;
        }
        try {
            drainMainThreadNative();
        } catch (UnsatisfiedLinkError e) {
            sNativeAvailable = false;
            android.util.Log.w("ImmersiveMusic", "drainMainThread 未绑定: " + e);
        } catch (Throwable t) {
            android.util.Log.w("ImmersiveMusic", "drainMainThread 异常: " + t);
        }
    }

    /** 标记 native 绑定是否可用；绑定失败后不再反复触发 UnsatisfiedLinkError。 */
    private static volatile boolean sNativeAvailable = true;

    /** 由 native RegisterNatives 绑定：游戏里是否开着容器/背包界面（C++ 钩子探测）。 */
    private static native boolean containerOpenNative();

    /** 容器/背包界面是否打开；native 不可用或探测失败时返回 false（不隐藏面板）。 */
    static boolean containerOpen() {
        if (!sNativeAvailable) {
            return false;
        }
        try {
            return containerOpenNative();
        } catch (UnsatisfiedLinkError e) {
            sNativeAvailable = false;
            return false;
        } catch (Throwable t) {
            return false;
        }
    }

    static void log(String message) {
        if (message == null) {
            return;
        }
        if (sNativeAvailable) {
            try {
                logNative(message);
                return;
            } catch (UnsatisfiedLinkError e) {
                // 只记一次，之后全部走 Log 兜底，避免刷屏。
                sNativeAvailable = false;
                android.util.Log.w("ImmersiveMusic",
                        "native 日志桥不可用，退化为 Log: " + e);
            } catch (Throwable t) {
                android.util.Log.w("ImmersiveMusic", "native 日志调用异常: " + t);
            }
        }
        android.util.Log.i("ImmersiveMusic", message);
    }
}
