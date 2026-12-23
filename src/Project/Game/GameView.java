package Project.Game;

import Project.Core.*;
import Project.Gpu.*;
import Project.Helpers.Settings;

import Project.*;
import Project.MainMenu.MainMenuView;
import Project.RCJMS;
import Project.TextureEditor.*;
import Project.Victory.VictoryView;
import Project.Helpers.*;
import Project.Audio.MusicModule;
import Project.Audio.SoundModule;
import Project.Net.NetModule;
import Project.Game.Pause.*;

import javax.swing.*; //Frame Library
import java.awt.*; //Graphics Library
import java.awt.event.*; //Input Library
import java.awt.image.*; //Buffer Library
import java.io.IOException;

public class GameView extends JPanel implements Runnable, KeyListener, MouseMotionListener, MouseListener {
    //region Variables
    //region Maze Configuration
    private MazeGenerator.FinishMode MAZE_MODE = MazeGenerator.FinishMode.RANDOM_EDGE;
    private boolean MAZE_HAS_FLOORS = false;
    private int MAZE_FLOORS = 1;
    private String customSeed;
    private String mazeSeedText = "";
    private final boolean isCustomMap;
    private int requestedWidth, requestedHeight;
    private int[][][] customFloorsForRestart;
    //endregion
    //region Maze State
    private MazeGenerator mazeGenerator;
    private MazeGenerator3D mazeGenerator3D;
    private MazeData sharedMaze;
    private int[][][] map3D;
    private int[][] map;
    private int currentFloor = 0;
    private boolean onStairsLastFrame = false;
    //endregion
    //region Player State
    private volatile double playerX = 1.5;
    private volatile double playerY = 1.5;
    private static final double PLAYER_RADIUS = 0.01;
    private volatile double cameraAngle = 0;
    private volatile double cameraPitch = 0;
    private volatile boolean w, a, s, d, shift;
    private final double moveSpeed = 1.5;
    private final double runSpeed = 3;
    private final double mouseSensitivity = 0.003;
    private volatile boolean noClip = false;
    private static final double CAMERA_HEIGHT = 0.5;
    private double cameraHeight = CAMERA_HEIGHT;
    //endregion
    //region Input State
    private final Cursor invisibleCursor;
    private Robot cursorRobot;
    private boolean hasLastMousePos = false;
    //Wayland fallback delta-based mouse-look
    private int lastMouseScreenX, lastMouseScreenY;
    //Wayland fallback cursor position
    private static final int EDGE_MARGIN = 96, MAX_LOOK_STEP = 80;
    private FocusListener focusWatcher;
    private Window watchedWindow;
    private WindowListener windowWatcher;
    //endregion
    //region Render Buffers
    private BufferedImage bufferedImage;
    private BufferedImage renderImage;
    private int[] pixels;
    private int[] renderPixels;
    //PUXELS
    private int renderWidth, renderHeight;
    private final int renderThreadCount = Math.max(1, Math.min(15, Runtime.getRuntime().availableProcessors() - 1));
    //fck limits
    private final RenderWorkers renderWorkers = new RenderWorkers(renderThreadCount);
    private double[] cameraXCache;
    private final RenderFrame renderFrame = new RenderFrame();
    //endregion
    //region Render Settings
    private static volatile double renderScale = 1.0;
    private static volatile boolean vsync = false;
    private static volatile String renderEngineId = "";
    private static volatile int renderQualitySetting = 1;
    private final AutoRenderController autoRender = new AutoRenderController();
    //endregion
    //region Textures
    private final RuntimeTexture wallTexture = TextureFile.read(AppPaths.WALL_TEXTURE_FILE, TextureEditorView.MAX_TEXTURE_SIZE, TextureEditorView.MAX_TEXTURE_SIZE);
    private final RuntimeTexture floorTexture = TextureFile.read(AppPaths.FLOOR_TEXTURE_FILE, TextureEditorView.MAX_TEXTURE_SIZE, TextureEditorView.MAX_TEXTURE_SIZE);
    private final RuntimeTexture ceilingTexture = TextureFile.read(AppPaths.CEILING_TEXTURE_FILE, TextureEditorView.MAX_TEXTURE_SIZE, TextureEditorView.MAX_TEXTURE_SIZE);
    private final RuntimeTexture finishTexture = TextureFile.read(AppPaths.FINISH_TEXTURE_FILE, TextureEditorView.MAX_TEXTURE_SIZE, TextureEditorView.MAX_FINISH_HEIGHT);
    //endregion
    //region Mini Map State
    public static int MINI_MAP_WIDTH = 180, MINI_MAP_HEIGHT = 180;
    //endregion
    //region Fonts
    private static final Font SMALL_SANS_FONT = FontCache.get(Font.SANS_SERIF, Font.PLAIN, 20);
    //endregion
    private final MiniMap miniMap = new MiniMap();
    private volatile boolean miniMapVisible;
    private final Hud hud = new Hud();
    private final FloorTransition transition = new FloorTransition();
    //region Loading State
    private volatile boolean renderPrepPending = true;
    private volatile Thread busyWorker;
    private volatile Runnable pendingWork;
    private volatile LevelSpec pendingLevel;
    private static final int BACKGROUND_WAIT_MS = 16;
    //endregion
    //region Game State
    //BOBR KURSOR JA PERDOLE
    private Thread gameThread;
    private volatile boolean isGameRunning = false;
    private volatile boolean isPaused = false;
    private volatile boolean pauseFreezesWorld = true;
    private long gameStartTime = System.currentTimeMillis();
    private long pauseStartTime = 0, pausedTime = 0, elapsedSeconds;
    //endregion
    //region Game Modules
    private final java.util.List<GameModule> features = java.util.List.of(new SoundModule(), new MusicModule(), new NetModule());
    private final java.util.Set<GameModule> brokenModules = new java.util.HashSet<>();
    private final java.util.Map<GameModule, Integer> moduleFailures = new java.util.HashMap<>();
    private static final int MODULE_FAILURE_LIMIT = 120;
    private final GameContext gameContext = new ModuleContext();
    private volatile String flashText = "";
    private volatile long flashUntilMillis = 0;
    private volatile boolean hudVisible = true;
    //endregion
    //region Pause Menu State
    private final PauseMenuView pauseMenu = new PauseMenuView(new PauseMenuState(), this::onPauseItem);
    //endregion
    //region FPS Counter State
    private long fpsWindowStartNanos;
    private int fpsFrameCount;
    private volatile int framesPerSecond;
    //endregion
    //endregion

