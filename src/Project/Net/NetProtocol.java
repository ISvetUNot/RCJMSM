package Project.Net;

import Project.Helpers.*;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.List;

import Project.Helpers.MazeGenerator;

final class NetProtocol {
    //region Constants
    static final int MAGIC = 0x52434A4D;
    static final int VERSION = 17;
    static final int MAX_PLAYERS = 8;
    static final int CONNECT_TIMEOUT_MILLIS = 3000;
    static final int HANDSHAKE_TIMEOUT_MILLIS = 3000;
    static final int SEND_INTERVAL_MILLIS = 100;
    static final long STALE_MILLIS = 3000;
    static final int MAX_SEED_BYTES = 1024;
    static final int MAX_SIZE = 1000;
    static final int MAX_FLOORS = 32;
    static final long MAX_CELLS = 8_000_000L;

    static final byte ACCEPT = 1;
    static final byte REJECT_FULL = 2;
    static final byte REJECT_STARTED = 3;
    static final int DISCOVERY_PORT = Integer.getInteger("rcjms.net.discoveryPort", 7776);
    static final byte DISCOVERY_PROBE = 1;
    static final byte DISCOVERY_ROOM = 2;
    static final int DISCOVERY_REPLY_BYTES = 4096;

    static final byte TYPE_STATE = 1;
    static final byte TYPE_LEAVE = 2;
    static final byte TYPE_READY_REQUEST = 6;
    static final byte TYPE_LOBBY_STATE = 7;
    //endregion

    //region Constructors
    private NetProtocol() {}
    //endregion

    //region Maze Spec
    static void writeSpec(DataOutputStream out, MazeSpec spec) throws IOException {
        byte[] seed = spec.seed().getBytes(StandardCharsets.UTF_8);
        out.writeShort(seed.length);
        out.write(seed);
        out.writeInt(spec.width());
        out.writeInt(spec.height());
        out.writeInt(spec.floors());
        out.writeBoolean(spec.hasFloors());
        out.writeBoolean(spec.fog());
        out.writeInt(spec.finishMode());
    }

    static MazeSpec readSpec(DataInputStream in) throws IOException {
        int length = in.readUnsignedShort();
        if (length > MAX_SEED_BYTES) throw new IOException("seed too long");
        byte[] seed = new byte[length];
        in.readFully(seed);
        int width = in.readInt(), height = in.readInt(), floors = in.readInt();
        boolean hasFloors = in.readBoolean(), fog = in.readBoolean();
        int finishMode = in.readInt();
        if (width < 1 || height < 1 || width > MAX_SIZE || height > MAX_SIZE) throw new IOException("bad maze size");
        if (floors < 1 || floors > MAX_FLOORS) throw new IOException("bad maze shape");
        if ((long) width * height * floors > MAX_CELLS) throw new IOException("maze too large");
        if (finishMode < 0 || finishMode >= MazeGenerator.FinishMode.values().length) throw new IOException("bad finish mode");
        return new MazeSpec(new String(seed, StandardCharsets.UTF_8), width, height, floors, hasFloors, fog, finishMode);
    }
    static void writeMaze(DataOutputStream out, MazeData maze) throws IOException {
        for (int[][] floor : maze.cells()) for (int[] row : floor) for (int cell : row) out.writeByte(cell);
    }

    static MazeData readMaze(DataInputStream in, MazeSpec spec) throws IOException {
        int width = spec.width() % 2 == 0 ? spec.width() + 1 : spec.width();
        int height = spec.height() % 2 == 0 ? spec.height() + 1 : spec.height();
        int floors = spec.hasFloors() ? Math.max(2, spec.floors()) : 1;
        if (floors > MAX_FLOORS) throw new IOException("bad maze shape");
        int[][][] cells = new int[floors][height][width];
        for (int[][] floor : cells) {
            for (int[] row : floor) {
                for (int x = 0; x < width; x++) {
                    int cell = in.readUnsignedByte();
                    if (cell > 5) throw new IOException("bad cell value");
                    row[x] = cell == 5 ? MazeGenerator.OPEN : cell;
                }
            }
        }
        return new MazeData(Project.Helpers.SeedUtil.normalize(spec.seed()), width, height, floors, spec.hasFloors(),
                spec.finishMode(), cells);
    }
    //endregion

    //region Packets
    static byte[] state(int id, float x, float y, int floor, float angle, double finishSeconds) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(32);
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeByte(TYPE_STATE);
            out.writeInt(id);
            out.writeFloat(x);
            out.writeFloat(y);
            out.writeInt(floor);
            out.writeFloat(angle);
            out.writeDouble(finishSeconds);
        } catch (IOException impossible) { throw new IllegalStateException(impossible); }
        return bytes.toByteArray();
    }

    static byte[] leave(int id) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(8);
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeByte(TYPE_LEAVE);
            out.writeInt(id);
        } catch (IOException impossible) { throw new IllegalStateException(impossible); }
        return bytes.toByteArray();
    }


    static byte[] readyRequest(boolean ready) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(2);
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeByte(TYPE_READY_REQUEST);
            out.writeBoolean(ready);
        } catch (IOException impossible) { throw new IllegalStateException(impossible); }
        return bytes.toByteArray();
    }

    static byte[] lobbyState(int hostId, boolean started, List<NetSession.LobbyPlayer> players) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(8 + players.size() * 5);
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeByte(TYPE_LOBBY_STATE);
            out.writeInt(hostId);
            out.writeBoolean(started);
            out.writeInt(players.size());
            for (NetSession.LobbyPlayer player : players) {
                out.writeInt(player.id());
                out.writeBoolean(player.ready());
            }
        } catch (IOException impossible) { throw new IllegalStateException(impossible); }
        return bytes.toByteArray();
    }

    //endregion
}