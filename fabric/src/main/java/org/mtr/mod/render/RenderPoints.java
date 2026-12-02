package org.mtr.mod.render;

import org.mtr.core.data.Points;
import org.mtr.core.data.Position;
import org.mtr.core.data.Rail;
import org.mtr.core.data.TransportMode;
import org.mtr.libraries.it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import org.mtr.libraries.it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.mapping.holder.*;
import org.mtr.mapping.mapper.GraphicsHolder;
import org.mtr.mapping.mapper.OptimizedRenderer;
import org.mtr.mod.Init;
import org.mtr.mod.InitClient;
import org.mtr.mod.client.CustomResourceLoader;
import org.mtr.mod.client.MinecraftClientData;
import org.mtr.mod.config.Config;
import org.mtr.mod.packet.PacketThrowPoints;
import org.mtr.mod.resource.RailResource;

import javax.annotation.Nullable;

/**
 * Draws turnouts from the rail style's own model. Inside a turnout, {@link RenderRails} skips its normal segments and this
 * draws them instead, split into parts: the straight route gets long bearers under both tracks, the diverging route's
 * sleepers are dropped where the tracks overlap, and the two switch blades (the inner rails near the toe) slide sideways
 * as the points are thrown.
 */
public final class RenderPoints {

	/**
	 * Turnouts in view, by the hex ID of each exit rail.
	 */
	private static final Object2ObjectOpenHashMap<String, ObjectArrayList<Turnout>> TURNOUTS_BY_RAIL = new Object2ObjectOpenHashMap<>();
	private static final ObjectArrayList<Turnout> TURNOUTS = new ObjectArrayList<>();
	private static boolean wasUsePressed;
	private static final double MACHINE_REACH = 5;

	private static final double MAX_RENDER_DISTANCE = 128;
	/**
	 * Lateral distance between track centres at which the diverging track gets its own sleepers again.
	 */
	private static final double SEPARATE_SLEEPERS_SPREAD = 2.3;
	/**
	 * A closed blade sits this far inside its stock rail; an open blade a further {@link #TOE_GAP} away.
	 */
	private static final double BLADE_INSET = 0.05;
	private static final double TOE_GAP = 0.13;
	private static final double RAIL_CENTRE = 0.752;
	private static final double OWN_SLEEPERS_SPREAD = 0.3;
	private static final double FROG_GAP = 0.6;
	private static final double FROG_NOSE_START = 0.12;
	private static final double FLANGEWAY = 0.09;
	private static final double WING_LENGTH = 0.9;
	private static final double MACHINE_SCALE = 0.75;
	private static final double MACHINE_OFFSET = 1.05;
	private static final String POINT_MACHINE_MODEL = "mtr:models/points/point_machine.obj";
	private static final String POINT_MACHINE_ROD_MODEL = "mtr:models/points/point_machine_rod.obj";

	/**
	 * Work out which turnouts are drawn this frame. Call before {@link RenderRails#render()}.
	 */
	public static void prepare() {
		TURNOUTS_BY_RAIL.clear();
		TURNOUTS.clear();
		final ClientPlayerEntity player = MinecraftClient.getInstance().getPlayerMapped();
		if (player == null) {
			return;
		}

		// Real time, so changing the in-game time never freezes the points
		final long millis = System.currentTimeMillis();
		MinecraftClientData.getInstance().pointsManager.tickClient(millis);
		final Vector3d playerPosition = player.getPos();

		MinecraftClientData.getInstance().pointsManager.forEach(points -> {
			final Position position = points.position;
			if (Math.abs(position.getX() - playerPosition.getXMapped()) > MAX_RENDER_DISTANCE || Math.abs(position.getZ() - playerPosition.getZMapped()) > MAX_RENDER_DISTANCE) {
				return;
			}
			final ObjectArrayList<RailObjModel> models = new ObjectArrayList<>();
			for (final Rail rail : points.exits) {
				final RailObjModel model = getModel(rail);
				if (model == null) {
					// A style that can't be split keeps its normal rendering
					return;
				}
				models.add(model);
			}
			final Turnout turnout = new Turnout(points, models, millis);
			TURNOUTS.add(turnout);
			points.exits.forEach(rail -> TURNOUTS_BY_RAIL.computeIfAbsent(rail.getHexId(), key -> new ObjectArrayList<>()).add(turnout));
		});
	}

