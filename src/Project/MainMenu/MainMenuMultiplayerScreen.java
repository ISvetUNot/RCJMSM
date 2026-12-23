package Project.MainMenu;

import Project.Helpers.EditorKit;
import Project.Net.*;
import Project.StyleUI.*;

import javax.swing.*;
import java.awt.*;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;

public final class MainMenuMultiplayerScreen extends MainMenuPanel {
    //region Variables
    //region Layout
    private static final int CARD_X = 20, CARD_WIDTH = 920, CARD_PAD = 8;
    private static final int TITLE_TOP = 10, TITLE_HEIGHT = 32, BACK_WIDTH = 96, TITLE_X = 140, TITLE_WIDTH = 680;
    private static final int LEFT_X = 40, RIGHT_X = 492, SECTION_WIDTH = 428, DIVIDER_X = 480;
    private static final int SECTION_TOP = 48, CONTENT_TOP = 76;
    private static final int NAME_TOP = 94, PORT_CAPTION_TOP = 136, PORT_TOP = 154, SAVE_TOP = 196, SAVE_WIDTH = 130;
    private static final int HALF_GAP = 12, HALF_WIDTH = (SECTION_WIDTH - HALF_GAP) / 2;
    private static final int ENDPOINT_CAPTION_TOP = 228, ENDPOINT_TOP = 245, ENDPOINT_HEIGHT = 28;
    private static final int DIVIDER_TOP = 280, SEARCH_TOP = 288, SEARCH_HEIGHT = 30;
    private static final int STATUS_TOP = 322, STATUS_HEIGHT = 18;
    private static final int ROW_TOP = 342, ROW_STEP = 33, ROW_HEIGHT = 26, JOIN_WIDTH = 70, ROW_LABEL_WIDTH = 340;
    //endregion
    //region Limits
    private static final int MAX_ROWS = 5, MAX_LOBBY_ROWS = 8, MIN_PORT = 1024, MAX_PORT = 65535, MIN_PLAYERS = 2, MAX_PLAYERS = 8;
    private static final int NAME_LIMIT = 32, PORT_DIGITS = 5;
    private static final Duration SEARCH_TIMEOUT = Duration.ofSeconds(2);
    //endregion
    //endregion
    //region Widgets
    private final StyledLabel heading, nameCaption, portCaption, playersCaption, endpointCaption, status;
    private final StyledLabel lobbyHeading, lobbyStatus;
    private final StyledTextField nameField, portField, endpointField;
    private final StyledComboBox playersBox;
    private final StyledButton saveButton, searchButton, createLanButton, directJoinButton, backButton, stopConnectingButton;
    private final StyledButton lobbyReadyButton, lobbyLeaveButton;
    private final StyledLabel[] rowLabels = new StyledLabel[MAX_ROWS];
    private final StyledLabel[] lobbyRows = new StyledLabel[MAX_LOBBY_ROWS];
    private final StyledButton[] joinButtons = new StyledButton[MAX_ROWS];
    //endregion
    //region State
    private List<RoomDirectory.Room> rooms = List.of();
    private boolean busy;
    private boolean connecting, cancelRequested;
    private Thread asyncWorker;
    private boolean lobbyMode, lobbyStartHandled;
    private NetSession activeSession;
    private MazeSpec activeSpec;
    private Project.Helpers.MazeData activeMaze;
    private int cardTop;
    private final Timer lobbyTimer = new Timer(150, _ -> refreshLobby());
    //endregion

