package Project.Helpers;

import java.util.ArrayDeque;

public final class MazeSolver {
    //region Variables
    //region Cell Codes
    private static final int WALL = 1, FINISH = 2, STAIRS_UP = 3, STAIRS_DOWN = 4;
    //endregion
    //region Search Directions
    private static final int[][] DIRECTIONS = {{0, -1}, {1, 0}, {0, 1}, {-1, 0}};
    //endregion
    //endregion

    //region Constructors
    private MazeSolver() {}
    //endregion

    //region Reachability
    public static int[] findReachableFinish(int[][][] floors, int startFloor, int startX, int startY) {
        int floorCount = floors.length;
        int height = floors[0].length, width = floors[0][0].length;
        boolean[][][] visited = new boolean[floorCount][height][width];
        ArrayDeque<int[]> queue = new ArrayDeque<>();
        queue.add(new int[]{startFloor, startX, startY});
        visited[startFloor][startY][startX] = true;

        while (!queue.isEmpty()) {
            int[] current = queue.poll();
            int f = current[0], x = current[1], y = current[2];
            int[][] floorMap = floors[f];
            int cell = floorMap[y][x];

            if (cell == FINISH) return current;

            for (int[] direction : DIRECTIONS) {
                int nx = x + direction[0], ny = y + direction[1];
                if (nx < 0 || ny < 0 || nx >= width || ny >= height) continue;
                if (floorMap[ny][nx] == WALL) continue;
                visit(visited, queue, f, nx, ny);
            }

            if (cell == STAIRS_UP && f + 1 < floorCount && floors[f + 1][y][x] != WALL) visit(visited, queue, f + 1, x, y);
            if (cell == STAIRS_DOWN && f > 0 && floors[f - 1][y][x] != WALL) visit(visited, queue, f - 1, x, y);

        }
        return null;
    }
    private static void visit(boolean[][][] visited, ArrayDeque<int[]> queue, int f, int x, int y) {
        if (visited[f][y][x]) return;
        visited[f][y][x] = true;
        queue.add(new int[]{f, x, y});
    }
    //endregion

}