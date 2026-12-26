package com.immersive.rewrite;

/** 3D 世界歌词 native 桥；方法由宿主注册。 */
public final class World {
    public static native void setWorldText(String text, long startMs, long endMs);
    public static native void setWorldPos(long posMs);
    public static native void setWorldEnabled(boolean enabled);
    public static native void setScreen(int width, int height);
    public static native void setWorldLayout(float dist, float lift, float spreadH,
                                             float spreadV, float pxSize);
    public static native void setWorldRing(float inner, float outer);
    public static native void setWorldFollow(boolean follow, boolean followV,
                                             boolean keepInView, boolean adaptive);
    public static native boolean worldActive();
    public static native boolean worldPresent();
    public static native void setWorldCharStarts(long[] starts);
    public static native void setWorldReveal(boolean on);
    public static native void setWorldPop(boolean on);
    public static native void setWorldPopPreset(int v);
    public static native void setWorldExitPreset(int v);
    public static native void setWorldScheme(int v);
    public static native void setWorldGlow(boolean on);
    public static native void setWorldGlowStrength(float strength);
    public static native void setWorldColor(int argb);
    public static native void setWorldGroundGlow(boolean on);
    public static native void setWorldMerge(boolean on);
    public static native void setWorldWall(boolean on);
    public static native void setWorldFaceLock(boolean on);
    public static native void setWorldWiggle(boolean on);
    public static native void setWorldViewFollow(boolean on);
    public static native void setWorldInertia(boolean on);
    public static native void setWorldFontMode(int mode, String userFile);
    public static native void setWorldAdaptiveStrength(float strength);
}
