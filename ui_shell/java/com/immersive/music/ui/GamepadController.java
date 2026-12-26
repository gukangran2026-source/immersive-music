// SPDX-License-Identifier: GPL-3.0-or-later
package com.immersive.music.ui;

import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.os.SystemClock;

/**
 * 6.7.36：手柄控制（朋友 6.6.5 的 GamepadController 移植过来）。
 *
 * <ul>
 *   <li>左摇杆 / 十字键：上下 = 选行，左右 = 切页签；</li>
 *   <li>A = 确认，B = 返回，X/Y = 上一首/下一首，START = 播放/暂停，SELECT = 打开队列；</li>
 *   <li>L1/R1 = 切音源，L2/R2 = 音量 ±5；</li>
 *   <li>右摇杆 X = 快进/快退，右摇杆 Y = 音量；</li>
 *   <li>按住 L3（左摇杆按下 ≥350ms）= 显示/收起面板。</li>
 * </ul>
 *
 * <p>摇杆用迟滞阈值（按 0.58 / 松 0.32）+ 120ms 重复间隔，避免漂移连发。
 */
final class GamepadController {
    private GamepadController() {}

    private static final float PRESS = 0.58f;
    private static final float RELEASE = 0.32f;
    private static final long REPEAT_MS = 120L;
    private static long nextAxisAt;
    private static int lastHorizontal;
    private static int lastVertical;
    private static int lastSeek;
    private static int lastVolume;
    private static boolean thumbHeld;
    private static long thumbDownAt;

    static boolean handleKey(KeyEvent event, boolean visible) {
        final int key = event.getKeyCode();
        if (!isControllerKey(event, key)) return false;
        final int action = event.getAction();
        if (key == KeyEvent.KEYCODE_BUTTON_THUMBL) {
            if (action == KeyEvent.ACTION_DOWN) {
                if (!thumbHeld) {
                    thumbHeld = true;
                    thumbDownAt = SystemClock.uptimeMillis();
                }
                return true;
            }
            if (action == KeyEvent.ACTION_UP && thumbHeld) {
                thumbHeld = false;
                if (SystemClock.uptimeMillis() - thumbDownAt >= 350L) {
                    UiShell.toggleGamepadPanel();
                }
                return true;
            }
            return true;
        }
        if (action == KeyEvent.ACTION_UP) return mapped(key);
        if (action != KeyEvent.ACTION_DOWN) return true;
        if (!visible) return false;
        if (event.getRepeatCount() > 0 && isButton(key)) return true;
        switch (key) {
            case KeyEvent.KEYCODE_DPAD_UP:
                UiShell.gamepadMove(-1); return true;
            case KeyEvent.KEYCODE_DPAD_DOWN:
                UiShell.gamepadMove(1); return true;
            case KeyEvent.KEYCODE_DPAD_LEFT:
                UiShell.gamepadTab(-1); return true;
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                UiShell.gamepadTab(1); return true;
            case KeyEvent.KEYCODE_BUTTON_A:
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
                UiShell.gamepadConfirm(); return true;
            case KeyEvent.KEYCODE_BUTTON_B:
            case KeyEvent.KEYCODE_BACK:
                UiShell.gamepadBack(); return true;
            case KeyEvent.KEYCODE_BUTTON_X:
                UiShell.dispatchAction("prev"); return true;
            case KeyEvent.KEYCODE_BUTTON_Y:
                UiShell.dispatchAction("next"); return true;
            case KeyEvent.KEYCODE_BUTTON_START:
                UiShell.dispatchAction("play"); return true;
            case KeyEvent.KEYCODE_BUTTON_SELECT:
                UiShell.dispatchAction("queue.open"); return true;
            case KeyEvent.KEYCODE_BUTTON_L1:
                UiShell.gamepadSource(-1); return true;
            case KeyEvent.KEYCODE_BUTTON_R1:
                UiShell.gamepadSource(1); return true;
            case KeyEvent.KEYCODE_BUTTON_L2:
                UiShell.gamepadVolume(-5); return true;
            case KeyEvent.KEYCODE_BUTTON_R2:
                UiShell.gamepadVolume(5); return true;
            case KeyEvent.KEYCODE_BUTTON_MODE:
            case KeyEvent.KEYCODE_BUTTON_THUMBR:
                UiShell.gamepadSubtab(1); return true;
            default:
                return true;
        }
    }