	/**
	 * @return whether a rail segment centred at this point is drawn by a turnout instead of the normal rail rendering
	 */
	public static boolean isInTurnout(Rail rail, double x, double z) {
		final ObjectArrayList<Turnout> turnouts = TURNOUTS_BY_RAIL.get(rail.getHexId());
		if (turnouts != null) {
			for (final Turnout turnout : turnouts) {
				if (turnout.contains(x, z)) {
					return true;
				}
			}
		}
		return false;
	}

	/**
	 * Right-clicking a point machine throws its points. Called every client tick.
	 */
	public static void tickInteraction() {
		final MinecraftClient minecraftClient = MinecraftClient.getInstance();
		final ClientPlayerEntity player = minecraftClient.getPlayerMapped();
		final boolean usePressed = minecraftClient.getOptionsMapped().getKeyUseMapped().isPressed();
		final boolean newPress = usePressed && !wasUsePressed;
		wasUsePressed = usePressed;
		if (!newPress || player == null || minecraftClient.getCurrentScreenMapped() != null || !player.getMainHandStack().isEmpty()) {
			return;
		}
		final Camera camera = minecraftClient.getGameRendererMapped().getCamera();
		final double yaw = Math.toRadians(camera.getYaw());
		final double pitch = Math.toRadians(camera.getPitch());
		final double dx = -Math.sin(yaw) * Math.cos(pitch);
		final double dy = -Math.sin(pitch);
		final double dz = Math.cos(yaw) * Math.cos(pitch);
		Turnout closest = null;
		double closestDistance = MACHINE_REACH;
		for (final Turnout turnout : TURNOUTS) {
			final double distance = turnout.hitMachine(camera.getPos(), dx, dy, dz);
			if (distance >= 0 && distance < closestDistance) {
				closest = turnout;
				closestDistance = distance;
			}
		}
		if (closest != null) {
			InitClient.REGISTRY_CLIENT.sendPacketToServer(new PacketThrowPoints(Init.positionToBlockPos(closest.points.position), closest.points.angle.name()));
		}
	}

	public static void render() {
		final ClientWorld clientWorld = MinecraftClient.getInstance().getWorldMapped();
		if (clientWorld != null) {
			TURNOUTS.forEach(turnout -> turnout.render(clientWorld));
		}
	}

	/**
	 * The split model of the style this rail is drawn with, or {@code null} if it is drawn flat or with an unsplittable model.
	 */
	@Nullable
	private static RailObjModel getModel(Rail rail) {
		if (rail.getTransportMode() != TransportMode.TRAIN) {
			return null;
		}
		final RailObjModel[] model = {null};
		for (final String style : rail.getStyles()) {
			final String newStyle = OptimizedRenderer.hasOptimizedRendering() && Config.getClient().getDefaultRail3D() && style.equals(CustomResourceLoader.DEFAULT_RAIL_ID) ? rail.isSiding() ? CustomResourceLoader.DEFAULT_RAIL_3D_SIDING_ID : CustomResourceLoader.DEFAULT_RAIL_3D_ID : style;
			if (!newStyle.equals(CustomResourceLoader.DEFAULT_RAIL_ID)) {
				CustomResourceLoader.getRailById(RailResource.getIdWithoutDirection(newStyle), railResource -> {
					if (model[0] == null) {
						model[0] = RailObjModel.get(railResource.getModelResource(), railResource.getTextureResource(), railResource.getModelYOffset());
					}
				});
			}
		}
		return model[0];
	}

	private static double smoothStep(double t) {
		final double clamped = Math.max(0, Math.min(1, t));
		return clamped * clamped * (3 - 2 * clamped);
	}

	private static final class Turnout {