    //region Constructors
    public MainMenuMultiplayerScreen(MainMenuView menu) {
        super(menu);
        heading = label("Multiplayer", MainMenuCanvas.ACCENT);
        nameCaption = label("Player name", MainMenuCanvas.TEXT);
        portCaption = label("LAN port", MainMenuCanvas.TEXT);
        playersCaption = label("Max players (2-8)", MainMenuCanvas.TEXT);
        endpointCaption = label("Connect to a LAN host (host:port)", MainMenuCanvas.TEXT);
        status = label("", MainMenuCanvas.MUTED);
        lobbyHeading = label("Waiting Room", MainMenuCanvas.ACCENT);
        lobbyStatus = label("", MainMenuCanvas.MUTED);
        nameField = new StyledTextField(menu.style(), "");
        portField = new StyledTextField(menu.style(), "");
        endpointField = new StyledTextField(menu.style(), "");
        playersBox = new StyledComboBox(menu.style(), playerChoices());
        nameField.limitInput(NAME_LIMIT, c -> c >= ' ');
        portField.limitInput(PORT_DIGITS, MainMenuMultiplayerScreen::isDigit);
        portField.setHorizontalAlignment(JTextField.CENTER);
        endpointField.limitInput(253, c -> c >= ' ');
        portField.setToolTipText("TCP port for the LAN game. Use a port allowed by your local firewall.");
        endpointField.setToolTipText("Enter a host name or IP address, optionally followed by :port; IPv6 uses [address]:port.");
        saveButton = button("Save");
        searchButton = button("Search");
        createLanButton = button("Create LAN Room");
        directJoinButton = button("Join");
        backButton = button("BACK");
        stopConnectingButton = button("Stop Connecting");
        lobbyReadyButton = button("Confirm Ready");
        lobbyLeaveButton = button("Leave Room");

        saveButton.addActionListener(_ -> saveSettings());
        searchButton.addActionListener(_ -> search());
        createLanButton.addActionListener(_ -> createRoom());
        directJoinButton.addActionListener(_ -> joinDirect());
        backButton.addActionListener(_ -> menu.showMain());
        stopConnectingButton.addActionListener(_ -> stopConnecting());
        lobbyReadyButton.addActionListener(_ -> toggleReady());
        lobbyLeaveButton.addActionListener(_ -> leaveLobby());
        for (int i = 0; i < MAX_LOBBY_ROWS; i++) lobbyRows[i] = label("", MainMenuCanvas.TEXT);
        for (int i = 0; i < MAX_ROWS; i++) {
            int index = i;
            rowLabels[i] = label("", MainMenuCanvas.TEXT);
            joinButtons[i] = button("Join");
            joinButtons[i].addActionListener(_ -> join(index));
        }

        add(heading);
        add(nameCaption);
        add(nameField);
        add(portCaption);
        add(portField);
        add(playersCaption);
        add(playersBox);
        add(saveButton);
        add(endpointCaption);
        add(endpointField);
        add(directJoinButton);
        add(searchButton);
        add(createLanButton);
        for (int i = 0; i < MAX_ROWS; i++) {
            add(rowLabels[i]);
            add(joinButtons[i]);
        }
        add(status);
        add(stopConnectingButton);
        add(backButton);
        add(lobbyHeading);
        add(lobbyStatus);
        for (StyledLabel lobbyRow : lobbyRows) add(lobbyRow);
        add(lobbyReadyButton);
        add(lobbyLeaveButton);
        for (StyledButton joinButton : joinButtons) joinButton.setVisible(false);
        for (StyledLabel rowLabel : rowLabels) rowLabel.setVisible(false);
        stopConnectingButton.setVisible(false);
        setLobbyMode(false);
    }
    //endregion

