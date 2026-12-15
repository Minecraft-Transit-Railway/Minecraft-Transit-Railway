package org.mtr.mod.render;

import org.mtr.libraries.it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.libraries.it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import org.mtr.mapping.holder.Matrix4f;
import org.mtr.mapping.holder.Vector3d;
import org.mtr.mapping.mapper.GraphicsHolder;
import org.mtr.mapping.render.batch.MaterialProperties;
import org.mtr.mapping.render.object.InstancedDrawHelper;
import org.mtr.mapping.render.object.VertexBuffer;
import org.mtr.mapping.render.shader.ShaderManager;
import org.mtr.mapping.render.tool.Utilities;
import org.mtr.mapping.render.vertex.VertexAttributeMapping;
import org.mtr.mapping.render.vertex.VertexAttributeState;
import org.mtr.mapping.render.vertex.VertexAttributeSource;
import org.mtr.mapping.render.vertex.VertexAttributeType;
import org.mtr.mod.client.CustomResourceLoader;
import org.mtr.mod.data.IGui;
import org.mtr.mod.resource.RenderStage;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;

public final class GpuObjRenderer implements IGui {

	public static final GpuObjRenderer INSTANCE = new GpuObjRenderer();

	public static final VertexAttributeMapping VERTEX_ATTRIBUTE_MAPPING = new VertexAttributeMapping.Builder()
			.set(VertexAttributeType.COLOR, VertexAttributeSource.INSTANCE_BUFFER)
			.set(VertexAttributeType.UV_OVERLAY, VertexAttributeSource.GLOBAL)
			.set(VertexAttributeType.UV_LIGHTMAP, VertexAttributeSource.INSTANCE_BUFFER)
			.set(VertexAttributeType.MATRIX_MODEL, VertexAttributeSource.INSTANCE_BUFFER)
			.build();

	private static final int MATRIX_BYTES = 16 * Float.BYTES;
	private static final int HEADER_BYTES = 2 * Integer.BYTES;
	private static final int STRIDE = HEADER_BYTES + MATRIX_BYTES;
	private static final RenderStage[] STAGES = RenderStage.values();
	private static final VertexAttributeType[] ATTRIBUTES = {VertexAttributeType.COLOR, VertexAttributeType.UV_LIGHTMAP, VertexAttributeType.MATRIX_MODEL};
	private static final VertexAttributeState DEFAULT_DRAW_STATE = new VertexAttributeState(ARGB_WHITE, GraphicsHolder.getDefaultLight(), null);

	private final ShaderManager shaderManager = new ShaderManager();
	private final Object2ObjectOpenHashMap<ObjBatchKey, Batch> batches = new Object2ObjectOpenHashMap<>();
	private final ObjectArrayList<Batch> active = new ObjectArrayList<>();
	private final ByteBuffer matrixBytes = ByteBuffer.allocate(MATRIX_BYTES).order(ByteOrder.nativeOrder());
	private final FloatBuffer matrixFloats = matrixBytes.asFloatBuffer();
	private ByteBuffer upload = ByteBuffer.allocateDirect(STRIDE).order(ByteOrder.nativeOrder());
	private VertexBuffer instances;
	private GraphicsHolder graphics;
	private Vector3d offset;
	private boolean reloadShaders = true;

	private GpuObjRenderer() {
	}

	void beginFrame(Vector3d offset, GraphicsHolder graphics) {
		if (reloadShaders) {
			CustomResourceLoader.OPTIMIZED_RENDERER_WRAPPER.runWithProtectedState(shaderManager::reloadShaders);
			if (!shaderManager.isReady()) {
				throw new IllegalStateException("Instancing shaders unavailable");
			}
			reloadShaders = false;
		}
		this.offset = offset;
		this.graphics = graphics;
	}

	void reset() {
		clear();
		batches.clear();
		reloadShaders = true;
		if (instances != null) {
			instances.close();
			instances = null;
		}
	}

	public Matrix4f captureFrameMatrix(StoredMatrixTransformations transforms) {
		try {
			transforms.transform(graphics, offset);
			return graphics.copyPositionMatrix();
		} finally {
			graphics.pop();
		}
	}

	void setupInstanceAttributes(StaticObjMesh mesh) {
		if (instances == null) {
			instances = new VertexBuffer();
		}
		if (!InstancedDrawHelper.setupInstanceAttributes(mesh.vertexArray, instances, VERTEX_ATTRIBUTE_MAPPING, ATTRIBUTES)) {
			throw new IllegalStateException("Instance divisors unavailable");
		}
	}

	public void queue(ObjBatchKey key, StaticObjMesh mesh, Matrix4f matrix, int packedLight, int color) {
		beginQueue(key, mesh).add(matrix, packedLight, color);
	}

