package org.mtr.mod.render;

import org.mtr.core.data.Points;
import org.mtr.core.data.Position;
import org.mtr.core.data.Rail;
import org.mtr.core.data.TransportMode;
import org.mtr.libraries.it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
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
	 * How far an open blade swings away at its tip, and how long its tip takes to reach full thickness (as in Real Train Mod).
	 */
	private static final double BLADE_OPEN = 0.45;
	private static final double BLADE_INSET = 0.07;
	private static final double BLADE_TAPER = 1.5;
	private static final double BLADE_TIP_FRACTION = 0.1;
	private static final double RAIL_CENTRE = 0.752;
	private static final double OWN_SLEEPERS_SPREAD = 0.3;
	/**
	 * A frog replaces each crossing rail from this far before the crossing point to this far after it.
	 * Its nose begins where its two legs are a rail head apart; the wing rails run past the nose and flare out at their ends.
	 */
	private static final double FROG_APPROACH = 1.2;
	private static final double FROG_NOSE_LENGTH = 1.6;
	private static final double RAIL_HEAD = 0.07;
	private static final double FLANGEWAY = 0.12;
	private static final double WING_LENGTH = 1.2;
	private static final double WING_FLARE = 0.1;
	private static final double WING_FLARE_LENGTH = 0.4;
	private static final double MIN_FROG_SINE = 0.05;
	private static final double MAX_FROG_SINE = 0.9;
	private static final double CHECK_CLEARANCE = 0.4;
	private static final double CHECK_FLARE_WIDTH = 0.08;
	private static final double CHECK_HEIGHT = 0.85;
	private static final double CHECK_FLARE = 0.3;
	private static final double CHECK_LENGTH = 2.4;
	private static final double CHECK_OFFSET = 0.13;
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
		/**
		 * Blades start this far from the toe; before that only the rails that don't move are drawn.
		 */
		private final double bladeTip;
		private final double machineSide;
		private final double machineX;
		private final double machineZ;
		private ObjectArrayList<Frog> frogs;
		private ObjectArrayList<RailLine> railLines;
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
					final double relative = getSeparation(0, exit);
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
			double shortestRoute = Double.MAX_VALUE;
			for (int exit = 1; exit < exitCount; exit++) {
				shortestRoute = Math.min(shortestRoute, lengths[exit]);
			}
			bladeTip = BLADE_TIP_FRACTION * (shortestRoute == Double.MAX_VALUE ? 10 : shortestRoute);

			// The point machine goes on the side away from the first diverging route, unless something is in the way there
			final double preferredSide = sides.length > 1 && sides[1] != 0 ? -sides[1] : 1;
			machineSide = isMachineSpaceFree(preferredSide) || !isMachineSpaceFree(-preferredSide) ? preferredSide : -preferredSide;
			// Beside the blade tips, where its rods drive the blades
			final double machineAlong = bladeTip + 0.3;
			final double lateral = machineSide * (RAIL_CENTRE + MACHINE_OFFSET + getMaxSpreadOnSide(machineSide, machineAlong));
			machineX = nodeX + fx * machineAlong + sx * lateral;
			machineZ = nodeZ + fz * machineAlong + sz * lateral;
		}

		/**
		 * Whether this route's rail on this side faces another route leaving the same toe, so it is a blade.
		 * In a three-way turnout with both routes on one side, the middle route has a blade on each side.
		 */
		private boolean isBlade(int exit, double turnoutSide) {
			for (int other = 0; other < sides.length; other++) {
				if (other != exit && getSeparation(exit, other) * turnoutSide > 0.25) {
					return true;
				}
			}
			return false;
		}

		/**
		 * How far route {@code other} lies to the side of route {@code exit} where the two are furthest apart. Not just at
		 * their ends: two routes curving the same way can end the same distance out to the side (one further along) and
		 * still leave the toe on different sides.
		 */
		private double getSeparation(int exit, int other) {
			if (separations == null) {
				separations = new double[centreLines.size()][centreLines.size()];
				for (int i = 0; i < centreLines.size(); i++) {
					for (int j = 0; j < centreLines.size(); j++) {
						separations[i][j] = i == j ? 0 : measureSeparation(i, j);
					}
				}
			}
			return separations[exit][other];
		}

		@Nullable
		private double[][] separations;

		/**
		 * @return how far along the turnout the first frog on this route's rail on this side begins (its approach), or
		 * infinity if there is none
		 */
		private double getFirstFrogAlong(int exit, double turnoutSide) {
			final RailLine rail = getRailLine(exit, turnoutSide);
			double first = Double.MAX_VALUE;
			for (final Frog frog : getFrogs()) {
				if (frog.rails[0] == rail || frog.rails[1] == rail) {
					first = Math.min(first, frog.pu - frog.approach);
				}
			}
			return first;
		}

		/**
		 * @return the route whose rail a blade on this side of route {@code exit} closes against (the nearest route on that
		 * side), or {@code -1}
		 */
		private int getPartner(int exit, double turnoutSide) {
			int partner = -1;
			double nearest = Double.MAX_VALUE;
			for (int other = 0; other < sides.length; other++) {
				final double separation = other == exit ? 0 : getSeparation(exit, other) * turnoutSide;
				if (separation > 0.25 && separation < nearest) {
					nearest = separation;
					partner = other;
				}
			}
			return partner;
		}

		private double measureSeparation(int exit, int other) {
			final double end = Math.max(lastAlong(exit), lastAlong(other));
			double separation = 0;
			for (double along = 0; along <= end + 0.25; along += 0.5) {
				final double difference = getLateral(other, along) - getLateral(exit, along);
				if (Math.abs(difference) > Math.abs(separation)) {
					separation = difference;
				}
			}
			return separation;
		}

		private double lastAlong(int exit) {
			final ObjectArrayList<double[]> centreLine = centreLines.get(exit);
			return centreLine.isEmpty() ? 0 : centreLine.get(centreLine.size() - 1)[0];
		}

		/**
		 * Real Train Mod's blade curve: how far along its swing the blade has closed up, from the tip (0) to the middle of the route (1).
		 */
		private static double bladeSigmoid(double x) {
			final double scaled = x * 3.5;
			return scaled / Math.sqrt(1 + scaled * scaled) * 0.75 + 0.25;
		}

		private boolean isMachineSpaceFree(double machineSide) {
			final ClientWorld clientWorld = MinecraftClient.getInstance().getWorldMapped();
			if (clientWorld == null) {
				return true;
			}
			final double lateral = machineSide * (RAIL_CENTRE + MACHINE_OFFSET);
			for (double along = bladeTip - 0.6; along <= bladeTip + 1.2; along += 0.9) {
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

						// Rails, as Real Train Mod draws them: a route's rail that faces another route is a blade. It is left out up to the
						// blade tip, where only the other route's rail is drawn, and when its route isn't set it swings away from that rail,
						// most at the tip and dying away towards the middle of the route.
						for (int railSide = -1; railSide <= 1; railSide += 2) {
							final double turnoutSide = railSide * localToTurnoutSide;
							final boolean isBlade = isBlade(exitIndex, turnoutSide);
							if (isBlade && centreAlong < bladeTip) {
								continue;
							}
							// Leave a flangeway gap where this rail crosses another route's rail; the frog is drawn there instead
							if (isInFrogGap(exitIndex, turnoutSide, getCentreIndex(exitIndex, centreAlong))) {
								continue;
							}
							// Swing towards this route's own centre, away from the rail it closes against
							final double open = isBlade ? -turnoutSide * BLADE_OPEN * (1 - setAmounts[exitIndex]) : 0;
							// Even when closed, the blade lies beside the rail it closes against rather than on top of it
							final double inset = isBlade ? -turnoutSide * BLADE_INSET : 0;
							// The rail the blade closes against belongs to the route beside it, which pulls away from this route: the
							// blade follows that rail and only eases back onto its own route towards the end of the blade
							final int partner = isBlade ? getPartner(exitIndex, turnoutSide) : -1;
							// Not into a frog on this rail: the frog is drawn where the rail really runs
							final double contactLength = Math.max(0.5, Math.min(getFirstFrogAlong(exitIndex, turnoutSide) - bladeTip, Math.min(bladeLength, Math.max(2, lengths[exitIndex] / 2))));
							// The blade's swing dies away by the middle of the route, or before a frog on this rail if that comes first,
							// so it meets the frog's rails where they really run
							final double halfLength = Math.max(bladeTip + 0.5, Math.min(Math.max(2, lengths[exitIndex] / 2), isBlade ? getFirstFrogAlong(exitIndex, turnoutSide) : Double.MAX_VALUE));
							final double modelRailCentre = railSide * RAIL_CENTRE;
							(railSide < 0 ? model.leftRail : model.rightRail).forEach(face -> face.draw(graphicsHolder, offset, corner -> {
								final double[] tapered = corner.clone();
								final double alongCorner = centreAlong + corner[2];
								if (isBlade) {
									// The tip thins on the side away from the rail it closes against
									final double thickness = Math.max(0.2, Math.min(1, (alongCorner - bladeTip) / BLADE_TAPER));
									final double fromCentre = corner[0] - modelRailCentre;
									if (fromCentre * localToTurnoutSide * -turnoutSide > 0) {
										tapered[0] = modelRailCentre + fromCentre * thickness;
									}
								}
								final double[] placed = place(centreX, centreY, centreZ, segmentFx, segmentFz, segmentSx, segmentSz, slope, tapered, 0);
								if (isBlade) {
									final double along = (placed[0] - nodeX) * fx + (placed[2] - nodeZ) * fz;
									final double amount = along > halfLength ? 0 : open * (1 - bladeSigmoid(along / halfLength)) + inset * (1 - along / halfLength) + (partner < 0 ? 0 : (getLateral(partner, along) - getLateral(exitIndex, along)) * (1 - smoothStep((along - bladeTip) / contactLength)));
									placed[0] += sx * amount;
									placed[2] += sz * amount;
									// Sit the blade's foot just under the other rail's, so the two don't flicker where they overlap
									placed[1] -= 0.004;
								}
								return placed;
							}, light));
						}
					});
				}, 0.5, 0, 0);
			}
		}

		/**
		 * A rail, or another line parallel to a route's centre, traced along its route in the turnout frame (along, across),
		 * with the distance along the line at each point. Offsets are measured square to the route, so curves and steep routes are exact.
		 */
		private static final class RailLine {

			private final int exit;
			private final double side;
			private final double[] u;
			private final double[] v;
			private final double[] s;

			private RailLine(ObjectArrayList<double[]> centreLine, int exit, double side, double offset) {
				this.exit = exit;
				this.side = side;
				final int count = centreLine.size();
				u = new double[count];
				v = new double[count];
				s = new double[count];
				for (int i = 0; i < count; i++) {
					final double[] previous = centreLine.get(Math.max(0, i - 1));
					final double[] next = centreLine.get(Math.min(count - 1, i + 1));
					double tu = next[0] - previous[0];
					double tv = next[1] - previous[1];
					final double length = Math.sqrt(tu * tu + tv * tv);
					if (length > 1E-9) {
						tu /= length;
						tv /= length;
					} else {
						tu = 1;
						tv = 0;
					}
					u[i] = centreLine.get(i)[0] - tv * offset;
					v[i] = centreLine.get(i)[1] + tu * offset;
					s[i] = i == 0 ? 0 : s[i - 1] + Math.sqrt((u[i] - u[i - 1]) * (u[i] - u[i - 1]) + (v[i] - v[i - 1]) * (v[i] - v[i - 1]));
				}
			}

			/**
			 * @return {along, across, direction along, direction across} at this distance along the line
			 */
			private double[] at(double distance) {
				if (u.length < 2) {
					return new double[]{u.length == 0 ? 0 : u[0], v.length == 0 ? 0 : v[0], 1, 0};
				}
				int i = 1;
				while (i < u.length - 1 && s[i] < distance) {
					i++;
				}
				final double du = u[i] - u[i - 1];
				final double dv = v[i] - v[i - 1];
				final double length = Math.max(1E-9, Math.sqrt(du * du + dv * dv));
				final double t = (distance - s[i - 1]) / length;
				return new double[]{u[i - 1] + du * t, v[i - 1] + dv * t, du / length, dv / length};
			}

			/**
			 * Distance along the line level with a point of the route's centre line, found by the centre point's index.
			 */
			private double distanceAtIndex(double index) {
				final int i = Math.max(0, Math.min(s.length - 2, (int) Math.floor(index)));
				return s.length < 2 ? 0 : s[i] + (s[i + 1] - s[i]) * (index - i);
			}

			/**
			 * @return how far this point is from the line
			 */
			private double distanceFrom(double pu, double pv) {
				double nearest = Double.MAX_VALUE;
				for (int i = 1; i < u.length; i++) {
					final double du = u[i] - u[i - 1];
					final double dv = v[i] - v[i - 1];
					final double lengthSquared = du * du + dv * dv;
					final double t = lengthSquared < 1E-12 ? 0 : Math.max(0, Math.min(1, ((pu - u[i - 1]) * du + (pv - v[i - 1]) * dv) / lengthSquared));
					final double eu = u[i - 1] + du * t - pu;
					final double ev = v[i - 1] + dv * t - pv;
					nearest = Math.min(nearest, eu * eu + ev * ev);
				}
				return Math.sqrt(nearest);
			}

			/**
			 * @return the distance along the line at the point nearest this point
			 */
			private double project(double pu, double pv) {
				double nearest = Double.MAX_VALUE;
				double distance = 0;
				for (int i = 1; i < u.length; i++) {
					final double du = u[i] - u[i - 1];
					final double dv = v[i] - v[i - 1];
					final double lengthSquared = du * du + dv * dv;
					final double t = lengthSquared < 1E-12 ? 0 : Math.max(0, Math.min(1, ((pu - u[i - 1]) * du + (pv - v[i - 1]) * dv) / lengthSquared));
					final double eu = u[i - 1] + du * t - pu;
					final double ev = v[i - 1] + dv * t - pv;
					if (eu * eu + ev * ev < nearest) {
						nearest = eu * eu + ev * ev;
						distance = s[i - 1] + (s[i] - s[i - 1]) * t;
					}
				}
				return distance;
			}
		}

		/**
		 * Where a rail of one route crosses a rail of another: the crossing point, where it is along each rail and each rail's direction there,
		 * and how far the frog reaches back along the rails and forward past the crossing.
		 */
		private static final class Frog {

			private final RailLine[] rails;
			private final double[] distances;
			private final double[][] directions;
			private final double pu;
			private final double pv;
			private final double sine;
			private double approach = FROG_APPROACH;
			private double nose = FROG_NOSE_LENGTH;

			private Frog(RailLine rail1, RailLine rail2, double distance1, double distance2, double pu, double pv) {
				rails = new RailLine[]{rail1, rail2};
				distances = new double[]{distance1, distance2};
				directions = new double[][]{rail1.at(distance1), rail2.at(distance2)};
				this.pu = pu;
				this.pv = pv;
				sine = Math.abs(directions[0][2] * directions[1][3] - directions[0][3] * directions[1][2]);
			}

			private double distanceOn(RailLine rail) {
				return rails[0] == rail ? distances[0] : rails[1] == rail ? distances[1] : Double.NaN;
			}
		}

		private ObjectArrayList<RailLine> getRailLines() {
			if (railLines == null) {
				railLines = new ObjectArrayList<>();
				for (int exit = 0; exit < sides.length; exit++) {
					for (int side = -1; side <= 1; side += 2) {
						railLines.add(new RailLine(centreLines.get(exit), exit, side, side * RAIL_CENTRE));
					}
				}
			}
			return railLines;
		}

		private RailLine getRailLine(int exit, double side) {
			return getRailLines().get(exit * 2 + (side > 0 ? 1 : 0));
		}

		/**
		 * Every place past the blades where a rail of one route crosses a rail of another, at a real angle.
		 */
		private ObjectArrayList<Frog> getFrogs() {
			if (frogs == null) {
				frogs = new ObjectArrayList<>();
				final ObjectArrayList<RailLine> lines = getRailLines();
				final double firstAlong = bladeTip + BLADE_TAPER;
				for (int i = 0; i < lines.size(); i++) {
					for (int j = i + 1; j < lines.size(); j++) {
						final RailLine line1 = lines.get(i);
						final RailLine line2 = lines.get(j);
						if (line1.exit == line2.exit) {
							continue;
						}
						for (int a = 1; a < line1.u.length; a++) {
							for (int b = 1; b < line2.u.length; b++) {
								final double au = line1.u[a] - line1.u[a - 1];
								final double av = line1.v[a] - line1.v[a - 1];
								final double bu = line2.u[b] - line2.u[b - 1];
								final double bv = line2.v[b] - line2.v[b - 1];
								final double denominator = au * bv - av * bu;
								if (Math.abs(denominator) < 1E-9) {
									continue;
								}
								final double wu = line2.u[b - 1] - line1.u[a - 1];
								final double wv = line2.v[b - 1] - line1.v[a - 1];
								final double t = (wu * bv - wv * bu) / denominator;
								final double r = (wu * av - wv * au) / denominator;
								if (t < 0 || t >= 1 || r < 0 || r >= 1) {
									continue;
								}
								final double pu = line1.u[a - 1] + au * t;
								final double pv = line1.v[a - 1] + av * t;
								final Frog frog = new Frog(line1, line2, line1.s[a - 1] + (line1.s[a] - line1.s[a - 1]) * t, line2.s[b - 1] + (line2.s[b] - line2.s[b - 1]) * r, pu, pv);
								// Rails that only touch where the routes leave the toe together, or meet almost square, get no frog
								if (pu >= firstAlong && frog.sine > MIN_FROG_SINE && frog.sine < MAX_FROG_SINE) {
									frogs.add(frog);
								}
							}
						}
					}
				}
				// Each frog reaches as far as a real one would, but no further than halfway to the next frog on either of its rails, and not into the blades
				for (final Frog frog : frogs) {
					for (int i = 0; i < 2; i++) {
						final RailLine rail = frog.rails[i];
						for (int k = 0; k < rail.u.length; k++) {
							if (rail.u[k] >= firstAlong) {
								frog.approach = Math.min(frog.approach, frog.distances[i] - rail.s[k]);
								break;
							}
						}
					}
					for (final Frog other : frogs) {
						if (other != frog) {
							for (int i = 0; i < 2; i++) {
								final double otherDistance = other.distanceOn(frog.rails[i]);
								if (!Double.isNaN(otherDistance)) {
									final double gap = otherDistance - frog.distances[i];
									if (gap > 0) {
										frog.nose = Math.min(frog.nose, gap / 2);
									} else {
										frog.approach = Math.min(frog.approach, -gap / 2);
									}
								}
							}
						}
					}
					frog.approach = Math.max(0, frog.approach);
				}
			}
			return frogs;
		}

		/**
		 * Whether the rail segment of a route centred level with this point of its centre line is replaced by a frog.
		 */
		private boolean isInFrogGap(int exit, double turnoutSide, double centreIndex) {
			final RailLine rail = getRailLine(exit, turnoutSide);
			final double distance = rail.distanceAtIndex(centreIndex);
			for (final Frog frog : getFrogs()) {
				final double frogDistance = frog.distanceOn(rail);
				if (!Double.isNaN(frogDistance) && distance - 0.25 >= frogDistance - frog.approach && distance + 0.25 <= frogDistance + frog.nose) {
					return true;
				}
			}
			return false;
		}

		/**
		 * Index (with fraction) of the point of a route's centre line at this distance along the turnout.
		 */
		private double getCentreIndex(int exit, double along) {
			final ObjectArrayList<double[]> centreLine = centreLines.get(exit);
			for (int i = 1; i < centreLine.size(); i++) {
				if (along <= centreLine.get(i)[0]) {
					final double span = centreLine.get(i)[0] - centreLine.get(i - 1)[0];
					return i - 1 + (span < 1E-9 ? 0 : Math.max(0, (along - centreLine.get(i - 1)[0]) / span));
				}
			}
			return Math.max(0, centreLine.size() - 1);
		}

		/**
		 * Lateral position of an exit's track centre at a distance along the turnout.
		 */
		private double getCentre(int exit, double along) {
			return exit == 0 ? 0 : getLateral(exit, along) - getLateral(0, along);
		}

		/**
		 * A frog at each crossing, built from the rail style's own rail, as in a real crossing: each rail runs on as one leg of the V-shaped nose;
		 * the rail approaching on each line becomes a wing rail, bent out at the throat to run a flangeway away from the other line's nose leg,
		 * and flared away at its end.
		 */
		private void renderFrogs(ClientWorld clientWorld) {
			final RailObjModel model = models.get(0);
			final double y = nodeY + model.yOffset;
			for (final Frog frog : getFrogs()) {
				final BlockPos blockPos = Init.newBlockPos(nodeX + fx * frog.pu + sx * frog.pv, nodeY + 0.5, nodeZ + fz * frog.pu + sz * frog.pv);
				final int light = LightmapTextureManager.pack(clientWorld.getLightLevel(LightType.getBlockMapped(), blockPos), clientWorld.getLightLevel(LightType.getSkyMapped(), blockPos));
				// The nose begins where its legs are a rail head apart
				final double noseStart = Math.min(frog.nose * 0.5, Math.max(0.1, RAIL_HEAD / frog.sine));
				final ObjectArrayList<double[]> pieces = new ObjectArrayList<>();
				final ObjectArrayList<double[]> pointedPieces = new ObjectArrayList<>();
				for (int i = 0; i < 2; i++) {
					final RailLine rail = frog.rails[i];
					final double distance = frog.distances[i];
					final double[] other = frog.directions[1 - i];
					final double[] own = frog.directions[i];
					// Nose leg: this rail itself, from the nose point to the end of the frog
					addPieces(rail, distance + noseStart, distance + frog.nose, pointedPieces, pieces);
					// Wing rail: this rail up to where it is a flangeway from the other line, then alongside the other leg, then flared away
					final double throat = Math.min(frog.approach, FLANGEWAY / frog.sine);
					addPieces(rail, distance - frog.approach, distance - throat, null, pieces);
					final double[] knuckle = rail.at(distance - throat);
					double outU = -other[3];
					double outV = other[2];
					if (outU * own[2] + outV * own[3] > 0) {
						outU = -outU;
						outV = -outV;
					}
					final double alongOther = (knuckle[0] - frog.pu) * other[2] + (knuckle[1] - frog.pv) * other[3];
					final double wingLength = Math.max(0, Math.min(noseStart + WING_LENGTH, frog.nose - WING_FLARE_LENGTH) - alongOther);
					final double endU = knuckle[0] + other[2] * wingLength;
					final double endV = knuckle[1] + other[3] * wingLength;
					pieces.add(new double[]{knuckle[0], knuckle[1], endU, endV});
					pieces.add(new double[]{endU, endV, endU + other[2] * WING_FLARE_LENGTH + outU * WING_FLARE, endV + other[3] * WING_FLARE_LENGTH + outV * WING_FLARE});
				}
				MainRenderer.scheduleRender(model.texture, false, QueuedRenderLayer.EXTERIOR, (graphicsHolder, offset) -> {
					pieces.forEach(piece -> drawRawPiece(graphicsHolder, offset, model, light, y, piece[0], piece[1], piece[2], piece[3], false, 1));
					pointedPieces.forEach(piece -> drawRawPiece(graphicsHolder, offset, model, light, y, piece[0], piece[1], piece[2], piece[3], true, 1));
				});
			}
			renderCheckRails(clientWorld, model, y);
		}

		/**
		 * Short straight pieces following a line between two distances along it; the first goes in {@code firstPieces} if given.
		 */
		private static void addPieces(RailLine line, double start, double end, @Nullable ObjectArrayList<double[]> firstPieces, ObjectArrayList<double[]> pieces) {
			if (end - start < 0.05) {
				return;
			}
			final int steps = (int) Math.ceil((end - start) / 0.4);
			for (int j = 0; j < steps; j++) {
				final double[] from = line.at(start + (end - start) * j / steps);
				final double[] to = line.at(start + (end - start) * (j + 1) / steps);
				(j == 0 && firstPieces != null ? firstPieces : pieces).add(new double[]{from[0], from[1], to[0], to[1]});
			}
		}

		/**
		 * Check rails: inside the running rail opposite each frog, on every route through it, holding the wheels away from the frog nose.
		 * Check rails on the same rail that would overlap become one; a check rail is left out wherever it would meet the blades,
		 * a frog on its own rail, or another route's rails.
		 */
		private void renderCheckRails(ClientWorld clientWorld, RailObjModel model, double y) {
			// Key: exit * 2 + (check rail side > 0 ? 1 : 0); value: list of {start, end} along the check rail line
			final Int2ObjectOpenHashMap<ObjectArrayList<double[]>> ranges = new Int2ObjectOpenHashMap<>();
			final Int2ObjectOpenHashMap<RailLine> checkLines = new Int2ObjectOpenHashMap<>();
			for (final Frog frog : getFrogs()) {
				for (int i = 0; i < 2; i++) {
					final int exit = frog.rails[i].exit;
					final double checkSide = -frog.rails[i].side;
					final int key = exit * 2 + (checkSide > 0 ? 1 : 0);
					final RailLine checkLine = checkLines.computeIfAbsent(key, k -> new RailLine(centreLines.get(exit), exit, checkSide, checkSide * (RAIL_CENTRE - CHECK_OFFSET)));
					final double middle = checkLine.project(frog.pu, frog.pv) + frog.nose / 2;
					double start = middle - CHECK_LENGTH / 2;
					double end = middle + CHECK_LENGTH / 2;
					final ObjectArrayList<double[]> list = ranges.computeIfAbsent(key, k -> new ObjectArrayList<>());
					// Join any check rail this one overlaps
					for (int j = list.size() - 1; j >= 0; j--) {
						final double[] range = list.get(j);
						if (range[0] <= end && range[1] >= start) {
							start = Math.min(start, range[0]);
							end = Math.max(end, range[1]);
							list.remove(j);
						}
					}
					list.add(new double[]{start, end});
				}
			}
			ranges.forEach((key, list) -> {
				final RailLine checkLine = checkLines.get((int) key);
				final RailLine runningRail = getRailLine(checkLine.exit, checkLine.side);
				for (final double[] range : list) {
					// Draw each clear stretch of the range
					final double step = 0.2;
					double runStart = Double.NaN;
					for (double distance = range[0]; distance <= range[1] + step; distance += step) {
						final boolean clear = distance <= range[1] && isCheckRailClear(checkLine, runningRail, distance);
						if (clear && Double.isNaN(runStart)) {
							runStart = distance;
						} else if (!clear && !Double.isNaN(runStart)) {
							drawCheckRail(clientWorld, model, y, checkLine, runStart, distance - step);
							runStart = Double.NaN;
						}
					}
				}
			});
		}

		private boolean isCheckRailClear(RailLine checkLine, RailLine runningRail, double distance) {
			final double[] point = checkLine.at(distance);
			if (point[0] < bladeLength + 0.3) {
				return false;
			}
			// Not where its own running rail is part of a frog
			final double runningDistance = runningRail.project(point[0], point[1]);
			for (final Frog frog : getFrogs()) {
				final double frogDistance = frog.distanceOn(runningRail);
				if (!Double.isNaN(frogDistance) && runningDistance > frogDistance - frog.approach - 0.2 && runningDistance < frogDistance + frog.nose + 0.2) {
					return false;
				}
			}
			// Not near any other route's rails
			for (final RailLine line : getRailLines()) {
				if (line.exit != checkLine.exit && line.distanceFrom(point[0], point[1]) < CHECK_CLEARANCE) {
					return false;
				}
			}
			return true;
		}

		private void drawCheckRail(ClientWorld clientWorld, RailObjModel model, double y, RailLine checkLine, double start, double end) {
			if (end - start < 0.8) {
				return;
			}
			final int steps = (int) Math.ceil((end - start) / 0.4);
			final double[][] points = new double[steps + 1][];
			for (int j = 0; j <= steps; j++) {
				final double distance = start + (end - start) * j / steps;
				final double[] point = checkLine.at(distance);
				// Both ends flare away from the running rail, to lead the wheels in
				final double fromEnd = Math.min(distance - start, end - distance);
				final double flare = fromEnd < CHECK_FLARE ? -checkLine.side * CHECK_FLARE_WIDTH * (1 - fromEnd / CHECK_FLARE) : 0;
				points[j] = new double[]{point[0] - point[3] * flare, point[1] + point[2] * flare};
			}
			final double[] middle = checkLine.at((start + end) / 2);
			final BlockPos blockPos = Init.newBlockPos(nodeX + fx * middle[0] + sx * middle[1], nodeY + 0.5, nodeZ + fz * middle[0] + sz * middle[1]);
			final int light = LightmapTextureManager.pack(clientWorld.getLightLevel(LightType.getBlockMapped(), blockPos), clientWorld.getLightLevel(LightType.getSkyMapped(), blockPos));
			MainRenderer.scheduleRender(model.texture, false, QueuedRenderLayer.EXTERIOR, (graphicsHolder, offset) -> {
				for (int j = 0; j < steps; j++) {
					drawRawPiece(graphicsHolder, offset, model, light, y, points[j][0], points[j][1], points[j + 1][0], points[j + 1][1], false, CHECK_HEIGHT);
				}
			});
		}

		/**
		 * One straight piece of the style's rail between two points of the turnout frame (along, across).
		 */
		private void drawRawPiece(GraphicsHolder graphicsHolder, Vector3d offset, RailObjModel model, int light, double y, double u1, double v1, double u2, double v2, boolean pointed, double heightScale) {
			final double x1 = nodeX + fx * u1 + sx * v1;
			final double z1 = nodeZ + fz * u1 + sz * v1;
			final double x2 = nodeX + fx * u2 + sx * v2;
			final double z2 = nodeZ + fz * u2 + sz * v2;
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
				return place(centreX, y, centreZ, dirX, dirZ, -dirZ, dirX, 0, new double[]{(corner[0] - RAIL_CENTRE) * width, corner[1] * heightScale, t * length}, 0);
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
			final double rodShift = BLADE_OPEN * 0.5 * Math.min(1, setDiverging);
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
