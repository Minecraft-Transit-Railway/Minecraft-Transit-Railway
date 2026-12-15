package org.mtr.mod.render;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

public final class GpuObjCompatTest {

	@Test
	public void requiresDivisorsAndModelMatrixShader() {
		Assertions.assertTrue(GpuObjCompat.supportsInstancing(true, false, true));
		Assertions.assertTrue(GpuObjCompat.supportsInstancing(false, true, true));
		Assertions.assertFalse(GpuObjCompat.supportsInstancing(false, false, true));
		Assertions.assertFalse(GpuObjCompat.supportsInstancing(true, true, false));
		Assertions.assertFalse(GpuObjCompat.supportsInstancing(false, true, false));
	}
}
