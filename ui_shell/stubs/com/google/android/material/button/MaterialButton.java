// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 immersive-music-v2
//
// 编译期桩，见 card/MaterialCardView.java 的说明。不进产物 dex。
package com.google.android.material.button;

import android.content.Context;
import android.util.AttributeSet;
import android.widget.Button;

/** 真实类 extends androidx.appcompat.widget.AppCompatButton；桩用 Button 做类型检查。 */
public class MaterialButton extends Button {

    public MaterialButton(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public void setStrokeWidth(int width) {}

    public void setAllCaps(boolean allCaps) {}
}