    //region Layout
    @Override public void setVisible(boolean visible) {
        super.setVisible(visible);
        if (visible) {
            loadSettings();
            if (lobbyMode) lobbyTimer.start();
        } else lobbyTimer.stop();
    }
    @Override protected Runnable mazeAction() { return this::createRoom; }
    @Override protected int mazeWidth() { return MazeSettingsPanel.SECTION_WIDTH; }
    @Override protected void layoutDesign() {
        cardTop = (menu.screenHeight() - fullHeight()) / 2;
        setCard(CARD_X, cardTop, CARD_WIDTH, fullHeight());
        if (lobbyMode) {
            canvas.text(lobbyHeading, 26, TITLE_X, cardTop + TITLE_TOP, TITLE_WIDTH, TITLE_HEIGHT);
            layoutLobby();
        } else {
            canvas.text(heading, 26, TITLE_X, cardTop + TITLE_TOP, TITLE_WIDTH, TITLE_HEIGHT);
            canvas.place(backButton, LEFT_X, cardTop + TITLE_TOP, BACK_WIDTH, TITLE_HEIGHT);
            placeMaze(LEFT_X, cardTop + CONTENT_TOP);
            placeCreateButtons();
            layoutNetwork();
        }
    }
    private void placeCreateButtons() {
        MazeSettingsPanel maze = menu.maze();
        int x = LEFT_X + maze.startX();
        int y = cardTop + CONTENT_TOP + maze.startY();
        int gap = 6;
        int width = maze.startWidth();
        int buttonWidth = (width - gap) / 2;
        canvas.place(createLanButton, x, y, width, 40);
    }
    private void layoutLobby() {
        canvas.text(lobbyStatus, 15, LEFT_X + 40, cardTop + 92, CARD_WIDTH - 80, 24);
        for (int i = 0; i < MAX_LOBBY_ROWS; i++)
            canvas.text(lobbyRows[i], 17, LEFT_X + 100, cardTop + 140 + i * 36, CARD_WIDTH - 200, 28);
        int buttonY = cardTop + fullHeight() - 62;
        canvas.place(lobbyReadyButton, LEFT_X + 225, buttonY, 190, 42);
        canvas.place(lobbyLeaveButton, LEFT_X + 445, buttonY, 190, 42);
    }
    private static int fullHeight() {
        int rowsBottom = ROW_TOP + (MAX_ROWS - 1) * ROW_STEP + ROW_HEIGHT;
        return Math.max(CONTENT_TOP + MazeSettingsPanel.maxDesignHeight(), rowsBottom) + CARD_PAD;
    }
    private void layoutNetwork() {
        canvas.textLeft(nameCaption, 12, RIGHT_X, cardTop + SECTION_TOP + 28, SECTION_WIDTH, 16);
        canvas.place(nameField, RIGHT_X, cardTop + NAME_TOP, SECTION_WIDTH, 30);
        canvas.text(portCaption, 12, RIGHT_X, cardTop + PORT_CAPTION_TOP, HALF_WIDTH, 16);
        canvas.place(portField, RIGHT_X, cardTop + PORT_TOP, HALF_WIDTH, 30);
        int playersX = RIGHT_X + HALF_WIDTH + HALF_GAP;
        canvas.text(playersCaption, 12, playersX, cardTop + PORT_CAPTION_TOP, HALF_WIDTH, 16);
        canvas.combo(playersBox, playersX, cardTop + PORT_TOP, HALF_WIDTH, 30);
        canvas.place(saveButton, RIGHT_X, cardTop + SAVE_TOP, SAVE_WIDTH, 30);
        canvas.textLeft(endpointCaption, 12, RIGHT_X, cardTop + ENDPOINT_CAPTION_TOP, SECTION_WIDTH, 16);
        canvas.place(endpointField, RIGHT_X, cardTop + ENDPOINT_TOP, SECTION_WIDTH - JOIN_WIDTH - HALF_GAP, ENDPOINT_HEIGHT);
        canvas.place(directJoinButton, RIGHT_X + SECTION_WIDTH - JOIN_WIDTH, cardTop + ENDPOINT_TOP, JOIN_WIDTH, ENDPOINT_HEIGHT);
        canvas.place(searchButton, RIGHT_X, cardTop + SEARCH_TOP, SECTION_WIDTH, SEARCH_HEIGHT);
        canvas.text(status, 12, RIGHT_X, cardTop + STATUS_TOP, SECTION_WIDTH, STATUS_HEIGHT);
        canvas.place(stopConnectingButton, RIGHT_X, cardTop + SEARCH_TOP, SECTION_WIDTH, SEARCH_HEIGHT);
        for (int i = 0; i < MAX_ROWS; i++) {
            int y = cardTop + ROW_TOP + i * ROW_STEP;
            canvas.textLeft(rowLabels[i], 12, RIGHT_X, y + 3, ROW_LABEL_WIDTH, 22);
            canvas.place(joinButtons[i], RIGHT_X + SECTION_WIDTH - JOIN_WIDTH, y, JOIN_WIDTH, ROW_HEIGHT);
        }
    }
    @Override protected void paintDecorations(Graphics graphics) {
        Graphics2D g2d = (Graphics2D) graphics.create();
        try {
            if (lobbyMode) return;
            g2d.setColor(new Color(71, 73, 79));
            double scale = canvas.scale();
            int thickness = Math.max(1, (int) Math.round(scale));
            int sectionHeight = fullHeight() - CARD_PAD - SECTION_TOP;
            g2d.fillRect(canvas.x(DIVIDER_X), canvas.y(cardTop + SECTION_TOP), thickness, (int) Math.round(sectionHeight * scale));
            g2d.fillRect(canvas.x(RIGHT_X), canvas.y(cardTop + DIVIDER_TOP), (int) Math.round(SECTION_WIDTH * scale), thickness);
        } finally { g2d.dispose(); }
    }
    private static String[] playerChoices() {
        String[] choices = new String[MAX_PLAYERS - MIN_PLAYERS + 1];
        for (int i = 0; i < choices.length; i++) choices[i] = String.valueOf(MIN_PLAYERS + i);
        return choices;
    }
    //endregion

