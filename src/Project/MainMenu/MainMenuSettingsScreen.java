package Project.MainMenu;
import Project.Game.*;
import Project.Gpu.*;
import Project.Helpers.*;
import Project.Net.NetSettings;
import Project.Game.GameView;
import Project.StyleUI.*;

import javax.swing.*;
import java.awt.*;
import java.awt.event.*;
import java.awt.geom.RoundRectangle2D;
import java.util.ArrayList;
import java.util.List;

public final class MainMenuSettingsScreen extends MainMenuPanel {
    //region Variables
    //region Render Options
    private static final String[] RENDER_SCALE_NAMES = {"100%", "75%", "50%", "10%"};
    private static final double[] RENDER_SCALES = {1.0, 0.75, 0.5, 0.1};
    private static final String[] QUALITY_NAMES = {"Low", "Medium", "High", "Auto"};
    private static final String QUALITY_AUTO_HINT = "Adapts scale and quality to keep 45–150 FPS.";
    private final String[] engineNames = RenderEngines.names();
    private final String[] engineHintKeys = RenderEngines.hintKeys();
    private final String[] qualityHintKeys = RenderEngines.qualityHintKeys();
    private static final int RESOLUTION_STEPS = 4, STEP_WIDTH = 480, STEP_HEIGHT = 270;
    private final int[][] resolutions = buildResolutions();
    //endregion
    //region Background Previews
    private final StyledToggleButton interfaceTab, displayTab;
    private Page page = Page.DISPLAY;
    private final List<Component> interfaceControls = new ArrayList<>();
    private final List<Component> displayControls = new ArrayList<>();
    //endregion
    //region Option Controls
    private final StyledComboBox renderScaleBox, resolutionBox, qualityBox;
    private final StyledToggle fullscreenToggle, vsyncToggle, gpuToggle;
    private final StyledToggle engineToggle;
    private final StyledToggle simplePlayerSpriteToggle;
    private final VolumeSlider musicVolume, effectsVolume, fovSlider;
    //endregion
    //region Labels
    private final StyledLabel heading;
    private final StyledLabel sectionDisplay, vsyncHint, gpuHint, resolutionCaption, resolutionHint, scaleCaption, scaleHint, sectionRender;
    private final StyledLabel engineCaption, engineHint, qualityCaption, qualityHint;
    private final StyledLabel sectionGameplay, simplePlayerSpriteHint;
    private final StyledLabel sectionAudio, sectionView, musicVolumeCaption, effectsVolumeCaption, fovCaption;
    //endregion
    //region Status And Timers
    private final StatusDot gpuDot = new StatusDot();
    private final javax.swing.Timer probeWatcher = new javax.swing.Timer(400, _ -> updateGpuState());
    private boolean syncing;
    private final StyledButton backButton;
    //endregion
    //endregion

