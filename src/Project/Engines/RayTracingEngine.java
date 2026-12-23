package Project.Engines;

import Project.Game.*;
import Project.Helpers.*;
import java.awt.*;
import java.util.function.IntConsumer;
import Project.Gpu.*;
import java.util.Arrays;

public final class RayTracingEngine implements RenderEngine {
    //region Variables
    //region Engine Identity
    private static final String ID = "raytracing";
    //endregion
    //region Render Config
    private static volatile int cfgQuality = 1, cfgOutW = 960, cfgOutH = 540;
    //endregion
    //region Frame State
    private RenderFrame fr;
    //endregion
    //region Wall Palette
    private static final int wallBaseColor = 0xECD485;
    private static final int ceilingBaseColor = 0x816E1E;
    private static final int floorBaseColor = 0xD3AF63;
    private static final int finishBaseColor = 0x33FF66;
    //endregion
    //region Trace Limits
    private static final int MAX_PRIMARY_STEPS = 6000;
    private static final int[] REFLECTION_STEPS = {6, 16, 48};
    private static final int[] REFLECTION_DEPTH = {1, 1, 2};
    //endregion
    //region Lighting
    private static final double[] AMBIENT_LIGHT = {0.10, 0.115, 0.17};
    private static final double[] FILL_LIGHT = {0.30, 0.28, 0.25};
    private static final double FILL_DIR_X = 0.46, FILL_DIR_Y = 0.36, FILL_DIR_Z = 0.85;
    private static final double[] FLASH_LIGHT = {1.0, 0.88, 0.70};
    private static final double FLASH_STRENGTH = 0.95;
    private static final double FLASH_RANGE = 3.0;
    private static final double FLASH_RANGE_SQ_INV = 1.0 / (FLASH_RANGE * FLASH_RANGE);

    @Override public float[] spriteLight(double distance) {
        double att = 1.0 / (1.0 + distance * distance * FLASH_RANGE_SQ_INV);
        double flash = FLASH_STRENGTH * att * 0.8;
        float[] light = new float[3];
        for (int c = 0; c < 3; c++) {
            light[c] = (float) Math.clamp(AMBIENT_LIGHT[c] + FILL_LIGHT[c] * 0.8 + FLASH_LIGHT[c] * flash, 0.05, 1.0);
        }
        return light;
    }
    private static final double glossiness = .75;
    //endregion
    //region Tone Mapping
    private static final int TONE_STEPS = 2048;
    private static final double TONE_MAX = 3.0;
    private static final double[] TONE_LUT = buildToneLut();
    //endregion
    //region SDF Settings
    private static final int SDF_SUB = 8, SDF_WINDOW = 4, SDF_TILE = 256;
    private static final SdfCache sdfCache = new SdfCache();
    //endregion
    //endregion

    //region Engine Identity
    @Override public String id() { return ID; }
    @Override public String displayName() { return "Ray Tracing"; }
    @Override public String hintKey() { return "Lighting and reflections. Slower."; }
    @Override public String qualityHintKey() { return "Reflection reach 6 / 16 / 48 steps. High adds a second bounce."; }
    //endregion

