package Project.MainMenu;

import Project.Gpu.GpuRuntime;
import Project.Net.MazeSpec;
import Project.Credits.CreditsView;
import Project.MapEditor.MapEditorView;
import Project.RCJMS;
import Project.TextureEditor.TextureEditorView;
import Project.Game.*;
import Project.Helpers.*;
import Project.StyleUI.*;

import javax.swing.*;
import java.awt.*;
import java.awt.event.*;
import java.awt.geom.*;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Random;
import java.util.concurrent.Callable;

public class MainMenuView extends JPanel {
    //region Variables
    //region Drift Constants
    private static final long IDLE_BEFORE_DRIFT_MS = 15_000;
    private static final double DRIFT_CENTER_X = 480, DRIFT_CENTER_Y = 343;
    private static final double DRIFT_SPEED_MIN = 22, DRIFT_SPEED_MAX = 38;
    private static final double DRIFT_SPIN = 0.8;
    private static final double LINEAR_DAMPING = 0.25, SPIN_DAMPING = 0.35;
    private static final double KICK_THRESHOLD = 6, KICK_COOLDOWN = 0.3;
    private static final double KICK_SPEED_MIN = 24, KICK_SPEED_MAX = 34, KICK_SPIN = 0.9;
    private static final double WALL_BOUNCE = 0.6, BODY_BOUNCE = 0.55;
    private static final double MAX_DRIFT_SPEED = 60, MAX_DRIFT_SPIN = 2.5;
    private static final double RETURN_STIFFNESS = 28, RETURN_DAMPING = 8.5;
    private static final double WALL_MARGIN = 4, PHYSICS_STEP = 1.0 / 120;
    private static final int COLLISION_PASSES = 3;
    //endregion
    //region Title Constants
    private static final float TITLE_FONT_SIZE = 55f;
    private static final double TITLE_BOX_WIDTH = 400, TITLE_BOX_HEIGHT = 126;
    private static final double TITLE_CENTER_X = 480, TITLE_CENTER_Y = 81;
    private static final int TITLE_DEPTH = 6;
    private static final double TITLE_PULSE = 0.06, TITLE_ROTATION = 0.05;
    //endregion
    //region Physics State
    private final ArrayList<Body> bodies = new ArrayList<>();
    private final HashMap<JComponent, Body> bodyByComponent = new HashMap<>();
    private Phase phase = Phase.REST;
    private long lastActivityMillis = System.currentTimeMillis();
    private long lastPhysicsNanos = System.nanoTime();
    private final AWTEventListener activityListener = this::noteActivity;
    //endregion
    //region Screen State
    private Screen screen = Screen.MAIN;
    private final ArrayList<MainMenuPanel> screens = new ArrayList<>();
    private final ArrayList<JComponent> mainComponents = new ArrayList<>();
    private final MazeSettingsPanel maze;
    private final MainMenuPlayScreen playScreen;
    private final MainMenuSettingsScreen settingsScreen;
    private final MainMenuControlsScreen controlsScreen;
    private final MainMenuMultiplayerScreen multiplayerScreen;
    //endregion
    //region Window State
    private static final Color DIM = new Color(0, 0, 0, 120);
    private static final long MENU_CLOCK_START = System.nanoTime();
    private final Style currentStyle = Style.FLAT;
    private final EmberBackground menuTheme = new EmberBackground();
    private boolean fullscreen = false;
    private int windowWidth = RCJMS.SCREEN_WIDTH;
    private int windowHeight = RCJMS.SCREEN_HEIGHT;
    //endregion
    //region Menu Components
    private final MainMenuCanvas canvas = new MainMenuCanvas(RCJMS.SCREEN_WIDTH, RCJMS.SCREEN_HEIGHT);
    private final MenuTitle title = new MenuTitle("RCJMS - mini", Animated3DText.AnimationType.ROTATE);
    private final StyledLabel tagline = new StyledLabel(currentStyle, "Find the finish in a first-person maze", false, false);
    private final StyledButton playButton = createButton("PLAY");
    private final StyledButton mapEditorButton = createButton("MAP EDITOR");
    private final StyledButton textureEditorButton = createButton("TEXTURE EDITOR");
    private final StyledButton settingsButton = createButton("SETTINGS");
    private final StyledButton creditsButton = createButton("CREDITS");
    private final StyledButton exitButton = createButton("QUIT");
    private final StyledButton controlsButton = createButton("CONTROLS");
    private final StyledButton multiplayerButton = createButton("Multiplayer");
    //endregion
    private final Random random = new Random();
    private final Timer starTimer;
    private volatile boolean gameStarting;
    //endregion

