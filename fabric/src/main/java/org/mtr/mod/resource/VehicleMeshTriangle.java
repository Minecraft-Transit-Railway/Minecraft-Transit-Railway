package org.mtr.mod.resource;

import org.mtr.core.tool.Utilities;
import org.mtr.mapping.holder.Vector3d;

import javax.annotation.Nullable;

public final class VehicleMeshTriangle {

	private static final double EPSILON = 1E-9;
	public final Vector3d a;
	public final Vector3d b;
	public final Vector3d c;
	public final double minX, maxX, minY, maxY, minZ, maxZ;
	private final double ax, ay, az, ux, uy, uz, vx, vy, vz;
	private final double normalX, normalY, normalZ;

	public VehicleMeshTriangle(Vector3d a, Vector3d b, Vector3d c) {
		this.a = a;
		this.b = b;
		this.c = c;
		ax = a.getXMapped();
		ay = a.getYMapped();
		az = a.getZMapped();
		ux = b.getXMapped() - ax;
		uy = b.getYMapped() - ay;
		uz = b.getZMapped() - az;
		vx = c.getXMapped() - ax;
		vy = c.getYMapped() - ay;
		vz = c.getZMapped() - az;
		normalX = uy * vz - uz * vy;
		normalY = uz * vx - ux * vz;
		normalZ = ux * vy - uy * vx;
		minX = Math.min(ax, Math.min(b.getXMapped(), c.getXMapped()));
		maxX = Math.max(ax, Math.max(b.getXMapped(), c.getXMapped()));
		minY = Math.min(ay, Math.min(b.getYMapped(), c.getYMapped()));
		maxY = Math.max(ay, Math.max(b.getYMapped(), c.getYMapped()));
		minZ = Math.min(az, Math.min(b.getZMapped(), c.getZMapped()));
		maxZ = Math.max(az, Math.max(b.getZMapped(), c.getZMapped()));
	}

	boolean hasFloorProjection() {
		return Math.abs(normalY) > EPSILON;
	}

	public double heightAt(double x, double z) {
		if (!hasFloorProjection() || x < minX - EPSILON || x > maxX + EPSILON || z < minZ - EPSILON || z > maxZ + EPSILON) {
			return Double.NaN;
		}
		final double u = ((z - az) * vx - (x - ax) * vz) / normalY;
		final double v = (uz * (x - ax) - ux * (z - az)) / normalY;
		return isInside(u, v) ? ay + u * uy + v * vy : Double.NaN;
	}

	@Nullable
	public double[] floorInterval(double fromX, double fromZ, double toX, double toZ, double y, double maxStep) {
		if (!hasFloorProjection() || Math.max(fromX, toX) < minX || Math.min(fromX, toX) > maxX
				|| Math.max(fromZ, toZ) < minZ || Math.min(fromZ, toZ) > maxZ || y + maxStep < minY || y - maxStep > maxY) {
			return null;
		}
		final double fromU = ((fromZ - az) * vx - (fromX - ax) * vz) / normalY;
		final double fromV = (uz * (fromX - ax) - ux * (fromZ - az)) / normalY;
		final double toU = ((toZ - az) * vx - (toX - ax) * vz) / normalY;
		final double toV = (uz * (toX - ax) - ux * (toZ - az)) / normalY;
		final double fromY = ay + fromU * uy + fromV * vy;
		final double toY = ay + toU * uy + toV * vy;
		final double[] interval = {0, 1};
		return clipInterval(interval, fromU, toU)
				&& clipInterval(interval, fromV, toV)
				&& clipInterval(interval, 1 - fromU - fromV, 1 - toU - toV)
				&& clipInterval(interval, fromY - y + maxStep, toY - y + maxStep)
				&& clipInterval(interval, y + maxStep - fromY, y + maxStep - toY) ? interval : null;
	}

	/** Clips a parameter interval to where the linear function between from and to is nonnegative. */
	public static boolean clipInterval(double[] interval, double from, double to) {
		if (from < -EPSILON) {
			if (to < -EPSILON) {
				return false;
			}
			interval[0] = Math.max(interval[0], from / (from - to));
		} else if (to < -EPSILON) {
			interval[1] = Math.min(interval[1], from / (from - to));
		}
		return interval[0] <= interval[1];
	}

