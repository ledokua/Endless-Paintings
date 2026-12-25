package ua.smokedev1.endlesspaintings.client.screen;

import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import ua.smokedev1.endlesspaintings.EndlessPaintingsMod;
import ua.smokedev1.endlesspaintings.block.GalleryPlaqueBlockEntity;
import ua.smokedev1.endlesspaintings.data.PaintingData;
import ua.smokedev1.endlesspaintings.entity.CustomPaintingEntity;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/**
 * Unobtrusive Atelier Museum Card HUD displayed when aiming at a Gallery Plaque in-world.
 */
public final class GalleryPlaqueHud {
	private static final ResourceLocation ICON_FONT = EndlessPaintingsMod.id("icons");
	private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ofPattern("dd.MM.yyyy");

	private GalleryPlaqueHud() {
	}

	public static void register() {
		HudRenderCallback.EVENT.register((guiGraphics, tickCounter) -> render(guiGraphics));
	}

	private static Component icon(String glyph) {
		return Component.literal(glyph).withStyle(Style.EMPTY.withFont(ICON_FONT).withColor(0xFFFFFF));
	}

	private static void render(GuiGraphics g) {
		Minecraft mc = Minecraft.getInstance();
		if (mc.screen != null || mc.options.hideGui || mc.level == null || mc.player == null) {
			return;
		}
		HitResult hit = mc.hitResult;
		if (!(hit instanceof BlockHitResult bhr) || hit.getType() != HitResult.Type.BLOCK) {
			return;
		}
		var hitPos = bhr.getBlockPos();
		var hitState = mc.level.getBlockState(hitPos);
		var mainPos = ua.smokedev1.endlesspaintings.block.GalleryPlaqueBlock.resolveMainPos(hitState, hitPos);
		if (mc.player.distanceToSqr(hitPos.getX() + 0.5, hitPos.getY() + 0.5, hitPos.getZ() + 0.5) > 42.25) {
			return;
		}
		if (!(mc.level.getBlockEntity(mainPos) instanceof GalleryPlaqueBlockEntity plaque)) {
			return;
		}

		Font font = mc.font;
		CustomPaintingEntity linked = plaque.findLinkedPainting();
		PaintingData data = linked != null ? linked.getPaintingData() : null;
		String desc = plaque.getDescription();

		int cardW = 204;
		List<FormattedCharSequence> descLines = desc.isEmpty()
				? List.of()
				: font.split(Component.literal(desc), cardW - 18);
		int shownDescLines = Math.min(3, descLines.size());

		int cardH = 38 + (data != null && data.hasValidHash() ? 12 : 0) + (shownDescLines > 0 ? (6 + shownDescLines * 10) : 0);
		int x = (mc.getWindow().getGuiScaledWidth() - cardW) / 2;
		int y = mc.getWindow().getGuiScaledHeight() - cardH - 64;

		// Dark walnut & antique gold museum HUD plaque
		g.fill(x - 1, y - 1, x + cardW + 1, y + cardH + 1, 0xDD1A100A);
		g.fillGradient(x, y, x + cardW, y + cardH, 0xEE352214, 0xEE24160C);
		g.renderOutline(x, y, cardW, cardH, 0xFFC49A48);
		// Corner brass pins
		g.fill(x + 2, y + 2, x + 3, y + 3, 0xFFF2D078);
		g.fill(x + cardW - 3, y + 2, x + cardW - 2, y + 3, 0xFFF2D078);
		g.fill(x + 2, y + cardH - 3, x + 3, y + cardH - 2, 0xFFF2D078);
		g.fill(x + cardW - 3, y + cardH - 3, x + cardW - 2, y + cardH - 2, 0xFFF2D078);

		int curY = y + 6;
		if (data != null && data.hasValidHash()) {
			Component titleComp = !data.title().isEmpty()
					? Component.literal("«" + data.title() + "»").withStyle(Style.EMPTY.withColor(0xF6D988))
					: Component.translatable("tooltip.endless_paintings.untitled").withStyle(Style.EMPTY.withColor(0xB8A690).withItalic(true));
			Component badge = data.copy() ? icon("\uE002") : icon("\uE001");
			Component header = Component.empty().append(badge).append(Component.literal(" ")).append(titleComp);
			g.enableScissor(x + 8, curY - 1, x + cardW - 8, curY + 10);
			g.drawString(font, header, x + 8, curY, 0xFFFFF6E6, true);
			g.disableScissor();
			curY += 12;

			MutableComponent meta = Component.empty();
			if (!data.authorName().isEmpty()) {
				meta.append(icon("\uE003")).append(Component.literal(" " + data.authorName()));
			}
			if (data.createdAtEpochSec() > 0L) {
				try {
					String dateStr = Instant.ofEpochSecond(data.createdAtEpochSec())
							.atZone(ZoneId.systemDefault()).format(DATE_FMT);
					if (!data.authorName().isEmpty()) meta.append(Component.literal(" • "));
					meta.append(Component.literal(dateStr));
				} catch (Exception ignored) {
				}
			}
			meta.append(Component.literal("  ")).append(icon("\uE004")).append(Component.literal(" " + data.widthBlocks() + "×" + data.heightBlocks()));
			g.enableScissor(x + 8, curY - 1, x + cardW - 8, curY + 10);
			g.drawString(font, meta, x + 8, curY, 0xFFD9C5A3, false);
			g.disableScissor();
			curY += 12;
		} else {
			g.drawString(font, Component.empty().append(icon("\uE005")).append(Component.literal(" "))
					.append(Component.translatable("block.endless_paintings.gallery_plaque")), x + 8, curY, 0xFFF2D488, true);
			curY += 12;
		}

		if (shownDescLines > 0) {
			g.fill(x + 8, curY, x + cardW - 8, curY + 1, 0x55C49A48);
			curY += 4;
			for (int i = 0; i < shownDescLines; i++) {
				g.drawString(font, descLines.get(i), x + 9, curY + i * 10, 0xFFEDE0CA, false);
			}
			curY += shownDescLines * 10 + 2;
		}

		Component hint = Component.translatable("gui.endless_paintings.gallery_plaque.hud_hint")
				.withStyle(Style.EMPTY.withColor(0x9C8A76));
		AtelierWidgets.drawFittedText(g, font, hint, x + cardW / 2, y + cardH - 7, cardW - 16, 0xFF9C8A76, false);
	}
}