    //region Render Pipeline
    private static void syncConfig(RenderFrame renderFrame) {
        cfgQuality = renderFrame.quality;
        cfgOutW = renderFrame.outputWidth;
        cfgOutH = renderFrame.outputHeight;
    }
    @Override public void prepare(RenderFrame frame) { prepareSdfFields(frame); }
    @Override public void render(RenderFrame frame) {
        fr = frame;
        syncConfig(frame);
        if (GpuRuntime.isEnabled() && Gpu.tryRender(frame)) {
            copyRenderBuffer(frame);
            return;
        }
        renderRayTracing();
    }
    private void renderRayTracing() {
        final int width = fr.renderWidth, height = fr.renderHeight;
        final int quality = Math.clamp(cfgQuality, 0, 2);
        final int reflectionSteps = REFLECTION_STEPS[quality];
        final int reflectionDepth = REFLECTION_DEPTH[quality];
        final int[] rtPixels = fr.renderPixels;
        final double tanHalfFov = Fov.tanHalf();
        final double verticalTan = tanHalfFov / ((double) width / height);
        final double dirX = Math.cos(fr.cameraAngle), dirY = Math.sin(fr.cameraAngle);
        final double cp = Math.cos(fr.cameraPitch), sp = Math.sin(fr.cameraPitch);
        prepareSdfFields(fr);

        fr.parallelRange(height, y -> {
            TraceHit primary = new TraceHit();
            TraceHit[] reflectionScratch = {new TraceHit(), new TraceHit()};
            for (int x = 0; x < width; x++) {
                double sx = ((x + 0.5) / width * 2.0 - 1.0) * tanHalfFov;
                double sy = (1.0 - (y + 0.5) / height * 2.0) * verticalTan;
                double rx = dirX * cp + (-dirY) * sx + (-dirX * sp) * sy;
                double ry = dirY * cp + dirX * sx + (-dirY * sp) * sy;
                double rz = sp + cp * sy;
                double inv = 1.0 / Math.sqrt(rx * rx + ry * ry + rz * rz);
                rx *= inv; ry *= inv; rz *= inv;
                TraceHit hit = TraceHit.cast(fr.playerX, fr.playerY, fr.cameraHeight, rx, ry, rz, fr.map, primary, MAX_PRIMARY_STEPS);
                if (!hit.hit) { rtPixels[y * width + x] = ceilingBaseColor; continue; }
                rtPixels[y * width + x] = shadeSurface(hit, -hit.dirX, -hit.dirY, -hit.dirZ + 0.18, 0, reflectionDepth, reflectionSteps, reflectionScratch);
            }
        });
        copyRenderBuffer(fr);
    }
    private static void copyRenderBuffer(RenderFrame renderFrame) {
        renderFrame.copyToOutput();
    }
    //endregion

