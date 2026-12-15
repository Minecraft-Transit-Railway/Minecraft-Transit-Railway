package org.mtr.mod.resource;

import org.mtr.libraries.it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.mod.render.ObjBatchKey;
import org.mtr.mod.render.StaticObjMesh;

import javax.annotation.Nullable;

final class RailGpuCache {

	static final RailGpuCache EMPTY = new RailGpuCache(null, new ObjectArrayList<>());
	@Nullable
	final GpuObjModelWrapper model;
	final ObjectArrayList<Entry> entries;

	RailGpuCache(@Nullable GpuObjModelWrapper model, ObjectArrayList<Entry> entries) {
		this.model = model;
		this.entries = entries;
	}

	static final class Entry {
		final StaticObjMesh mesh;
		final ObjBatchKey batchKey;

		Entry(StaticObjMesh mesh, ObjBatchKey batchKey) {
			this.mesh = mesh;
			this.batchKey = batchKey;
		}
	}
}