		private final Points points;
		private final ObjectArrayList<RailObjModel> models;
		private final double nodeX;
		private final double nodeY;
		private final double nodeZ;
		// Track frame of the points: forward and sideways
		private final double fx;
		private final double fz;
		private final double sx;
		private final double sz;
		/**
		 * For each exit: which side it diverges to ({@code 1}, {@code -1}, or {@code 0} for the straight route),
		 * how far sideways its far end is, how far along, and how much the blades are set for it (0 to 1).
		 */
		private final double[] sides;
		private final double[] spreads;
		private final double[] lengths;
		private final double[] setAmounts;
		private final double turnoutLength;
		private final double bladeLength;
		private final double machineSide;
		private final double machineX;
		private final double machineZ;
		private ObjectArrayList<double[]> crossings;
		/**
		 * Each exit's track centre sampled along the turnout: {along, lateral}, sorted by along.
		 */
		private final ObjectArrayList<ObjectArrayList<double[]>> centreLines;

		private Turnout(Points points, ObjectArrayList<RailObjModel> models, long millis) {
			this.points = points;
			this.models = models;
			nodeX = points.position.getX() + 0.5;
			nodeY = points.position.getY();
			nodeZ = points.position.getZ() + 0.5;
			fx = points.angle.cos;
			fz = points.angle.sin;
			sx = -fz;
			sz = fx;

			final int exitCount = points.exits.size();
			centreLines = new ObjectArrayList<>();
			for (int exit = 0; exit < exitCount; exit++) {
				final ObjectArrayList<double[]> centreLine = new ObjectArrayList<>();
				points.exits.get(exit).railMath.render((x1, z1, x2, z2, x3, z3, x4, z4, y1, y2) -> {
					final double x = (x1 + x3) / 2 - nodeX;
					final double z = (z1 + z3) / 2 - nodeZ;
					centreLine.add(new double[]{x * fx + z * fz, x * sx + z * sz});
				}, 0.5, 0, 0);
				centreLine.sort((a, b) -> Double.compare(a[0], b[0]));
				centreLines.add(centreLine);
			}
			sides = new double[exitCount];
			spreads = new double[exitCount];
			lengths = new double[exitCount];
			setAmounts = new double[exitCount];
			final double progress = smoothStep(points.getThrowProgress(millis));
			double longest = 0;
			double shortestBlade = Double.MAX_VALUE;
			for (int exit = 0; exit < exitCount; exit++) {
				final Position end = points.getExitEnd(exit);
				final double ex = end.getX() + 0.5 - nodeX;
				final double ez = end.getZ() + 0.5 - nodeZ;
				final double sideways = ex * sx + ez * sz;
				sides[exit] = exit == 0 || Math.abs(sideways) < 0.25 ? 0 : sideways > 0 ? 1 : -1;
				if (exit > 0) {
					final double relative = getLateral(exit, Double.MAX_VALUE) - getLateral(0, Double.MAX_VALUE);
					if (Math.abs(relative) >= 0.25) {
						sides[exit] = relative > 0 ? 1 : -1;
					}
				}
				spreads[exit] = Math.abs(sideways);
				lengths[exit] = Math.max(1, ex * fx + ez * fz);
				setAmounts[exit] = (points.getCurrentExit() == exit ? 1 - progress : 0) + (points.getTargetExit() == exit ? progress : 0);
				if (exit > 0) {
					longest = Math.max(longest, findSpreadDistance(exit, SEPARATE_SLEEPERS_SPREAD));
					shortestBlade = Math.min(shortestBlade, findSpreadDistance(exit, 0.6));
				}
			}
			turnoutLength = Math.max(2, longest);
			bladeLength = Math.max(4, Math.min(12, shortestBlade == Double.MAX_VALUE ? 6 : shortestBlade));

			// The point machine goes on the side away from the first diverging route, unless something is in the way there
			final double preferredSide = sides.length > 1 && sides[1] != 0 ? -sides[1] : 1;
			machineSide = isMachineSpaceFree(preferredSide) || !isMachineSpaceFree(-preferredSide) ? preferredSide : -preferredSide;
			final double lateral = machineSide * (RAIL_CENTRE + MACHINE_OFFSET + getMaxSpreadOnSide(machineSide, 0.6));
			machineX = nodeX + fx * 0.6 + sx * lateral;
			machineZ = nodeZ + fz * 0.6 + sz * lateral;
		}

