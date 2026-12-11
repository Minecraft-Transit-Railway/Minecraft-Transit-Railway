package org.mtr.packet;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import org.mtr.libraries.it.unimi.dsi.fastutil.longs.Long2ObjectAVLTreeMap;

import java.util.function.Consumer;

public final class PacketBufferReceiver {

	private int receivedCount;
	private int readIndex;
	private final int count;
	private final ByteBuf[] byteBufArray;
	private final Consumer<PacketBufferReceiver> onComplete;

	private static final Long2ObjectAVLTreeMap<PacketBufferReceiver> RECEIVED_PACKETS = new Long2ObjectAVLTreeMap<>();

	private PacketBufferReceiver(int count, Consumer<PacketBufferReceiver> onComplete) {
		this.count = count;
		this.onComplete = onComplete;
		byteBufArray = new ByteBuf[count];
	}

	public boolean readBoolean() {
		return readByte() != 0;
	}

	public char readChar() {
		return (char) ((readByte() << 8) | readByte());
	}

	public int readInt() {
		return (readByte() << 24) | (readByte() << 16) | (readByte() << 8) | readByte();
	}

	public float readFloat() {
		return Float.intBitsToFloat(readInt());
	}

	public long readLong() {
		return ((long) readInt() << 32) | (readInt() & 0xFFFFFFFFL);
	}

	public double readDouble() {
		return Double.longBitsToDouble(readLong());
	}

	public String readString() {
		final int stringLength = readInt();
		final char[] characters = new char[stringLength];
		for (int i = 0; i < stringLength; i++) {
			characters[i] = readChar();
		}
		return new String(characters);
	}

	// Assemble values byte-by-byte so a multi-byte primitive split across a chunk boundary is read
	// from both chunks instead of failing when the remaining bytes in the current chunk are too few.
	private int readByte() {
		while (readIndex < byteBufArray.length && byteBufArray[readIndex].readableBytes() == 0) {
			readIndex++;
		}
		if (readIndex >= byteBufArray.length) {
			throw new IndexOutOfBoundsException("Unexpected end of MTR packet chunks");
		}
		return byteBufArray[readIndex].readByte() & 0xFF;
	}

	private boolean receive(int index, ByteBuf byteBuf) {
		byteBufArray[index] = byteBuf;
		receivedCount++;
		if (receivedCount == count) {
			onComplete.accept(this);
			return true;
		} else {
			return false;
		}
	}

	public static void receive(byte[] bytes, Consumer<PacketBufferReceiver> onComplete, Consumer<Runnable> scheduler) {
		scheduler.accept(() -> {
			final ByteBuf byteBuf = Unpooled.copiedBuffer(bytes);
			final long id = byteBuf.readLong();
			final int index = byteBuf.readInt();
			final int count = byteBuf.readInt();
			if (RECEIVED_PACKETS.computeIfAbsent(id, key -> new PacketBufferReceiver(count, onComplete)).receive(index, byteBuf)) {
				RECEIVED_PACKETS.remove(id);
			}
		});
	}
}
