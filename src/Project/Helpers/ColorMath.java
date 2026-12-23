package Project.Helpers;

import java.awt.Color;

public final class ColorMath {
    private ColorMath() {}

    public static Color tint(Color color, float[] light) {
        return new Color(clamp(color.getRed() * light[0]), clamp(color.getGreen() * light[1]), clamp(color.getBlue() * light[2]));
    }

    public static int tintStairs(int color, double worldX, double worldY, int[][] floorMap) {
        int fx = (int) Math.floor(worldX), fy = (int) Math.floor(worldY);
        if (fx < 0 || fy < 0 || fy >= floorMap.length || fx >= floorMap[0].length) return color;
        int cell = floorMap[fy][fx];
        if (cell == 3) return tintColor(color, 0x3399FF);
        if (cell == 4) return tintColor(color, 0xFFAA33);
        return color;
    }

    private static int tintColor(int color, int tint) {
        int r = (color >> 16) & 255, g = (color >> 8) & 255, b = color & 255;
        int tr = (tint >> 16) & 255, tg = (tint >> 8) & 255, tb = tint & 255;
        r = (int) (r * (1 - 0.45) + tr * 0.45); g = (int) (g * (1 - 0.45) + tg * 0.45); b = (int) (b * (1 - 0.45) + tb * 0.45);
        return (r << 16) | (g << 8) | b;
    }

    private static int clamp(float value) { return Math.clamp(Math.round(value), 0, 255); }
}