    //region Ray Tracing
    private static double wallOcclusion(double z, double height) {
        double ao = 1.0 - 0.45 * (1.0 - smooth(z / 0.22));
        ao *= 1.0 - 0.25 * (1.0 - smooth((height - z) / 0.14));
        return ao;
    }
    private static double planeOcclusion(SDFField field, double x, double y) {
        double d = field.sample(false, x, y);
        if (field.hasFinish) d = Math.min(d, field.finishAt(x, y));
        final double nearReach = 0.30, nearStrength = 0.6;
        final double farReach = 0.90, farStrength = 0.2;
        double ao = 1.0 - nearStrength * (1.0 - smooth(d / nearReach));
        ao *= 1.0 - farStrength * (1.0 - smooth(d / farReach));
        return ao;
    }
    private int shadeSurface(TraceHit hit, double lx, double ly, double lz, double pathBefore, int depth, int steps, TraceHit[] scratch) {
        if (!hit.hit) return ceilingBaseColor;
        double llen = Math.sqrt(lx * lx + ly * ly + lz * lz);
        if (llen > 1e-9) { lx /= llen; ly /= llen; lz /= llen; }

        int base;
        double nx, ny, nz, ao, specStrength, reflectivity;
        int shininess;
        boolean emissive = false;
        if (hit.isPlane) {
            boolean floor = hit.type == -1;
            base = TextureSampling.sampleOr(floor ? fr.floorTexture : fr.ceilingTexture, hit.x, hit.y, floor ? floorBaseColor : ceilingBaseColor);
            if (floor && fr.hasFloors()) base = ColorMath.tintStairs(base, hit.x, hit.y, hit.map);
            nx = 0; ny = 0; nz = floor ? 1 : -1;
            ao = planeOcclusion(sdfFieldFor(hit.map), hit.x, hit.y);
            shininess = floor ? 30 : 16;
            specStrength = floor ? 0.16 : 0.10;
            reflectivity = floor ? 0.12 : 0.06;
        }
        else {
            boolean finish = hit.type == 2;
            base = sampleWallTexture(finish ? fr.finishTexture : fr.wallTexture, hit);
            nx = hit.side == 0 ? (hit.dirX > 0 ? -1 : 1) : 0;
            ny = hit.side == 1 ? (hit.dirY > 0 ? -1 : 1) : 0;
            nz = 0;
            emissive = finish;
            ao = finish ? 1.0 : wallOcclusion(hit.z, RenderFrame.wallHeightForType(hit.type));
            shininess = 24;
            specStrength = 0.10;
            reflectivity = finish ? 0.08 : 0.24;
        }

        double dist = pathBefore + hit.distance;
        double att = 1.0 / (1.0 + dist * dist * FLASH_RANGE_SQ_INV);
        double ndl = Math.max(0, nx * lx + ny * ly + nz * lz);
        double ndf = Math.max(0, nx * FILL_DIR_X + ny * FILL_DIR_Y + nz * FILL_DIR_Z);
        double flash = FLASH_STRENGTH * att * ndl;

        double glint = 0;
        if (ndl > 0) {
            double hx = lx - hit.dirX, hy = ly - hit.dirY, hz = lz - hit.dirZ;
            double hlen = Math.sqrt(hx * hx + hy * hy + hz * hz);
            if (hlen > 1e-9) {
                glint = specStrength * att * glossiness * glintPow(Math.max(0, (nx * hx + ny * hy + nz * hz) / hlen), shininess);
            }
        }

        double fillMix = 0.6 + 0.4 * ao;
        double lightR = AMBIENT_LIGHT[0] * ao + FILL_LIGHT[0] * ndf * ao + FLASH_LIGHT[0] * flash * fillMix + FLASH_LIGHT[0] * glint;
        double lightG = AMBIENT_LIGHT[1] * ao + FILL_LIGHT[1] * ndf * ao + FLASH_LIGHT[1] * flash * fillMix + FLASH_LIGHT[1] * glint;
        double lightB = AMBIENT_LIGHT[2] * ao + FILL_LIGHT[2] * ndf * ao + FLASH_LIGHT[2] * flash * fillMix + FLASH_LIGHT[2] * glint;
        if (emissive) { lightR = Math.max(lightR, 0.7); lightG = Math.max(lightG, 0.7); lightB = Math.max(lightB, 0.7); }

        int br = (base >> 16) & 255, bg = (base >> 8) & 255, bb = base & 255;
        int lit = (toneToByte(br / 255.0 * lightR) << 16) | (toneToByte(bg / 255.0 * lightG) << 8) | toneToByte(bb / 255.0 * lightB);

        double level = (lightR + lightG + lightB) / 3.0;
        reflectivity *= glossiness * Math.clamp(level, 0.15, 1.0);
        if (depth <= 0 || reflectivity < 0.012) return lit;

        double dot = hit.dirX * nx + hit.dirY * ny + hit.dirZ * nz;
        double rrx = hit.dirX - 2.0 * dot * nx, rry = hit.dirY - 2.0 * dot * ny, rrz = hit.dirZ - 2.0 * dot * nz;
        double rlen = Math.sqrt(rrx * rrx + rry * rry + rrz * rrz);
        if (rlen < 1e-9) return lit;
        rrx /= rlen; rry /= rlen; rrz /= rlen;

        TraceHit reflected = scratch[depth - 1];
        TraceHit.cast(hit.x + nx * 0.004, hit.y + ny * 0.004, hit.z + nz * 0.004, rrx, rry, rrz, hit.map, reflected, steps);
        if (!reflected.hit) return lit;
        int reflectedColor = shadeSurface(reflected, -rrx, -rry, -rrz + 0.18, dist, depth - 1, steps, scratch);
        return mixColor(lit, reflectedColor, reflectivity);
    }
    //endregion


    //region Shading and Textures
    private static double smooth(double t) { t = Math.clamp(t, 0.0, 1.0); return t * t * (3.0 - 2.0 * t); }
    private static double glintPow(double x, int exp) {
        double x2 = x * x, x4 = x2 * x2, x8 = x4 * x4, x16 = x8 * x8;
        if (exp == 16) return x16;
        if (exp == 24) return x16 * x8;
        return x16 * x8 * x4 * x2;
    }
    private static int mixColor(int a, int b, double amount) {
        amount = Math.clamp(amount, 0, 1);
        int ar = (a >> 16) & 255, ag = (a >> 8) & 255, ab = a & 255;
        int br = (b >> 16) & 255, bg = (b >> 8) & 255, bb = b & 255;
        return ((int) (ar * (1 - amount) + br * amount) << 16) | ((int) (ag * (1 - amount) + bg * amount) << 8) | (int) (ab * (1 - amount) + bb * amount);
    }
    private static int sampleWallTexture(RuntimeTexture texture, TraceHit hit) {
        return TextureSampling.sampleWallOr(texture, hit.wallU, hit.wallV, hit.type == 2 ? finishBaseColor : wallBaseColor);
    }
    //endregion

