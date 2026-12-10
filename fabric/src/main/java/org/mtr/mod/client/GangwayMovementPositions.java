package org.mtr.mod.client;

import org.mtr.core.tool.Utilities;
import org.mtr.mapping.holder.Box;
import org.mtr.mapping.holder.Vector3d;
import org.mtr.mod.render.PositionAndRotation;
import org.mtr.mod.render.RenderVehicleHelper;
import org.mtr.mod.resource.VehicleMeshTriangle;

import javax.annotation.Nullable;
import java.util.List;

public class GangwayMovementPositions {

	private double xMin;
	private double xMax;
	private double xMinClamped;
	private double xMaxClamped;
	private double y;
	private double z;
	private final PositionAndRotation positionAndRotation;
	private final boolean getMax;

	public GangwayMovementPositions(PositionAndRotation positionAndRotation, boolean getMax) {
		this.positionAndRotation = positionAndRotation;
		this.getMax = getMax;
	}

	public void check(Box box) {
		final double endZ = getMax ? box.getMaxZMapped() : box.getMinZMapped();
		if (getMax ? endZ > z : endZ < z) {
			setBounds(box.getMinXMapped(), box.getMaxXMapped(), box.getMaxYMapped(), endZ);
		}
	}

	public void checkMeshSpan(@Nullable Box span) {
		if (span == null) {
			return;
		}
		final double endZ = span.getMinZMapped();
		final double minX = span.getMinXMapped();
		final double maxX = span.getMaxXMapped();
		if ((getMax ? endZ > z : endZ < z) || endZ == z && maxX - minX > xMax - xMin) {
			setBounds(minX, maxX, span.getMaxYMapped(), endZ);
		}
	}

	@Nullable
	public static Box findMeshSpan(List<VehicleMeshTriangle> triangles, boolean getMax) {
		double xMin = 0;
		double xMax = 0;
		double height = 0;
		double z = 0;
		for (final VehicleMeshTriangle triangle : triangles) {
			final double endZ = getMax ? triangle.maxZ : triangle.minZ;
			if (getMax ? endZ < z : endZ > z) {
				continue;
			}
			double minX = Double.POSITIVE_INFINITY;
			double maxX = Double.NEGATIVE_INFINITY;
			double maxY = Double.NEGATIVE_INFINITY;
			for (final Vector3d vertex : new Vector3d[]{triangle.a, triangle.b, triangle.c}) {
				if (Math.abs(vertex.getZMapped() - endZ) <= 1E-8) {
					minX = Math.min(minX, vertex.getXMapped());
					maxX = Math.max(maxX, vertex.getXMapped());
					maxY = Math.max(maxY, vertex.getYMapped());
				}
			}
			if (maxX - minX > 2 * RenderVehicleHelper.HALF_PLAYER_WIDTH && (endZ != z || maxX - minX > xMax - xMin)) {
				xMin = minX;
				xMax = maxX;
				height = maxY;
				z = endZ;
			}
		}
		return xMax > xMin ? new Box(xMin, height, z, xMax, height, z) : null;
	}

	private void setBounds(double minX, double maxX, double height, double endZ) {
		xMin = minX;
		xMax = maxX;
		xMinClamped = xMin + RenderVehicleHelper.HALF_PLAYER_WIDTH;
		xMaxClamped = xMax - RenderVehicleHelper.HALF_PLAYER_WIDTH;
		y = height;
		z = endZ;
	}

	public boolean hasSpan() {
		return xMaxClamped > xMinClamped;
	}

	public Box getBox() {
		return new Box(xMin, y, z, xMax, y, z + (getMax ? 1 : -1) * RenderVehicleHelper.HALF_PLAYER_WIDTH);
	}

	public double getPercentageX(double x) {
		return (Utilities.clamp(x, xMinClamped, xMaxClamped) - xMinClamped) / (xMaxClamped - xMinClamped);
	}

	public double getPercentageZ(double z) {
		if (getMax) {
			return Utilities.clamp(z - this.z, 0, 1);
		} else {
			return Utilities.clamp(z - this.z, -1, 0) + 1;
		}
	}

	public double getX(double percentageX) {
		return (xMaxClamped - xMinClamped) * percentageX + xMinClamped;
	}

	public double getZ() {
		return z;
	}

	public Vector3d getMinWorldPosition() {
		return positionAndRotation.transformForwards(new Vector3d(xMinClamped, y, z), Vector3d::rotateX, Vector3d::rotateY, Vector3d::add);
	}

	public Vector3d getMaxWorldPosition() {
		return positionAndRotation.transformForwards(new Vector3d(xMaxClamped, y, z), Vector3d::rotateX, Vector3d::rotateY, Vector3d::add);
	}
}
