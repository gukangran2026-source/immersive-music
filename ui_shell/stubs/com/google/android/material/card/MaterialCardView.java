// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 immersive-music-v2
//
// 编译期桩：仅用于 javac 与 d8 的 classpath。
// 这个类**不会**进入产物 dex（构建脚本用 --classpath 而非 --lib 传给 d8，
// 并由 gate.sh 校验 dex 里不含 com/google/android/material）。
//
// 为什么需要桩：android.jar 里没有 Material 组件（它是 AAR 依赖），而
// 启动器 APK 的 classes.dex 里有真实实现。我们只声明「本工程实际调用到的
// 那几个方法」，签名与真实类一致即可完成类型检查；运行时由启动器的
// PathClassLoader 提供真实实现。
//
// 约束：**只加用到的方法**。桩上加多余方法会掩盖真实的 NoSuchMethodError。
package com.google.android.material.card;

import android.content.Context;
import android.util.AttributeSet;
import android.widget.FrameLayout;

/** 真实类 extends androidx.cardview.widget.CardView；桩只继承 FrameLayout 足够做类型检查。 */
public class MaterialCardView extends FrameLayout {

    public MaterialCardView(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public void setRadius(float radius) {}

    public void setCardElevation(float elevation) {}

    public void setUseCompatPadding(boolean useCompatPadding) {}

    public void setStrokeWidth(int width) {}
}
