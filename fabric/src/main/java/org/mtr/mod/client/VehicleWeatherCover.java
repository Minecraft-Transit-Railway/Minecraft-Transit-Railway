package org.mtr.mod.client;

import org.mtr.libraries.it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.mapping.holder.Box;
import org.mtr.mapping.holder.Vector3d;
import org.mtr.mod.render.PositionAndRotation;
import org.mtr.mod.render.RenderVehicleHelper;

import java.util.Arrays;
import java.util.List;

public final class VehicleWeatherCover {

	// Vanilla draws up to ten columns each side of the camera.
	private static final int RADIUS = 10;
	private static final int SIZE = RADIUS * 2 + 1;
	private static final int[] heights = new int[SIZE * SIZE];
	private static final ObjectArrayList<WeatherCoverGeometry> roofs = new ObjectArrayList<>();
	private static int originX, originZ;
	private static boolean heightsReady;
	private static boolean playerCovered;

	public static void beginFrame(double cameraX, double cameraZ) {
		originX = (int) Math.floor(cameraX) - RADIUS;
		originZ = (int) Math.floor(cameraZ) - RADIUS;
		roofs.clear();
		heightsReady = false;
		playerCovered = false;
	}

	public static boolean isNearby(PositionAndRotation pose, Vector3d origin, double longestDimension) {
		final double radius = longestDimension + 2;
		final double x = pose.position.x + origin.getXMapped();
		final double z = pose.position.z + origin.getZMapped();
		return x >= originX - radius && x <= originX + SIZE + radius
				&& z >= originZ - radius && z <= originZ + SIZE + radius;
	}

	public static void addCar(PositionAndRotation pose, Vector3d origin, List<Box> boxes, Vector3d playerPosition) {
		if (boxes.isEmpty()) {
			return;
		}

		// Riding poses are relative to the rendering entity. Rain uses world coordinates.
		addRoof(new WeatherCoverGeometry(pose.position.x + origin.getXMapped(), pose.position.y + origin.getYMapped(), pose.position.z + origin.getZMapped(), pose.yaw, pose.pitch, boxes));
		if (!playerCovered) {
			for (final Box box : boxes) {
				if (RenderVehicleHelper.isBelowWeatherCover(box, playerPosition.getXMapped(), playerPosition.getYMapped(), playerPosition.getZMapped())) {
					playerCovered = true;
					break;
				}
			}
		}
	}

	static void addRoof(WeatherCoverGeometry roof) {
		roofs.add(roof);
		heightsReady = false;
	}

	public static boolean hasWeatherCoverAtPlayer() {
		return playerCovered;
	}

	public static boolean isRainParticleCovered(double x, double y, double z) {
		for (int i = 0; i < roofs.size(); i++) {
			if (roofs.get(i).heightAt(x, z) > y) {
				return true;
			}
		}
		return false;
	}

	public static int getRainBottomY(int x, int z, int vanillaY) {
		if (roofs.isEmpty()) {
			return vanillaY;
		}
		final int dx = x - originX;
		final int dz = z - originZ;
		if (dx < 0 || dx >= SIZE || dz < 0 || dz >= SIZE) {
			return vanillaY;
		}
		// Only rasterize on frames that actually render precipitation.
		if (!heightsReady) {
			Arrays.fill(heights, Integer.MIN_VALUE);
			for (final WeatherCoverGeometry roof : roofs) {
				roof.writeHeights(heights, SIZE, originX, originZ);
			}
			heightsReady = true;
		}
		return Math.max(vanillaY, heights[dz * SIZE + dx]);
	}

	private VehicleWeatherCover() {
	}
}
