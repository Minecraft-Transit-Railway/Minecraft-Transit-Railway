package org.mtr.mod.resource;

import org.junit.jupiter.api.Test;
import org.mtr.core.serializer.JsonReader;
import org.mtr.core.tool.Utilities;
import org.mtr.libraries.it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import org.mtr.libraries.it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.mapping.holder.Vector3d;
import org.mtr.mapping.holder.Identifier;

import java.io.IOException;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

final class ObjModelRegionsTest {

	private static final Vector3d UP = new Vector3d(0, 1, 0);

	@Test
	void detectsSubPixelOpeningAndPreservesConcaveCorners() throws IOException {
		final ObjModelRegions regions = load(
				"o Roof Panels",
				"g left",
				"v 0 3 0", "v 1 3 0", "v 1 3 2", "v 0 3 2",
				"f 1 2 3", "f 1 3 4",
				"g right",
				"v 1.01 3 0", "v 3 3 0", "v 3 3 2", "v 1.01 3 2",
				"f -4 -3 -2 -1",
				"o L-shaped panel",
				"g concave",
				"v 0 2 0", "v 3 2 0", "v 3 2 1", "v 1 2 1", "v 1 2 3", "v 0 2 3",
				"f 9 10 11 12 13 14"
		);
		final List<VehicleMeshTriangle> cover = place(regions, "Roof Panels");
		assertTrue(hitsRoof(cover, -.999, 1.5, -1));
		assertFalse(hitsRoof(cover, -1.005, 1.5, -1));
		assertTrue(hitsRoof(cover, -1.011, 1.5, -1));
		assertFalse(hitsRoof(cover, -.999, 3.01, -1));
		assertEquals(2, place(regions, "left").size());
		assertTrue(place(regions, "missing").isEmpty());

		final List<VehicleMeshTriangle> concave = place(regions, "concave");
		assertTrue(hitsRoof(concave, -.5, 1.5, -2));
		assertFalse(hitsRoof(concave, -1.01, 1.5, -2));
	}

	@Test
	void samplesContinuousSlopesAndRejectsPointsOutsideTheirEdges() throws IOException {
		final VehicleMeshTriangle slope = place(load(
				"g slope", "v 0 1 0", "v 2 3 0", "v 0 1 2", "f 1 2 3"
		), "slope").get(0);

		assertEquals(1.2, slope.heightAt(-.2, -1.2), 1E-8);
		assertEquals(1.21, slope.heightAt(-.21, -1.2), 1E-8);
		assertTrue(Double.isNaN(slope.heightAt(-.502, -1.5)));
		assertTrue(slope.intersectsRay(new Vector3d(-.45, 0, -.1), UP));
		assertFalse(slope.intersectsRay(new Vector3d(-.45, 0, -.1), new Vector3d(0, 1, 1)));
		final Vector3d edge = slope.closestFloorEdge(-1.4, 2, -1.4, .75);
		assertNotNull(edge);
		assertEquals(-1, edge.getXMapped(), 1E-8);
		assertEquals(2, edge.getYMapped(), 1E-8);
		assertEquals(-1, edge.getZMapped(), 1E-8);
	}

	@Test
	void routesJsonPartsAndSkipsVerticalSurfacesForFloors() throws IOException {
		final ObjModelRegions regions = load(
				"g mesh",
				"v 0 1 0", "v 2 2 0", "v 2 2 2", "v 0 1 2", "f 1 2 3 4",
				"v 0 0 0", "v 0 0 2", "f 1 4 6 5"
		);
		final ObjectArrayList<VehicleMeshTriangle> floors = new ObjectArrayList<>();
		final ObjectArrayList<VehicleMeshTriangle> weatherCovers = new ObjectArrayList<>();
		final ObjectArrayList<VehicleDoorway> doorways = new ObjectArrayList<>();
		writePart("mesh", "FLOOR", regions, floors, weatherCovers, doorways);
		assertEquals(2, floors.size());
		assertTrue(weatherCovers.isEmpty());
		writePart("mesh", "WEATHER_COVER", regions, floors, weatherCovers, doorways);
		assertEquals(2, floors.size());
		assertEquals(4, weatherCovers.size());
		writePart("mesh", "NORMAL", regions, floors, weatherCovers, doorways);
		assertEquals(2, floors.size());
		assertEquals(4, weatherCovers.size());
		assertTrue(doorways.isEmpty());
		writePart("mesh", "DOORWAY", regions, floors, weatherCovers, doorways);
		assertEquals(1, doorways.size());
		assertEquals(2, doorways.get(0).triangles.size());
		assertEquals(-2, doorways.get(0).bounds.getMinXMapped());
		assertEquals(0, doorways.get(0).bounds.getMaxXMapped(), 0);
		assertEquals(1.5, doorways.get(0).triangles.stream().mapToDouble(triangle -> triangle.heightAt(-1, -1)).filter(Double::isFinite).findFirst().orElseThrow(AssertionError::new), 1E-8);
		assertEquals(2, floors.size());
		assertEquals(4, weatherCovers.size());
	}

