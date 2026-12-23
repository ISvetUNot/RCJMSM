package Project.TextureEditor;
import Project.MainMenu.MainMenuView;
import Project.RCJMS;
import Project.Helpers.*;
import Project.StyleUI.*;

import javax.imageio.ImageIO;
import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.awt.event.*;
import java.awt.geom.Rectangle2D;
import java.awt.geom.RoundRectangle2D;
import java.util.List;
import java.awt.image.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;

import static Project.Helpers.EditorKit.*;

public class TextureEditorView extends JPanel {
    //region Variables
    //region Limits and Layout
    public static final int MIN_TEXTURE_SIZE = 1, MAX_TEXTURE_SIZE = 4096, MAX_FINISH_HEIGHT = 2048;
    private static final int[] PRESETS = {8, 16, 32, 64};
    private static final int MIN_TOOL_SIZE = 1, MAX_TOOL_SIZE = 16, MAX_HISTORY = 40;
    private static final long HISTORY_BUDGET = 1L << 30, HEAVY_WEIGHT = 64L << 20;
    private static final long STROKE_REFRESH_NANOS = 16_666_667L;
    private static final int LEFT_WIDTH = 168, RIGHT_WIDTH = 216;
    //endregion
    //region Colors
    private static final int ORIGINAL_WALL_COLOR = 0xECD485;
    private static final int ORIGINAL_FLOOR_COLOR = 0xD3AF63;
    private static final int ORIGINAL_CEILING_COLOR = 0x816E1E;
    private static final int ORIGINAL_FINISH_COLOR = 0x33FF66;
    //endregion
    //region Editor State
    private static final String[] MODE_NAMES = {"Walls", "Floor", "Ceiling", "Finish"};
    private static final String[] FILE_NAMES = {"walls", "floor", "ceiling", "finish"};   // slot files and the suggested PNG name
    private final int[][][] textures = {{{ORIGINAL_WALL_COLOR}}, {{ORIGINAL_FLOOR_COLOR}}, {{ORIGINAL_CEILING_COLOR}}, {{ORIGINAL_FINISH_COLOR}}};
    private final BufferedImage[] images = new BufferedImage[4];
    private final boolean[] imageDirty = {true, true, true, true};
    private TextureMode mode = TextureMode.WALLS;
    private Tool currentTool = Tool.BRUSH;
    private int brushSize = 1, eraserSize = 1;
    private boolean dirty = false;
    private boolean updatingControls;
    //endregion
    //region Stroke State
    private Snapshot strokeSnapshot;
    private boolean strokePushed;
    private Tool strokeTool;
    private int strokeLastX, strokeLastY;
    private BitSet strokeCopiedRows;
    private long lastStrokeUiRefreshNanos;
    //endregion
    //region History State
    private final Deque<Snapshot> undoHistory = new ArrayDeque<>(), redoHistory = new ArrayDeque<>();
    //endregion
    //region UI Components
    private final Style currentStyle = Style.FLAT;
    private final TextureCanvas canvas = new TextureCanvas();
    private final ColorPicker colorPicker = new ColorPicker(currentStyle, RIGHT_WIDTH - 32, 96);
    private final HintBar hintBar = new HintBar();
    private final Text hoverText = new Text(null, 12f, true, TEXT, 2);
    private final Text dirtyText = new Text(null, 12f, true, WARN, 0);
    private final Text sizeValue = new Text(null, 12f, true, TEXT, 2);
    private final Text maxText = new Text(null, 10.5f, false, MUTED, 0);
    private final ModeTab[] tabs = new ModeTab[4];
    private final ToolButton[] toolButtons = new ToolButton[4];
    private final ToolButton undoButton = new ToolButton(currentStyle, ToolButton.Layout.ICON, Glyph.UNDO, null).tip("Undo", "Ctrl+Z");
    private final ToolButton redoButton = new ToolButton(currentStyle, ToolButton.Layout.ICON, Glyph.REDO, null).tip("Redo", "Ctrl+Y");
    private final ToolButton[] presetButtons = new ToolButton[4];
    private final StyledSlider sizeSlider = new StyledSlider(currentStyle, MIN_TOOL_SIZE, MAX_TOOL_SIZE, 1);
    private final StyledTextField widthField = new StyledTextField(currentStyle, "1");
    private final StyledTextField heightField = new StyledTextField(currentStyle, "1");
    private final TilePreview preview = new TilePreview();
    private final SlotStrip slotStrip = new SlotStrip(this::onSlotClicked);
    private final WeightBar weightBar = new WeightBar();
    private TextureMode slotsShownFor;
    //endregion
    //endregion

    //region Constructors
    public TextureEditorView() throws IOException { this(TextureMode.WALLS); }
    public TextureEditorView(TextureMode startMode) throws IOException {
        setLayout(new BorderLayout(10, 8));
        setBorder(new EmptyBorder(10, 10, 8, 10));
        setBackground(BG);

        add(buildHeader(), BorderLayout.NORTH);
        add(buildBody(), BorderLayout.CENTER);
        add(buildStatusBar(), BorderLayout.SOUTH);
        setupKeyBinds();

        loadTexturesFromTmp();
        colorPicker.setColor(ORIGINAL_WALL_COLOR, true);
        selectTool(Tool.BRUSH);
        showMode(startMode);
    }
    //endregion