		private boolean isMachineSpaceFree(double machineSide) {
			final ClientWorld clientWorld = MinecraftClient.getInstance().getWorldMapped();
			if (clientWorld == null) {
				return true;
			}
			final double lateral = machineSide * (RAIL_CENTRE + MACHINE_OFFSET);
			for (double along = -0.3; along <= 1.5; along += 0.9) {
				final BlockPos blockPos = Init.newBlockPos(nodeX + fx * along + sx * lateral, nodeY, nodeZ + fz * along + sz * lateral);
				if (!clientWorld.getBlockState(blockPos).isAir() || !clientWorld.getBlockState(blockPos.up()).isAir()) {
					return false;
				}
			}
			return true;
		}

		/**
		 * Sideways distance between the straight track and an exit's track centre at a distance along the turnout.
		 */
		private double getSpread(int exit, double distance) {
			return Math.abs(getCentre(exit, distance));
		}

		private double getLateral(int exit, double along) {
			final ObjectArrayList<double[]> centreLine = centreLines.get(exit);
			if (centreLine.isEmpty()) {
				return 0;
			}
			if (along <= centreLine.get(0)[0]) {
				return centreLine.get(0)[1];
			}
			for (int i = 1; i < centreLine.size(); i++) {
				final double[] next = centreLine.get(i);
				if (along <= next[0]) {
					final double[] previous = centreLine.get(i - 1);
					final double t = next[0] - previous[0] < 1E-6 ? 0 : (along - previous[0]) / (next[0] - previous[0]);
					return previous[1] + (next[1] - previous[1]) * t;
				}
			}
			return centreLine.get(centreLine.size() - 1)[1];
		}

		private double getMaxSpreadOnSide(double side, double distance) {
			double spread = 0;
			for (int exit = 1; exit < sides.length; exit++) {
				if (sides[exit] == side) {
					spread = Math.max(spread, getSpread(exit, distance));
				}
			}
			return spread;
		}

		private double findSpreadDistance(int exit, double spread) {
			for (double along = 0; along < lengths[exit]; along += 0.25) {
				if (getSpread(exit, along) >= spread) {
					return along;
				}
			}
			return lengths[exit];
		}

		private boolean contains(double x, double z) {
			final double along = (x - nodeX) * fx + (z - nodeZ) * fz;
			return along > -0.3 && along < turnoutLength;
		}

		/**
		 * @return the distance along the ray at which it hits the point machine, or {@code -1}
		 */
		private double hitMachine(Vector3d origin, double dx, double dy, double dz) {
			// Ray in the machine's frame: along the track, across it, and up
			final double ox = origin.getXMapped() - machineX;
			final double oz = origin.getZMapped() - machineZ;
			final double[] start = {ox * fx + oz * fz, ox * sx + oz * sz, origin.getYMapped() - nodeY};
			final double[] direction = {dx * fx + dz * fz, dx * sx + dz * sz, dy};
			final double[] half = {0.9 * MACHINE_SCALE, 0.45 * MACHINE_SCALE, 0.5 * MACHINE_SCALE};
			final double[] centre = {0, 0, 0.25 * MACHINE_SCALE};
			double near = 0;
			double far = Double.MAX_VALUE;
			for (int i = 0; i < 3; i++) {
				final double low = centre[i] - half[i] - start[i];
				final double high = centre[i] + half[i] - start[i];
				if (Math.abs(direction[i]) < 1E-9) {
					if (low > 0 || high < 0) {
						return -1;
					}
				} else {
					final double t1 = low / direction[i];
					final double t2 = high / direction[i];
					near = Math.max(near, Math.min(t1, t2));
					far = Math.min(far, Math.max(t1, t2));
				}
			}
			return near <= far ? near : -1;
		}

