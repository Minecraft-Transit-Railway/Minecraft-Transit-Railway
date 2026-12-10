package org.mtr.mod.resource;

import org.junit.jupiter.api.Test;
import org.mtr.core.serializer.JsonReader;
import org.mtr.core.tool.Utilities;
import org.mtr.libraries.it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import org.mtr.libraries.it.unimi.dsi.fastutil.objects.ObjectArraySet;
import org.mtr.mapping.holder.Box;

import java.io.IOException;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

final class ObjModelRegionsTest {

	@Test
	void preservesOpeningsAndIgnoresVerticalFaces() throws IOException {
		final ObjModelRegions regions = load(
				"o Roof Panels",
				"g left",
				"v 0 3 0", "v 1 3 0", "v 1 3 2", "v 0 3 2",
				"f 1 2 3", "f 1 3 4",
				"g right",
				"v 2 3 0", "v 3 3 0", "v 3 3 2", "v 2 3 2",
				"f -4 -3 -2 -1",
				"g wall",
				"v 1 2 0", "v 1 2 2",
				"f 2 3 10 9"
		);

		final List<ObjModelRegions.Region> cover = regions.getRegions("Roof Panels", false);
		assertEquals(2, cover.size());
		assertEquals(1, cover.get(0).maxX);
		assertEquals(2, cover.get(1).minX);
		assertEquals(3, cover.get(1).y);
		assertEquals(1, regions.getRegions("left", false).size());
		assertTrue(regions.getRegions("wall", false).isEmpty());
		assertTrue(regions.getRegions("missing", true).isEmpty());
	}

	@Test
	void floorsKeepFlatDecksAtTheirOwnHeightsAndWeatherCoverFollowsSlopes() throws IOException {
		final ObjModelRegions regions = load(
				"g decks",
				"v 0 1 0", "v 2 1 0", "v 2 1 2", "v 0 1 2",
				"v 0 2 0", "v 2 2 0", "v 2 2 2", "v 0 2 2",
				"f 1 2 3 4", "f 8 7 6 5",
				"g slope",
				"v 0 3 0", "v 2 4 0", "v 2 4 2", "v 0 3 2",
				"f 9 10 11 12"
		);

		final List<ObjModelRegions.Region> floors = regions.getRegions("decks", true);
		assertEquals(2, floors.size());
		assertEquals(1, floors.get(0).y);
		assertEquals(2, floors.get(1).y);
		assertTrue(regions.getRegions("slope", true).isEmpty());
		final List<ObjModelRegions.Region> cover = regions.getRegions("slope", false);
		assertTrue(cover.size() > 1);
		assertEquals(3, cover.get(0).y);
		assertEquals(4, cover.get(cover.size() - 1).y);
	}

	@Test
	void routesObjPartsToTheConfiguredRegionCollection() throws IOException {
		final ObjModelRegions regions = load(
				"g mesh",
				"v 0 1 0", "v 2 1 0", "v 2 1 2", "v 0 1 2",
				"f 1 2 3 4"
		);
		final ObjectArraySet<Box> floors = new ObjectArraySet<>();
		final ObjectArraySet<Box> weatherCovers = new ObjectArraySet<>();

		writePart("FLOOR", regions, floors, weatherCovers);
		assertEquals(1, floors.size());
		assertTrue(weatherCovers.isEmpty());

		writePart("WEATHER_COVER", regions, floors, weatherCovers);
		assertEquals(1, floors.size());
		assertEquals(1, weatherCovers.size());

		writePart("NORMAL", regions, floors, weatherCovers);
		assertEquals(1, floors.size());
		assertEquals(1, weatherCovers.size());
	}

	private static void writePart(String type, ObjModelRegions regions, ObjectArraySet<Box> floors, ObjectArraySet<Box> weatherCovers) {
		final String propertiesJson = "{\"parts\":[{\"type\":\"" + type + "\",\"names\":[\"mesh\"],\"positionDefinitions\":[\"origin\"]}]}";
		final String positionsJson = "{\"positionDefinitions\":[{\"name\":\"origin\",\"positions\":[{\"x\":0,\"y\":0,\"z\":0}]}]}";
		final ModelProperties properties = new ModelProperties(new JsonReader(Utilities.parseJson(propertiesJson)));
		final PositionDefinitions positions = new PositionDefinitions(new JsonReader(Utilities.parseJson(positionsJson)));
		properties.iterateParts(part -> part.writeCache(Collections.emptyMap(), positions, regions, floors, weatherCovers, new Object2ObjectOpenHashMap<>(), new Object2ObjectOpenHashMap<>(), properties.getModelYOffset()));
	}

	@Test
	void placesAnAsymmetricRegionWithObjOffsetsAndFlips() throws IOException {
		final ObjModelRegions.Region region = load(
				"g floor",
				"v 1 2 3", "v 3 2 3", "v 3 2 5", "v 1 2 5",
				"f 1 2 3 4"
		).getRegions("floor", true).get(0);

		final Box normal = region.toBox(16, 8, 32, false, 0.25);
		assertEquals(-4, normal.getMinXMapped());
		assertEquals(-2, normal.getMaxXMapped());
		assertEquals(1.75, normal.getMaxYMapped());
		assertEquals(-3, normal.getMinZMapped());
		assertEquals(-1, normal.getMaxZMapped());

		final Box flipped = region.toBox(-16, 8, 32, true, 0.25);
		assertEquals(0, flipped.getMinXMapped(), 0);
		assertEquals(2, flipped.getMaxXMapped());
		assertEquals(1.75, flipped.getMaxYMapped());
		assertEquals(1, flipped.getMinZMapped());
		assertEquals(3, flipped.getMaxZMapped());
	}

	private static ObjModelRegions load(String... lines) throws IOException {
		return new ObjModelRegions(String.join("\n", lines));
	}
}
