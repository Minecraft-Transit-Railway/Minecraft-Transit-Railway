package org.mtr.mod.render;

import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GLCapabilities;
import org.mtr.mapping.holder.Vector3d;
import org.mtr.mapping.mapper.GraphicsHolder;
import org.mtr.mapping.mapper.OptimizedRenderer;
import org.mtr.mapping.render.tool.Utilities;
import org.mtr.mod.Init;
import org.mtr.mod.config.Config;

public final class GpuObjCompat {

	private static boolean failed;
	private static boolean rendererInitialized;
	private static boolean active;

	public static boolean isSupported() {
		if (failed || !OptimizedRenderer.hasOptimizedRendering()) {
			return false;
		}
		try {
			final GLCapabilities capabilities = GL.getCapabilities();
			return supportsInstancing(capabilities.OpenGL33, capabilities.GL_ARB_instanced_arrays, Utilities.canUseCustomShader());
		} catch (IllegalStateException ignored) {
			return false;
		}
	}

	static boolean supportsInstancing(boolean openGL33, boolean arbInstancedArrays, boolean customShader) {
		return (openGL33 || arbInstancedArrays) && customShader;
	}

	public static boolean isEnabled() {
		return Config.getClient().getEnableGpuObjInstancing() && isSupported();
	}

	public static boolean isFrameActive() {
		return active;
	}

	static boolean beginFrame(Vector3d offset, GraphicsHolder graphicsHolder) {
		if (!isEnabled()) {
			return false;
		}
		try {
			final GpuObjRenderer renderer = GpuObjRenderer.INSTANCE;
			rendererInitialized = true;
			renderer.beginFrame(offset, graphicsHolder);
			active = true;
			return true;
		} catch (RuntimeException e) {
			disable(e);
			return false;
		}
	}

	static void endFrame() {
		active = false;
		GpuObjRenderer.INSTANCE.clear();
	}

	static void disable(RuntimeException e) {
		if (!failed) {
			failed = true;
			Init.LOGGER.warn("GPU OBJ instancing failed. Using standard rendering until resources reload.", e);
		}
	}

	public static void reset() {
		failed = false;
		active = false;
		if (rendererInitialized) {
			GpuObjRenderer.INSTANCE.reset();
		}
	}

	private GpuObjCompat() {
	}
}
