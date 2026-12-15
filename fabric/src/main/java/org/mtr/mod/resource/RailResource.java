package org.mtr.mod.resource;

import org.mtr.core.serializer.ReaderBase;
import org.mtr.libraries.it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.libraries.it.unimi.dsi.fastutil.objects.ObjectObjectImmutablePair;
import org.mtr.mapping.holder.Matrix4f;
import org.mtr.mapping.mapper.OptimizedModel;
import org.mtr.mapping.mapper.TextHelper;
import org.mtr.mapping.render.batch.MaterialProperties;
import org.mtr.mod.config.Config;
import org.mtr.mod.generated.resource.RailResourceSchema;
import org.mtr.mod.render.DynamicVehicleModel;
import org.mtr.mod.render.GpuObjCompat;
import org.mtr.mod.render.GpuObjRenderer;
import org.mtr.mod.render.ObjBatchKey;
import org.mtr.mod.render.StaticObjMesh;
import org.mtr.mod.render.StoredMatrixTransformations;

import javax.annotation.Nullable;

public final class RailResource extends RailResourceSchema implements StoredModelResourceBase {

	public final boolean shouldPreload;
	private final CachedResource<ObjectObjectImmutablePair<OptimizedModelWrapper, DynamicVehicleModel>> cachedRailResource;
	@Nullable
	private RailGpuCache gpuCache;
	private final ResourceProvider resourceProvider;

	public RailResource(ReaderBase readerBase, ResourceProvider resourceProvider) {
		super(readerBase, resourceProvider);
		updateData(readerBase);
		shouldPreload = Config.getClient().matchesPreloadResourcePattern(id);
		this.resourceProvider = resourceProvider;
		cachedRailResource = new CachedResource<>(() -> load(modelResource, textureResource, flipTextureV, 0, resourceProvider), shouldPreload ? Integer.MAX_VALUE : VehicleModel.MODEL_LIFESPAN);
	}

	/**
	 * Used to create the default rail
	 */
	public RailResource(String id, String name, ResourceProvider resourceProvider) {
		super(id, name, "777777", "", "", false, 0, 0, resourceProvider);
		shouldPreload = false;
		this.resourceProvider = resourceProvider;
		cachedRailResource = new CachedResource<>(() -> null, Integer.MAX_VALUE);
	}

	@Override
	@Nullable
	public OptimizedModelWrapper getOptimizedModel() {
		final ObjectObjectImmutablePair<OptimizedModelWrapper, DynamicVehicleModel> railResource = cachedRailResource.getData(false);
		return railResource == null ? null : railResource.left();
	}

	@Override
	@Nullable
	public DynamicVehicleModel getDynamicVehicleModel() {
		final ObjectObjectImmutablePair<OptimizedModelWrapper, DynamicVehicleModel> railResource = cachedRailResource.getData(false);
		return railResource == null ? null : railResource.right();
	}

	@Override
	public void preload() {
		cachedRailResource.getData(true);
		if (GpuObjCompat.isEnabled()) {
			gpuCache = createGpuCache();
		}
	}

	public boolean queueGpu(double x, double y, double z, double yaw, double pitch, boolean flip, float rollDegrees, int light, boolean useDefaultOffset) {
		if (!GpuObjCompat.isFrameActive()) {
			return false;
		}
		if (gpuCache == null || gpuCache.model != null && gpuCache.model.isClosed()) {
			gpuCache = createGpuCache();
		}
		if (gpuCache.model == null) {
			return false;
		}
		gpuCache.model.touch();
		final int packedLight = org.mtr.mapping.render.tool.Utilities.exchangeLightmapUVBits(light);
		final Matrix4f matrix = GpuObjRenderer.INSTANCE.captureFrameMatrix(createStoredMatrixTransformations(x, y, z, yaw, pitch, flip, rollDegrees, useDefaultOffset));
		for (int i = 0; i < gpuCache.entries.size(); i++) {
			final RailGpuCache.Entry entry = gpuCache.entries.get(i);
			GpuObjRenderer.INSTANCE.queue(entry.batchKey, entry.mesh, matrix, packedLight, 0xFFFFFFFF);
		}
		return true;
	}

	public static StoredMatrixTransformations createStoredMatrixTransformations(double x, double y, double z, double yaw, double pitch, boolean flip, float rollDegrees, boolean useDefaultOffset) {
		final StoredMatrixTransformations storedMatrixTransformations = useDefaultOffset ? new StoredMatrixTransformations(x, y, z) : new StoredMatrixTransformations();
		if (!useDefaultOffset) {
			storedMatrixTransformations.add(graphicsHolder -> graphicsHolder.translate(x, y, z));
		}
		storedMatrixTransformations.add(graphicsHolder -> {
			graphicsHolder.rotateYRadians((float) (Math.PI / 2 - yaw + (flip ? Math.PI : 0)));
			graphicsHolder.rotateXRadians((float) (Math.PI - pitch * (flip ? -1 : 1)));
			graphicsHolder.rotateZDegrees(rollDegrees);
		});
		return storedMatrixTransformations;
	}

	@Nullable
	private GpuObjModelWrapper getGpuObjModel() {
		return modelResource.endsWith(".obj") ? GpuObjModelRegistry.getOrCreate(modelResource, CustomResourceTools.formatIdentifierWithDefault(textureResource, "png"), flipTextureV, resourceProvider) : null;
	}

	private RailGpuCache createGpuCache() {
		final GpuObjModelWrapper model = getGpuObjModel();
		if (model == null || model.hasTranslucentMeshes() || model.getAllMeshes().isEmpty()) {
			return RailGpuCache.EMPTY;
		}
		final ObjectArrayList<RailGpuCache.Entry> entries = new ObjectArrayList<>();
		for (final StaticObjMesh mesh : model.getAllMeshes()) {
			if (mesh.shaderType != OptimizedModel.ShaderType.CUTOUT) {
				return RailGpuCache.EMPTY;
			}
			final MaterialProperties material = new MaterialProperties(RenderStage.EXTERIOR.shaderType, mesh.texture, null);
			entries.add(new RailGpuCache.Entry(mesh, new ObjBatchKey(RenderStage.EXTERIOR, material)));
		}
		return new RailGpuCache(model, entries);
	}

	public String getId() {
		return id;
	}

	public String getName() {
		return TextHelper.translatable(name).getString();
	}

	public int getColor() {
		return CustomResourceTools.colorStringToInt(color);
	}

	public double getRepeatInterval() {
		return repeatInterval;
	}

	public double getModelYOffset() {
		return modelYOffset;
	}

	public static String getIdWithoutDirection(String id) {
		return id.endsWith("_1") || id.endsWith("_2") ? id.substring(0, id.length() - 2) : id;
	}
}
