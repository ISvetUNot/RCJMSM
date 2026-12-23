package Project.Engines;

import Project.Game.*;
import Project.Gpu.*;
import Project.Helpers.*;
import java.awt.*;
import java.util.function.IntConsumer;

public final class DDAEngine implements RenderEngine {
    //region Variables
    //region Render Configuration
    private static volatile int cfgQuality = 1, cfgOutW = 960, cfgOutH = 540;
    private RenderFrame fr;
    //endregion
    //region Render Constants
    private static final String ID = "dda";
    private static final int MAX_PRIMARY_STEPS = 6000;
    private static final int wallBaseColor = 0xECD485;
    private static final int ceilingBaseColor = 0x816E1E;
    private static final int floorBaseColor = 0xD3AF63;
    private static final int finishBaseColor = 0x33FF66;
    private static final double flashlightDistance = 2;
    //endregion
    //endregion

    //region Engine Identity
    @Override public String id() { return ID; }
    @Override public String displayName() { return "DDA"; }
    @Override public String hintKey() { return "Fast grid stepping. Default."; }
    @Override public String qualityHintKey() { return "Low: flat floors. High: smooth textures."; }
    //endregion

    //region Lifecycle
    private static void syncConfig(RenderFrame renderFrame) {
        cfgQuality = renderFrame.quality;
        cfgOutW = renderFrame.outputWidth;
        cfgOutH = renderFrame.outputHeight;
    }
    @Override public void render(RenderFrame frame) {
        fr = frame;
        syncConfig(frame);
        if (GpuRuntime.isEnabled() && Gpu.tryRender(frame)) {
            copyRenderBuffer(frame);
            return;
        }
        renderRayCasting();
    }
    static void copyRenderBuffer(RenderFrame renderFrame) {
        renderFrame.copyToOutput();
    }
    //endregion

    //region Ray Setup Caches
    private static void ensureRaycastCaches(RenderFrame renderFrame, int screenWidth, int screenHeight) {
        if (renderFrame.wallTopCache == null || renderFrame.wallTopCache.length != screenWidth) {
            renderFrame.wallTopCache = new int[screenWidth]; renderFrame.wallBottomCache = new int[screenWidth];
        }
        if (renderFrame.rowInvACache == null || renderFrame.rowInvACache.length != screenHeight || renderFrame.rowZACache == null || renderFrame.rowZACache.length != screenHeight) { renderFrame.rowInvACache = new double[screenHeight]; renderFrame.rowZACache = new double[screenHeight]; }
    }
    //endregion

    //region Euclidean Tracing
    //region Grid Stepping
    //endregion

