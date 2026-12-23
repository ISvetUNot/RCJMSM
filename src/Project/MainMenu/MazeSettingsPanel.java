package Project.MainMenu;

import Project.Helpers.*;
import Project.Net.MazeSpec;
import Project.StyleUI.*;

import javax.swing.*;
import javax.swing.event.*;
import java.awt.*;
import java.awt.event.*;
import java.io.IOException;

public final class MazeSettingsPanel extends JPanel {
    //region Variables
    //region Layout
    public static final int WIDTH = 500;
    private static final int FOOTER_BASIC = 204, FOOTER_ADVANCED = 376;
    private static final int FOOTER_HEIGHT = 60;
    public static final int BASIC_HEIGHT = FOOTER_BASIC + FOOTER_HEIGHT, ADVANCED_HEIGHT = FOOTER_ADVANCED + FOOTER_HEIGHT;
    public static final int SECTION_WIDTH = 428;
    private static final int PRESET_GAP = 16;
    //endregion
    //region Mode Options
    private static final int[] PRESET_SIZES = {15, 25, 40};
    private static final String[] PRESET_LABELS = {"SMALL", "MEDIUM", "LARGE"};
    private static final String[] FINISH_MODES = {"OPPOSITE CORNER", "CENTER", "RANDOM EDGE"};
    private static final int MIN_MAZE_SIZE = 5, MAX_MAZE_SIZE = 200, MAX_MAZE_SIZE_CTRL = 1000, MIN_FLOORS = 2, MAX_FLOORS = 20;
    //endregion
    //region State
    private final MainMenuView menu;
    private final MainMenuCanvas canvas = new MainMenuCanvas(WIDTH, BASIC_HEIGHT);
    private int columnWidth = WIDTH;
    private boolean wheelHeld;
    private boolean loadingValues;
    private boolean advancedOpen;
    private Runnable startAction = () -> { };
    //endregion
    //region Presets
    private final ButtonGroup presetGroup = new ButtonGroup();
    private final StyledToggleButton[] presetButtons = new StyledToggleButton[PRESET_SIZES.length];
    private final StyledLabel[] presetSizeLabels = new StyledLabel[PRESET_SIZES.length];
    //endregion
    //region Form Controls
    private final StyledTextField xField, yField, seedField, floorsField;
    private final StyledComboBox finishBox;
    private final StyledToggle floorsToggle, fogToggle, advancedToggle;
    //endregion
    //region Labels
    private final StyledLabel sizeCaption, seedCaption, seedHint, summary, dimensionsCaption, floorsCaption;
    private final StyledLabel finishCaption, timesLabel;
    //endregion
    //endregion

    //region Constructors
    public MazeSettingsPanel(MainMenuView menu) {
        this.menu = menu;
        Style style = menu.style();
        setOpaque(false);
        setLayout(null);

        sizeCaption = label("SIZE", MainMenuCanvas.TEXT);
        seedCaption = label("CUSTOM SEED", MainMenuCanvas.TEXT);
        seedHint = label("Same seed, same maze. Leave empty for a random maze.", MainMenuCanvas.MUTED);
        dimensionsCaption = label("MAZE DIMENSIONS", MainMenuCanvas.TEXT);
        floorsCaption = label("FLOORS", MainMenuCanvas.TEXT);
        finishCaption = label("FINISH POSITION", MainMenuCanvas.TEXT);
        timesLabel = label("×", MainMenuCanvas.TEXT);
        summary = label("", MainMenuCanvas.MUTED);

        xField = new StyledTextField(style, "25");
        yField = new StyledTextField(style, "25");
        seedField = new StyledTextField(style, "");
        floorsField = new StyledTextField(style, "3");
        xField.setHorizontalAlignment(JTextField.CENTER);
        yField.setHorizontalAlignment(JTextField.CENTER);
        floorsField.setHorizontalAlignment(JTextField.CENTER);
        seedField.limitInput(SeedUtil.LENGTH, SeedUtil::isAllowedChar);

        finishBox = new StyledComboBox(style, FINISH_MODES);
        floorsToggle = new StyledToggle(style, "FLOORS");
        fogToggle = new StyledToggle(style, "FOG-OF-WAR MINIMAP");
        advancedToggle = new StyledToggle(style, "ADVANCED OPTIONS");

        for (int i = 0; i < PRESET_SIZES.length; i++) {
            presetButtons[i] = new StyledToggleButton(style, PRESET_LABELS[i]);
            presetButtons[i].setFocusable(false);
            presetSizeLabels[i] = label(PRESET_SIZES[i] + " × " + PRESET_SIZES[i], MainMenuCanvas.MUTED);
            presetGroup.add(presetButtons[i]);
        }

        for (int i = 0; i < PRESET_SIZES.length; i++) {
            add(presetButtons[i]);
            add(presetSizeLabels[i]);
        }
        add(sizeCaption);
        add(seedCaption);
        add(seedField);
        add(seedHint);
        add(dimensionsCaption);
        add(summary);
        add(xField);
        add(timesLabel);
        add(yField);
        add(floorsToggle);
        add(fogToggle);
        add(floorsCaption);
        add(floorsField);
        add(finishCaption);
        add(finishBox);
        add(advancedToggle);
        loadSavedMazeSettings();
        attachListeners();
        applyAdvancedVisibility();
        updateSummary();
    }
    //endregion

