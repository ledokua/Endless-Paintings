package ua.smokedev1.endlesspaintings.block;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;

import java.util.function.Consumer;

/**
 * Walnut & antique-brass museum nameplate plaque mounted directly below a hung painting
 * (using a 2-cell MAIN + EXTENSION pair on even-width paintings so 100% of the plaque is clickable)
 * or placed freely as a SINGLE block on any wall.
 */
public final class GalleryPlaqueBlock extends BaseEntityBlock {
	public enum Part implements StringRepresentable {
		SINGLE("single"),
		MAIN("main"),
		EXTENSION("extension");

		private final String id;

		Part(String id) {
			this.id = id;
		}

		@Override
		public String getSerializedName() {
			return id;
		}
	}

	public static final MapCodec<GalleryPlaqueBlock> CODEC = simpleCodec(GalleryPlaqueBlock::new);
	public static final DirectionProperty FACING = BlockStateProperties.HORIZONTAL_FACING;
	public static final EnumProperty<Part> PART = EnumProperty.create("part", Part.class);

	public static volatile Consumer<BlockPos> clientOpener = pos -> {};

	// SINGLE: centered within one block (y = 10..15.5)
	private static final VoxelShape SINGLE_NORTH = Block.box(2.5, 10.0, 14.2, 13.5, 15.5, 16.0);
	private static final VoxelShape SINGLE_SOUTH = Block.box(2.5, 10.0, 0.0, 13.5, 15.5, 1.8);
	private static final VoxelShape SINGLE_WEST = Block.box(14.2, 10.0, 2.5, 16.0, 15.5, 13.5);
	private static final VoxelShape SINGLE_EAST = Block.box(0.0, 10.0, 2.5, 1.8, 15.5, 13.5);

	// MAIN half (inside mainPos, seamlessly joining EXTENSION at facing.getCounterClockWise())
	private static final VoxelShape MAIN_NORTH = Block.box(0.0, 10.0, 14.2, 5.5, 15.5, 16.0);
	private static final VoxelShape MAIN_SOUTH = Block.box(10.5, 10.0, 0.0, 16.0, 15.5, 1.8);
	private static final VoxelShape MAIN_WEST = Block.box(14.2, 10.0, 10.5, 16.0, 15.5, 16.0);
	private static final VoxelShape MAIN_EAST = Block.box(0.0, 10.0, 0.0, 1.8, 15.5, 5.5);

	// EXTENSION half (inside mainPos.relative(facing.getCounterClockWise()))
	private static final VoxelShape EXT_NORTH = Block.box(10.5, 10.0, 14.2, 16.0, 15.5, 16.0);
	private static final VoxelShape EXT_SOUTH = Block.box(0.0, 10.0, 0.0, 5.5, 15.5, 1.8);
	private static final VoxelShape EXT_WEST = Block.box(14.2, 10.0, 0.0, 16.0, 15.5, 5.5);
	private static final VoxelShape EXT_EAST = Block.box(0.0, 10.0, 10.5, 1.8, 15.5, 16.0);

	public GalleryPlaqueBlock(Properties properties) {
		super(properties);
		this.registerDefaultState(this.stateDefinition.any()
				.setValue(FACING, Direction.NORTH)
				.setValue(PART, Part.SINGLE));
	}

	public static BlockPos extensionPos(BlockPos mainPos, Direction facing) {
		return mainPos.relative(facing.getCounterClockWise());
	}

	public static BlockPos resolveMainPos(BlockState state, BlockPos pos) {
		if (state.hasProperty(PART) && state.getValue(PART) == Part.EXTENSION && state.hasProperty(FACING)) {
			return pos.relative(state.getValue(FACING).getClockWise());
		}
		return pos;
	}

	@Override
	protected MapCodec<? extends BaseEntityBlock> codec() {
		return CODEC;
	}