    static boolean handleMotion(MotionEvent event, boolean visible) {
        final InputDevice device = event.getDevice();
        if (device == null || !isControllerSource(event.getSource())) return false;
        if (!visible) return false;
        final float leftX = axis(event, MotionEvent.AXIS_X, MotionEvent.AXIS_HAT_X);
        final float leftY = axis(event, MotionEvent.AXIS_Y, MotionEvent.AXIS_HAT_Y);
        final float rightX = axis(event, MotionEvent.AXIS_Z, MotionEvent.AXIS_RX);
        final float rightY = axis(event, MotionEvent.AXIS_RZ, MotionEvent.AXIS_RY);
        final float leftTrigger = event.getAxisValue(MotionEvent.AXIS_LTRIGGER);
        final float rightTrigger = event.getAxisValue(MotionEvent.AXIS_RTRIGGER);
        final long now = SystemClock.uptimeMillis();
        if (now < nextAxisAt) return true;
        boolean acted = false;
        final int horizontal = direction(leftX, lastHorizontal);
        final int vertical = direction(leftY, lastVertical);
        if (horizontal != 0) {
            UiShell.gamepadTab(horizontal);
            lastHorizontal = horizontal;
            acted = true;
        } else if (Math.abs(leftX) < RELEASE) {
            lastHorizontal = 0;
        }
        if (vertical != 0) {
            UiShell.gamepadMove(vertical);
            lastVertical = vertical;
            acted = true;
        } else if (Math.abs(leftY) < RELEASE) {
            lastVertical = 0;
        }
        final int seek = direction(rightX, lastSeek);
        if (seek != 0) {
            UiShell.gamepadSeek(seek * 5);
            lastSeek = seek;
            acted = true;
        } else if (Math.abs(rightX) < RELEASE) {
            lastSeek = 0;
        }
        int volume = direction(rightY, lastVolume);
        if (volume == 0 && Math.abs(rightTrigger) >= PRESS) volume = 1;
        if (volume == 0 && Math.abs(leftTrigger) >= PRESS) volume = -1;
        if (volume != 0) {
            UiShell.gamepadVolume(-volume * 5);
            lastVolume = volume;
            acted = true;
        } else if (Math.abs(rightY) < RELEASE && Math.abs(leftTrigger) < RELEASE
                && Math.abs(rightTrigger) < RELEASE) {
            lastVolume = 0;
        }
        if (acted) nextAxisAt = now + REPEAT_MS;
        return true;
    }

    private static float axis(MotionEvent event, int primary, int fallback) {
        float value = event.getAxisValue(primary);
        if (Math.abs(value) < 0.01f) value = event.getAxisValue(fallback);
        return value;
    }

    private static int direction(float value, int previous) {
        if (Math.abs(value) >= PRESS) return value > 0 ? 1 : -1;
        if (Math.abs(value) <= RELEASE) return 0;
        return previous;
    }

    private static boolean mapped(int key) {
        return key == KeyEvent.KEYCODE_DPAD_UP || key == KeyEvent.KEYCODE_DPAD_DOWN
                || key == KeyEvent.KEYCODE_DPAD_LEFT || key == KeyEvent.KEYCODE_DPAD_RIGHT
                || key == KeyEvent.KEYCODE_DPAD_CENTER || key == KeyEvent.KEYCODE_ENTER
                || key == KeyEvent.KEYCODE_BACK || isButton(key);
    }

    private static boolean isButton(int key) {
        return key >= KeyEvent.KEYCODE_BUTTON_A && key <= KeyEvent.KEYCODE_BUTTON_MODE;
    }

    private static boolean isControllerKey(KeyEvent event, int key) {
        final int source = event.getSource();
        return (source & (InputDevice.SOURCE_GAMEPAD | InputDevice.SOURCE_DPAD)) != 0
                || isButton(key);
    }

    private static boolean isControllerSource(int source) {
        return (source & (InputDevice.SOURCE_JOYSTICK | InputDevice.SOURCE_GAMEPAD
                | InputDevice.SOURCE_DPAD)) != 0;
    }
}
