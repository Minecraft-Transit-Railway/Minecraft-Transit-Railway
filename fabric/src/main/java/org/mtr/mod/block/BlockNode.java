package org.mtr.mod.block;

import org.mtr.core.data.Rail;
import org.mtr.core.data.TransportMode;
import org.mtr.core.operation.ThrowPoints;
import org.mtr.core.servlet.OperationProcessor;
import org.mtr.libraries.it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import org.mtr.core.tool.Angle;
import org.mtr.libraries.it.unimi.dsi.fastutil.objects.ObjectObjectImmutablePair;
import org.mtr.mapping.holder.*;
import org.mtr.mapping.mapper.DirectionHelper;
import org.mtr.mapping.mapper.TextHelper;
import org.mtr.mapping.tool.HolderBase;
import org.mtr.mod.Init;
import org.mtr.mod.Items;
import org.mtr.mod.client.MinecraftClientData;
import org.mtr.mod.generated.lang.TranslationProvider;
import org.mtr.mod.packet.ClientPacketHelper;
import org.mtr.mod.packet.PacketDeleteData;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.List;

public class BlockNode extends BlockWaterloggable implements DirectionHelper, Waterloggable {

	private static final LongOpenHashSet POWERED_NODES = new LongOpenHashSet();

	public final TransportMode transportMode;

	public static final BooleanProperty FACING = BooleanProperty.of("facing");
	public static final BooleanProperty IS_22_5 = BooleanProperty.of("is_22_5");
	public static final BooleanProperty IS_45 = BooleanProperty.of("is_45");
	public static final BooleanProperty IS_CONNECTED = BooleanProperty.of("is_connected");

	// Allows for ghost rails to use the correct HitResult
	private static final double SHAPE_PADDING = 0.1;

	public BlockNode(TransportMode transportMode) {
		super(org.mtr.mod.Blocks.createDefaultBlockSettings(true).nonOpaque());
		this.transportMode = transportMode;
	}

	@Nonnull
	@Override
	public ActionResult onUse2(BlockState blockState, World world, BlockPos blockPos, PlayerEntity playerEntity, Hand hand, BlockHitResult hit) {
		if (playerEntity.getMainHandStack().isEmpty() && hand == Hand.MAIN_HAND) {
			// An empty hand throws the points at this node; the result is shown above the hotbar
			if (!world.isClient()) {
				throwPoints(world, blockPos, -1, playerEntity);
			}
			return ActionResult.SUCCESS;
		} else if (world.isClient() && playerEntity.isHolding(Items.BRUSH.get())) {
			final ObjectObjectImmutablePair<Rail, BlockPos> railAndBlockPos = MinecraftClientData.getInstance().getFacingRailAndBlockPos(false);
			if (railAndBlockPos == null) {
				return ActionResult.FAIL;
			} else {
				ClientPacketHelper.openRailShapeModifierScreen(railAndBlockPos.left().getHexId());
				return ActionResult.SUCCESS;
			}
		} else {
			return ActionResult.FAIL;
		}
	}

	/**
	 * Redstone sets the points at this node: powered for the reverse position, unpowered for normal.
	 * Only a change in power does anything, so a node next to nothing never overrides the trains.
	 */
	@Override
	public void neighborUpdate2(BlockState state, World world, BlockPos pos, Block sourceBlock, BlockPos sourcePos, boolean notify) {
		if (!world.isClient()) {
			final boolean powered = isPowered(world, pos);
			if (POWERED_NODES.contains(pos.asLong()) != powered) {
				throwPoints(world, pos, powered ? 1 : 0, null);
			}
			if (powered) {
				POWERED_NODES.add(pos.asLong());
			} else {
				POWERED_NODES.remove(pos.asLong());
			}
		}
	}

	private static boolean isPowered(World world, BlockPos pos) {
		for (final Direction direction : Direction.values()) {
			if (world.isEmittingRedstonePower(pos.offset(direction), direction)) {
				return true;
			}
		}
		return false;
	}

	public static void throwPoints(World world, BlockPos pos, int exit, @Nullable PlayerEntity playerEntity) {
		throwPoints(world, pos, exit, "", playerEntity);
	}

	/**
	 * @param angle the direction of one set of points at this node, or empty to throw every set at the node
	 */
	public static void throwPoints(World world, BlockPos pos, int exit, String angle, @Nullable PlayerEntity playerEntity) {
		Init.sendMessageC2S(OperationProcessor.THROW_POINTS, world.getServer(), world, new ThrowPoints(Init.blockPosToPosition(pos), exit, angle), playerEntity == null ? null : throwPoints -> {
			switch (throwPoints.getResult()) {
				case ThrowPoints.RESULT_SET_NORMAL:
					playerEntity.sendMessage(TranslationProvider.GUI_MTR_POINTS_SET_NORMAL.getText(), true);
					break;
				case ThrowPoints.RESULT_SET_REVERSE:
					if (throwPoints.getExitCount() > 2) {
						playerEntity.sendMessage(TranslationProvider.GUI_MTR_POINTS_SET_ROUTE.getText(throwPoints.getResultExit() + 1, throwPoints.getExitCount()), true);
					} else {
						playerEntity.sendMessage(TranslationProvider.GUI_MTR_POINTS_SET_REVERSE.getText(), true);
					}
					break;
				case ThrowPoints.RESULT_LOCKED:
					playerEntity.sendMessage(TranslationProvider.GUI_MTR_POINTS_LOCKED.getText(), true);
					break;
				default:
					playerEntity.sendMessage(TranslationProvider.GUI_MTR_POINTS_NO_POINTS.getText(), true);
					break;
			}
		}, ThrowPoints.class);
	}

