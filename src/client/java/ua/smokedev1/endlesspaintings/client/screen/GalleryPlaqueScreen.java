package ua.smokedev1.endlesspaintings.client.screen;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.MultiLineEditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.FormattedCharSequence;
import org.jetbrains.annotations.Nullable;
import ua.smokedev1.endlesspaintings.EndlessPaintingsMod;
import ua.smokedev1.endlesspaintings.block.GalleryPlaqueBlockEntity;
import ua.smokedev1.endlesspaintings.client.EndlessPaintingsClient;
import ua.smokedev1.endlesspaintings.client.texture.ClientImageManager;
import ua.smokedev1.endlesspaintings.data.PaintingData;
import ua.smokedev1.endlesspaintings.entity.CustomPaintingEntity;
import ua.smokedev1.endlesspaintings.network.payload.UpdateGalleryPlaquePayload;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * Atelier-styled Museum Exhibit Card opened when right-clicking a Gallery Plaque.
 * Displays live metadata & miniature artwork of the painting mounted above it,
 * plus an editable 2-3 line curator's description for the plaque owner or operators.
 */
public final class GalleryPlaqueScreen extends Screen {
	private static final ResourceLocation GUI_TEX = EndlessPaintingsMod.id("textures/gui/gallery_plaque.png");
	private static final ResourceLocation ICON_FONT = EndlessPaintingsMod.id("icons");
	private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ofPattern("dd.MM.yyyy");
	private static final int CARD_W = 256;
	private static final int CARD_H = 176;

	private final BlockPos plaquePos;
	private boolean editing = false;
	private MultiLineEditBox descBox;
	private StyledButton editOrSaveButton;
	private StyledButton closeOrCancelButton;

	public GalleryPlaqueScreen(BlockPos plaquePos) {
		super(Component.translatable("block.endless_paintings.gallery_plaque"));
		this.plaquePos = plaquePos.immutable();
	}

	private static Component icon(String glyph) {
		return Component.literal(glyph).withStyle(Style.EMPTY.withFont(ICON_FONT).withColor(0xFFFFFF));
	}

	private @Nullable GalleryPlaqueBlockEntity getPlaque() {
		Minecraft mc = this.minecraft;
		if (mc == null || mc.level == null) return null;
		return mc.level.getBlockEntity(plaquePos) instanceof GalleryPlaqueBlockEntity be ? be : null;
	}

	@Override
	protected void init() {
		super.init();
		int lx = (this.width - CARD_W) / 2;
		int ty = (this.height - CARD_H) / 2;
		var plaque = getPlaque();
		boolean canEdit = plaque != null && this.minecraft != null && this.minecraft.player != null
				&& plaque.canEdit(this.minecraft.player);

		this.descBox = new MultiLineEditBox(
				this.font,
				lx + 14, ty + 96, CARD_W - 28, 44,
				Component.translatable("gui.endless_paintings.gallery_plaque.desc_hint"),
				Component.translatable("gui.endless_paintings.gallery_plaque.desc_label")
		);
		this.descBox.setCharacterLimit(GalleryPlaqueBlockEntity.MAX_DESCRIPTION_LENGTH);
		if (plaque != null) {
			this.descBox.setValue(plaque.getDescription());
		}
		this.descBox.visible = editing;
		addRenderableWidget(this.descBox);

		if (canEdit) {
			this.editOrSaveButton = addRenderableWidget(new StyledButton(
					lx + CARD_W - 134, ty + CARD_H - 25, 62, 16,
					Component.translatable(editing ? "gui.endless_paintings.gallery_plaque.save" : "gui.endless_paintings.gallery_plaque.edit"),
					b -> onEditOrSave(),
					editing ? AtelierWidgets.Style.PRIMARY : AtelierWidgets.Style.PARCHMENT
			));
		}

		this.closeOrCancelButton = addRenderableWidget(new StyledButton(
				lx + CARD_W - 68, ty + CARD_H - 25, 56, 16,
				Component.translatable(editing ? "gui.cancel" : "gui.done"),
				b -> onCloseOrCancel(),
				AtelierWidgets.Style.PARCHMENT
		));
	}