    //region Column Rendering
    private void renderRayCasting() {
        final double dirX = Math.cos(fr.cameraAngle), dirY = Math.sin(fr.cameraAngle);
        final double planeLength = Fov.tanHalf();
        final double planeX = -dirY * planeLength, planeY = dirX * planeLength;
        final double focal = fr.renderWidth / (2.0 * planeLength);
        final double halfHeight = fr.renderHeight / 2.0;
        final double pitchSin = Math.sin(fr.cameraPitch), pitchCos = Math.cos(fr.cameraPitch);
        final double lightDistance = flashlightDistance;
        final int screenWidth = fr.renderWidth, screenHeight = fr.renderHeight;

        final int wallWidth = fr.wallTexture.width(), wallHeight = fr.wallTexture.height();
        final int mapWidth = fr.map[0].length, mapHeight = fr.map.length;
        final int[][] baseMap = fr.map;
        final int[] wallPixels = fr.wallTexture.pixels();

        ensureRaycastCaches(fr, screenWidth, screenHeight);
        final double[] rowInvA = fr.rowInvACache, rowZA = fr.rowZACache;
        final int[] wallTop = fr.wallTopCache, wallBottom = fr.wallBottomCache;
        for (int y = 0; y < screenHeight; y++) {
            double v = (halfHeight - (y + 0.5)) / focal;
            double a = pitchCos - pitchSin * v;
            if (Math.abs(a) < 1e-6) { rowInvA[y] = 0; rowZA[y] = 0; continue; }
            rowInvA[y] = 1.0 / a;
            rowZA[y] = (pitchSin + pitchCos * v) / a;
        }
        if (fr.cameraPitch != 0) {
            renderPitchedPerPixel(dirX, dirY, planeLength, rowInvA, rowZA, lightDistance);
            copyRenderBuffer(fr);
            return;
        }

        fr.parallelRange(screenWidth, x -> {
            wallTop[x] = Integer.MAX_VALUE; wallBottom[x] = -1;
            double ox = fr.playerX, oy = fr.playerY;
            double rayDirX = dirX + planeX * fr.cameraXCache[x], rayDirY = dirY + planeY * fr.cameraXCache[x];
            double localPerp = 0;
            int side = 0, hitType = 0, hitCellX = 0, hitCellY = 0;
            boolean hit = false;

            while (!hit) {
                int mapX = (int) Math.floor(ox), mapY = (int) Math.floor(oy);
                double deltaDistX = rayDirX == 0 ? Double.POSITIVE_INFINITY : Math.abs(1.0 / rayDirX);
                double deltaDistY = rayDirY == 0 ? Double.POSITIVE_INFINITY : Math.abs(1.0 / rayDirY);
                double sideDistX = (rayDirX < 0 ? ox - mapX : mapX + 1.0 - ox) * deltaDistX;
                double sideDistY = (rayDirY < 0 ? oy - mapY : mapY + 1.0 - oy) * deltaDistY;

                while (true) {
                    if (sideDistX < sideDistY) {
                        sideDistX += deltaDistX;
                        mapX += rayDirX < 0 ? -1 : 1;
                        side = 0;
                    } else {
                        sideDistY += deltaDistY;
                        mapY += rayDirY < 0 ? -1 : 1;
                        side = 1;
                    }
                    if (mapX < 0 || mapY < 0 || mapX >= mapWidth || mapY >= mapHeight) return;
                    hitType = baseMap[mapY][mapX];

                    if (hitType == 2) {
                        double candidate = side == 0 ? sideDistX - deltaDistX : sideDistY - deltaDistY;
                        double topRow = projectY(candidate, 0.0, focal, halfHeight, pitchSin, pitchCos);
                        if (topRow >= screenHeight) continue;
                        shadeExactColumn(x, dirX, dirY, planeLength, pitchSin, pitchCos, halfHeight, focal);
                        wallTop[x] = 0; wallBottom[x] = screenHeight - 1;
                        return;
                    }
                    if (hitType == 1) {
                        localPerp = side == 0 ? sideDistX - deltaDistX : sideDistY - deltaDistY;
                        hitCellX = mapX; hitCellY = mapY;
                        hit = true;
                        break;
                    }
                }
            }

            double perp = Math.max(localPerp, 0.0001);
            double wallTopZ = RenderFrame.wallHeightForType(hitType) - fr.cameraHeight;
            double lateral = fr.cameraXCache[x] * planeLength;
            double faceNf = side == 0 ? dirX : dirY, faceNr = side == 0 ? -dirY : dirX;
            double faceC = side == 0 ? ((rayDirX > 0 ? hitCellX : hitCellX + 1) - fr.playerX) : ((rayDirY > 0 ? hitCellY : hitCellY + 1) - fr.playerY);
            int drawStart, drawEnd;
            double top, bottom;
            top = solveWallEdge(faceC, faceNf, faceNr, lateral, wallTopZ, focal, halfHeight, pitchSin, pitchCos, perp);
            bottom = solveWallEdge(faceC, faceNf, faceNr, lateral, (-fr.cameraHeight), focal, halfHeight, pitchSin, pitchCos, perp);
            drawStart = (int) Math.max(0, Math.ceil(Math.max(top, -1) - 0.5));
            drawEnd = (int) Math.min(screenHeight - 1, Math.floor(Math.min(bottom, screenHeight + 1) - 0.5));

            if (drawStart > drawEnd) return;
            wallTop[x] = drawStart; wallBottom[x] = drawEnd;

            double wallX = side == 0 ? oy + localPerp * rayDirY : ox + localPerp * rayDirX;
            wallX -= Math.floor(wallX);
            if (side == 0 && rayDirX < 0) wallX = 1.0 - wallX;
            if (side == 1 && rayDirY > 0) wallX = 1.0 - wallX;

            int texX = Math.min((int) (wallX * wallWidth), wallWidth - 1);
            if (texX < 0) texX = 0;
            int offset = drawStart * screenWidth + x;

            for (int y = drawStart; y <= drawEnd; y++) {
                double fraction;
                double rowWallX = wallX;
                double rowT = perp, rowNorm = 1.0;
                double lateralRow = lateral * rowInvA[y];
                double faceDen = faceNf + lateralRow * faceNr;
                double depth = Math.abs(faceDen) > 1e-9 ? faceC / faceDen : perp;
                double along = side == 0 ? fr.playerY + depth * (dirY + lateralRow * dirX) : fr.playerX + depth * (dirX - lateralRow * dirY);
                double cellLo = side == 0 ? hitCellY : hitCellX;
                rowT = depth;
                rowNorm = Math.sqrt(1.0 + lateralRow * lateralRow + rowZA[y] * rowZA[y]);
                if (along >= cellLo && along <= cellLo + 1.0) {
                    fraction = (wallTopZ - (depth * rowZA[y])) / (wallTopZ + fr.cameraHeight);
                    rowWallX = along - cellLo;
                    if (side == 0 && rayDirX < 0 || side == 1 && rayDirY > 0) rowWallX = 1.0 - rowWallX;
                }
                else {
                    double[] rowHit = castWallForRow(fr.playerX, fr.playerY, dirX - lateralRow * dirY, dirY + lateralRow * dirX, baseMap, mapWidth, mapHeight);
                    if (rowHit != null) {
                        double rowTopZ = RenderFrame.wallHeightForType((int) rowHit[3]) - fr.cameraHeight;
                        fraction = (rowTopZ - (rowHit[0] * rowZA[y])) / (rowTopZ + fr.cameraHeight);
                        rowWallX = rowHit[2];
                        rowT = rowHit[0];
                    }
                    else {
                        fraction = (wallTopZ - (depth * rowZA[y])) / (wallTopZ + fr.cameraHeight);
                        rowWallX = wallX;
                    }
                }
                texX = Math.min((int) (rowWallX * wallWidth), wallWidth - 1);
                if (texX < 0) texX = 0;
                int texY = (int) (Math.clamp(fraction, 0.0, 0.999999) * wallHeight);
                int color;
                if (wallWidth > 0 && wallHeight > 0) color = wallPixels[texY * wallWidth + texX];
                else color = wallBaseColor;
                double rowBrightness = wallBrightness(rowT * rowNorm, lightDistance, side);
                fr.renderPixels[offset] = applyBrightness(color, rowBrightness);
                offset += screenWidth;
            }
        });

        renderHorizontalSurfaces(dirX, dirY, planeX, planeY, focal, halfHeight, pitchSin, pitchCos);
        copyRenderBuffer(fr);
    }
    private void shadeExactColumn(int x, double dirX, double dirY, double planeLength, double pitchSin, double pitchCos, double halfHeight, double focal) {
        final int width = fr.renderWidth, height = fr.renderHeight;
        final double lateral = fr.cameraXCache[x] * planeLength;
        final double lightDistance = flashlightDistance;
        final TraceHit hit = new TraceHit();
        for (int y = 0; y < height; y++) {
            double v = (halfHeight - (y + 0.5)) / focal;
            double rx = dirX * pitchCos - dirY * lateral - dirX * pitchSin * v;
            double ry = dirY * pitchCos + dirX * lateral - dirY * pitchSin * v;
            double rz = pitchSin + pitchCos * v;
            double inv = 1.0 / Math.sqrt(rx * rx + ry * ry + rz * rz);
            TraceHit.cast(fr.playerX, fr.playerY, fr.cameraHeight, rx * inv, ry * inv, rz * inv, fr.map, hit, MAX_PRIMARY_STEPS);
            fr.renderPixels[y * width + x] = shadeTraceHit(hit, lightDistance);
        }
    }
    //endregion
    //endregion