    //region Constructors
    public GameView(int mazeWidth, int mazeHeight, int mazeMode) throws IOException {
        this(mazeWidth, mazeHeight, mazeMode, null, 1, null);
    }
    public GameView(int mazeWidth, int mazeHeight, int mazeMode, String seed) throws IOException {
        this(mazeWidth, mazeHeight, mazeMode, seed, 1, null);
    }
    public GameView(int mazeWidth, int mazeHeight, int mazeMode, int floors) throws IOException {
        this(mazeWidth, mazeHeight, mazeMode, null, floors, null);
    }
    public GameView(int mazeWidth, int mazeHeight, int mazeMode, String seed, int floors) throws IOException {
        this(mazeWidth, mazeHeight, mazeMode, seed, floors, null);
    }
    public GameView(MazeData maze) throws IOException {
        this(maze.width(), maze.height(), maze.finishMode(), maze.seed(), maze.hasFloors() ? maze.floors() : 1, maze);
    }
    private GameView(int mazeWidth, int mazeHeight, int mazeMode, String seed, int floors, MazeData shared) throws IOException {
        setPreferredSize(new Dimension(RCJMS.GAME_WIDTH, RCJMS.GAME_HEIGHT));
        setFocusable(true);
        requestFocus();

        bufferedImage = new BufferedImage(RCJMS.GAME_WIDTH, RCJMS.GAME_HEIGHT, BufferedImage.TYPE_INT_RGB);
        pixels = ((DataBufferInt) bufferedImage.getRaster().getDataBuffer()).getData();
        initFrameBuffers();
        renderWidth = Math.max(1, (int) Math.round(RCJMS.GAME_WIDTH * renderScale));
        renderHeight = Math.max(1, (int) Math.round(RCJMS.GAME_HEIGHT * renderScale));
        renderImage = new BufferedImage(renderWidth, renderHeight, BufferedImage.TYPE_INT_RGB);
        renderPixels = ((DataBufferInt) renderImage.getRaster().getDataBuffer()).getData();
        cameraXCache = buildCameraXCache();

        String typedSeed = SeedUtil.normalize(seed);
        customSeed = typedSeed.isEmpty() ? null : typedSeed;
        isCustomMap = false;
        sharedMaze = shared;
        requestedWidth = mazeWidth;
        requestedHeight = mazeHeight;
        MAZE_MODE = MazeGenerator.FinishMode.values()[mazeMode];

        MAZE_HAS_FLOORS = floors > 1;
        MAZE_FLOORS = MAZE_HAS_FLOORS ? floors : 1;

        if (shared != null) applyShared(shared);
        else if (MAZE_HAS_FLOORS) {
            mazeGenerator3D = new MazeGenerator3D(mazeWidth, mazeHeight, MAZE_FLOORS, chooseSeed());

            map3D = mazeGenerator3D.generate(MAZE_MODE);
            currentFloor = 0;
            map = map3D[currentFloor];
        }
        else {
            mazeGenerator = new MazeGenerator(mazeWidth, mazeHeight, chooseSeed());
            map = mazeGenerator.generate(MAZE_MODE);
        }
        addKeyListener(this);
        addMouseMotionListener(this);
        addMouseListener(this);

        try { cursorRobot = new Robot(); }
        catch (Exception ignored) { }

        Toolkit toolkit = Toolkit.getDefaultToolkit();
        invisibleCursor = toolkit.createCustomCursor(toolkit.createImage(new byte[0]), new Point(0, 0), "hidden");
        hideCursor();
    }
    public GameView(int[][][] customFloors) throws IOException {
        setPreferredSize(new Dimension(RCJMS.GAME_WIDTH, RCJMS.GAME_HEIGHT));
        setFocusable(true);
        requestFocus();

        bufferedImage = new BufferedImage(RCJMS.GAME_WIDTH, RCJMS.GAME_HEIGHT, BufferedImage.TYPE_INT_RGB);
        pixels = ((DataBufferInt) bufferedImage.getRaster().getDataBuffer()).getData();
        initFrameBuffers();
        renderWidth = Math.max(1, (int) Math.round(RCJMS.GAME_WIDTH * renderScale));
        renderHeight = Math.max(1, (int) Math.round(RCJMS.GAME_HEIGHT * renderScale));
        renderImage = new BufferedImage(renderWidth, renderHeight, BufferedImage.TYPE_INT_RGB);
        renderPixels = ((DataBufferInt) renderImage.getRaster().getDataBuffer()).getData();
        cameraXCache = buildCameraXCache();
        customSeed = null;
        isCustomMap = true;
        requestedWidth = requestedHeight = -1;

        int floors = Math.max(1, customFloors.length);
        MAZE_HAS_FLOORS = floors > 1;
        MAZE_FLOORS = floors;
        map3D = customFloors;

        currentFloor = 0;
        map = map3D[currentFloor];

        customFloorsForRestart = map3D;

        addKeyListener(this);
        addMouseMotionListener(this);
        addMouseListener(this);

        try { cursorRobot = new Robot(); }
        catch (Exception ignored) { }

        Toolkit toolkit = Toolkit.getDefaultToolkit();
        invisibleCursor = toolkit.createCustomCursor(toolkit.createImage(new byte[0]), new Point(0, 0), "hidden");
        hideCursor();
    }
    //endregion

