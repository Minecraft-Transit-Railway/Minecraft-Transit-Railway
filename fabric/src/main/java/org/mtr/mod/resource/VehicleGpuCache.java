package org.mtr.mod.resource;

import org.mtr.libraries.it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.mapping.holder.Matrix4f;
import org.mtr.mapping.mapper.GraphicsHolder;
import org.mtr.mapping.mapper.OptimizedModel;
import org.mtr.mapping.mapper.OptimizedRenderer;
import org.mtr.mapping.render.batch.MaterialProperties;
import org.mtr.mapping.render.tool.Utilities;
import org.mtr.mod.render.GpuObjRenderer;
import org.mtr.mod.render.ObjBatchKey;
import org.mtr.mod.render.StaticObjMesh;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Supplier;

/** One condition and door state. The ordinary model remains usable across graphics setting changes. */
final class VehicleGpuCache {

	private final List<Entry> entries = new ArrayList<>();
	private final List<Group> groups = new ArrayList<>();
	private OptimizedModel fallback;
	private boolean prepared;

	static OptimizedModelWrapper bake(@Nullable ObjectArrayList<OptimizedModelWrapper.MaterialGroupWrapper> materials, @Nullable ObjectArrayList<OptimizedModelWrapper.ObjModelWrapper> objects) {
		final OptimizedModelWrapper blocks = OptimizedModelWrapper.fromMaterialGroups(materials);
		if (!OptimizedRenderer.hasOptimizedRendering() || objects == null || objects.stream().noneMatch(object -> object.gpuPart != null)) {
			return new OptimizedModelWrapper(blocks, OptimizedModelWrapper.fromObjModels(objects));
		}

		final VehicleGpuCache cache = new VehicleGpuCache();
		final List<OptimizedModel> all = new ArrayList<>();
		if (blocks.optimizedModel != null) {
			cache.entries.add(new Entry(blocks.optimizedModel, null));
			all.add(blocks.optimizedModel);
		}
		for (final OptimizedModelWrapper.ObjModelWrapper object : objects) {
			// Combining OptimizedModels shares the uploaded vertex arrays. Never parse or upload a fallback per placement.
			final OptimizedModel model = OptimizedModel.fromObjModels(Collections.singletonList(object.objModel));
			cache.entries.add(new Entry(model, object.gpuPart));
			all.add(model);
		}
		return new OptimizedModelWrapper(combine(all), cache);
	}

	@Nullable
	private static OptimizedModel combine(List<OptimizedModel> models) {
		return models.isEmpty() ? null : models.size() == 1 ? models.get(0) : new OptimizedModel(models.toArray(new OptimizedModel[0]));
	}

	private void prepare() {
		groups.clear();
		final List<OptimizedModel> remaining = new ArrayList<>();
		for (final Entry entry : entries) {
			final Part part = entry.part;
			final GpuObjModelWrapper model = part == null ? null : part.source.get();
			if (model == null || !model.canInstance(part.name)) {
				remaining.add(entry.model);
			} else {
				for (final StaticObjMesh mesh : model.getMeshes(part.name)) {
					groups.add(new Group(model, mesh, part));
				}
			}
		}
		fallback = combine(remaining);
		prepared = true;
	}

	void queue(OptimizedRenderer renderer, GraphicsHolder graphics, int color, int light) {
		if (!prepared || hasExpiredModel()) {
			prepare();
		}
		if (fallback != null) {
			renderer.queue(fallback, graphics, color, light);
		}
		if (groups.isEmpty()) {
			return;
		}
		final Matrix4f world = graphics.copyPositionMatrix();
		final Matrix4f draw = new Matrix4f();
		final int packedLight = Utilities.exchangeLightmapUVBits(light);
		for (int i = 0; i < groups.size(); i++) {
			final Group group = groups.get(i);
			group.model.touch();
			final GpuObjRenderer.MeshEntry entry = GpuObjRenderer.INSTANCE.beginQueue(group.key, group.mesh);
			for (int j = 0; j < group.placements.size(); j++) {
				entry.add(draw.set(world).multiply(group.placements.get(j)), packedLight, color);
			}
		}
	}

	private boolean hasExpiredModel() {
		for (int i = 0; i < groups.size(); i++) {
			if (groups.get(i).model.isClosed()) {
				return true;
			}
		}
		return false;
	}

	static Matrix4f localTransform(float x, float y, float z, boolean flipped) {
		// ObjModel.addTransformation translates vertices before rotating them about the origin.
		final Matrix4f matrix = Utilities.create();
		if (flipped) {
			matrix.rotateY((float) Math.PI);
		}
		return matrix.translate(x, y, z);
	}

	static final class Part {
		private final Supplier<GpuObjModelWrapper> source;
		private final String name;
		private final RenderStage stage;
		private final List<Supplier<Matrix4f>> placements = new ArrayList<>();

		Part(Supplier<GpuObjModelWrapper> source, String name, RenderStage stage) {
			this.source = source;
			this.name = name;
			this.stage = stage;
		}

		void addPlacement(float x, float y, float z, boolean flipped) {
			placements.add(() -> localTransform(x, y, z, flipped));
		}
	}

	private static final class Entry {
		private final OptimizedModel model;
		@Nullable
		private final Part part;

		private Entry(OptimizedModel model, @Nullable Part part) {
			this.model = model;
			this.part = part;
		}
	}

	private static final class Group {
		private final GpuObjModelWrapper model;
		private final StaticObjMesh mesh;
		private final ObjBatchKey key;
		private final List<Matrix4f> placements = new ArrayList<>();

		private Group(GpuObjModelWrapper model, StaticObjMesh mesh, Part part) {
			this.model = model;
			this.mesh = mesh;
			key = new ObjBatchKey(part.stage, new MaterialProperties(part.stage.shaderType, mesh.texture, null));
			part.placements.forEach(placement -> placements.add(placement.get()));
		}
	}
}