    //region Surface Projection
    private static double solveWallEdge(double faceC, double nf, double nr, double lateral, double offset, double focal, double halfHeight, double sinP, double cosP, double startDepth) {
        double row = projectY(startDepth, offset, focal, halfHeight, sinP, cosP);
        for (int i = 0; i < 3 && Double.isFinite(row); i++) {
            double a = cosP - sinP * ((halfHeight - row) / focal);
            if (Math.abs(a) < 1e-4) break;
            double den = nf + lateral / a * nr;
            if (Math.abs(den) < 1e-9) break;
            double depth = faceC / den;
            if (!(depth > 0)) break;
            row = projectY(depth, offset, focal, halfHeight, sinP, cosP);
        }
        return row;
    }
    private static double projectY(double depth, double offset, double focal, double halfHeight, double sinP, double cosP) {
        double up = -depth * sinP + offset * cosP;
        double forward = depth * cosP + offset * sinP;
        if (forward <= 1e-6) return up < 0 ? Double.POSITIVE_INFINITY : Double.NEGATIVE_INFINITY;
        return halfHeight - focal * up / forward;
    }
    private static double floorRowDepth(int y, double focal, double halfHeight, double sinP, double cosP, double planeOffset) {
        double v = (halfHeight - (y + 0.5)) / focal;
        double den = sinP + v * cosP;
        if (den >= -1e-9) return Double.NaN;
        return planeOffset * (cosP - v * sinP) / den;
    }
    private static double rowDepth(int y, double focal, double halfHeight, double sinP, double cosP, double planeOffset) {
        double v = (halfHeight - (y + 0.5)) / focal;
        double den = sinP + v * cosP;
        if (Math.abs(den) < 1e-9) return Double.NaN;
        return planeOffset * (cosP - v * sinP) / den;
    }
    private static double[] castWallForRow(double ox, double oy, double rx, double ry, int[][] map, int mapWidth, int mapHeight) {
        int mapX = (int) Math.floor(ox), mapY = (int) Math.floor(oy);
        double deltaX = rx == 0 ? Double.POSITIVE_INFINITY : Math.abs(1.0 / rx);
        double deltaY = ry == 0 ? Double.POSITIVE_INFINITY : Math.abs(1.0 / ry);
        double sideX = (rx < 0 ? ox - mapX : mapX + 1.0 - ox) * deltaX;
        double sideY = (ry < 0 ? oy - mapY : mapY + 1.0 - oy) * deltaY;
        int stepX = rx < 0 ? -1 : 1, stepY = ry < 0 ? -1 : 1;
        int side;
        for (int guard = 0; guard < 4096; guard++) {
            if (sideX < sideY) { sideX += deltaX; mapX += stepX; side = 0; }
            else { sideY += deltaY; mapY += stepY; side = 1; }
            if (mapX < 0 || mapY < 0 || mapX >= mapWidth || mapY >= mapHeight) return null;
            int type = map[mapY][mapX];
            if (type == 1 || type == 2) {
                double t = side == 0 ? sideX - deltaX : sideY - deltaY;
                double hitX = ox + rx * t, hitY = oy + ry * t;
                double u = side == 0 ? hitY : hitX;
                u -= Math.floor(u);
                if ((side == 0 && rx < 0) || (side == 1 && ry > 0)) u = 1.0 - u;
                return new double[]{t, side, Math.clamp(u, 0.0, 0.999999), type};
            }
        }
        return null;
    }
    private void renderPitchedPerPixel(double dirX, double dirY, double planeLength, double[] rowInvA, double[] rowZA, double lightDistance) {
        final int width = fr.renderWidth, height = fr.renderHeight;
        final int[][] m = fr.map;
        final int mw = fr.map[0].length, mh = fr.map.length;
        final double h = fr.cameraHeight;
        final double baseX = fr.playerX, baseY = fr.playerY;
        final int wallWidth = fr.wallTexture.width(), wallHeight = fr.wallTexture.height();
        final int finishWidth = fr.finishTexture.width(), finishHeight = fr.finishTexture.height();
        final int[] wallPixels = fr.wallTexture.pixels(), finishPixels = fr.finishTexture.pixels();

        fr.parallelRange(height, y -> {
            if (rowInvA[y] == 0) { java.util.Arrays.fill(fr.renderPixels, y * width, y * width + width, ceilingBaseColor); return; }
            final double sign = rowInvA[y] > 0 ? 1.0 : -1.0;
            final double rowZ = rowZA[y] * sign;
            final double rowScale = Math.abs(rowInvA[y]);
            final boolean floorPlane = rowZ < 0;
            final double tPlane;
            if (rowZ < -1e-12) tPlane = -h / rowZ;
            else if (rowZ > 1e-12) tPlane = (1.0 - h) / rowZ;
            else tPlane = Double.POSITIVE_INFINITY;

            for (int x = 0; x < width; x++) {
                double lateralRow = fr.cameraXCache[x] * planeLength * rowScale;
                double rx = sign * dirX - lateralRow * dirY, ry = sign * dirY + lateralRow * dirX;
                int offset = y * width + x;
                final double norm = Math.sqrt(rx * rx + ry * ry + rowZ * rowZ);

                int mapX = (int) Math.floor(baseX), mapY = (int) Math.floor(baseY);
                double deltaX = rx == 0 ? Double.POSITIVE_INFINITY : Math.abs(1.0 / rx);
                double deltaY = ry == 0 ? Double.POSITIVE_INFINITY : Math.abs(1.0 / ry);
                double sideX = (rx < 0 ? baseX - mapX : mapX + 1.0 - baseX) * deltaX;
                double sideY = (ry < 0 ? baseY - mapY : mapY + 1.0 - baseY) * deltaY;
                int stepX = rx < 0 ? -1 : 1, stepY = ry < 0 ? -1 : 1;

                boolean wallFound = false;
                int wType = 0, wSide;
                double wT = 0;
                while (true) {
                    double tNext;
                    if (sideX < sideY) { tNext = sideX; sideX += deltaX; mapX += stepX; wSide = 0; }
                    else { tNext = sideY; sideY += deltaY; mapY += stepY; wSide = 1; }
                    if (tNext >= tPlane) break;
                    if (mapX < 0 || mapY < 0 || mapX >= mw || mapY >= mh) break;
                    int type = m[mapY][mapX];
                    if (type == 1 || type == 2) {
                        double zW = h + tNext * rowZ;
                        if (zW >= 0 && zW <= RenderFrame.wallHeightForType(type)) {
                            wallFound = true; wType = type; wT = tNext;
                            break;
                        }
                    }
                }

                if (wallFound) {
                    double hitX = baseX + rx * wT, hitY = baseY + ry * wT;
                    double u = wSide == 0 ? hitY : hitX;
                    u -= Math.floor(u);
                    if ((wSide == 0 && rx < 0) || (wSide == 1 && ry > 0)) u = 1.0 - u;
                    double wallH = RenderFrame.wallHeightForType(wType);
                    double fraction = (wallH - (h + wT * rowZ)) / wallH;
                    int color;
                    boolean finish = wType == 2;
                    int tw = finish ? finishWidth : wallWidth, th = finish ? finishHeight : wallHeight;
                    if (tw > 0 && th > 0) {
                        int tx = Math.min((int) (u * tw), tw - 1);
                        int ty = Math.min((int) (Math.clamp(fraction, 0.0, 0.999999) * th), th - 1);
                        color = finish ? finishPixels[ty * tw + tx] : wallPixels[ty * tw + tx];
                    }
                    else color = finish ? finishBaseColor : wallBaseColor;
                    double brightness = wallBrightness(wT * norm, lightDistance, wSide);
                    fr.renderPixels[offset] = applyBrightness(color, brightness);
                }
                else if (Double.isFinite(tPlane)) {
                    double wx = baseX + rx * tPlane, wy = baseY + ry * tPlane;
                    int color = floorPlane
                            ? surfaceColor(fr.floorTexture, wx, wy, floorBaseColor, cfgQuality)
                            : surfaceColor(fr.ceilingTexture, wx, wy, ceilingBaseColor, cfgQuality);
                    if (floorPlane && fr.hasFloors()) color = ColorMath.tintStairs(color, wx, wy, m);
                    double brightness = Math.clamp(1.0 - tPlane * norm / lightDistance, 0.05, 1.0);
                    fr.renderPixels[offset] = applyBrightness(color, brightness);
                }
                else fr.renderPixels[offset] = ceilingBaseColor;
            }
        });
    }
    private void renderHorizontalSurfaces(double dirX, double dirY, double planeX, double planeY, double focal,
                                         double halfHeight, double sinP, double cosP) {
        final double lightDistance = flashlightDistance;
        final int width = fr.renderWidth;
        final int[] wallTop = fr.wallTopCache, wallBottom = fr.wallBottomCache;
        final boolean tinted = fr.hasFloors();
        final int quality = cfgQuality;
        final double[] rowInvA = fr.rowInvACache, rowZA = fr.rowZACache;
        final double planeLength2 = planeX * planeX + planeY * planeY;

        fr.parallelRange(fr.renderHeight, y -> {
            if (rowInvA[y] == 0) return;
            double depth = floorRowDepth(y, focal, halfHeight, sinP, cosP, (-fr.cameraHeight));
            boolean floor = !Double.isNaN(depth);
            if (!floor) {
                depth = rowDepth(y, focal, halfHeight, sinP, cosP, (1.0 - fr.cameraHeight));
                if (Double.isNaN(depth)) return;
            }
            double rowScale = rowInvA[y];
            double vecX = planeX * rowScale, vecY = planeY * rowScale;
            double leftRayX = dirX - vecX, leftRayY = dirY - vecY;
            double rayStepX = (2.0 * vecX) / width, rayStepY = (2.0 * vecY) / width;
            double brightness = Math.clamp(1.0 - Math.abs(depth) / lightDistance, 0.05, 1.0);
            final double rowV = rowZA[y];
            double worldX = fr.playerX + depth * leftRayX, worldY = fr.playerY + depth * leftRayY;
            double stepX = depth * rayStepX, stepY = depth * rayStepY;
            int offset = y * width;
            for (int x = 0; x < width; x++) {
                boolean covered = y >= wallTop[x] && y <= wallBottom[x];
                if (!covered) {
                    int color = floor
                            ? surfaceColor(fr.floorTexture, worldX, worldY, floorBaseColor, quality)
                            : surfaceColor(fr.ceilingTexture, worldX, worldY, ceilingBaseColor, quality);
                    if (floor && tinted) color = ColorMath.tintStairs(color, worldX, worldY, fr.map);
                    double c = fr.cameraXCache[x];
                    double pixelBrightness = Math.clamp(1.0 - Math.abs(depth) * Math.sqrt(1.0 + planeLength2 * c * c + rowV * rowV) / lightDistance, 0.05, 1.0);
                    fr.renderPixels[offset + x] = applyBrightness(color, pixelBrightness);
                }
                worldX += stepX; worldY += stepY;
            }
        });
    }
    //endregion

