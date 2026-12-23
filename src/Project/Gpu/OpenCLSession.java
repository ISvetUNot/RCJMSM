package Project.Gpu;

import java.lang.foreign.*;
import java.util.concurrent.*;

import static java.lang.foreign.ValueLayout.*;

public final class OpenCLSession implements AutoCloseable {
    //region Variables
    //region Device Handles
    static final int DEVICE_EXTENSIONS = 0x1030;
    private final CL.Api api;
    private final MemorySegment device, context, queue;
    public final String platformName, deviceName;
    final boolean needsFp64Pragma;
    //endregion
    //region Lifecycle State
    private boolean closed;
    //endregion
    //endregion

    //region Constructors
    private OpenCLSession(CL.Api api, MemorySegment device, MemorySegment context, MemorySegment queue, String platformName, String deviceName, boolean needsFp64Pragma) {
        this.api = api;
        this.device = device;
        this.context = context;
        this.queue = queue;
        this.platformName = platformName;
        this.deviceName = deviceName;
        this.needsFp64Pragma = needsFp64Pragma;
    }
    //endregion

    //region Opening
    public static Outcome tryOpen(long timeoutMillis) {
        ExecutorService exec = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "OpenCL-init");
            t.setDaemon(true);
            return t;
        });
        try {
            Future<OpenCLSession> future = exec.submit(OpenCLSession::open);
            return new Outcome(future.get(timeoutMillis, TimeUnit.MILLISECONDS), null);
        }
        catch (TimeoutException exception) { return new Outcome(null, "OpenCL initialisation timed out after " + timeoutMillis + " ms"); }
        catch (ExecutionException exception) {
            Throwable cause = exception.getCause() == null ? exception : exception.getCause();
            return new Outcome(null, reasonOf(cause));
        }
        catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            return new Outcome(null, "OpenCL initialisation interrupted");
        }
        catch (Throwable exception) { return new Outcome(null, reasonOf(exception)); }
        finally { exec.shutdownNow(); }
    }
    static OpenCLSession open() {
        CL.Api api = new CL.Api(CL.loadLibrary());
        MemorySegment device = null, context = null, queue = null;
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment err = arena.allocate(JAVA_INT);

            MemorySegment platformCount = arena.allocate(JAVA_INT);
            int rc = api.getPlatformIDs(0, MemorySegment.NULL, platformCount);
            if (rc == CL.PLATFORM_NOT_FOUND_KHR) throw new Unavailable("no OpenCL platform installed");
            CL.check(rc, "clGetPlatformIDs");
            int platformTotal = platformCount.get(JAVA_INT, 0);
            if (platformTotal <= 0) throw new Unavailable("no OpenCL platform installed");

            MemorySegment platforms = arena.allocate(ADDRESS.byteSize() * platformTotal);
            CL.check(api.getPlatformIDs(platformTotal, platforms, MemorySegment.NULL), "clGetPlatformIDs");

            String platformName = null;
            for (int p = 0; p < platformTotal && device == null; p++) {
                MemorySegment platform = platforms.getAtIndex(ADDRESS, p);
                MemorySegment count = arena.allocate(JAVA_INT);
                if (api.getDeviceIDs(platform, 0, MemorySegment.NULL, count) != CL.SUCCESS) continue;
                int deviceTotal = count.get(JAVA_INT, 0);
                if (deviceTotal <= 0) continue;
                MemorySegment devices = arena.allocate(ADDRESS.byteSize() * deviceTotal);
                if (api.getDeviceIDs(platform, deviceTotal, devices, MemorySegment.NULL) != CL.SUCCESS) continue;
                for (int d = 0; d < deviceTotal; d++) {
                    MemorySegment candidate = devices.getAtIndex(ADDRESS, d);
                    if (CL.deviceInt(api, candidate, CL.DEVICE_AVAILABLE) == CL.TRUE && CL.deviceInt(api, candidate, CL.DEVICE_COMPILER_AVAILABLE) == CL.TRUE) {
                        device = candidate;
                        platformName = CL.platformString(api, platform);
                        break;
                    }
                }
            }
            if (device == null) throw new Unavailable("no available OpenCL GPU device with a compiler");

            String deviceName = CL.deviceString(api, device, CL.DEVICE_NAME);
            String extensions = CL.deviceString(api, device, DEVICE_EXTENSIONS);
            boolean fp64Extension = extensions.contains("cl_khr_fp64");
            MemorySegment deviceArray = arena.allocate(ADDRESS.byteSize());
            deviceArray.setAtIndex(ADDRESS, 0, device);

            context = api.createContext(deviceArray, err);
            CL.check(err.get(JAVA_INT, 0), "clCreateContext");

            queue = api.createQueue(context, device, err);
            CL.check(err.get(JAVA_INT, 0), "clCreateCommandQueue");

            return new OpenCLSession(api, device, context, queue, platformName, deviceName, fp64Extension);
        }
        catch (RuntimeException | Error exception) {
            releaseQuietly(api, queue, context);
            throw exception;
        }
    }
    private static String reasonOf(Throwable t) {
        if (t instanceof UnsatisfiedLinkError) return "OpenCL driver not installed: " + t.getMessage();
        if (t instanceof Unavailable || t instanceof CL.CLException) return t.getMessage();
        if (t instanceof IllegalCallerException) return "native access not enabled: " + t.getMessage();
        return "OpenCL unavailable: " + t;
    }
    public static final class Unavailable extends RuntimeException {
    public Unavailable(String message) { super(message); }
}
    public record Outcome(OpenCLSession session, String reason) { public boolean available() { return session != null; } }
    //endregion

    //region Lifecycle
    private static void releaseQuietly(CL.Api api, MemorySegment queue, MemorySegment context) {
        if (queue != null && queue.address() != 0) api.releaseQueue(queue);
        if (context != null && context.address() != 0) api.releaseContext(context);
    }
    //endregion

    //region Accessors
    public String describe() { return "OpenCL GPU: " + deviceName + " (" + platformName + ")"; }
    CL.Api api() { return api; }
    MemorySegment device() { return device; }
    MemorySegment context() { return context; }
    MemorySegment queue() { return queue; }
    boolean isClosed() { return closed; }
    //endregion

    //region Lifecycle
    @Override public void close() {
        synchronized (GpuRuntime.LOCK) {
            if (closed) return;
            closed = true;
            releaseQuietly(api, queue, context);
        }
    }
    //endregion
}