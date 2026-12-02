package org.mtr.mod.packet;

import org.mtr.mapping.holder.BlockPos;
import org.mtr.mapping.holder.MinecraftServer;
import org.mtr.mapping.holder.ServerPlayerEntity;
import org.mtr.mapping.holder.World;
import org.mtr.mapping.registry.PacketHandler;
import org.mtr.mapping.tool.PacketBufferReceiver;
import org.mtr.mapping.tool.PacketBufferSender;
import org.mtr.mod.block.BlockNode;

/**
 * A player right-clicked a point machine: throw the points at that node to the next route.
 */
public final class PacketThrowPoints extends PacketHandler {

	private final BlockPos blockPos;
	/**
	 * Direction of the set of points at the node, so only that set is thrown when a node has more than one.
	 */
	private final String angle;

	public PacketThrowPoints(PacketBufferReceiver packetBufferReceiver) {
		blockPos = BlockPos.fromLong(packetBufferReceiver.readLong());
		angle = packetBufferReceiver.readString();
	}

	public PacketThrowPoints(BlockPos blockPos, String angle) {
		this.blockPos = blockPos;
		this.angle = angle;
	}

	@Override
	public void write(PacketBufferSender packetBufferSender) {
		packetBufferSender.writeLong(blockPos.asLong());
		packetBufferSender.writeString(angle);
	}

	@Override
	public void runServer(MinecraftServer minecraftServer, ServerPlayerEntity serverPlayerEntity) {
		// Only from within reach of the machine
		if (serverPlayerEntity.getPos().squaredDistanceTo(blockPos.getX() + 0.5, blockPos.getY(), blockPos.getZ() + 0.5) < 12 * 12) {
			BlockNode.throwPoints(new World(serverPlayerEntity.getServerWorld().data), blockPos, -1, angle, new org.mtr.mapping.holder.PlayerEntity(serverPlayerEntity.data));
		}
	}
}