    //region Settings
    private void loadSettings() {
        nameField.setText(NetSettings.playerName());
        portField.setText(String.valueOf(NetSettings.port()));
        playersBox.setSelectedIndex(NetSettings.maxPlayers() - MIN_PLAYERS);
    }
    private boolean saveSettings() {
        Integer port = EditorKit.parseInteger(portField.getText());
        if (port == null || port < MIN_PORT || port > MAX_PORT) {
            setStatus("The port must be between 1024 and 65535.");
            return false;
        }
        NetSettings.setPlayerName(nameField.getText());
        NetSettings.setPort(port);
        NetSettings.setMaxPlayers(playersBox.getSelectedIndex() + MIN_PLAYERS);
        loadSettings();
        setStatus("Settings saved.");
        return true;
    }
    //endregion

    //region Rooms
    private void search() {
        runAsync("Searching the LAN for rooms...", () -> {
            List<RoomDirectory.Room> found = new ArrayList<>(RoomDirectory.search(SEARCH_TIMEOUT));
            return () -> showRooms(found);
        });
    }
    private void showRooms(List<RoomDirectory.Room> found) {
        rooms = List.copyOf(found);
        for (int i = 0; i < MAX_ROWS; i++) {
            boolean shown = i < rooms.size();
            rowLabels[i].setVisible(shown);
            joinButtons[i].setVisible(shown);
            if (!shown) continue;
            RoomDirectory.Room room = rooms.get(i);
            String label = String.format("%1$s   %2$d/%3$d players   seed %4$s   %5$dx%6$d", room.name(), room.players(), room.maxPlayers(),
                    room.spec().seed(), room.spec().width(), room.spec().height());
            rowLabels[i].setText(label);
            joinButtons[i].setEnabled(room.players() < room.maxPlayers());
        }
        setStatus(rooms.isEmpty() ? "No rooms found on the LAN." : String.format("Found %d room(s).", rooms.size()));
    }
    private void join(int index) {
        if (index >= rooms.size()) return;
        RoomDirectory.Room room = rooms.get(index);
        if (room.players() >= room.maxPlayers()) {
            setStatus("That room is full.");
            return;
        }
        runAsync(String.format("Joining %1$s:%2$d...", room.host(), room.port()), () -> {
            NetSession.Joined joined = NetSession.join(room.host(), room.port(), room.id());
            return () -> startWith(joined);
        }, true);
    }
    private void joinDirect() {
        NetEndpoint endpoint;
        try { endpoint = NetEndpoint.parse(endpointField.getText(), NetSettings.port()); }
        catch (IllegalArgumentException exception) {
            setStatus("Enter a host name or IP address, optionally followed by :port.");
            return;
        }
        runAsync(String.format("Joining %1$s:%2$d...", endpoint.host(), endpoint.port()), () -> {
            NetSession.Joined joined = NetSession.join(endpoint.host(), endpoint.port());
            return () -> startWith(joined);
        }, true);
    }
    private void createRoom() {
        if (!saveSettings()) return;
        MazeSpec spec = currentSpec();
        if (spec == null) return;
        int port = NetSettings.port();
        menu.maze().applyMazeSpec(spec);
        menu.maze().saveMazeSettings();
        runAsync(String.format("Opening a room on port %d...", port), () -> {
            NetSession previous = NetSession.current();
            if (previous != null) previous.close();
            Project.Helpers.MazeData maze = NetSession.buildMaze(spec);
            NetSession.host(port, spec, maze);
            return () -> enterLobby(NetSession.current(), spec, maze);
        });
    }
    private MazeSpec currentSpec() {
        try { return MainMenuMultiplayerSpec.fromMaze(menu.maze()); }
        catch (NumberFormatException exception) {
            setStatus("Check the maze size first.");
            return null;
        }
    }
    private void startWith(NetSession.Joined joined) {
        NetSession session = NetSession.current();
        if (joined.started()) {
            if (session != null && !session.isClosed()) menu.startRace(joined.spec(), joined.maze());
            else setStatus("Connection lost; the waiting room has closed.");
            return;
        }
        enterLobby(session, joined.spec(), joined.maze());
    }

