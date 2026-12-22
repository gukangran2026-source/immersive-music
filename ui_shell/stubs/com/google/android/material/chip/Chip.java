// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 immersive-music-v2
//
// 编译期桩，见 card/MaterialCardView.java 的说明。不进产物 dex。
package com.google.android.material.chip;

import android.content.Context;
import android.util.AttributeSet;
import android.widget.CheckBox;

/** 真实类 extends AppCompatCheckBox（→ TextView）。桩继承 CheckBox 做类型检查。 */
public class Chip extends CheckBox {

    public Chip(Context context, AttributeSet attrs) {
        super(context, attrs);
    }
}
