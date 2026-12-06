package org.mtr.mod.render;

import org.mtr.libraries.it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import org.mtr.libraries.it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.mapping.holder.Direction;
import org.mtr.mapping.holder.Identifier;
import org.mtr.mapping.holder.Vector3d;
import org.mtr.mapping.mapper.GraphicsHolder;
import org.mtr.mod.client.CustomResourceLoader;
import org.mtr.mod.client.IDrawing;
import org.mtr.mod.resource.CustomResourceTools;

import javax.annotation.Nullable;

/**
 * A rail style's OBJ segment split into its parts (sleeper, left rail, right rail), so a turnout can be drawn from the
 * style's own geometry and texture: rails can be moved one at a time and sleepers lengthened.
 * Only plain OBJ styles can be split; other styles keep their normal rendering at points.
 */
public final class RailObjModel {

	public final Identifier texture;
	public final ObjectArrayList<Face> sleeper = new ObjectArrayList<>();
	public final ObjectArrayList<Face> leftRail = new ObjectArrayList<>();
	public final ObjectArrayList<Face> rightRail = new ObjectArrayList<>();
	public final double yOffset;

	private static final Object2ObjectOpenHashMap<String, RailObjModel> CACHE = new Object2ObjectOpenHashMap<>();
	private static final RailObjModel NONE = new RailObjModel(new Identifier("minecraft", "missing"), 0);
	/**
	 * Faces whose centre is this far or more from the track centre line, but not past the rail edge, belong to a rail.
	 */
	private static final double RAIL_MIN = 0.55;
	private static final double RAIL_MAX = 0.9;

	private RailObjModel(Identifier texture, double yOffset) {
		this.texture = texture;
		this.yOffset = yOffset;
	}

	/**
	 * @return the split model for a rail style's OBJ, or {@code null} if it can't be split (not an OBJ, no rails found)
	 */
	@Nullable
	public static RailObjModel get(String modelResource, String textureResource, double yOffset) {
		final RailObjModel railObjModel = CACHE.computeIfAbsent(modelResource + "|" + textureResource, key -> load(modelResource, textureResource, yOffset, true));
		return railObjModel == NONE ? null : railObjModel;
	}

	/**
	 * Load a whole OBJ model without splitting it; all faces end up in {@link #sleeper}. Used for the point machine.
	 */
	@Nullable
	public static RailObjModel getWhole(String modelResource) {
		final RailObjModel railObjModel = CACHE.computeIfAbsent("whole|" + modelResource, key -> load(modelResource, "", 0, false));
		return railObjModel == NONE ? null : railObjModel;
	}

	public static void clearCache() {
		CACHE.clear();
	}

	private static RailObjModel load(String modelResource, String textureResource, double yOffset, boolean splitParts) {
		if (!modelResource.endsWith(".obj")) {
			return NONE;
		}
		try {
			final String obj = CustomResourceLoader.readResource(CustomResourceTools.formatIdentifierWithDefault(modelResource, "obj"));
			final Identifier texture = CustomResourceTools.formatIdentifierWithDefault(textureResource.isEmpty() ? modelResource.replace(".obj", ".png") : textureResource, "png");
			final RailObjModel railObjModel = new RailObjModel(texture, yOffset);
			final ObjectArrayList<double[]> positions = new ObjectArrayList<>();
			final ObjectArrayList<double[]> uvs = new ObjectArrayList<>();

			for (final String rawLine : obj.split("\n")) {
				final String[] split = rawLine.trim().split("\\s+");
				if (split.length == 0) {
					continue;
				}
				switch (split[0]) {
					case "v":
						positions.add(new double[]{Double.parseDouble(split[1]), Double.parseDouble(split[2]), Double.parseDouble(split[3])});
						break;
					case "vt":
						uvs.add(new double[]{Double.parseDouble(split[1]), Double.parseDouble(split[2])});
						break;
					case "f":
						if (split.length >= 4) {
							final int count = Math.min(4, split.length - 1);
							final double[][] facePositions = new double[4][];
							final double[][] faceUvs = new double[4][];
							for (int i = 0; i < 4; i++) {
								final String[] indices = split[1 + Math.min(i, count - 1)].split("/");
								facePositions[i] = positions.get(Integer.parseInt(indices[0]) - 1);
								faceUvs[i] = indices.length > 1 && !indices[1].isEmpty() ? uvs.get(Integer.parseInt(indices[1]) - 1) : new double[]{0, 0};
							}
							final Face face = new Face(facePositions, faceUvs);
							final double centreX = Math.abs(face.centreX);
							(splitParts && centreX >= RAIL_MIN && centreX < RAIL_MAX ? face.centreX < 0 ? railObjModel.leftRail : railObjModel.rightRail : railObjModel.sleeper).add(face);
						}
						break;
					default:
						break;
				}
			}

			return splitParts && (railObjModel.leftRail.isEmpty() || railObjModel.rightRail.isEmpty()) || railObjModel.sleeper.isEmpty() && !splitParts ? NONE : railObjModel;
		} catch (Exception e) {
			return NONE;
		}
	}