    //region Shading
    private static int applyBrightness(int color, double brightness) {
        int r = (int) Math.min(255, ((color >> 16) & 255) * brightness);
        int g = (int) Math.min(255, ((color >> 8) & 255) * brightness);
        int b = (int) Math.min(255, (color & 255) * brightness);
        return (r << 16) | (g << 8) | b;
    }
    private static int shadeTraceHit(RenderFrame renderFrame, TraceHit hit, double lightDistance, PlaneColor planeFn) {
        if (!hit.hit) return ceilingBaseColor;
        if (hit.isPlane) {
            boolean floor = hit.type == -1;
            int color = floor
                    ? planeFn.at(renderFrame.floorTexture, hit.x, hit.y, floorBaseColor)
                    : planeFn.at(renderFrame.ceilingTexture, hit.x, hit.y, ceilingBaseColor);
            if (floor && renderFrame.hasFloors()) color = ColorMath.tintStairs(color, hit.x, hit.y, hit.map);
            return applyBrightness(color, Math.clamp(1.0 - hit.distance / lightDistance, 0.05, 1.0));
        }
        boolean finish = hit.type == 2;
        int color = sampleWallTexture(finish ? renderFrame.finishTexture : renderFrame.wallTexture, hit);
        double brightness = Math.clamp(1.0 - hit.distance / lightDistance, 0.03, 1.0);
        if (hit.side == 1) brightness *= 0.85;
        return applyBrightness(color, brightness);
    }
    private int shadeTraceHit(TraceHit hit, double lightDistance) { return shadeTraceHit(fr, hit, lightDistance, (texture, worldX, worldY, baseColor) -> surfaceColor(texture, worldX, worldY, baseColor, cfgQuality)); }
    private static double wallBrightness(double dist, double lightDistance, int side) {
        double b = Math.clamp(1.0 - dist / lightDistance, 0.03, 1.0);
        return side == 1 ? b * 0.85 : b;
    }
    //endregion