    //region Texture Files
    public void saveTexturesToTmp() throws IOException {
        Files.createDirectories(AppPaths.DATA_DIR);

        writeMode(AppPaths.WALL_TEXTURE_FILE, 0);
        writeMode(AppPaths.FLOOR_TEXTURE_FILE, 1);
        writeMode(AppPaths.CEILING_TEXTURE_FILE, 2);
        writeMode(AppPaths.FINISH_TEXTURE_FILE, 3);
    }
    private void writeMode(Path file, int m) throws IOException { TextureFile.write(file, textures[m]); }
    public void loadTexturesFromTmp() throws IOException {
        Path[] files = {AppPaths.WALL_TEXTURE_FILE, AppPaths.FLOOR_TEXTURE_FILE, AppPaths.CEILING_TEXTURE_FILE, AppPaths.FINISH_TEXTURE_FILE};
        for (int i = 0; i < files.length; i++) {
            int maxHeight = i == TextureMode.FINISH.ordinal() ? MAX_FINISH_HEIGHT : MAX_TEXTURE_SIZE;
            int[][] loaded = TextureFile.read(files[i], MAX_TEXTURE_SIZE, maxHeight).toMatrix();
            if (!TextureFile.isValidTexture(loaded)) continue;
            int[] size = sizeOf(loaded, maxHeight);
            textures[i] = normalizeTexture(loaded, size[0], size[1]);
        }
        Arrays.fill(imageDirty, true);
        undoHistory.clear();
        redoHistory.clear();
        dirty = false;
        showMode(mode);
    }
    private void resetCurrent() {
        int answer = ask(this, currentStyle, "Are you sure?", fmt("Reset the \"%s\" texture to its plain starting color? You can undo this.", (MODE_NAMES[mode.ordinal()])), 1, "Reset it", "Cancel");
        if (answer != 0) return;
        int m = mode.ordinal();
        pushUndo(snapshotOf(m));
        int original = getOriginalColorForMode(mode);
        textures[m] = new int[][]{{original}};
        invalidateImage(m);
        dirty = true;
        colorPicker.setColor(original, true);
        canvas.setGrid(1, 1);
        refreshAll();
    }
    private static int[][] createEmptyTexture(int width, int height) {
        int[][] texture = new int[height][width];
        for (int[] row : texture) Arrays.fill(row, TextureFile.EMPTY_COLOR);
        return texture;
    }
    private static int[][] normalizeTexture(int[][] source, int width, int height) {
        int[][] result = createEmptyTexture(width, height);
        if (!TextureFile.isValidTexture(source)) return result;
        int copyHeight = Math.min(height, source.length);
        for (int y = 0; y < copyHeight; y++) {
            int copyWidth = Math.min(width, source[y].length);
            for (int x = 0; x < copyWidth; x++) result[y][x] = source[y][x] & 0xFFFFFF;
        }
        return result;
    }
    private static int flatColor(int[][] texture) {
        int first = texture[0][0];
        if (first == TextureFile.EMPTY_COLOR) return TextureFile.EMPTY_COLOR;
        for (int[] row : texture) for (int c : row) if (c != first) return TextureFile.EMPTY_COLOR;
        return first;
    }
    private int getOriginalColorForMode(TextureMode textureMode) {
        return switch (textureMode) { case WALLS -> ORIGINAL_WALL_COLOR; case FLOOR -> ORIGINAL_FLOOR_COLOR; case CEILING -> ORIGINAL_CEILING_COLOR; case FINISH -> ORIGINAL_FINISH_COLOR; };
    }
    private static int maxHeightForMode(TextureMode textureMode) { return textureMode == TextureMode.FINISH ? MAX_FINISH_HEIGHT : MAX_TEXTURE_SIZE; }
    //endregion

    //region Texture Size
    private void setTextureSize(int newWidth, int newHeight) {
        int m = mode.ordinal();
        newWidth = Math.clamp(newWidth, MIN_TEXTURE_SIZE, MAX_TEXTURE_SIZE);
        newHeight = Math.clamp(newHeight, MIN_TEXTURE_SIZE, maxHeightForMode(mode));
        int[][] old = textures[m];
        if (newWidth == old[0].length && newHeight == old.length) { refreshAll(); return; }
        pushUndo(snapshotOf(m));
        textures[m] = resizePreservingData(old, newWidth, newHeight);
        invalidateImage(m);
        dirty = true;
        canvas.setGrid(newWidth, newHeight);
        refreshAll();
    }
    private void applyFields() {
        if (updatingControls) return;
        int[][] t = textures[mode.ordinal()];
        try { setTextureSize(Integer.parseInt(widthField.getText().trim()), Integer.parseInt(heightField.getText().trim())); }
        catch (NumberFormatException ignored) { refreshAll(); }
        if (t != textures[mode.ordinal()]) hintBar.flash(Tone.OK, fmt("Texture size is now %d × %d.", textures[mode.ordinal()][0].length, textures[mode.ordinal()].length));
    }
    private int[] sizeOf(int[][] texture, int maxHeight) {
        if (TextureFile.isValidTexture(texture)) return new int[]{Math.clamp(texture[0].length, MIN_TEXTURE_SIZE, TextureEditorView.MAX_TEXTURE_SIZE), Math.clamp(texture.length, MIN_TEXTURE_SIZE, maxHeight)};
        return new int[]{8, 8};
    }
    private int[][] resizePreservingData(int[][] source, int newWidth, int newHeight) {
        int[][] result = createEmptyTexture(newWidth, newHeight);
        if (source == null) return result;
        int flat = flatColor(source);
        if (flat != TextureFile.EMPTY_COLOR) for (int[] row : result) Arrays.fill(row, flat);
        int copyHeight = Math.min(source.length, newHeight);
        for (int y = 0; y < copyHeight; y++) {
            if (source[y] == null) continue;
            System.arraycopy(source[y], 0, result[y], 0, Math.min(source[y].length, newWidth));
        }
        return result;
    }
    //endregion

    //region Image Import
    private void importImage() {
        File chosen = ImagePicker.choose(this, currentStyle);
        if (chosen == null) return;
        try {
            BufferedImage source = ImageLoader.read(chosen);
            BufferedImage fitted = fitImageToBounds(source, maxHeightForMode(mode));
            int m = mode.ordinal();
            pushUndo(snapshotOf(m));
            textures[m] = imageToTexture(fitted);
            invalidateImage(m);
            dirty = true;
            canvas.setGrid(fitted.getWidth(), fitted.getHeight());
            refreshAll();
            hintBar.flash(Tone.OK, fmt("Picture imported (%d × %d).", fitted.getWidth(), fitted.getHeight()));
        }
        catch (IOException exception) { inform(this, currentStyle, "Import error", "Could not import PNG" + ":\n" + exception.getMessage()); }
    }
    private BufferedImage fitImageToBounds(BufferedImage source, int maxHeight) {
        int width = source.getWidth(), height = source.getHeight();
        if (width <= TextureEditorView.MAX_TEXTURE_SIZE && height <= maxHeight) return source;
        double scale = Math.min((double) TextureEditorView.MAX_TEXTURE_SIZE / width, (double) maxHeight / height);
        int newWidth = Math.max(1, (int) Math.floor(width * scale)), newHeight = Math.max(1, (int) Math.floor(height * scale));
        BufferedImage scaled = new BufferedImage(newWidth, newHeight, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g2d = scaled.createGraphics();
        g2d.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
        g2d.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g2d.drawImage(source, 0, 0, newWidth, newHeight, null);
        g2d.dispose();
        return scaled;
    }
    private int[][] imageToTexture(BufferedImage image) {
        int width = image.getWidth(), height = image.getHeight();
        int[][] texture = new int[height][width];
        for (int y = 0; y < height; y++) for (int x = 0; x < width; x++) texture[y][x] = image.getRGB(x, y) & 0xFFFFFF;
        return texture;
    }
    private void drawFitted(Graphics2D g2d, BufferedImage img, int boxW, int boxH, int modeIndex) {
        double scale = Math.min((double) boxW / img.getWidth(), (double) boxH / img.getHeight());
        int w = Math.max(1, (int) Math.round(img.getWidth() * scale)), h = Math.max(1, (int) Math.round(img.getHeight() * scale));
        int dx = 7 + (boxW - w) / 2, dy = 7 + (boxH - h) / 2;
        g2d.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
        g2d.drawImage(img, dx, dy, w, h, null);
    }
    private BufferedImage image(int m) {
        int[][] t = textures[m];
        int w = t[0].length, h = t.length;
        BufferedImage img = images[m];
        if (img == null || img.getWidth() != w || img.getHeight() != h) {
            img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
            images[m] = img;
            invalidateImage(m);
        }
        if (imageDirty[m]) {
            int[] data = ((DataBufferInt) img.getRaster().getDataBuffer()).getData();
            for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) data[y * w + x] = t[y][x] == TextureFile.EMPTY_COLOR ? TextureFile.SAVED_EMPTY_COLOR : t[y][x] & 0xFFFFFF;
            imageDirty[m] = false;
        }
        return img;
    }
    //endregion