	private void onEditOrSave() {
		if (!editing) {
			editing = true;
			rebuildWidgets();
			if (this.descBox != null) {
				setFocused(this.descBox);
			}
			return;
		}
		String raw = this.descBox != null ? this.descBox.getValue() : "";
		String clean = GalleryPlaqueBlockEntity.sanitizeDescription(raw);
		if (ClientPlayNetworking.canSend(UpdateGalleryPlaquePayload.TYPE)) {
			ClientPlayNetworking.send(new UpdateGalleryPlaquePayload(plaquePos, clean));
		}
		var plaque = getPlaque();
		if (plaque != null) {
			plaque.setDescription(clean);
		}
		editing = false;
		rebuildWidgets();
	}

	private void onCloseOrCancel() {
		if (editing) {
			editing = false;
			rebuildWidgets();
		} else {
			onClose();
		}
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}

	@Override
	public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
		super.renderBackground(g, mouseX, mouseY, partialTick);

		int lx = (this.width - CARD_W) / 2;
		int ty = (this.height - CARD_H) / 2;
		// Crisp Atelier walnut + gold + parchment texture (matches CopyTableScreen & TracingTableScreen)
		g.blit(GUI_TEX, lx, ty, 0, 0, CARD_W, CARD_H, CARD_W, CARD_H);

		// Mahogany header title
		Component hdr = Component.empty()
				.append(icon("\uE005"))
				.append(Component.literal(" "))
				.append(this.title);
		g.drawString(this.font, AtelierWidgets.styled(hdr), lx + 9, ty + 6, 0xFFFFF6E6, true);

		var plaque = getPlaque();
		CustomPaintingEntity linked = plaque != null ? plaque.findLinkedPainting() : null;
		PaintingData data = linked != null ? linked.getPaintingData() : null;

		// Left miniature framed artwork preview (52x52 inside upper drafting mat)
		int thumbBoxX = lx + 14;
		int thumbBoxY = ty + 27;
		int thumbBoxS = 52;
		AtelierWidgets.drawInputWell(g, thumbBoxX, thumbBoxY, thumbBoxS, thumbBoxS, false);
		if (data != null && data.hasValidHash()) {
			ClientImageManager.ResolvedTexture tex = EndlessPaintingsClient.getImageManager().resolveForRender(data.hash());
			float aspect = data.widthBlocks() / (float) Math.max(1, data.heightBlocks());
			int maxInner = thumbBoxS - 8;
			int dw = aspect >= 1.0F ? maxInner : Math.max(8, Math.round(maxInner * aspect));
			int dh = aspect >= 1.0F ? Math.max(8, Math.round(maxInner / aspect)) : maxInner;
			int dx = thumbBoxX + (thumbBoxS - dw) / 2;
			int dy = thumbBoxY + (thumbBoxS - dh) / 2;
			g.blit(tex.location(), dx, dy, 0, 0, dw, dh, dw, dh);
			g.renderOutline(dx - 1, dy - 1, dw + 2, dh + 2, 0xFFC49A48);
		} else {
			AtelierWidgets.drawFittedText(g, this.font, icon("\uE004"),
					thumbBoxX + thumbBoxS / 2, thumbBoxY + thumbBoxS / 2, 24, 0xFF9C846B, false);
		}