	/**
	 * One face of the model. Its corners are reordered to match {@link GraphicsHolder#drawTextureInWorld}, which maps a UV
	 * rectangle to the corners in the order (u1, v2), (u2, v2), (u2, v1), (u1, v1).
	 */
	public static final class Face {

		private final double[][] corners = new double[4][];
		private final float u1;
		private final float v1;
		private final float u2;
		private final float v2;
		private final double centreX;

		private Face(double[][] positions, double[][] uvs) {
			double minU = Double.MAX_VALUE, maxU = -Double.MAX_VALUE, minV = Double.MAX_VALUE, maxV = -Double.MAX_VALUE, sumX = 0;
			for (int i = 0; i < 4; i++) {
				minU = Math.min(minU, uvs[i][0]);
				maxU = Math.max(maxU, uvs[i][0]);
				minV = Math.min(minV, uvs[i][1]);
				maxV = Math.max(maxV, uvs[i][1]);
				sumX += positions[i][0];
			}
			u1 = (float) minU;
			v1 = (float) minV;
			u2 = (float) maxU;
			v2 = (float) maxV;
			centreX = sumX / 4;
			final double[][] targets = {{minU, maxV}, {maxU, maxV}, {maxU, minV}, {minU, minV}};
			final boolean[] used = new boolean[4];
			for (int i = 0; i < 4; i++) {
				int best = 0;
				double bestDistance = Double.MAX_VALUE;
				for (int j = 0; j < 4; j++) {
					final double distance = used[j] ? Double.MAX_VALUE : Math.abs(uvs[j][0] - targets[i][0]) + Math.abs(uvs[j][1] - targets[i][1]);
					if (distance < bestDistance) {
						bestDistance = distance;
						best = j;
					}
				}
				used[best] = true;
				corners[i] = positions[best];
			}
		}

		/**
		 * Draw this face placed along the track.
		 *
		 * @param transform maps a model corner (x across, y up, z along) to world coordinates
		 */
		public void draw(GraphicsHolder graphicsHolder, Vector3d offset, CornerTransform transform, int light) {
			drawQuad(graphicsHolder, offset, transform.apply(corners[0]), transform.apply(corners[1]), transform.apply(corners[2]), transform.apply(corners[3]), u1, v1, u2, v2, light);
		}

		private static Direction getDirection(double x, double y, double z) {
			final double absX = Math.abs(x), absY = Math.abs(y), absZ = Math.abs(z);
			if (absY >= absX && absY >= absZ) {
				return y >= 0 ? Direction.UP : Direction.DOWN;
			} else if (absX >= absZ) {
				return x >= 0 ? Direction.EAST : Direction.WEST;
			} else {
				return z >= 0 ? Direction.SOUTH : Direction.NORTH;
			}
		}
	}

	/**
	 * Draw a quad seen from both sides, shaded by the direction it faces. Corners in the order (u1, v2), (u2, v2), (u2, v1), (u1, v1).
	 */
	public static void drawQuad(GraphicsHolder graphicsHolder, Vector3d offset, double[] p1, double[] p2, double[] p3, double[] p4, float u1, float v1, float u2, float v2, int light) {
		final double ax = p2[0] - p1[0], ay = p2[1] - p1[1], az = p2[2] - p1[2];
		final double bx = p4[0] - p1[0], by = p4[1] - p1[1], bz = p4[2] - p1[2];
		final double nx = ay * bz - az * by, ny = az * bx - ax * bz, nz = ax * by - ay * bx;
		final Direction facing = Face.getDirection(nx, ny, nz);
		final Direction opposite = Face.getDirection(-nx, -ny, -nz);
		IDrawing.drawTexture(graphicsHolder, p1[0], p1[1], p1[2], p2[0], p2[1], p2[2], p3[0], p3[1], p3[2], p4[0], p4[1], p4[2], offset, u1, v1, u2, v2, facing, 0xFFFFFFFF, light);
		IDrawing.drawTexture(graphicsHolder, p4[0], p4[1], p4[2], p3[0], p3[1], p3[2], p2[0], p2[1], p2[2], p1[0], p1[1], p1[2], offset, u1, v2, u2, v1, opposite, 0xFFFFFFFF, light);
	}

	@FunctionalInterface
	public interface CornerTransform {
		double[] apply(double[] corner);
	}
}
