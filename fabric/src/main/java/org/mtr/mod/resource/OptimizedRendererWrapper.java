package org.mtr.mod.resource;

import org.mtr.mapping.mapper.GraphicsHolder;
import org.mtr.mapping.mapper.OptimizedRenderer;
import org.mtr.mapping.render.tool.GlStateTracker;
import org.mtr.mod.data.IGui;
import org.mtr.mod.render.GpuObjCompat;

import javax.annotation.Nullable;
import java.util.function.Supplier;

public final class OptimizedRendererWrapper implements IGui {

	@Nullable
	private final OptimizedRenderer optimizedRenderer;
	private int reloadDepth;

	public OptimizedRendererWrapper() {
		this.optimizedRenderer = OptimizedRenderer.hasOptimizedRendering() ? new OptimizedRenderer() : null;
	}

	public void beginReload() {
		if (optimizedRenderer != null && reloadDepth++ == 0) {
			optimizedRenderer.beginReload();
		}
	}

	public void finishReload() {
		if (optimizedRenderer != null && reloadDepth > 0 && --reloadDepth == 0) {
			optimizedRenderer.finishReload();
		}
	}

	public void runWithProtectedState(Runnable runnable) {
		runWithProtectedState(() -> {
			runnable.run();
			return null;
		});
	}

	public <T> T runWithProtectedState(Supplier<T> supplier) {
		// Uploading a mesh must not reload the legacy renderer's shaders.
		if (reloadDepth > 0 || optimizedRenderer == null) {
			return supplier.get();
		}
		GlStateTracker.capture();
		try {
			return supplier.get();
		} finally {
			GlStateTracker.restore();
		}
	}

	public boolean queue(OptimizedModelWrapper optimizedModel, GraphicsHolder graphicsHolder, int light) {
		return queue(optimizedModel, graphicsHolder, IGui.ARGB_WHITE, light);
	}

	public boolean queue(OptimizedModelWrapper optimizedModel, GraphicsHolder graphicsHolder, int color, int light) {
		if (optimizedRenderer != null && optimizedModel.optimizedModel != null) {
			if (optimizedModel.gpuCache != null && GpuObjCompat.isFrameActive()) {
				optimizedModel.gpuCache.queue(optimizedRenderer, graphicsHolder, color, light);
			} else {
				optimizedRenderer.queue(optimizedModel.optimizedModel, graphicsHolder, color, light);
			}
			return true;
		}
		return false;
	}

	public void render(boolean renderTranslucent) {
		if (optimizedRenderer != null) {
			optimizedRenderer.render(renderTranslucent);
		}
	}
}