		private void render(ClientWorld clientWorld) {
			renderPointMachine(clientWorld);
			renderFrogs(clientWorld);
			for (int exit = 0; exit < points.exits.size(); exit++) {
				final Rail rail = points.exits.get(exit);
				final RailObjModel model = models.get(exit);
				final int exitIndex = exit;
				final boolean straight = exit == 0;

				rail.railMath.render((x1, z1, x2, z2, x3, z3, x4, z4, y1, y2) -> {
					final double centreX = (x1 + x3) / 2;
					final double centreZ = (z1 + z3) / 2;
					if (!contains(centreX, centreZ)) {
						return;
					}
					final double lengthX = x3 - x1;
					final double lengthZ = z3 - z1;
					final double length = Math.max(1E-6, Math.sqrt(lengthX * lengthX + lengthZ * lengthZ));
					final double segmentFx = lengthX / length;
					final double segmentFz = lengthZ / length;
					// Model +x points along the segment's own sideways axis; map it onto the turnout's sideways axis
					final double segmentSx = -segmentFz;
					final double segmentSz = segmentFx;
					final double localToTurnoutSide = segmentSx * sx + segmentSz * sz >= 0 ? 1 : -1;
					final double centreY = (y1 + y2) / 2 + model.yOffset;
					final double slope = (y2 - y1) / length;
					final BlockPos blockPos = Init.newBlockPos(centreX, centreY + 0.1, centreZ);
					final int light = LightmapTextureManager.pack(clientWorld.getLightLevel(LightType.getBlockMapped(), blockPos), clientWorld.getLightLevel(LightType.getSkyMapped(), blockPos));
					final double centreAlong = (centreX - nodeX) * fx + (centreZ - nodeZ) * fz;

					MainRenderer.scheduleRender(model.texture, false, QueuedRenderLayer.EXTERIOR, (graphicsHolder, offset) -> {
						// Sleepers: the straight route's are lengthened into bearers under every track; a diverging route's are left out until it separates
						// Sleepers follow each route's own rails. A diverging route's are left out only while it still lies on top of the
						// straight route, and are raised slightly where the two overlap so they don't flicker.
						final double spread = straight ? 0 : getSpread(exitIndex, centreAlong);
						if (straight || spread >= OWN_SLEEPERS_SPREAD) {
							final double lift = straight ? 0 : 0.003;
							model.sleeper.forEach(face -> face.draw(graphicsHolder, offset, corner -> {
								final double[] placed = place(centreX, centreY, centreZ, segmentFx, segmentFz, segmentSx, segmentSz, slope, corner, 0);
								placed[1] += lift;
								return placed;
							}, light));
						}

						// Rails: each route's blade moves sideways near the toe
						for (int railSide = -1; railSide <= 1; railSide += 2) {
							final double turnoutSide = railSide * localToTurnoutSide;
							final double bladeShift;
							if (straight) {
								// The straight route's rail on a diverging side is a blade: closed for straight, open when a route on that side is set
								double setOnSide = 0;
								boolean hasRouteOnSide = false;
								for (int other = 1; other < sides.length; other++) {
									if (sides[other] == turnoutSide) {
										hasRouteOnSide = true;
										setOnSide += setAmounts[other];
									}
								}
								bladeShift = hasRouteOnSide ? -turnoutSide * (BLADE_INSET + TOE_GAP * Math.min(1, setOnSide)) : 0;
							} else if (sides[exitIndex] != 0 && turnoutSide == -sides[exitIndex]) {
								// A diverging route's inner rail is its blade: closed only when that route is set
								bladeShift = sides[exitIndex] * (BLADE_INSET + TOE_GAP * (1 - setAmounts[exitIndex]));
							} else {
								bladeShift = 0;
							}
							// Leave a flangeway gap where this rail crosses another route's rail (the frog)
							final double railLateral = getCentre(exitIndex, centreAlong) + turnoutSide * RAIL_CENTRE;
							if (isInFrogGap(centreAlong, railLateral)) {
								continue;
							}
							final double modelRailCentre = railSide * RAIL_CENTRE;
							(railSide < 0 ? model.leftRail : model.rightRail).forEach(face -> face.draw(graphicsHolder, offset, corner -> {
								final double[] tapered = corner.clone();
								if (bladeShift != 0) {
									// The blade thins to a point at the toe on the side away from its stock rail
									final double alongCorner = centreAlong + corner[2];
									final double thickness = Math.max(0.15, Math.min(1, alongCorner / (bladeLength * 0.35)));
									final double fromCentre = corner[0] - modelRailCentre;
									if (fromCentre * localToTurnoutSide * Math.signum(bladeShift) > 0) {
										tapered[0] = modelRailCentre + fromCentre * thickness;
									}
								}
								final double[] placed = place(centreX, centreY, centreZ, segmentFx, segmentFz, segmentSx, segmentSz, slope, tapered, 0);
								if (bladeShift != 0) {
									final double along = (placed[0] - nodeX) * fx + (placed[2] - nodeZ) * fz;
									final double amount = bladeShift * Math.max(0, 1 - along / bladeLength);
									placed[0] += sx * amount;
									placed[2] += sz * amount;
								}
								return placed;
							}, light));
						}
					});
				}, 0.5, 0, 0);
			}
		}

