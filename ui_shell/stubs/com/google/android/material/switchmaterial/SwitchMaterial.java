// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 immersive-music-v2
//
// 编译期桩，见 card/MaterialCardView.java 的说明。不进产物 dex。
package com.google.android.material.switchmaterial;

import android.content.Context;
import android.util.AttributeSet;
import android.widget.Switch;

/**
 * 真实类 extends SwitchCompat（CompoundButton 子类）。
 *
 * 注意：Material 1.13.0 **没有** `MaterialSwitch`（React 那个名字），只有
 * `SwitchMaterial`（t1 §1 实测类清单确认）。桩继承平台的 `Switch`
 * （本身就是 CompoundButton）足够做 setChecked/isChecked 的类型检查。
 */
public class SwitchMaterial extends Switch {

    public SwitchMaterial(Context context, AttributeSet attrs) {
        super(context, attrs);
    }
}