    //region Layout
    private JComponent buildHeader() {
        JPanel header = new JPanel(new BorderLayout(10, 0));
        header.setOpaque(false);

        ToolButton back = new ToolButton(currentStyle, ToolButton.Layout.ROW, Glyph.BACK, "Back").tip("Back", "Esc").size(104, 36);
        back.onClick(this::exitToMainMenu);
        Text title = new Text("Texture Editor", 18f, true, TEXT, 0);
        title.setPreferredSize(new Dimension(190, 36));
        dirtyText.setPreferredSize(new Dimension(150, 36));
        JPanel left = row(10, back, title, dirtyText);
        left.setPreferredSize(new Dimension(480, 36));

        ToolButton importButton = new ToolButton(currentStyle, ToolButton.Layout.ROW, Glyph.IMPORT, "Import Image").tip("Load a picture from your computer into this texture", null).size(140, 36);
        importButton.onClick(this::importImage);
        ToolButton exportButton = new ToolButton(currentStyle, ToolButton.Layout.ROW, Glyph.SAVE, "Export PNG").tip("Save the current texture as a PNG file anywhere on your computer", "Ctrl+E").size(140, 36);
        exportButton.onClick(this::exportPng);
        ToolButton saveButton = new ToolButton(currentStyle, ToolButton.Layout.ROW, Glyph.SAVE, "Save").tip("Save all four textures", "Ctrl+S").accent(new Color(46, 150, 96)).size(120, 36);
        saveButton.onClick(this::saveWithDialog);
        ToolButton helpButton = new ToolButton(currentStyle, ToolButton.Layout.ICON, Glyph.HELP, null).tip("Help", "F1").size(36, 36);
        helpButton.onClick(this::showHelp);
        undoButton.size(36, 36).onClick(this::undo);
        redoButton.size(36, 36).onClick(this::redo);

        JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        right.setOpaque(false);
        right.add(undoButton);
        right.add(redoButton);
        right.add(importButton);
        right.add(exportButton);
        right.add(helpButton);
        right.add(saveButton);

        header.add(left, BorderLayout.WEST);
        header.add(right, BorderLayout.CENTER);
        return header;
    }
    private JComponent buildBody() {
        JPanel body = new JPanel(new BorderLayout(10, 0));
        body.setOpaque(false);

        JPanel tabRow = new JPanel(new GridLayout(1, 4, 6, 0));
        tabRow.setOpaque(false);
        tabRow.setPreferredSize(new Dimension(100, 54));
        for (TextureMode textureMode : TextureMode.values()) {
            tabs[textureMode.ordinal()] = new ModeTab(textureMode);
            tabRow.add(tabs[textureMode.ordinal()]);
        }
        JPanel center = new JPanel(new BorderLayout(0, 8));
        center.setOpaque(false);
        center.add(tabRow, BorderLayout.NORTH);
        center.add(canvas, BorderLayout.CENTER);
        canvas.setMinimumSize(new Dimension(120, 120));

        body.add(sidebar(currentStyle, buildLeft(), LEFT_WIDTH), BorderLayout.WEST);
        body.add(center, BorderLayout.CENTER);
        body.add(sidebar(currentStyle, buildRight(), RIGHT_WIDTH), BorderLayout.EAST);
        return body;
    }
    private Column buildLeft() {
        Column column = new Column();
        column.setBorder(new EmptyBorder(0, 0, 0, 6));

        Card tools = new Card("Tool");
        JPanel grid = new JPanel(new GridLayout(2, 2, 4, 4));
        grid.setOpaque(false);
        grid.setPreferredSize(new Dimension(100, 88));
        Glyph[] glyphs = {Glyph.BRUSH, Glyph.ERASER, Glyph.FILL, Glyph.PICKER};
        String[] keys = {"Brush", "Eraser", "Fill", "Pick"}, shortcuts = {"V", "N", "B", "I"};
        String[] tips = {"Brush: click or drag on the picture to paint with the chosen color. Right mouse button erases.", "Eraser: click or drag to rub pixels out (they become white).", "Fill: click a pixel to paint the whole area of the same color around it.", "Pick: click a pixel to take its color. Tip: Alt + click does the same with any tool."};
        Tool[] tools4 = Tool.values();
        for (int i = 0; i < 4; i++) {
            final Tool tool = tools4[i];
            toolButtons[i] = new ToolButton(currentStyle, ToolButton.Layout.TILE, glyphs[i], keys[i]).badge(shortcuts[i]).tip(tips[i], shortcuts[i]);
            toolButtons[i].onClick(() -> selectTool(tool));
            grid.add(toolButtons[i]);
        }
        tools.put(grid, 0);
        sizeSlider.setPreferredSize(new Dimension(100, 22));
        sizeSlider.setOpaque(false);
        sizeSlider.addChangeListener(_ -> {
            if (updatingControls) return;
            if (currentTool == Tool.ERASER) eraserSize = sizeSlider.getValue(); else brushSize = sizeSlider.getValue();
            sizeValue.setRaw(String.valueOf(sizeSlider.getValue()));
            canvas.repaint();
        });
        sizeValue.setPreferredSize(new Dimension(24, 22));
        JPanel sizeRow = new JPanel(new BorderLayout(6, 0));
        sizeRow.setOpaque(false);
        sizeRow.add(new Text("Size", 12f, true, MUTED, 0), BorderLayout.WEST);
        sizeRow.add(sizeSlider, BorderLayout.CENTER);
        sizeRow.add(sizeValue, BorderLayout.EAST);
        sizeRow.setPreferredSize(new Dimension(100, 24));
        tools.put(sizeRow, 8);
        column.put(tools, 0);

        ToolButton.group(toolButtons);

        Card size = new Card("Texture size");
        JPanel presets = new JPanel(new GridLayout(1, 5, 3, 0));
        presets.setOpaque(false);
        presets.setPreferredSize(new Dimension(100, 28));
        for (int i = 0; i < PRESETS.length; i++) {
            final int value = PRESETS[i];
            presetButtons[i] = new ToolButton(currentStyle, ToolButton.Layout.TEXT, null, null).tip("Make the texture this size", null);
            presetButtons[i].setLabel(String.valueOf(value));
            presetButtons[i].onClick(() -> setTextureSize(value, value));
            presets.add(presetButtons[i]);
        }
        ToolButton reset = new ToolButton(currentStyle, ToolButton.Layout.ICON, Glyph.TRASH, null).tip("Reset this texture", null);
        reset.onClick(this::resetCurrent);
        presets.add(reset);
        size.put(presets, 0);

        widthField.setHorizontalAlignment(JTextField.CENTER);
        heightField.setHorizontalAlignment(JTextField.CENTER);
        for (StyledTextField styledTextField : new StyledTextField[]{widthField, heightField}) styledTextField.limitInput(4, c -> c >= '0' && c <= '9');
        widthField.addActionListener(_ -> applyFields());
        heightField.addActionListener(_ -> applyFields());
        FocusAdapter blur = new FocusAdapter() { @Override public void focusLost(FocusEvent focusEvent) { applyFields(); } };
        widthField.addFocusListener(blur);
        heightField.addFocusListener(blur);
        JPanel dims = new JPanel(new GridLayout(1, 2, 6, 0));
        dims.setOpaque(false);
        dims.setPreferredSize(new Dimension(100, 28));
        dims.add(labeled("W", widthField));
        dims.add(labeled("H", heightField));
        size.put(dims, 6);
        size.put(maxText, 4);
        column.put(size, 8);

        Card previewCard = new Card("Tiled preview");
        previewCard.put(preview, 0);
        column.put(previewCard, 8);
        return column;
    }
    private JComponent labeled(String key, JComponent field) {
        return labeled(key, field, 18);
    }
    private JComponent labeled(String key, JComponent field, int labelWidth) {
        JPanel panel = new JPanel(new BorderLayout(4, 0));
        panel.setOpaque(false);
        Text label = new Text(key, 12f, true, MUTED, 0);
        label.setPreferredSize(new Dimension(labelWidth, 26));
        panel.add(label, BorderLayout.WEST);
        panel.add(field, BorderLayout.CENTER);
        return panel;
    }
    private Column buildRight() {
        Column column = new Column();
        column.setBorder(new EmptyBorder(0, 6, 0, 0));
        Card color = new Card("Color");
        color.put(colorPicker, 0);
        column.put(color, 0);
        colorPicker.addColorListener(_ -> canvas.repaint());

        Card slots = new Card("Slots");
        slots.put(slotStrip, 0);
        column.put(slots, 8);
        return column;
    }
    private JComponent buildStatusBar() {
        JPanel bar = new JPanel(new BorderLayout(10, 0));
        bar.setOpaque(false);
        hoverText.setPreferredSize(new Dimension(170, 28));
        JPanel east = new JPanel(new BorderLayout(6, 0));
        east.setOpaque(false);
        east.add(hoverText, BorderLayout.WEST);
        east.add(zoomBar(currentStyle, canvas), BorderLayout.CENTER);
        JPanel tail = new JPanel(new BorderLayout(14, 0));
        tail.setOpaque(false);
        tail.add(weightBar, BorderLayout.WEST);
        tail.add(east, BorderLayout.CENTER);
        bar.add(hintBar, BorderLayout.CENTER);
        bar.add(tail, BorderLayout.EAST);
        canvas.addViewListener(this::updateHover);
        return bar;
    }
    //endregion