		/**
		 * Where a rail of one route crosses a rail of another, past the blades. Each entry is {along, lateral}.
		 */
		private ObjectArrayList<double[]> getCrossings() {
			if (crossings == null) {
				crossings = new ObjectArrayList<>();
				for (int a = 0; a < sides.length; a++) {
					for (int b = a + 1; b < sides.length; b++) {
						for (int railA = -1; railA <= 1; railA += 2) {
							for (int railB = -1; railB <= 1; railB += 2) {
								double previous = Double.NaN;
								for (double along = bladeLength; along <= turnoutLength + 2; along += 0.1) {
									final double difference = getCentre(a, along) + railA * RAIL_CENTRE - getCentre(b, along) - railB * RAIL_CENTRE;
									if (!Double.isNaN(previous) && previous * difference < 0) {
										final double slopeA = (getCentre(a, along + 0.5) - getCentre(a, along - 0.5));
										final double slopeB = (getCentre(b, along + 0.5) - getCentre(b, along - 0.5));
										crossings.add(new double[]{along, getCentre(a, along) + railA * RAIL_CENTRE, slopeA, slopeB});
										break;
									}
									previous = difference;
								}
							}
						}
					}
				}
			}
			return crossings;
		}

		private boolean isInFrogGap(double along, double lateral) {
			for (final double[] crossing : getCrossings()) {
				if (Math.abs(along - crossing[0]) < FROG_GAP && Math.abs(lateral - crossing[1]) < 0.4) {
					return true;
				}
			}
			return false;
		}

		/**
		 * Lateral position of an exit's track centre at a distance along the turnout.
		 */
		private double getCentre(int exit, double along) {
			return exit == 0 ? 0 : getLateral(exit, along) - getLateral(0, along);
		}

		/**
		 * A frog at each crossing, built from the rail style's own rail: the V-shaped nose where the two routes' rails meet
		 * just past the crossing, and a wing rail on each side that runs from the approaching rail out along the other route,
		 * leaving a flangeway gap between them.
		 */
		private void renderFrogs(ClientWorld clientWorld) {
			final RailObjModel model = models.get(0);
			final double y = nodeY + model.yOffset;
			for (final double[] crossing : getCrossings()) {
				final double along = crossing[0];
				final double lateral = crossing[1];
				final double[] slopes = {crossing[2], crossing[3]};
				final double bisector = (slopes[0] + slopes[1]) / 2;
				final double frogLateral = lateral + getLateral(0, along);
				final BlockPos blockPos = Init.newBlockPos(nodeX + fx * along + sx * frogLateral, nodeY + 0.5, nodeZ + fz * along + sz * frogLateral);
				final int light = LightmapTextureManager.pack(clientWorld.getLightLevel(LightType.getBlockMapped(), blockPos), clientWorld.getLightLevel(LightType.getSkyMapped(), blockPos));
				MainRenderer.scheduleRender(model.texture, false, QueuedRenderLayer.EXTERIOR, (graphicsHolder, offset) -> {
					for (int i = 0; i < 2; i++) {
						final double slope = slopes[i];
						final double otherSlope = slopes[1 - i];
						// Nose: this route's rail from just past the crossing point to the end of the gap, so the two form a V
						drawRailPiece(graphicsHolder, offset, model, light, y, along + FROG_NOSE_START, lateral + slope * FROG_NOSE_START, along + FROG_GAP, lateral + slope * FROG_GAP, true);
						// Wing rail: the rail approaching on this route's line, turned out alongside the other route's nose leg
						final double outward = Math.signum(otherSlope - bisector) * FLANGEWAY;
						final double startAlong = along - FROG_GAP;
						final double kinkAlong = along;
						final double endAlong = along + FROG_GAP + WING_LENGTH;
						drawRailPiece(graphicsHolder, offset, model, light, y, startAlong, lateral - slope * FROG_GAP, kinkAlong, lateral + outward, false);
						drawRailPiece(graphicsHolder, offset, model, light, y, kinkAlong, lateral + outward, endAlong, lateral + otherSlope * (FROG_GAP + WING_LENGTH) + outward, false);
					}
				});
			}
		}

