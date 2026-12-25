package ua.smokedev1.endlesspaintings.data;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.util.Mth;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Compact Paint-by-Numbers template attached to an {@code unfinished_painting} created at a Tracing Table.
 * Stores the quantized palette (2..24 opaque RGB colors) and per-pixel zone index (0..palette.size()-1).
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

	public static final Codec<TracingTemplateData> CODEC = RecordCodecBuilder.create(instance -> instance.group(
			Codec.BYTE.fieldOf("size_index").forGetter(TracingTemplateData::sizeIndex),
			Codec.INT.fieldOf("width").forGetter(TracingTemplateData::width),
			Codec.INT.fieldOf("height").forGetter(TracingTemplateData::height),
			Codec.INT.listOf().fieldOf("palette").forGetter(TracingTemplateData::palette),
			Codec.BYTE_BUFFER.fieldOf("zones").xmap(
					buf -> {
						byte[] arr = new byte[buf.remaining()];
						buf.duplicate().get(arr);
						return arr;
					},
					ByteBuffer::wrap
			).forGetter(TracingTemplateData::zoneIndices)
	).apply(instance, TracingTemplateData::sanitized));

	public static final StreamCodec<ByteBuf, TracingTemplateData> STREAM_CODEC = StreamCodec.composite(
			ByteBufCodecs.BYTE, TracingTemplateData::sizeIndex,
			ByteBufCodecs.VAR_INT, TracingTemplateData::width,
			ByteBufCodecs.VAR_INT, TracingTemplateData::height,
			ByteBufCodecs.VAR_INT.apply(ByteBufCodecs.list(MAX_COLORS)), TracingTemplateData::palette,
			ByteBufCodecs.byteArray(MAX_PIXELS), TracingTemplateData::zoneIndices,
			TracingTemplateData::sanitized
	);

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
