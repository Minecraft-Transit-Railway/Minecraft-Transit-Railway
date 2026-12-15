package org.mtr.mod.render;

import org.mtr.mapping.holder.Identifier;
import org.mtr.mapping.mapper.OptimizedModel;
import org.mtr.mapping.render.model.Mesh;
import org.mtr.mapping.render.model.RawMesh;
import org.mtr.mapping.render.object.VertexArray;

import java.io.Closeable;

public final class StaticObjMesh implements Closeable {

	public final Identifier texture;
	public final OptimizedModel.ShaderType shaderType;
	final VertexArray vertexArray;
	final int materialColor;
	private final Mesh mesh;
	private boolean closed;

	public StaticObjMesh(RawMesh rawMesh) {
		texture = rawMesh.materialProperties.getTexture();
		shaderType = rawMesh.materialProperties.shaderType;
		final Integer color = rawMesh.materialProperties.vertexAttributeState.color;
		materialColor = color == null ? 0xFFFFFFFF : color;
		rawMesh.generateNormals();
		mesh = rawMesh.upload(GpuObjRenderer.VERTEX_ATTRIBUTE_MAPPING);
		try {
			vertexArray = new VertexArray(mesh, GpuObjRenderer.VERTEX_ATTRIBUTE_MAPPING);
			try {
				GpuObjRenderer.INSTANCE.setupInstanceAttributes(this);
			} catch (RuntimeException e) {
				vertexArray.close();
				throw e;
			}
		} catch (RuntimeException e) {
			mesh.close();
			throw e;
		}
	}

	@Override
	public void close() {
		if (!closed) {
			closed = true;
			GpuObjRenderer.INSTANCE.forget(this);
			vertexArray.close();
			mesh.close();
		}
	}
}
