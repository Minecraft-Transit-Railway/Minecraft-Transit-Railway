package org.mtr.mod.resource;

import org.mtr.libraries.it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import org.mtr.libraries.it.unimi.dsi.fastutil.objects.ObjectImmutableList;
import org.mtr.mapping.holder.Box;

import javax.annotation.Nullable;

public final class VehicleResourceCache {

	public final ObjectImmutableList<Box> floors;
	public final ObjectImmutableList<VehicleDoorway> doorways;
	public final ObjectImmutableList<Box> weatherCoverBoxes;
	public final ObjectImmutableList<VehicleMeshTriangle> meshFloors;
	public final ObjectImmutableList<VehicleMeshTriangle> meshWeatherCovers;
	public final double meshWeatherCoverRadius;
	@Nullable public final Box meshGangwayStart;
	@Nullable public final Box meshGangwayEnd;
	public final Object2ObjectOpenHashMap<PartCondition, OptimizedModelWrapper> optimizedModels;
	public final Object2ObjectOpenHashMap<PartCondition, OptimizedModelWrapper> optimizedModelsDoorsClosed;
	public final Object2ObjectOpenHashMap<PartCondition, OptimizedModelWrapper> optimizedModelsBogie1;
	public final Object2ObjectOpenHashMap<PartCondition, OptimizedModelWrapper> optimizedModelsBogie2;

	public VehicleResourceCache(
			ObjectImmutableList<Box> floors,
			ObjectImmutableList<VehicleDoorway> doorways,
			ObjectImmutableList<Box> weatherCoverBoxes,
			ObjectImmutableList<VehicleMeshTriangle> meshFloors, ObjectImmutableList<VehicleMeshTriangle> meshWeatherCovers, double meshWeatherCoverRadius,
			@Nullable Box meshGangwayStart, @Nullable Box meshGangwayEnd,
			Object2ObjectOpenHashMap<PartCondition, OptimizedModelWrapper> optimizedModels,
			Object2ObjectOpenHashMap<PartCondition, OptimizedModelWrapper> optimizedModelsDoorsClosed,
			Object2ObjectOpenHashMap<PartCondition, OptimizedModelWrapper> optimizedModelsBogie1,
			Object2ObjectOpenHashMap<PartCondition, OptimizedModelWrapper> optimizedModelsBogie2
	) {
		this.floors = floors;
		this.doorways = doorways;
		this.weatherCoverBoxes = weatherCoverBoxes;
		this.meshFloors = meshFloors;
		this.meshWeatherCovers = meshWeatherCovers;
		this.meshWeatherCoverRadius = meshWeatherCoverRadius;
		this.meshGangwayStart = meshGangwayStart;
		this.meshGangwayEnd = meshGangwayEnd;
		this.optimizedModels = optimizedModels;
		this.optimizedModelsDoorsClosed = optimizedModelsDoorsClosed;
		this.optimizedModelsBogie1 = optimizedModelsBogie1;
		this.optimizedModelsBogie2 = optimizedModelsBogie2;
	}
}