		// Right metadata block
		int mx = lx + 74;
		int mw = CARD_W - 86;
		if (data != null && data.hasValidHash()) {
			Component titleComp = !data.title().isEmpty()
					? Component.literal("«" + data.title() + "»").withStyle(Style.EMPTY.withColor(0x523015).withBold(true))
					: Component.translatable("tooltip.endless_paintings.untitled").withStyle(Style.EMPTY.withColor(0x7A634C).withItalic(true));
			drawClippedLine(g, titleComp, mx, ty + 28, mw, 0xFF3E2410);

			// Original / Copy badge
			Component badge = data.copy()
					? Component.empty().append(icon("\uE002")).append(Component.literal(" "))
							.append(Component.translatable("tooltip.endless_paintings.copy").withStyle(Style.EMPTY.withColor(0x2A6B88)))
					: Component.empty().append(icon("\uE001")).append(Component.literal(" "))
							.append(Component.translatable("tooltip.endless_paintings.original").withStyle(Style.EMPTY.withColor(0x2D6A35)));
			g.drawString(this.font, badge, mx, ty + 41, 0xFF3E2410, false);

			// Author + Date
			MutableComponent authorLine = Component.empty();
			if (!data.authorName().isEmpty()) {
				authorLine.append(icon("\uE003")).append(Component.literal(" " + data.authorName()));
			}
			if (data.createdAtEpochSec() > 0L) {
				try {
					String dateStr = Instant.ofEpochSecond(data.createdAtEpochSec())
							.atZone(ZoneId.systemDefault()).format(DATE_FMT);
					if (!data.authorName().isEmpty()) authorLine.append(Component.literal(" • "));
					authorLine.append(Component.literal(dateStr));
				} catch (Exception ignored) {
				}
			}
			if (!authorLine.getString().isEmpty()) {
				drawClippedLine(g, authorLine, mx, ty + 54, mw, 0xFF5A3D22);
			}

			// Dimensions + Frame style
			Component dimLine = Component.empty()
					.append(icon("\uE004")).append(Component.literal(" " + data.widthBlocks() + "×" + data.heightBlocks() + "  "))
					.append(icon("\uE005")).append(Component.literal(" "))
					.append(Component.translatable(data.frameStyle().translationKey()));
			drawClippedLine(g, dimLine, mx, ty + 67, mw, 0xFF6B4E32);
		} else {
			List<FormattedCharSequence> noArt = this.font.split(
					Component.translatable("gui.endless_paintings.gallery_plaque.no_painting"), mw);
			for (int i = 0; i < Math.min(3, noArt.size()); i++) {
				g.drawString(this.font, noArt.get(i), mx, ty + 34 + i * 11, 0xFF7A634C, false);
			}
		}

		// Curator's exhibit description (read-only view when not editing)
		if (!editing) {
			AtelierWidgets.drawTrayPanel(g, lx + 12, ty + 96, CARD_W - 24, 46);
			String desc = plaque != null ? plaque.getDescription() : "";
			if (desc.isEmpty()) {
				AtelierWidgets.drawFittedText(g, this.font,
						Component.translatable("gui.endless_paintings.gallery_plaque.empty_note"),
						lx + CARD_W / 2, ty + 119, CARD_W - 40, 0xFF8C7760, false);
			} else {
				List<FormattedCharSequence> wrapped = this.font.split(Component.literal(desc), CARD_W - 38);
				for (int i = 0; i < Math.min(4, wrapped.size()); i++) {
					g.drawString(this.font, wrapped.get(i), lx + 18, ty + 102 + i * 10, 0xFF3A2414, false);
				}
			}
		}
	}

	@Override
	public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
		super.render(g, mouseX, mouseY, partialTick);
	}

	private void drawClippedLine(GuiGraphics g, Component text, int x, int y, int maxW, int color) {
		g.enableScissor(x, y - 1, x + maxW, y + 10);
		g.drawString(this.font, text, x, y, color, false);
		g.disableScissor();
	}

	private static final class StyledButton extends Button {
		private final AtelierWidgets.Style baseStyle;

		StyledButton(int x, int y, int w, int h, Component msg, OnPress onPress, AtelierWidgets.Style baseStyle) {
			super(x, y, w, h, msg, onPress, DEFAULT_NARRATION);
			this.baseStyle = baseStyle;
		}

		@Override
		protected void renderWidget(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
			AtelierWidgets.Style st = !this.active ? AtelierWidgets.Style.DISABLED
					: (isHoveredOrFocused()
					? (baseStyle == AtelierWidgets.Style.PRIMARY ? AtelierWidgets.Style.PRIMARY_HOVER : AtelierWidgets.Style.PARCHMENT_HOVER)
					: baseStyle);
			AtelierWidgets.drawButton(g, getX(), getY(), getWidth(), getHeight(), st);
			AtelierWidgets.drawFittedText(g, Minecraft.getInstance().font, getMessage(),
					getX() + getWidth() / 2, getY() + getHeight() / 2, getWidth() - 6, st.textColor, st.textShadow);
		}
	}
}
