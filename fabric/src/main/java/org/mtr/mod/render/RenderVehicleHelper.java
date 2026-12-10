package org.mtr.mod.render;

import org.mtr.core.tool.Utilities;
import org.mtr.mapping.holder.*;
import org.mtr.mapping.mapper.GraphicsHolder;
import org.mtr.mod.Init;
import org.mtr.mod.Items;
import org.mtr.mod.block.BlockPSDAPGDoorBase;
import org.mtr.mod.block.PlatformHelper;
import org.mtr.mod.resource.VehicleMeshTriangle;

import java.util.List;

public class RenderVehicleHelper {

	public static final float HALF_PLAYER_WIDTH = 0.3F;
	private static final int CHECK_DOOR_RADIUS_XZ = 1;
	private static final int CHECK_DOOR_RADIUS_Y = 2;
	public static final double RIDE_STEP_THRESHOLD = 0.75;
	private static final double WEATHER_COVER_MIN_Y_OFFSET = 0.5;
	public static final double WEATHER_COVER_HEAD_Y_OFFSET = 1.5;

	/**
	 * @return whether the doorway is close to platform blocks, unlocked platform screen doors, or unlocked automatic platform gates
	 */
	public static boolean canOpenDoors(Box doorway, PositionAndRotation positionAndRotation, double doorValue) {
		final ClientWorld clientWorld = MinecraftClient.getInstance().getWorldMapped();
		if (clientWorld == null) {
			return false;
		}

		final Vector3d doorwayPosition1 = positionAndRotation.transformForwards(new Vector3d(doorway.getMinXMapped(), doorway.getMaxYMapped(), doorway.getMinZMapped()), Vector3d::rotateX, Vector3d::rotateY, Vector3d::add);
		final Vector3d doorwayPosition2 = positionAndRotation.transformForwards(new Vector3d(doorway.getMaxXMapped(), doorway.getMaxYMapped(), doorway.getMinZMapped()), Vector3d::rotateX, Vector3d::rotateY, Vector3d::add);
		final Vector3d doorwayPosition3 = positionAndRotation.transformForwards(new Vector3d(doorway.getMaxXMapped(), doorway.getMaxYMapped(), doorway.getMaxZMapped()), Vector3d::rotateX, Vector3d::rotateY, Vector3d::add);
		final Vector3d doorwayPosition4 = positionAndRotation.transformForwards(new Vector3d(doorway.getMinXMapped(), doorway.getMaxYMapped(), doorway.getMaxZMapped()), Vector3d::rotateX, Vector3d::rotateY, Vector3d::add);
		final double minX = Math.min(Math.min(doorwayPosition1.getXMapped(), doorwayPosition2.getXMapped()), Math.min(doorwayPosition3.getXMapped(), doorwayPosition4.getXMapped()));
		final double maxX = Math.max(Math.max(doorwayPosition1.getXMapped(), doorwayPosition2.getXMapped()), Math.max(doorwayPosition3.getXMapped(), doorwayPosition4.getXMapped()));
		final double minY = Math.min(Math.min(doorwayPosition1.getYMapped(), doorwayPosition2.getYMapped()), Math.min(doorwayPosition3.getYMapped(), doorwayPosition4.getYMapped()));
		final double maxY = Math.max(Math.max(doorwayPosition1.getYMapped(), doorwayPosition2.getYMapped()), Math.max(doorwayPosition3.getYMapped(), doorwayPosition4.getYMapped()));
		final double minZ = Math.min(Math.min(doorwayPosition1.getZMapped(), doorwayPosition2.getZMapped()), Math.min(doorwayPosition3.getZMapped(), doorwayPosition4.getZMapped()));
		final double maxZ = Math.max(Math.max(doorwayPosition1.getZMapped(), doorwayPosition2.getZMapped()), Math.max(doorwayPosition3.getZMapped(), doorwayPosition4.getZMapped()));
		boolean canOpenDoors = false;

		for (double checkX = minX - CHECK_DOOR_RADIUS_XZ; checkX <= maxX + CHECK_DOOR_RADIUS_XZ; checkX++) {
			for (double checkY = minY - CHECK_DOOR_RADIUS_Y; checkY <= maxY + CHECK_DOOR_RADIUS_Y; checkY++) {
				for (double checkZ = minZ - CHECK_DOOR_RADIUS_XZ; checkZ <= maxZ + CHECK_DOOR_RADIUS_XZ; checkZ++) {
					final BlockPos checkPos = Init.newBlockPos(checkX, checkY, checkZ);
					final BlockState blockState = clientWorld.getBlockState(checkPos);
					final Block block = blockState.getBlock();
					if (block.data instanceof PlatformHelper) {
						canOpenDoors = true;
					} else if (block.data instanceof BlockPSDAPGDoorBase && blockState.get(new Property<>(BlockPSDAPGDoorBase.UNLOCKED.data))) {
						canOpenDoors = true;
						final BlockEntity blockEntity = clientWorld.getBlockEntity(checkPos);
						if (blockEntity != null && blockEntity.data instanceof BlockPSDAPGDoorBase.BlockEntityBase) {
							((BlockPSDAPGDoorBase.BlockEntityBase) blockEntity.data).setDoorValue(doorValue);
						}
					}
				}
			}
		}

		return canOpenDoors;
	}