    //region Textures
    @FunctionalInterface interface PlaneColor { int at(RuntimeTexture texture, double worldX, double worldY, int baseColor); }
    static int sampleWallTexture(RuntimeTexture texture, TraceHit hit) {
        return TextureSampling.sampleWallOr(texture, hit.wallU, hit.wallV, hit.type == 2 ? finishBaseColor : wallBaseColor);
    }
    private int surfaceColor(RuntimeTexture texture, double worldX, double worldY, int baseColor, int quality) {
        if (quality == 0) return baseColor;
        return TextureSampling.sampleOr(texture, worldX, worldY, baseColor);
    }
    //endregion

    //region Ray State
    //endregion

    //region GPU Acceleration
    static final class Gpu {
        private static final Gpu INSTANCE = new Gpu();
        private OpenClDevice device;
        private OpenClDevice.Buffer maps, meta, camX, out, wall, finish, floor, ceil;
        private int[] wallSrc, finishSrc, floorSrc, ceilSrc;
        private final GpuSceneCache<Scene> sceneCache = new GpuSceneCache<>();

        private Gpu() {}
        static boolean tryRender(RenderFrame renderFrame) {
            synchronized (GpuRuntime.LOCK) { return INSTANCE.tryRenderLocked(renderFrame); }
        }
        private boolean tryRenderLocked(RenderFrame renderFrame) {
            if (GpuRuntime.healthFor(ID) != GpuRuntime.Health.READY) return false;
            try {
                if (device == null) device = GpuRuntime.open(DDAEngine.class, "dda_render");
                render(renderFrame);
                return true;
            }
            catch (RuntimeException | Error exception) {
                if (device != null) {
                    try { device.close(); } catch (RuntimeException ignored) { }
                    device = null;
                }
                GpuRuntime.reportFailure(ID, String.valueOf(exception));
                return false;
            }
        }
        private void render(RenderFrame renderFrame) {
            final int width = renderFrame.renderWidth, height = renderFrame.renderHeight;
            if (width <= 0 || height <= 0) return;
            if (renderFrame.renderPixels == null || renderFrame.renderPixels.length < width * height) throw new IllegalStateException("render buffer too small");
            if (renderFrame.cameraXCache == null || renderFrame.cameraXCache.length < width) throw new IllegalStateException("camera cache too small");

            Scene scene = sceneCache.get(renderFrame);
            boolean uploadScene = scene == null;
            if (uploadScene) {
                scene = Scene.of(renderFrame);
                sceneCache.store(renderFrame, scene);
            }
            OpenClDevice.Buffer before = maps;
            maps = ensure(maps, scene.maps.length, OpenClDevice.Kind.INT);
            uploadScene |= maps != before;
            before = meta;
            meta = ensure(meta, scene.meta.length, OpenClDevice.Kind.INT);
            uploadScene |= meta != before;
            camX = ensure(camX, width, OpenClDevice.Kind.FLOAT);
            out = ensureOutput(out, (long) width * height);

            if (uploadScene) {
                device.upload(maps, scene.maps, scene.maps.length);
                device.upload(meta, scene.meta, scene.meta.length);
            }
            device.upload(camX, renderFrame.cameraXCache, width);

            before = wall;
            wall = ensure(wall, renderFrame.wallTexture.pixels().length, OpenClDevice.Kind.INT);
            if (wall != before || renderFrame.wallTexture.pixels() != wallSrc) { wallSrc = renderFrame.wallTexture.pixels(); device.upload(wall, wallSrc, wallSrc.length); }
            before = finish;
            finish = ensure(finish, renderFrame.finishTexture.pixels().length, OpenClDevice.Kind.INT);
            if (finish != before || renderFrame.finishTexture.pixels() != finishSrc) { finishSrc = renderFrame.finishTexture.pixels(); device.upload(finish, finishSrc, finishSrc.length); }
            before = floor;
            floor = ensure(floor, renderFrame.floorTexture.pixels().length, OpenClDevice.Kind.INT);
            if (floor != before || renderFrame.floorTexture.pixels() != floorSrc) { floorSrc = renderFrame.floorTexture.pixels(); device.upload(floor, floorSrc, floorSrc.length); }
            before = ceil;
            ceil = ensure(ceil, renderFrame.ceilingTexture.pixels().length, OpenClDevice.Kind.INT);
            if (ceil != before || renderFrame.ceilingTexture.pixels() != ceilSrc) { ceilSrc = renderFrame.ceilingTexture.pixels(); device.upload(ceil, ceilSrc, ceilSrc.length); }

            OpenClDevice.Buffer[] inputs = {maps, meta, wall, finish, floor, ceil, camX};
            device.dispatch(width, height, inputs, out, ipValues(renderFrame, scene, width, height), cameraParams(renderFrame, width, height));
            device.download(out, renderFrame.renderPixels, width * height);
        }
        private OpenClDevice.Buffer ensure(OpenClDevice.Buffer current, long elements, OpenClDevice.Kind kind) {
            long size = Math.max(1L, elements);
            if (current != null && current.elements() == size && current.kind() == kind) return current;
            if (current != null) device.release(current);
            return device.buffer(elements, kind);
        }
        private OpenClDevice.Buffer ensureOutput(OpenClDevice.Buffer current, long elements) {
            long size = Math.max(1L, elements);
            if (current != null && current.elements() == size && current.kind() == OpenClDevice.Kind.INT) return current;
            if (current != null) device.release(current);
            return device.outputBuffer(size);
        }