    //region Hosting
    public void attachTo(MainMenuPanel host) {
        startAction = host.mazeAction();
        columnWidth = host.mazeWidth();
        if (getParent() != host) host.add(this);
        host.doLayout();
        host.revalidate();
        host.repaint();
    }
    public void refresh() {
        loadingValues = true;
        try {
            syncPresetSelection();
        } finally { loadingValues = false; }
    }
    public void applyStyle(Style style) { canvas.applyStyle(this, style); }
    @Override public void doLayout() { layoutNow(); }
    public void layoutNow() {
        canvas.resize(designWidth(), designHeight());
        if (!canvas.measureWidth(this)) return;
        if (canvas.sizeChanged(this)) canvas.resetStyleUi(this);
        layoutFields();
    }
    //endregion

    //region Layout
    private void layoutFields() {
        int w = designWidth();
        int presetWidth = (w - 2 * PRESET_GAP) / 3;
        for (int i = 0; i < PRESET_SIZES.length; i++) {
            int x = i * (presetWidth + PRESET_GAP);
            canvas.place(presetButtons[i], x, 22, presetWidth, 46);
            canvas.text(presetSizeLabels[i], 12, x, 70, presetWidth, 18);
        }
        canvas.text(sizeCaption, 12, 0, 0, w, 18);
        canvas.text(seedCaption, 12, 0, 102, w, 18);
        canvas.place(seedField, 0, 124, w, 36);
        canvas.text(seedHint, 12, 0, 164, w, 18);
        layoutAdvanced(w);
        layoutFooter(w);
    }
    private void layoutAdvanced(int w) {
        canvas.text(finishCaption, 12, 0, 192, w, 14);
        canvas.combo(finishBox, 0, 208, w, 26);
        canvas.place(fogToggle, 0, 240, w, 26);
        canvas.text(dimensionsCaption, 12, 0, 288, 240, 14);
        canvas.text(floorsCaption, 12, w - 70, 288, 70, 14);
        int fieldWidth = 110, yX = 140;
        canvas.place(xField, 0, 304, fieldWidth, 26);
        canvas.text(timesLabel, 18, fieldWidth, 304, 24, 26);
        canvas.place(yField, yX, 304, fieldWidth, 26);
        canvas.place(floorsToggle, w - 240, 304, 160, 26);
        canvas.place(floorsField, w - 70, 304, 70, 26);
    }
    private void layoutFooter(int w) {
        int footer = footerTop();
        canvas.place(advancedToggle, 0, footer + 3, 240, 34);
        canvas.text(summary, 12, w - 240, footer + 44, 240, 16);
    }
    public int footerTop() { return advancedOpen ? FOOTER_ADVANCED : FOOTER_BASIC; }
    public int designWidth() { return columnWidth; }
    public int designHeight() { return footerTop() + FOOTER_HEIGHT; }
    public int startX() { return designWidth() - 240; }
    public int startY() { return footerTop(); }
    public int startWidth() { return 240; }
    public static int maxDesignHeight() { return FOOTER_ADVANCED + FOOTER_HEIGHT; }
    private void applyAdvancedVisibility() {
        boolean floors = advancedOpen && floorsToggle.isSelected();
        advancedToggle.setSelected(advancedOpen);
        dimensionsCaption.setVisible(advancedOpen);
        xField.setVisible(advancedOpen);
        timesLabel.setVisible(advancedOpen);
        yField.setVisible(advancedOpen);
        floorsToggle.setVisible(advancedOpen);
        fogToggle.setVisible(advancedOpen);
        finishCaption.setVisible(advancedOpen);
        finishBox.setVisible(advancedOpen);
        floorsCaption.setVisible(floors);
        floorsField.setVisible(floors);
        revalidate();
        repaint();
    }
    private void setAdvancedOpen(boolean open) {
        advancedOpen = open;
        applyAdvancedVisibility();
        Container host = getParent();
        if (host == null) return;
        host.doLayout();
        host.repaint();
    }
    //endregion

