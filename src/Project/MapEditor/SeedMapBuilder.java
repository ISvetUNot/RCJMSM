package Project.MapEditor;
import Project.Helpers.*;

import java.util.ArrayList;
import java.util.List;

public final class SeedMapBuilder {
    //region Constructors
    private SeedMapBuilder() {}
    //endregion

    //region Building
    public static Result build(Options options) {
        String seed = SeedUtil.normalize(options.seed());
        if (seed.isEmpty()) seed = SeedUtil.randomSeed();
        long seedNumber = SeedUtil.toLong(seed);

        MazeGenerator.FinishMode finish = MazeGenerator.FinishMode.values()[Math.clamp(options.finishMode(), 0, MazeGenerator.FinishMode.values().length - 1)];

        List<int[][]> floors = new ArrayList<>();
        if (options.floors() > 1) {
            MazeGenerator3D generator = new MazeGenerator3D(options.width(), options.height(), options.floors(), seedNumber);
            int[][][] generated = generator.generate(finish);
            for (int f = 0; f < generated.length; f++) {
                floors.add(generated[f]);
            }
        } else {
            MazeGenerator generator = new MazeGenerator(options.width(), options.height(), seedNumber);
            floors.add(generator.generate(finish));
        }
        return new Result(floors, seed);
    }
    //endregion

    //region Results
    public record Options(int width, int height, int floors, int finishMode, String seed) { }
    public record Result(List<int[][]> floors, String seed) { }
    //endregion
}