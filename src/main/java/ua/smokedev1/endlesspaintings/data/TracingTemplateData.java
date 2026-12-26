package ua.smokedev1.endlesspaintings.data;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.util.Mth;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.zip.DataFormatException;
import java.util.zip.Deflater;
import java.util.zip.Inflater;

/**
 * Compact Paint-by-Numbers template attached to an {@code unfinished_painting} created at a Tracing Table.
 * Stores the quantized palette (2..24 opaque RGB colors) and per-pixel zone index (0..palette.size()-1).
 * Persists and syncs zone bytes using bounded Deflate compression ("Z1" header) to prevent NBT/packet bloat,
 * while remaining backward-compatible with legacy uncompressed zone arrays.
 */
public record TracingTemplateData(
		byte sizeIndex,
		int width,
		int height,
		List<Integer> palette,
		byte[] zoneIndices
) {
	public static final int MIN_COLORS = 2;
	public static final int MAX_COLORS = 24;
	public static final int MAX_PIXELS = PaintingData.MAX_CUSTOM_PIXELS * PaintingData.MAX_CUSTOM_PIXELS;
	public static final int MAX_SERIALIZED_ZONE_BYTES = 4096;
	private static final byte MAGIC_0 = 0x5A; // 'Z'
	private static final byte MAGIC_1 = 0x31; // '1'

	public static final Codec<TracingTemplateData> CODEC = RecordCodecBuilder.create(instance -> instance.group(
			Codec.BYTE.fieldOf("size_index").forGetter(TracingTemplateData::sizeIndex),
			Codec.INT.fieldOf("width").forGetter(TracingTemplateData::width),
			Codec.INT.fieldOf("height").forGetter(TracingTemplateData::height),
			Codec.INT.listOf().fieldOf("palette").forGetter(TracingTemplateData::palette),
			Codec.BYTE_BUFFER.fieldOf("zones").xmap(
					buf -> {
						byte[] arr = new byte[Math.min(buf.remaining(), MAX_PIXELS)];
						buf.duplicate().get(arr);
						return decompressZones(arr);
					},
					zones -> ByteBuffer.wrap(compressZones(zones))
			).forGetter(TracingTemplateData::zoneIndices)
	).apply(instance, TracingTemplateData::sanitized));

	public static final StreamCodec<ByteBuf, TracingTemplateData> STREAM_CODEC = new StreamCodec<>() {
		@Override
		public TracingTemplateData decode(ByteBuf buf) {
			byte sizeIndex = ByteBufCodecs.BYTE.decode(buf);
			int width = ByteBufCodecs.VAR_INT.decode(buf);
			int height = ByteBufCodecs.VAR_INT.decode(buf);
			List<Integer> palette = ByteBufCodecs.VAR_INT.apply(ByteBufCodecs.list(MAX_COLORS)).decode(buf);
			byte[] encodedZones = ByteBufCodecs.byteArray(MAX_PIXELS).decode(buf);
			return sanitized(sizeIndex, width, height, palette, decompressZones(encodedZones));
		}

		@Override
		public void encode(ByteBuf buf, TracingTemplateData value) {
			ByteBufCodecs.BYTE.encode(buf, value.sizeIndex);
			ByteBufCodecs.VAR_INT.encode(buf, value.width);
			ByteBufCodecs.VAR_INT.encode(buf, value.height);
			ByteBufCodecs.VAR_INT.apply(ByteBufCodecs.list(MAX_COLORS)).encode(buf, value.palette);
			ByteBufCodecs.byteArray(MAX_PIXELS).encode(buf, compressZones(value.zoneIndices));
		}
	};

	public TracingTemplateData {
		sizeIndex = (byte) Mth.clamp(sizeIndex, 0, PaintingSize.values().length - 1);
		width = Mth.clamp(width, PaintingData.MIN_CUSTOM_PIXELS, PaintingData.MAX_CUSTOM_PIXELS);
		height = Mth.clamp(height, PaintingData.MIN_CUSTOM_PIXELS, PaintingData.MAX_CUSTOM_PIXELS);
		palette = sanitizePalette(palette);
		int expected = width * height;
		byte[] clean = new byte[expected];
		if (zoneIndices != null && zoneIndices.length > 0) {
			int len = Math.min(expected, zoneIndices.length);
			int maxIdx = palette.size() - 1;
			for (int i = 0; i < len; i++) {
				int idx = zoneIndices[i] & 0xFF;
				clean[i] = (byte) Math.min(idx, maxIdx);
			}
		}
		zoneIndices = clean;
	}

	public static TracingTemplateData sanitized(byte sizeIndex, int width, int height, List<Integer> palette, byte[] zoneIndices) {
		return new TracingTemplateData(sizeIndex, width, height, palette, zoneIndices);
	}

	/**
	 * Compresses zone indices with Deflate prefixed by "Z1" magic bytes.
	 * Falls back to raw bytes only if compression somehow does not shrink a tiny array.
	 */
	public static byte[] compressZones(byte[] raw) {
		if (raw == null || raw.length == 0) {
			return new byte[0];
		}
		Deflater deflater = new Deflater(Deflater.BEST_COMPRESSION);
		try {
			deflater.setInput(raw);
			deflater.finish();
			ByteArrayOutputStream baos = new ByteArrayOutputStream(Math.min(raw.length + 16, 1024));
			baos.write(MAGIC_0);
			baos.write(MAGIC_1);
			byte[] buf = new byte[512];
			while (!deflater.finished()) {
				int n = deflater.deflate(buf);
				if (n <= 0) break;
				baos.write(buf, 0, n);
			}
			byte[] compressed = baos.toByteArray();
			return compressed.length < raw.length ? compressed : raw;
		} finally {
			deflater.end();
		}
	}

	/**
	 * Decompresses "Z1"-prefixed zone bytes with a strict MAX_PIXELS output cap (zip-bomb safe).
	 * Legacy uncompressed arrays are returned as-is.
	 */
	public static byte[] decompressZones(byte[] encoded) {
		if (encoded == null || encoded.length < 3 || encoded[0] != MAGIC_0 || encoded[1] != MAGIC_1) {
			return encoded != null ? encoded : new byte[0];
		}
		Inflater inflater = new Inflater();
		try {
			inflater.setInput(encoded, 2, encoded.length - 2);
			ByteArrayOutputStream baos = new ByteArrayOutputStream(1024);
			byte[] buf = new byte[512];
			int total = 0;
			while (!inflater.finished() && total < MAX_PIXELS) {
				int n = inflater.inflate(buf);
				if (n <= 0) break;
				int keep = Math.min(n, MAX_PIXELS - total);
				baos.write(buf, 0, keep);
				total += keep;
			}
			return baos.toByteArray();
		} catch (DataFormatException e) {
			return new byte[0];
		} finally {
			inflater.end();
		}
	}

	public PaintingSize paintingSize() {
		return PaintingSize.byIndexSafe(sizeIndex);
	}

	public int zoneAt(int x, int y) {
		if (x < 0 || y < 0 || x >= width || y >= height) {
			return 0;
		}
		return zoneIndices[y * width + x] & 0xFF;
	}

	public int targetColorAt(int x, int y) {
		int z = zoneAt(x, y);
		return z < palette.size() ? palette.get(z) : 0xFF000000;
	}

	/**
	 * True if pixel (x, y) lies on a zone boundary (left/top/right/bottom neighbor has a different zone index).
	 */
	public boolean isZoneBoundary(int x, int y) {
		int z = zoneAt(x, y);
		if (x > 0 && zoneAt(x - 1, y) != z) return true;
		if (y > 0 && zoneAt(x, y - 1) != z) return true;
		if (x + 1 < width && zoneAt(x + 1, y) != z) return true;
		if (y + 1 < height && zoneAt(x, y + 1) != z) return true;
		return false;
	}

	@Override
	public boolean equals(Object o) {
		if (this == o) return true;
		if (!(o instanceof TracingTemplateData other)) return false;
		return sizeIndex == other.sizeIndex
				&& width == other.width
				&& height == other.height
				&& palette.equals(other.palette)
				&& Arrays.equals(zoneIndices, other.zoneIndices);
	}

	@Override
	public int hashCode() {
		int result = Byte.hashCode(sizeIndex);
		result = 31 * result + width;
		result = 31 * result + height;
		result = 31 * result + palette.hashCode();
		result = 31 * result + Arrays.hashCode(zoneIndices);
		return result;
	}

	private static List<Integer> sanitizePalette(List<Integer> raw) {
		List<Integer> out = new ArrayList<>(MAX_COLORS);
		if (raw != null) {
			for (Integer c : raw) {
				if (out.size() >= MAX_COLORS) break;
				if (c != null) {
					out.add(0xFF000000 | (c & 0x00FFFFFF));
				}
			}
		}
		while (out.size() < MIN_COLORS) {
			out.add(out.isEmpty() ? 0xFF202020 : 0xFFE8DFCE);
		}
		return Collections.unmodifiableList(out);
	}
}