    //region Modes and Tools
    private void selectTool(Tool tool) {
        currentTool = tool;
        toolButtons[tool.ordinal()].choose();
        updatingControls = true;
        sizeSlider.setEnabled(tool == Tool.BRUSH || tool == Tool.ERASER);
        sizeSlider.setValue(tool == Tool.ERASER ? eraserSize : brushSize);
        sizeValue.setRaw(String.valueOf(sizeSlider.getValue()));
        updatingControls = false;
        sizeValue.setEnabled(sizeSlider.isEnabled());
        updateHint();
        canvas.repaint();
    }
    private void setMode(TextureMode newMode) { if (newMode != mode) showMode(newMode); }
    private void showMode(TextureMode newMode) {
        mode = newMode;
        int[][] t = textures[mode.ordinal()];
        canvas.setGrid(t[0].length, t.length);
        refreshAll();
    }
    private void updateHint() {
        int[][] t = textures[mode.ordinal()];
        if (t.length * t[0].length == 1) hintBar.setHint("This texture is a single flat color. Pick a bigger size on the left (for example 16) to start drawing details.");
        else hintBar.setHint((switch (currentTool) { case BRUSH -> "Brush: click or drag on the picture to paint with the chosen color. Right mouse button erases."; case ERASER -> "Eraser: click or drag to rub pixels out (they become white)."; case FILL -> "Fill: click a pixel to paint the whole area of the same color around it."; case PICK -> "Pick: click a pixel to take its color. Tip: Alt + click does the same with any tool."; }));
    }
    public enum TextureMode {WALLS, FLOOR, CEILING, FINISH}
    private enum Tool {BRUSH, ERASER, FILL, PICK}
    static Point clampStrokePoint(int x, int y, int width, int height) {
        return new Point(Math.clamp(x, 0, Math.max(0, width - 1)), Math.clamp(y, 0, Math.max(0, height - 1)));
    }
    //endregion

    //region Refresh
    private void refreshAll() {
        if (slotsShownFor != mode) { slotsShownFor = mode; refreshSlots(); }
        int[][] t = textures[mode.ordinal()];
        updatingControls = true;
        widthField.setText(String.valueOf(t[0].length));
        heightField.setText(String.valueOf(t.length));
        updatingControls = false;
        maxText.setRaw(fmt("Max: %d × %d", MAX_TEXTURE_SIZE, maxHeightForMode(mode)));
        for (int i = 0; i < tabs.length; i++) tabs[i].setSelected(i == mode.ordinal());
        for (int i = 0; i < presetButtons.length; i++) presetButtons[i].setSelected(t[0].length == PRESETS[i] && t.length == PRESETS[i]);
        undoButton.setEnabled(!undoHistory.isEmpty());
        redoButton.setEnabled(!redoHistory.isEmpty());
        dirtyText.setRaw(dirty ? "● Unsaved changes" : "");
        updateHint();
        updateHover();
        for (ModeTab tab : tabs) tab.repaint();
        weightBar.refresh();
        preview.repaint();
        canvas.repaint();
    }
    private void updateHover() {
        if (strokeTool != null) return;
        int x = canvas.getHoverX(), y = canvas.getHoverY();
        int[][] t = textures[mode.ordinal()];
        if (x < 0 || y < 0 || x >= t[0].length || y >= t.length) { hoverText.setRaw(""); return; }
        hoverText.setRaw(String.format("x %d  y %d   #%06X", x, y, colorAt(mode.ordinal(), x, y)));
    }
    private void invalidateImage(int m) {
        imageDirty[m] = true;
    }
    //endregion