    //region Constructors
    public MainMenuSettingsScreen(MainMenuView menu) {
        super(menu);
        Style style = menu.style();

        heading = label("SETTINGS", MainMenuCanvas.ACCENT);
        interfaceTab = new StyledToggleButton(style, "GAMEPLAY");
        displayTab = new StyledToggleButton(style, "DISPLAY");
        sectionDisplay = label("DISPLAY", MainMenuCanvas.ACCENT);
        sectionRender = label("RENDERING", MainMenuCanvas.ACCENT);
        sectionGameplay = label("GAMEPLAY", MainMenuCanvas.ACCENT);
        simplePlayerSpriteHint = label("Old flat figure for other players instead of the animated body.", MainMenuCanvas.MUTED);
        sectionAudio = label("AUDIO", MainMenuCanvas.ACCENT);
        musicVolumeCaption = label("Music volume", MainMenuCanvas.TEXT);
        effectsVolumeCaption = label("Effects volume", MainMenuCanvas.TEXT);
        sectionView = label("View", MainMenuCanvas.ACCENT);
        fovCaption = label("Field of view: %d°", MainMenuCanvas.TEXT);
        bindFovCaption();
        musicVolume = new VolumeSlider(0, 100, Project.Helpers.Settings.getInt("music.volume", 35),
                percent -> saveVolume("music.volume", percent, Project.Audio.Music::volumeChanged));
        fovSlider = new VolumeSlider(Fov.MIN, Fov.MAX, Fov.degrees(), this::saveFov);
        effectsVolume = new VolumeSlider(0, 100, Project.Helpers.Settings.getInt("sound.volume", 100),
                percent -> saveVolume("sound.volume", percent, () -> { }));
        vsyncHint = label("Syncs frames with the monitor. No tearing.", MainMenuCanvas.MUTED);
        gpuHint = label("When enabled, rendering uses the available OpenCL GPU; otherwise it uses the CPU.", MainMenuCanvas.MUTED);
        resolutionCaption = label("Resolution", MainMenuCanvas.TEXT);
        resolutionHint = label("Game resolution. In fullscreen it is scaled to the screen.", MainMenuCanvas.MUTED);
        scaleCaption = label("Render scale", MainMenuCanvas.TEXT);
        scaleHint = label("Lower is faster but blurrier.", MainMenuCanvas.MUTED);
        engineCaption = label("Render engine", MainMenuCanvas.TEXT);
        engineHint = label("Fast grid stepping. Default.", MainMenuCanvas.MUTED);
        qualityCaption = label("Quality", MainMenuCanvas.TEXT);
        qualityHint = label("Low: flat floors. High: smooth textures.", MainMenuCanvas.MUTED);

        renderScaleBox = new StyledComboBox(style, RENDER_SCALE_NAMES);
        String[] resolutionNames = buildResolutionNames();
        resolutionBox = new StyledComboBox(style, resolutionNames);
        engineToggle = new StyledToggle(style, engineNames[0]);
        qualityBox = new StyledComboBox(style, QUALITY_NAMES);
        fullscreenToggle = new StyledToggle(style, "Fullscreen");
        vsyncToggle = new StyledToggle(style, "VSync");
        gpuToggle = new StyledToggle(style, "OpenCL Acceleration");
        simplePlayerSpriteToggle = new StyledToggle(style, "Simple player sprite");
        backButton = button("BACK");
        interfaceTab.setFocusable(false);
        displayTab.setFocusable(false);
        //endregion
        //region Page Tabs
        ButtonGroup pageGroup = new ButtonGroup();
        pageGroup.add(interfaceTab);
        pageGroup.add(displayTab);

        add(heading);
        add(displayTab);
        add(interfaceTab);
        add(backButton);

        displayControls.add(sectionRender);
        displayControls.add(engineCaption);
        displayControls.add(engineToggle);
        displayControls.add(engineHint);
        displayControls.add(qualityCaption);
        displayControls.add(qualityBox);
        displayControls.add(qualityHint);
        displayControls.add(scaleCaption);
        displayControls.add(renderScaleBox);
        displayControls.add(scaleHint);
        displayControls.add(sectionDisplay);
        displayControls.add(fullscreenToggle);
        displayControls.add(vsyncToggle);
        displayControls.add(vsyncHint);
        displayControls.add(gpuToggle);
        displayControls.add(gpuHint);
        displayControls.add(gpuDot);
        displayControls.add(resolutionCaption);
        displayControls.add(resolutionBox);
        displayControls.add(resolutionHint);

        interfaceControls.add(sectionGameplay);
        interfaceControls.add(simplePlayerSpriteToggle);
        interfaceControls.add(simplePlayerSpriteHint);
        interfaceControls.add(sectionAudio);
        interfaceControls.add(musicVolumeCaption);
        interfaceControls.add(musicVolume);
        interfaceControls.add(effectsVolumeCaption);
        interfaceControls.add(effectsVolume);
        interfaceControls.add(sectionView);
        interfaceControls.add(fovCaption);
        interfaceControls.add(fovSlider);

        for (Component component : interfaceControls) add(component);
        for (Component component : displayControls) add(component);

        attachListeners();
        showPage(Page.DISPLAY);
        refresh();
    }
    //endregion

