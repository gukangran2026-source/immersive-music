// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 immersive-music-v2
//
// 编译期桩，见 card/MaterialCardView.java 的说明。不进产物 dex。
package com.google.android.material.progressindicator;

import android.content.Context;
import android.util.AttributeSet;
import android.widget.ProgressBar;

/** 真实类 extends BaseProgressIndicator → ProgressBar。桩直接继承 ProgressBar。 */
public class LinearProgressIndicator extends ProgressBar {

    public LinearProgressIndicator(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public void setIndeterminate(boolean indeterminate) {}

    public void setProgressCompat(int progress, boolean animate) {}
}