        static int[] ipValues(RenderFrame renderFrame, Scene scene, int width, int height) {
            return new int[]{
                    width, height, renderFrame.quality, scene.floors, scene.tinted ? 1 : 0,
                    renderFrame.wallTexture.width(), renderFrame.wallTexture.height(),
                    renderFrame.finishTexture.width(), renderFrame.finishTexture.height(),
                    renderFrame.floorTexture.width(), renderFrame.floorTexture.height(),
                    renderFrame.ceilingTexture.width(), renderFrame.ceilingTexture.height()
            };
        }
        static double[] cameraParams(RenderFrame renderFrame, int width, int height) {
            double dirX = Math.cos(renderFrame.cameraAngle), dirY = Math.sin(renderFrame.cameraAngle);
            double planeLength = Fov.tanHalf();
            double focal = width / (2.0 * planeLength);
            double halfHeight = height / 2.0;
            double pitchSin = Math.sin(renderFrame.cameraPitch), pitchCos = Math.cos(renderFrame.cameraPitch);
            double lightDistance = 2.0;
            return new double[]{
                    renderFrame.playerX, renderFrame.playerY, renderFrame.cameraHeight,
                    dirX, dirY, planeLength,
                    pitchSin, pitchCos, halfHeight, focal, lightDistance
            };
        }
        static final class Scene {
            int[] maps, meta;
            int floors;
            boolean tinted;

