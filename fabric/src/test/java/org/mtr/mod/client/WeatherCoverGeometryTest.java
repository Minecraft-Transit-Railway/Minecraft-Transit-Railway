package org.mtr.mod.client;

import org.junit.jupiter.api.Test;
import org.mtr.mapping.holder.Box;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

final class WeatherCoverGeometryTest {

	@Test
	void projectedColumnsMatchPointQueriesOnOverlappingAndSlopedBoxes() {
		final int size = 21;
		for (double yaw : new double[]{0, Math.PI / 2, Math.PI / 4, -1.1}) {
			for (double pitch : new double[]{0, 0.32, -0.26, Math.PI / 2}) {
				final WeatherCoverGeometry roof = new WeatherCoverGeometry(-12.5, 61.3, 3.75, yaw, pitch, Arrays.asList(
						new Box(-1.5, 2.5, -16, 1.5, 3, -3),
						new Box(-1, 3, -5, 1, 4.25, 1),
						new Box(-0.25, 3.75, 5, 1, 4, 8)
				));
				final int[] expected = new int[size * size];
				for (int i = 0; i < expected.length; i++) {
					expected[i] = (int) Math.ceil(roof.heightAt(-22 + i % size + 0.5, -7 + i / size + 0.5));
				}
				final int[] actual = new int[size * size];
				Arrays.fill(actual, Integer.MIN_VALUE);
				roof.writeHeights(actual, size, -22, -7);
				assertArrayEquals(expected, actual);
			}
		}
	}

	@Test
	void takesHighestSurfaceWithoutPlayerWidthOrHeadroom() {
		final WeatherCoverGeometry roof = new WeatherCoverGeometry(10, 64, -5, 0, 0, Arrays.asList(
				new Box(-1, 3, -1, 1, 3.25, 1),
				new Box(-2, 0.25, -1, 2, 0.5, 1)
		));
		assertEquals(67.25, roof.heightAt(10, -5));
		assertEquals(64.5, roof.heightAt(11.01, -5));
		assertEquals(Double.NEGATIVE_INFINITY, roof.heightAt(12.01, -5));
		assertEquals(Double.NEGATIVE_INFINITY, roof.heightAt(10, -3.99));
	}

	@Test
	void rejectsUncoveredCornersWithinRotatedBounds() {
		final WeatherCoverGeometry roof = new WeatherCoverGeometry(0, 0, 0, Math.PI / 4, 0, Collections.singletonList(new Box(-1, 2, -3, 1, 3, 3)));
		assertEquals(3, roof.heightAt(2, 2));
		assertEquals(Double.NEGATIVE_INFINITY, roof.heightAt(2, -2));
	}

	@Test
	void clipsVerticalRainAgainstPitchedTopAndEndFaces() {
		// cos(pitch) = 0.8, sin(pitch) = +/-0.6. Yaw maps the car's length to world X.
		for (int sign : new int[]{-1, 1}) {
			final WeatherCoverGeometry roof = new WeatherCoverGeometry(-20, 60, 10, Math.PI / 2, sign * Math.atan2(3, 4), Collections.singletonList(new Box(-1, 1, -2, 1, 2, 2)));
			assertEquals(62.5, roof.heightAt(-20, 10), 1E-8);
			assertEquals(62.4, roof.heightAt(-20 + sign * 0.7, 10), 1E-8);
			assertEquals(Double.NEGATIVE_INFINITY, roof.heightAt(-20 + sign * 1.01, 10));
			assertEquals(Double.NEGATIVE_INFINITY, roof.heightAt(-20, 11.01));
		}
	}

	@Test
	void handlesVerticalCarsWithoutDividingByZero() {
		final WeatherCoverGeometry roof = new WeatherCoverGeometry(0, 0, 0, 0, -Math.PI / 2, Collections.singletonList(new Box(-1, 1, -3, 1, 2, 2)));
		assertEquals(3, roof.heightAt(0, 1.5), 1E-8);
		assertEquals(Double.NEGATIVE_INFINITY, roof.heightAt(0, 0));
	}
}
