package Project.Gpu;

import Project.Game.RenderFrame;

public final class GpuSceneCache<T> {
    private int[][] map;
    private int[][][] floorMaps = new int[0][][];
    private T scene;

    public T get(RenderFrame frame) {
        if (scene == null || frame.map != map) return null;
        int floors = frame.map3D == null ? 0 : frame.map3D.length;
        if (floors != floorMaps.length) return null;
        for (int floor = 0; floor < floors; floor++) {
            if (frame.map3D[floor] != floorMaps[floor]) return null;
        }
        return scene;
    }

    public void store(RenderFrame frame, T scene) {
        int floors = frame.map3D == null ? 0 : frame.map3D.length;
        int[][][] nextFloorMaps = new int[floors][][];
        for (int floor = 0; floor < floors; floor++) {
            nextFloorMaps[floor] = frame.map3D[floor];
        }
        map = frame.map;
        floorMaps = nextFloorMaps;
        this.scene = scene;
    }

}