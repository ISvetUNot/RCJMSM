package Project.Game;

public interface RenderEngine {
    //region Engine Identity
    String id();
    String displayName();
    //endregion

    //region Hints
    default String hintKey() { return null; }
    default String qualityHintKey() { return null; }
    //endregion

    //region Rendering
    default void prepare(RenderFrame frame) {}
    void render(RenderFrame frame);

    default float[] spriteLight(double distance) {
        float v = (float) Math.clamp(1.0 - distance / 2.0, 0.05, 1.0);
        return new float[]{v, v, v};
    }
    //endregion
}