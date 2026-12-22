// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 immersive-music-v2
package com.immersive.music.ui;

/**
 * dex → native 的事件出口。
 *
 * <p>UI 上的一切「用户动作」都只做一件事：把 action 名字回传给 native，
 * 由 native 决定业务含义。UI 层不认识「播放」「暂停」这些概念，它只知道
 * 「有个叫 play 的按钮被点了」。
 *
 * <p>这样做的原因：业务逻辑在 native（C++）里，UI 在 dex 里。如果 UI 直接做业务，
 * 就得把业务状态也搬进 dex，等于维护两套状态机。保持单向数据流最省事。
 *
 * <p>两个方法都由 native 在加载 dex 后通过 {@code RegisterNatives} 绑定。
 */
final class NativeSink {

    private NativeSink() {}

    /** 用户动作。action 是布局规格里写的字符串，原样回传。 */
    static native void onAction(String action);

    /** UI 已挂载到窗口（native 可据此打开「UI 可见」的输入拦截）。 */
    static native void onMounted();

    /** UI 已从窗口移除。 */
    static native void onUnmounted();

    /**
     * 形态已经切换完成（动画结束或立即切换）。
     *
     * 为什么需要它：native 要更新自己的 `FormNodes`（命中区跟着形态变），
     * 否则切到单行条之后 native 还在按大面板的矩形判定"点哪里是关闭按钮"。
     *
     * @param form  "bar" / "medium" / "large"
     */
    static native void onFormChanged(String form);

    /**
     * 主题已经切换（深浅变了）。
     *
     * native 侧据此重建 `Tokens`（色板是值拷贝，dex 不共享 native 的色板）。
     *
     * @param dark  1 = 深色，0 = 浅色
     * @param mode  "light" / "dark" / "auto"
     */
    static native void onThemeModeChanged(int dark, String mode);

    /** 安全调用：绑定失败时只记日志，绝不让 UI 崩掉。 */
    static void safeAction(String action) {
        try {
            onAction(action);
        } catch (Throwable t) {
            Native.log("NativeSink.onAction 失败: " + t);
        }
    }

    static void safeMounted() {
        try {
            onMounted();
        } catch (Throwable t) {
            Native.log("NativeSink.onMounted 失败: " + t);
        }
    }

    static void safeUnmounted() {
        try {
            onUnmounted();
        } catch (Throwable t) {
            Native.log("NativeSink.onUnmounted 失败: " + t);
        }
    }

    static void safeFormChanged(String form) {
        try {
            onFormChanged(form);
        } catch (Throwable t) {
            Native.log("NativeSink.onFormChanged 失败: " + t);
        }
    }

    static void safeThemeModeChanged(int dark, String mode) {
        try {
            onThemeModeChanged(dark, mode);
        } catch (Throwable t) {
            Native.log("NativeSink.onThemeModeChanged 失败: " + t);
        }
    }
}
