package Project.Net;

import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

import Project.Helpers.MazeData;

import static Project.Net.NetProtocol.*;

public final class NetSession {
    //region Variables
    private static final int HOST_ID = 1;
    private static final long OPEN_TIMEOUT_MILLIS = 90_000;
    private static final int BEACON_RETRY_TICKS = 10;
    private static final long FLUSH_MILLIS = 400;
    private static final long STALE_FORGET_MILLIS = 30_000;
    private static final double MAX_STEP_CELLS = 1.0;
    private static final double SMOOTH_SECONDS = 0.1, SNAP_CELLS = 2.5;
    private static final Map<String, Long> LAST_TOKENS = new ConcurrentHashMap<>();
    private static final Set<String> JOINED_ROOMS = ConcurrentHashMap.newKeySet();
    private static final Set<NetSession> OPEN = ConcurrentHashMap.newKeySet();
    private static volatile NetSession current;

    static { Runtime.getRuntime().addShutdownHook(new Thread(NetSession::closeAll, "rcjms-net-shutdown")); }

    private final MazeSpec spec;
    private final MazeData maze;
    private final boolean host;
    private final int hostId;
    private final String room;
    private final int localId;
    private final int port;
    private final ServerSocket server;
    private volatile int maxPlayers;
    private final long roomId;
    private volatile RoomBeacon beacon;
    private final Object lock = new Object();
    private final List<Link> links = new CopyOnWriteArrayList<>();
    private final Map<Integer, Remote> remotes = new ConcurrentHashMap<>();
    private final Map<Integer, double[]> shown = new HashMap<>();
    private final ScheduledExecutorService ticker;
    private final AtomicBoolean closed = new AtomicBoolean();
    private final Map<Long, Integer> seats = new ConcurrentHashMap<>();
    private final Map<Integer, Boolean> readyPlayers = new ConcurrentHashMap<>();
    private volatile LobbyState lobbyState;
    private volatile boolean localReadyRequested;
    private volatile boolean gameStarted;
    private int nextId = HOST_ID + 1;
    private int ticks;
    private volatile Pose pose = new Pose(Double.NaN, Double.NaN, 0, 0, Double.NaN);
    //endregion

    //region Records
    public record Joined(MazeSpec spec, MazeData maze, boolean started) {}
    public record LobbyPlayer(int id, boolean host, boolean ready) {}
    public record LobbyState(List<LobbyPlayer> players, boolean started) {
        public LobbyState { players = List.copyOf(players); }
    }
    private record Pose(double x, double y, int floor, double angle, double finishSeconds) {}
    private record Remote(double x, double y, int floor, double angle, double finishSeconds, long heardAt, double speed, double walked) {}
    private record Seat(int id, Link replaced) {}
    //endregion

    //region Constructors
    private NetSession(MazeSpec spec, boolean host, String room,
                       int localId, int hostId, int port, ServerSocket server, int maxPlayers,
                       long roomId, MazeData maze) {
        this.spec = spec;
        this.maze = maze;
        this.host = host;
        this.hostId = hostId;
        this.room = room;
        this.localId = localId;
        this.port = port;
        this.server = server;
        this.maxPlayers = maxPlayers;
        this.roomId = roomId;
        this.lobbyState = new LobbyState(host
                ? List.of(new LobbyPlayer(localId, true, false))
                : List.of(new LobbyPlayer(hostId, true, false), new LobbyPlayer(localId, false, false)), false);
        if (host) readyPlayers.put(localId, false);
        this.ticker = Executors.newSingleThreadScheduledExecutor(runnable -> daemon(runnable, "rcjms-net-tick"));
    }
    //endregion

