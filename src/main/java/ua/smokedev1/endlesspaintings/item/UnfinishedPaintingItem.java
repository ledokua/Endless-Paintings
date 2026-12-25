package ua.smokedev1.endlesspaintings.item;

import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import ua.smokedev1.endlesspaintings.EndlessPaintingsMod;
import ua.smokedev1.endlesspaintings.data.PaintingData;
import ua.smokedev1.endlesspaintings.data.TracingTemplateData;
import ua.smokedev1.endlesspaintings.registry.ModDataComponents;

import java.util.List;

/**
 * Carries a work-in-progress painted sketch (referenced by draft UUID in WorldImageStorage).
 * Can be placed back into any Easel to resume painting.
 */
public final class UnfinishedPaintingItem extends Item {
	private static final ResourceLocation ICON_FONT = EndlessPaintingsMod.id("icons");
	private static final String ICON_AUTHOR = "\uE003";
	private static final String ICON_CANVAS = "\uE004";
	private static final String ICON_PALETTE = "\uE006";
	private static final String ICON_ZONE = "\uE00E";

	public UnfinishedPaintingItem(Properties properties) {
		super(properties);
	}

	private static Component icon(String glyph) {
		return Component.literal(glyph).withStyle(Style.EMPTY.withFont(ICON_FONT).withColor(0xFFFFFF));
	}

	@Override
	public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltipComponents, TooltipFlag tooltipFlag) {
		PaintingData data = stack.get(ModDataComponents.PAINTING_DATA);
		TracingTemplateData template = stack.get(ModDataComponents.TRACING_TEMPLATE);

		if (data != null) {
			MutableComponent sizeLine = Component.empty()
					.append(icon(ICON_CANVAS))
					.append(Component.literal(" "))
					.append(Component.literal(
							data.widthBlocks() + "×" + data.heightBlocks()
									+ " (" + data.effectivePixelWidth() + "×" + data.effectivePixelHeight() + ")"
					).withStyle(Style.EMPTY.withColor(0xE8D8BE)));
			if (!data.authorName().isEmpty()) {
				sizeLine.append(Component.literal("  •  ").withStyle(Style.EMPTY.withColor(0x6B6056)))
						.append(icon(ICON_AUTHOR))
						.append(Component.literal(" "))
						.append(Component.literal(data.authorName()).withStyle(Style.EMPTY.withColor(0xC9B89E)));
			}
			tooltipComponents.add(sizeLine);
		}

		if (template != null) {
			tooltipComponents.add(Component.empty()
					.append(icon(ICON_ZONE))
					.append(Component.literal(" "))
					.append(Component.translatable("tooltip.endless_paintings.tracing_template_badge", template.palette().size())
							.withStyle(Style.EMPTY.withColor(0xF2D488)))
					.append(Component.literal(" "))
					.append(icon(ICON_PALETTE)));
		}

		tooltipComponents.add(Component.translatable("tooltip.endless_paintings.unfinished_hint")
				.withStyle(Style.EMPTY.withColor(0x9A8E80).withItalic(true)));
	}
}