    //region Constructors
    public MainMenuView() {
        applySavedSettings();
        setPreferredSize(new Dimension(RCJMS.SCREEN_WIDTH, RCJMS.SCREEN_HEIGHT));
        setLayout(null);

        maze = new MazeSettingsPanel(this);
        playScreen = new MainMenuPlayScreen(this);
        settingsScreen = new MainMenuSettingsScreen(this);
        controlsScreen = new MainMenuControlsScreen(this);
        multiplayerScreen = new MainMenuMultiplayerScreen(this);
        screens.add(playScreen);
        screens.add(multiplayerScreen);
        screens.add(settingsScreen);
        screens.add(controlsScreen);

        setupTitle();
        tagline.setForeground(new Color(200, 200, 215));
        setupMainButtons();
        addMainComponents();
        for (MainMenuPanel panel : screens) add(panel);
        installKeys();
        showScreen(Screen.MAIN);

        starTimer = new Timer(16, _ -> { updateDrift(); repaint(); });
        starTimer.start();
    }
    //endregion

    //region Window
    @Override public void addNotify() {
        super.addNotify();
        if (starTimer != null && !starTimer.isRunning()) starTimer.start();
        Toolkit.getDefaultToolkit().addAWTEventListener(activityListener,
                AWTEvent.MOUSE_EVENT_MASK | AWTEvent.MOUSE_MOTION_EVENT_MASK | AWTEvent.KEY_EVENT_MASK);
    }
    @Override public void removeNotify() {
        Toolkit.getDefaultToolkit().removeAWTEventListener(activityListener);
        if (starTimer != null && starTimer.isRunning()) starTimer.stop();
        super.removeNotify();
    }
    public void syncFullscreen(boolean value) {
        fullscreen = value;
        settingsScreen.syncFullscreen(value);
    }
    public int screenWidth() { return RCJMS.SCREEN_WIDTH; }
    public int screenHeight() { return RCJMS.SCREEN_HEIGHT; }
    public Style style() { return currentStyle; }
    public int windowWidth() { return windowWidth; }
    public boolean isFullscreen() { return fullscreen; }
    public void applyFullscreen(boolean value) {
        fullscreen = value;
        RCJMS.instance.setFullscreen(value, false);
    }
    public void setWindowSize(int width, int height) {
        windowWidth = width;
        windowHeight = height;
        RCJMS.GAME_WIDTH = width;
        RCJMS.GAME_HEIGHT = height;
        if (!fullscreen) applyWindowSize(width, height);
        saveSettings();
    }
    private void applyWindowSize(int width, int height) {
        if (fullscreen) return;
        JFrame frame = RCJMS.instance;
        if (frame == null) return;
        frame.setSize(width, height);
        frame.setLocationRelativeTo(null);
        frame.revalidate();
        frame.repaint();
    }
    @Override public void doLayout() {
        if (!canvas.measure(this)) return;
        if (canvas.sizeChanged(this)) canvas.resetStyleUi(this);
        for (MainMenuPanel panel : screens) panel.setBounds(0, 0, getWidth(), getHeight());
        fitTitle();
        canvas.text(tagline, 16, 230, 146, 500, 24);
        record(tagline, 230, 146, 500, 24);
        record(playButton, 320, 186, 320, 60);
        record(mapEditorButton, 320, 256, 320, 42);
        record(textureEditorButton, 320, 306, 320, 42);
        record(settingsButton, 320, 356, 320, 42);
        record(creditsButton, 320, 406, 320, 42);
        record(exitButton, 320, 462, 320, 38);
        record(controlsButton, 20, 486, 170, 34);
        record(multiplayerButton, 20, 442, 170, 34);
        applyBodies();
    }
    //endregion