    //region Starting
    public static NetSession host(int port, MazeSpec spec) throws IOException { return host(port, spec, buildMaze(spec)); }
    public static NetSession host(int port, MazeSpec spec, MazeData maze) throws IOException {
        return open(port, spec, maze);
    }
    public static MazeData buildMaze(MazeSpec spec) {
        return MazeData.generate(spec.seed(), spec.width(), spec.height(), spec.floors(), spec.hasFloors(), spec.finishMode());
    }
    public static Joined join(String host, int port) throws IOException {
        return join(host, port, 0);
    }
    public static Joined join(String host, int port, long roomId) throws IOException {
        String room = host + ":" + port + ":" + Long.toUnsignedString(roomId);
        boolean reserved = JOINED_ROOMS.add(room);
        long token = reserved ? LAST_TOKENS.computeIfAbsent(room, key -> {
            return ThreadLocalRandom.current().nextLong();
        }) : ThreadLocalRandom.current().nextLong();
        boolean joined = false;
        try {
            NetSession session = connect(host, port, roomId, token, reserved ? room : null);
            joined = true;
            return new Joined(session.spec, session.maze, session.lobbyState.started());
        } finally { if (reserved && !joined) JOINED_ROOMS.remove(room); }
    }
    private static NetSession connect(String address, int remotePort, long roomId, long token, String room) throws IOException {
        Socket socket = new Socket();
        try {
            socket.connect(new InetSocketAddress(InetAddress.getByName(address), remotePort), CONNECT_TIMEOUT_MILLIS);
            socket.setTcpNoDelay(true);
            socket.setKeepAlive(true);
            socket.setSoTimeout((int) OPEN_TIMEOUT_MILLIS);
            DataOutputStream out = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));
            DataInputStream in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
            out.writeInt(MAGIC);
            out.writeInt(VERSION);
            out.writeLong(token);
            out.flush();
            if (in.readInt() != MAGIC) throw new IOException("not an RCJMS host");
            if (in.readInt() != VERSION) throw new IOException("version mismatch");
            byte status = in.readByte();
            if (status == REJECT_FULL) throw new IOException("the game is full");
            if (status == REJECT_STARTED) throw new IOException("the game has already started");
            if (status != ACCEPT) throw new IOException("the host refused the join");
            int id = in.readInt();
            int hostId = in.readInt();
            long joinedRoomId = in.readLong();
            MazeSpec spec = readSpec(in);
            MazeData maze = readMaze(in, spec);
            boolean started = in.readBoolean();
            socket.setSoTimeout(0);
            NetSession session = new NetSession(spec, false, room, id, hostId, remotePort,
                    null, MAX_PLAYERS, joinedRoomId, maze);
            session.gameStarted = started;
            session.lobbyState = new LobbyState(session.lobbyState.players(), started);
            Link link = session.new Link(socket, in, out, hostId);
            session.links.add(link);
            session.startThreads();
            register(session);
            return session;
        } catch (RuntimeException exception) {
            try { socket.close(); } catch (IOException ignored) { }
            throw new IOException(exception);
        } catch (IOException exception) {
            try { socket.close(); } catch (IOException ignored) { }
            throw exception;
        }
    }
    private static NetSession open(int port, MazeSpec spec, MazeData maze) throws IOException {
        long roomId = nextRoomId();
        ServerSocket server = new ServerSocket();
        try {
            server.setReuseAddress(true);
            server.bind(new InetSocketAddress(port));
        } catch (IOException | RuntimeException exception) {
            try { server.close(); } catch (IOException ignored) { }
            throw exception;
        }
        NetSession session = new NetSession(spec, true, null, HOST_ID, HOST_ID,
                server.getLocalPort(), server, NetSettings.maxPlayers(), roomId, maze);
        session.startThreads();
        session.beacon = RoomBeacon.start(session);
        register(session);
        return session;
    }
    public static NetSession current() { return current; }
    private static void register(NetSession session) {
        current = session;
        NetSettings.resetShowPlayers();
    }
    private Remote track(int sender, float x, float y, int floor, float angle, double finish) {
        long now = System.currentTimeMillis();
        Remote before = remotes.get(sender);
        if (before == null) return new Remote(x, y, floor, angle, finish, now, 0, 0);
        double dist = Math.hypot(x - before.x(), y - before.y());
        boolean walk = floor == before.floor() && dist <= MAX_STEP_CELLS;
        if (!walk) return new Remote(x, y, floor, angle, finish, now, before.speed() * 0.5, before.walked());
        double dt = Math.max(0.02, (now - before.heardAt()) / 1000.0);
        double speed = before.speed() * 0.6 + (dist / dt) * 0.4;
        return new Remote(x, y, floor, angle, finish, now, speed, before.walked() + dist);
    }
    private void startThreads() {
        OPEN.add(this);
        if (host) daemon(this::acceptLoop, "rcjms-net-accept").start();
        else links.get(0).start();
        ticker.scheduleAtFixedRate(this::tick, 0, SEND_INTERVAL_MILLIS, TimeUnit.MILLISECONDS);
    }
    //endregion

    //region Public API
    public MazeSpec spec() { return spec; }
    public MazeData maze() { return maze; }
    public boolean isHost() { return host; }
    public int port() { return port; }
    public int localId() { return localId; }
    public LobbyState lobbyState() { return lobbyState; }
    public boolean isLocalReady() { return localReadyRequested; }
    public void setLocalReady(boolean ready) {
        if (closed.get() || gameStarted) return;
        localReadyRequested = ready;
        if (host) {
            acceptReady(localId, ready);
            return;
        }
        LobbyState currentState = lobbyState;
        List<LobbyPlayer> updated = new ArrayList<>(currentState.players().size());
        for (LobbyPlayer player : currentState.players())
            updated.add(player.id() == localId ? new LobbyPlayer(player.id(), player.host(), ready) : player);
        lobbyState = new LobbyState(updated, currentState.started());
        byte[] packet = readyRequest(ready);
        for (Link link : links) link.send(packet);
    }
    public boolean isClosed() { return closed.get(); }
    public int playerCount() { return 1 + rivals().size(); }
    int seats() { return 1 + links.size(); }
    public int maxPlayers() { return maxPlayers; }
    public void setMaxPlayers(int requested) {
        if (!host || closed.get()) return;
        maxPlayers = Math.max(Math.clamp(requested, 2, NetProtocol.MAX_PLAYERS), Math.min(NetProtocol.MAX_PLAYERS, seats()));
        NetSettings.setMaxPlayers(maxPlayers);
    }
    long roomId() { return roomId; }

    public List<Rival> rivals() {
        long now = System.currentTimeMillis();
        List<Rival> list = new ArrayList<>();
        synchronized (shown) {
            shown.keySet().retainAll(remotes.keySet());
            for (Map.Entry<Integer, Remote> entry : remotes.entrySet()) {
                Remote remote = entry.getValue();
                if (now - remote.heardAt() > STALE_MILLIS) continue;
                double[] at = smoothed(entry.getKey(), remote, now);
                list.add(new Rival(entry.getKey(), at[0], at[1], remote.floor(), at[2], remote.finishSeconds(), remote.speed(), remote.walked()));
            }
        }
        list.sort(Comparator.comparingInt(Rival::id));
        return list;
    }
    private double[] smoothed(int id, Remote remote, long now) {
        if (!Double.isFinite(remote.x()) || !Double.isFinite(remote.y())) {
            shown.remove(id);
            return new double[] { remote.x(), remote.y(), remote.angle(), remote.floor(), now };
        }
        double[] at = shown.get(id);
        if (at == null || !Double.isFinite(at[0]) || !Double.isFinite(at[1]) || at[3] != remote.floor() || Math.hypot(remote.x() - at[0], remote.y() - at[1]) > SNAP_CELLS) {
            at = new double[] { remote.x(), remote.y(), remote.angle(), remote.floor(), now };
        } else {
            double dt = Math.min(0.25, Math.max(0, now - at[4]) / 1000.0);
            double k = 1 - Math.exp(-dt / SMOOTH_SECONDS);
            at[0] += (remote.x() - at[0]) * k;
            at[1] += (remote.y() - at[1]) * k;
            at[2] += Math.IEEEremainder(remote.angle() - at[2], 2 * Math.PI) * k;
            at[4] = now;
        }
        shown.put(id, at);
        return at;
    }
    public void publish(double x, double y, int floor, double angle, double finishSeconds) { pose = new Pose(x, y, floor, angle, finishSeconds); }
    public void leaveGracefully() {
        if (!closed.get()) {
            Pose last = pose;
            byte[] packet = state(localId, (float) last.x(), (float) last.y(), last.floor(), (float) last.angle(), last.finishSeconds());
            for (Link link : links) link.send(packet);
            for (Link link : links) link.awaitFlushed(FLUSH_MILLIS);
        }
        close();
    }
    public void close() {
        List<Link> toClose;
        synchronized (lock) {
            if (!closed.compareAndSet(false, true)) return;
            toClose = new ArrayList<>(links);
        }
        OPEN.remove(this);
        if (room != null) JOINED_ROOMS.remove(room);
        if (current == this) current = null;
        ticker.shutdownNow();
        for (Link link : toClose) link.close();
        if (server != null) try { server.close(); } catch (IOException ignored) { }
        RoomBeacon room = beacon;
        if (room != null) room.close();
        links.clear();
        remotes.clear();
    }
    private static void closeAll() { for (NetSession session : OPEN) session.close(); }
    private static long nextRoomId() {
        long id;
        do { id = ThreadLocalRandom.current().nextLong(); }
        while (id == 0);
        return id;
    }
    //endregion

    //region Host Side
    private void acceptLoop() {
        while (!closed.get()) {
            try {
                Socket socket = server.accept();
                socket.setTcpNoDelay(true);
                socket.setKeepAlive(true);
                daemon(() -> handshake(socket), "rcjms-net-hello").start();
            }
            catch (IOException exception) {
                break;
            }
        }
    }

    private void handshake(Socket socket) {
        try {
            socket.setSoTimeout(HANDSHAKE_TIMEOUT_MILLIS);
            DataInputStream in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
            DataOutputStream out = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));
            if (in.readInt() != MAGIC || in.readInt() != VERSION) {
                socket.close();
                return;
            }
            long token = in.readLong();
            Seat seat = takeSeat(token);
            out.writeInt(MAGIC);
            out.writeInt(VERSION);
            if (seat == null || seat.id() < 0) {
                out.writeByte(seat == null ? REJECT_FULL : REJECT_STARTED);
                out.flush();
                socket.close();
                return;
            }
            out.writeByte(ACCEPT);
            out.writeInt(seat.id());
            out.writeInt(localId);
            out.writeLong(roomId);
            writeSpec(out, spec);
            writeMaze(out, maze);
            out.writeBoolean(gameStarted);
            out.flush();
            socket.setSoTimeout(0);
            Link link = new Link(socket, in, out, seat.id());
            if (!addLink(link, seat.replaced())) { link.close(); return; }
            resetReadyPlayers();
            if (seat.replaced() != null) seat.replaced().close();
            link.start();
            broadcastLobbyState();
        } catch (IOException | RuntimeException exception) {
            try { socket.close(); } catch (IOException ignored) { }
        }
    }

    private Seat takeSeat(long token) {
        synchronized (lock) {
            if (closed.get()) return null;
            Integer known = seats.get(token);
            if (gameStarted && known == null) return new Seat(-1, null);
            Link replaced = known == null ? null : linkOf(known);
            if (replaced == null && links.size() + 1 >= maxPlayers) return null;
            if (known != null) return new Seat(known, replaced);
            int id = nextId++;
            seats.put(token, id);
            return new Seat(id, null);
        }
    }

    private Link linkOf(int id) {
        for (Link link : links)
            if (link.id() == id) return link;
        return null;
    }

    private boolean addLink(Link link, Link replaced) {
        synchronized (lock) {
            if (closed.get()) return false;
            if (replaced != null) {
                replaced.markReplaced();
                links.remove(replaced);
            }
            links.add(link);
            return true;
        }
    }

    private void relay(byte[] packet, Link except) {
        for (Link link : links)
            if (link != except) link.send(packet);
    }
    private List<Integer> members() {
        List<Integer> players = new ArrayList<>(links.size() + 1);
        players.add(localId);
        for (Link link : links) players.add(link.id());
        return players;
    }
    private void resetReadyPlayers() {
        if (!host || gameStarted) return;
        synchronized (lock) {
            readyPlayers.clear();
            for (int id : members()) readyPlayers.put(id, false);
            localReadyRequested = false;
            lobbyState = makeLobbyState();
        }
    }
    private LobbyState makeLobbyState() {
        List<LobbyPlayer> players = new ArrayList<>();
        for (int id : members())
            players.add(new LobbyPlayer(id, id == localId, Boolean.TRUE.equals(readyPlayers.get(id))));
        return new LobbyState(players, gameStarted);
    }
    private void broadcastLobbyState() {
        byte[] packet;
        synchronized (lock) {
            lobbyState = makeLobbyState();
            packet = NetProtocol.lobbyState(hostId, gameStarted, lobbyState.players());
        }
        for (Link link : links) link.send(packet);
    }
    private void acceptReady(int id, boolean ready) {
        RoomBeacon closeBeacon = null;
        byte[] packet;
        synchronized (lock) {
            if (!host || gameStarted || !readyPlayers.containsKey(id)) return;
            readyPlayers.put(id, ready);
            List<Integer> connected = members();
            if (connected.size() >= 2 && connected.stream().allMatch(playerId -> Boolean.TRUE.equals(readyPlayers.get(playerId)))) {
                gameStarted = true;
                closeBeacon = beacon;
                beacon = null;
            }
            lobbyState = makeLobbyState();
            packet = NetProtocol.lobbyState(hostId, gameStarted, lobbyState.players());
        }
        if (closeBeacon != null) closeBeacon.close();
        for (Link link : links) link.send(packet);
    }
    //endregion

    //region Messages
    private void received(Link from, int type, DataInputStream in) throws IOException {
        if (type == TYPE_LEAVE && !host) {
            forget(in.readInt());
            return;
        }
        if (type == TYPE_READY_REQUEST && host) {
            acceptReady(from.id(), in.readBoolean());
            return;
        }
        if (type == TYPE_LOBBY_STATE && !host) {
            readLobbyState(in);
            return;
        }
        if (type != TYPE_STATE) throw new IOException("unknown packet " + type);
        int id = in.readInt();
        float x = in.readFloat(), y = in.readFloat();
        int floor = in.readInt();
        float angle = in.readFloat();
        double finish = in.readDouble();
        int sender = host ? from.id() : id;
        if (sender == localId) return;
        remotes.put(sender, track(sender, x, y, floor, angle, finish));
        if (host) relay(state(sender, x, y, floor, angle, finish), from);
    }

    private void readLobbyState(DataInputStream in) throws IOException {
        int senderHostId = in.readInt();
        boolean started = in.readBoolean();
        int count = in.readInt();
        if (senderHostId != hostId || count < 1 || count > MAX_PLAYERS) throw new IOException("bad lobby state");
        List<LobbyPlayer> players = new ArrayList<>(count);
        Set<Integer> ids = new HashSet<>();
        boolean hostFound = false, localFound = false;
        for (int i = 0; i < count; i++) {
            int id = in.readInt();
            boolean ready = in.readBoolean();
            if (id < 1 || !ids.add(id)) throw new IOException("bad lobby player");
            players.add(new LobbyPlayer(id, id == hostId, ready));
            hostFound |= id == hostId;
            localFound |= id == localId;
            if (id == localId) localReadyRequested = ready;
        }
        if (!hostFound || !localFound) throw new IOException("incomplete lobby state");
        lobbyState = new LobbyState(players, started);
        gameStarted = started;
    }

    private void forget(int id) {
        Remote remote = remotes.get(id);
        if (remote == null || Double.isNaN(remote.finishSeconds())) remotes.remove(id);
    }
    private void linkClosed(Link link) {
        links.remove(link);
        if (closed.get() || link.isReplaced()) return;
        forget(link.id());
        if (host) {
            relay(leave(link.id()), null);
            resetReadyPlayers();
            broadcastLobbyState();
        }
        else close();
    }
    private void maintain() {
        long now = System.currentTimeMillis();
        remotes.values().removeIf(remote -> now - remote.heardAt() > STALE_FORGET_MILLIS);
        if (host && !gameStarted && beacon == null && !closed.get()) {
            RoomBeacon started = RoomBeacon.start(this);
            if (started != null) {
                beacon = started;
                if (closed.get()) started.close();
            }
        }
    }
    private void tick() {
        try {
            if (++ticks % BEACON_RETRY_TICKS == 0) maintain();
            Pose now = pose;
            byte[] packet = state(localId, (float) now.x(), (float) now.y(), now.floor(), (float) now.angle(), now.finishSeconds());
            for (Link link : links) link.send(packet);
        } catch (RuntimeException ignored) { }
    }
    //endregion

    //region Threads
    private static Thread daemon(Runnable runnable, String name) { return Thread.ofPlatform().daemon(true).name(name).unstarted(runnable); }
    //endregion

    private final class Link {
        private static final int OUTBOX_CAPACITY = 64;
        private final Socket socket;
        private final DataInputStream in;
        private final DataOutputStream out;
        private final int id;
        private final BlockingQueue<byte[]> outbox = new ArrayBlockingQueue<>(OUTBOX_CAPACITY);
        private final AtomicBoolean closed = new AtomicBoolean();
        private final AtomicInteger unwritten = new AtomicInteger();
        private volatile boolean replaced;

        private Link(Socket socket, DataInputStream in, DataOutputStream out, int id) {
            this.socket = socket;
            this.in = in;
            this.out = out;
            this.id = id;
        }

        private void start() {
            Thread.ofPlatform().daemon(true).name("rcjms-net-read-" + id).start(this::readLoop);
            Thread.ofPlatform().daemon(true).name("rcjms-net-write-" + id).start(this::writeLoop);
        }
        private int id() { return id; }
        private void markReplaced() { replaced = true; }
        private boolean isReplaced() { return replaced; }
        private boolean send(byte[] packet) {
            if (closed.get()) return false;
            unwritten.incrementAndGet();
            if (outbox.offer(packet)) return true;
            unwritten.decrementAndGet();
            return false;
        }
        private void awaitFlushed(long millis) {
            long until = System.nanoTime() + millis * 1_000_000L;
            while (unwritten.get() > 0 && !closed.get() && System.nanoTime() < until) {
                try { Thread.sleep(5); }
                catch (InterruptedException exception) { Thread.currentThread().interrupt(); return; }
            }
        }
        private void close() {
            if (!closed.compareAndSet(false, true)) return;
            try { socket.close(); } catch (IOException ignored) { }
            linkClosed(this);
        }
        private void readLoop() {
            try {
                while (!closed.get()) received(this, in.readUnsignedByte(), in);
            } catch (IOException | RuntimeException ignored) { }
            finally { close(); }
        }
        private void writeLoop() {
            try {
                while (!closed.get()) {
                    byte[] packet = outbox.take();
                    try {
                        out.write(packet);
                        out.flush();
                    } finally { unwritten.decrementAndGet(); }
                }
            } catch (IOException | InterruptedException | RuntimeException ignored) { }
            finally { close(); }
        }
    }
}