    //region Game Loop
    //region Lifecycle
    public void start() {
        if (isGameRunning) return;
        isGameRunning = true;
        gameThread = new Thread(this);
        gameThread.start();
    }
    @Override public void run() { //OMG IT'S DA GAME CYCLE!!!
        try {
            long lastFrameTime = System.nanoTime(), nextVSyncTime = lastFrameTime;
            final long vsyncInterval = getDisplayRefreshIntervalNanos();

            while (isGameRunning) {
                try {
                    if (busyWorker != null && !busyWorker.isAlive()) {
                        busyWorker = null;
                        autoRender.reset();
                        lastFrameTime = System.nanoTime();
                        if (pendingWork == null && !renderPrepPending) onLoadingFinished();
                    }
                    if (busyWorker == null) startNextBusyWork();
                    long currentFrameTime = System.nanoTime();
                    double frameSeconds = (currentFrameTime - lastFrameTime) / 1_000_000_000.0;
                    lastFrameTime = currentFrameTime;
                    double deltaTime = Math.min(frameSeconds, 0.1);
                    if (busyWorker == null) {
                        if (!isPaused) {
                            update(deltaTime);
                            autoRender.update(frameSeconds);
                        }
                        else if (!pauseFreezesWorld) notifyUpdate(deltaTime);   // live multiplayer keeps going while this player is in the pause menu
                        render();
                    }
                    if (isVSyncEnabled()) {
                        paintFrameSynchronously();
                        Toolkit.getDefaultToolkit().sync();
                        nextVSyncTime += vsyncInterval;
                        waitUntil(nextVSyncTime);
                        long now = System.nanoTime();
                        if (now > nextVSyncTime + vsyncInterval * 2) nextVSyncTime = now;
                    }
                    else {
                        repaint();
                        if (busyWorker != null) Thread.sleep(BACKGROUND_WAIT_MS);
                        else if (isPaused && pauseFreezesWorld) Thread.sleep(2);
                        else Thread.yield();
                        nextVSyncTime = System.nanoTime();
                    }
                }
                catch (InterruptedException exception) { Thread.currentThread().interrupt(); break; }
                catch (Throwable exception) {
                    try { Thread.sleep(5); }
                    catch (InterruptedException e) { Thread.currentThread().interrupt(); break; }
                    lastFrameTime = System.nanoTime();
                    nextVSyncTime = lastFrameTime;
                }
            }
        }
        finally { renderWorkers.shutdown(); }
    }
    private void setPaused(boolean paused) {
        if (paused == isPaused) return;
        if (paused && isBusy()) return;
        isPaused = paused;
        if (paused) pauseFreezesWorld = Project.Net.NetSession.current() == null;   // a race in a room cannot be paused for everybody
        notifyPause(paused);
        if (paused) {
            pauseStartTime = System.currentTimeMillis();
            showCursor();
            pauseMenu.open(hudVisible, Project.Net.NetSession.current());
        } else {
            if (pauseFreezesWorld) pausedTime += System.currentTimeMillis() - pauseStartTime;
            hideCursor();
        }
    }
    @Override public void addNotify() {
        super.addNotify();
        if (focusWatcher == null) {
            focusWatcher = new FocusAdapter() {
                @Override public void focusLost(FocusEvent focusEvent) { if (!focusEvent.isTemporary()) onFocusLost(); }
                @Override public void focusGained(FocusEvent focusEvent) { onFocusGained(); }
            };
            addFocusListener(focusWatcher);
        }
        Window window = SwingUtilities.getWindowAncestor(this);
        if (window != null && watchedWindow != window) {
            if (watchedWindow != null) watchedWindow.removeWindowListener(windowWatcher);
            watchedWindow = window;
            windowWatcher = new WindowAdapter() {
                @Override public void windowDeactivated(WindowEvent windowEvent) { onFocusLost(); }
                @Override public void windowIconified(WindowEvent windowEvent) { onFocusLost(); }
                @Override public void windowActivated(WindowEvent windowEvent) { onFocusGained(); }
                @Override public void windowDeiconified(WindowEvent windowEvent) { onFocusGained(); }
            };
            window.addWindowListener(windowWatcher);
        }
        SwingUtilities.invokeLater(this::requestFocusInWindow);
    }
    @Override public void removeNotify() {
        if (watchedWindow != null && windowWatcher != null) watchedWindow.removeWindowListener(windowWatcher);
        watchedWindow = null; windowWatcher = null;
        super.removeNotify();
    }
    //endregion
    //region Frame Pacing
    private long getDisplayRefreshIntervalNanos() {
        int refreshRate = 60;
        try {
            GraphicsConfiguration graphicsConfiguration = getGraphicsConfiguration();
            if (graphicsConfiguration != null && graphicsConfiguration.getDevice() != null) {
                int rate = graphicsConfiguration.getDevice().getDisplayMode().getRefreshRate();
                if (rate > 1 && rate <= 1000) refreshRate = rate;
            }
        } catch (Exception ignored) { }
        return 1_000_000_000L / refreshRate;
    }
    private void paintFrameSynchronously() {
        if (!SwingUtilities.isEventDispatchThread()) {
            try { SwingUtilities.invokeAndWait(() -> paintImmediately(0, 0, getWidth(), getHeight())); }
            catch (InterruptedException exception) { Thread.currentThread().interrupt(); }   // keep the stop request, the loop must see it
            catch (java.lang.reflect.InvocationTargetException ignored) { }
        }
        else paintImmediately(0, 0, getWidth(), getHeight());
    }
    private void waitUntil(long targetNanos) {
        while (true) {
            long remaining = targetNanos - System.nanoTime();
            if (remaining <= 0) return;
            if (remaining > 2_000_000L) {
                try { Thread.sleep(Math.max(1, (remaining - 1_000_000L) / 1_000_000L)); }
                catch (InterruptedException exception) { Thread.currentThread().interrupt(); return; }
            }
            else Thread.onSpinWait();
        }
    }
    //endregion
    //endregion

    //region Input
    //region Keyboard
    @Override public void keyPressed(KeyEvent keyEvent) {
        int key = keyEvent.getKeyCode();
        if (notifyKey(keyEvent, true)) return;
        boolean loading = isBusy();
        boolean pauseKey = KeyBindings.matches(KeyBindings.Action.PAUSE, keyEvent);
        if (loading && (pauseKey || KeyBindings.matches(KeyBindings.Action.RESTART, keyEvent))) return;
        if (isPaused && pauseMenu.key(keyEvent)) return;
        if (KeyBindings.matches(KeyBindings.Action.FORWARD, keyEvent)) w = !loading;
        if (KeyBindings.matches(KeyBindings.Action.BACK, keyEvent)) s = !loading;
        if (KeyBindings.matches(KeyBindings.Action.LEFT, keyEvent)) a = !loading;
        if (KeyBindings.matches(KeyBindings.Action.RIGHT, keyEvent)) d = !loading;
        if (key == KeyEvent.VK_B) miniMapVisible = !miniMapVisible;
        if (key == KeyEvent.VK_M) miniMap.toggleFogVisible();
        if (KeyBindings.matches(KeyBindings.Action.SPRINT, keyEvent)) shift = !loading;
        if (key == KeyEvent.VK_F1) noClip = !noClip;
        if (key == KeyEvent.VK_EQUALS || key == KeyEvent.VK_PLUS || key == KeyEvent.VK_ADD) MiniMap.zoomIn();
        if (key == KeyEvent.VK_MINUS || key == KeyEvent.VK_SUBTRACT) MiniMap.zoomOut();
        if (pauseKey) {
            setPaused(!isPaused);
        }
        if (isPaused && keyEvent.isControlDown() && key == KeyEvent.VK_C) {
            returnToMainMenu();
            return;
        }
        if (KeyBindings.matches(KeyBindings.Action.RESTART, keyEvent)) restartGame();
    }
    @Override public void keyReleased(KeyEvent keyEvent) {
        notifyKey(keyEvent, false);
        if (KeyBindings.matches(KeyBindings.Action.FORWARD, keyEvent)) w = false;
        if (KeyBindings.matches(KeyBindings.Action.BACK, keyEvent)) s = false;
        if (KeyBindings.matches(KeyBindings.Action.LEFT, keyEvent)) a = false;
        if (KeyBindings.matches(KeyBindings.Action.RIGHT, keyEvent)) d = false;
        if (KeyBindings.matches(KeyBindings.Action.SPRINT, keyEvent)) shift = false;
    }
    @Override public void keyTyped(KeyEvent keyEvent) { }