    private void enterLobby(NetSession session, MazeSpec spec, Project.Helpers.MazeData maze) {
        if (session == null || session.isClosed()) {
            setStatus("Connection lost; the waiting room has closed.");
            return;
        }
        activeSession = session;
        activeSpec = spec;
        activeMaze = maze;
        lobbyStartHandled = false;
        setLobbyMode(true);
        lobbyTimer.start();
        refreshLobby();
    }

    private void toggleReady() {
        NetSession session = activeSession;
        if (session == null || session.isClosed()) return;
        session.setLocalReady(!session.isLocalReady());
        refreshLobby();
    }


    private void refreshLobby() {
        if (!lobbyMode || activeSession == null) return;
        NetSession current = NetSession.current();
        if (activeSession.isClosed() && current != null) activeSession = current;
        if (activeSession.isClosed()) {
            lobbyTimer.stop();
            setLobbyMode(false);
            setStatus("Connection lost; the waiting room has closed.");
            return;
        }
        NetSession.LobbyState state = activeSession.lobbyState();
        List<NetSession.LobbyPlayer> players = state.players();
        int readyCount = 0;
        for (int i = 0; i < MAX_LOBBY_ROWS; i++) {
            boolean shown = i < players.size();
            lobbyRows[i].setVisible(shown);
            if (!shown) continue;
            NetSession.LobbyPlayer player = players.get(i);
            if (player.ready()) readyCount++;
            String name = player.id() == activeSession.localId()
                    ? String.format("You (player %d)", player.id())
                    : player.host() ? String.format("Host (player %d)", player.id())
                    : String.format("Player %d", player.id());
            String readiness = (player.ready()
                    ? "Ready" : "Not ready");
            lobbyRows[i].setText(String.format("%1$s — %2$s", name, readiness));
        }
        lobbyReadyButton.setLocalizationKey(activeSession.isLocalReady()
                ? "Cancel Ready" : "Confirm Ready");
        lobbyReadyButton.setEnabled(!state.started());
        if (players.size() < 2)
            lobbyStatus.setText("Waiting for at least one more player...");
        else if (state.started())
            lobbyStatus.setText("Everyone is ready. Starting...");
        else
            lobbyStatus.setText(String.format("%1$d of %2$d players are ready.", readyCount, players.size()));
        if (state.started() && !lobbyStartHandled) {
            lobbyStartHandled = true;
            lobbyTimer.stop();
            MazeSpec spec = activeSpec;
            Project.Helpers.MazeData maze = activeMaze;
            if (spec != null && maze != null) menu.startRace(spec, maze);
        }
        repaint();
    }

