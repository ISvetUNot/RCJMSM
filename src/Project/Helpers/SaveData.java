package Project.Helpers;

import Project.Game.RenderEngines;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

public final class SaveData {
    //region Variables
    //region Format
    public static final String VERSION = "3.1";
    //endregion
    //region Default Settings
    public static final double DEFAULT_RENDER_SCALE = 1.0;
    public static final boolean DEFAULT_VSYNC = false;
    public static final boolean DEFAULT_OPEN_CL_ACCELERATION = true;
    public static final int DEFAULT_RENDER_ENGINE_QUALITY = 1;
    public static final String DEFAULT_RENDER_ENGINE = "dda";
    public static final int DEFAULT_WINDOW_WIDTH = 960;
    public static final int DEFAULT_WINDOW_HEIGHT = 540;
    public static final boolean DEFAULT_FULLSCREEN = false;
    public static final int DEFAULT_MAZE_SIZE = 25, DEFAULT_MAZE_FLOORS = 3;
    //endregion
    //endregion

    //region Constructors
    private SaveData() { }
    //endregion

    //region Loading
    public static Data load() {
        Data data = new Data();
        read(AppPaths.SETTINGS_FILE, data);
        read(AppPaths.MAP_FILE, data);
        return data;
    }
    public static Data loadSettings() {
        Data data = new Data();
        read(AppPaths.SETTINGS_FILE, data);
        return data;
    }

    private static void read(Path file, Data data) {
        if (!Files.isRegularFile(file)) return;
        try { parse(Files.readAllLines(file, StandardCharsets.UTF_8), data); }
        catch (IOException ignored) { }
    }

    private static final java.util.regex.Pattern SEPARATORS = java.util.regex.Pattern.compile("[,;\\s]+");
    private static final java.util.regex.Pattern FLOOR_SECTION = java.util.regex.Pattern.compile("floor\\d+");
    private static void parse(List<String> lines, Data data) {
        String section = "";
        int floorIndex = -1;
        List<int[]> rows = new ArrayList<>();
        int expectedWidth = -1;
        boolean rowsValid = true;
        Map<Integer, int[][]> floorRows = new TreeMap<>();

        for (String raw : lines) {
            String line = raw.trim();
            if (line.isEmpty() || line.startsWith("#")) continue;
            if (line.startsWith("[") && line.endsWith("]")) {
                if (floorIndex >= 0 && rowsValid && !rows.isEmpty()) floorRows.put(floorIndex, rows.toArray(new int[0][]));
                section = line.substring(1, line.length() - 1).trim().toLowerCase(Locale.ROOT);
                floorIndex = FLOOR_SECTION.matcher(section).matches() ? Integer.parseInt(section.substring(5)) : -1;
                rows = new ArrayList<>();
                expectedWidth = -1;
                rowsValid = true;
                continue;
            }
            int eq = line.indexOf('=');
            switch (section) {
                case "settings" -> { if (eq > 0) readSetting(line.substring(0, eq).trim(), line.substring(eq + 1).trim(), data); }
                case "maze" -> { if (eq > 0) readMaze(line.substring(0, eq).trim(), line.substring(eq + 1).trim(), data); }
                case "victory" -> { if (eq > 0) readVictory(line.substring(0, eq).trim(), line.substring(eq + 1).trim(), data); }
                case "modules" -> { if (eq > 0) data.modules.put(line.substring(0, eq).trim(), line.substring(eq + 1).trim()); }
                default -> {
                    if (floorIndex < 0 || !rowsValid) continue;
                    String[] values = SEPARATORS.split(line);
                    if (expectedWidth == -1) expectedWidth = values.length;
                    int[] row = parseRow(values, expectedWidth);
                    if (row == null) { rowsValid = false; rows.clear(); }
                    else rows.add(row);
                }
            }
        }
        if (floorIndex >= 0 && rowsValid && !rows.isEmpty()) floorRows.put(floorIndex, rows.toArray(new int[0][]));
        if (!floorRows.isEmpty()) data.mapFloors = floorRows.values().toArray(new int[0][][]);
    }
    private static int[] parseRow(String[] values, int width) {
        if (values.length != width) return null;
        int[] row = new int[values.length];
        for (int x = 0; x < values.length; x++) {
            try {
                int value = Integer.parseInt(values[x]);
                if (value < 0 || value > 5) return null;
                row[x] = value == 5 ? 0 : value;
            } catch (NumberFormatException exception) { return null; }
        }
        return row;
    }

