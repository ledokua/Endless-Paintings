package ua.smokedev1.endlesspaintings.client.screen;

import com.mojang.blaze3d.platform.NativeImage;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.util.tinyfd.TinyFileDialogs;
import ua.smokedev1.endlesspaintings.EndlessPaintingsMod;
import ua.smokedev1.endlesspaintings.client.EndlessPaintingsClient;
import ua.smokedev1.endlesspaintings.client.util.ImageQuantizer;
import ua.smokedev1.endlesspaintings.data.PaintingSize;
import ua.smokedev1.endlesspaintings.data.PaletteData;
import ua.smokedev1.endlesspaintings.image.ImageValidatorAndEncoder;
import ua.smokedev1.endlesspaintings.item.ArtistPaletteItem;
import ua.smokedev1.endlesspaintings.menu.TracingTableMenu;
import ua.smokedev1.endlesspaintings.network.payload.TracingCreatePayload;
import ua.smokedev1.endlesspaintings.registry.ModItems;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Tracing Table ("Трафаретний стіл") UI:
 * Lets players pick a local PNG/JPG (within server maxTracingFileMb), choose canvas size / auto-aspect,
 * fit mode, and color count (or sample/save with an Artist's Palette), then craft a Paint-by-Numbers canvas.
 */
public final class TracingTableScreen extends AbstractContainerScreen<TracingTableMenu> {
	private static final ResourceLocation GUI_TEX = EndlessPaintingsMod.id("textures/gui/tracing_table.png");
	private static final int[] COLOR_STEPS = {8, 12, 16, 24};
	private static final ItemStack GHOST_CANVAS = new ItemStack(ModItems.BLANK_CANVAS);
	private static final ItemStack GHOST_PALETTE = new ItemStack(ModItems.ARTIST_PALETTE);
	private static final ItemStack GHOST_OUTPUT = new ItemStack(ModItems.UNFINISHED_PAINTING);

	private final AtomicBoolean fileDialogOpen = new AtomicBoolean(false);
	private BufferedImage sourceImage;
	private PaintingSize selectedSize = PaintingSize.S2X2;
	private boolean containFit = false;
	private int colorStepIdx = 1; // default 12 colors
	private boolean useInsertedPalette = false;
	private boolean showContourPreview = false;

	private ImageQuantizer.QuantizedResult quantized;
	private DynamicTexture previewTexture;
	private ResourceLocation previewTexId;
	private Component statusText = Component.translatable("gui.endless_paintings.tracing_table.hint_load");
	private int statusColor = 0xFF5A402A;

	private ItemStack lastObservedPalette = ItemStack.EMPTY;

	private StyledButton loadButton;
	private StyledButton previewModeButton;
	private StyledButton sizeDecButton;
	private StyledButton sizeIncButton;
	private StyledButton autoSizeButton;
	private StyledButton fitButton;
	private StyledButton colorsButton;
	private StyledButton createButton;

	public TracingTableScreen(TracingTableMenu menu, Inventory playerInventory, Component title) {
		super(menu, playerInventory, title);
		this.imageWidth = 248;
		this.imageHeight = 226;
		this.titleLabelX = 8;
		this.titleLabelY = 6;
		this.inventoryLabelX = 43;
		this.inventoryLabelY = 132;
	}

	@Override
	protected void init() {
		super.init();
		int lx = this.leftPos;
		int ty = this.topPos;

		this.loadButton = addRenderableWidget(new StyledButton(lx + 122, ty + 26, 70, 15,
				Component.translatable("gui.endless_paintings.tracing_table.load"), b -> openFileChooser(), AtelierWidgets.Style.PARCHMENT));
		this.previewModeButton = addRenderableWidget(new StyledButton(lx + 195, ty + 26, 41, 15,
				previewModeLabel(), b -> {
			showContourPreview = !showContourPreview;
			previewModeButton.setMessage(previewModeLabel());
			refreshPreviewTexture();
		}, AtelierWidgets.Style.PARCHMENT));

		this.sizeDecButton = addRenderableWidget(new StyledButton(lx + 122, ty + 44, 14, 15,
				Component.literal("<"), b -> cycleSize(-1), AtelierWidgets.Style.PARCHMENT));
		this.sizeIncButton = addRenderableWidget(new StyledButton(lx + 174, ty + 44, 14, 15,
				Component.literal(">"), b -> cycleSize(1), AtelierWidgets.Style.PARCHMENT));
		this.autoSizeButton = addRenderableWidget(new StyledButton(lx + 191, ty + 44, 45, 15,
				Component.translatable("gui.endless_paintings.tracing_table.auto"), b -> applyAutoSize(), AtelierWidgets.Style.PARCHMENT));

		this.fitButton = addRenderableWidget(new StyledButton(lx + 122, ty + 62, 56, 15,
				fitLabel(), b -> {
			containFit = !containFit;
			fitButton.setMessage(fitLabel());
			recomputeQuantized();
		}, AtelierWidgets.Style.PARCHMENT));

		this.colorsButton = addRenderableWidget(new StyledButton(lx + 180, ty + 62, 56, 15,
				colorsLabel(), b -> cycleColorsOrPalette(), AtelierWidgets.Style.PARCHMENT));

		this.createButton = addRenderableWidget(new StyledButton(lx + 167, ty + 99, 46, 18,
				Component.translatable("gui.endless_paintings.tracing_table.create"), b -> submitCreate(), AtelierWidgets.Style.PRIMARY));

		updateButtonStates();
	}

	private Component previewModeLabel() {
		return Component.translatable(showContourPreview
				? "gui.endless_paintings.tracing_table.mode_lines"
				: "gui.endless_paintings.tracing_table.mode_color");
	}

	private Component fitLabel() {
		return Component.translatable(containFit
				? "gui.endless_paintings.tracing_table.fit_contain"
				: "gui.endless_paintings.tracing_table.fit_cover");
	}

	private Component colorsLabel() {
		if (useInsertedPalette && hasFilledPaletteInSlot()) {
			return Component.translatable("gui.endless_paintings.tracing_table.my_palette");
		}
		return Component.translatable("gui.endless_paintings.tracing_table.colors_count", COLOR_STEPS[colorStepIdx]);
	}

	private boolean hasFilledPaletteInSlot() {
		ItemStack pal = menu.getPaletteStack();
		if (!pal.is(ModItems.ARTIST_PALETTE)) return false;
		return !ArtistPaletteItem.getData(pal).isEmpty();
	}

	private void cycleSize(int delta) {
		PaintingSize[] all = PaintingSize.values();
		int next = Math.floorMod(selectedSize.ordinal() + delta, all.length);
		selectedSize = all[next];
		recomputeQuantized();
	}

	private void applyAutoSize() {
		if (sourceImage == null) return;
		selectedSize = ImageQuantizer.pickBestSize(sourceImage.getWidth(), sourceImage.getHeight());
		recomputeQuantized();
	}

	private void cycleColorsOrPalette() {
		boolean filledPal = hasFilledPaletteInSlot();
		if (useInsertedPalette) {
			useInsertedPalette = false;
			colorStepIdx = 0;
		} else if (colorStepIdx == COLOR_STEPS.length - 1 && filledPal) {
			useInsertedPalette = true;
		} else {
			colorStepIdx = (colorStepIdx + 1) % COLOR_STEPS.length;
		}
		colorsButton.setMessage(colorsLabel());
		recomputeQuantized();
	}

	private void openFileChooser() {
		if (!fileDialogOpen.compareAndSet(false, true)) {
			return;
		}
		int maxMb = EndlessPaintingsClient.getMaxTracingFileMb();
		CompletableFuture.runAsync(() -> {
			String selectedPath = null;
			try (MemoryStack stack = MemoryStack.stackPush()) {
				PointerBuffer filters = stack.mallocPointer(3);
				filters.put(stack.UTF8("*.png"));
				filters.put(stack.UTF8("*.jpg"));
				filters.put(stack.UTF8("*.jpeg"));
				filters.flip();
				selectedPath = TinyFileDialogs.tinyfd_openFileDialog(
						Component.translatable("gui.endless_paintings.tracing_table.dialog_title").getString(),
						"",
						filters,
						"Images (*.png, *.jpg, *.jpeg)",
						false
				);
			} catch (Throwable ignored) {
			} finally {
				fileDialogOpen.set(false);
			}
			if (selectedPath == null || selectedPath.isBlank()) {
				return;
			}
			loadLocalImage(Path.of(selectedPath), maxMb);
		});
	}

	private void loadLocalImage(Path path, int maxMb) {
		try {
			if (!Files.isRegularFile(path)) {
				setStatusOnMain(Component.translatable("gui.endless_paintings.tracing_table.err_read"), 0xFFA82820);
				return;
			}
			long sizeBytes = Files.size(path);
			long limitBytes = maxMb * 1024L * 1024L;
			if (sizeBytes > limitBytes) {
				setStatusOnMain(Component.translatable("gui.endless_paintings.tracing_table.err_too_big", maxMb), 0xFFA82820);
				return;
			}
			byte[] raw = Files.readAllBytes(path);
			ImageValidatorAndEncoder.ImageFormat fmt = ImageValidatorAndEncoder.detectFormat(raw);
			BufferedImage bi = decodeSafeLocalImage(raw, fmt);
			if (bi == null || bi.getWidth() <= 0 || bi.getHeight() <= 0) {
				setStatusOnMain(Component.translatable("gui.endless_paintings.tracing_table.err_format"), 0xFFA82820);
				return;
			}
			Minecraft.getInstance().execute(() -> {
				this.sourceImage = bi;
				this.selectedSize = ImageQuantizer.pickBestSize(bi.getWidth(), bi.getHeight());
				recomputeQuantized();
			});
		} catch (ImageValidatorAndEncoder.ImageValidationException ive) {
			setStatusOnMain(Component.translatable("gui.endless_paintings.tracing_table.err_format"), 0xFFA82820);
		} catch (Exception e) {
			setStatusOnMain(Component.translatable("gui.endless_paintings.tracing_table.err_read"), 0xFFA82820);
		}
	}

	private static BufferedImage decodeSafeLocalImage(byte[] raw, ImageValidatorAndEncoder.ImageFormat fmt)
			throws ImageValidatorAndEncoder.ImageValidationException, java.io.IOException {
		var readers = ImageIO.getImageReadersByFormatName(fmt.readerFormat());
		if (!readers.hasNext()) {
			throw new ImageValidatorAndEncoder.ImageValidationException("error.corrupt_image", "No reader");
		}
		var reader = readers.next();
		try (var iis = ImageIO.createImageInputStream(new ByteArrayInputStream(raw))) {
			if (iis == null) {
				throw new ImageValidatorAndEncoder.ImageValidationException("error.corrupt_image", "Null stream");
			}
			reader.setInput(iis, true, true);
			int w = reader.getWidth(0);
			int h = reader.getHeight(0);
			long pixels = (long) w * (long) h;
			long maxHeap = Runtime.getRuntime().maxMemory();
			if (w <= 0 || h <= 0 || w > 8192 || h > 8192 || pixels > 33_554_432L
					|| (maxHeap != Long.MAX_VALUE && pixels * 4L > maxHeap / 4L)) {
				throw new ImageValidatorAndEncoder.ImageValidationException("error.dimensions_too_large", "Image dimensions exceed safe client limit");
			}
			return reader.read(0);
		} finally {
			reader.dispose();
		}
	}

	private void setStatusOnMain(Component msg, int color) {
		Minecraft.getInstance().execute(() -> {
			this.statusText = msg;
			this.statusColor = color;
		});
	}

	private void recomputeQuantized() {
		if (sourceImage == null) {
			this.quantized = null;
			updateButtonStates();
			return;
		}
		List<Integer> fixedPal = null;
		if (useInsertedPalette && hasFilledPaletteInSlot()) {
			PaletteData pd = ArtistPaletteItem.getData(menu.getPaletteStack());
			fixedPal = pd.colors();
		} else {
			useInsertedPalette = false;
		}
		int maxCols = COLOR_STEPS[colorStepIdx];
		this.quantized = ImageQuantizer.quantize(sourceImage, selectedSize, containFit, maxCols, fixedPal);
		this.statusText = Component.translatable("gui.endless_paintings.tracing_table.ready_info",
				quantized.width(), quantized.height(), quantized.palette().size());
		this.statusColor = 0xFF2E5C34;
		refreshPreviewTexture();
		updateButtonStates();
	}

	private void refreshPreviewTexture() {
		releasePreviewTexture();
		if (quantized == null) return;
		int w = quantized.width();
		int h = quantized.height();
		NativeImage ni = new NativeImage(NativeImage.Format.RGBA, w, h, false);
		var template = quantized.toTemplateData();
		for (int y = 0; y < h; y++) {
			for (int x = 0; x < w; x++) {
				int argb;
				if (showContourPreview) {
					argb = template.isZoneBoundary(x, y) ? 0xFF7D6B56 : 0xFFE8DFCE;
				} else {
					argb = template.targetColorAt(x, y);
				}
				int r = (argb >> 16) & 0xFF;
				int g = (argb >> 8) & 0xFF;
				int b = argb & 0xFF;
				ni.setPixelRGBA(x, y, 0xFF000000 | (b << 16) | (g << 8) | r);
			}
		}
		previewTexture = new DynamicTexture(ni);
		previewTexId = EndlessPaintingsMod.id("dynamic/tracing_preview_" + System.identityHashCode(this));
		Minecraft.getInstance().getTextureManager().register(previewTexId, previewTexture);
	}

	private void releasePreviewTexture() {
		if (previewTexId != null) {
			Minecraft.getInstance().getTextureManager().release(previewTexId);
			previewTexId = null;
		}
		if (previewTexture != null) {
			previewTexture.close();
			previewTexture = null;
		}
	}

	private void submitCreate() {
		if (quantized == null || !menu.hasBlankCanvas() || !menu.isOutputEmpty()) {
			return;
		}
		boolean writeToPal = !useInsertedPalette && menu.getPaletteStack().is(ModItems.ARTIST_PALETTE)
				&& ArtistPaletteItem.getData(menu.getPaletteStack()).isEmpty();
		ClientPlayNetworking.send(new TracingCreatePayload(
				menu.containerId,
				(byte) quantized.size().ordinal(),
				quantized.width(),
				quantized.height(),
				quantized.palette(),
				quantized.zoneIndices(),
				writeToPal
		));
	}

	@Override
	protected void containerTick() {
		super.containerTick();
		ItemStack curPal = menu.getPaletteStack();
		if (!ItemStack.matches(curPal, lastObservedPalette)) {
			lastObservedPalette = curPal.copy();
			if (useInsertedPalette && !hasFilledPaletteInSlot()) {
				useInsertedPalette = false;
			}
			if (colorsButton != null) colorsButton.setMessage(colorsLabel());
			if (sourceImage != null) recomputeQuantized();
		}
		updateButtonStates();
	}

	private void updateButtonStates() {
		boolean hasImg = sourceImage != null;
		if (previewModeButton != null) previewModeButton.active = hasImg;
		if (autoSizeButton != null) autoSizeButton.active = hasImg;
		if (createButton != null) {
			createButton.active = quantized != null && menu.hasBlankCanvas() && menu.isOutputEmpty();
		}
	}

	@Override
	public void removed() {
		super.removed();
		releasePreviewTexture();
	}

	@Override
	public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
		super.render(g, mouseX, mouseY, partialTick);
		this.renderTooltip(g, mouseX, mouseY);
	}

	@Override
	protected void renderBg(GuiGraphics g, float partialTick, int mouseX, int mouseY) {
		int lx = this.leftPos;
		int ty = this.topPos;

		// Full Atelier walnut + gold + parchment texture (matches CopyTableScreen)
		g.blit(GUI_TEX, lx, ty, 0, 0, this.imageWidth, this.imageHeight, this.imageWidth, this.imageHeight);

		// Left preview well inside recessed drafting mat
		AtelierWidgets.drawInputWell(g, lx + 12, ty + 26, 104, 82, false);
		if (previewTexId != null && quantized != null) {
			int pw = quantized.width();
			int ph = quantized.height();
			float scale = Math.min(94.0F / pw, 74.0F / ph);
			int dw = Math.max(8, Math.round(pw * scale));
			int dh = Math.max(8, Math.round(ph * scale));
			int dx = lx + 12 + (104 - dw) / 2;
			int dy = ty + 26 + (82 - dh) / 2;
			g.blit(previewTexId, dx, dy, 0, 0, dw, dh, dw, dh);
			g.renderOutline(dx - 1, dy - 1, dw + 2, dh + 2, 0xFFC49A48);
		}

		// Quantized color palette strip preview (y = 80)
		AtelierWidgets.drawTrayPanel(g, lx + 122, ty + 80, 114, 15);
		if (quantized != null) {
			List<Integer> pal = quantized.palette();
			int rows = pal.size() > 12 ? 2 : 1;
			int cellW = 8;
			int cellH = rows == 2 ? 5 : 9;
			int startX = lx + 125;
			int startY = ty + (rows == 2 ? 82 : 83);
			for (int i = 0; i < pal.size(); i++) {
				int col = i % 12;
				int row = i / 12;
				int sx = startX + col * 9;
				int sy = startY + row * 6;
				g.fill(sx, sy, sx + cellW, sy + cellH, pal.get(i));
			}
		}

		// Ghost icons inside workstation slots
		renderGhostIcon(g, TracingTableMenu.SLOT_CANVAS, GHOST_CANVAS);
		renderGhostIcon(g, TracingTableMenu.SLOT_PALETTE, GHOST_PALETTE);
		renderGhostIcon(g, TracingTableMenu.SLOT_OUTPUT, GHOST_OUTPUT);
	}

	private void renderGhostIcon(GuiGraphics g, int slotIndex, ItemStack ghost) {
		Slot slot = this.menu.getSlot(slotIndex);
		if (slot.hasItem()) return;
		int x = this.leftPos + slot.x;
		int y = this.topPos + slot.y;
		g.renderFakeItem(ghost, x, y);
		g.pose().pushPose();
		g.pose().translate(0.0F, 0.0F, 200.0F);
		g.fill(x, y, x + 16, y + 16, 0xA8B5A58E);
		g.pose().popPose();
	}

	@Override
	protected void renderLabels(GuiGraphics g, int mouseX, int mouseY) {
		g.drawString(this.font, AtelierWidgets.styled(this.title), this.titleLabelX, this.titleLabelY, 0xFFFFF6E6, true);
		Component maxBadge = Component.translatable("gui.endless_paintings.tracing_table.max_mb", EndlessPaintingsClient.getMaxTracingFileMb());
		int bw = this.font.width(maxBadge);
		g.drawString(this.font, maxBadge, this.imageWidth - bw - 8, 6, 0xFFF2D488, true);

		// Selected size label centered cleanly between < and >
		AtelierWidgets.drawFittedText(g, this.font, Component.literal(selectedSize.label()),
				155, 51, 34, 0xFF2B1A0E, false);

		// Status text cleanly below preview well (above walnut divider, no overlap with inventory!)
		AtelierWidgets.drawFittedText(g, this.font, statusText, 64, 115, 102, statusColor, false);
	}

	@Override
	protected void renderTooltip(GuiGraphics g, int mouseX, int mouseY) {
		if (!this.menu.getCarried().isEmpty() || this.hoveredSlot == null) return;
		if (this.hoveredSlot.hasItem()) {
			AtelierWidgets.renderItemTooltip(g, this.font, this.hoveredSlot.getItem(), mouseX, mouseY, this.width, this.height);
			return;
		}
		Component hint = switch (this.hoveredSlot.index) {
			case TracingTableMenu.SLOT_CANVAS -> Component.translatable("gui.endless_paintings.copy_table.slot_canvas");
			case TracingTableMenu.SLOT_PALETTE -> Component.translatable("item.endless_paintings.artist_palette");
			case TracingTableMenu.SLOT_OUTPUT -> Component.translatable("item.endless_paintings.unfinished_painting");
			default -> null;
		};
		if (hint != null) {
			AtelierWidgets.renderTooltip(g, this.font, hint, mouseX, mouseY, this.width, this.height);
		}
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
					: (isHoveredOrFocused() ? hoverVariant(baseStyle) : baseStyle);
			AtelierWidgets.drawButton(g, getX(), getY(), getWidth(), getHeight(), st);
			AtelierWidgets.drawFittedText(g, Minecraft.getInstance().font, getMessage(),
					getX() + getWidth() / 2, getY() + getHeight() / 2, getWidth() - 6, st.textColor, st.textShadow);
		}

		private static AtelierWidgets.Style hoverVariant(AtelierWidgets.Style s) {
			return s == AtelierWidgets.Style.PRIMARY ? AtelierWidgets.Style.PRIMARY_HOVER : AtelierWidgets.Style.PARCHMENT_HOVER;
		}
	}
}