    //region Tone Mapping
    private static double toneCurve(double v) { return v <= 0.7 ? v : 0.7 + 0.3 * (1.0 - Math.exp(-(v - 0.7) / 0.3)); }
    private static double[] buildToneLut() {
        double[] lut = new double[TONE_STEPS + 1];
        for (int i = 0; i <= TONE_STEPS; i++) lut[i] = toneCurve(i * TONE_MAX / TONE_STEPS);
        return lut;
    }
    private static int toneToByte(double light) {
        if (!(light > 0)) return 0;
        if (light >= TONE_MAX) return 255;
        return (int) (TONE_LUT[(int) (light * TONE_STEPS / TONE_MAX)] * 255.0 + 0.5);
    }
    //endregion

    //region SDF Fields
    private static void prepareSdfFields(RenderFrame renderFrame) {
        if (renderFrame.map3D != null) for (int[][] floor : renderFrame.map3D) sdfFieldFor(floor);
        else sdfFieldFor(renderFrame.map);
    }
    private static SDFField sdfFieldFor(int[][] m) {
        return sdfCache.fieldFor(m);
    }
    public static final class SdfCache {
        static final long BUDGET_BYTES = 256L << 20;
        static final int MAX_FIELDS = 32;
        final java.util.concurrent.ConcurrentHashMap<int[][], SDFField> fields = new java.util.concurrent.ConcurrentHashMap<>();
        private long bytes;
        SDFField fieldFor(int[][] m) {
            SDFField field = fields.get(m);
            if (field != null) return field;
            synchronized (this) {
                field = fields.get(m);
                if (field == null) {
                    if (fields.size() > MAX_FIELDS) clear();
                    field = new SDFField(this, m);
                    fields.put(m, field);
                }
                return field;
            }
        }
        synchronized void clear() {
            for (SDFField sdfField : fields.values()) sdfField.dropTiles();
            fields.clear();
            bytes = 0;
        }
        synchronized void charge(long extraBytes) {
            bytes += extraBytes;
            if (bytes > BUDGET_BYTES) {
                for (SDFField sdfField : fields.values()) sdfField.dropTiles();
                bytes = 0;
            }
        }
    }
    static final class SDFField {
        private final SdfCache owner;
        private final int[][] m;
        private final int mw, mh;
        final int cols, rows, tilesX, tilesY;
        final boolean hasFinish;
        private final java.util.concurrent.atomic.AtomicReferenceArray<double[]> wallTiles, finishTiles;
        SDFField(SdfCache owner, int[][] m) {
            this.owner = owner;
            this.m = m;
            mh = m.length;
            mw = m[0].length;
            cols = mw * SDF_SUB + 1;
            rows = mh * SDF_SUB + 1;
            tilesX = (cols + SDF_TILE - 1) / SDF_TILE;
            tilesY = (rows + SDF_TILE - 1) / SDF_TILE;
            wallTiles = new java.util.concurrent.atomic.AtomicReferenceArray<>(tilesX * tilesY);
            finishTiles = new java.util.concurrent.atomic.AtomicReferenceArray<>(tilesX * tilesY);
            boolean finish = false;
            for (int y = 0; y < mh; y++)
                for (int x = 0; x < mw; x++) {
                    int t = m[y][x];
                    if (t == 2) finish = true;
                }
            hasFinish = finish;
        }
        double finishAt(double x, double y) { return hasFinish ? sample(true, x, y) : 0.0; }
        double value(boolean finish, int i, int j) {
            int tx = i / SDF_TILE, ty = j / SDF_TILE;
            int index = ty * tilesX + tx;
            double[] tile = (finish ? finishTiles : wallTiles).get(index);
            if (tile == null) tile = buildTile(finish, tx, ty);
            return tile[(j - ty * SDF_TILE) * SDF_TILE + (i - tx * SDF_TILE)];
        }
        void dropTiles() {
            for (int k = 0; k < tilesX * tilesY; k++) {
                wallTiles.set(k, null);
                finishTiles.set(k, null);
            }
        }
        private double sample(boolean finish, double x, double y) {
            double gx = Math.clamp(x * SDF_SUB, 0, cols - 1.000001), gy = Math.clamp(y * SDF_SUB, 0, rows - 1.000001);
            int i0 = (int) gx, j0 = (int) gy;
            int i1 = Math.min(i0 + 1, cols - 1), j1 = Math.min(j0 + 1, rows - 1);
            double fx = gx - i0, fy = gy - j0;
            double a = value(finish, i0, j0), b = value(finish, i1, j0), c = value(finish, i0, j1), d = value(finish, i1, j1);
            return (a * (1 - fx) + b * fx) * (1 - fy) + (c * (1 - fx) + d * fx) * fy;
        }
        private double[] buildTile(boolean finish, int tx, int ty) {
            java.util.concurrent.atomic.AtomicReferenceArray<double[]> tiles = finish ? finishTiles : wallTiles;
            int index = ty * tilesX + tx;
            synchronized (owner) {
                double[] tile = tiles.get(index);
                if (tile != null) return tile;
                tile = computeTile(finish, tx * SDF_TILE, ty * SDF_TILE);
                tiles.set(index, tile);
                owner.charge(8L * tile.length);
                return tile;
            }
        }
        private boolean isSolid(boolean finish, int y, int x) {
            int t = m[y][x];
            return finish ? t == 2 : t == 1;
        }
        private double[] computeTile(boolean finish, int i0, int j0) {
            final double none = Double.POSITIVE_INFINITY;
            final int iEnd = Math.min(cols, i0 + SDF_TILE), jEnd = Math.min(rows, j0 + SDF_TILE);
            final int yLo = Math.max(0, (int) Math.floor(j0 / (double) SDF_SUB) - SDF_WINDOW);
            final int yHi = Math.min(mh - 1, (int) Math.floor((jEnd - 1) / (double) SDF_SUB) + SDF_WINDOW);
            final int width = iEnd - i0;
            double[] gaps = new double[(yHi - yLo + 1) * width];
            for (int i = i0; i < iEnd; i++) {
                double px = i / (double) SDF_SUB;
                int cx = (int) Math.floor(px);
                int x0 = Math.max(0, cx - SDF_WINDOW), x1 = Math.min(mw - 1, cx + SDF_WINDOW);
                for (int yy = yLo; yy <= yHi; yy++) {
                    double best = none;
                    for (int xx = x0; xx <= x1; xx++) {
                        if (!isSolid(finish, yy, xx)) continue;
                        double dx = Math.max(Math.max(xx - px, px - (xx + 1)), 0);
                        double sq = dx * dx;
                        if (sq < best) best = sq;
                    }
                    gaps[(yy - yLo) * width + (i - i0)] = best;
                }
            }
            double[] tile = new double[SDF_TILE * SDF_TILE];
            for (int j = j0; j < jEnd; j++) {
                double py = j / (double) SDF_SUB;
                int cy = (int) Math.floor(py);
                int y0 = Math.max(0, cy - SDF_WINDOW), y1 = Math.min(mh - 1, cy + SDF_WINDOW);
                for (int i = i0; i < iEnd; i++) {
                    double best = none;
                    for (int yy = y0; yy <= y1; yy++) {
                        double gap = gaps[(yy - yLo) * width + (i - i0)];
                        if (gap == none) continue;
                        double dy = Math.max(Math.max(yy - py, py - (yy + 1)), 0);
                        double sq = dy * dy + gap;
                        if (sq < best) best = sq;
                    }
                    tile[(j - j0) * SDF_TILE + (i - i0)] = best == none ? SDF_WINDOW : Math.sqrt(best);
                }
            }
            return tile;
        }
    }
    //endregion