            static Scene of(RenderFrame renderFrame) {
                int floors = renderFrame.map3D == null ? 0 : renderFrame.map3D.length;
                int layerCount = 1 + floors;

                java.util.List<int[][]> layerMaps = new java.util.ArrayList<>(layerCount);
                layerMaps.add(renderFrame.map);
                for (int f = 0; f < floors; f++) layerMaps.add(renderFrame.map3D[f]);

                int cells = 0;
                for (int l = 0; l < layerCount; l++) {
                    int[][] m = layerMaps.get(l);
                    cells += m.length == 0 ? 0 : m.length * m[0].length;
                }

                Scene scene = new Scene();
                scene.floors = floors;
                scene.tinted = renderFrame.map3D != null && renderFrame.map3D.length > 1;
                scene.maps = new int[cells];
                scene.meta = new int[3 * layerCount];

                int offset = 0;
                for (int l = 0; l < layerCount; l++) {
                    int[][] m = layerMaps.get(l);
                    int h = m.length, w = h == 0 ? 0 : m[0].length;
                    scene.meta[3 * l] = offset;
                    scene.meta[3 * l + 1] = w;
                    scene.meta[3 * l + 2] = h;
                    for (int y = 0; y < h; y++) System.arraycopy(m[y], 0, scene.maps, offset + y * w, w);
                    offset += w * h;
                }
                return scene;
            }
        }
    }
    //endregion
}