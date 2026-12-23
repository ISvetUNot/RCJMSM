package Project.TextureEditor;

import Project.Helpers.RuntimeTexture;

import java.io.*;
import java.nio.file.*;
import java.util.Arrays;
import java.util.zip.*;

/** RCTX texture files: a still texture (version 2), with a first-frame reader for old animated files (version 3). */
public final class TextureFile {
    //region Format
    public static final int MAGIC = 0x52435458;
    static final int VERSION_STILL = 2, VERSION_ANIMATED = 3;
    private static final int MAX_ANIMATION_FRAMES = 100_000;
    static final int ABSOLUTE_MAX_TEXTURE_DIMENSION = 4096;
    private static final int RCTX_PIXEL_RGB888 = 0, RCTX_PIXEL_PALETTE8 = 1, RCTX_FLAG_DEFLATE = 1;
    /** Empty pixels in memory; saved as white so they survive a round trip. */
    public static final int EMPTY_COLOR = -1;
    public static final int SAVED_EMPTY_COLOR = 0xFFFFFF;
    //endregion

    private TextureFile() {}

    public static RuntimeTexture read(Path file, int maxWidth, int maxHeight) throws IOException {
        if (!Files.exists(file)) return RuntimeTexture.empty();

        try (DataInputStream in = new DataInputStream(new BufferedInputStream(Files.newInputStream(file)))) {
            int magic = in.readInt();
            if (magic != MAGIC) throw new IOException("Invalid RCTX file (bad signature): " + file);

            int version = in.readUnsignedByte();
            if (version == VERSION_ANIMATED) return readFirstFrame(in, file, maxWidth, maxHeight);
            if (version != VERSION_STILL) throw new IOException("Unsupported RCTX version " + version + ": " + file);
            return readStillBody(in, file, maxWidth, maxHeight);
        }
        catch (EOFException exception) { throw new IOException("RCTX file is truncated or corrupted: " + file, exception); }
    }
    static RuntimeTexture readStillBody(DataInputStream in, Path file, int maxWidth, int maxHeight) throws IOException {
        try {
            int width = in.readUnsignedShort();
            int height = in.readUnsignedShort();
            int pixelFormat = in.readUnsignedByte();
            int flags = in.readUnsignedByte();
            int paletteSize = in.readUnsignedShort();
            int payloadLength = in.readInt();
            int rawLength = in.readInt();

            if (width <= 0 || height <= 0 || width > maxWidth || height > maxHeight) throw new IOException("Invalid RCTX dimensions: " + width + "x" + height + " in " + file);
            if (payloadLength < 0 || rawLength < 0 || rawLength > maxWidth * (long) maxHeight * 3L + 4096L) throw new IOException("Invalid RCTX payload size: " + file);
            if (pixelFormat != RCTX_PIXEL_RGB888 && pixelFormat != RCTX_PIXEL_PALETTE8) throw new IOException("Unsupported RCTX pixel format " + pixelFormat + ": " + file);
            if (pixelFormat == RCTX_PIXEL_PALETTE8 && (paletteSize < 1 || paletteSize > 256)) throw new IOException("Invalid RCTX palette size: " + paletteSize + ": " + file);
            if (pixelFormat == RCTX_PIXEL_RGB888 && paletteSize != 0) throw new IOException("Unexpected RCTX palette data: " + file);

            int expectedRawLength = pixelFormat == RCTX_PIXEL_PALETTE8 ? width * height : width * height * 3;
            if (rawLength != expectedRawLength) throw new IOException("Invalid RCTX raw size: " + file);

            int[] palette = null;
            if (pixelFormat == RCTX_PIXEL_PALETTE8) {
                palette = new int[paletteSize];
                for (int i = 0; i < paletteSize; i++) palette[i] = (in.readUnsignedByte() << 16) | (in.readUnsignedByte() << 8) | in.readUnsignedByte();
            }

            byte[] payload = in.readNBytes(payloadLength);
            if (payload.length != payloadLength) throw new IOException("RCTX file is truncated: " + file);

            byte[] raw = (flags & RCTX_FLAG_DEFLATE) != 0 ? inflate(payload, rawLength) : payload;
            if (raw.length != rawLength) throw new IOException("Invalid RCTX decompressed size: " + file);

            int[] pixels = new int[width * height];
            if (pixelFormat == RCTX_PIXEL_PALETTE8) {
                for (int i = 0; i < pixels.length; i++) {
                    int index = raw[i] & 0xFF;
                    if (index >= palette.length) throw new IOException("Invalid RCTX palette index: " + file);
                    pixels[i] = palette[index];
                }
            }
            else for (int i = 0, p = 0; i < pixels.length; i++) pixels[i] = ((raw[p++] & 0xFF) << 16) | ((raw[p++] & 0xFF) << 8) | (raw[p++] & 0xFF);
            return new RuntimeTexture(width, height, pixels);
        }
        catch (EOFException exception) { throw new IOException("RCTX file is truncated or corrupted: " + file, exception); }
    }
    public static void write(Path file, int[][] texture) throws IOException {
        byte[] bytes = encodeStill(texture, file);
        try (OutputStream out = new BufferedOutputStream(Files.newOutputStream(file, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING))) { out.write(bytes); }
    }
    static byte[] encodeStill(int[][] texture, Path label) throws IOException {
        int width = isValidTexture(texture) ? texture[0].length : 0,  height = isValidTexture(texture) ? texture.length : 0;
        if (width <= 0 || height <= 0) throw new IOException("Cannot save an empty texture: " + label);

        int[] palette = new int[256];
        int[] slotColor = new int[1024], slotIndex = new int[1024];
        Arrays.fill(slotIndex, -1);
        int paletteSize = 0;
        boolean palettePossible = true;
        int[] flat = new int[width * height];
        for (int y = 0, i = 0; y < height; y++) for (int x = 0; x < width; x++, i++) {
            int color = texture[y][x] == EMPTY_COLOR ? SAVED_EMPTY_COLOR : texture[y][x] & 0xFFFFFF;
            flat[i] = color;
            if (!palettePossible) continue;
            int slot = (color * 0x9E3779B1) >>> 22;
            while (slotIndex[slot] >= 0 && slotColor[slot] != color) slot = (slot + 1) & 1023;
            if (slotIndex[slot] < 0) {
                if (paletteSize == 256) { palettePossible = false; continue; }
                slotColor[slot] = color; slotIndex[slot] = paletteSize; palette[paletteSize++] = color;
            }
        }

        int pixelFormat = palettePossible ? RCTX_PIXEL_PALETTE8 : RCTX_PIXEL_RGB888;
        byte[] raw;
        if (pixelFormat == RCTX_PIXEL_PALETTE8) {
            raw = new byte[flat.length];
            for (int i = 0; i < flat.length; i++) {
                int color = flat[i], slot = (color * 0x9E3779B1) >>> 22;
                while (slotColor[slot] != color || slotIndex[slot] < 0) slot = (slot + 1) & 1023;
                raw[i] = (byte) slotIndex[slot];
            }
        } else {
            raw = new byte[flat.length * 3];
            for (int i = 0, p = 0; i < flat.length; i++) {
                int color = flat[i];
                raw[p++] = (byte)(color >> 16);
                raw[p++] = (byte)(color >> 8);
                raw[p++] = (byte)color;
            }
        }

        byte[] compressed = deflate(raw);
        boolean useCompression = compressed.length < raw.length;
        byte[] payload = useCompression ? compressed : raw;
        int flags = useCompression ? RCTX_FLAG_DEFLATE : 0;

        ByteArrayOutputStream bytes = new ByteArrayOutputStream(payload.length + 1024);
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeInt(MAGIC);
            out.writeByte(VERSION_STILL);
            out.writeShort(width);
            out.writeShort(height);
            out.writeByte(pixelFormat);
            out.writeByte(flags);
            out.writeShort(pixelFormat == RCTX_PIXEL_PALETTE8 ? paletteSize : 0);
            out.writeInt(payload.length);
            out.writeInt(raw.length);
            if (pixelFormat == RCTX_PIXEL_PALETTE8) for (int i = 0; i < paletteSize; i++) {
                int color = palette[i];
                out.writeByte(color >> 16); out.writeByte(color >> 8); out.writeByte(color);
            }
            out.write(payload);
        }
        return bytes.toByteArray();
    }
    private static byte[] inflate(byte[] compressed, int expectedLength) throws IOException {
        try (java.util.zip.InflaterInputStream inflater = new java.util.zip.InflaterInputStream(new ByteArrayInputStream(compressed));
             ByteArrayOutputStream out = new ByteArrayOutputStream(expectedLength)) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = inflater.read(buffer)) != -1) out.write(buffer, 0, read);
            return out.toByteArray();
        }
    }
    private static byte[] deflate(byte[] raw) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(raw.length);
        try (java.util.zip.DeflaterOutputStream deflater = new java.util.zip.DeflaterOutputStream(out)) { deflater.write(raw); }
        return out.toByteArray();
    }
    //endregion

    //region Texture Data

    private static RuntimeTexture readFirstFrame(DataInputStream in, Path file, int maxWidth, int maxHeight) throws IOException {
        try {
            int width = in.readUnsignedShort(), height = in.readUnsignedShort(), count = in.readInt();
            if (width <= 0 || height <= 0 || width > maxWidth || height > maxHeight) throw new IOException("Invalid RCTX dimensions: " + width + "x" + height + " in " + file);
            if (count < 1 || count > MAX_ANIMATION_FRAMES) throw new IOException("Invalid RCTX frame count " + count + ": " + file);
            for (int i = 0; i < count; i++) in.readInt();
            byte[] raw = new byte[width * height * 3];
            try (java.util.zip.InflaterInputStream inflater = new java.util.zip.InflaterInputStream(in)) {
                int filled = 0;
                while (filled < raw.length) {
                    int read = inflater.read(raw, filled, raw.length - filled);
                    if (read < 0) throw new IOException("RCTX file is truncated or corrupted: " + file);
                    filled += read;
                }
            }
            int[] pixels = new int[width * height];
            for (int i = 0, p = 0; i < pixels.length; i++) pixels[i] = ((raw[p++] & 0xFF) << 16) | ((raw[p++] & 0xFF) << 8) | (raw[p++] & 0xFF);
            return new RuntimeTexture(width, height, pixels);
        }
        catch (EOFException exception) { throw new IOException("RCTX file is truncated or corrupted: " + file, exception); }
    }

    static boolean isValidTexture(int[][] texture) {
        if (texture == null || texture.length == 0 || texture.length > ABSOLUTE_MAX_TEXTURE_DIMENSION) return false;
        if (texture[0] == null || texture[0].length == 0 || texture[0].length > ABSOLUTE_MAX_TEXTURE_DIMENSION) return false;
        int width = texture[0].length;
        for (int[] row : texture) if (row == null || row.length != width) return false;
        return true;
    }
}