    //region GPU Backend
    private static final class Gpu {
        static final long SDF_BUDGET_BYTES = 1024L << 20;
        private static final OpenClDevice.Kind INT = OpenClDevice.Kind.INT, FLOAT = OpenClDevice.Kind.FLOAT;

        private static final Gpu INSTANCE = new Gpu();
        private OpenClDevice device;
        private Object[] sdfKey;
        private boolean lutUploaded;
        private OpenClDevice.Buffer bMaps, bMeta, bWall, bFinish, bFloor, bCeil;
        private OpenClDevice.Buffer bSdfW, bSdfF, bSm, bLut, bOut;
        private int[] wallSrc, finishSrc, floorSrc, ceilSrc;
        private final GpuSceneCache<Scene> sceneCache = new GpuSceneCache<>();

        private Gpu() {}

        static boolean tryRender(RenderFrame renderFrame) {
            synchronized (GpuRuntime.LOCK) { return INSTANCE.tryRenderLocked(renderFrame); }
        }

        private boolean tryRenderLocked(RenderFrame renderFrame) {
            if (GpuRuntime.healthFor(ID) != GpuRuntime.Health.READY) return false;
            try {
                if (device == null) device = GpuRuntime.open(RayTracingEngine.class, "rt_render");
                render(renderFrame);
                return true;
            }
            catch (RuntimeException | Error exception) {
                closeDevice();
                GpuRuntime.reportFailure(ID, String.valueOf(exception));
                return false;
            }
        }

