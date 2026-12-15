package org.mtr.mod.resource;

import org.junit.jupiter.api.Test;
import org.mtr.core.serializer.JsonReader;
import org.mtr.core.tool.Utilities;
import org.mtr.libraries.it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.mapping.holder.Box;

import static org.junit.jupiter.api.Assertions.*;

final class WeatherCoverResourceTest {

	@Test
	void readsNestedRoofAndFlippedPositionsWithoutBuildingRenderModels() {
		final VehicleModel model = new VehicleModel(
				json("{\"modelResource\":\"mtr:roof.bbmodel\"}"),
				json("{\"modelYOffset\":0.5,\"parts\":[{\"type\":\"WEATHER_COVER\",\"names\":[\"roof\"],\"positionDefinitions\":[\"car\"]}]}"),
				json("{\"positionDefinitions\":[{\"name\":\"car\",\"positions\":[{\"x\":16}],\"positionsFlipped\":[{\"x\":16}]}]}"),
				"test", identifier -> "{\"elements\":[{\"uuid\":\"a\",\"from\":[0,32,0],\"to\":[16,48,16]}],\"outliner\":[{\"name\":\"roof\",\"children\":[{\"name\":\"nested\",\"children\":[\"a\"]}]}]}"
		);
		final ObjectArrayList<Box> boxes = new ObjectArrayList<>();
		model.collectWeatherCover(boxes);
		assertEquals(2, boxes.size());
		assertEquals(3.5, boxes.get(0).getMaxYMapped());
		assertEquals(1, boxes.get(0).getMinXMapped());
		assertEquals(-2, boxes.get(1).getMinXMapped());
	}

	@Test
	void skipsModelFileWhenNoCoverIsDeclared() {
		final VehicleModel model = new VehicleModel(json("{\"modelResource\":\"mtr:roof.bbmodel\"}"), json("{}"), json("{}"), "test", identifier -> fail("Unexpected model load"));
		final ObjectArrayList<Box> boxes = new ObjectArrayList<>();
		model.collectWeatherCover(boxes);
		assertTrue(boxes.isEmpty());
	}

	private static JsonReader json(String value) {
		return new JsonReader(Utilities.parseJson(value));
	}
}
