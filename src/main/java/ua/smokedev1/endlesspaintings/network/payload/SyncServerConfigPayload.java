package ua.smokedev1.endlesspaintings.network.payload;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import ua.smokedev1.endlesspaintings.EndlessPaintingsMod;

/**
 * S2C: Syncs gameplay-relevant server config toggles to clients (e.g., refundPaintOnUndo, maxTracingFileMb)
 * so UI tooltips, Tracing Table upload limits, and client-side Easel undo logic stay in sync with server rules.
 */
public record SyncServerConfigPayload(boolean refundPaintOnUndo, int maxTracingFileMb) implements CustomPacketPayload {
	public static final Type<SyncServerConfigPayload> TYPE = new Type<>(EndlessPaintingsMod.id("sync_server_config"));

	public static final StreamCodec<ByteBuf, SyncServerConfigPayload> STREAM_CODEC = StreamCodec.composite(
			ByteBufCodecs.BOOL, SyncServerConfigPayload::refundPaintOnUndo,
			ByteBufCodecs.VAR_INT, SyncServerConfigPayload::maxTracingFileMb,
			SyncServerConfigPayload::new
	);

	@Override
	public Type<? extends CustomPacketPayload> type() {
		return TYPE;
	}
}
