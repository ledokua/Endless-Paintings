package ua.smokedev1.endlesspaintings.network.payload;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import ua.smokedev1.endlesspaintings.EndlessPaintingsMod;
import ua.smokedev1.endlesspaintings.data.TracingTemplateData;

import java.util.List;

/**
 * C2S: Creates a Paint-by-Numbers {@code unfinished_painting} in the Tracing Table output slot.
 * Transmits only the quantized template (2..24 colors + <=16 KiB zone bytes), never raw upload bytes.
 */
public record TracingCreatePayload(
		int containerId,
		byte sizeIndex,
		int width,
		int height,
		List<Integer> palette,
		byte[] zoneIndices,
		boolean writeToPalette
) implements CustomPacketPayload {
	public static final Type<TracingCreatePayload> TYPE = new Type<>(EndlessPaintingsMod.id("tracing_create"));

	public static final StreamCodec<ByteBuf, TracingCreatePayload> STREAM_CODEC = new StreamCodec<>() {
		@Override
		public TracingCreatePayload decode(ByteBuf buf) {
			int containerId = ByteBufCodecs.VAR_INT.decode(buf);
			byte sizeIndex = buf.readByte();
			int width = ByteBufCodecs.VAR_INT.decode(buf);
			int height = ByteBufCodecs.VAR_INT.decode(buf);
			List<Integer> palette = ByteBufCodecs.VAR_INT.apply(ByteBufCodecs.list(TracingTemplateData.MAX_COLORS)).decode(buf);
			byte[] zoneIndices = ByteBufCodecs.byteArray(TracingTemplateData.MAX_PIXELS).decode(buf);
			boolean writeToPalette = buf.readBoolean();
			return new TracingCreatePayload(containerId, sizeIndex, width, height, palette, zoneIndices, writeToPalette);
		}

		@Override
		public void encode(ByteBuf buf, TracingCreatePayload value) {
			ByteBufCodecs.VAR_INT.encode(buf, value.containerId);
			buf.writeByte(value.sizeIndex);
			ByteBufCodecs.VAR_INT.encode(buf, value.width);
			ByteBufCodecs.VAR_INT.encode(buf, value.height);
			ByteBufCodecs.VAR_INT.apply(ByteBufCodecs.list(TracingTemplateData.MAX_COLORS)).encode(buf, value.palette);
			ByteBufCodecs.byteArray(TracingTemplateData.MAX_PIXELS).encode(buf, value.zoneIndices);
			buf.writeBoolean(value.writeToPalette);
		}
	};

	@Override
	public Type<? extends CustomPacketPayload> type() {
		return TYPE;
	}
}
