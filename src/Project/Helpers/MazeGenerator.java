package Project.Helpers;

import java.util.*;

public class MazeGenerator {
    //region Variables
    //region Cell Values
    public static final int OPEN = 0, WALL = 1, FINISH = 2;
    //endregion
    //region Grid State
    private final int width, height;
    private final int[][] maze;
    private final Random random;
    //endregion
    //endregion

    //region Constructors
    public MazeGenerator(int width, int height) {
        this.width = width % 2 == 0 ? width + 1 : width;
        this.height = height % 2 == 0 ? height + 1 : height;
        maze = new int[this.height][this.width];
        random = new Random();
    }
    public MazeGenerator(int width, int height, long seed) {
        this.width = width % 2 == 0 ? width + 1 : width;
        this.height = height % 2 == 0 ? height + 1 : height;
        maze = new int[this.height][this.width];
        random = new Random(seed);
    }
    //endregion

    //region Modes
    public enum FinishMode { OPPOSITE_CORNER, CENTER, RANDOM_EDGE }
    //endregion

    //region Generation
    public int[][] generate(FinishMode mode) {
        generateRaw();
        placeFinish(mode);
        return maze;
    }
    public int[][] generateRaw() {
        for (int y = 0; y < height; y++) Arrays.fill(maze[y], 1);
        carve();
        addBranchesFUN();
        return maze;
    }
    /** Recursive backtracker. Its random sequence defines what every seed produces, so it must not change. */
    private void carve() {
        Deque<CarveFrame> stack = new ArrayDeque<>();
        enterCarveCell(1, 1, stack);
        while (!stack.isEmpty()) {
            CarveFrame frame = stack.peek();
            if (frame.next >= frame.directions.size()) { stack.pop(); continue; }
            int[] dir = frame.directions.get(frame.next++);
            int nx = frame.x + dir[0];
            int ny = frame.y + dir[1];
            if (nx > 0 && ny > 0 && nx < width - 1 && ny < height - 1 && maze[ny][nx] == 1) {
                maze[frame.y + dir[1] / 2][frame.x + dir[0] / 2] = 0;
                enterCarveCell(nx, ny, stack);
            }
        }
    }
    private void enterCarveCell(int x, int y, Deque<CarveFrame> stack) {
        maze[y][x] = 0;
        List<int[]> directions = new ArrayList<>(Arrays.asList(new int[][]{{0, -2}, {2, 0}, {0, 2}, {-2, 0}}));
        Collections.shuffle(directions, random);
        stack.push(new CarveFrame(x, y, directions));
    }
    private static final class CarveFrame {
        final int x, y;
        final List<int[]> directions;
        int next;
        CarveFrame(int x, int y, List<int[]> directions) { this.x = x; this.y = y; this.directions = directions; }
    }
    private void addBranchesFUN() {
        int extraOpenings = (width * height) / 20;

        for (int i = 0; i < extraOpenings; i++) {
            int x = random.nextInt(width - 2) + 1;
            int y = random.nextInt(height - 2) + 1;

            if (maze[y][x] != 1) continue;


            int openSides = 0;
            if (maze[y - 1][x] == 0) openSides++;
            if (maze[y + 1][x] == 0) openSides++;
            if (maze[y][x - 1] == 0) openSides++;
            if (maze[y][x + 1] == 0) openSides++;
            if (openSides >= 2) maze[y][x] = 0;
        }
    }
    //endregion

    //region Finish Placement
    private void placeFinish(FinishMode mode) {
        int fx = width - 2;
        int fy = height - 2;

        switch (mode) {
            case OPPOSITE_CORNER:
                fx = width - 2;
                fy = height - 2;
                break;
            case CENTER:
                fx = width / 2;
                fy = height / 2;
                while (maze[fy][fx] == 1) {
                    fx += random.nextBoolean() ? 1 : -1;
                    fy += random.nextBoolean() ? 1 : -1;
                    fx = Math.clamp(fx, 1, width - 2);
                    fy = Math.clamp(fy, 1, height - 2);
                }
                break;
            case RANDOM_EDGE:
                List<int[]> edgeDeadEnds = new ArrayList<>();
                for (int y = 1; y < height - 1; y++) {
                    for (int x = 1; x < width - 1; x++) {
                        if (maze[y][x] != 0) continue;
                        if (x == 1 && y == 1) continue;
                        boolean nearEdge = x == 1 || y == 1 || x == width - 2 || y == height - 2;

                        if (!nearEdge) continue;

                        int exits = 0;
                        if (maze[y - 1][x] == 0) exits++;
                        if (maze[y + 1][x] == 0) exits++;
                        if (maze[y][x - 1] == 0) exits++;
                        if (maze[y][x + 1] == 0) exits++;
                        if (exits == 1) edgeDeadEnds.add(new int[]{x, y});
                    }
                }

                if (!edgeDeadEnds.isEmpty()) {
                    int[] pos = edgeDeadEnds.get(random.nextInt(edgeDeadEnds.size()));
                    fx = pos[0];
                    fy = pos[1];
                } else {
                    fx = width - 2;
                    fy = height - 2;
                }
                break;
        }

        if (!hasPath(fx, fy)) createDirectPath(fx, fy);
        maze[fy][fx] = FINISH;
    }
    private boolean hasPath(int fx, int fy) {
        boolean[][] visited = new boolean[height][width];
        Queue<int[]> queue = new LinkedList<>();
        queue.add(new int[]{1, 1});
        visited[1][1] = true;
        int[][] dirs = {{0, -1}, {1, 0}, {0, 1}, {-1, 0}};

        while (!queue.isEmpty()) {
            int[] current = queue.poll();
            int x = current[0];
            int y = current[1];
            if (x == fx && y == fy) return true;

            for (int[] dir : dirs) {
                int nx = x + dir[0];
                int ny = y + dir[1];

                if (nx >= 0 && ny >= 0 && nx < width && ny < height && !visited[ny][nx] && maze[ny][nx] != 1) {
                    visited[ny][nx] = true;
                    queue.add(new int[]{nx, ny});
                }
            }
        }
        return false;
    }
    private void createDirectPath(int fx, int fy) {
        MazePaths.connect(maze, 1, 1, fx, fy);
    }
    //endregion


}