    //region Editing
    private void beginStroke() {
        int m = mode.ordinal();
        lastStrokeUiRefreshNanos = 0;
        strokeSnapshot = snapshotOf(m);
        strokePushed = false;
        textures[m] = textures[m].clone();
        strokeCopiedRows = new BitSet(textures[m].length);
    }
    private void touch() {
        boolean firstChange = !strokePushed;
        if (firstChange && strokeSnapshot != null) { pushUndo(strokeSnapshot); strokePushed = true; }
        int m = mode.ordinal();
        imageDirty[m] = true;
        dirty = true;
        if (firstChange) {
            undoButton.setEnabled(!undoHistory.isEmpty());
            redoButton.setEnabled(!redoHistory.isEmpty());
            dirtyText.setRaw("● Unsaved changes");
        }
        long now = System.nanoTime();
        if (now - lastStrokeUiRefreshNanos >= STROKE_REFRESH_NANOS) {
            lastStrokeUiRefreshNanos = now;
            preview.repaint();
            tabs[m].repaint();
        }
        canvas.repaint();
    }
    private void ensureStrokeRowWritable(int m, int row) {
        if (strokeCopiedRows == null || strokeCopiedRows.get(row)) return;
        int[] source = textures[m][row];
        if (source != null) textures[m][row] = source.clone();
        strokeCopiedRows.set(row);
    }
    private int[] editableImagePixels(int m) {
        BufferedImage image = images[m];
        if (image == null || imageDirty[m]) return null;
        return ((DataBufferInt) image.getRaster().getDataBuffer()).getData();
    }
    private boolean stamp(int cx, int cy, int size, int color) {
        int m = mode.ordinal();
        int[][] texture = textures[m];
        int w = texture[0].length, h = texture.length;
        int[] rendered = editableImagePixels(m);
        double radius = (size - 1) / 2.0, radiusSq = radius * radius + 0.0001;
        boolean changed = false;
        for (int y = Math.max(0, (int) Math.floor(cy - radius)); y <= Math.min(h - 1, (int) Math.ceil(cy + radius)); y++)
            for (int x = Math.max(0, (int) Math.floor(cx - radius)); x <= Math.min(w - 1, (int) Math.ceil(cx + radius)); x++) {
                double dx = x - cx, dy = y - cy;
                if (dx * dx + dy * dy <= radiusSq && texture[y][x] != color) {
                    ensureStrokeRowWritable(m, y);
                    texture[y][x] = color;
                    if (rendered != null) rendered[y * w + x] = color == TextureFile.EMPTY_COLOR ? TextureFile.SAVED_EMPTY_COLOR : color & 0xFFFFFF;
                    changed = true;
                }
            }
        return changed;
    }
    private boolean floodFill(int startX, int startY, int newColor) {
        int m = mode.ordinal();
        int[][] texture = textures[m];
        int w = texture[0].length, h = texture.length;
        int target = texture[startY][startX];
        if (target == newColor) return false;
        int[] stack = new int[1024];
        int size = 0;
        stack[size++] = startY * w + startX;
        while (size > 0) {
            int packed = stack[--size];
            int x = packed % w, y = packed / w;
            if (texture[y][x] != target) continue;
            ensureStrokeRowWritable(m, y);
            texture[y][x] = newColor;
            if (size + 4 > stack.length) stack = Arrays.copyOf(stack, stack.length * 2);
            if (x + 1 < w) stack[size++] = packed + 1;
            if (x > 0) stack[size++] = packed - 1;
            if (y + 1 < h) stack[size++] = packed + w;
            if (y > 0) stack[size++] = packed - w;
        }
        return true;
    }
    private void pickColor(int x, int y) {
        int[][] t = textures[mode.ordinal()];
        if (x < 0 || y < 0 || x >= t[0].length || y >= t.length) return;
        colorPicker.setColor(colorAt(mode.ordinal(), x, y), true);
    }
    private int colorAt(int m, int x, int y) {
        BufferedImage cached = images[m];
        if (!imageDirty[m] && cached != null) return cached.getRGB(x, y) & 0xFFFFFF;
        int color = textures[m][y][x];
        return color == TextureFile.EMPTY_COLOR ? TextureFile.SAVED_EMPTY_COLOR : color;
    }
    //endregion

    //region History
    private Snapshot snapshotOf(int m) { return new Snapshot(m, textures[m]); }
    private void pushUndo(Snapshot snapshot) {
        undoHistory.push(snapshot);
        while (undoHistory.size() > MAX_HISTORY) undoHistory.removeLast();
        redoHistory.clear();
        trimHistory();
    }
    private void trimHistory() {
        while (!undoHistory.isEmpty()) {
            Set<Object> seen = Collections.newSetFromMap(new IdentityHashMap<>());
            long total = 0;
            for (Deque<Snapshot> history : List.of(undoHistory, redoHistory)) for (Snapshot entry : history) {
                if (seen.add(entry.data)) total += (long) entry.data.length * Long.BYTES;
                for (int[] row : entry.data) if (row != null && seen.add(row)) total += (long) row.length * Integer.BYTES;
            }
            if (total <= HISTORY_BUDGET) return;
            undoHistory.removeLast();
        }
    }
    private void undo() {
        if (undoHistory.isEmpty()) return;
        Snapshot snapshot = undoHistory.pop();
        redoHistory.push(snapshotOf(snapshot.mode));
        restore(snapshot);
    }
    private void redo() {
        if (redoHistory.isEmpty()) return;
        Snapshot snapshot = redoHistory.pop();
        undoHistory.push(snapshotOf(snapshot.mode));
        restore(snapshot);
    }
    private void restore(Snapshot snapshot) {
        textures[snapshot.mode] = snapshot.data;
        invalidateImage(snapshot.mode);
        dirty = true;
        mode = TextureMode.values()[snapshot.mode];
        canvas.setGrid(textures[snapshot.mode][0].length, textures[snapshot.mode].length);
        refreshAll();
    }
    private record Snapshot(int mode, int[][] data) { }
    //endregion

    //region PNG Export
    private void exportPng() {
        int m = mode.ordinal();
        File chosen = ImagePicker.save(this, currentStyle, FILE_NAMES[m] + ".png");
        if (chosen == null) return;
        try {
            if (!ImageIO.write(image(m), "png", chosen)) throw new IOException("No PNG writer available");
            hintBar.flash(Tone.OK, fmt("Exported: %s", chosen.getName()));
        }
        catch (IOException exception) { inform(this, currentStyle, "Export error", "Could not export the PNG" + ":\n" + exception.getMessage()); }
    }
    //endregion