        private void closeDevice() {
            if (device != null) {
                try { device.close(); }
                catch (RuntimeException ignored) { }
            }
            device = null;
            bMaps = bMeta = bWall = bFinish = bFloor = bCeil = null;
            bSdfW = bSdfF = bSm = bLut = bOut = null;
            sdfKey = null;
            lutUploaded = false;
            wallSrc = finishSrc = floorSrc = ceilSrc = null;
        }

        private void render(RenderFrame renderFrame) {
            final int width = renderFrame.renderWidth, height = renderFrame.renderHeight;
            if (width <= 0 || height <= 0) return;
            if (renderFrame.renderPixels == null || renderFrame.renderPixels.length < width * height) throw new IllegalStateException("render buffer too small");
            validateTextureBacking("wall", renderFrame.wallTexture);
            validateTextureBacking("finish", renderFrame.finishTexture);
            validateTextureBacking("floor", renderFrame.floorTexture);
            validateTextureBacking("ceiling", renderFrame.ceilingTexture);

            prepareSdfFields(renderFrame);

            Scene scene = sceneCache.get(renderFrame);
            boolean uploadScene = scene == null;
            if (uploadScene) {
                scene = Scene.of(renderFrame);
                sceneCache.store(renderFrame, scene);
            }
            int layers = 1 + scene.floors;
            SDFField[] fields = new SDFField[layers];
            for (int l = 0; l < layers; l++) fields[l] = sdfFieldFor(layerMap(renderFrame, l));
            uploadSdf(fields);

            int[] ip = ipValues(renderFrame, scene, width, height);
            double[] dp = dpValues(renderFrame, width, height);

            OpenClDevice.Buffer before = bMaps;
            bMaps = ensure(bMaps, scene.maps.length, INT);
            uploadScene |= bMaps != before;
            before = bMeta;
            bMeta = ensure(bMeta, scene.meta.length, INT);
            uploadScene |= bMeta != before;
            bWall = ensure(bWall, renderFrame.wallTexture.pixels().length, INT);
            bFinish = ensure(bFinish, renderFrame.finishTexture.pixels().length, INT);
            bFloor = ensure(bFloor, renderFrame.floorTexture.pixels().length, INT);
            bCeil = ensure(bCeil, renderFrame.ceilingTexture.pixels().length, INT);
            if (bOut == null || bOut.elements() != Math.max(1L, (long) width * height)) {
                if (bOut != null) device.release(bOut);
                bOut = device.outputBuffer((long) width * height);
            }
            if (!lutUploaded) {
                bLut = ensure(bLut, TONE_LUT.length, FLOAT);
                device.upload(bLut, TONE_LUT, TONE_LUT.length);
                lutUploaded = true;
            }

            if (uploadScene) {
                device.upload(bMaps, scene.maps, scene.maps.length);
                device.upload(bMeta, scene.meta, scene.meta.length);
            }
            if (renderFrame.wallTexture.pixels() != wallSrc) {
                wallSrc = renderFrame.wallTexture.pixels();
                device.upload(bWall, wallSrc, wallSrc.length);
            }
            if (renderFrame.finishTexture.pixels() != finishSrc) {
                finishSrc = renderFrame.finishTexture.pixels();
                device.upload(bFinish, finishSrc, finishSrc.length);
            }
            if (renderFrame.floorTexture.pixels() != floorSrc) {
                floorSrc = renderFrame.floorTexture.pixels();
                device.upload(bFloor, floorSrc, floorSrc.length);
            }
            if (renderFrame.ceilingTexture.pixels() != ceilSrc) {
                ceilSrc = renderFrame.ceilingTexture.pixels();
                device.upload(bCeil, ceilSrc, ceilSrc.length);
            }
            OpenClDevice.Buffer[] inputs = {bMaps, bMeta, bWall, bFinish, bFloor, bCeil, bSdfW, bSdfF, bSm, bLut};
            device.dispatch(width, height, inputs, bOut, ip, dp);
            device.download(bOut, renderFrame.renderPixels, width * height);
        }

