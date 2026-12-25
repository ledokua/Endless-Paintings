package ua.smokedev1.endlesspaintings.block;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;
import ua.smokedev1.endlesspaintings.menu.TracingTableMenu;

/**
 * Tracing Table ("Трафаретний стіл"): converts a local image into a Paint-by-Numbers template
 * on a Blank Canvas without consuming paint (paint is spent honestly later on the Easel).
 */
public final class TracingTableBlock extends HorizontalDirectionalBlock {
	public static final MapCodec<TracingTableBlock> CODEC = simpleCodec(TracingTableBlock::new);
	private static final Component TITLE = Component.translatable("container.endless_paintings.tracing_table");
	private static final VoxelShape SHAPE = Shapes.or(
			// Tabletop (matches CopyTableBlock height cleanly)
			Block.box(0.0, 12.0, 0.0, 16.0, 15.0, 16.0),
			// Under-table drawer/shelf apron
			Block.box(1.0, 3.0, 1.0, 15.0, 12.0, 15.0),
			// 4 corner legs
			Block.box(0.5, 0.0, 0.5, 3.5, 12.0, 3.5),
			Block.box(12.5, 0.0, 0.5, 15.5, 12.0, 3.5),
			Block.box(0.5, 0.0, 12.5, 3.5, 12.0, 15.5),
			Block.box(12.5, 0.0, 12.5, 15.5, 12.0, 15.5)
	);

	public TracingTableBlock(Properties properties) {
		super(properties);
		this.registerDefaultState(this.stateDefinition.any().setValue(FACING, Direction.NORTH));
	}

	@Override
	protected MapCodec<? extends HorizontalDirectionalBlock> codec() {
		return CODEC;
	}

	@Override
	protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
		builder.add(FACING);
	}

	@Override
	public @Nullable BlockState getStateForPlacement(BlockPlaceContext context) {
		return this.defaultBlockState().setValue(FACING, context.getHorizontalDirection().getOpposite());
	}

	@Override
	protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
		return SHAPE;
	}

	@Override
	protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hitResult) {
		if (!level.isClientSide) {
			player.openMenu(getMenuProvider(state, level, pos));
		}
		return InteractionResult.sidedSuccess(level.isClientSide);
	}

	@Override
	protected MenuProvider getMenuProvider(BlockState state, Level level, BlockPos pos) {
		return new SimpleMenuProvider(
				(syncId, inv, p) -> new TracingTableMenu(syncId, inv, ContainerLevelAccess.create(level, pos)),
				TITLE
		);
	}
}
