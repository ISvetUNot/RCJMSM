package Project.Helpers;

public record MazeData(String seed, int width, int height, int floors, boolean hasFloors, int finishMode, int[][][] cells) {
    public static final String CUSTOM_SEED = "~map~";
    public static MazeData generate(String seed, int width, int height, int floors, boolean hasFloors, int finishMode) {
        String text = SeedUtil.normalize(seed);
        long value = SeedUtil.toLong(text);
        MazeGenerator.FinishMode finish = MazeGenerator.FinishMode.values()[Math.clamp(finishMode, 0, MazeGenerator.FinishMode.values().length - 1)];
        if (hasFloors) {
            int count = Math.max(2, floors);
            MazeGenerator3D generator = new MazeGenerator3D(width, height, count, value);
            int[][][] cells = generator.generate(finish);
            return new MazeData(text, cells[0][0].length, cells[0].length, count, true, finish.ordinal(), cells);
        }
        MazeGenerator generator = new MazeGenerator(width, height, value);
        int[][] map = generator.generate(finish);
        return new MazeData(text, map[0].length, map.length, 1, false, finish.ordinal(), new int[][][]{map});
    }
}