    //region Rendering
    @Override protected void paintComponent(Graphics graphics) {
        super.paintComponent(graphics);
        if (!canvas.measure(this)) return;

        Graphics2D g2d = (Graphics2D) graphics.create();
        try {
            g2d.setColor(Color.BLACK);
            g2d.fillRect(0, 0, getWidth(), getHeight());
            g2d.translate(canvas.x(0), canvas.y(0));
            g2d.scale(canvas.scale(), canvas.scale());
            menuTheme.paintBase(g2d, RCJMS.SCREEN_WIDTH, RCJMS.SCREEN_HEIGHT, (System.nanoTime() - MENU_CLOCK_START) / 1e9);
            if (screen != Screen.MAIN) {
                g2d.setColor(DIM);
                g2d.fillRect(0, 0, RCJMS.SCREEN_WIDTH, RCJMS.SCREEN_HEIGHT);
            }
        }
        catch (RuntimeException | Error ignored) { }
        finally { g2d.dispose(); }
    }
    @Override protected void paintChildren(Graphics graphics) {
        Component[] children = getComponents();
        for (int i = children.length - 1; i >= 0; i--) {
            Component child = children[i];
            if (!child.isVisible()) continue;
            Body body = bodyByComponent.get(child);
            if (body != null && body.angle != 0) {
                Graphics2D g2d = (Graphics2D) graphics.create();
                try {
                    g2d.translate(child.getX() + child.getWidth() / 2.0, child.getY() + child.getHeight() / 2.0);
                    g2d.rotate(body.angle);
                    g2d.translate(-child.getWidth() / 2.0, -child.getHeight() / 2.0);
                    child.paint(g2d);
                } finally { g2d.dispose(); }
            } else {
                Graphics gCopy = graphics.create(child.getX(), child.getY(), child.getWidth(), child.getHeight());
                try { child.paint(gCopy); }
                finally { gCopy.dispose(); }
            }
        }
    }
    //endregion

