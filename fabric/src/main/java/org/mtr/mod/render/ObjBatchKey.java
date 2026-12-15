package org.mtr.mod.render;

import org.mtr.mapping.render.batch.MaterialProperties;
import org.mtr.mod.resource.RenderStage;

import java.util.Objects;

public final class ObjBatchKey {

	public final RenderStage renderStage;
	final MaterialProperties materialProperties;
	private final int hash;

	public ObjBatchKey(RenderStage renderStage, MaterialProperties materialProperties) {
		this.renderStage = renderStage;
		this.materialProperties = materialProperties;
		hash = 31 * renderStage.hashCode() + materialProperties.hashCode();
	}

	@Override
	public boolean equals(Object object) {
		if (this == object) {
			return true;
		}
		if (!(object instanceof ObjBatchKey)) {
			return false;
		}
		final ObjBatchKey that = (ObjBatchKey) object;
		return renderStage == that.renderStage && Objects.equals(materialProperties, that.materialProperties);
	}

	@Override
	public int hashCode() {
		return hash;
	}
}