    private static void readSetting(String key, String value, Data data) {
        try {
            switch (key) {
                case "renderQuality" -> {
                    double scale = Double.parseDouble(value);
                    if (scale >= 0.1 && scale <= 1.0) data.renderScale = scale;
                }
                case "vsync" -> data.vsync = Boolean.parseBoolean(value);
                case "gpu" -> data.openClAcceleration = !value.equalsIgnoreCase("none");
                case "openCl", "openClAcceleration" -> data.openClAcceleration = Boolean.parseBoolean(value);
                case "renderEngine" -> data.renderEngine = parseRenderEngine(value);
                case "renderEngineQuality" -> data.renderEngineQuality = Math.clamp(Integer.parseInt(value), 0, 3);
                case "windowWidth" -> { int w = Integer.parseInt(value); if (w >= 960) data.windowWidth = w; }
                case "windowHeight" -> { int h = Integer.parseInt(value); if (h >= 540) data.windowHeight = h; }
                case "fullscreen" -> data.fullscreen = Boolean.parseBoolean(value);
            }
        } catch (IllegalArgumentException ignored) { }
    }

    private static void readMaze(String key, String value, Data data) {
        try {
            switch (key) {
                case "width" -> data.mazeWidth = Math.clamp(Integer.parseInt(value), 5, 1000);
                case "height" -> data.mazeHeight = Math.clamp(Integer.parseInt(value), 5, 1000);
                case "finishMode" -> data.mazeFinishMode = Math.clamp(Integer.parseInt(value), 0, 2);
                case "hasFloors" -> data.mazeHasFloors = Boolean.parseBoolean(value);
                case "floors" -> data.mazeFloors = Math.clamp(Integer.parseInt(value), 2, 20);
                case "fog" -> data.mazeFog = Boolean.parseBoolean(value);
            }
        } catch (NumberFormatException ignored) { }
    }

    private static void readVictory(String key, String value, Data data) {
        switch (key) {
            case "rainbow" -> data.victoryRainbow = Boolean.parseBoolean(value);
            case "fireworks" -> data.victoryFireworks = Boolean.parseBoolean(value);
        }
    }

    private static String parseRenderEngine(String value) {
        String trimmed = value.trim();
        if (trimmed.matches("\\d{1,3}")) return RenderEngines.idAt(Integer.parseInt(trimmed));
        return RenderEngines.find(trimmed).id();
    }
    //endregion

    //region Saving
    public static void saveSettings(double renderScale, boolean vsync, String renderEngine, int renderEngineQuality, int windowWidth, int windowHeight, boolean fullscreen, boolean openClAcceleration) throws IOException {
        Data data = loadSettings();
        data.renderScale = renderScale;
        data.vsync = vsync;
        data.renderEngine = renderEngine == null || renderEngine.isBlank() ? DEFAULT_RENDER_ENGINE : renderEngine.trim();
        data.renderEngineQuality = Math.clamp(renderEngineQuality, 0, 3);
        data.windowWidth = windowWidth >= 960 ? windowWidth : DEFAULT_WINDOW_WIDTH;
        data.windowHeight = windowHeight >= 540 ? windowHeight : DEFAULT_WINDOW_HEIGHT;
        data.fullscreen = fullscreen;
        data.openClAcceleration = openClAcceleration;
        saveSettingsFile(data);
    }
    public static void saveMazeSettings(int width, int height, int finishMode, boolean hasFloors, int floors, boolean fog) throws IOException {
        Data data = loadSettings();
        data.mazeWidth = Math.clamp(width, 5, 1000);
        data.mazeHeight = Math.clamp(height, 5, 1000);
        data.mazeFinishMode = Math.clamp(finishMode, 0, 2);
        data.mazeHasFloors = hasFloors;
        data.mazeFloors = Math.clamp(floors, 2, 20);
        data.mazeFog = fog;
        saveSettingsFile(data);
    }
    public static void saveMapSlot(Path file, int[][][] floors) throws IOException {
        Data data = new Data();
        data.mapFloors = floors;
        Files.createDirectories(file.toAbsolutePath().getParent());
        writeFile(file, mapText(data));
    }
    public static Data loadMapSlot(Path file) {
        Data data = new Data();
        read(file, data);
        return data;
    }
    public static void saveMap(int[][][] floors, double renderScale) throws IOException {
        Data data = load();
        data.renderScale = renderScale;
        data.mapFloors = floors;
        save(data);
    }
    public static void saveModules(Map<String, String> values) throws IOException {
        Data data = loadSettings();
        data.modules = new LinkedHashMap<>(values);
        saveSettingsFile(data);
    }
    //endregion