	public static void renderFloorOrDoorway(Box floorOrDoorway, int color, Vector3d playerPosition, PositionAndRotation positionAndRotation, boolean useOffset) {
		final ClientPlayerEntity clientPlayerEntity = MinecraftClient.getInstance().getPlayerMapped();
		if (clientPlayerEntity != null && clientPlayerEntity.isHolding(Items.BRUSH.get())) {
			final int newColor = boxContains(floorOrDoorway,
					playerPosition.getXMapped() - HALF_PLAYER_WIDTH,
					playerPosition.getYMapped(),
					playerPosition.getZMapped() - HALF_PLAYER_WIDTH
			) || boxContains(floorOrDoorway,
					playerPosition.getXMapped() + HALF_PLAYER_WIDTH,
					playerPosition.getYMapped(),
					playerPosition.getZMapped() - HALF_PLAYER_WIDTH
			) || boxContains(floorOrDoorway,
					playerPosition.getXMapped() + HALF_PLAYER_WIDTH,
					playerPosition.getYMapped(),
					playerPosition.getZMapped() + HALF_PLAYER_WIDTH
			) || boxContains(floorOrDoorway,
					playerPosition.getXMapped() - HALF_PLAYER_WIDTH,
					playerPosition.getYMapped(),
					playerPosition.getZMapped() + HALF_PLAYER_WIDTH
			) ? 0xFF00FF00 : color;
			renderBoxPlane(floorOrDoorway, floorOrDoorway.getMaxYMapped(), newColor, positionAndRotation, useOffset);
		}
	}

	public static void renderWeatherCover(Box weatherCoverBox, Vector3d playerPosition, PositionAndRotation positionAndRotation, boolean useOffset) {
		final ClientPlayerEntity clientPlayerEntity = MinecraftClient.getInstance().getPlayerMapped();
		if (clientPlayerEntity != null && clientPlayerEntity.isHolding(Items.BRUSH.get())) {
			final int color = isBelowWeatherCover(weatherCoverBox, playerPosition.getXMapped(), playerPosition.getYMapped(), playerPosition.getZMapped()) ? 0xFF00FF00 : 0xFF00FFFF;
			renderBoxPlane(weatherCoverBox, weatherCoverBox.getMinYMapped(), color, positionAndRotation, useOffset);
		}
	}

	public static boolean boxContains(Box box, double x, double y, double z) {
		return Utilities.isBetween(
				x,
				box.getMinXMapped(),
				box.getMaxXMapped()
		) && Utilities.isBetween(
				y,
				box.getMinYMapped(),
				box.getMaxYMapped(),
				RIDE_STEP_THRESHOLD
		) && Utilities.isBetween(
				z,
				box.getMinZMapped(),
				box.getMaxZMapped()
		);
	}

