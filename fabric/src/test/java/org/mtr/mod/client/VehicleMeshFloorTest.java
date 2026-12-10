package org.mtr.mod.client;

import org.junit.jupiter.api.Test;
import org.mtr.libraries.it.unimi.dsi.fastutil.objects.ObjectBooleanImmutablePair;
import org.mtr.mapping.holder.Box;
import org.mtr.mapping.holder.Vector3d;
import org.mtr.mod.resource.VehicleMeshTriangle;
import org.mtr.mod.resource.VehicleDoorway;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

final class VehicleMeshFloorTest {

	@Test
	void stopsAtAnOpeningAndAllowsCrossingAJoinedRamp() {
		final VehicleMeshTriangle ramp1 = new VehicleMeshTriangle(new Vector3d(0, 0, 0), new Vector3d(1, .4, 0), new Vector3d(0, 0, 1));
		final VehicleMeshTriangle ramp2 = new VehicleMeshTriangle(new Vector3d(1, .4, 0), new Vector3d(1, .4, 1), new Vector3d(0, 0, 1));
		final List<VehicleMeshTriangle> ramp = Arrays.asList(ramp1, ramp2);
		assertEquals(1, VehicleRidingMovement.reachableFraction(Collections.emptyList(), ramp, Collections.emptyList(), .2, .08, .5, .9, .5), 1E-8);

		final VehicleMeshTriangle acrossGap = new VehicleMeshTriangle(new Vector3d(1.01, .4, 0), new Vector3d(2, .4, 0), new Vector3d(1.01, .4, 1));
		assertEquals(.8 / 1.2, VehicleRidingMovement.reachableFraction(Collections.emptyList(), Arrays.asList(ramp1, ramp2, acrossGap), Collections.emptyList(), .2, .08, .5, 1.4, .5), 1E-8);

		final Box doorway = new Box(1, .4, 0, 2, .4, 1);
		assertEquals(1, VehicleRidingMovement.reachableFraction(Collections.singletonList(new ObjectBooleanImmutablePair<>(doorway, false)), ramp, Collections.emptyList(), .2, .08, .5, 1.4, .5), 1E-8);
	}
	@Test
	void openMeshDoorwayLetsRidersLeaveTheFloorThroughItsActualFootprint() {
		final VehicleMeshTriangle floor = new VehicleMeshTriangle(new Vector3d(0, 0, 0), new Vector3d(1, 0, 0), new Vector3d(1, 0, 1));
		final VehicleMeshTriangle threshold = new VehicleMeshTriangle(new Vector3d(1, 0, 0), new Vector3d(1.5, 0, .3), new Vector3d(1, 0, .6));
		final List<VehicleMeshTriangle> floors = Collections.singletonList(floor);
		final List<VehicleDoorway> openDoorways = Collections.singletonList(new VehicleDoorway(Collections.singletonList(threshold)));
		assertEquals(.25, VehicleRidingMovement.reachableFraction(Collections.emptyList(), floors, Collections.emptyList(), .8, 0, .3, 1.6, .3), 1E-8);
		assertEquals(1, VehicleRidingMovement.reachableFraction(Collections.emptyList(), floors, openDoorways, .8, 0, .3, 1.6, .3), 1E-8);
		assertEquals(.25, VehicleRidingMovement.reachableFraction(Collections.emptyList(), floors, openDoorways, .8, 0, .7, 1.6, .7), 1E-8);
	}
}
