package com.immersive.music.ui;

/** 自动生成：来自 svg-icon.zip（outline/solid 两套，朋友设计），仅取 UI 当前用到的 10 个图标。 */
final class SvgIcons {
    private SvgIcons() {}
    /** 是否实心图标（用 FILL_AND_STROKE，否则 STROKE）。 */
    static boolean isSolid(int kind) {
        return kind <= 3;
    }
    static boolean build(android.graphics.Path p, int kind) {
        p.reset();
        switch (kind) {
            case 0: // solid/play
                p.moveTo(10.090f, 6.980f);
                p.lineTo(16.910f, 10.820f);
                p.quadTo(19.000f, 12.000f, 16.910f, 13.180f);
                p.lineTo(10.090f, 17.020f);
                p.quadTo(8.000f, 18.200f, 8.000f, 15.800f);
                p.lineTo(8.000f, 8.200f);
                p.quadTo(8.000f, 5.800f, 10.090f, 6.980f);
                p.close();
                break;
            case 1: // solid/pause
                p.moveTo(7.800f, 5.500f);
                p.lineTo(7.800f, 18.500f);
                p.cubicTo(7.800f, 19.163f, 8.337f, 19.700f, 9.000f, 19.700f);
                p.cubicTo(9.663f, 19.700f, 10.200f, 19.163f, 10.200f, 18.500f);
                p.lineTo(10.200f, 5.500f);
                p.cubicTo(10.200f, 4.837f, 9.663f, 4.300f, 9.000f, 4.300f);
                p.cubicTo(8.337f, 4.300f, 7.800f, 4.837f, 7.800f, 5.500f);
                p.close();
                p.moveTo(13.800f, 5.500f);
                p.lineTo(13.800f, 18.500f);
                p.cubicTo(13.800f, 19.163f, 14.337f, 19.700f, 15.000f, 19.700f);
                p.cubicTo(15.663f, 19.700f, 16.200f, 19.163f, 16.200f, 18.500f);
                p.lineTo(16.200f, 5.500f);
                p.cubicTo(16.200f, 4.837f, 15.663f, 4.300f, 15.000f, 4.300f);
                p.cubicTo(14.337f, 4.300f, 13.800f, 4.837f, 13.800f, 5.500f);
                p.close();
                break;
            case 2: // solid/previous
                p.moveTo(15.530f, 7.240f);
                p.lineTo(10.270f, 10.960f);
                p.quadTo(8.800f, 12.000f, 10.270f, 13.040f);
                p.lineTo(15.530f, 16.760f);
                p.quadTo(17.000f, 17.800f, 17.000f, 16.000f);
                p.lineTo(17.000f, 8.000f);
                p.quadTo(17.000f, 6.200f, 15.530f, 7.240f);
                p.close();
                p.moveTo(4.800f, 6.200f);
                p.lineTo(4.800f, 17.800f);
                p.cubicTo(4.800f, 18.463f, 5.337f, 19.000f, 6.000f, 19.000f);
                p.cubicTo(6.663f, 19.000f, 7.200f, 18.463f, 7.200f, 17.800f);
                p.lineTo(7.200f, 6.200f);
                p.cubicTo(7.200f, 5.537f, 6.663f, 5.000f, 6.000f, 5.000f);
                p.cubicTo(5.337f, 5.000f, 4.800f, 5.537f, 4.800f, 6.200f);
                p.close();
                break;
            case 3: // solid/next
                p.moveTo(8.470f, 7.240f);
                p.lineTo(13.730f, 10.960f);
                p.quadTo(15.200f, 12.000f, 13.730f, 13.040f);
                p.lineTo(8.470f, 16.760f);
                p.quadTo(7.000f, 17.800f, 7.000f, 16.000f);
                p.lineTo(7.000f, 8.000f);
                p.quadTo(7.000f, 6.200f, 8.470f, 7.240f);
                p.close();
                p.moveTo(16.800f, 6.200f);
                p.lineTo(16.800f, 17.800f);
                p.cubicTo(16.800f, 18.463f, 17.337f, 19.000f, 18.000f, 19.000f);
                p.cubicTo(18.663f, 19.000f, 19.200f, 18.463f, 19.200f, 17.800f);
                p.lineTo(19.200f, 6.200f);
                p.cubicTo(19.200f, 5.537f, 18.663f, 5.000f, 18.000f, 5.000f);
                p.cubicTo(17.337f, 5.000f, 16.800f, 5.537f, 16.800f, 6.200f);
                p.close();
                break;
            case 4: // outline/heart
                p.moveTo(19.500f, 12.572f);
                p.lineTo(12.000f, 20.000f);
                p.lineTo(4.500f, 12.572f);
                p.cubicTo(3.151f, 11.260f, 2.654f, 9.301f, 3.212f, 7.504f);
                p.cubicTo(3.771f, 5.707f, 5.292f, 4.376f, 7.147f, 4.060f);
                p.cubicTo(9.002f, 3.743f, 10.877f, 4.496f, 12.000f, 6.006f);
                p.cubicTo(13.127f, 4.507f, 14.999f, 3.765f, 16.847f, 4.084f);
                p.cubicTo(18.696f, 4.403f, 20.210f, 5.730f, 20.769f, 7.520f);
                p.cubicTo(21.328f, 9.311f, 20.838f, 11.264f, 19.500f, 12.578f);
                break;
            case 5: // outline/chevron-up
                p.moveTo(5.500f, 15.000f);
                p.lineTo(12.000f, 8.500f);
                p.lineTo(18.500f, 15.000f);
                break;
            case 6: // outline/chevron-down
                p.moveTo(5.500f, 9.000f);
                p.lineTo(12.000f, 15.500f);
                p.lineTo(18.500f, 9.000f);
                break;
            case 7: // outline/close
                p.moveTo(6.000f, 6.000f);
                p.lineTo(18.000f, 18.000f);
                p.moveTo(18.000f, 6.000f);
                p.lineTo(6.000f, 18.000f);
                break;
            case 8: // outline/queue
                p.moveTo(4.000f, 7.000f);
                p.lineTo(11.500f, 7.000f);
                p.moveTo(4.000f, 12.000f);
                p.lineTo(11.500f, 12.000f);
                p.moveTo(4.000f, 17.000f);
                p.lineTo(11.500f, 17.000f);
                p.moveTo(17.600f, 9.000f);
                p.lineTo(17.600f, 15.000f);
                p.moveTo(14.600f, 12.000f);
                p.lineTo(20.600f, 12.000f);
                break;
            case 9: // outline/equalizer
                p.moveTo(6.400f, 4.400f);
                p.lineTo(6.400f, 6.000f);
                p.moveTo(6.400f, 12.400f);
                p.lineTo(6.400f, 19.600f);
                p.moveTo(12.000f, 4.400f);
                p.lineTo(12.000f, 11.200f);
                p.moveTo(12.000f, 17.600f);
                p.lineTo(12.000f, 19.600f);
                p.moveTo(17.600f, 10.600f);
                p.lineTo(17.600f, 19.600f);
                p.addCircle(6.400f, 9.200f, 2.000f, android.graphics.Path.Direction.CW);
                p.addCircle(12.000f, 14.400f, 2.000f, android.graphics.Path.Direction.CW);
                p.addCircle(17.600f, 7.400f, 2.000f, android.graphics.Path.Direction.CW);
                break;
            default: return false;
        }
        return p != null && !p.isEmpty();
    }
}
