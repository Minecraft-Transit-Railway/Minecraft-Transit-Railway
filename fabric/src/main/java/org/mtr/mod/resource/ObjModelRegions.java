package org.mtr.mod.resource;

import de.javagl.obj.FloatTuple;
import de.javagl.obj.Obj;
import de.javagl.obj.ObjFace;
import de.javagl.obj.ObjGroup;
import de.javagl.obj.ObjReader;
import org.mtr.libraries.it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import org.mtr.mapping.holder.Box;
import org.mtr.mod.Init;

import javax.annotation.Nullable;
import java.awt.geom.Path2D;
import java.awt.geom.Rectangle2D;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class ObjModelRegions {

	private static final double CELL_SIZE = 1.0 / 16;
	private static final int MAX_CELLS_PER_AXIS = 512;
	private static final double EPSILON = 1E-6;
	private static final Pattern OBJ_NAMES = Pattern.compile("(?m)^\\h*([og])(?=\\h|$)\\h*([^\\r\\n#]*)(?:#[^\\r\\n]*)?");

	private final Obj obj;
	private final Map<String, String> objectAliases = new HashMap<>();
	private final Map<String, List<Region>> floors = new HashMap<>();
	private final Map<String, List<Region>> weatherCovers = new HashMap<>();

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

	List<Region> getRegions(String name, boolean floor) {
		return (floor ? floors : weatherCovers).computeIfAbsent(name, key -> bake(key, floor));
	}

	private List<Region> bake(String name, boolean floor) {
		final ObjGroup objectGroup = objectAliases.containsKey(name) ? obj.getGroup(objectAliases.get(name)) : null;
		final ObjGroup group = objectGroup == null ? obj.getGroup(name) : objectGroup;
		if (group == null) {
			return Collections.emptyList();
		}

		final List<Surface> surfaces = new ArrayList<>();
		final Rectangle2D bounds = new Rectangle2D.Double();
		for (int i = 0; i < group.getNumFaces(); i++) {
			final Surface surface = Surface.fromFace(obj, group.getFace(i), floor);
			if (surface != null) {
				bounds.setRect(surfaces.isEmpty() ? surface.bounds : bounds.createUnion(surface.bounds));
				surfaces.add(surface);
			}
		}
		if (surfaces.isEmpty()) {
			return Collections.emptyList();
		}

		final int columns = Math.min(MAX_CELLS_PER_AXIS, (int) Math.ceil(bounds.getWidth() / CELL_SIZE));
		final int rows = Math.min(MAX_CELLS_PER_AXIS, (int) Math.ceil(bounds.getHeight() / CELL_SIZE));
		final double stepX = bounds.getWidth() / columns;
		final double stepZ = bounds.getHeight() / rows;
		final double minX = bounds.getMinX();
		final double minZ = bounds.getMinY();
		final Map<Double, IntOpenHashSet> cellsByHeight = new LinkedHashMap<>();
		for (final Surface surface : surfaces) {
			final int startColumn = (int) Math.floor((surface.bounds.getMinX() - minX) / stepX);
			final int endColumn = Math.min(columns, (int) Math.ceil((surface.bounds.getMaxX() - minX) / stepX));
			final int startRow = (int) Math.floor((surface.bounds.getMinY() - minZ) / stepZ);
			final int endRow = Math.min(rows, (int) Math.ceil((surface.bounds.getMaxY() - minZ) / stepZ));
			for (int row = startRow; row < endRow; row++) {
				final double z = minZ + (row + 0.5) * stepZ;
				for (int column = startColumn; column < endColumn; column++) {
					final double x = minX + (column + 0.5) * stepX;
					if (surface.path.contains(x, z)) {
						cellsByHeight.computeIfAbsent(surface.getHeight(x, z), height -> new IntOpenHashSet()).add(row * columns + column);
					}
				}
			}
		}

		final List<Region> regions = new ArrayList<>();
		cellsByHeight.forEach((height, cells) -> {
			// Extend each horizontal run through the rows that contain the same span.
			final int[] cellIndices = cells.toIntArray();
			Arrays.sort(cellIndices);
			for (final int cell : cellIndices) {
				if (!cells.contains(cell)) {
					continue;
				}
				final int row = cell / columns;
				final int column = cell % columns;
				final int endColumn = getRunEnd(cells, row * columns, column, columns);
				int endRow = row;
				do {
					for (int i = column; i < endColumn; i++) {
						cells.remove(endRow * columns + i);
					}
					endRow++;
				} while (endRow < rows && getRunEnd(cells, endRow * columns, column, endColumn) == endColumn);
				regions.add(new Region(minX + column * stepX, height, minZ + row * stepZ, minX + endColumn * stepX, minZ + endRow * stepZ));
			}
		});
		return regions;
	}

	private static int getRunEnd(IntOpenHashSet cells, int rowStart, int column, int limit) {
		while (column < limit && cells.contains(rowStart + column)) {
			column++;
		}
		return column;
	}

	static final class Region {
		final double minX, y, minZ, maxX, maxZ;

		private Region(double minX, double y, double minZ, double maxX, double maxZ) {
			this.minX = minX;
			this.y = y;
			this.minZ = minZ;
			this.maxX = maxX;
			this.maxZ = maxZ;
		}

		Box toBox(double x, double y, double z, boolean flipped, double modelYOffset) {
			// Match OBJ preparation (X rotation), part translation and rotation, and vehicle render axes.
			final double direction = flipped ? -1 : 1;
			final double height = this.y - y / 16 + modelYOffset;
			return new Box(
					direction * (-minX - x / 16), height, direction * (-minZ + z / 16),
					direction * (-maxX - x / 16), height, direction * (-maxZ + z / 16)
			);
		}
	}

	private static final class Surface {
		private final Path2D path;
		private final Rectangle2D bounds;
		private final FloatTuple origin;
		private final double slopeX, slopeZ;

		private Surface(Path2D path, FloatTuple origin, double slopeX, double slopeZ) {
			this.path = path;
			bounds = path.getBounds2D();
			this.origin = origin;
			this.slopeX = slopeX;
			this.slopeZ = slopeZ;
		}

		@Nullable
		private static Surface fromFace(Obj obj, ObjFace face, boolean floor) {
			if (face.getNumVertices() < 3) {
				return null;
			}
			final FloatTuple origin = obj.getVertex(face.getVertexIndex(0));
			final Path2D path = new Path2D.Double();
			path.moveTo(origin.getX(), origin.getZ());
			boolean flat = true;
			for (int i = 0; i < face.getNumVertices(); i++) {
				final FloatTuple vertex = obj.getVertex(face.getVertexIndex(i));
				if (!Float.isFinite(vertex.getX()) || !Float.isFinite(vertex.getY()) || !Float.isFinite(vertex.getZ())) {
					return null;
				}
				flat &= Math.abs((double) vertex.getY() - origin.getY()) <= EPSILON;
				if (i > 0) {
					path.lineTo(vertex.getX(), vertex.getZ());
				}
			}
			if (floor && !flat) {
				return null;
			}
			path.closePath();
			for (int i = 2; i < face.getNumVertices(); i++) {
				final FloatTuple a = obj.getVertex(face.getVertexIndex(i - 1));
				final FloatTuple b = obj.getVertex(face.getVertexIndex(i));
				final double ax = (double) a.getX() - origin.getX();
				final double az = (double) a.getZ() - origin.getZ();
				final double bx = (double) b.getX() - origin.getX();
				final double bz = (double) b.getZ() - origin.getZ();
				final double determinant = ax * bz - az * bx;
				if (Math.abs(determinant) > EPSILON) {
					final double ay = (double) a.getY() - origin.getY();
					final double by = (double) b.getY() - origin.getY();
					return new Surface(path, origin, flat ? 0 : (ay * bz - az * by) / determinant, flat ? 0 : (ax * by - ay * bx) / determinant);
				}
			}
			return null;
		}

		private double getHeight(double x, double z) {
			if (slopeX == 0 && slopeZ == 0) {
				return origin.getY() + 0.0;
			}
			final double height = origin.getY() + slopeX * (x - origin.getX()) + slopeZ * (z - origin.getZ());
			return Math.rint(height / CELL_SIZE) * CELL_SIZE + 0.0;
		}
	}
}