    //endregion
    //region Mouse
    @Override public void mouseMoved(MouseEvent mouseEvent) {
        if (isPaused) {
            Point point = toFrame(mouseEvent);
            pauseMenu.mouseMoved(point.x, point.y);
            return;
        }
        handleMouseLook(mouseEvent);
    }
    @Override public void mouseDragged(MouseEvent mouseEvent) {
        if (isPaused) {
            Point point = toFrame(mouseEvent);
            pauseMenu.mouseDragged(point.x, point.y);
            return;
        }
        handleMouseLook(mouseEvent);
    }
    @Override public void mousePressed(MouseEvent mouseEvent) {
        if (isPaused) {
            Point point = toFrame(mouseEvent);
            pauseMenu.mousePressed(point.x, point.y);
            repaint();
            return;
        }
    }
    @Override public void mouseReleased(MouseEvent mouseEvent) {
        if (isPaused) {
            pauseMenu.mouseReleased();
        }
    }
    @Override public void mouseClicked(MouseEvent mouseEvent) {}
    @Override public void mouseEntered(MouseEvent mouseEvent) {}
    @Override public void mouseExited(MouseEvent mouseEvent) {}
    private void handleMouseLook(MouseEvent mouseEvent) {
        if (isPaused || isBusy()) return;
        if (transition.locksControls()) return;
        if (!isShowing()) return;
        Point origin;
        try { origin = getLocationOnScreen(); }
        catch (IllegalComponentStateException exception) { return; }

        int x = mouseEvent.getXOnScreen(), y = mouseEvent.getYOnScreen();
        if (!hasLastMousePos) { setLastMouse(x, y); return; }

        int dx = x - lastMouseScreenX, dy = y - lastMouseScreenY;
        setLastMouse(x, y);
        if (Math.abs(dx) > MAX_LOOK_STEP || Math.abs(dy) > MAX_LOOK_STEP) return;

        cameraAngle += dx * mouseSensitivity;
        cameraPitch = Math.clamp(cameraPitch - dy * mouseSensitivity, -1.2, 1.2);

        if (cursorRobot != null && nearViewEdge(x, y, origin)) recentreCursor(origin);
    }
    private Point toFrame(MouseEvent mouseEvent) {
        double scale = Math.min(getWidth() / (double) bufferedImage.getWidth(), getHeight() / (double) bufferedImage.getHeight());
        int drawX = (getWidth() - (int) (bufferedImage.getWidth() * scale)) / 2;
        int drawY = (getHeight() - (int) (bufferedImage.getHeight() * scale)) / 2;
        return new Point((int) ((mouseEvent.getX() - drawX) / scale), (int) ((mouseEvent.getY() - drawY) / scale));
    }
    private void setLastMouse(int x, int y) {
        lastMouseScreenX = x;
        lastMouseScreenY = y;
        hasLastMousePos = true;
    }
    private boolean nearViewEdge(int x, int y, Point origin) {
        int left = x - origin.x, top = y - origin.y;
        return left < EDGE_MARGIN || top < EDGE_MARGIN || getWidth() - left < EDGE_MARGIN || getHeight() - top < EDGE_MARGIN;
    }
    private void recentreCursor(Point origin) {
        int cx = origin.x + getWidth() / 2, cy = origin.y + getHeight() / 2;
        try {
            cursorRobot.mouseMove(cx, cy);
            setLastMouse(cx, cy);
        }
        catch (RuntimeException exception) { cursorRobot = null; }
    }
    private void hideCursor() {
        setCursor(invisibleCursor);
        hasLastMousePos = false;
    }
    private void showCursor() { setCursor(Cursor.getDefaultCursor()); hasLastMousePos = false; }
    //endregion
    //region Focus
    private void onFocusLost() {
        releaseInput();
        if (isGameRunning) setPaused(true);
        repaint();
    }
    private void onFocusGained() {
        releaseInput();
        requestFocusInWindow();
        repaint();
    }
    private void releaseInput() {
        w = a = s = d = shift = false;
        hasLastMousePos = false;
    }
    //endregion
    //endregion

