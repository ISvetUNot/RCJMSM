package Project.Helpers;

public final class TextureSampling {
    private TextureSampling() { }

    public static int sample(RuntimeTexture texture, double u, double v) {
        return sample(texture.pixels(), texture.width(), texture.height(), u, v);
    }

    public static int sampleWall(RuntimeTexture texture, double u, double v) {
        int width = texture.width(), height = texture.height();
        if (width <= 0 || height <= 0) return 0;
        int x = Math.clamp((int) (u * width), 0, width - 1);
        int y = Math.clamp((int) ((1.0 - v) * height), 0, height - 1);
        return texture.pixels()[y * width + x];
    }

    public static int sampleOr(RuntimeTexture texture, double u, double v, int fallback) {
        if (texture.width() <= 0 || texture.height() <= 0) return fallback;
        return sample(texture, u, v);
    }

    public static int sampleWallOr(RuntimeTexture texture, double u, double v, int fallback) {
        if (texture.width() <= 0 || texture.height() <= 0) return fallback;
        return sampleWall(texture, u, v);
    }

    public static int sample(int[] pixels, int width, int height, double u, double v) {
        if (width <= 0 || height <= 0) return 0;
        double fracU = u - Math.floor(u), fracV = v - Math.floor(v);
        if (!Double.isFinite(fracU) || !Double.isFinite(fracV)) return 0;
        int x = Math.min((int) (fracU * width), width - 1);
        int y = Math.min((int) (fracV * height), height - 1);
        return pixels[y * width + x];
    }
}