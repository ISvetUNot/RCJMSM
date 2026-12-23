package Project.Game;

import Project.Helpers.*;

import java.awt.image.BufferedImage;
import java.util.function.IntConsumer;

public final class RenderFrame {
    //region Variables
    //region Render Buffers
    public BufferedImage bufferedImage, renderImage;
    public int[] renderPixels;
    public int[] pixels;
    public int renderHeight, renderWidth;
    public int outputWidth, outputHeight;
    public RenderWorkers renderWorkers;
    //endregion
    //region Render Settings
    public int quality;
    //endregion
    //region Camera and Player
    public double cameraAngle, cameraHeight, cameraPitch;
    public double playerX, playerY;
    public double[] cameraXCache;
    //endregion
    //region Maze Data
    public int[][][] map3D;
    public int[][] map;
    public int currentFloor;
    //endregion
    //region Textures
    public RuntimeTexture wallTexture, floorTexture, ceilingTexture, finishTexture;
    //endregion
    //region Edge Caches
    public int[] wallTopCache, wallBottomCache;
    public double[] rowInvACache, rowZACache;
    //endregion

    public boolean hasFloors() { return map3D != null && map3D.length > 1; }

    public void parallelRange(int end, IntConsumer task) {
        if (end <= 0) return;
        renderWorkers.execute(0, end, task);
    }

    public static double wallHeightForType(int type) { return type == 2 ? 0.5 : 1.0; }

    public void copyToOutput() {
        if (renderPixels == null || pixels == null || renderWidth <= 0 || renderHeight <= 0) return;
        int targetWidth = bufferedImage.getWidth(), targetHeight = bufferedImage.getHeight();
        if (renderWidth == targetWidth && renderHeight == targetHeight) {
            System.arraycopy(renderPixels, 0, pixels, 0, Math.min(pixels.length, renderWidth * renderHeight));
            return;
        }
        java.awt.Graphics2D graphics = bufferedImage.createGraphics();
        graphics.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
        graphics.drawImage(renderImage, 0, 0, targetWidth, targetHeight, null);
        graphics.dispose();
    }
}
