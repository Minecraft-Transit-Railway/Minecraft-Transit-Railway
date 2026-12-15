package org.mtr.mod.client;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mtr.mapping.holder.Box;

import java.util.Collections;

import static org.junit.jupiter.api.Assertions.*;

final class VehicleWeatherCoverTest {

	@AfterEach
	void reset() {
		VehicleWeatherCover.beginFrame(0, 0);
	}

	@Test
	void clipsOnlyCoveredColumnsAndPreservesHigherTerrain() {
		VehicleWeatherCover.beginFrame(-0.1, 0);
		addRoof(-1, 65.2);
		addRoof(-1, 64);
		assertEquals(66, VehicleWeatherCover.getRainBottomY(-1, 0, 55));
		assertEquals(70, VehicleWeatherCover.getRainBottomY(-1, 0, 70));
		assertEquals(55, VehicleWeatherCover.getRainBottomY(0, 0, 55));
		assertEquals(55, VehicleWeatherCover.getRainBottomY(-1, 1, 55));
	}

	@Test
	void followsCarAcrossFramesAndClearsOnRemoval() {
		VehicleWeatherCover.beginFrame(-0.1, 0);
		addRoof(-11, 60);
		assertEquals(60, VehicleWeatherCover.getRainBottomY(-11, 0, -20));
		VehicleWeatherCover.beginFrame(-0.1, 0);
		addRoof(9, 61);
		assertEquals(-20, VehicleWeatherCover.getRainBottomY(-11, 0, -20));
		assertEquals(61, VehicleWeatherCover.getRainBottomY(9, 0, -20));
		VehicleWeatherCover.beginFrame(-0.1, 0);
		assertEquals(-20, VehicleWeatherCover.getRainBottomY(9, 0, -20));
	}

	@Test
	void checksParticleAtExactPositionBelowSurface() {
		VehicleWeatherCover.beginFrame(0, 0);
		addRoof(0, 3.1);
		assertTrue(VehicleWeatherCover.isRainParticleCovered(0.9, 3, 0.5));
		assertFalse(VehicleWeatherCover.isRainParticleCovered(1.01, 0, 0.5));
		assertFalse(VehicleWeatherCover.isRainParticleCovered(0.9, 3.1, 0.5));
	}

	private static void addRoof(int x, double y) {
		VehicleWeatherCover.addRoof(new WeatherCoverGeometry(x, y, 0, 0, 0, Collections.singletonList(new Box(0, -0.1, 0, 1, 0, 1))));
	}
}