    //region Writing Files
    private static void save(Data data) throws IOException {
        Files.createDirectories(AppPaths.DATA_DIR);
        writeFile(AppPaths.SETTINGS_FILE, settingsText(data));
        writeFile(AppPaths.MAP_FILE, mapText(data));
    }

    private static void saveSettingsFile(Data data) throws IOException {
        Files.createDirectories(AppPaths.DATA_DIR);
        writeFile(AppPaths.SETTINGS_FILE, settingsText(data));
    }

    private static String settingsText(Data data) {
        StringBuilder text = new StringBuilder();
        text.append("#RCJMS settings ").append(VERSION).append("\n\n");
        text.append("[settings]\n");
        text.append("renderQuality=").append(formatScale(data.renderScale)).append('\n');
        text.append("vsync=").append(data.vsync).append('\n');
        text.append("renderEngine=").append(data.renderEngine).append('\n');
        text.append("renderEngineQuality=").append(data.renderEngineQuality).append('\n');
        text.append("windowWidth=").append(data.windowWidth).append('\n');
        text.append("windowHeight=").append(data.windowHeight).append('\n');
        text.append("fullscreen=").append(data.fullscreen).append('\n');
        text.append("openClAcceleration=").append(data.openClAcceleration).append('\n');
        text.append("\n");

        text.append("[maze]\n");
        text.append("width=").append(data.mazeWidth).append('\n');
        text.append("height=").append(data.mazeHeight).append('\n');
        text.append("finishMode=").append(data.mazeFinishMode).append('\n');
        text.append("hasFloors=").append(data.mazeHasFloors).append('\n');
        text.append("floors=").append(data.mazeFloors).append('\n');
        text.append("fog=").append(data.mazeFog).append("\n\n");

        text.append("[victory]\n");
        text.append("rainbow=").append(data.victoryRainbow).append('\n');
        text.append("fireworks=").append(data.victoryFireworks).append("\n\n");

        text.append("[modules]\n");
        for (Map.Entry<String, String> entry : data.modules.entrySet()) text.append(entry.getKey()).append('=').append(entry.getValue()).append('\n');
        return text.toString();
    }

    private static String mapText(Data data) {
        StringBuilder text = new StringBuilder();
        text.append("#RCJMS map ").append(VERSION).append("\n\n");
        if (data.mapFloors != null) {
            for (int f = 0; f < data.mapFloors.length; f++) {
                text.append("[floor").append(f).append("]\n");
                int[][] floor = data.mapFloors[f];
                if (floor != null) {
                    for (int[] row : floor) {
                        for (int x = 0; x < row.length; x++) {
                            if (x > 0) text.append(',');
                            text.append(row[x]);
                        }
                        text.append('\n');
                    }
                }
                text.append('\n');
            }
        }
        return text.toString();
    }
    private static void writeFile(Path file, String text) throws IOException { AtomicFiles.writeString(file, text); }

    private static String formatScale(double scale) {
        if (scale >= 0.99) return "1.0";
        if (scale >= 0.74) return "0.75";
        if (scale >= 0.49) return "0.5";
        return "0.1";
    }
    //endregion

    //region Data Model
    public static final class Data {
        public double renderScale = DEFAULT_RENDER_SCALE;
        public boolean vsync = DEFAULT_VSYNC;
        public boolean openClAcceleration = DEFAULT_OPEN_CL_ACCELERATION;
        public int renderEngineQuality = DEFAULT_RENDER_ENGINE_QUALITY;
        public String renderEngine = DEFAULT_RENDER_ENGINE;
        public int windowWidth = DEFAULT_WINDOW_WIDTH;
        public int windowHeight = DEFAULT_WINDOW_HEIGHT;
        public boolean fullscreen = DEFAULT_FULLSCREEN;
        public boolean victoryRainbow = true;
        public boolean victoryFireworks = true;
        public int mazeWidth = DEFAULT_MAZE_SIZE, mazeHeight = DEFAULT_MAZE_SIZE;
        public int mazeFinishMode = 0;
        public boolean mazeHasFloors = false;
        public int mazeFloors = DEFAULT_MAZE_FLOORS;
        public boolean mazeFog = false;
        public int[][][] mapFloors;
        public Map<String, String> modules = new LinkedHashMap<>();
    }
    //endregion
}