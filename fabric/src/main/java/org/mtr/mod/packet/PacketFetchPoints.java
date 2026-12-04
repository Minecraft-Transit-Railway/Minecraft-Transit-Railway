package org.mtr.mod.packet;

import org.mtr.core.operation.PointsRequest;
import org.mtr.core.operation.PointsResponse;
import org.mtr.core.serializer.JsonReader;
import org.mtr.core.serializer.SerializedDataBase;
import org.mtr.core.servlet.OperationProcessor;
import org.mtr.core.tool.Utilities;
import org.mtr.mapping.tool.PacketBufferReceiver;
import org.mtr.mod.InitClient;
import org.mtr.mod.client.MinecraftClientData;

import javax.annotation.Nonnull;

/**
 * Client asks for the points near the camera; the reply updates the points the client draws.
 */
public final class PacketFetchPoints extends PacketRequestResponseBase {

	public PacketFetchPoints(PacketBufferReceiver packetBufferReceiver) {
		super(packetBufferReceiver);
	}

	public PacketFetchPoints(PointsRequest pointsRequest) {
		super(Utilities.getJsonObjectFromData(pointsRequest).toString());
	}

	private PacketFetchPoints(String content) {
		super(content);
	}

	@Override
	protected void runClientInbound(JsonReader jsonReader) {
		MinecraftClientData.getInstance().pointsManager.applyFromServer(new PointsResponse(jsonReader).getStates(), System.currentTimeMillis());
	}

	@Override
	protected PacketRequestResponseBase getInstance(String content) {
		return new PacketFetchPoints(content);
	}

	@Override
	protected SerializedDataBase getDataInstance(JsonReader jsonReader) {
		return new PointsRequest(jsonReader);
	}

	@Nonnull
	@Override
	protected String getKey() {
		return OperationProcessor.POINTS;
	}

	@Override
	protected ResponseType responseType() {
		return ResponseType.PLAYER;
	}
}