	@Nonnull
	@Override
	public BlockState getPlacementState2(ItemPlacementContext itemPlacementContext) {
		return getStateWithAngle(super.getPlacementState2(itemPlacementContext), itemPlacementContext.getPlayerYaw());
	}

	@Override
	public void onBreak2(World world, BlockPos pos, BlockState state, PlayerEntity player) {
		super.onBreak2(world, pos, state, player);
		if (!world.isClient()) {
			PacketDeleteData.sendDirectlyToServerRailNodePosition(ServerWorld.cast(world), Init.blockPosToPosition(pos));
		}
	}

	@Nonnull
	@Override
	public final VoxelShape getOutlineShape2(BlockState blockState, BlockView world, BlockPos pos, ShapeContext context) {
		return Block.createCuboidShape(SHAPE_PADDING, getShapeY1(), SHAPE_PADDING, 16 - SHAPE_PADDING, getShapeY2(blockState), 16 - SHAPE_PADDING);
	}

	@Nonnull
	@Override
	public VoxelShape getCollisionShape2(BlockState state, BlockView world, BlockPos pos, ShapeContext context) {
		return VoxelShapes.empty();
	}

	@Override
	public void addBlockProperties(List<HolderBase<?>> properties) {
		super.addBlockProperties(properties);
		properties.add(FACING);
		properties.add(IS_22_5);
		properties.add(IS_45);
		properties.add(IS_CONNECTED);
	}

	double getShapeY1() {
		return SHAPE_PADDING;
	}

	double getShapeY2(BlockState blockState) {
		return IBlock.getStatePropertySafe(blockState, IS_CONNECTED) ? 1 : 16 - SHAPE_PADDING;
	}

	public static void resetRailNode(ServerWorld serverWorld, BlockPos blockPos) {
		final BlockState state = serverWorld.getBlockState(blockPos);
		if (state.getBlock().data instanceof BlockNode) {
			serverWorld.setBlockState(blockPos, state.with(new Property<>(BlockNode.IS_CONNECTED.data), false));
		}
	}

	public static float getAngle(BlockState state) {
		return (IBlock.getStatePropertySafe(state, BlockNode.FACING) ? 0 : 90) + (IBlock.getStatePropertySafe(state, BlockNode.IS_22_5) ? 22.5F : 0) + (IBlock.getStatePropertySafe(state, BlockNode.IS_45) ? 45 : 0);
	}

	public static BlockState getStateWithAngle(BlockState state, float angle) {
		final boolean continuousMovement = state.getBlock().data instanceof BlockContinuousMovementNode;
		return getStateWithAngle(state, Angle.getQuadrant(angle, !continuousMovement), continuousMovement);
	}

	private static BlockState getStateWithAngle(BlockState state, int quadrant, boolean continuousMovement) {
		return state.with(new Property<>(FACING.data), continuousMovement ? quadrant % 4 >= 2 : quadrant % 8 >= 4)
				.with(new Property<>(IS_45.data), continuousMovement ? quadrant % 2 == 1 : quadrant % 4 >= 2)
				.with(new Property<>(IS_22_5.data), !continuousMovement && quadrant % 2 == 1)
				.with(new Property<>(IS_CONNECTED.data), false);
	}

	public static class BlockContinuousMovementNode extends BlockNode {

		public final boolean upper;
		public final boolean isStation;

		public BlockContinuousMovementNode(boolean upper, boolean isStation) {
			super(TransportMode.CABLE_CAR);
			this.upper = upper;
			this.isStation = isStation;
		}

		@Nonnull
		@Override
		public BlockState getPlacementState2(ItemPlacementContext itemPlacementContext) {
			return getStateWithAngle(super.getPlacementState2(itemPlacementContext), itemPlacementContext.getPlayerYaw());
		}

		@Override
		public void addTooltips(ItemStack stack, @Nullable BlockView world, List<MutableText> tooltip, TooltipContext options) {
			final String[] strings = (isStation ? TranslationProvider.TOOLTIP_MTR_CABLE_CAR_NODE_STATION : TranslationProvider.TOOLTIP_MTR_CABLE_CAR_NODE).getString().split("\n");
			for (final String string : strings) {
				tooltip.add(TextHelper.literal(string).formatted(TextFormatting.GRAY));
			}
		}

		@Override
		double getShapeY1() {
			return upper ? 8 : SHAPE_PADDING;
		}

		@Override
		double getShapeY2(BlockState blockState) {
			return upper ? 16 - SHAPE_PADDING : 8;
		}
	}
}
