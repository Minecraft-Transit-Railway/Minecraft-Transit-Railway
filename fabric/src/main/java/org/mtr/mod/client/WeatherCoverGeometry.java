package org.mtr.mod.client;

import org.mtr.mapping.holder.Box;

import java.util.List;

/** One car's roof at its current pose. All query coordinates and returned heights are in world space. */
final class WeatherCoverGeometry {

	private final double x, y, z;
	private final double cosYaw, sinYaw, cosPitch, sinPitch;
	private final List<Box> boxes;
	private double minX = Double.NEGATIVE_INFINITY, maxX = Double.POSITIVE_INFINITY;
	private double minZ = Double.NEGATIVE_INFINITY, maxZ = Double.POSITIVE_INFINITY;
	private static final double EPSILON = 1E-9;

	WeatherCoverGeometry(double x, double y, double z, double yaw, double pitch, List<Box> boxes) {
		this.x = x;
		this.y = y;
		this.z = z;
		this.boxes = boxes;
		cosYaw = Math.cos(yaw);
		sinYaw = Math.sin(yaw);
		cosPitch = Math.cos(pitch);
		sinPitch = Math.sin(pitch);
	}

	// Project each box separately so even long diagonal cars only touch nearby columns.
	void writeHeights(int[] heights, int size, int originX, int originZ) {
		// Reuse these projections to cheaply reject splash particles outside the car.
		minX = minZ = Double.POSITIVE_INFINITY;
		maxX = maxZ = Double.NEGATIVE_INFINITY;
		for (final Box box : boxes) {
			final double centerX = (box.getMinXMapped() + box.getMaxXMapped()) / 2;
			final double centerZ = ((box.getMinZMapped() + box.getMaxZMapped()) * cosPitch - (box.getMinYMapped() + box.getMaxYMapped()) * sinPitch) / 2;
			final double halfX = (box.getMaxXMapped() - box.getMinXMapped()) / 2;
			final double halfZ = ((box.getMaxZMapped() - box.getMinZMapped()) * Math.abs(cosPitch) + (box.getMaxYMapped() - box.getMinYMapped()) * Math.abs(sinPitch)) / 2;
			final double worldX = x + centerX * cosYaw + centerZ * sinYaw;
			final double worldZ = z + centerZ * cosYaw - centerX * sinYaw;
			final double extentX = halfX * Math.abs(cosYaw) + halfZ * Math.abs(sinYaw);
			final double extentZ = halfZ * Math.abs(cosYaw) + halfX * Math.abs(sinYaw);
			minX = Math.min(minX, worldX - extentX - EPSILON);
			maxX = Math.max(maxX, worldX + extentX + EPSILON);
			minZ = Math.min(minZ, worldZ - extentZ - EPSILON);
			maxZ = Math.max(maxZ, worldZ + extentZ + EPSILON);
			final int startX = Math.max(0, (int) Math.ceil(worldX - extentX - EPSILON - originX - 0.5));
			final int endX = Math.min(size - 1, (int) Math.floor(worldX + extentX + EPSILON - originX - 0.5));
			final int startZ = Math.max(0, (int) Math.ceil(worldZ - extentZ - EPSILON - originZ - 0.5));
			final int endZ = Math.min(size - 1, (int) Math.floor(worldZ + extentZ + EPSILON - originZ - 0.5));
			if (startX > endX || startZ > endZ) {
				continue;
			}
			// On level axis-aligned track the projection is the exact footprint.
			if (sinPitch == 0 && cosPitch == 1 && (Math.abs(sinYaw) < 1E-15 || Math.abs(cosYaw) < 1E-15)) {
				final int top = (int) Math.ceil(y + box.getMaxYMapped());
				for (int row = startZ; row <= endZ; row++) {
					final int end = row * size + endX;
					for (int index = row * size + startX; index <= end; index++) {
						heights[index] = Math.max(heights[index], top);
					}
				}
				continue;
			}
			for (int row = startZ; row <= endZ; row++) {
				final double dz = originZ + row + 0.5 - z;
				for (int column = startX; column <= endX; column++) {
					final double dx = originX + column + 0.5 - x;
					final double top = heightAt(box, dx * cosYaw - dz * sinYaw, dz * cosYaw + dx * sinYaw);
					final int index = row * size + column;
					heights[index] = Math.max(heights[index], (int) Math.ceil(y + top));
				}
			}
		}
	}

	double heightAt(double worldX, double worldZ) {
		if (worldX < minX || worldX > maxX || worldZ < minZ || worldZ > maxZ) {
			return Double.NEGATIVE_INFINITY;
		}
		final double localX = (worldX - x) * cosYaw - (worldZ - z) * sinYaw;
		final double unyawedZ = (worldZ - z) * cosYaw + (worldX - x) * sinYaw;
		double highest = Double.NEGATIVE_INFINITY;
		for (int i = 0; i < boxes.size(); i++) {
			highest = Math.max(highest, heightAt(boxes.get(i), localX, unyawedZ));
		}
		return y + highest;
	}

	private double heightAt(Box box, double localX, double unyawedZ) {
		if (localX < box.getMinXMapped() - EPSILON || localX > box.getMaxXMapped() + EPSILON) {
			return Double.NEGATIVE_INFINITY;
		}
		if (Math.abs(sinPitch) < EPSILON) {
			return unyawedZ >= box.getMinZMapped() - EPSILON && unyawedZ <= box.getMaxZMapped() + EPSILON ? box.getMaxYMapped() : Double.NEGATIVE_INFINITY;
		}

		// Intersect the vertical ray with the car-local Y and Z intervals.
		final double z1 = (box.getMinZMapped() - unyawedZ * cosPitch) / sinPitch;
		final double z2 = (box.getMaxZMapped() - unyawedZ * cosPitch) / sinPitch;
		if (Math.abs(cosPitch) < EPSILON) {
			final double localY = -unyawedZ * sinPitch;
			return localY >= box.getMinYMapped() - EPSILON && localY <= box.getMaxYMapped() + EPSILON ? Math.max(z1, z2) : Double.NEGATIVE_INFINITY;
		}
		final double y1 = (box.getMinYMapped() + unyawedZ * sinPitch) / cosPitch;
		final double y2 = (box.getMaxYMapped() + unyawedZ * sinPitch) / cosPitch;
		final double top = Math.min(Math.max(y1, y2), Math.max(z1, z2));
		return top + EPSILON >= Math.max(Math.min(y1, y2), Math.min(z1, z2)) ? top : Double.NEGATIVE_INFINITY;
	}
}