	@Override
	protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
		builder.add(FACING, PART);
	}

	@Override
	public @Nullable BlockState getStateForPlacement(BlockPlaceContext context) {
		Direction face = context.getClickedFace();
		Direction facing = face.getAxis().isHorizontal() ? face : context.getHorizontalDirection().getOpposite();
		return this.defaultBlockState().setValue(FACING, facing).setValue(PART, Part.SINGLE);
	}

	@Override
	public void setPlacedBy(Level level, BlockPos pos, BlockState state, @Nullable LivingEntity placer, ItemStack stack) {
		super.setPlacedBy(level, pos, state, placer, stack);
		if (!level.isClientSide && placer instanceof Player player
				&& level.getBlockEntity(pos) instanceof GalleryPlaqueBlockEntity plaque) {
			plaque.setOwner(player.getUUID());
		}
	}

	@Override
	protected BlockState updateShape(BlockState state, Direction direction, BlockState neighborState, LevelAccessor level, BlockPos pos, BlockPos neighborPos) {
		Part part = state.getValue(PART);
		Direction facing = state.getValue(FACING);
		if (part == Part.MAIN && direction == facing.getCounterClockWise()) {
			if (!neighborState.is(this) || neighborState.getValue(PART) != Part.EXTENSION || neighborState.getValue(FACING) != facing) {
				return Blocks.AIR.defaultBlockState();
			}
		} else if (part == Part.EXTENSION && direction == facing.getClockWise()) {
			if (!neighborState.is(this) || neighborState.getValue(PART) != Part.MAIN || neighborState.getValue(FACING) != facing) {
				return Blocks.AIR.defaultBlockState();
			}
		}
		return super.updateShape(state, direction, neighborState, level, pos, neighborPos);
	}

	@Override
	public BlockState playerWillDestroy(Level level, BlockPos pos, BlockState state, Player player) {
		if (!level.isClientSide && state.getValue(PART) == Part.EXTENSION) {
			BlockPos mainPos = resolveMainPos(state, pos);
			BlockState mainState = level.getBlockState(mainPos);
			if (mainState.is(this) && mainState.getValue(PART) == Part.MAIN) {
				if (player.isCreative()) {
					level.setBlock(mainPos, Blocks.AIR.defaultBlockState(), Block.UPDATE_SUPPRESS_DROPS | Block.UPDATE_ALL);
				} else {
					level.destroyBlock(mainPos, true, player);
				}
			}
		}
		return super.playerWillDestroy(level, pos, state, player);
	}

	@Override
	protected RenderShape getRenderShape(BlockState state) {
		return state.getValue(PART) == Part.EXTENSION ? RenderShape.INVISIBLE : RenderShape.MODEL;
	}

	@Override
	protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
		Part part = state.getValue(PART);
		Direction facing = state.getValue(FACING);
		return switch (part) {
			case MAIN -> switch (facing) {
				case SOUTH -> MAIN_SOUTH;
				case WEST -> MAIN_WEST;
				case EAST -> MAIN_EAST;
				default -> MAIN_NORTH;
			};
			case EXTENSION -> switch (facing) {
				case SOUTH -> EXT_SOUTH;
				case WEST -> EXT_WEST;
				case EAST -> EXT_EAST;
				default -> EXT_NORTH;
			};
			default -> switch (facing) {
				case SOUTH -> SINGLE_SOUTH;
				case WEST -> SINGLE_WEST;
				case EAST -> SINGLE_EAST;
				default -> SINGLE_NORTH;
			};
		};
	}

	@Override
	protected BlockState rotate(BlockState state, Rotation rotation) {
		return state.setValue(FACING, rotation.rotate(state.getValue(FACING)));
	}

	@Override
	protected BlockState mirror(BlockState state, Mirror mirror) {
		return state.rotate(mirror.getRotation(state.getValue(FACING)));
	}

	@Override
	public @Nullable BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
		return state.getValue(PART) == Part.EXTENSION ? null : new GalleryPlaqueBlockEntity(pos, state);
	}

	@Override
	protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hitResult) {
		if (level.isClientSide) {
			clientOpener.accept(resolveMainPos(state, pos));
		}
		return InteractionResult.sidedSuccess(level.isClientSide);
	}
}