	public static boolean isBelowWeatherCover(Box weatherCoverBox, double playerX, double playerY, double playerZ) {
		return playerX + HALF_PLAYER_WIDTH >= weatherCoverBox.getMinXMapped()
				&& playerX - HALF_PLAYER_WIDTH <= weatherCoverBox.getMaxXMapped()
				&& playerZ + HALF_PLAYER_WIDTH >= weatherCoverBox.getMinZMapped()
				&& playerZ - HALF_PLAYER_WIDTH <= weatherCoverBox.getMaxZMapped()
				&& weatherCoverBox.getMinYMapped() >= playerY + WEATHER_COVER_MIN_Y_OFFSET
				&& weatherCoverBox.getMaxYMapped() >= playerY + WEATHER_COVER_HEAD_Y_OFFSET;
	}

	public static void renderMeshRegions(List<VehicleMeshTriangle> triangles, PositionAndRotation positionAndRotation, boolean useOffset, int color) {
		final ClientPlayerEntity player = MinecraftClient.getInstance().getPlayerMapped();
		if (triangles.isEmpty() || player == null || !player.isHolding(Items.BRUSH.get())) {
			return;
		}
		MainRenderer.scheduleRender(QueuedRenderLayer.LINES, (graphicsHolder, offset) -> {
			final Vector3d renderOffset = useOffset ? offset : Vector3d.getZeroMapped();
			for (final VehicleMeshTriangle triangle : triangles) {
				final Vector3d a = positionAndRotation.transformForwards(triangle.a, Vector3d::rotateX, Vector3d::rotateY, Vector3d::add);
				final Vector3d b = positionAndRotation.transformForwards(triangle.b, Vector3d::rotateX, Vector3d::rotateY, Vector3d::add);
				final Vector3d c = positionAndRotation.transformForwards(triangle.c, Vector3d::rotateX, Vector3d::rotateY, Vector3d::add);
				drawLine(graphicsHolder, a, b, renderOffset, color);
				drawLine(graphicsHolder, b, c, renderOffset, color);
				drawLine(graphicsHolder, c, a, renderOffset, color);
			}
		});
	}

	private static void renderBoxPlane(Box box, double y, int color, PositionAndRotation positionAndRotation, boolean useOffset) {
		final Vector3d corner1 = positionAndRotation.transformForwards(new Vector3d(box.getMinXMapped(), y, box.getMinZMapped()), Vector3d::rotateX, Vector3d::rotateY, Vector3d::add);
		final Vector3d corner2 = positionAndRotation.transformForwards(new Vector3d(box.getMaxXMapped(), y, box.getMinZMapped()), Vector3d::rotateX, Vector3d::rotateY, Vector3d::add);
		final Vector3d corner3 = positionAndRotation.transformForwards(new Vector3d(box.getMaxXMapped(), y, box.getMaxZMapped()), Vector3d::rotateX, Vector3d::rotateY, Vector3d::add);
		final Vector3d corner4 = positionAndRotation.transformForwards(new Vector3d(box.getMinXMapped(), y, box.getMaxZMapped()), Vector3d::rotateX, Vector3d::rotateY, Vector3d::add);
		final Vector3d zeroVector = Vector3d.getZeroMapped();
		MainRenderer.scheduleRender(QueuedRenderLayer.LINES, (graphicsHolder, offset) -> {
			drawLine(graphicsHolder, corner1, corner2, useOffset ? offset : zeroVector, color);
			drawLine(graphicsHolder, corner2, corner3, useOffset ? offset : zeroVector, color);
			drawLine(graphicsHolder, corner3, corner4, useOffset ? offset : zeroVector, color);
			drawLine(graphicsHolder, corner4, corner1, useOffset ? offset : zeroVector, color);
		});
	}

	private static void drawLine(GraphicsHolder graphicsHolder, Vector3d corner1, Vector3d corner2, Vector3d offset, int color) {
		graphicsHolder.drawLineInWorld(
				(float) (corner1.getXMapped() - offset.getXMapped()), (float) (corner1.getYMapped() - offset.getYMapped()), (float) (corner1.getZMapped() - offset.getZMapped()),
				(float) (corner2.getXMapped() - offset.getXMapped()), (float) (corner2.getYMapped() - offset.getYMapped()), (float) (corner2.getZMapped() - offset.getZMapped()),
				color
		);
	}
}