	/**
	 * Intersects a ray in car-local coordinates. Both sides of each face can block rain.
	 */
	public boolean intersectsRay(Vector3d origin, Vector3d direction) {
		final double dx = direction.getXMapped();
		final double dy = direction.getYMapped();
		final double dz = direction.getZMapped();
		if (pointsAway(origin.getXMapped(), dx, minX, maxX) || pointsAway(origin.getYMapped(), dy, minY, maxY) || pointsAway(origin.getZMapped(), dz, minZ, maxZ)) {
			return false;
		}
		final double px = dy * vz - dz * vy;
		final double py = dz * vx - dx * vz;
		final double pz = dx * vy - dy * vx;
		final double determinant = ux * px + uy * py + uz * pz;
		if (Math.abs(determinant) <= EPSILON) {
			return false;
		}
		final double tx = origin.getXMapped() - ax;
		final double ty = origin.getYMapped() - ay;
		final double tz = origin.getZMapped() - az;
		final double qx = ty * uz - tz * uy;
		final double qy = tz * ux - tx * uz;
		final double qz = tx * uy - ty * ux;
		return isInside((tx * px + ty * py + tz * pz) / determinant, (dx * qx + dy * qy + dz * qz) / determinant)
				&& (vx * qx + vy * qy + vz * qz) / determinant >= -EPSILON;
	}

	@Nullable
	public Vector3d closestFloorEdge(double x, double y, double z, double maxStep) {
		if (!hasFloorProjection() || y + maxStep < minY || y - maxStep > maxY) {
			return null;
		}
		final Vector3d ab = closestOnEdge(a, b, x, y, z, maxStep);
		final Vector3d bc = closestOnEdge(b, c, x, y, z, maxStep);
		final Vector3d ca = closestOnEdge(c, a, x, y, z, maxStep);
		final Vector3d nearest = squaredDistance(ab, x, z) <= squaredDistance(bc, x, z) ? ab : bc;
		return squaredDistance(nearest, x, z) <= squaredDistance(ca, x, z) ? nearest : ca;
	}

	@Nullable
	private static Vector3d closestOnEdge(Vector3d from, Vector3d to, double x, double y, double z, double maxStep) {
		final double dx = to.getXMapped() - from.getXMapped();
		final double dy = to.getYMapped() - from.getYMapped();
		final double dz = to.getZMapped() - from.getZMapped();
		final double relativeY = y - from.getYMapped();
		final double min;
		final double max;
		if (Math.abs(dy) <= EPSILON) {
			if (Math.abs(relativeY) > maxStep) {
				return null;
			}
			min = 0;
			max = 1;
		} else {
			final double t1 = (relativeY - maxStep) / dy;
			final double t2 = (relativeY + maxStep) / dy;
			min = Math.max(0, Math.min(t1, t2));
			max = Math.min(1, Math.max(t1, t2));
			if (min > max) {
				return null;
			}
		}
		final double fraction = Utilities.clamp(((x - from.getXMapped()) * dx + (z - from.getZMapped()) * dz) / (dx * dx + dz * dz), min, max);
		return new Vector3d(from.getXMapped() + dx * fraction, from.getYMapped() + dy * fraction, from.getZMapped() + dz * fraction);
	}

	private static boolean pointsAway(double origin, double direction, double min, double max) {
		return origin < min - EPSILON && direction <= 0 || origin > max + EPSILON && direction >= 0;
	}

	private static boolean isInside(double u, double v) {
		return u >= -EPSILON && v >= -EPSILON && u + v <= 1 + EPSILON;
	}

	public static double squaredDistance(@Nullable Vector3d point, double x, double z) {
		if (point == null) {
			return Double.POSITIVE_INFINITY;
		}
		final double dx = point.getXMapped() - x;
		final double dz = point.getZMapped() - z;
		return dx * dx + dz * dz;
	}
}