    //region Slots
    private static Path slotFile(int modeIndex, int slot) { return AppPaths.TEXTURE_SLOTS_DIR.resolve(FILE_NAMES[modeIndex] + "_" + (slot + 1) + ".rctx"); }
    private record SlotPreview(long modified, long size, BufferedImage thumbnail) { }
    private final SlotPreview[][] slotPreviewCache = new SlotPreview[4][SlotStrip.COUNT];
    private final long[] slotPreviewGeneration = new long[4];
    private void refreshSlots() {
        int m = mode.ordinal();
        long generation = ++slotPreviewGeneration[m];
        SlotPreview[] cached = slotPreviewCache[m].clone();
        applySlotPreviews(cached);
        new SwingWorker<SlotPreview[], Void>() {
            @Override protected SlotPreview[] doInBackground() {
                SlotPreview[] loaded = new SlotPreview[SlotStrip.COUNT];
                for (int slot = 0; slot < SlotStrip.COUNT; slot++) loaded[slot] = readSlotPreview(m, slot, cached[slot]);
                return loaded;
            }
            @Override protected void done() {
                try {
                    SlotPreview[] loaded = get();
                    if (generation != slotPreviewGeneration[m]) return;
                    slotPreviewCache[m] = loaded;
                    if (mode.ordinal() == m) applySlotPreviews(loaded);
                }
                catch (InterruptedException exception) { Thread.currentThread().interrupt(); }
                catch (java.util.concurrent.ExecutionException ignored) { }
            }
        }.execute();
    }
    private void applySlotPreviews(SlotPreview[] previews) {
        for (int slot = 0; slot < previews.length; slot++) {
            SlotPreview preview = previews[slot];
            slotStrip.setThumb(slot, preview == null ? null : preview.thumbnail());
        }
    }
    private SlotPreview readSlotPreview(int m, int slot, SlotPreview cached) {
        Path file = slotFile(m, slot);
        if (!Files.isRegularFile(file)) return new SlotPreview(0, 0, null);
        try {
            long modified = Files.getLastModifiedTime(file).toMillis(), size = Files.size(file);
            if (cached != null && cached.modified() == modified && cached.size() == size) return cached;
            return new SlotPreview(modified, size, readSlotThumbnail(m, slot));
        }
        catch (IOException ignored) { return new SlotPreview(0, 0, null); }
    }
    private BufferedImage readSlotThumbnail(int m, int slot) {
        Path file = slotFile(m, slot);
        if (!Files.isRegularFile(file)) return null;
        try {
            int[][] saved = TextureFile.read(file, MAX_TEXTURE_SIZE, maxHeightForMode(TextureMode.values()[m])).toMatrix();
            if (!TextureFile.isValidTexture(saved)) return null;
            int step = Math.max(1, (Math.max(saved[0].length, saved.length) + 63) / 64);
            BufferedImage thumbnail = new BufferedImage(Math.max(1, saved[0].length / step), Math.max(1, saved.length / step), BufferedImage.TYPE_INT_RGB);
            for (int y = 0; y < thumbnail.getHeight(); y++) for (int x = 0; x < thumbnail.getWidth(); x++) thumbnail.setRGB(x, y, saved[y * step][x * step] & 0xFFFFFF);
            return thumbnail;
        }
        catch (IOException ignored) { return null; }
    }
    private void onSlotClicked(int slot) {
        int m = mode.ordinal();
        String name = (MODE_NAMES[m]);
        if (!Files.isRegularFile(slotFile(m, slot))) {
            if (ask(this, currentStyle, "Slots", fmt("Slot %d is empty. Save the current texture (%s) here?", slot + 1, name), 0, "Save here", "Cancel") == 0) saveToSlot(m, slot);
            return;
        }
        switch (ask(this, currentStyle, "Slots", fmt("Slot %d holds a saved texture (%s). Load it, replace it with the current one, or clear the slot?", slot + 1, name), 0, "Load", "Replace", "Clear slot", "Cancel")) {
            case 0 -> loadFromSlot(m, slot);
            case 1 -> saveToSlot(m, slot);
            case 2 -> clearSlot(m, slot);
            default -> { }
        }
    }
    private void saveToSlot(int m, int slot) {
        try {
            Files.createDirectories(AppPaths.TEXTURE_SLOTS_DIR);
            TextureFile.write(slotFile(m, slot), textures[m]);
            slotPreviewCache[m][slot] = null;
            refreshSlots();
            hintBar.flash(Tone.OK, fmt("Saved to slot %d", slot + 1));
        }
        catch (IOException exception) { inform(this, currentStyle, "Slot error", "Could not save to the slot" + ":\n" + exception.getMessage()); }
    }
    private void loadFromSlot(int m, int slot) {
        try {
            int maxHeight = maxHeightForMode(TextureMode.values()[m]);
            Path slotPath = slotFile(m, slot);
            int[][] saved = TextureFile.read(slotPath, MAX_TEXTURE_SIZE, maxHeight).toMatrix();
            if (!TextureFile.isValidTexture(saved)) throw new IOException("The slot file is not valid");
            int[] size = sizeOf(saved, maxHeight);
            pushUndo(snapshotOf(m));
            textures[m] = normalizeTexture(saved, size[0], size[1]);
            invalidateImage(m);
            dirty = true;
            canvas.setGrid(size[0], size[1]);
            refreshAll();
            hintBar.flash(Tone.OK, fmt("Loaded from slot %d", slot + 1));
        }
        catch (IOException exception) { inform(this, currentStyle, "Slot error", "Could not load from the slot" + ":\n" + exception.getMessage()); }
    }
    private void clearSlot(int m, int slot) {
        try {
            Files.deleteIfExists(slotFile(m, slot));
            slotPreviewCache[m][slot] = null;
            refreshSlots();
            hintBar.flash(Tone.OK, fmt("Slot %d cleared", slot + 1));
        }
        catch (IOException exception) { inform(this, currentStyle, "Slot error", "Could not clear the slot" + ":\n" + exception.getMessage()); }
    }
    //endregion