        private static void validateTextureBacking(String name, RuntimeTexture texture) {
            if (texture == null || texture.pixels() == null) throw new IllegalStateException(name + " texture is null");
            long expected = (long) texture.width() * texture.height();
            if (texture.width() < 0 || texture.height() < 0 || expected != texture.pixels().length)
                throw new IllegalStateException(name + " texture backing mismatch: " + texture.width() + "x" + texture.height()
                        + " requires " + expected + " pixels, actual " + texture.pixels().length);
        }
        private OpenClDevice.Buffer ensure(OpenClDevice.Buffer current, long elements, OpenClDevice.Kind kind) {
            long count = Math.max(1L, elements);
            if (current != null && current.elements() == count && current.kind() == kind) return current;
            if (current != null) device.release(current);
            return device.buffer(count, kind);
        }

        private static int REFLECTION_STEPS_OF(int q) { return REFLECTION_STEPS[q]; }
        private static int REFLECTION_DEPTH_OF(int q) { return REFLECTION_DEPTH[q]; }

        static Sdf buildSdf(SDFField[] fields) {
            long total = 0;
            for (SDFField sdfField : fields) total += (long) sdfField.cols * sdfField.rows;
            if (2L * 8L * total > SDF_BUDGET_BYTES) {
                throw new IllegalStateException("maze too large for the GPU ray tracer (" + (16L * total >> 20) + " MB of distance fields)");
            }
            double[] wall = new double[(int) total];
            double[] finish = new double[(int) total];
            int[] sm = new int[4 * fields.length];
            int offset = 0;
            for (int l = 0; l < fields.length; l++) {
                SDFField sdfField = fields[l];
                sm[4 * l] = offset;
                sm[4 * l + 1] = sdfField.cols;
                sm[4 * l + 2] = sdfField.rows;
                sm[4 * l + 3] = sdfField.hasFinish ? 1 : 0;
                for (int j = 0; j < sdfField.rows; j++)
                    for (int i = 0; i < sdfField.cols; i++) {
                        wall[offset + j * sdfField.cols + i] = sdfField.value(false, i, j);
                        if (sdfField.hasFinish) finish[offset + j * sdfField.cols + i] = sdfField.value(true, i, j);
                    }
                offset += sdfField.cols * sdfField.rows;
            }
            return new Sdf(wall, finish, sm);
        }

        private void uploadSdf(SDFField[] fields) {
            if (sdfKey != null && Arrays.equals(sdfKey, fields)) return;
            Sdf sdf = buildSdf(fields);
            bSdfW = ensure(bSdfW, sdf.wall.length, FLOAT);
            bSdfF = ensure(bSdfF, sdf.finish.length, FLOAT);
            bSm = ensure(bSm, sdf.sm.length, INT);
            device.upload(bSdfW, sdf.wall, sdf.wall.length);
            device.upload(bSdfF, sdf.finish, sdf.finish.length);
            device.upload(bSm, sdf.sm, sdf.sm.length);
            sdfKey = fields.clone();
        }
        private static int[][] layerMap(RenderFrame renderFrame, int l) { return l == 0 ? renderFrame.map : renderFrame.map3D[l - 1]; }
        private static int[] ipValues(RenderFrame renderFrame, Scene scene, int width, int height) {
            int q = Math.clamp(renderFrame.quality, 0, 2);
            return new int[]{
                    width, height, REFLECTION_STEPS_OF(q), REFLECTION_DEPTH_OF(q), scene.floors, scene.tinted ? 1 : 0,
                    renderFrame.wallTexture.width(), renderFrame.wallTexture.height(),
                    renderFrame.finishTexture.width(), renderFrame.finishTexture.height(),
                    renderFrame.floorTexture.width(), renderFrame.floorTexture.height(),
                    renderFrame.ceilingTexture.width(), renderFrame.ceilingTexture.height()
            };
        }

        private static double[] dpValues(RenderFrame renderFrame, int width, int height) {
            double tanHalfFov = Fov.tanHalf();
            double verticalTan = tanHalfFov / ((double) width / height);
            return new double[]{renderFrame.playerX, renderFrame.playerY, renderFrame.cameraHeight,
                    Math.cos(renderFrame.cameraAngle), Math.sin(renderFrame.cameraAngle),
                    Math.cos(renderFrame.cameraPitch), Math.sin(renderFrame.cameraPitch), tanHalfFov, verticalTan};
        }
        record Sdf(double[] wall, double[] finish, int[] sm) { }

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