    //region Screens
    private enum Screen { MAIN, PLAY, SETTINGS, CONTROLS, MULTIPLAYER }
    public void showMain() { showScreen(Screen.MAIN); }
    private void showScreen(Screen next) {
        screen = next;
        for (JComponent component : mainComponents) component.setVisible(next == Screen.MAIN);
        playScreen.setVisible(next == Screen.PLAY);
        settingsScreen.setVisible(next == Screen.SETTINGS);
        controlsScreen.setVisible(next == Screen.CONTROLS);
        multiplayerScreen.setVisible(next == Screen.MULTIPLAYER);
        MainMenuPanel host = mazeHost(next);
        if (host != null) {
            maze.refresh();
            maze.attachTo(host);
        }
        if (next == Screen.SETTINGS) settingsScreen.refresh();
        repaint();
    }
    private MainMenuPanel mazeHost(Screen next) {
        return switch (next) {
            case PLAY -> playScreen;
            case MULTIPLAYER -> multiplayerScreen;
            default -> null;
        };
    }
    private void setupMainButtons() {
        playButton.addActionListener(_ -> showScreen(Screen.PLAY));
        settingsButton.addActionListener(_ -> showScreen(Screen.SETTINGS));
        controlsButton.addActionListener(_ -> showScreen(Screen.CONTROLS));
        multiplayerButton.addActionListener(_ -> showScreen(Screen.MULTIPLAYER));
        mapEditorButton.addActionListener(_ -> RCJMS.instance.changeView(RCJMS.instance.mapEditorView = new MapEditorView(), "Map Editor"));
        textureEditorButton.addActionListener(_ -> {
            try { RCJMS.instance.changeView(RCJMS.instance.textureEditorView = new TextureEditorView(), "Texture Editor"); }
            catch (IOException exception) { throw new RuntimeException(exception); }
        });
        creditsButton.addActionListener(_ -> RCJMS.instance.changeView(RCJMS.instance.creditsView = new CreditsView(), "Credits"));
        exitButton.addActionListener(_ -> RCJMS.quit());
    }
    private void installKeys() {
        InputMap inputMap = getInputMap(WHEN_IN_FOCUSED_WINDOW);
        ActionMap actionMap = getActionMap();
        inputMap.put(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), "menuBack");
        inputMap.put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), "menuConfirm");
        actionMap.put("menuBack", new AbstractAction() {
            @Override public void actionPerformed(ActionEvent actionEvent) { if (screen != Screen.MAIN) showScreen(Screen.MAIN); }
        });
        actionMap.put("menuConfirm", new AbstractAction() {
            @Override public void actionPerformed(ActionEvent actionEvent) { if (screen == Screen.PLAY) startGame(); }
        });
    }
    private void addMainComponents() {
        mainComponents.add(title);
        mainComponents.add(tagline);
        mainComponents.add(playButton);
        mainComponents.add(mapEditorButton);
        mainComponents.add(textureEditorButton);
        mainComponents.add(settingsButton);
        mainComponents.add(creditsButton);
        mainComponents.add(exitButton);
        mainComponents.add(controlsButton);
        mainComponents.add(multiplayerButton);
        for (JComponent component : mainComponents) add(component);
    }
    private StyledButton createButton(String key) {
        StyledButton button = new MenuButton(currentStyle, key);
        button.setFocusable(false);
        return button;
    }
    private static final class MenuButton extends StyledButton {
        double angle;

        MenuButton(Style style, String text) { super(style, text); }

        @Override public boolean contains(int x, int y) { return hitsRotated(this, angle, x, y); }
    }
    //endregion

    //region Game Start
    public void startGame() {
        maze.saveMazeSettings();
        final int width, height, finish, layers;
        final String seed;
        final boolean fog, hasFloors;
        try {
            width = maze.mazeWidth();
            height = maze.mazeHeight();
            finish = maze.finishMode();
            seed = maze.seed();
            layers = maze.layers();
            fog = maze.fogMinimap();
            hasFloors = maze.hasFloors();
        }
        catch (NumberFormatException exception) {
            JOptionPane.showMessageDialog(this, "Maze size must be a number.", "Invalid Input", JOptionPane.ERROR_MESSAGE);
            return;
        }
        launchGame(() -> createGameView(width, height, finish, seed, layers, hasFloors), fog, "maze-loader");
    }
    public void startRace(MazeSpec spec, Project.Helpers.MazeData maze) {
        launchGame(() -> new GameView(maze), spec.fog(), "race-loader");
    }
    private void launchGame(Callable<GameView> create, boolean fog, String threadName) {
        if (gameStarting) return;
        gameStarting = true;
        Thread loader = new Thread(() -> {
            try {
                GameView gameView = create.call();
                gameView.setFogOfWarMinimap(fog);
                SwingUtilities.invokeLater(() -> {
                    RCJMS.instance.changeView(RCJMS.instance.gameView = gameView, "RayCast Me!");
                    gameView.start();
                    gameStarting = false;
                });
            }
            catch (Exception | Error exception) {
                SwingUtilities.invokeLater(() -> {
                    gameStarting = false;
                    JOptionPane.showMessageDialog(this, "Maze size must be a number.", "Invalid Input", JOptionPane.ERROR_MESSAGE);
                });
            }
        }, threadName);
        loader.setDaemon(true);
        loader.start();
    }

    MazeSettingsPanel maze() { return maze; }
    private GameView createGameView(int width, int height, int finish, String seed, int floors, boolean hasFloors) throws IOException {
        if (hasFloors) return seed == null ? new GameView(width, height, finish, floors) : new GameView(width, height, finish, seed, floors);
        return seed == null ? new GameView(width, height, finish) : new GameView(width, height, finish, seed);
    }
    //endregion

    //region Settings
    public void saveSettings() {
        try { SaveData.saveSettings(GameView.getRenderScale(), GameView.isVSyncEnabled(), GameView.getRenderEngineId(), GameView.getRenderEngineQuality(), windowWidth, windowHeight, fullscreen, GpuRuntime.isEnabled()); }
        catch (IOException ignored) { }
    }
    private void applySavedSettings() {
        SaveData.Data savedData = SaveData.loadSettings();
        GameView.setRenderScale(savedData.renderScale);
        GameView.setVSyncEnabled(savedData.vsync);
        GpuRuntime.setOpenClEnabled(savedData.openClAcceleration);
        GameView.setRenderEngineId(savedData.renderEngine);
        GameView.setRenderEngineQuality(savedData.renderEngineQuality);
        windowWidth = savedData.windowWidth;
        windowHeight = savedData.windowHeight;
        fullscreen = savedData.fullscreen;
        RCJMS.GAME_WIDTH = windowWidth;
        RCJMS.GAME_HEIGHT = windowHeight;
    }
    //region Render Settings
    //endregion
    //endregion

    //region Title
    private void setupTitle() {
        title.setAutoScale(false);
        title.setAnimationSpeed(1.0);
        title.setPulseAmount(TITLE_PULSE);
        title.setRotationAmount(TITLE_ROTATION);
        title.setDepth(TITLE_DEPTH);
        title.setTextColor(new Color(255, 127, 0));
        title.setDepthColor(Color.cyan);
        title.addActionListener((ActionEvent _) -> {
            title.setText(title.getText().equals("RCJMS - mini") ? "RayCasting Java Maze Simulator mini" : "RCJMS - mini");
            fitTitle();
            applyBodies();
        });
    }
    private void fitTitle() {
        double scale = canvas.scale();
        FontMetrics probe = title.getFontMetrics(canvas.font(TITLE_FONT_SIZE, Font.BOLD));
        double textWidth = probe.stringWidth(title.getText()) / scale, textHeight = probe.getHeight() / scale;
        double sin = Math.sin(TITLE_ROTATION), cos = Math.cos(TITLE_ROTATION), pulse = 1 + TITLE_PULSE;
        double rotatedWidth = textWidth * cos + textHeight * sin * pulse, rotatedHeight = textWidth * sin + textHeight * cos * pulse;
        double fit = Math.min((TITLE_BOX_WIDTH - 2 * TITLE_DEPTH + 12) / rotatedWidth, (TITLE_BOX_HEIGHT - 2 * TITLE_DEPTH + 12) / rotatedHeight);
        title.setBaseFont(canvas.font((float) (TITLE_FONT_SIZE * fit), Font.BOLD));
        FontMetrics fitted = title.getFontMetrics(title.getBaseFont());
        double width = fitted.stringWidth(title.getText()) / scale + 2 * TITLE_DEPTH;
        double height = fitted.getHeight() / scale + 2 * TITLE_DEPTH;
        record(title, TITLE_CENTER_X - width / 2, TITLE_CENTER_Y - height / 2, width, height);
    }
    private static final class MenuTitle extends Animated3DText {
        double angle;
        MenuTitle(String text, AnimationType animationType) { super(text, animationType); }
        @Override public boolean contains(int x, int y) { return hitsRotated(this, angle, x, y); }
    }
    //endregion

    //region Input
    private void noteActivity(AWTEvent event) {
        if (event instanceof InputEvent input && input.getSource() instanceof Component source && SwingUtilities.isDescendingFrom(source, this))
            lastActivityMillis = System.currentTimeMillis();
    }
    //endregion

    //region Physics
    //region Drift And Return
    private enum Phase { REST, DRIFT, RETURN }
    private static final class Body {
        final JComponent component;
        double w, h, homeX, homeY, x, y, vx, vy, angle, spin, kickCooldown;

        Body(JComponent component) { this.component = component; }
    }
    private void record(JComponent component, double designX, double designY, double designWidth, double designHeight) {
        Body body = bodyByComponent.get(component);
        if (body == null) {
            body = new Body(component);
            bodies.add(body);
            bodyByComponent.put(component, body);
        }
        body.w = designWidth;
        body.h = designHeight;
        body.homeX = designX + designWidth / 2.0;
        body.homeY = designY + designHeight / 2.0;
        if (phase == Phase.REST) {
            body.x = body.homeX;
            body.y = body.homeY;
            body.vx = body.vy = body.spin = body.angle = 0;
        }
    }
    private void applyBodies() {
        if (!canvas.measure(this)) return;
        for (Body body : bodies) {
            canvas.placeCentered(body.component, body.x, body.y, body.w, body.h);
            if (body.component instanceof MenuButton button) button.angle = body.angle;
            if (body.component instanceof MenuTitle titleText) titleText.angle = body.angle;
        }
    }
    private void updateDrift() {
        long now = System.nanoTime();
        double dt = Math.min(0.05, (now - lastPhysicsNanos) / 1e9);
        lastPhysicsNanos = now;
        boolean idle = screen == Screen.MAIN && System.currentTimeMillis() - lastActivityMillis >= IDLE_BEFORE_DRIFT_MS;
        if (phase == Phase.REST && idle) startDrift();
        else if (phase == Phase.DRIFT && !idle) beginReturn();
        else if (phase == Phase.RETURN && idle) phase = Phase.DRIFT;
        if (phase == Phase.REST) return;
        stepPhysics(dt);
        applyBodies();
    }
    private void startDrift() {
        phase = Phase.DRIFT;
        for (Body body : bodies) {
            double dx = body.homeX - DRIFT_CENTER_X, dy = body.homeY - DRIFT_CENTER_Y;
            double length = Math.hypot(dx, dy);
            if (length < 1) {
                double direction = random.nextDouble() * Math.PI * 2;
                dx = Math.cos(direction);
                dy = Math.sin(direction);
                length = 1;
            }
            double speed = DRIFT_SPEED_MIN + random.nextDouble() * (DRIFT_SPEED_MAX - DRIFT_SPEED_MIN);
            body.vx = dx / length * speed;
            body.vy = dy / length * speed;
            body.spin = (random.nextDouble() * 2 - 1) * DRIFT_SPIN;
            body.kickCooldown = 0;
        }
    }
    private void beginReturn() {
        phase = Phase.RETURN;
        for (Body body : bodies) body.angle = Math.IEEEremainder(body.angle, Math.PI * 2);
    }
    private void stepPhysics(double dt) {
        int steps = Math.max(1, (int) Math.ceil(dt / PHYSICS_STEP));
        double h = dt / steps;
        for (int i = 0; i < steps && phase != Phase.REST; i++) {
            if (phase == Phase.DRIFT) integrateDrift(h);
            else integrateReturn(h);
            if (phase == Phase.DRIFT) {
                resolveWalls();
                for (int pass = 0; pass < COLLISION_PASSES; pass++) resolveCollisions();
            }
            if (phase == Phase.RETURN && settledAtHome()) snapHome();
        }
    }
    private void integrateDrift(double h) {
        double linearKeep = Math.max(0, 1 - LINEAR_DAMPING * h), spinKeep = Math.max(0, 1 - SPIN_DAMPING * h);
        for (Body body : bodies) {
            body.vx *= linearKeep;
            body.vy *= linearKeep;
            body.spin *= spinKeep;
            double speed = Math.hypot(body.vx, body.vy);
            if (speed > MAX_DRIFT_SPEED) { body.vx *= MAX_DRIFT_SPEED / speed; body.vy *= MAX_DRIFT_SPEED / speed; }
            body.spin = Math.clamp(body.spin, -MAX_DRIFT_SPIN, MAX_DRIFT_SPIN);
            body.x += body.vx * h;
            body.y += body.vy * h;
            body.angle = Math.IEEEremainder(body.angle + body.spin * h, Math.PI * 2);
            body.kickCooldown -= h;
            if (Math.hypot(body.vx, body.vy) < KICK_THRESHOLD && body.kickCooldown <= 0) kick(body);
        }
    }
    private void kick(Body body) {
        double direction = random.nextDouble() * Math.PI * 2;
        double speed = KICK_SPEED_MIN + random.nextDouble() * (KICK_SPEED_MAX - KICK_SPEED_MIN);
        body.vx = Math.cos(direction) * speed;
        body.vy = Math.sin(direction) * speed;
        body.spin += (random.nextDouble() * 2 - 1) * KICK_SPIN;
        body.kickCooldown = KICK_COOLDOWN;
    }
    private void integrateReturn(double h) {
        for (Body body : bodies) {
            double alpha = -RETURN_STIFFNESS * body.angle - RETURN_DAMPING * body.spin;
            body.vx += (-RETURN_STIFFNESS * (body.x - body.homeX) - RETURN_DAMPING * body.vx) * h;
            body.vy += (-RETURN_STIFFNESS * (body.y - body.homeY) - RETURN_DAMPING * body.vy) * h;
            body.spin += alpha * h;
            body.x += body.vx * h;
            body.y += body.vy * h;
            body.angle += body.spin * h;
        }
    }
    private boolean settledAtHome() {
        for (Body body : bodies)
            if (Math.abs(body.x - body.homeX) > 0.3 || Math.abs(body.y - body.homeY) > 0.3 || Math.abs(body.angle) > 0.003
                    || Math.hypot(body.vx, body.vy) > 0.5 || Math.abs(body.spin) > 0.01) return false;
        return true;
    }
    private void snapHome() {
        for (Body body : bodies) {
            body.x = body.homeX;
            body.y = body.homeY;
            body.vx = body.vy = body.spin = body.angle = 0;
        }
        phase = Phase.REST;
    }
    //endregion
    //region Collisions
    private void resolveWalls() {
        double areaWidth = RCJMS.SCREEN_WIDTH, areaHeight = RCJMS.SCREEN_HEIGHT;
        for (Body body : bodies) {
            double c = Math.abs(Math.cos(body.angle)), s = Math.abs(Math.sin(body.angle));
            double extentX = c * body.w / 2 + s * body.h / 2, extentY = s * body.w / 2 + c * body.h / 2;
            double minX = WALL_MARGIN + extentX, maxX = areaWidth - WALL_MARGIN - extentX;
            double minY = WALL_MARGIN + extentY, maxY = areaHeight - WALL_MARGIN - extentY;
            if (body.x < minX) {
                body.x = minX;
                if (body.vx < 0) { body.vx = -body.vx * WALL_BOUNCE; body.spin += body.vy * 0.004; }
            } else if (body.x > maxX) {
                body.x = maxX;
                if (body.vx > 0) { body.vx = -body.vx * WALL_BOUNCE; body.spin -= body.vy * 0.004; }
            }
            if (body.y < minY) {
                body.y = minY;
                if (body.vy < 0) { body.vy = -body.vy * WALL_BOUNCE; body.spin -= body.vx * 0.004; }
            } else if (body.y > maxY) {
                body.y = maxY;
                if (body.vy > 0) { body.vy = -body.vy * WALL_BOUNCE; body.spin += body.vx * 0.004; }
            }
        }
    }
    private void resolveCollisions() {
        for (int i = 0; i < bodies.size(); i++)
            for (int j = i + 1; j < bodies.size(); j++) collide(bodies.get(i), bodies.get(j));
    }
    private void collide(Body body, Body b) {
        double dx = b.x - body.x, dy = b.y - body.y;
        double reach = Math.hypot(body.w, body.h) / 2 + Math.hypot(b.w, b.h) / 2;
        if (dx * dx + dy * dy >= reach * reach) return;
        double bestOverlap = Double.MAX_VALUE, nx = 0, ny = 0;
        for (int axis = 0; axis < 4; axis++) {
            Body owner = axis < 2 ? body : b;
            double ax = axis % 2 == 0 ? Math.cos(owner.angle) : -Math.sin(owner.angle);
            double ay = axis % 2 == 0 ? Math.sin(owner.angle) : Math.cos(owner.angle);
            double distance = dx * ax + dy * ay;
            double overlap = radiusOn(body, ax, ay) + radiusOn(b, ax, ay) - Math.abs(distance);
            if (overlap <= 0) return;
            if (overlap < bestOverlap) {
                bestOverlap = overlap;
                nx = distance < 0 ? -ax : ax;
                ny = distance < 0 ? -ay : ay;
            }
        }
        double invA = 1.0 / (body.w * body.h), invB = 1.0 / (b.w * b.h), total = invA + invB;
        body.x -= nx * bestOverlap * invA / total;
        body.y -= ny * bestOverlap * invA / total;
        b.x += nx * bestOverlap * invB / total;
        b.y += ny * bestOverlap * invB / total;
        double[] supportA = corner(body, nx, ny, 1), supportB = corner(b, nx, ny, -1);
        double px = (supportA[0] + supportB[0]) / 2, py = (supportA[1] + supportB[1]) / 2;
        double rax = px - body.x, ray = py - body.y, rbx = px - b.x, rby = py - b.y;
        double relative = (b.vx - b.spin * rby - (body.vx - body.spin * ray)) * nx + (b.vy + b.spin * rbx - (body.vy + body.spin * rax)) * ny;
        if (relative >= 0) return;
        double invIA = 12.0 / (body.w * body.h * (body.w * body.w + body.h * body.h));
        double invIB = 12.0 / (b.w * b.h * (b.w * b.w + b.h * b.h));
        double crossA = rax * ny - ray * nx, crossB = rbx * ny - rby * nx;
        double denominator = invA + invB + invIA * crossA * crossA + invIB * crossB * crossB;
        double impulse = -(1 + BODY_BOUNCE) * relative / denominator;
        body.vx -= impulse * invA * nx;
        body.vy -= impulse * invA * ny;
        body.spin -= impulse * invIA * crossA;
        b.vx += impulse * invB * nx;
        b.vy += impulse * invB * ny;
        b.spin += impulse * invIB * crossB;
    }
    private static double[] corner(Body body, double nx, double ny, double sign) {
        double c = Math.cos(body.angle), s = Math.sin(body.angle);
        double best = -Double.MAX_VALUE, bestX = body.x, bestY = body.y;
        for (int i = -1; i <= 1; i += 2)
            for (int j = -1; j <= 1; j += 2) {
                double lx = i * body.w / 2, ly = j * body.h / 2;
                double wx = body.x + lx * c - ly * s, wy = body.y + lx * s + ly * c;
                double reach = sign * ((wx - body.x) * nx + (wy - body.y) * ny);
                if (reach > best) { best = reach; bestX = wx; bestY = wy; }
            }
        return new double[]{bestX, bestY};
    }
    private static double radiusOn(Body body, double ax, double ay) {
        double c = Math.cos(body.angle), s = Math.sin(body.angle);
        return Math.abs(ax * c + ay * s) * body.w / 2 + Math.abs(-ax * s + ay * c) * body.h / 2;
    }
    private static boolean hitsRotated(JComponent component, double angle, int x, int y) {
        int width = component.getWidth(), height = component.getHeight();
        if (angle == 0) return x >= 0 && y >= 0 && x < width && y < height;
        double cx = width / 2.0, cy = height / 2.0;
        double dx = x - cx, dy = y - cy;
        double c = Math.cos(angle), s = Math.sin(angle);
        double localX = cx + dx * c + dy * s, localY = cy - dx * s + dy * c;
        return localX >= 0 && localY >= 0 && localX < width && localY < height;
    }
    private static final class EmberBackground {
        private static final int COUNT = 110;
        private static final Color TOP = new Color(14, 5, 2), BOTTOM = new Color(44, 16, 4);

        void paintBase(Graphics2D g2d, int w, int h, double t) {
            g2d.setPaint(new GradientPaint(0, 0, TOP, 0, h, BOTTOM));
            g2d.fillRect(0, 0, w, h);
            double pulse = 0.85 + 0.15 * Math.sin(t * 1.4) + 0.05 * Math.sin(t * 3.1);
            glow(g2d, w, h, w / 2f, h * 1.05f, w * 0.75f, new Color(255, 120, 30), (int) (120 * pulse));
            glow(g2d, w, h, w * 0.5f, h * 1.1f, w * 0.3f, new Color(255, 200, 90), (int) (70 * pulse));
            for (int i = 0; i < COUNT; i++) drawEmber(g2d, w, h, t, i);
        }
        private static void drawEmber(Graphics2D g2d, int w, int h, double t, int i) {
            double speed = 0.04 + 0.08 * unit(i, 2);
            double phase = (t * speed + unit(i, 3)) % 1.0;
            double x = unit(i, 4) * w + Math.sin(t * (0.6 + unit(i, 5)) + i) * (12 + 20 * unit(i, 6));
            double y = h * 1.02 - phase * h * 1.1;
            double life = Math.sin(Math.PI * phase);
            double flicker = 0.7 + 0.3 * Math.sin(t * 9 + i);
            double size = (1.2 + 2.8 * unit(i, 7)) * (1 - 0.5 * phase);
            int alpha = (int) Math.clamp(255 * life * flicker, 0, 255);
            if (alpha <= 0) return;
            int green = (int) (220 * (1 - phase) + 60 * phase);
            int blue = (int) (120 * (1 - phase));
            g2d.setColor(new Color(255, green, blue, alpha / 5));
            g2d.fill(new Ellipse2D.Double(x - size * 2.5, y - size * 2.5, size * 5, size * 5));
            g2d.setColor(new Color(255, green, blue, alpha));
            g2d.fill(new Ellipse2D.Double(x - size, y - size, size * 2, size * 2));
        }
        private static void glow(Graphics2D g2d, int w, int h, float cx, float cy, float radius, Color color, int alpha) {
            Color clear = new Color(color.getRed(), color.getGreen(), color.getBlue(), 0);
            Color core = new Color(color.getRed(), color.getGreen(), color.getBlue(), Math.clamp(alpha, 0, 255));
            g2d.setPaint(new RadialGradientPaint(new Point2D.Float(cx, cy), radius, new float[]{0f, 1f}, new Color[]{core, clear}));
            g2d.fillRect(0, 0, w, h);
        }
        private static double unit(int index, int salt) {
            long z = index * 0x9E3779B97F4A7C15L + salt * 0xBF58476D1CE4E5B9L;
            z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
            z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
            z ^= z >>> 31;
            return (z >>> 11) * 0x1.0p-53;
        }
    }
    //endregion
    //endregion
}