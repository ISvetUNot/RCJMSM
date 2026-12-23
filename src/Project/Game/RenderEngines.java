package Project.Game;

import Project.Engines.DDAEngine;
import Project.Engines.RayTracingEngine;
import java.util.List;

public final class RenderEngines {
    //region Variables
    public static volatile int renderEngineQuality = 1;
    public static final int QUALITY_AUTO = 3;
    private static final RenderEngine DDA = new DDAEngine();
    private static final RenderEngine RAY_TRACING = new RayTracingEngine();
    private static final List<RenderEngine> ENGINES = List.of(DDA, RAY_TRACING);
    //endregion

    //region Constructors
    private RenderEngines() {}
    //endregion

    //region Engine Lookup
    public static List<RenderEngine> all() {
        return ENGINES;
    }
    public static RenderEngine find(String id) {
        return "raytracing".equalsIgnoreCase(id) ? RAY_TRACING : DDA;
    }
    public static int indexOf(String id) {
        return "raytracing".equalsIgnoreCase(id) ? 1 : 0;
    }
    public static String idAt(int index) {
        return index == 1 ? RAY_TRACING.id() : DDA.id();
    }
    public static String[] names() {
        return new String[]{DDA.displayName(), RAY_TRACING.displayName()};
    }
    public static String[] hintKeys() {
        return new String[]{DDA.hintKey(), RAY_TRACING.hintKey()};
    }
    public static String[] qualityHintKeys() { return new String[]{DDA.qualityHintKey(), RAY_TRACING.qualityHintKey()}; }
    //endregion
}