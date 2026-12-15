package org.mtr.init;

import org.mtr.mapping.holder.ClientWorld;

public final class ClientWeather {

	// Keep the last fading frame even when the current tick is already dry.
	public static boolean hasPrecipitation(ClientWorld world) {
		return world.data.getRainGradient(1) > 0 || world.data.getRainGradient(0) > 0;
	}

	private ClientWeather() {
	}
}
