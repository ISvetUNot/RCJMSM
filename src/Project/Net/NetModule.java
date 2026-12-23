package Project.Net;

import Project.Audio.*;
import Project.Core.*;
import Project.Game.*;
import Project.Helpers.*;

import java.awt.*;
import java.awt.event.KeyEvent;
import java.io.IOException;
import java.util.*;
import java.util.List;

public final class NetModule implements GameModule {
    //region Variables
    private static final double FLASH_SECONDS = 1.5;
    private static final int MARGIN = 12, LINE_HEIGHT = 18;
    private static final Font TEXT_FONT = FontCache.get(Font.SANS_SERIF, Font.BOLD, 14);
    private static final Color TEXT_SHADOW = new Color(0, 0, 0, 200);

    private NetSession session;
    private boolean handingOff;
    private double finishSeconds = Double.NaN;
    private final Set<Integer> finishedSeen = new HashSet<>();
    private double flashLeft;
    //endregion

    //region Identity
    @Override public String id() { return "net"; }
    //endregion

    //region Run Lifecycle
    @Override public void onRunStart(GameContext context) {
        GameView.miniMapMarkers = NetModule::markersOnFloor;
        finishSeconds = Double.NaN;
        flashLeft = 0;
        finishedSeen.clear();
        NetSession current = session(context);
        if (current == null) return;
        for (Rival rival : current.rivals()) {
            if (!Double.isNaN(rival.finishSeconds())) finishedSeen.add(rival.id());
        }
        if (!canonical(current.spec()).equals(specOf(context))) {
            matchRace(context, current);
            return;
        }
        publish(context, current);
    }
    private void matchRace(GameContext context, NetSession current) {
        if (handingOff) {
            leave(context, current);
            return;
        }
        handingOff = true;
        try { context.useMaze(current.maze(), current.spec().fog()); }
        catch (RuntimeException exception) { leave(context, current); }
        finally { handingOff = false; }
    }

    private void leave(GameContext context, NetSession current) {
        current.close();
        context.clearMaze();
        session = null;
        context.flash("Multiplayer closed: the maze changed.");
    }

    @Override public void onRunFinish(GameContext context) {
        finishSeconds = 0;
        NetSession current = session(context);
        if (current == null) return;
        publish(context, current);
        current.leaveGracefully();
        session = null;
        context.clearMaze();
    }
    //endregion

    //region Simulation
    @Override public void update(GameContext context, double seconds) {
        NetSession current = session(context);
        if (current == null) return;
        publish(context, current);
        flashLeft = Math.max(0, flashLeft - seconds);
        if (!Double.isNaN(finishSeconds)) return;
        for (Rival rival : current.rivals()) {
            if (!Double.isNaN(rival.finishSeconds()) && finishedSeen.add(rival.id())) {
                flashLeft = FLASH_SECONDS;
                context.flash(String.format("%s finished first!", playerName(rival.id())));
            }
        }
    }
    private void publish(GameContext context, NetSession current) {
        current.publish(context.playerX(), context.playerY(), context.currentFloor(), context.cameraAngle(), finishSeconds);
    }
    //endregion

    //region Painting
    @Override public void paintHud(GameContext context, Graphics2D g2d, int width, int height) {
        NetSession current = session(context);
        if (current == null) return;
        if (NetSettings.showPlayers()) {
            for (Rival rival : current.rivals()) {
                Projection.Sprite sprite = rivalSprite(rival, context.currentFloor(), context.playerX(), context.playerY(),
                        context.cameraAngle(), context.cameraPitch(), context.eyeHeight(), width, height, context.map());
                if (sprite == null) continue;
                Color color = rivalColor(rival.id(), current);
                String name = playerName(rival.id());
                double now = System.nanoTime() / 1e9;
                sprite.paint(g2d, height, g -> {
                    if (NetSettings.simplePlayerSprite()) RivalSprite.paint(g, sprite, color, name);
                    else PlayerSprite.paint(g, sprite, rival, color, name, now);
                });
            }
        }
        drawList(g2d, current);
    }
    @Override public boolean onKey(GameContext context, KeyEvent keyEvent, boolean down) {
        if (!down || !KeyBindings.matches(KeyBindings.Action.GHOST, keyEvent) || session(context) == null) return false;
        NetSettings.setShowPlayers(!NetSettings.showPlayers());
        return true;
    }
    static Projection.Sprite rivalSprite(Rival rival, int floor, double px, double py, double angle, double pitch,
                                         double eyeHeight, int width, int height, int[][] map) {
        if (rival.floor() != floor || !Double.isFinite(rival.x()) || !Double.isFinite(rival.y())) return null;
        return Projection.project(px, py, angle, pitch, eyeHeight, rival.x(), rival.y(), width, height, map);
    }

