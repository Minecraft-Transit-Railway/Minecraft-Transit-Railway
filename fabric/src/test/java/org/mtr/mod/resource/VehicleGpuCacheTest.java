package org.mtr.mod.resource;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.mtr.mapping.holder.Matrix4f;
import org.mtr.mapping.holder.Vector3f;
import org.mtr.mapping.mapper.OptimizedRenderer;
import org.mtr.mapping.render.tool.Utilities;

import java.nio.FloatBuffer;

public final class VehicleGpuCacheTest {

	@Test
	public void flippedTranslationMatchesBakedObjVertices() {
		Assumptions.assumeTrue(OptimizedRenderer.hasOptimizedRendering());
		final Matrix4f local = VehicleGpuCache.localTransform(-1, 0.5F, 2, true);
		final Vector3f point = Utilities.transformPosition(local, new Vector3f(0.25F, 1, 0.5F));
		Assertions.assertEquals(0.75F, point.getX(), 1E-5F);
		Assertions.assertEquals(1.5F, point.getY(), 1E-5F);
		Assertions.assertEquals(-2.5F, point.getZ(), 1E-5F);
	}

	@Test
	public void instanceMatrixIsColumnMajor() {
		Assumptions.assumeTrue(OptimizedRenderer.hasOptimizedRendering());
		final FloatBuffer buffer = FloatBuffer.allocate(16);
		Utilities.store(VehicleGpuCache.localTransform(1, 2, 3, false), buffer);
		Assertions.assertEquals(1F, buffer.get(12));
		Assertions.assertEquals(2F, buffer.get(13));
		Assertions.assertEquals(3F, buffer.get(14));
		Assertions.assertEquals(1F, buffer.get(15));
	}

	@Test
	public void missingOrTranslucentGroupsCannotReplaceBakedGeometry() {
		final GpuObjModelWrapper model = new GpuObjModelWrapper();
		Assertions.assertFalse(model.canInstance("missing"));
		model.markTranslucent("glass");
		Assertions.assertFalse(model.canInstance("glass"));
		Assertions.assertTrue(model.hasTranslucentMeshes());
	}

	@Test
	public void expiredModelsInvalidateCachedDraws() {
		final GpuObjModelWrapper model = new GpuObjModelWrapper();
		model.touch();
		final long now = System.currentTimeMillis();
		Assertions.assertFalse(model.isExpired(now));
		Assertions.assertTrue(model.isExpired(now + VehicleModel.MODEL_LIFESPAN));
		model.close();
		Assertions.assertTrue(model.isClosed());
	}
}