    //region Layout
    @Override protected void layoutDesign() {
        setCard(120, 22, 720, 496);
        canvas.text(heading, 26, 120, 40, 720, 40);
        canvas.place(displayTab, 330, 88, 150, 32);
        canvas.place(interfaceTab, 486, 88, 150, 32);

        canvas.text(sectionRender, 13, 150, 134, 310, 20);
        canvas.text(engineCaption, 13, 150, 162, 310, 18);
        canvas.place(engineToggle, 150, 182, 310, 36);
        canvas.text(engineHint, 12, 150, 222, 310, 18);
        canvas.text(qualityCaption, 13, 150, 248, 310, 18);
        canvas.combo(qualityBox, 150, 268, 310, 36);
        canvas.text(qualityHint, 12, 150, 308, 310, 18);
        canvas.text(scaleCaption, 13, 150, 334, 310, 18);
        canvas.combo(renderScaleBox, 150, 354, 310, 36);
        canvas.text(scaleHint, 12, 150, 394, 310, 18);
        canvas.text(sectionDisplay, 13, 500, 134, 310, 20);
        canvas.place(fullscreenToggle, 500, 162, 310, 34);
        canvas.place(vsyncToggle, 500, 204, 310, 34);
        canvas.text(vsyncHint, 12, 500, 242, 310, 18);
        canvas.place(gpuToggle, 500, 264, 310, 34);
        canvas.place(gpuDot, 818, 274, 12, 12);
        canvas.text(gpuHint, 12, 500, 302, 310, 18);
        canvas.text(resolutionCaption, 13, 500, 350, 310, 18);
        canvas.combo(resolutionBox, 500, 370, 310, 36);
        canvas.text(resolutionHint, 12, 500, 408, 310, 18);

        canvas.text(sectionGameplay, 13, 150, 134, 310, 20);
        canvas.place(simplePlayerSpriteToggle, 150, 162, 310, 34);
        canvas.text(simplePlayerSpriteHint, 12, 150, 200, 310, 18);
        canvas.text(sectionAudio, 13, 500, 134, 310, 20);
        canvas.text(musicVolumeCaption, 13, 500, 162, 310, 18);
        canvas.place(musicVolume, 500, 186, 310, 24);
        canvas.text(effectsVolumeCaption, 13, 500, 226, 310, 18);
        canvas.place(effectsVolume, 500, 250, 310, 24);
        canvas.text(sectionView, 13, 500, 290, 310, 20);
        canvas.text(fovCaption, 13, 500, 318, 310, 18);
        canvas.place(fovSlider, 500, 342, 310, 24);

        canvas.place(backButton, 690, 448, 120, 38);
    }
    @Override protected void paintDecorations(Graphics graphics) {
        canvas.paintDivider(graphics, menu.style());
        StyledToggleButton active = page == Page.INTERFACE ? interfaceTab : displayTab;
        graphics.setColor(MainMenuCanvas.ACCENT);
        graphics.fillRect(active.getX(), active.getY() + active.getHeight() + 3, active.getWidth(), Math.max(2, Math.round(3 * (float) canvas.scale())));
    }
    private void setDisplayVisible(Component component, boolean visible) { component.setVisible(visible && page == Page.DISPLAY); }
    //endregion

    //region Listeners
    @Override public void removeNotify() {
        probeWatcher.stop();
        super.removeNotify();
    }
    private void attachListeners() {
        interfaceTab.addActionListener(_ -> showPage(Page.INTERFACE));
        displayTab.addActionListener(_ -> showPage(Page.DISPLAY));
        simplePlayerSpriteToggle.addActionListener(_ -> { if (!syncing) NetSettings.setSimplePlayerSprite(simplePlayerSpriteToggle.isSelected()); });
        fullscreenToggle.addActionListener(_ -> {
            menu.applyFullscreen(fullscreenToggle.isSelected());
            menu.saveSettings();
        });
        vsyncToggle.addActionListener(_ -> {
            GameView.setVSyncEnabled(vsyncToggle.isSelected());
            menu.saveSettings();
        });
        gpuToggle.addActionListener(_ -> {
            if (!syncing) {
                GpuRuntime.setOpenClEnabled(gpuToggle.isSelected());
                menu.saveSettings();
                updateGpuState();
            }
        });
        resolutionBox.addActionListener(_ -> {
            int index = resolutionBox.getSelectedIndex();
            if (!syncing && index >= 0 && index < resolutions.length) menu.setWindowSize(resolutions[index][0], resolutions[index][1]);
        });
        renderScaleBox.addActionListener(_ -> {
            int index = renderScaleBox.getSelectedIndex();
            if (!syncing && index >= 0 && index < RENDER_SCALES.length) {
                GameView.setRenderScale(RENDER_SCALES[index]);
                menu.saveSettings();
            }
        });
        engineToggle.addActionListener(_ -> {
            int index = selectedEngineIndex();
            engineToggle.setText(engineNames[index]);
            if (!syncing && index < engineNames.length) {
                GameView.setRenderEngine(index);
                updateEngineHints(index);
                updateGpuState();
                menu.saveSettings();
            }
        });
        qualityBox.addActionListener(_ -> {
            int index = qualityBox.getSelectedIndex();
            if (!syncing && index >= 0 && index < QUALITY_NAMES.length) {
                GameView.setRenderEngineQuality(index);
                updateEngineHints(selectedEngineIndex());
                menu.saveSettings();
            }
        });
        backButton.addActionListener(_ -> menu.showMain());
    }
    //endregion