    public void leaveLobby() {
        lobbyTimer.stop();
        NetSession current = NetSession.current();
        if (current != null) current.close();
        else if (activeSession != null && !activeSession.isClosed()) activeSession.close();
        activeSession = null;
        activeSpec = null;
        activeMaze = null;
        lobbyStartHandled = false;
        setLobbyMode(false);
    }

    private void setLobbyMode(boolean shown) {
        lobbyMode = shown;
        boolean configuration = !shown;
        heading.setVisible(configuration);
        nameCaption.setVisible(configuration);
        portCaption.setVisible(configuration);
        playersCaption.setVisible(configuration);
        endpointCaption.setVisible(configuration);
        nameField.setVisible(configuration);
        portField.setVisible(configuration);
        playersBox.setVisible(configuration);
        saveButton.setVisible(configuration);
        searchButton.setVisible(configuration && !connecting);
        createLanButton.setVisible(configuration);
        endpointField.setVisible(configuration);
        directJoinButton.setVisible(configuration);
        status.setVisible(configuration);
        stopConnectingButton.setVisible(configuration && connecting);
        backButton.setVisible(configuration);
        menu.maze().setVisible(configuration);
        for (int i = 0; i < MAX_ROWS; i++) {
            rowLabels[i].setVisible(configuration && i < rooms.size());
            joinButtons[i].setVisible(configuration && i < rooms.size());
        }
        lobbyHeading.setVisible(shown);
        lobbyStatus.setVisible(shown);
        lobbyReadyButton.setVisible(shown);
        lobbyLeaveButton.setVisible(shown);
        for (StyledLabel lobbyRow : lobbyRows) lobbyRow.setVisible(false);
        if (shown) {
            activeSession = NetSession.current();
            lobbyTimer.start();
        }
        doLayout();
        revalidate();
        repaint();
    }
    //endregion

    //region Background
    private void runAsync(String waitingText, Callable<Runnable> work) {
        runAsync(waitingText, work, false);
    }
    private void runAsync(String waitingText, Callable<Runnable> work, boolean canStopConnecting) {
        if (busy) {
            setStatus("Please wait, a network action is still running.");
            return;
        }
        busy = true;
        connecting = canStopConnecting;
        cancelRequested = false;
        NetSession sessionBefore = NetSession.current();
        searchButton.setVisible(!lobbyMode && !connecting);
        stopConnectingButton.setVisible(!lobbyMode && connecting);
        stopConnectingButton.setEnabled(true);
        setStatus(waitingText);
        Thread worker = new Thread(() -> {
            Runnable done = attempt(work);
            SwingUtilities.invokeLater(() -> {
                busy = false;
                asyncWorker = null;
                boolean cancelled = cancelRequested;
                cancelRequested = false;
                connecting = false;
                searchButton.setVisible(!lobbyMode);
                stopConnectingButton.setVisible(false);
                stopConnectingButton.setEnabled(true);
                if (cancelled) {
                    NetSession current = NetSession.current();
                    if (current != null && current != sessionBefore && !current.isClosed()) current.close();
                    setStatus("Connection attempt cancelled.");
                } else done.run();
            });
        }, "multiplayer-net");
        worker.setDaemon(true);
        asyncWorker = worker;
        worker.start();
    }
    private void stopConnecting() {
        Thread worker = asyncWorker;
        if (!connecting || worker == null || !busy) return;
        cancelRequested = true;
        stopConnectingButton.setEnabled(false);
        setStatus("Cancelling connection...");
        worker.interrupt();
    }
    private Runnable attempt(Callable<Runnable> work) {
        try { return work.call(); }
        catch (Exception exception) {
            String message = exception.getMessage() == null ? exception.getClass().getSimpleName() : exception.getMessage();
            return () -> setStatus(String.format("Network error: %s", message));
        }
    }
    //endregion

    //region Text
    private void setStatus(String text) {
        status.setText(text);
        doLayout();
    }
    private static boolean isDigit(int codePoint) { return codePoint >= '0' && codePoint <= '9'; }
    //endregion
}