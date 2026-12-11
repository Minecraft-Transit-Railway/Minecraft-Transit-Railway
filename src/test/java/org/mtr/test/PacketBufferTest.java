package org.mtr.test;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.mtr.packet.PacketBufferReceiver;
import org.mtr.packet.PacketBufferSender;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

public final class PacketBufferTest {

	private static byte[] chunk(long id, int index, int count, byte[] payload, int offset, int length) {
		try {
			final ByteArrayOutputStream stream = new ByteArrayOutputStream();
			final DataOutputStream dataOutputStream = new DataOutputStream(stream);
			dataOutputStream.writeLong(id);
			dataOutputStream.writeInt(index);
			dataOutputStream.writeInt(count);
			dataOutputStream.write(payload, offset, length);
			dataOutputStream.flush();
			return stream.toByteArray();
		} catch (final IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	private static PacketBufferReceiver receive(byte[] payload, int... splitPoints) {
		final AtomicReference<PacketBufferReceiver> captured = new AtomicReference<>();
		final long id = 1511_000_000L + System.nanoTime() % 1_000_000L;
		int start = 0;
		int index = 0;
		for (final int splitPoint : splitPoints) {
			PacketBufferReceiver.receive(chunk(id, index, splitPoints.length + 1, payload, start, splitPoint - start), captured::set, Runnable::run);
			start = splitPoint;
			index++;
		}
		PacketBufferReceiver.receive(chunk(id, index, splitPoints.length + 1, payload, start, payload.length - start), captured::set, Runnable::run);
		final PacketBufferReceiver receiver = captured.get();
		Assertions.assertNotNull(receiver, "receiver should complete after all chunks are received");
		return receiver;
	}

	private static void writeString(DataOutputStream dataOutputStream, String data) throws IOException {
		dataOutputStream.writeInt(data.length());
		for (int i = 0; i < data.length(); i++) {
			dataOutputStream.writeChar(data.charAt(i));
		}
	}

	private static byte[] buildPayload() {
		try {
			final ByteArrayOutputStream stream = new ByteArrayOutputStream();
			final DataOutputStream dataOutputStream = new DataOutputStream(stream);
			dataOutputStream.writeBoolean(true);
			dataOutputStream.writeChar('Z');
			dataOutputStream.writeInt(0x12345678);
			dataOutputStream.writeFloat(1.5F);
			dataOutputStream.writeLong(0x1122334455667788L);
			dataOutputStream.writeDouble(-2.25D);
			writeString(dataOutputStream, "boundary test");
			dataOutputStream.writeInt(-987654321);
			writeString(dataOutputStream, "");
			writeString(dataOutputStream, "héllo中文");
			dataOutputStream.writeLong(-1L);
			dataOutputStream.writeBoolean(false);
			dataOutputStream.flush();
			return stream.toByteArray();
		} catch (final IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	private static void assertPayloadReads(PacketBufferReceiver receiver) {
		Assertions.assertTrue(receiver.readBoolean());
		Assertions.assertEquals('Z', receiver.readChar());
		Assertions.assertEquals(0x12345678, receiver.readInt());
		Assertions.assertEquals(1.5F, receiver.readFloat());
		Assertions.assertEquals(0x1122334455667788L, receiver.readLong());
		Assertions.assertEquals(-2.25D, receiver.readDouble());
		Assertions.assertEquals("boundary test", receiver.readString());
		Assertions.assertEquals(-987654321, receiver.readInt());
		Assertions.assertEquals("", receiver.readString());
		Assertions.assertEquals("héllo中文", receiver.readString());
		Assertions.assertEquals(-1L, receiver.readLong());
		Assertions.assertFalse(receiver.readBoolean());
	}

	@Test
	public void primitivesSplitAcrossChunksAreAssembled() {
		final byte[] payload = buildPayload();
		for (int splitPoint = 1; splitPoint < payload.length; splitPoint++) {
			final PacketBufferReceiver receiver = receive(payload, splitPoint);
			assertPayloadReads(receiver);
		}
		// Also split into many small chunks so every primitive is split several times.
		assertPayloadReads(receive(payload, 1, 3, 6, 10, 15, 21, 22, 30, 45, 60));
	}

	@Test
	public void senderReceiverRoundTripLargePayload() {
		final String largeString = "a".repeat(20000) + "XYZ" + "b".repeat(20000);
		final PacketBufferSender sender = new PacketBufferSender();
		sender.writeString(largeString);
		sender.writeInt(123456789);
		sender.writeString("after-large");
		sender.writeLong(9876543210123L);
		sender.writeChar('Q');
		sender.writeBoolean(true);
		sender.writeFloat(3.25F);
		sender.writeDouble(-0.5D);
		sender.writeString("end");

		final List<byte[]> chunks = new ArrayList<>();
		sender.send(chunks::add, Runnable::run);
		Assertions.assertTrue(chunks.size() > 1, "large payload should be split into multiple chunks");
		for (final byte[] chunk : chunks) {
			// PacketBufferSender caps a packet at 0x7FFF bytes including its header; bytes beyond the
			// written data (backing-array padding) must not be sent as if they were payload.
			Assertions.assertTrue(chunk.length <= 0x7FFF, "chunk length " + chunk.length + " exceeds the 32KiB packet cap");
		}

		final AtomicReference<PacketBufferReceiver> captured = new AtomicReference<>();
		for (final byte[] chunk : chunks) {
			PacketBufferReceiver.receive(chunk, captured::set, Runnable::run);
		}
		final PacketBufferReceiver receiver = captured.get();
		Assertions.assertNotNull(receiver);
		Assertions.assertEquals(largeString, receiver.readString());
		Assertions.assertEquals(123456789, receiver.readInt());
		Assertions.assertEquals("after-large", receiver.readString());
		Assertions.assertEquals(9876543210123L, receiver.readLong());
		Assertions.assertEquals('Q', receiver.readChar());
		Assertions.assertTrue(receiver.readBoolean());
		Assertions.assertEquals(3.25F, receiver.readFloat());
		Assertions.assertEquals(-0.5D, receiver.readDouble());
		Assertions.assertEquals("end", receiver.readString());
	}
}