    //region Player Movement
    private void update(double deltaTiime) {
        notifyUpdate(deltaTiime);
        if (transition.active()) {
            if (transition.advance(deltaTiime)) {
                currentFloor = transition.toFloor();
                map = map3D[currentFloor];
            }
            if (transition.climbing()) {
                playerX = transition.climbX(cameraAngle);
                playerY = transition.climbY(cameraAngle);
            }
            if (transition.locksControls()) return;
        }

        double speed = (shift ? runSpeed : moveSpeed) * deltaTiime;

        double dirX = Math.cos(cameraAngle), dirY = Math.sin(cameraAngle);
        double nextX = playerX;
        double nextY = playerY;
        double movementX, movementY;

        double forward = (w ? 1 : 0) - (s ? 1 : 0);
        double strafe = (d ? 1 : 0) - (a ? 1 : 0);
        nextX += (dirX * forward - dirY * strafe) * speed;
        nextY += (dirY * forward + dirX * strafe) * speed;

        double moveStartX = playerX, moveStartY = playerY;
        movementX = nextX - playerX;
        movementY = nextY - playerY;
        nextX = Math.clamp(nextX, 0.0001, mapWidth() - 0.0001);
        nextY = Math.clamp(nextY, 0.0001, mapHeight() - 0.0001);

        if (noClip) {
            playerX = nextX;
            playerY = nextY;
        }
        else {
            double totalDX = nextX - playerX, totalDY = nextY - playerY;
            int substeps = Math.max(1, (int) Math.ceil(Math.max(Math.abs(totalDX), Math.abs(totalDY)) / 0.05));
            double stepDX = totalDX / substeps, stepDY = totalDY / substeps;
            for (int i = 0; i < substeps; i++) {
                double tryX = playerX + stepDX;
                if (!isPlayerBlocked(map, tryX, playerY)) playerX = tryX;
                double tryY = playerY + stepDY;
                if (!isPlayerBlocked(map, playerX, tryY)) playerY = tryY;
            }
            pushPlayerOutOfWalls(map);
        }

        playerX = Math.clamp(playerX, 0.0001, mapWidth() - 0.0001);
        playerY = Math.clamp(playerY, 0.0001, mapHeight() - 0.0001);

        if (reachedFinish()) return;

        int cellY = Math.clamp((int) playerY, 0, mapHeight() - 1);
        int cellX = Math.clamp((int) playerX, 0, mapWidth() - 1);
        int cellType = map[cellY][cellX];

        syncMiniMap();
        if (miniMap.fogEnabled()) miniMap.updateFog(deltaTiime);
        if (hasFloors()) handleStairs(cellType);
    }
    private boolean reachedFinish() {
        int cellY = Math.clamp((int) playerY, 0, mapHeight() - 1);
        int cellX = Math.clamp((int) playerX, 0, mapWidth() - 1);
        if (map[cellY][cellX] != MazeGenerator.FINISH || !isGameRunning) return false;
        isGameRunning = false;
        notifyRunFinish();
        playerX = playerY = 1.5;
        cameraAngle = cameraPitch = 0;
        RCJMS.instance.changeView(RCJMS.instance.victoryView = new VictoryView(elapsedSeconds, requestedWidth, requestedHeight, isCustomMap), "Victory!");
        gameThread.interrupt();
        return true;
    }
    private static boolean isSolidForPlayer(int[][] m, int x, int y) {
        if (y < 0 || x < 0 || y >= m.length || x >= m[0].length) return true;
        return m[y][x] == 1;
    }
    private static boolean isPlayerBlocked(int[][] m, double x, double y) {
        final double r = PLAYER_RADIUS;
        int minX = (int) Math.floor(x - r), maxX = (int) Math.floor(x + r);
        int minY = (int) Math.floor(y - r), maxY = (int) Math.floor(y + r);
        for (int cy = minY; cy <= maxY; cy++) {
            for (int cx = minX; cx <= maxX; cx++) {
                if (!isSolidForPlayer(m, cx, cy)) continue;
                double nearX = Math.clamp(x, cx, cx + 1.0), nearY = Math.clamp(y, cy, cy + 1.0);
                double ddx = x - nearX, ddy = y - nearY;
                if (ddx * ddx + ddy * ddy < r * r) return true;
            }
        }
        return false;
    }
    private void pushPlayerOutOfWalls(int[][] m) {
        final double r = PLAYER_RADIUS;
        for (int iter = 0; iter < 4; iter++) {
            boolean moved = false;
            int minX = (int) Math.floor(playerX - r), maxX = (int) Math.floor(playerX + r);
            int minY = (int) Math.floor(playerY - r), maxY = (int) Math.floor(playerY + r);
            for (int cy = minY; cy <= maxY; cy++) {
                for (int cx = minX; cx <= maxX; cx++) {
                    if (!isSolidForPlayer(m, cx, cy)) continue;
                    double nearX = Math.clamp(playerX, cx, cx + 1.0), nearY = Math.clamp(playerY, cy, cy + 1.0);
                    double ddx = playerX - nearX, ddy = playerY - nearY;
                    double d2 = ddx * ddx + ddy * ddy;
                    if (d2 >= r * r) continue;
                    if (d2 > 1e-12) {
                        double d = Math.sqrt(d2), push = (r - d) / d;
                        playerX += ddx * push;
                        playerY += ddy * push;
                    }
                    else {
                        double left = playerX - cx, right = cx + 1.0 - playerX;
                        double up = playerY - cy, down = cy + 1.0 - playerY;
                        double best = Math.min(Math.min(left, right), Math.min(up, down));
                        if (best == left) playerX = cx - r;
                        else if (best == right) playerX = cx + 1.0 + r;
                        else if (best == up) playerY = cy - r;
                        else playerY = cy + 1.0 + r;
                    }
                    moved = true;
                }
            }
            if (!moved) break;
        }
    }
    //endregion

    //region Rendering
    //region Frame Rendering
    private static final int FRAME_BUFFERS = 3;
    private BufferedImage[] frameImages;
    private int[][] framePixels;
    private volatile int publishedFrame, paintingFrame = -1;
    private void initFrameBuffers() {
        frameImages = new BufferedImage[FRAME_BUFFERS];
        framePixels = new int[FRAME_BUFFERS][];
        frameImages[0] = bufferedImage;
        framePixels[0] = pixels;
        for (int i = 1; i < FRAME_BUFFERS; i++) {
            frameImages[i] = new BufferedImage(bufferedImage.getWidth(), bufferedImage.getHeight(), BufferedImage.TYPE_INT_RGB);
            framePixels[i] = ((DataBufferInt) frameImages[i].getRaster().getDataBuffer()).getData();
        }
        publishedFrame = 0;
        paintingFrame = -1;
    }
    private int composingFrame;
    private void beginFrame() {
        int busy = paintingFrame;
        int next = 0;
        while (next == publishedFrame || next == busy) next++;
        composingFrame = next;
        bufferedImage = frameImages[next];
        pixels = framePixels[next];
    }
    private void publishFrame() { publishedFrame = composingFrame; }