	@Test
	void readsMqoAndMqozObjectsThroughTheSameRegionLoader() throws IOException {
		final String mqo = String.join("\n",
				"Metasequoia Document", "Format Text Ver 1.1",
				"Object \"threshold mesh\" {",
				"  vertex 3 {", "    0 100 0", "    200 200 0", "    0 100 200", "  }",
				"  face 1 {", "    3 V(0 1 2)", "  }", "}"
		);
		final ByteArrayOutputStream buffer = new ByteArrayOutputStream();
		try (final ZipOutputStream zip = new ZipOutputStream(buffer)) {
			zip.putNextEntry(new ZipEntry("train.mqo"));
			zip.write(mqo.getBytes(StandardCharsets.UTF_8));
			zip.closeEntry();
		}
		final ResourceProvider zipResource = new ResourceProvider() {
			@Override
			public String get(Identifier identifier) {
				throw new AssertionError("MQOZ must be loaded as bytes");
			}

			@Override
			public byte[] getBytes(Identifier identifier) {
				return buffer.toByteArray();
			}
		};
		final ObjModelRegions plain = ModelResourceLoader.loadModelSource("test:train.mqo", id -> mqo).loadRegions();
		final ObjModelRegions zipped = ModelResourceLoader.loadModelSource("test:train.mqoz", zipResource).loadRegions();
		for (final ObjModelRegions regions : new ObjModelRegions[]{plain, zipped}) {
			assertNotNull(regions);
			final List<VehicleMeshTriangle> triangles = place(regions, "threshold mesh");
			assertEquals(1, triangles.size());
			assertEquals(1.25, triangles.get(0).heightAt(-.5, -.5), 1E-8);
			final ObjectArrayList<VehicleMeshTriangle> floors = new ObjectArrayList<>();
			final ObjectArrayList<VehicleMeshTriangle> weather = new ObjectArrayList<>();
			final ObjectArrayList<VehicleDoorway> doorways = new ObjectArrayList<>();
			writePart("threshold mesh", "FLOOR", regions, floors, weather, doorways);
			writePart("threshold mesh", "DOORWAY", regions, floors, weather, doorways);
			writePart("threshold mesh", "WEATHER_COVER", regions, floors, weather, doorways);
			assertEquals(1, floors.size());
			assertEquals(1, doorways.get(0).triangles.size());
			assertEquals(1, weather.size());
		}
	}

	@Test
	void placesAnAsymmetricRegionWithObjOffsetsAndFlips() throws IOException {
		final ObjModelRegions.Triangle source = load(
				"g floor", "v 1 2 3", "v 3 2 3", "v 1 2 5", "f 1 2 3"
		).getTriangles("floor").get(0);

		final VehicleMeshTriangle normal = source.place(16, 8, 32, false, .25);
		assertEquals(-4, normal.minX);
		assertEquals(-2, normal.maxX);
		assertEquals(1.75, normal.heightAt(-2.1, -1.1), 1E-8);
		assertEquals(-3, normal.minZ);
		assertEquals(-1, normal.maxZ);

		final VehicleMeshTriangle flipped = source.place(-16, 8, 32, true, .25);
		assertEquals(0, flipped.minX, 0);
		assertEquals(2, flipped.maxX);
		assertEquals(1.75, flipped.heightAt(.1, 1.1), 1E-8);
		assertEquals(1, flipped.minZ);
		assertEquals(3, flipped.maxZ);
	}

	private static boolean hitsRoof(List<VehicleMeshTriangle> triangles, double x, double y, double z) {
		return triangles.stream().anyMatch(triangle -> triangle.intersectsRay(new Vector3d(x, y, z), UP));
	}

	private static List<VehicleMeshTriangle> place(ObjModelRegions regions, String name) {
		return regions.getTriangles(name).stream().map(triangle -> triangle.place(0, 0, 0, false, 0)).collect(Collectors.toList());
	}

	private static void writePart(String name, String type, ObjModelRegions regions, ObjectArrayList<VehicleMeshTriangle> floors, ObjectArrayList<VehicleMeshTriangle> weatherCovers, ObjectArrayList<VehicleDoorway> doorways) {
		final String propertiesJson = "{\"parts\":[{\"type\":\"" + type + "\",\"names\":[\"" + name + "\"],\"positionDefinitions\":[\"origin\"]}]}";
		final String positionsJson = "{\"positionDefinitions\":[{\"name\":\"origin\",\"positions\":[{\"x\":0,\"y\":0,\"z\":0}]}]}";
		final ModelProperties properties = new ModelProperties(new JsonReader(Utilities.parseJson(propertiesJson)));
		final PositionDefinitions positions = new PositionDefinitions(new JsonReader(Utilities.parseJson(positionsJson)));
		properties.iterateParts(part -> part.writeCache(Collections.emptyMap(), positions, regions, floors, weatherCovers, doorways, new Object2ObjectOpenHashMap<>(), new Object2ObjectOpenHashMap<>(), properties.getModelYOffset()));
	}

	private static ObjModelRegions load(String... lines) throws IOException {
		return new ObjModelRegions(String.join("\n", lines));
	}
}
