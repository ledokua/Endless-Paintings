package ua.smokedev1.endlesspaintings.network.payload;

import io.netty.buffer.ByteBuf;
import net.minecraft.core.BlockPos;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import ua.smokedev1.endlesspaintings.EndlessPaintingsMod;
import ua.smokedev1.endlesspaintings.block.GalleryPlaqueBlockEntity;

/**
 * C2S: Updates the 2-3 line curator's exhibit description on a Gallery Plaque.
 */
public record UpdateGalleryPlaquePayload(BlockPos pos, String description) implements CustomPacketPayload {
	public static final Type<UpdateGalleryPlaquePayload> TYPE = new Type<>(EndlessPaintingsMod.id("update_gallery_plaque"));

	public static final StreamCodec<ByteBuf, UpdateGalleryPlaquePayload> STREAM_CODEC = StreamCodec.composite(
			BlockPos.STREAM_CODEC, UpdateGalleryPlaquePayload::pos,
			ByteBufCodecs.stringUtf8(GalleryPlaqueBlockEntity.MAX_DESCRIPTION_LENGTH), UpdateGalleryPlaquePayload::description,
			UpdateGalleryPlaquePayload::new
	);

	@Override
	public Type<? extends CustomPacketPayload> type() {
		return TYPE;
	}
}