    @Override protected void paintComponent(Graphics graphics) {
        int index;
        do { index = publishedFrame; paintingFrame = index; } while (index != publishedFrame);
        try { paintFrame(graphics, frameImages[index]); }
        finally { paintingFrame = -1; }
    }
    private void paintFrame(Graphics graphics, BufferedImage frame) {
        int panelWidth = getWidth();
        int panelHeight = getHeight();
        int imageWidth = frame.getWidth();
        int imageHeight = frame.getHeight();

        double scaleX = (double) panelWidth / imageWidth;
        double scaleY = (double) panelHeight / imageHeight;
        double scale = Math.min(scaleX, scaleY);

        int drawWidth = (int) (imageWidth * scale);
        int drawHeight = (int) (imageHeight * scale);

        int drawX = (panelWidth - drawWidth) / 2;
        int drawY = (panelHeight - drawHeight) / 2;

        Graphics2D g2d = (Graphics2D) graphics.create();
        g2d.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
        g2d.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_SPEED);
        g2d.setColor(Color.BLACK);
        if (drawX > 0) { g2d.fillRect(0, 0, drawX, panelHeight); g2d.fillRect(drawX + drawWidth, 0, panelWidth - drawX - drawWidth, panelHeight); }
        if (drawY > 0) { g2d.fillRect(drawX, 0, drawWidth, drawY); g2d.fillRect(drawX, drawY + drawHeight, drawWidth, panelHeight - drawY - drawHeight); }
        if (drawWidth < panelWidth - 2 * drawX || drawHeight < panelHeight - 2 * drawY) g2d.fillRect(0, 0, panelWidth, panelHeight);   // rounding left a gap: clear everything once
        g2d.drawImage(frame, drawX, drawY, drawWidth, drawHeight, null);
        g2d.dispose();
    }
    private int[] pauseSnapshot;
    private int pauseSnapshotKey;
    private void render() {
        beginFrame();
        try { renderComposed(); }
        finally {
            publishFrame();
            recordRenderedFrame();
        }
    }
    private void recordRenderedFrame() {
        long now = System.nanoTime();
        if (fpsWindowStartNanos == 0) {
            fpsWindowStartNanos = now;
            fpsFrameCount = 1;
            return;
        }
        fpsFrameCount++;
        long elapsed = now - fpsWindowStartNanos;
        if (elapsed >= 500_000_000L) {
            framesPerSecond = (int) Math.round(fpsFrameCount * 1_000_000_000.0 / elapsed);
            fpsFrameCount = 0;
            fpsWindowStartNanos = now;
        }
    }
    private void renderComposed() {
        applyRenderQuality();
        boolean frozen = isPaused && pauseFreezesWorld;
        int snapshotKey = java.util.Objects.hash(Fov.degrees(), renderEngineId, renderFrame.renderWidth, renderFrame.renderHeight, renderFrame.quality, GpuRuntime.isEnabled());
        if (frozen && pauseSnapshot != null && pauseSnapshotKey == snapshotKey && pauseSnapshot.length == pixels.length) System.arraycopy(pauseSnapshot, 0, pixels, 0, pixels.length);
        else {
            renderSelectedEngine();
            if (frozen) { pauseSnapshot = pixels.clone(); pauseSnapshotKey = snapshotKey; }
            else pauseSnapshot = null;
        }
        updateElapsed();
        if (hudVisible) drawStatusHud();
        syncMiniMap();
        if (miniMapVisible) {
            if (miniMap.fogEnabled()) {
                if (miniMap.fogVisible()) miniMap.drawFogMiniMap();
            } else miniMap.drawMiniMap();
        }
        paintModules();
        if (isPaused) drawPauseMenu();
        if (transition.active()) transition.drawEffects(bufferedImage, floorCount());
    }
    private void syncRenderer(RenderFrame renderFrame) {
        renderFrame.bufferedImage = bufferedImage;
        renderFrame.cameraAngle = cameraAngle + transition.landingShake();
        renderFrame.cameraHeight = Math.clamp(cameraHeight + transition.stepHeightOffset(), 0.05, 0.95);
        renderFrame.cameraPitch = cameraPitch + transition.stepPitchOffset();
        renderFrame.cameraXCache = cameraXCache;
        renderFrame.ceilingTexture = ceilingTexture;
        renderFrame.finishTexture = finishTexture;
        renderFrame.floorTexture = floorTexture;
        renderFrame.outputWidth = RCJMS.GAME_WIDTH;
        renderFrame.outputHeight = RCJMS.GAME_HEIGHT;
        renderFrame.quality = RenderEngines.renderEngineQuality;
        renderFrame.map = map;
        renderFrame.map3D = map3D;
        renderFrame.currentFloor = currentFloor;
        renderFrame.pixels = pixels;
        renderFrame.playerX = playerX;
        renderFrame.playerY = playerY;
        renderFrame.renderHeight = renderHeight;
        renderFrame.renderImage = renderImage;
        renderFrame.renderPixels = renderPixels;
        renderFrame.renderWidth = renderWidth;
        renderFrame.renderWorkers = renderWorkers;
        renderFrame.wallTexture = wallTexture;
    }
    private void renderSelectedEngine() {
        syncRenderer(renderFrame);
        RenderEngine engine = resolveRenderEngine();
        engine.render(renderFrame);
    }
    private void copyRenderBuffer() {
        renderFrame.copyToOutput();
    }
    //endregion
    //region Render Engine
    public RenderEngine resolveRenderEngine() {
        return RenderEngines.find(renderEngineId);
    }
    private static RenderEngine currentEngine() { return RenderEngines.find(renderEngineId); }
    public static int getRenderEngine() { return RenderEngines.indexOf(renderEngineId); }
    public static void setRenderEngine(int index) { renderEngineId = RenderEngines.idAt(index); }
    public static String getRenderEngineId() { return renderEngineId; }
    public static void setRenderEngineId(String id) {
        RenderEngine engine = RenderEngines.find(id);
        if (engine != null) renderEngineId = engine.id();
    }
    public static float[] spriteLight(double distance) {
        return currentEngine().spriteLight(distance);
    }
    //endregion
    //region Render Quality
    public static double getRenderScale() { return renderScale; }
    public static void setRenderScale(double scale) { renderScale = Math.clamp(scale, 0.1, 1.0); }
    public static int getRenderEngineQuality() { return renderQualitySetting; }
    public static void setRenderEngineQuality(int quality) {
        renderQualitySetting = Math.clamp(quality, 0, RenderEngines.QUALITY_AUTO);
        if (renderQualitySetting != RenderEngines.QUALITY_AUTO) RenderEngines.renderEngineQuality = renderQualitySetting;
    }
    private void applyRenderQuality() {
        double scale = renderScale;
        if (renderQualitySetting == RenderEngines.QUALITY_AUTO) {
            double level = autoRender.level();
            RenderEngines.renderEngineQuality = AutoRenderController.tierFor(level);
            scale = AutoRenderController.scaleFor(level);
        }
        resizeRenderBuffers(scale);
    }
    private void resizeRenderBuffers(double scale) {
        int w = Math.max(1, (int) Math.round(RCJMS.GAME_WIDTH * scale));
        int h = Math.max(1, (int) Math.round(RCJMS.GAME_HEIGHT * scale));
        if (w == renderWidth && h == renderHeight) return;
        renderWidth = w;
        renderHeight = h;
        renderImage = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        renderPixels = ((DataBufferInt) renderImage.getRaster().getDataBuffer()).getData();
        cameraXCache = buildCameraXCache();
    }
    private double[] buildCameraXCache() {
        double[] values = new double[renderWidth];
        for (int x = 0; x < values.length; x++) values[x] = 2.0 * x / (double) values.length - 1.0;
        return values;
    }
    public static boolean isVSyncEnabled() { return vsync; }
    public static void setVSyncEnabled(boolean enabled) { vsync = enabled; }
    //endregion
    //region Showcase Frame
    public void setShowcaseCamera(double x, double y, double angle, double pitch, double eyeHeight) {
        playerX = x;
        playerY = y;
        cameraAngle = angle;
        cameraPitch = pitch;
        cameraHeight = Math.clamp(eyeHeight, 0.05, 0.95);
    }
    public BufferedImage renderShowcaseFrame() {
        applyRenderQuality();
        renderSelectedEngine();
        copyRenderBuffer();
        return bufferedImage;
    }
    public void releaseShowcase() { renderWorkers.shutdown(); }
    //endregion
    //endregion

    //region Loading
    private boolean isBusy() { return busyWorker != null; }
    private void onLoadingFinished() {
        releaseInput();
        notifyRunStart();
    }
    private void prepareRenderer() {
        applyRenderQuality();
        syncRenderer(renderFrame);
        resolveRenderEngine().prepare(renderFrame);
    }
    private void startNextBusyWork() {
        Runnable work = pendingWork;
        if (work != null) {
            pendingWork = null;
            startBusy(work);
        }
        else if (renderPrepPending) {
            renderPrepPending = false;
            startBusy(this::prepareRenderer);
        }
    }
    private void startBusy(Runnable work) {
        busyWorker = new Thread(() -> {
            try { work.run(); }
            catch (Throwable ignored) { }
        }, "game-background-work");
        busyWorker.setDaemon(true);
        busyWorker.start();
    }
    //endregion

    //region HUD
    //region Overlay Data
    private void updateElapsed() { elapsedSeconds = ((isPaused && pauseFreezesWorld ? pauseStartTime : System.currentTimeMillis()) - gameStartTime - pausedTime) / 1000; }
    private void drawStatusHud() {
        Hud.Badge seed = isCustomMap ? null : new Hud.Badge("Seed" + ": " + mazeSeedText, Hud.SEED_COLOR);
        Hud.Badge floor = hasFloors() ? new Hud.Badge("Floor" + ": " + (currentFloor + 1) + "/" + map3D.length, Hud.FLOOR_COLOR) : null;
        Hud.Badge fps = new Hud.Badge("FPS: " + framesPerSecond, Color.WHITE);
        hud.drawStatus(bufferedImage, elapsedSeconds, seed, floor, fps);
    }
    //endregion
    //region Pause Menu
    private void drawPauseMenu() {
        Graphics2D g2d = bufferedImage.createGraphics();
        try {
            pauseMenu.setStatus(hudVisible, Project.Net.NetSession.current());
            pauseMenu.paint(g2d, bufferedImage.getWidth(), bufferedImage.getHeight());
        }
        finally { g2d.dispose(); }
    }
    private void onPauseItem(PauseMenuState.Item item) {
        switch (item) {
            case RESUME -> setPaused(false);
            case RESTART -> restartGame();
            case UDP_SETTINGS -> { }
            case TOGGLE_HUD -> hudVisible = !hudVisible;
            case MAIN_MENU -> returnToMainMenu();
            default -> { }
        }
    }
    private void returnToMainMenu() {
        isGameRunning = false;
        showCursor();
        RCJMS.instance.changeView(RCJMS.instance.mainMenuView = new MainMenuView(), "Main Menu");
        gameThread.interrupt();
    }
    //endregion
    //endregion

    //region Floor Transitions
    private void handleStairs(int cellType) {
        boolean onStairsNow = cellType == 3 || cellType == 4;

        if (onStairsNow && !onStairsLastFrame && !transition.active()) {
            int targetFloor = currentFloor;
            if (cellType == 3 && currentFloor < map3D.length - 1) targetFloor = currentFloor + 1;
            else if (cellType == 4 && currentFloor > 0) targetFloor = currentFloor - 1;

            if (targetFloor != currentFloor) {
                transition.beginClimb(currentFloor, targetFloor, playerX, playerY);
                hasLastMousePos = false;
            }
        }
        onStairsLastFrame = onStairsNow;
    }
    //endregion

    //region Maze
    //region Maze Generation
    private long chooseSeed() {
        mazeSeedText = customSeed != null ? customSeed : SeedUtil.randomSeed();
        return SeedUtil.toLong(mazeSeedText);
    }
    private void applyShared(MazeData data) {
        mazeSeedText = data.seed();
        customSeed = data.seed();
        MAZE_MODE = MazeGenerator.FinishMode.values()[Math.clamp(data.finishMode(), 0, MazeGenerator.FinishMode.values().length - 1)];
        MAZE_HAS_FLOORS = data.hasFloors();
        MAZE_FLOORS = data.floors();
        requestedWidth = data.width();
        requestedHeight = data.height();
        mazeGenerator = null;
        mazeGenerator3D = null;
        currentFloor = 0;
        if (data.hasFloors()) {
            map3D = new int[data.floors()][][];
            for (int f = 0; f < data.floors(); f++) {
                map3D[f] = copyCells(data.cells()[f]);
            }
            map = map3D[0];
        }
        else {
            map3D = null;
            map = copyCells(data.cells()[0]);
        }
    }
    private static int[][] copyCells(int[][] cells) {
        int[][] copy = new int[cells.length][];
        for (int y = 0; y < cells.length; y++) copy[y] = cells[y].clone();
        return copy;
    }

    private void regenerateMaze() {
        LevelSpec level = pendingLevel;
        pendingLevel = null;
        int width = level != null ? level.width() : mapWidth();
        int height = level != null ? level.height() : mapHeight();
        if (level != null) {
            if (level.finish() != null) MAZE_MODE = level.finish();
            MAZE_HAS_FLOORS = level.floors() > 1;
            MAZE_FLOORS = MAZE_HAS_FLOORS ? level.floors() : 1;
            customSeed = level.seed();
            requestedWidth = width;
            requestedHeight = height;
        }
        if (sharedMaze != null) applyShared(sharedMaze);
        else if (MAZE_HAS_FLOORS) {
            mazeGenerator3D = new MazeGenerator3D(width, height, MAZE_FLOORS, chooseSeed());
            map3D = mazeGenerator3D.generate(MAZE_MODE);
            currentFloor = 0;
            map = map3D[currentFloor];
        }
        else {
            map3D = null;
            currentFloor = 0;
            mazeGenerator = new MazeGenerator(width, height, chooseSeed());
            map = mazeGenerator.generate(MAZE_MODE);
        }

        playerX = playerY = 1.5;
        cameraAngle = cameraPitch = 0;
        miniMap.resetFog();
        gameStartTime = System.currentTimeMillis();
        pausedTime = 0;
        onStairsLastFrame = false;
        transition.end();
        renderPrepPending = true;
    }
    private boolean hasFloors() { return map3D != null && map3D.length > 1; }
    private int floorCount() { return map3D == null ? 1 : map3D.length; }
    private int mapWidth() { return map[0].length; }
    private int mapHeight() { return map.length; }
    //endregion
    //region Restart
    private void restartGame() { restartGame(null); }
    private void restartGame(LevelSpec level) {
        if (isPaused) {
            pausedTime += System.currentTimeMillis() - pauseStartTime;
            isPaused = false;
            hideCursor();
        }
        if (isCustomMap) {
            try {
                isGameRunning = false;
                GameView gameView = sharedMaze != null ? new GameView(sharedMaze)
                        : new GameView(customFloorsForRestart);
                gameView.setFogOfWarMinimap(miniMap.fogEnabled());
                RCJMS.instance.changeView(gameView, "Raycast Me!");
                gameThread.interrupt();
                gameView.start();
            } catch (IOException exception) { throw new RuntimeException(exception); }
            return;
        }
        pendingLevel = level;
        pendingWork = this::regenerateMaze;
    }
    record LevelSpec(int width, int height, int floors, String seed, MazeGenerator.FinishMode finish) {}
    //endregion
    //endregion

    //region Mini Map Bridge
    static double uiScale() { return RCJMS.GAME_WIDTH / (double) RCJMS.SCREEN_WIDTH; }
    public void setFogOfWarMinimap(boolean enabled) { miniMap.setFogEnabled(enabled); }
    private void syncMiniMap() {
        miniMap.sync(pixels, bufferedImage, map, playerX, playerY, cameraAngle, currentFloor, floorCount());
    }
    public static volatile java.util.function.IntFunction<java.util.List<MiniMapMarker>> miniMapMarkers;
    public record MiniMapMarker(double x, double y, int color, String label) {}
    //endregion

    //region Module Hooks
    private void notifyRunStart() { eachModule(feature -> feature.onRunStart(gameContext)); }
    private void notifyRunFinish() { eachModule(feature -> feature.onRunFinish(gameContext)); }
    private void notifyPause(boolean paused) { eachModule(feature -> feature.onPauseChanged(gameContext, paused)); }
    private void notifyUpdate(double seconds) { eachModule(feature -> feature.update(gameContext, seconds)); }
    private boolean notifyKey(KeyEvent keyEvent, boolean down) {
        boolean[] consumed = {false};
        eachModule(feature -> {
            if (!consumed[0] && feature.onKey(gameContext, keyEvent, down)) consumed[0] = true;
        });
        return consumed[0];
    }
    private void eachModule(java.util.function.Consumer<GameModule> action) {
        for (GameModule feature : features) {
            if (brokenModules.contains(feature)) continue;
            try {
                action.accept(feature);
                moduleFailures.remove(feature);
            }
            catch (RuntimeException ignored) {
                int failures = moduleFailures.merge(feature, 1, Integer::sum);
                if (failures >= MODULE_FAILURE_LIMIT) {
                    brokenModules.add(feature);
                    moduleFailures.remove(feature);
                }
            }
        }
    }
    private void paintModules() {
        int width = bufferedImage.getWidth(), height = bufferedImage.getHeight();
        Graphics2D g2d = bufferedImage.createGraphics();
        try {
            if (hudVisible) eachModule(feature -> feature.paintHud(gameContext, g2d, width, height));
            drawFlash(g2d, width, height);
        } finally { g2d.dispose(); }
        eachModule(feature -> feature.postProcess(gameContext, pixels, width, height));
    }
    private void drawFlash(Graphics2D g2d, int width, int height) {
        String text = flashText;
        if (text.isEmpty() || System.currentTimeMillis() >= flashUntilMillis) return;
        g2d.setFont(SMALL_SANS_FONT);
        FontMetrics metrics = g2d.getFontMetrics();
        int textWidth = metrics.stringWidth(text);
        int x = (width - textWidth) / 2, baseline = height - 24;
        g2d.setColor(new Color(0, 0, 0, 170));
        g2d.fillRoundRect(x - 10, baseline - metrics.getAscent() - 4, textWidth + 20, metrics.getHeight() + 8, 12, 12);
        g2d.setColor(Color.WHITE);
        g2d.drawString(text, x, baseline);
    }
    private final class ModuleContext implements GameContext {
        @Override public double playerX() { return playerX; }
        @Override public double playerY() { return playerY; }
        @Override public double cameraAngle() { return cameraAngle; }
        @Override public double cameraPitch() { return cameraPitch + transition.stepPitchOffset(); }
        @Override public double eyeHeight() { return Math.clamp(cameraHeight + transition.stepHeightOffset(), 0.05, 0.95); }
        @Override public void moveTo(double x, double y, double angle) { playerX = x; playerY = y; cameraAngle = angle; }
        @Override public int[][] map() { return map; }
        @Override public int[][] floorMap(int floor) { return map3D == null ? map : map3D[floor]; }
        @Override public int currentFloor() { return currentFloor; }
        @Override public int floorCount() { return map3D == null ? 1 : map3D.length; }
        @Override public boolean hasFloors() { return GameView.this.hasFloors(); }
        @Override public int mazeWidth() { return mapWidth(); }
        @Override public int mazeHeight() { return mapHeight(); }
        @Override public boolean isPaused() { return isPaused; }
        @Override public double elapsedSeconds() { return elapsedSeconds; }
        @Override public String seed() { return isCustomMap ? "" : mazeSeedText; }
        @Override public boolean isCustomMap() { return isCustomMap; }
        @Override public boolean fogOfWar() { return miniMap.fogEnabled(); }
        @Override public int finishMode() { return MAZE_MODE.ordinal(); }
        @Override public void startSeeded(String seed, int width, int height, int floors, boolean hasFloors, boolean fog, int finishMode) {
            if (isCustomMap) return;
            sharedMaze = null;
            String normalized = SeedUtil.normalize(seed);
            setFogOfWarMinimap(fog);
            MazeGenerator.FinishMode finish = MazeGenerator.FinishMode.values()[Math.clamp(finishMode, 0, MazeGenerator.FinishMode.values().length - 1)];
            restartGame(new LevelSpec(width, height, hasFloors ? Math.max(2, floors) : 1, normalized.isEmpty() ? null : normalized, finish));
        }
        @Override public void flash(String text) {
            flashText = text == null ? "" : text;
            flashUntilMillis = System.currentTimeMillis() + 2500;
        }
        @Override public void restart() { restartGame(); }
        @Override public void useMaze(MazeData maze, boolean fog) {
            setFogOfWarMinimap(fog);
            sharedMaze = maze;
            restartGame();
        }
        @Override public void clearMaze() { sharedMaze = null; }
        @Override public MazeData currentMaze() {
            if (!isCustomMap && sharedMaze == null) return null;
            int[][][] cells = map3D != null ? map3D : new int[][][]{map};
            int[][][] cellCopy = new int[cells.length][][];
            for (int f = 0; f < cells.length; f++) cellCopy[f] = copyCells(cells[f]);
            return new MazeData(isCustomMap ? MazeData.CUSTOM_SEED : mazeSeedText, mapWidth(), mapHeight(), cellCopy.length,
                    cellCopy.length > 1, MAZE_MODE.ordinal(), cellCopy);
        }
        @Override public boolean hudVisible() { return hudVisible; }
        @Override public void setHudVisible(boolean visible) { hudVisible = visible; }
    }
    //endregion

}