package org.mtr.mod.resource;

import org.mtr.libraries.it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import org.mtr.libraries.it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.libraries.it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;
import org.mtr.libraries.it.unimi.dsi.fastutil.objects.ObjectSet;
import org.mtr.mapping.mapper.OptimizedModel;
import org.mtr.mod.render.StaticObjMesh;

import java.io.Closeable;
import java.util.Collection;
import java.util.Collections;

public final class GpuObjModelWrapper implements Closeable {

	private final Object2ObjectOpenHashMap<String, ObjectArrayList<StaticObjMesh>> nameToMeshes = new Object2ObjectOpenHashMap<>();
	private final ObjectArrayList<StaticObjMesh> allMeshes = new ObjectArrayList<>();
	private final ObjectSet<String> translucentGroupNames = new ObjectOpenHashSet<>();
	private long lastUsed = System.currentTimeMillis();
	private boolean closed;

	void touch() {
		lastUsed = System.currentTimeMillis();
	}

	boolean isClosed() {
		return closed;
	}

	boolean isExpired(long now) {
		return now - lastUsed >= VehicleModel.MODEL_LIFESPAN;
	}

	void add(String name, StaticObjMesh mesh) {
		allMeshes.add(mesh);
		nameToMeshes.computeIfAbsent(name, ignored -> new ObjectArrayList<>()).add(mesh);
	}

	void markTranslucent(String name) {
		translucentGroupNames.add(name);
	}

	boolean canInstance(String name) {
		final Collection<StaticObjMesh> meshes = getMeshes(name);
		return !isGroupTranslucent(name) && !meshes.isEmpty() && meshes.stream().allMatch(mesh -> mesh.shaderType == OptimizedModel.ShaderType.CUTOUT);
	}

	public Collection<StaticObjMesh> getAllMeshes() {
		return allMeshes;
	}

	public Collection<StaticObjMesh> getMeshes(String name) {
		final ObjectArrayList<StaticObjMesh> meshes = nameToMeshes.get(name);
		return meshes == null ? Collections.emptyList() : meshes;
	}

	public boolean hasTranslucentMeshes() {
		return !translucentGroupNames.isEmpty();
	}

	public boolean isGroupTranslucent(String name) {
		return translucentGroupNames.contains(name);
	}

	@Override
	public void close() {
		closed = true;
		allMeshes.forEach(StaticObjMesh::close);
		allMeshes.clear();
		nameToMeshes.clear();
		translucentGroupNames.clear();
	}
}
