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

	public PacketThrowPoints(PacketBufferReceiver packetBufferReceiver) {
		blockPos = BlockPos.fromLong(packetBufferReceiver.readLong());
	}

	public PacketThrowPoints(BlockPos blockPos) {
		this.blockPos = blockPos;
	}

	@Override
	public void write(PacketBufferSender packetBufferSender) {
		packetBufferSender.writeLong(blockPos.asLong());
	}

	@Override
	public void runServer(MinecraftServer minecraftServer, ServerPlayerEntity serverPlayerEntity) {
		// Only from within reach of the machine
		if (serverPlayerEntity.getPos().squaredDistanceTo(blockPos.getX() + 0.5, blockPos.getY(), blockPos.getZ() + 0.5) < 12 * 12) {
			BlockNode.throwPoints(new World(serverPlayerEntity.getServerWorld().data), blockPos, -1, new org.mtr.mapping.holder.PlayerEntity(serverPlayerEntity.data));
		}
	}
}