    //region Maze Settings
    public void saveMazeSettings() {
        if (loadingValues) return;
        clampFields();
        SaveData.Data saved = SaveData.loadSettings();
        try {
            SaveData.saveMazeSettings(parseOr(xField.getText(), saved.mazeWidth), parseOr(yField.getText(), saved.mazeHeight),
                    finishBox.getSelectedIndex(), floorsToggle.isSelected(), parseOr(floorsField.getText(), saved.mazeFloors), fogToggle.isSelected());
        } catch (IOException ignored) { }
    }
    private void loadSavedMazeSettings() {
        SaveData.Data saved = SaveData.loadSettings();
        loadingValues = true;
        try {
            setSavedText(xField, saved.mazeWidth);
            setSavedText(yField, saved.mazeHeight);
            floorsField.setText(String.valueOf(saved.mazeFloors));
            finishBox.setSelectedIndex(saved.mazeFinishMode);
            floorsToggle.setSelected(saved.mazeHasFloors);
            fogToggle.setSelected(saved.mazeFog);
            syncPresetSelection();
        } finally { loadingValues = false; }
    }
    public int mazeWidth() { return Math.clamp(Integer.parseInt(xField.getText()), MIN_MAZE_SIZE, MAX_MAZE_SIZE_CTRL); }
    public int mazeHeight() { return Math.clamp(Integer.parseInt(yField.getText()), MIN_MAZE_SIZE, MAX_MAZE_SIZE_CTRL); }
    public int finishMode() { return finishBox.getSelectedIndex(); }
    public boolean hasFloors() { return floorsToggle.isSelected(); }
    public boolean fogMinimap() { return fogToggle.isSelected(); }
    public String seed() {
        String seedText = SeedUtil.normalize(seedField.getText());
        return seedText.isEmpty() ? null : seedText;
    }
    public int layers() {
        if (!hasFloors()) return 3;
        String text = floorsField.getText().trim();
        return text.isEmpty() ? 3 : Math.clamp(Integer.parseInt(text), MIN_FLOORS, MAX_FLOORS);
    }
    public void applyMazeSpec(MazeSpec spec) {
        loadingValues = true;
        try {
            xField.setText(String.valueOf(spec.width()));
            yField.setText(String.valueOf(spec.height()));
            floorsField.setText(String.valueOf(spec.floors()));
            seedField.setText(spec.seed() == null ? "" : spec.seed());
            floorsToggle.setSelected(spec.hasFloors());
            fogToggle.setSelected(spec.fog());
            syncPresetSelection();
        } finally { loadingValues = false; }
        applyAdvancedVisibility();
        updateSummary();
    }
    private void updateSummary() {
        Integer width = EditorKit.parseInteger(xField.getText()), height = EditorKit.parseInteger(yField.getText());
        if (width == null || height == null) summary.setText("");
        else {
            int shownWidth = Math.clamp(width, MIN_MAZE_SIZE, MAX_MAZE_SIZE_CTRL), shownHeight = Math.clamp(height, MIN_MAZE_SIZE, MAX_MAZE_SIZE_CTRL);
            if (hasFloors()) {
                int shownFloors = Math.clamp(parseOr(floorsField.getText(), MIN_FLOORS), MIN_FLOORS, MAX_FLOORS);
                summary.setLocalizationFormat("Maze %d × %d · %d floors", () -> new Object[]{shownWidth, shownHeight, shownFloors});
            } else summary.setLocalizationFormat("Maze %d × %d", () -> new Object[]{shownWidth, shownHeight});
        }
        layoutNow();
    }
    //endregion


