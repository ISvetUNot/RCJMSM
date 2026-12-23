package Project.Gpu;

/** One OpenCL kernel with its buffers. Buffers are plain records over GpuProgram buffers. */
public final class OpenClDevice implements AutoCloseable {
    public enum Kind { INT, FLOAT }
    public record Buffer(GpuProgram.Buffer mem, long elements, Kind kind) { }

    private final GpuProgram program;
    private GpuProgram.Buffer paramsDp, paramsIp;
    private int dpCapacity = -1, ipCapacity = -1;

    public OpenClDevice(String source, String kernelName) { program = new GpuProgram(source, kernelName); }

    public Buffer buffer(long elements, Kind kind) {
        long count = Math.max(1, elements);
        return new Buffer(program.buffer(4L * count), count, kind);
    }
    public Buffer outputBuffer(long elements) { return buffer(elements, Kind.INT); }
    public void upload(Buffer buffer, int[] values, int count) { program.write(buffer.mem(), values, count); }
    public void upload(Buffer buffer, double[] values, int count) { program.write(buffer.mem(), values, count); }
    public void download(Buffer buffer, int[] target, int count) { program.read(buffer.mem(), target, count); }
    public void release(Buffer buffer) { program.release(buffer.mem()); }

    private void ensureParams(int ipCount, int dpCount) {
        if (paramsIp == null || ipCount > ipCapacity) {
            if (paramsIp != null) program.release(paramsIp);
            ipCapacity = Math.max(ipCount, 1);
            paramsIp = program.buffer(4L * ipCapacity);
        }
        if (paramsDp == null || dpCount > dpCapacity) {
            if (paramsDp != null) program.release(paramsDp);
            dpCapacity = Math.max(dpCount, 1);
            paramsDp = program.buffer(4L * dpCapacity);
        }
    }

    public void dispatch(int width, int height, Buffer[] inputs, Buffer output, int[] ip, double[] dp) {
        ensureParams(ip.length, dp.length);
        program.write(paramsIp, ip, ip.length);
        program.write(paramsDp, dp, dp.length);
        GpuProgram.Buffer[] args = new GpuProgram.Buffer[inputs.length + 3];
        for (int i = 0; i < inputs.length; i++) args[i] = inputs[i].mem();
        args[inputs.length] = paramsDp;
        args[inputs.length + 1] = paramsIp;
        args[inputs.length + 2] = output.mem();
        program.run(width, height, args);
    }

    @Override public void close() {
        if (paramsDp != null) program.release(paramsDp);
        if (paramsIp != null) program.release(paramsIp);
        program.close();
    }
}
