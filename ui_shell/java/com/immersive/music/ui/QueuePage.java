// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 immersive-music-v2
package com.immersive.music.ui;

import android.content.Context;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import static com.immersive.music.ui.LegacyLayout.*;
import static com.immersive.music.ui.LayoutKit.*;

final class QueuePage {
    private QueuePage() {}

    private static void loadQueueCover(android.widget.ImageView view, String source) {
        view.setTag(source);
        java.lang.ref.WeakReference<android.widget.ImageView> ref = new java.lang.ref.WeakReference<>(view);
        CoverArt.load(view.getContext(), source, true, image -> {
            android.widget.ImageView target = ref.get();
            if (target != null && image != null && source.equals(target.getTag())) target.setImageBitmap(image);
        });
    }

    private static String[] splitQueueLabel(String raw) {
        String title = raw == null ? "" : raw;
        String sub = "";
        final int dash = title.indexOf(" — ");
        if (dash >= 0) {
            final String rest = title.substring(dash + 3);
            title = title.substring(0, dash);
            sub = rest;
        } else {
            final int dot = title.indexOf(" · ");
            if (dot >= 0) {
                sub = title.substring(dot + 3);
                title = title.substring(0, dot);
            }
        }
        return new String[]{title, sub};
    }

    private static String queueRowLabel(String s) {
        final String[] p = splitQueueLabel(s);
        return p[0];
    }