    //region Presets
    private void choosePreset(int index) {
        String size = String.valueOf(PRESET_SIZES[index]);
        xField.setText(size);
        yField.setText(size);
        syncPresetSelection();
        saveMazeSettings();
    }
    private void syncPresetSelection() {
        int width = parseOr(xField.getText(), -1), height = parseOr(yField.getText(), -1);
        presetGroup.clearSelection();
        for (int i = 0; i < PRESET_SIZES.length; i++)
            if (width == PRESET_SIZES[i] && height == PRESET_SIZES[i]) presetButtons[i].setSelected(true);
    }
    //endregion

    //region Listeners
    private void attachListeners() {
        for (int i = 0; i < presetButtons.length; i++) {
            int index = i;
            presetButtons[i].addActionListener(_ -> choosePreset(index));
        }
        advancedToggle.addActionListener(_ -> setAdvancedOpen(advancedToggle.isSelected()));
        floorsToggle.addActionListener(_ -> {
            applyAdvancedVisibility();
            saveMazeSettings();
            updateSummary();
        });
        fogToggle.addActionListener(_ -> saveMazeSettings());
        finishBox.addActionListener(_ -> saveMazeSettings());
        seedField.addActionListener(_ -> startAction.run());
        FocusAdapter saveOnLeave = new FocusAdapter() {
            @Override public void focusLost(FocusEvent focusEvent) {
                saveMazeSettings();
                syncPresetSelection();
            }
        };
        xField.addFocusListener(saveOnLeave);
        yField.addFocusListener(saveOnLeave);
        floorsField.addFocusListener(saveOnLeave);
        watchFieldsForLimits();
    }
    private void watchFieldsForLimits() {
        watchSizeField(xField);
        watchSizeField(yField);
        floorsField.getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent documentEvent) { changed(); }
            @Override public void removeUpdate(DocumentEvent documentEvent) { changed(); }
            @Override public void changedUpdate(DocumentEvent documentEvent) { changed(); }
            private void changed() { SwingUtilities.invokeLater(() -> { clampField(floorsField, false); updateSummary(); }); }
        });
    }
    private void watchSizeField(StyledTextField field) {
        field.addMouseListener(new MouseAdapter() {
            @Override public void mousePressed(MouseEvent mouseEvent) { if (SwingUtilities.isMiddleMouseButton(mouseEvent)) wheelHeld = true; }
            @Override public void mouseReleased(MouseEvent mouseEvent) { if (SwingUtilities.isMiddleMouseButton(mouseEvent)) wheelHeld = false; }
        });
        field.addFocusListener(new FocusAdapter() { @Override public void focusLost(FocusEvent focusEvent) { wheelHeld = false; } });
        field.getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent documentEvent) { changed(); }
            @Override public void removeUpdate(DocumentEvent documentEvent) { changed(); }
            @Override public void changedUpdate(DocumentEvent documentEvent) { changed(); }
            private void changed() {
                boolean programmatic = loadingValues;
                SwingUtilities.invokeLater(() -> {
                    if (!programmatic) clampSizeField(field, false);
                    updateSummary();
                });
            }
        });
    }
    //endregion

    //region Field Limits
    private void clampFields() {
        clampSizeField(xField, true);
        clampSizeField(yField, true);
        clampField(floorsField, true);
    }
    private void clampSizeField(StyledTextField field, boolean commit) {
        Integer value = EditorKit.parseInteger(field.getText());
        if (value == null) return;
        int max = commit || wheelHeld ? MAX_MAZE_SIZE_CTRL : MAX_MAZE_SIZE;
        int clamped = value > max ? max : commit && value < MIN_MAZE_SIZE ? MIN_MAZE_SIZE : value;
        if (clamped != value) field.setText(String.valueOf(clamped));
    }
    private void setSavedText(StyledTextField field, int value) { field.setText(String.valueOf(value)); }
    private static void clampField(StyledTextField field, boolean commit) {
        Integer value = EditorKit.parseInteger(field.getText());
        if (value == null) return;
        int clamped = value > MAX_FLOORS ? MAX_FLOORS : commit && value < MIN_FLOORS ? MIN_FLOORS : value;
        if (clamped != value) field.setText(String.valueOf(clamped));
    }
    private static int parseOr(String text, int fallback) {
        try { return Integer.parseInt(text.trim()); }
        catch (NumberFormatException exception) { return fallback; }
    }
    //endregion

    //region Components
    private StyledLabel label(String keyOrText, Color color) {
        StyledLabel label = new StyledLabel(menu.style(), keyOrText, false, false);
        label.setForeground(color);
        return label;
    }
    //endregion
}