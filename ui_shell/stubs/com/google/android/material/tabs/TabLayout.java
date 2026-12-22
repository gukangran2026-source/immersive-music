// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 immersive-music-v2
//
// 编译期桩，见 card/MaterialCardView.java 的说明。不进产物 dex。
package com.google.android.material.tabs;

import android.content.Context;
import android.util.AttributeSet;
import android.widget.HorizontalScrollView;

/** 真实类 extends HorizontalScrollView。桩同样继承它，`newTab/addTab` 走反射。 */
public class TabLayout extends HorizontalScrollView {

    public TabLayout(Context context, AttributeSet attrs) {
        super(context, attrs);
    }
}
