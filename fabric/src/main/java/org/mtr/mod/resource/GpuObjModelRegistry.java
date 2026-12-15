package org.mtr.mod.resource;

import org.mtr.libraries.it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;
import org.mtr.libraries.it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import org.mtr.libraries.it.unimi.dsi.fastutil.objects.ObjectSet;
import org.mtr.mapping.holder.Identifier;
import org.mtr.mapping.holder.Vector3f;
import org.mtr.mapping.render.model.RawMesh;
import org.mtr.mod.client.CustomResourceLoader;
import org.mtr.mod.Init;
import org.mtr.mod.render.StaticObjMesh;

import javax.annotation.Nullable;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class GpuObjModelRegistry {

	private static final Object2ObjectOpenHashMap<Key, GpuObjModelWrapper> CACHE = new Object2ObjectOpenHashMap<>();
	private static final ObjectSet<Key> FAILED_KEYS = new ObjectOpenHashSet<>();

	@Nullable
	public static GpuObjModelWrapper getOrCreate(String modelResource, Identifier textureId, boolean flipTextureV, ResourceProvider resourceProvider) {
		if (!modelResource.endsWith(".obj")) {
			return null;
		}

		final Key key = new Key(modelResource, textureId.data.toString(), flipTextureV, resourceProvider);
		if (FAILED_KEYS.contains(key)) {
			return null;
		}

		final GpuObjModelWrapper cachedModel = CACHE.get(key);
		if (cachedModel != null) {
			cachedModel.touch();
			return cachedModel;
		}

		final GpuObjModelWrapper model = new GpuObjModelWrapper();
		try {
			final Map<String, List<RawMesh>> rawModel = ModelResourceLoader.loadRawModel(modelResource, textureId, resourceProvider);
			CustomResourceLoader.OPTIMIZED_RENDERER_WRAPPER.runWithProtectedState(() -> rawModel.forEach((name, meshes) -> {
				for (final RawMesh mesh : meshes) {
					if (mesh.materialProperties.translucent) {
						model.markTranslucent(name);
					} else {
						mesh.applyRotation(new Vector3f(1, 0, 0), 180);
						if (flipTextureV) {
							mesh.applyUVMirror(false, true);
						}
						model.add(name, new StaticObjMesh(mesh));
					}
				}
			}));
			CACHE.put(key, model);
			return model;
		} catch (RuntimeException e) {
			model.close();
			FAILED_KEYS.add(key);
			Init.LOGGER.error("[{}] Failed to build GPU OBJ cache, falling back to standard rendering", modelResource, e);
			return null;
		}
	}

	private static long lastSweep;

	public static void expireUnused() {
		if (CACHE.isEmpty()) {
			return;
		}
		final long now = System.currentTimeMillis();
		if (now - lastSweep >= 1000) {
			lastSweep = now;
			CACHE.values().removeIf(model -> {
				if (model.isExpired(now)) {
					model.close();
					return true;
				}
				return false;
			});
		}
	}

	public static void clear() {
		CACHE.values().forEach(GpuObjModelWrapper::close);
		CACHE.clear();
		FAILED_KEYS.clear();
	}

	private GpuObjModelRegistry() {
	}

	private static final class Key {

		private final String modelResource;
		private final String texture;
		private final boolean flipTextureV;
		private final ResourceProvider provider;

		private Key(String modelResource, String texture, boolean flipTextureV, ResourceProvider provider) {
			this.modelResource = modelResource;
			this.texture = texture;
			this.provider = provider;
			this.flipTextureV = flipTextureV;
		}

		@Override
		public boolean equals(Object object) {
			if (this == object) {
				return true;
			}
			if (!(object instanceof Key)) {
				return false;
			}
			final Key key = (Key) object;
			return provider == key.provider && flipTextureV == key.flipTextureV && Objects.equals(modelResource, key.modelResource) && Objects.equals(texture, key.texture);
		}

		@Override
		public int hashCode() {
			return Objects.hash(modelResource, texture, flipTextureV, System.identityHashCode(provider));
		}
	}
}