    //region Page Navigation
    private void showPage(Page next) {
        page = next;
        for (Component component : interfaceControls) component.setVisible(next == Page.INTERFACE);
        for (Component component : displayControls) component.setVisible(next == Page.DISPLAY);
        interfaceTab.setSelected(next == Page.INTERFACE);
        displayTab.setSelected(next == Page.DISPLAY);
        updateEngineHints(selectedEngineIndex());
        repaint();
    }
    //endregion

    //region Settings Sync
    public void refresh() {
        syncing = true;
        try {
            fullscreenToggle.setSelected(menu.isFullscreen());
            resolutionBox.setSelectedIndex(resolutionIndexFor(menu.windowWidth()));
            renderScaleBox.setSelectedIndex(renderScaleIndex(GameView.getRenderScale()));
            vsyncToggle.setSelected(GameView.isVSyncEnabled());
            int engine = Math.clamp(GameView.getRenderEngine(), 0, Math.max(0, engineNames.length - 1));
            syncEngineToggle(engine);
            qualityBox.setSelectedIndex(GameView.getRenderEngineQuality());
            updateEngineHints(engine);
            gpuToggle.setSelected(GpuRuntime.isEnabled());
            updateGpuState();
            simplePlayerSpriteToggle.setSelected(NetSettings.simplePlayerSprite());
            musicVolume.setValue(Project.Helpers.Settings.getInt("music.volume", 35));
            effectsVolume.setValue(Project.Helpers.Settings.getInt("sound.volume", 100));
            fovSlider.setValue(Fov.degrees());
            bindFovCaption();
        } finally { syncing = false; }
    }
    public void syncFullscreen(boolean value) { fullscreenToggle.setSelected(value); }
    private void saveFov(int degrees) {
        if (syncing) return;
        Fov.set(degrees);
        bindFovCaption();
    }
    private void bindFovCaption() { fovCaption.setLocalizationFormat("Field of view: %d°", () -> new Object[] { Fov.degrees() }); }
    private void saveVolume(String key, int percent, Runnable apply) {
        if (syncing) return;
        Project.Helpers.Settings.set(key, String.valueOf(percent));
        apply.run();
    }
    private void updateEngineHints(int engine) {
        if (engine >= 0 && engine < engineHintKeys.length && engineHintKeys[engine] != null) {
            engineHint.setLocalizationKey(engineHintKeys[engine]);
            setDisplayVisible(engineHint, true);
        } else setDisplayVisible(engineHint, false);
        boolean auto = qualityBox.getSelectedIndex() == RenderEngines.QUALITY_AUTO;
        String qualityKey = auto ? QUALITY_AUTO_HINT : engine >= 0 && engine < qualityHintKeys.length ? qualityHintKeys[engine] : null;
        if (qualityKey != null) {
            qualityHint.setLocalizationKey(qualityKey);
            setDisplayVisible(qualityHint, true);
        } else setDisplayVisible(qualityHint, false);
        renderScaleBox.setEnabled(!auto);
    }
    //endregion

    //region OpenCL Status
    private void updateGpuState() {
        RenderEngine engine = selectedEngine();
        boolean enabled = GpuRuntime.isEnabled();
        Project.Gpu.GpuRuntime.Health health = !enabled || engine == null ? Project.Gpu.GpuRuntime.Health.OFF
                : GpuRuntime.healthFor(engine.id());
        if (health == Project.Gpu.GpuRuntime.Health.UNAVAILABLE) showGpuProblem(GpuRuntime.reasonFor(engine.id()));
        else {
            gpuHint.setToolTipText(null);
            gpuHint.setLocalizationKey("When enabled, rendering uses the available OpenCL GPU; otherwise it uses the CPU.");
        }

        Color dot = switch (health) {
            case READY -> new Color(0x2ECC71);
            case PROBING -> new Color(0xF1C40F);
            case UNAVAILABLE -> new Color(0xE74C3C);
            case OFF -> Color.GRAY;
        };
        gpuDot.setColor(dot);

        if (health == Project.Gpu.GpuRuntime.Health.PROBING) {
            if (!probeWatcher.isRunning()) probeWatcher.start();
        } else probeWatcher.stop();
    }
    private RenderEngine selectedEngine() {
        int index = selectedEngineIndex();
        List<RenderEngine> engines = RenderEngines.all();
        return index >= 0 && index < engines.size() ? engines.get(index) : null;
    }
    private int selectedEngineIndex() { return engineToggle.isSelected() ? 1 : 0; }
    private void syncEngineToggle(int index) {
        int selected = Math.clamp(index, 0, engineNames.length - 1);
        engineToggle.setSelected(selected == 1);
        engineToggle.setText(engineNames[selected]);
    }
    private void showGpuProblem(String reason) {
        String full = reason == null ? "" : reason.strip();
        if (full.isEmpty()) {
            gpuHint.setToolTipText(null);
            gpuHint.setLocalizationKey("The accelerator cannot be used here. CPU rendering remains available.");
            return;
        }
        String brief = full.lines().findFirst().orElse("").strip().replaceFirst("^.*? unavailable: ", "");
        if (brief.length() > 60) brief = brief.substring(0, 57) + "...";
        String summary = brief;
        gpuHint.setLocalizationFormat("Not working: %s", () -> new Object[]{summary});
        gpuHint.setToolTipText(full);
    }
    //endregion