		/**
		 * One straight piece of the style's rail between two points of the turnout frame (along, lateral).
		 *
		 * @param pointed narrow the piece to a point at its start, like a frog nose
		 */
		private void drawRailPiece(GraphicsHolder graphicsHolder, Vector3d offset, RailObjModel model, int light, double y, double along1, double lateral1, double along2, double lateral2, boolean pointed) {
			// Lateral positions are relative to the straight route, which may itself curve
			final double worldLateral1 = lateral1 + getLateral(0, along1);
			final double worldLateral2 = lateral2 + getLateral(0, along2);
			final double x1 = nodeX + fx * along1 + sx * worldLateral1;
			final double z1 = nodeZ + fz * along1 + sz * worldLateral1;
			final double x2 = nodeX + fx * along2 + sx * worldLateral2;
			final double z2 = nodeZ + fz * along2 + sz * worldLateral2;
			final double length = Math.sqrt((x2 - x1) * (x2 - x1) + (z2 - z1) * (z2 - z1));
			if (length < 0.05) {
				return;
			}
			final double dirX = (x2 - x1) / length;
			final double dirZ = (z2 - z1) / length;
			final double centreX = (x1 + x2) / 2;
			final double centreZ = (z1 + z2) / 2;
			model.rightRail.forEach(face -> face.draw(graphicsHolder, offset, corner -> {
				// The model's rail segment is 0.6 long; stretch it to the piece and centre it on the line
				final double t = corner[2] / 0.6;
				final double width = pointed ? Math.max(0.15, Math.min(1, t + 0.5)) : 1;
				return place(centreX, y, centreZ, dirX, dirZ, -dirZ, dirX, 0, new double[]{(corner[0] - RAIL_CENTRE) * width, corner[1], t * length}, 0);
			}, light));
		}

		/**
		 * The point machine stands beside the toe; its rods move with the blades of the first diverging route.
		 */
		private void renderPointMachine(ClientWorld clientWorld) {
			final RailObjModel machine = RailObjModel.getWhole(POINT_MACHINE_MODEL);
			final RailObjModel rods = RailObjModel.getWhole(POINT_MACHINE_ROD_MODEL);
			if (machine == null || rods == null) {
				return;
			}
			final BlockPos blockPos = Init.newBlockPos(machineX, nodeY + 0.5, machineZ);
			final int light = LightmapTextureManager.pack(clientWorld.getLightLevel(LightType.getBlockMapped(), blockPos), clientWorld.getLightLevel(LightType.getSkyMapped(), blockPos));
			// Model +x points away from the track
			final double awayX = sx * machineSide;
			final double awayZ = sz * machineSide;
			double setDiverging = 0;
			for (int exit = 1; exit < setAmounts.length; exit++) {
				setDiverging += setAmounts[exit];
			}
			final double rodShift = TOE_GAP * Math.min(1, setDiverging);
			MainRenderer.scheduleRender(machine.texture, false, QueuedRenderLayer.EXTERIOR, (graphicsHolder, offset) -> {
				machine.sleeper.forEach(face -> face.draw(graphicsHolder, offset, corner -> place(machineX, nodeY, machineZ, fx, fz, awayX, awayZ, 0, new double[]{corner[0] * MACHINE_SCALE, corner[1] * MACHINE_SCALE, corner[2] * MACHINE_SCALE}, 0), light));
				rods.sleeper.forEach(face -> face.draw(graphicsHolder, offset, corner -> place(machineX, nodeY, machineZ, fx, fz, awayX, awayZ, 0, corner, rodShift), light));
			});
		}

		/**
		 * Place a model corner (x across, y up, z along) on a track segment, optionally pushed sideways by {@code extraSideways}.
		 */
		private static double[] place(double centreX, double centreY, double centreZ, double segmentFx, double segmentFz, double segmentSx, double segmentSz, double slope, double[] corner, double extraSideways) {
			final double across = corner[0] + extraSideways;
			final double along = corner[2];
			return new double[]{
					centreX + segmentSx * across + segmentFx * along,
					centreY + corner[1] + slope * along,
					centreZ + segmentSz * across + segmentFz * along,
			};
		}
	}
}