    /** 队列面板：列表层（新建/改名/删除）或某个队列的歌曲层（播放/删除，带音源图标）。 */
    static void fillQueueSheet(final Context ctx, final LinearLayout body, final UiState state) {
        final boolean inQueue = state.queueViewIdx >= 0 && state.queueViewIdx < state.queueNames.length;
        if (inQueue) {
            final LinearLayout back = new LinearLayout(ctx);
            back.setOrientation(LinearLayout.HORIZONTAL);
            back.setGravity(Gravity.CENTER_VERTICAL);
            back.setPadding(D(ctx, 4f), 0, D(ctx, 4f), 0);
            final IconView bi = new IconView(ctx, "chevron-left", C_TEXT_DIM, 0, D(ctx, 16f));
            bi.setClickable(false);
            back.addView(bi, new LinearLayout.LayoutParams(D(ctx, 20f), D(ctx, 20f)));
            final TextView bl = label(ctx, "返回队列列表", 12f, C_TEXT_DIM, false);
            final LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            blp.leftMargin = D(ctx, 4f);
            back.addView(bl, blp);
            clickRun(back, new Runnable() {
                @Override public void run() { UiShell.dispatchAction("qlist.list"); }
            });
            back.setClickable(true);
            final LinearLayout.LayoutParams blp2 = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, D(ctx, 38f));
            blp2.bottomMargin = D(ctx, 4f);
            body.addView(back, blp2);

            if (state.queueSongLabels.length == 0) {
                addQueueHint(ctx, body, "队列还是空的");
                return;
            }
            for (int i = 0; i < state.queueSongLabels.length; i++) {
                final int songIdx = i;
                final LinearLayout row = new LinearLayout(ctx);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(D(ctx, 6f), 0, 0, 0);
                row.setBackground(bg(C_FIELD, D(ctx, 10f)));
                final String srcCode = i < state.queueSongSources.length ? state.queueSongSources[i] : "";
                final int si = SourceLogos.indexForCode(srcCode);
                final String cov = i < state.queueSongCovers.length ? state.queueSongCovers[i] : "";
                if (cov != null && !cov.isEmpty()) {
                    final android.widget.FrameLayout box = new android.widget.FrameLayout(ctx);
                    final android.widget.ImageView iv = new android.widget.ImageView(ctx) {
                        private boolean requested;
                        @Override protected void onDraw(android.graphics.Canvas canvas) {
                            super.onDraw(canvas);
                            if (!requested) {
                                requested = true;
                                post(() -> loadQueueCover(this, cov));
                            }
                        }
                    };
                    iv.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
                    iv.setBackground(bg(C_RAISE, D(ctx, 8f)));
                    if (si >= 0) iv.setImageBitmap(SourceLogos.get(si));
                    box.addView(iv, new android.widget.FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                    if (si >= 0) {
                        final android.widget.ImageView badge = new android.widget.ImageView(ctx);
                        badge.setImageBitmap(SourceLogos.get(si));
                        badge.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
                        badge.setBackground(bg(0xE61B1611, D(ctx, 9f)));
                        badge.setPadding(D(ctx, 2f), D(ctx, 2f), D(ctx, 2f), D(ctx, 2f));
                        final android.widget.FrameLayout.LayoutParams badgeLp =
                                new android.widget.FrameLayout.LayoutParams(
                                        D(ctx, 18f), D(ctx, 18f), Gravity.END | Gravity.BOTTOM);
                        badgeLp.rightMargin = D(ctx, 1f);
                        badgeLp.bottomMargin = D(ctx, 1f);
                        box.addView(badge, badgeLp);
                    }
                    final LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                            D(ctx, 40f), D(ctx, 40f));
                    ilp.leftMargin = D(ctx, 2f);
                    ilp.rightMargin = D(ctx, 9f);
                    row.addView(box, ilp);
                } else if (si >= 0) {
                    final android.widget.ImageView iv = new android.widget.ImageView(ctx);
                    iv.setImageBitmap(SourceLogos.get(si));
                    iv.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
                    final LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                            D(ctx, 24f), D(ctx, 24f));
                    ilp.leftMargin = D(ctx, 2f);
                    ilp.rightMargin = D(ctx, 7f);
                    row.addView(iv, ilp);
                } else {
                    final View dot = new View(ctx);
                    dot.setBackground(circleBg(C_TEXT_MUTED));
                    final LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                            D(ctx, 8f), D(ctx, 8f));
                    dlp.leftMargin = D(ctx, 6f);
                    dlp.rightMargin = D(ctx, 10f);
                    row.addView(dot, dlp);
                }
                final LinearLayout col = new LinearLayout(ctx);
                col.setOrientation(LinearLayout.VERTICAL);
                final String[] parts = splitQueueLabel(state.queueSongLabels[i]);
                final TextView t1 = labelRaw(ctx, parts[0], 12.5f, C_TEXT, true);
                t1.setSingleLine(true);
                t1.setEllipsize(android.text.TextUtils.TruncateAt.END);
                col.addView(t1, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                final TextView t2 = labelRaw(ctx, parts[1], 10.5f, C_TEXT_DIM, false);
                t2.setSingleLine(true);
                t2.setEllipsize(android.text.TextUtils.TruncateAt.END);
                col.addView(t2, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                final IconView del = new IconView(ctx, "trash", C_TEXT_MUTED, 0, D(ctx, 16f));
                del.setClickable(true);
                del.setContentDescription(Lang.t("从队列删除"));
                del.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View ignored) {
                        UiShell.dispatchAction("qlist.song.delete=" + songIdx);
                    }
                });
                row.addView(del, new LinearLayout.LayoutParams(D(ctx, 44f), D(ctx, 44f)));
                clickRun(row, new Runnable() {
                    @Override public void run() { UiShell.dispatchAction("qlist.play=" + songIdx); }
                });
                final LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, D(ctx, 54f));
                rlp.bottomMargin = D(ctx, 5f);
                body.addView(row, rlp);
            }
            return;
        }

        // 列表层：输入名称 + 新建/保存。
        final int[] editing = {-1};
        final LinearLayout inputRow = new LinearLayout(ctx);
        inputRow.setOrientation(LinearLayout.HORIZONTAL);
        inputRow.setGravity(Gravity.CENTER_VERTICAL);
        final android.widget.EditText input = new android.widget.EditText(ctx);
        input.setSingleLine(true);
        input.setHint(Lang.t("新建队列名称"));
        input.setTextSize(12.5f);
        input.setTextColor(C_TEXT);
        input.setHintTextColor(C_TEXT_MUTED);
        input.setBackground(bg(C_FIELD, D(ctx, 10f)));
        input.setPadding(D(ctx, 10f), 0, D(ctx, 10f), 0);
        final LinearLayout.LayoutParams inpLp = new LinearLayout.LayoutParams(
                0, D(ctx, 42f), 1f);
        inputRow.addView(input, inpLp);
        final TextView submit = label(ctx, "新建", 12f, C_ACCENT_INK, true);
        submit.setGravity(Gravity.CENTER);
        submit.setBackground(bg(C_ACCENT, D(ctx, 10f)));
        submit.setClickable(true);
        final LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                D(ctx, 60f), D(ctx, 42f));
        subLp.leftMargin = D(ctx, 6f);
        inputRow.addView(submit, subLp);
        submit.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View ignored) {
                final String name = input.getText() == null ? "" : input.getText().toString().trim();
                if (name.isEmpty()) {
                    UiShell.showToast(Lang.t("请输入队列名称"));
                    return;
                }
                if (editing[0] >= 0) {
                    UiShell.dispatchAction("qlist.rename=" + editing[0] + ":" + b64Name(name));
                } else {
                    UiShell.dispatchAction("qlist.create=" + b64Name(name));
                }
            }
        });
        final LinearLayout.LayoutParams inputLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, D(ctx, 44f));
        inputLp.topMargin = D(ctx, 2f);
        inputLp.bottomMargin = D(ctx, 10f);
        body.addView(inputRow, inputLp);

        if (state.queueNames.length == 0) {
            addQueueHint(ctx, body, "还没有队列：在上面输入名称新建，或点歌曲旁的加号自动建 Default");
            return;
        }
        for (int i = 0; i < state.queueNames.length; i++) {
            final int qi = i;
            final String qname = state.queueNames[i];
            final LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(D(ctx, 4f), 0, 0, 0);
            row.setBackground(bg(C_FIELD, D(ctx, 10f)));
            final IconView playQ = new IconView(ctx, "play", C_ACCENT, 0, D(ctx, 16f));
            playQ.setClickable(true);
            playQ.setContentDescription(Lang.t("播放队列"));
            playQ.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View ignored) {
                    UiShell.dispatchAction("qlist.playqueue=" + qi);
                }
            });
            row.addView(playQ, new LinearLayout.LayoutParams(D(ctx, 44f), D(ctx, 44f)));
            final TextView name = labelRaw(ctx, qname, 13f, C_TEXT, true);
            name.setSingleLine(true);
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            row.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            final TextView rename = label(ctx, "改名", 11f, C_TEXT_DIM, false);
            rename.setGravity(Gravity.CENTER);
            rename.setClickable(true);
            rename.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View ignored) {
                    editing[0] = qi;
                    input.setText(qname);
                    input.requestFocus();
                    submit.setText(Lang.t("保存"));
                }
            });
            row.addView(rename, new LinearLayout.LayoutParams(D(ctx, 46f), D(ctx, 44f)));
            final IconView del = new IconView(ctx, "trash", C_TEXT_MUTED, 0, D(ctx, 16f));
            del.setClickable(true);
            del.setContentDescription(Lang.t("删除队列"));
            del.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View ignored) {
                    UiShell.dispatchAction("qlist.delete=" + qi);
                }
            });
            row.addView(del, new LinearLayout.LayoutParams(D(ctx, 44f), D(ctx, 44f)));
            clickRun(row, new Runnable() {
                @Override public void run() { UiShell.dispatchAction("qlist.select=" + qi); }
            });
            final LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, D(ctx, 48f));
            rlp.bottomMargin = D(ctx, 6f);
            body.addView(row, rlp);
        }
    }

    static void fillQueueAddSheet(final Context ctx, final LinearLayout body, final UiState state) {
        addQueueHint(ctx, body, "选择一个队列加入");
        if (state.queueNames.length == 0) {
            addQueueHint(ctx, body, "暂无队列");
            return;
        }
        for (int i = 0; i < state.queueNames.length; i++) {
            final int qi = i;
            final LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(D(ctx, 12f), 0, D(ctx, 6f), 0);
            row.setBackground(bg(C_FIELD, D(ctx, 10f)));
            final TextView name = labelRaw(ctx, state.queueNames[i], 13f, C_TEXT, true);
            name.setSingleLine(true);
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            row.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            final IconView chev = new IconView(ctx, "chevron-right", C_TEXT_DIM, 0, D(ctx, 16f));
            chev.setClickable(false);
            row.addView(chev, new LinearLayout.LayoutParams(D(ctx, 40f), D(ctx, 44f)));
            clickRun(row, new Runnable() {
                @Override public void run() { UiShell.queueAddPick(qi); }
            });
            final LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, D(ctx, 48f));
            rlp.bottomMargin = D(ctx, 6f);
            body.addView(row, rlp);
        }
    }

    private static void addQueueHint(Context ctx, LinearLayout body, String text) {
        final TextView tv = label(ctx, text, 11.5f, C_TEXT_MUTED, false);
        tv.setPadding(D(ctx, 4f), D(ctx, 6f), D(ctx, 4f), D(ctx, 8f));
        body.addView(tv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }
}
