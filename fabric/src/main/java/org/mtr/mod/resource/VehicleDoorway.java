package org.mtr.mod.resource;

import org.mtr.libraries.it.unimi.dsi.fastutil.objects.ObjectImmutableList;
import org.mtr.libraries.it.unimi.dsi.fastutil.objects.ObjectDoubleImmutablePair;
import org.mtr.mapping.holder.Box;

import java.util.Collections;
import java.util.List;

public final class VehicleDoorway {

	// The bounds identify the doorway for door animation and the existing platform search.
	public final Box bounds;
	public final ObjectImmutableList<VehicleMeshTriangle> triangles;
	public final ObjectDoubleImmutablePair<VehicleDoorway> open = new ObjectDoubleImmutablePair<>(this, 0);

	public VehicleDoorway(Box bounds) {
		this.bounds = bounds;
		triangles = new ObjectImmutableList<>(Collections.emptyList());
	}

	public VehicleDoorway(List<VehicleMeshTriangle> triangles) {
		this.triangles = new ObjectImmutableList<>(triangles);
		double minX = Double.POSITIVE_INFINITY, minY = Double.POSITIVE_INFINITY, minZ = Double.POSITIVE_INFINITY;
		double maxX = Double.NEGATIVE_INFINITY, maxY = Double.NEGATIVE_INFINITY, maxZ = Double.NEGATIVE_INFINITY;
		for (final VehicleMeshTriangle triangle : triangles) {
			minX = Math.min(minX, triangle.minX);
			minY = Math.min(minY, triangle.minY);
			minZ = Math.min(minZ, triangle.minZ);
			maxX = Math.max(maxX, triangle.maxX);
			maxY = Math.max(maxY, triangle.maxY);
			maxZ = Math.max(maxZ, triangle.maxZ);
		}
		bounds = new Box(minX, minY, minZ, maxX, maxY, maxZ);
	}

	public boolean overlapsFloor(double minX, double maxX, double y, double verticalMargin, double minZ, double maxZ) {
		return minX <= bounds.getMaxXMapped() && maxX >= bounds.getMinXMapped()
				&& y - verticalMargin <= bounds.getMaxYMapped() && y + verticalMargin >= bounds.getMinYMapped()
				&& minZ <= bounds.getMaxZMapped() && maxZ >= bounds.getMinZMapped();
	}
}