	public MeshEntry beginQueue(ObjBatchKey key, StaticObjMesh mesh) {
		final Batch batch = batches.computeIfAbsent(key, Batch::new);
		if (batch.visible.isEmpty()) {
			active.add(batch);
		}
		MeshEntry entry = batch.meshes.get(mesh);
		if (entry == null) {
			entry = new MeshEntry(mesh, key.materialProperties.vertexAttributeState.lightmapUV);
			batch.meshes.put(mesh, entry);
		}
		if (entry.payload.position() == 0) {
			batch.visible.add(entry);
		}
		return entry;
	}

	void forget(StaticObjMesh mesh) {
		batches.values().removeIf(batch -> {
			final MeshEntry entry = batch.meshes.remove(mesh);
			if (entry != null) {
				batch.visible.remove(entry);
				if (batch.visible.isEmpty()) {
					active.remove(batch);
				}
			}
			return batch.meshes.isEmpty();
		});
	}

	void renderOpaque() {
		if (active.isEmpty()) {
			return;
		}
		try {
			// Keep Minecraft's program and texture caches in sync across material changes.
			CustomResourceLoader.OPTIMIZED_RENDERER_WRAPPER.runWithProtectedState(() -> {
				for (final RenderStage stage : STAGES) {
					for (int i = 0; i < active.size(); i++) {
						final Batch batch = active.get(i);
						if (batch.key.renderStage == stage) {
							renderBatch(batch);
						}
					}
				}
			});
		} catch (RuntimeException e) {
			GpuObjCompat.disable(e);
		}
	}

	private void renderBatch(Batch batch) {
		final MaterialProperties material = batch.key.materialProperties;
		shaderManager.setupShaderBatchState(material);
		try {
			drawBatch(batch);
		} finally {
			shaderManager.cleanupShaderBatchState();
		}
	}

	private void drawBatch(Batch batch) {
		int size = 0;
		for (int i = 0; i < batch.visible.size(); i++) {
			size += batch.visible.get(i).payload.position();
		}
		if (upload.capacity() < size) {
			upload = ByteBuffer.allocateDirect(Math.max(size, upload.capacity() * 2)).order(ByteOrder.nativeOrder());
		}
		upload.clear();
		for (int i = 0; i < batch.visible.size(); i++) {
			final MeshEntry entry = batch.visible.get(i);
			entry.offset = upload.position();
			upload.put(entry.payload.array(), 0, entry.payload.position());
		}
		upload.flip();
		InstancedDrawHelper.uploadInstances(instances, upload, size);
		DEFAULT_DRAW_STATE.apply();
		for (int i = 0; i < batch.visible.size(); i++) {
			final MeshEntry entry = batch.visible.get(i);
			entry.mesh.vertexArray.bind();
			InstancedDrawHelper.setupInstanceAttributePointers(instances, VERTEX_ATTRIBUTE_MAPPING, entry.offset, ATTRIBUTES);
			InstancedDrawHelper.drawElementsInstanced(entry.mesh.vertexArray, entry.payload.position() / STRIDE);
		}
	}

	void clear() {
		for (int i = 0; i < active.size(); i++) {
			final ObjectArrayList<MeshEntry> visible = active.get(i).visible;
			for (int j = 0; j < visible.size(); j++) {
				visible.get(j).payload.clear();
			}
			visible.clear();
		}
		active.clear();
		graphics = null;
		offset = null;
	}

	private static final class Batch {
		private final ObjBatchKey key;
		private final Object2ObjectOpenHashMap<StaticObjMesh, MeshEntry> meshes = new Object2ObjectOpenHashMap<>();
		private final ObjectArrayList<MeshEntry> visible = new ObjectArrayList<>();

		private Batch(ObjBatchKey key) {
			this.key = key;
		}
	}

	public final class MeshEntry {
		private final StaticObjMesh mesh;
		private final Integer materialLight;
		private ByteBuffer payload = ByteBuffer.allocate(STRIDE).order(ByteOrder.nativeOrder());
		private int offset;

		private MeshEntry(StaticObjMesh mesh, Integer materialLight) {
			this.mesh = mesh;
			this.materialLight = materialLight;
		}

		public void add(Matrix4f matrix, int packedLight, int color) {
			if (payload.remaining() < STRIDE) {
				final ByteBuffer larger = ByteBuffer.allocate(payload.capacity() * 2).order(ByteOrder.nativeOrder());
				larger.put(payload.array(), 0, payload.position());
				payload = larger;
			}
			final int rgba = color == ARGB_WHITE ? mesh.materialColor : color;
			final int light = materialLight == null ? packedLight : materialLight;
			payload.put((byte) (rgba >>> 24)).put((byte) (rgba >>> 16)).put((byte) (rgba >>> 8)).put((byte) rgba);
			payload.putShort((short) (light >>> 16)).putShort((short) light);
			matrixFloats.clear();
			Utilities.store(matrix, matrixFloats);
			payload.put(matrixBytes.array());
		}
	}
}
