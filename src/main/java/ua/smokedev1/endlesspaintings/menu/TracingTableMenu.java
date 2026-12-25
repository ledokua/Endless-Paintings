package ua.smokedev1.endlesspaintings.menu;

import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import ua.smokedev1.endlesspaintings.registry.ModBlocks;
import ua.smokedev1.endlesspaintings.registry.ModItems;
import ua.smokedev1.endlesspaintings.registry.ModMenus;

/**
 * Tracing Table Menu:
 * - Slot 0: Blank Canvas (consumed 1 per created Paint-by-Numbers template)
 * - Slot 1: Optional Artist's Palette (read for "Use My Palette" or written with extracted colors)
 * - Slot 2: Output (Paint-by-Numbers Unfinished Painting)
 */
public final class TracingTableMenu extends AbstractContainerMenu {
	public static final int SLOT_CANVAS = 0;
	public static final int SLOT_PALETTE = 1;
	public static final int SLOT_OUTPUT = 2;
	private static final int INV_START = 3;
	private static final int INV_END = 30;
	private static final int HOTBAR_START = 30;
	private static final int HOTBAR_END = 39;

	private final ContainerLevelAccess access;
	private final SimpleContainer container = new SimpleContainer(3);

	public TracingTableMenu(int containerId, Inventory playerInventory) {
		this(containerId, playerInventory, ContainerLevelAccess.NULL);
	}

	public TracingTableMenu(int containerId, Inventory playerInventory, ContainerLevelAccess access) {
		super(ModMenus.TRACING_TABLE, containerId);
		this.access = access;

		// Slot 0: Blank Canvas
		this.addSlot(new Slot(container, SLOT_CANVAS, 124, 100) {
			@Override
			public boolean mayPlace(ItemStack stack) {
				return stack.is(ModItems.BLANK_CANVAS);
			}
		});

		// Slot 1: Optional Artist's Palette
		this.addSlot(new Slot(container, SLOT_PALETTE, 146, 100) {
			@Override
			public boolean mayPlace(ItemStack stack) {
				return stack.is(ModItems.ARTIST_PALETTE);
			}

			@Override
			public int getMaxStackSize() {
				return 1;
			}
		});

		// Slot 2: Output (Paint-by-Numbers Unfinished Painting)
		this.addSlot(new Slot(container, SLOT_OUTPUT, 218, 100) {
			@Override
			public boolean mayPlace(ItemStack stack) {
				return false;
			}
		});

		// Player inventory (3x9), centered in 248px-wide GUI (matches tracing_table.png)
		int invX = 43;
		int invY = 140;
		for (int row = 0; row < 3; row++) {
			for (int col = 0; col < 9; col++) {
				this.addSlot(new Slot(playerInventory, col + row * 9 + 9, invX + col * 18, invY + row * 18));
			}
		}
		// Player hotbar (1x9)
		for (int col = 0; col < 9; col++) {
			this.addSlot(new Slot(playerInventory, col, invX + col * 18, invY + 58));
		}
	}

	public Container getTableContainer() {
		return container;
	}

	public boolean hasBlankCanvas() {
		ItemStack s = container.getItem(SLOT_CANVAS);
		return s.is(ModItems.BLANK_CANVAS) && s.getCount() >= 1;
	}

	public boolean isOutputEmpty() {
		return container.getItem(SLOT_OUTPUT).isEmpty();
	}

	public ItemStack getPaletteStack() {
		return container.getItem(SLOT_PALETTE);
	}

	@Override
	public boolean stillValid(Player player) {
		return stillValid(this.access, player, ModBlocks.TRACING_TABLE);
	}

	@Override
	public void removed(Player player) {
		super.removed(player);
		this.access.execute((level, pos) -> this.clearContainer(player, this.container));
	}

	@Override
	public ItemStack quickMoveStack(Player player, int index) {
		Slot slot = this.slots.get(index);
		if (slot == null || !slot.hasItem()) {
			return ItemStack.EMPTY;
		}
		ItemStack stack = slot.getItem();
		ItemStack copy = stack.copy();

		if (index < INV_START) {
			if (!this.moveItemStackTo(stack, INV_START, HOTBAR_END, true)) {
				return ItemStack.EMPTY;
			}
		} else {
			if (this.slots.get(SLOT_CANVAS).mayPlace(stack)) {
				if (!this.moveItemStackTo(stack, SLOT_CANVAS, SLOT_CANVAS + 1, false)) {
					return ItemStack.EMPTY;
				}
			} else if (this.slots.get(SLOT_PALETTE).mayPlace(stack)) {
				if (!this.moveItemStackTo(stack, SLOT_PALETTE, SLOT_PALETTE + 1, false)) {
					return ItemStack.EMPTY;
				}
			} else if (index < INV_END) {
				if (!this.moveItemStackTo(stack, HOTBAR_START, HOTBAR_END, false)) {
					return ItemStack.EMPTY;
				}
			} else if (!this.moveItemStackTo(stack, INV_START, INV_END, false)) {
				return ItemStack.EMPTY;
			}
		}

		if (stack.isEmpty()) {
			slot.setByPlayer(ItemStack.EMPTY);
		} else {
			slot.setChanged();
		}
		if (stack.getCount() == copy.getCount()) {
			return ItemStack.EMPTY;
		}
		slot.onTake(player, stack);
		return copy;
	}
}