    //region Window Actions
    private boolean saveWithDialog() {
        try {
            saveTexturesToTmp();
            dirty = false;
            dirtyText.setRaw("");
            hintBar.flash(Tone.OK, "Saved!");
            return true;
        } catch (IOException exception) {
            inform(this, currentStyle, "Save error", "Could not save textures" + ":\n" + exception.getMessage());
            return false;
        }
    }
    private void exitToMainMenu() {
        if (dirty) {
            int answer = ask(this, currentStyle, "Before you leave", "This texture has changes that are not saved yet. Save it before leaving?", 0, "Save and leave", "Leave without saving", "Keep editing");
            if (answer == 0) { if (!saveWithDialog()) return; }
            else if (answer != 1) return;
        }
        RCJMS.instance.changeView(RCJMS.instance.mainMenuView = new MainMenuView(), "Main Menu");
    }
    private void showHelp() { inform(this, currentStyle, "Help", "Drawing\n• Left mouse button paints, right mouse button erases.\n• Alt + click picks the color under the cursor.\n• Mouse wheel zooms. Hold Space (or the middle button) and drag to pan the picture.\n\nKeys\n• 1-4 switch texture, V brush, N eraser, B fill, I pick.\n• [ and ] change the brush size.\n• Ctrl+Z / Ctrl+Y undo and redo, Ctrl+S saves, Esc goes back.\n\nTextures are only used in the game after you press Save."); }
    //region Keyboard
    private void setupKeyBinds() {
        InputMap inputMap = getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW);
        ActionMap actionMap = getActionMap();
        bindKey(inputMap, actionMap, KeyStroke.getKeyStroke(KeyEvent.VK_Z, InputEvent.CTRL_DOWN_MASK), "undo", this::undo);
        bindKey(inputMap, actionMap, KeyStroke.getKeyStroke(KeyEvent.VK_Y, InputEvent.CTRL_DOWN_MASK), "redo", this::redo);
        bindKey(inputMap, actionMap, KeyStroke.getKeyStroke(KeyEvent.VK_Z, InputEvent.CTRL_DOWN_MASK | InputEvent.SHIFT_DOWN_MASK), "redo2", this::redo);
        bindKey(inputMap, actionMap, KeyStroke.getKeyStroke(KeyEvent.VK_S, InputEvent.CTRL_DOWN_MASK), "save", this::saveWithDialog);
        bindKey(inputMap, actionMap, KeyStroke.getKeyStroke(KeyEvent.VK_E, InputEvent.CTRL_DOWN_MASK), "exportPng", this::exportPng);
        bindKey(inputMap, actionMap, KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), "exitEditor", this::exitToMainMenu);
        bindKey(inputMap, actionMap, KeyStroke.getKeyStroke(KeyEvent.VK_F1, 0), "help", this::showHelp);
        bindHotkey(inputMap, actionMap, KeyEvent.VK_1, () -> setMode(TextureMode.WALLS));
        bindHotkey(inputMap, actionMap, KeyEvent.VK_2, () -> setMode(TextureMode.FLOOR));
        bindHotkey(inputMap, actionMap, KeyEvent.VK_3, () -> setMode(TextureMode.CEILING));
        bindHotkey(inputMap, actionMap, KeyEvent.VK_4, () -> setMode(TextureMode.FINISH));
        bindHotkey(inputMap, actionMap, KeyEvent.VK_V, () -> selectTool(Tool.BRUSH));
        bindHotkey(inputMap, actionMap, KeyEvent.VK_N, () -> selectTool(Tool.ERASER));
        bindHotkey(inputMap, actionMap, KeyEvent.VK_B, () -> selectTool(Tool.FILL));
        bindHotkey(inputMap, actionMap, KeyEvent.VK_I, () -> selectTool(Tool.PICK));
        bindHotkey(inputMap, actionMap, KeyEvent.VK_OPEN_BRACKET, () -> sizeSlider.setValue(sizeSlider.getValue() - 1));
        bindHotkey(inputMap, actionMap, KeyEvent.VK_CLOSE_BRACKET, () -> sizeSlider.setValue(sizeSlider.getValue() + 1));
    }
    //endregion
    //endregion

    //region Components
    private final class WeightBar extends JComponent {
        WeightBar() { setToolTipText("Weight of each texture in memory: what the game loads"); }

        private long weight(int m) { return (long) textures[m].length * textures[m][0].length * 4L; }
        private String label(int m) {
            return (MODE_NAMES[m]) + " " + formatBytes(weight(m));
        }
        void refresh() { revalidate(); repaint(); }
        @Override public Dimension getPreferredSize() {
            FontMetrics metrics = getFontMetrics(font(12f, true));
            int width = 0;
            for (int m = 0; m < 4; m++) width += metrics.stringWidth(label(m)) + (m < 3 ? metrics.stringWidth("   ") : 0);
            return new Dimension(width + 4, 28);
        }
        @Override protected void paintComponent(Graphics graphics) {
            Graphics2D g2d = smooth(graphics);
            FontMetrics metrics = g2d.getFontMetrics(font(12f, true));
            int x = 0, baseline = (getHeight() + metrics.getAscent() - metrics.getDescent()) / 2;
            for (int m = 0; m < 4; m++) {
                g2d.setFont(font(12f, m == mode.ordinal()));
                g2d.setColor(weight(m) > HEAVY_WEIGHT ? WARN : m == mode.ordinal() ? TEXT : MUTED);
                String text = label(m);
                g2d.drawString(text, x, baseline);
                x += g2d.getFontMetrics().stringWidth(text) + metrics.stringWidth("   ");
            }
            g2d.dispose();
        }
    }
    private final class ModeTab extends JComponent {
        private final TextureMode tabMode;
        private boolean selected, hover;

        ModeTab(TextureMode tabMode) {
            this.tabMode = tabMode;
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            setToolTipText((MODE_NAMES[tabMode.ordinal()]) + "   [" + (tabMode.ordinal() + 1) + "]");
            addMouseListener(new MouseAdapter() {
                @Override public void mouseEntered(MouseEvent mouseEvent) { hover = true; repaint(); }
                @Override public void mouseExited(MouseEvent mouseEvent) { hover = false; repaint(); }
                @Override public void mouseReleased(MouseEvent mouseEvent) { if (contains(mouseEvent.getPoint())) setMode(tabMode); }
            });
        }

        void setSelected(boolean value) { if (selected != value) { selected = value; repaint(); } }
        @Override protected void paintComponent(Graphics graphics) {
            Graphics2D g2d = smooth(graphics);
            int w = getWidth(), h = getHeight();
            Theme theme = Theme.of(currentStyle);
            g2d.setColor(selected ? mix(theme.normal(), HILITE, 0.5f) : hover ? theme.hover() : theme.normal());
            g2d.fillRoundRect(0, 0, w - 1, h - 1, 12, 12);
            g2d.setColor(selected ? HILITE : theme.accent());
            g2d.setStroke(new BasicStroke(selected ? 2f : 1f));
            g2d.drawRoundRect(0, 0, w - 1, h - 1, 12, 12);
            int box = h - 14;
            Graphics2D clippedG2d = (Graphics2D) g2d.create();
            clippedG2d.setClip(new RoundRectangle2D.Double(7, 7, box, box, 6, 6));
            drawFitted(clippedG2d, image(tabMode.ordinal()), box, box, tabMode.ordinal());
            clippedG2d.dispose();
            g2d.setColor(new Color(0, 0, 0, 120));
            g2d.setStroke(new BasicStroke(1f));
            g2d.drawRoundRect(7, 7, box, box, 6, 6);
            int tx = 7 + box + 8, tw = w - tx - 6;
            int[][] t = textures[tabMode.ordinal()];
            g2d.setFont(font(13f, true));
            FontMetrics fontMetrics = g2d.getFontMetrics();
            g2d.setColor(Color.WHITE);
            g2d.drawString(ellipsize((MODE_NAMES[tabMode.ordinal()]), fontMetrics, tw), tx, h / 2 - 1);
            g2d.setFont(font(11f, false));
            g2d.setColor(selected ? new Color(225, 235, 255) : MUTED);
            g2d.drawString(t[0].length + " × " + t.length, tx, h / 2 + 14);
            g2d.dispose();
        }
    }
    private final class TilePreview extends JComponent {
        TilePreview() { setPreferredSize(new Dimension(100, 68)); }

        @Override protected void paintComponent(Graphics graphics) {
            Graphics2D g2d = smooth(graphics);
            BufferedImage img = image(mode.ordinal());
            int box = Math.min(getWidth(), getHeight());
            double scale = Math.min(box / (3.0 * img.getWidth()), box / (3.0 * img.getHeight()));
            int tw = Math.max(1, (int) Math.round(img.getWidth() * scale)), th = Math.max(1, (int) Math.round(img.getHeight() * scale));
            int x0 = (getWidth() - tw * 3) / 2, y0 = (getHeight() - th * 3) / 2;
            g2d.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
            for (int ty = 0; ty < 3; ty++) for (int tx = 0; tx < 3; tx++) g2d.drawImage(img, x0 + tx * tw, y0 + ty * th, tw, th, null);
            g2d.setColor(new Color(0, 0, 0, 140));
            g2d.drawRect(x0, y0, tw * 3, th * 3);
            g2d.dispose();
        }
    }
    private final class TextureCanvas extends GridCanvas {
        TextureCanvas() { }

        @Override protected void paintContent(Graphics2D g2d, int x0, int y0, int x1, int y1) {
            BufferedImage img = image(mode.ordinal());
            g2d.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
            int sx0 = Math.max(0, x0 - 1), sy0 = Math.max(0, y0 - 1);
            int sx1 = Math.min(cols, x1 + 2), sy1 = Math.min(rows, y1 + 2);
            g2d.drawImage(img, px(sx0), py(sy0), px(sx1), py(sy1), sx0, sy0, sx1, sy1, null);
            if (cell >= 6) {
                g2d.setColor(new Color(0, 0, 0, 80));
                for (int x = x0; x <= x1 + 1; x++) g2d.drawLine(px(x), py(y0), px(x), py(y1 + 1));
                for (int y = y0; y <= y1 + 1; y++) g2d.drawLine(px(x0), py(y), px(x1 + 1), py(y));
            }
            g2d.setColor(new Color(0, 0, 0, 170));
            g2d.drawRect(px(0) - 1, py(0) - 1, px(cols) - px(0) + 1, py(rows) - py(0) + 1);
        }
        @Override protected void paintOverlay(Graphics2D g2d, int x0, int y0, int x1, int y1) {
            if (hoverX < 0) return;
            int size = currentTool == Tool.BRUSH ? brushSize : currentTool == Tool.ERASER ? eraserSize : 1;
            Color fill = currentTool == Tool.ERASER ? new Color(255, 255, 255, 150) : alpha(new Color(colorPicker.getColor()), 190);
            double radius = (size - 1) / 2.0, radiusSq = radius * radius + 0.0001;
            for (int y = Math.max(0, (int) Math.floor(hoverY - radius)); y <= Math.min(rows - 1, (int) Math.ceil(hoverY + radius)); y++)
                for (int x = Math.max(0, (int) Math.floor(hoverX - radius)); x <= Math.min(cols - 1, (int) Math.ceil(hoverX + radius)); x++) {
                    double dx = x - hoverX, dy = y - hoverY;
                    if (dx * dx + dy * dy > radiusSq) continue;
                    int rx = px(x), ry = py(y), rw = Math.max(1, px(x + 1) - rx), rh = Math.max(1, py(y + 1) - ry);
                    if (currentTool == Tool.BRUSH || currentTool == Tool.ERASER) { g2d.setColor(fill); g2d.fillRect(rx, ry, rw, rh); }
                    g2d.setColor(new Color(255, 255, 255, 230));
                    g2d.drawRect(rx, ry, rw - 1, rh - 1);
                    g2d.setColor(new Color(0, 0, 0, 160));
                    if (rw > 4) g2d.drawRect(rx + 1, ry + 1, rw - 3, rh - 3);
                }
        }

        @Override protected void pointerPressed(int x, int y, MouseEvent mouseEvent) {
            boolean right = SwingUtilities.isRightMouseButton(mouseEvent);
            if (!inGrid(x, y)) return;
            int m = mode.ordinal();
            if (mouseEvent.isAltDown() && !right) { pickColor(x, y); return; }
            Tool tool = right ? Tool.ERASER : currentTool;
            switch (tool) {
                case BRUSH, ERASER -> {
                    beginStroke();
                    strokeTool = tool;
                    if (tool == Tool.BRUSH) colorPicker.remember();
                    int size = tool == Tool.BRUSH ? brushSize : eraserSize;
                    strokeLastX = x; strokeLastY = y;
                    if (stamp(x, y, size, tool == Tool.BRUSH ? colorPicker.getColor() : TextureFile.EMPTY_COLOR)) touch();
                }
                case FILL -> {
                    beginStroke();
                    colorPicker.remember();
                    if (floodFill(x, y, colorPicker.getColor())) touch();
                    strokeSnapshot = null;
                    strokeCopiedRows = null;
                }
                case PICK -> { pickColor(x, y); selectTool(Tool.BRUSH); }
            }
        }
        @Override protected void pointerDragged(int x, int y, MouseEvent mouseEvent) {
            if (strokeTool == null) return;
            int size = strokeTool == Tool.BRUSH ? brushSize : eraserSize;
            boolean[] any = {false};
            Point at = clampStrokePoint(x, y, cols, rows);
            int color = strokeTool == Tool.BRUSH ? colorPicker.getColor() : TextureFile.EMPTY_COLOR;
            line(strokeLastX, strokeLastY, at.x, at.y, (px, py) -> any[0] |= stamp(px, py, size, color));
            strokeLastX = at.x; strokeLastY = at.y;
            if (any[0]) touch();
        }
        @Override protected void pointerReleased(int x, int y, MouseEvent mouseEvent) {
            if (strokeTool != null) pointerDragged(x, y, mouseEvent);
            boolean wasBusy = strokeTool != null;
            strokeTool = null;
            strokeSnapshot = null;
            strokeCopiedRows = null;
            if (wasBusy) {
                updateHover();
                repaint(); preview.repaint(); for (ModeTab tab : tabs) tab.repaint();
            }
        }
    }
    //endregion
}