    //region Option Lookups
    private int[][] buildResolutions() {
        int[][] options = new int[RESOLUTION_STEPS + 1][2];
        for (int i = 0; i <= RESOLUTION_STEPS; i++) {
            options[i][0] = menu.screenWidth() + STEP_WIDTH * i;
            options[i][1] = menu.screenHeight() + STEP_HEIGHT * i;
        }
        return options;
    }
    private String[] buildResolutionNames() {
        String[] names = new String[resolutions.length];
        for (int i = 0; i < resolutions.length; i++) names[i] = resolutions[i][0] + "x" + resolutions[i][1];
        return names;
    }
    private int resolutionIndexFor(int width) {
        int index = 0;
        for (int i = 0; i < resolutions.length; i++)
            if (resolutions[i][0] <= width) index = i;
        return index;
    }
    private static int renderScaleIndex(double scale) { return scale >= 0.99 ? 0 : scale >= 0.74 ? 1 : scale >= 0.49 ? 2 : 3; }
    //endregion

    //region Nested Types
    private enum Page { INTERFACE, DISPLAY }
    private static final class VolumeSlider extends JComponent {
        private final int min, max;
        private final java.util.function.IntConsumer onChange;
        private int value;

        VolumeSlider(int min, int max, int value, java.util.function.IntConsumer onChange) {
            this.min = min;
            this.max = max;
            this.value = clampValue(value);
            this.onChange = onChange;
            setOpaque(false);
            setFocusable(true);
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            MouseAdapter drag = new MouseAdapter() {
                @Override public void mousePressed(MouseEvent mouseEvent) { setFromX(mouseEvent.getX()); }
                @Override public void mouseDragged(MouseEvent mouseEvent) { setFromX(mouseEvent.getX()); }
            };
            addMouseListener(drag);
            addMouseMotionListener(drag);
        }
        void setValue(int next) {
            value = clampValue(next);
            repaint();
        }
        private void setFromX(int x) {
            int next = clampValue((int) Math.round(min + (x - knobRadius()) * (max - min) / (double) travel()));
            if (next == value) return;
            value = next;
            repaint();
            onChange.accept(next);
        }
        private int knobRadius() { return Math.max(6, getHeight() / 3); }
        private int travel() { return Math.max(1, getWidth() - 2 * knobRadius()); }
        private int clampValue(int candidate) { return Math.clamp(candidate, min, max); }
        @Override protected void paintComponent(Graphics graphics) {
            Graphics2D g2d = (Graphics2D) graphics.create();
            g2d.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_OFF);
            int radius = knobRadius(), track = Math.max(4, getHeight() / 5), top = (getHeight() - track) / 2;
            int knobX = radius + Math.round(travel() * (value - min) / (float) (max - min));
            g2d.setColor(new Color(MainMenuCanvas.MUTED.getRed(), MainMenuCanvas.MUTED.getGreen(), MainMenuCanvas.MUTED.getBlue(), 110));
            g2d.fill(new RoundRectangle2D.Float(radius, top, travel(), track, track, track));
            g2d.setColor(MainMenuCanvas.ACCENT);
            g2d.fill(new RoundRectangle2D.Float(radius, top, knobX - radius, track, track, track));
            g2d.setColor(MainMenuCanvas.TEXT);
            g2d.fillOval(knobX - radius, getHeight() / 2 - radius, 2 * radius, 2 * radius);
            g2d.dispose();
        }
    }
    private static final class StatusDot extends JComponent {
        private Color color = Color.GRAY;

        StatusDot() { setOpaque(false); }

        void setColor(Color value) {
            if (!value.equals(color)) { color = value; repaint(); }
        }
        @Override protected void paintComponent(Graphics graphics) {
            Graphics2D g2d = (Graphics2D) graphics.create();
            g2d.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_OFF);
            g2d.setColor(color);
            g2d.fillOval(0, 0, getWidth() - 1, getHeight() - 1);
            g2d.dispose();
        }
    }
    //endregion
}