    private void drawList(Graphics2D g2d, NetSession current) {
        List<String> lines = new ArrayList<>();
        lines.add(String.format("Players: %d", current.playerCount()));
        for (Rival rival : current.rivals()) lines.add(rivalLine(rival, current));
        Graphics2D g = (Graphics2D) g2d.create();
        try {
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_OFF);
            g.setFont(TEXT_FONT);
            int y = MARGIN + LINE_HEIGHT;
            for (String line : lines) {
                g.setColor(TEXT_SHADOW);
                g.drawString(line, MARGIN + 1, y + 1);
                g.setColor(Color.WHITE);
                g.drawString(line, MARGIN, y);
                y += LINE_HEIGHT;
            }
        } finally {
            g.dispose();
        }
    }
    private String rivalLine(Rival rival, NetSession current) {
        String name = playerName(rival.id());
        if (!Double.isNaN(rival.finishSeconds())) return String.format("%s: finished", name);
        return String.format("%s: playing", name);
    }
    static List<GameView.MiniMapMarker> markersOnFloor(int floor) {
        NetSession current = NetSession.current();
        if (current == null || !NetSettings.showPlayers()) return List.of();
        List<GameView.MiniMapMarker> markers = new ArrayList<>();
        for (Rival rival : current.rivals()) {
            if (rival.floor() != floor || !Double.isFinite(rival.x()) || !Double.isFinite(rival.y())) continue;
            markers.add(new GameView.MiniMapMarker(rival.x(), rival.y(), rivalColor(rival.id(), current).getRGB(), playerName(rival.id())));
        }
        return markers;
    }
    private static final Color[] PLAYER_COLORS = {
            new Color(235, 70, 70), new Color(245, 140, 40), new Color(235, 210, 50), new Color(120, 200, 70),
            new Color(60, 200, 170), new Color(70, 140, 240), new Color(160, 90, 235), new Color(235, 90, 190)
    };
    private static Color rivalColor(int id, NetSession session) {
        List<Integer> active = new ArrayList<>();
        active.add(session.localId());
        for (Rival rival : session.rivals()) if (!active.contains(rival.id())) active.add(rival.id());
        java.util.Collections.sort(active);
        int rank = Math.max(0, active.indexOf(id));
        return PLAYER_COLORS[rank % PLAYER_COLORS.length];
    }
    //endregion

    //region Helpers
    private NetSession session(GameContext context) {
        if (session != null && session.isClosed()) {
            session = null;
            if (NetSession.current() == null) {
                context.clearMaze();
                context.flash("Lost the connection to the multiplayer game.");
            }
        }
        if (session == null) session = NetSession.current();
        return session;
    }

    private static MazeSpec specOf(GameContext context) {
        return new MazeSpec(context.isCustomMap() ? MazeData.CUSTOM_SEED : context.seed(), context.mazeWidth(), context.mazeHeight(), context.floorCount(),
                context.hasFloors(), context.fogOfWar(), context.finishMode());
    }
    private static MazeSpec canonical(MazeSpec spec) {
        int floors = spec.hasFloors() ? Math.max(2, spec.floors()) : 1;
        int width = spec.width() % 2 == 0 ? spec.width() + 1 : spec.width();
        int height = spec.height() % 2 == 0 ? spec.height() + 1 : spec.height();
        return new MazeSpec(SeedUtil.normalize(spec.seed()), width, height, floors, spec.hasFloors(), spec.fog(),
                spec.finishMode());
    }
    private static String playerName(int id) { return String.format("Player %d", id); }
    //endregion
}