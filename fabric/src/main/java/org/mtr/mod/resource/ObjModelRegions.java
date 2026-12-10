package org.mtr.mod.resource;

import de.javagl.obj.FloatTuple;
import de.javagl.obj.Obj;
import de.javagl.obj.ObjFace;
import de.javagl.obj.ObjGroup;
import de.javagl.obj.ObjReader;
import org.mtr.mapping.holder.Vector3d;
import org.mtr.mod.Init;

import javax.annotation.Nullable;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class ObjModelRegions {

	private static final double EPSILON = 1E-9;
	private static final Pattern OBJ_NAMES = Pattern.compile("(?m)^\\h*([og])(?=\\h|$)\\h*([^\\r\\n#]*)(?:#[^\\r\\n]*)?");

	private final Obj obj;
	private final Map<String, String> objectAliases = new HashMap<>();
	private final Map<String, List<Triangle>> triangles = new HashMap<>();

	ObjModelRegions(String content) throws IOException {
		// JavaGL recognizes groups. Add one group per named object while retaining explicit groups.
		String aliasPrefix = "__mtr_object_";
		while (content.contains(aliasPrefix)) {
			aliasPrefix += "_";
		}
		final Matcher matcher = OBJ_NAMES.matcher(content);
		final StringBuffer groupedContent = new StringBuffer();
		String groupNames = "default";
		String objectAlias = "";
		while (matcher.find()) {
			final String name = matcher.group(2).trim();
			if (matcher.group(1).equals("o")) {
				final String prefix = aliasPrefix;
				objectAlias = name.isEmpty() ? "" : " " + objectAliases.computeIfAbsent(name, key -> prefix + objectAliases.size());
			} else {
				groupNames = name.isEmpty() ? "default" : name;
			}
			matcher.appendReplacement(groupedContent, Matcher.quoteReplacement("g " + groupNames + objectAlias));
		}
		matcher.appendTail(groupedContent);
		obj = ObjReader.read(new ByteArrayInputStream(groupedContent.toString().getBytes(StandardCharsets.UTF_8)));
	}

	@Nullable
	static ObjModelRegions load(String modelResource, ResourceProvider resourceProvider) {
		try {
			return new ObjModelRegions(resourceProvider.get(CustomResourceTools.formatIdentifierWithDefault(modelResource, "obj")));
		} catch (Exception e) {
			Init.LOGGER.warn("[{}] Could not read OBJ floor or weather cover geometry", modelResource, e);
			return null;
		}
	}

	List<Triangle> getTriangles(String name) {
		return triangles.computeIfAbsent(name, this::triangulate);
	}

	private List<Triangle> triangulate(String name) {
		final ObjGroup objectGroup = objectAliases.containsKey(name) ? obj.getGroup(objectAliases.get(name)) : null;
		final ObjGroup group = objectGroup == null ? obj.getGroup(name) : objectGroup;
		if (group == null) {
			return Collections.emptyList();
		}
		final List<Triangle> result = new ArrayList<>();
		for (int i = 0; i < group.getNumFaces(); i++) {
			final ObjFace face = group.getFace(i);
			final List<FloatTuple> vertices = new ArrayList<>();
			for (int j = 0; j < face.getNumVertices(); j++) {
				final FloatTuple position = obj.getVertex(face.getVertexIndex(j));
				if (!Float.isFinite(position.getX()) || !Float.isFinite(position.getY()) || !Float.isFinite(position.getZ())) {
					vertices.clear();
					break;
				}
				final FloatTuple previous = vertices.isEmpty() ? null : vertices.get(vertices.size() - 1);
				if (previous == null || !samePosition(previous, position)) {
					vertices.add(position);
				}
			}
			if (vertices.size() > 1 && samePosition(vertices.get(0), vertices.get(vertices.size() - 1))) {
				vertices.remove(vertices.size() - 1);
			}
			result.addAll(triangulateFace(vertices));
		}
		return result;
	}

	private static List<Triangle> triangulateFace(List<FloatTuple> vertices) {
		if (vertices.size() < 3) {
			return Collections.emptyList();
		}
		// Project onto the dominant plane for ear clipping without filling concave corners.
		double nx = 0, ny = 0, nz = 0;
		for (int i = 0; i < vertices.size(); i++) {
			final FloatTuple a = vertices.get(i);
			final FloatTuple b = vertices.get((i + 1) % vertices.size());
			nx += ((double) a.getY() - b.getY()) * (a.getZ() + b.getZ());
			ny += ((double) a.getZ() - b.getZ()) * (a.getX() + b.getX());
			nz += ((double) a.getX() - b.getX()) * (a.getY() + b.getY());
		}
		final double absX = Math.abs(nx), absY = Math.abs(ny), absZ = Math.abs(nz);
		final int axis = absX >= absY && absX >= absZ ? 0 : absY >= absZ ? 1 : 2;
		final double normal = axis == 0 ? nx : axis == 1 ? ny : nz;
		if (Math.abs(normal) <= EPSILON) {
			return Collections.emptyList();
		}
		final double orientation = Math.copySign(1, normal);
		final List<Triangle> triangles = new ArrayList<>();
		while (vertices.size() > 3) {
			boolean clipped = false;
			for (int i = 0; i < vertices.size(); i++) {
				final FloatTuple a = vertices.get((i + vertices.size() - 1) % vertices.size());
				final FloatTuple b = vertices.get(i);
				final FloatTuple c = vertices.get((i + 1) % vertices.size());
				final double area = cross(a, b, c, axis) * orientation;
				if (Math.abs(area) <= EPSILON) {
					vertices.remove(i);
					clipped = true;
					break;
				}
				if (area > EPSILON && vertices.stream().noneMatch(p -> p != a && p != b && p != c
						&& cross(a, b, p, axis) * orientation >= -EPSILON
						&& cross(b, c, p, axis) * orientation >= -EPSILON
						&& cross(c, a, p, axis) * orientation >= -EPSILON)) {
					triangles.add(new Triangle(a, b, c));
					vertices.remove(i);
					clipped = true;
					break;
				}
			}
			if (!clipped) {
				return Collections.emptyList();
			}
		}
		final FloatTuple a = vertices.get(0), b = vertices.get(1), c = vertices.get(2);
		if (cross(a, b, c, axis) * orientation > EPSILON) {
			triangles.add(new Triangle(a, b, c));
		}
		return triangles;
	}

	private static double cross(FloatTuple a, FloatTuple b, FloatTuple c, int axis) {
		final int u = (axis + 1) % 3, v = (axis + 2) % 3;
		return ((double) b.get(u) - a.get(u)) * ((double) c.get(v) - a.get(v))
				- ((double) b.get(v) - a.get(v)) * ((double) c.get(u) - a.get(u));
	}

	private static boolean samePosition(FloatTuple a, FloatTuple b) {
		return a.getX() == b.getX() && a.getY() == b.getY() && a.getZ() == b.getZ();
	}

	static final class Triangle {
		private final FloatTuple a, b, c;

		private Triangle(FloatTuple a, FloatTuple b, FloatTuple c) {
			this.a = a;
			this.b = b;
			this.c = c;
		}

		VehicleMeshTriangle place(double x, double y, double z, boolean flipped, double modelYOffset) {
			return new VehicleMeshTriangle(place(a, x, y, z, flipped, modelYOffset), place(b, x, y, z, flipped, modelYOffset), place(c, x, y, z, flipped, modelYOffset));
		}

		private static Vector3d place(FloatTuple vertex, double x, double y, double z, boolean flipped, double modelYOffset) {
			// The same axis changes, offsets and 180-degree flip as the rendered OBJ.
			final double direction = flipped ? -1 : 1;
			return new Vector3d(direction * (-vertex.getX() - x / 16), vertex.getY() - y / 16 + modelYOffset, direction * (-vertex.getZ() + z / 16));
		}
	}
}
