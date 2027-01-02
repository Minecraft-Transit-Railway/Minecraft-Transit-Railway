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
	// A real switch opens about 160 mm at the tip; a little more so it reads in game
	private static final double BLADE_OPEN = 0.2;
	private static final double BLADE_INSET = 0.07;
	private static final double BLADE_TAPER = 1.5;
	/**
	 * Every blade starts just past the toe, where its route parts from the stock rail; its heel is where its own route has
	 * pulled a rail head and a flangeway clear of the stock rail. Blade length follows from the geometry, not from the
	 * routes' total length.
	 */
	private static final double BLADE_TIP = 0.3;
	private static final double HEEL_SPREAD = 0.25;
	private static final double MIN_BLADE_LENGTH = 1;
	private static final double MAX_BLADE_LENGTH = 12;
	private static final double RAIL_CENTRE = 0.752;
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
	// How far a stretcher bar reaches past each blade
	private static final double STRETCHER_OVERHANG = 0.08;
	// The steel part of the point machine's texture
	private static final float ROD_U1 = 0.52F;
	private static final float ROD_V1 = 0.02F;
	private static final float ROD_U2 = 0.73F;
	private static final float ROD_V2 = 0.23F;
	private static final String POINT_MACHINE_MODEL = "mtr:models/points/point_machine.obj";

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
		/**
		 * Blades start this far from the toe; before that only the rails that don't move are drawn.
		 */
		private final double bladeTip;
		/**
		 * The through route: the one that leaves the toe straightest. Its sleepers become the bearers, and the other routes are measured from it.
		 */
		private final int mainExit;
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
					centreLine.add(new double[]{x * fx + z * fz, x * sx + z * sz, (y1 + y2) / 2});
				}, 0.5, 0, 0);
				centreLine.sort((a, b) -> Double.compare(a[0], b[0]));
				centreLines.add(centreLine);
			}
			int straightest = 0;
			double straightestBend = Double.MAX_VALUE;
			for (int exit = 0; exit < exitCount; exit++) {
				final double along = Math.max(1, Math.min(6, lastAlong(exit)));
				final double bend = Math.abs(getLateral(exit, along)) / along;
				if (bend < straightestBend - 1E-3) {
					straightestBend = bend;
					straightest = exit;
				}
			}
			mainExit = straightest;
			sides = new double[exitCount];
			spreads = new double[exitCount];
			lengths = new double[exitCount];
			setAmounts = new double[exitCount];
			final double progress = smoothStep(points.getThrowProgress(millis));
			double longest = 0;
			for (int exit = 0; exit < exitCount; exit++) {
				final Position end = points.getExitEnd(exit);
				final double ex = end.getX() + 0.5 - nodeX;
				final double ez = end.getZ() + 0.5 - nodeZ;
				final double sideways = ex * sx + ez * sz;
				sides[exit] = exit == mainExit || Math.abs(sideways) < 0.25 ? 0 : sideways > 0 ? 1 : -1;
				if (exit != mainExit) {
					final double relative = getSeparation(mainExit, exit);
					if (Math.abs(relative) >= 0.25) {
						sides[exit] = relative > 0 ? 1 : -1;
					}
				}
				spreads[exit] = Math.abs(sideways);
				lengths[exit] = Math.max(1, ex * fx + ez * fz);
				setAmounts[exit] = (points.getCurrentExit() == exit ? 1 - progress : 0) + (points.getTargetExit() == exit ? progress : 0);
				if (exit != mainExit) {
					longest = Math.max(longest, findSpreadDistance(exit, SEPARATE_SLEEPERS_SPREAD));
				}
			}
			turnoutLength = Math.max(2, longest);
			bladeTip = BLADE_TIP;

			// The point machine goes on the side away from the first diverging route, unless something is in the way there
			double firstSide = 0;
			for (int exit = 0; exit < exitCount && firstSide == 0; exit++) {
				firstSide = sides[exit];
			}
			final double preferredSide = firstSide != 0 ? -firstSide : 1;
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
		 * @return the route whose rail on this side is the stock rail a blade of route {@code exit} on this side closes
		 * against, or {@code -1}. That is the nearest route on that side whose own rail there is not a blade: with two routes
		 * on one side (a three-way turnout) both blades on that side close against the same outer stock rail, never against
		 * each other.
		 */
		private int getPartner(int exit, double turnoutSide) {
			int partner = -1;
			double nearest = Double.MAX_VALUE;
			for (int other = 0; other < sides.length; other++) {
				final double separation = other == exit ? 0 : getSeparation(exit, other) * turnoutSide;
				if (separation > 0.25 && separation < nearest && !isBlade(other, turnoutSide)) {
					nearest = separation;
					partner = other;
				}
			}
			return partner;
		}

		/**
		 * Where a blade's heel is: where its own route has pulled {@link #HEEL_SPREAD} clear of the stock rail, but always
		 * short of the first frog on that rail, so a blade never runs into a crossing.
		 */
		private double getHeel(int exit, double turnoutSide) {
			final int key = exit * 2 + (turnoutSide > 0 ? 1 : 0);
			if (heels == null) {
				heels = new double[sides.length * 2];
				java.util.Arrays.fill(heels, Double.NaN);
			}
			if (Double.isNaN(heels[key])) {
				final int partner = getPartner(exit, turnoutSide);
				double clear = bladeTip + MAX_BLADE_LENGTH;
				if (partner >= 0) {
					for (double along = bladeTip; along < bladeTip + MAX_BLADE_LENGTH; along += 0.25) {
						if (Math.abs(getLateral(exit, along) - getLateral(partner, along)) >= HEEL_SPREAD) {
							clear = along;
							break;
						}
					}
				}
				final double frog = getFirstFrogAlong(exit, turnoutSide) - 0.3;
				heels[key] = Math.max(bladeTip + 0.5, Math.min(Math.max(bladeTip + MIN_BLADE_LENGTH, clear), frog));
			}
			return heels[key];
		}

		@Nullable
		private double[] heels;

		/**
		 * The furthest any blade reaches: check rails stay beyond it
		 */
		private double getSwitchEnd() {
			double end = bladeTip;
			for (int exit = 0; exit < sides.length; exit++) {
				for (int side = -1; side <= 1; side += 2) {
					if (isBlade(exit, side)) {
						end = Math.max(end, getHeel(exit, side));
					}
				}
			}
			return end;
		}

		/**
		 * Which side route {@code other} leaves route {@code exit} on, and how far apart they get. The side is where they
		 * first part, and only where both routes still exist: beyond a route's end its last point would be compared with
		 * wherever the longer route has wandered off to, which can lie on the other side.
		 */
		private double measureSeparation(int exit, int other) {
			final double end = Math.min(lastAlong(exit), lastAlong(other));
			double side = 0;
			double furthest = 0;
			for (double along = 0; along <= end; along += 0.25) {
				final double difference = getLateral(other, along) - getLateral(exit, along);
				if (side == 0 && Math.abs(difference) > 0.3) {
					side = Math.signum(difference);
				}
				furthest = Math.max(furthest, Math.abs(difference));
			}
			if (side == 0) {
				final double difference = getLateral(other, end) - getLateral(exit, end);
				return difference;
			}
			return side * furthest;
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

		/**
		 * How far a blade is pushed sideways from where its own route's rail runs, modelled on a real flexible switch:
		 * <ul>
		 * <li>The stock rail (the rail of the route beside it) never moves and is never bent.</li>
		 * <li>A closed blade is its own route's rail: it gives that route its gauge. Where the two routes still run together it
		 * can't sit on the stock rail, so it lies tight inside it, a rail head's width in (the planed tip tucked under the
		 * stock rail's head), until its own route has pulled away from the stock rail by that much.</li>
		 * <li>An open blade is pushed inwards by the switch opening at the tip. The blade is clamped at its heel, so it bends
		 * like a cantilever: the opening shrinks towards the heel and the blade meets its closure rail with no kink.</li>
		 * <li>Both blades are joined by stretcher bars, so they always move together; the rods use this same offset.</li>
		 * </ul>
		 */
		private double getBladeOffset(int exit, double turnoutSide, double along) {
			final double nominal = getLateral(exit, along) + turnoutSide * RAIL_CENTRE;
			double closed = nominal;
			final int partner = getPartner(exit, turnoutSide);
			if (partner >= 0) {
				final double limit = getLateral(partner, along) + turnoutSide * RAIL_CENTRE - turnoutSide * BLADE_INSET;
				if (turnoutSide * (closed - limit) > 0) {
					closed = limit;
				}
			}
			final double heel = getHeel(exit, turnoutSide);
			final double u = Math.max(0, Math.min(1, (along - bladeTip) / (heel - bladeTip)));
			final double bend = (1 - u) * (1 - u) * (2 + u) / 2;
			final double open = -turnoutSide * BLADE_OPEN * (1 - setAmounts[exit]) * bend;
			return closed - nominal + open;
		}

		/**
		 * How much further a bearer of the through route reaches on one side. As on a real turnout, a bearer reaches under
		 * every track that is still close to a track it already carries, so with two routes on one side it carries both until
		 * each has moved a sleeper's length clear of the one inside it. A route under the bearers has no sleepers of its own.
		 */
		private double getBearerReach(double side, double along) {
			final double[] spreadsOnSide = new double[sides.length];
			int count = 0;
			for (int exit = 0; exit < sides.length; exit++) {
				if (exit != mainExit && sides[exit] == side) {
					spreadsOnSide[count++] = getSpread(exit, along);
				}
			}
			java.util.Arrays.sort(spreadsOnSide, 0, count);
			double reach = 0;
			for (int i = 0; i < count; i++) {
				if (spreadsOnSide[i] - reach >= SEPARATE_SLEEPERS_SPREAD) {
					break;
				}
				reach = Math.max(reach, spreadsOnSide[i]);
			}
			return reach;
		}

		private boolean isUnderBearers(int exit, double along) {
			return exit == mainExit || getSpread(exit, along) <= getBearerReach(sides[exit], along) + 1E-6;
		}

		/**
		 * Sideways position (turnout frame) of the middle of a blade's head
		 */
		private double getBladeLateral(int exit, double turnoutSide, double along) {
			return getLateral(exit, along) + turnoutSide * RAIL_CENTRE + getBladeOffset(exit, turnoutSide, along);
		}

		/**
		 * Height of the track at a point of the turnout, taken from the route running closest to it, so pieces on a route
		 * that climbs or falls away from the others follow it
		 */
		private double getHeight(double along, double lateral) {
			int closest = 0;
			double closestDistance = Double.MAX_VALUE;
			for (int exit = 0; exit < centreLines.size(); exit++) {
				final double distance = Math.abs(getLateral(exit, along) - lateral);
				if (distance < closestDistance) {
					closestDistance = distance;
					closest = exit;
				}
			}
			final ObjectArrayList<double[]> centreLine = centreLines.isEmpty() ? null : centreLines.get(closest);
			if (centreLine == null || centreLine.isEmpty()) {
				return nodeY;
			}
			if (along <= centreLine.get(0)[0]) {
				return centreLine.get(0)[2];
			}
			for (int i = 1; i < centreLine.size(); i++) {
				final double[] next = centreLine.get(i);
				if (along <= next[0]) {
					final double[] previous = centreLine.get(i - 1);
					final double t = next[0] - previous[0] < 1E-6 ? 0 : (along - previous[0]) / (next[0] - previous[0]);
					return previous[2] + (next[2] - previous[2]) * t;
				}
			}
			return centreLine.get(centreLine.size() - 1)[2];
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
			for (int exit = 0; exit < sides.length; exit++) {
				if (exit != mainExit && sides[exit] == side) {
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
				final boolean straight = exit == mainExit;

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
						// As on a real turnout: until the tracks are a sleeper's length apart, the straight route's sleepers are long
						// bearers square to it, reaching under every track beside it; only after that does each route get its own
						if (straight || !isUnderBearers(exitIndex, centreAlong)) {
							final double lift = straight ? 0 : 0.003;
							final double reachPositive = straight ? getBearerReach(1, centreAlong) : 0;
							final double reachNegative = straight ? getBearerReach(-1, centreAlong) : 0;
							model.sleeper.forEach(face -> face.draw(graphicsHolder, offset, corner -> {
								final double[] stretched = corner.clone();
								if (straight && corner[0] != 0) {
									final double cornerSide = Math.signum(corner[0]);
									stretched[0] += cornerSide * (cornerSide * localToTurnoutSide > 0 ? reachPositive : reachNegative);
								}
								final double[] placed = place(centreX, centreY, centreZ, segmentFx, segmentFz, segmentSx, segmentSz, slope, stretched, 0);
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
									final double amount = getBladeOffset(exitIndex, turnoutSide, along);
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
				final double firstAlong = bladeTip + 0.2;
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
								// Every crossing past the blade tips is a frog. Rails that only touch where their routes leave the toe
								// together meet at almost no angle, and rails meeting almost square get a plain crossing instead.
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
			return exit == mainExit ? 0 : getLateral(exit, along) - getLateral(mainExit, along);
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
			if (point[0] < getSwitchEnd() + 0.3) {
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
			final double h1 = getHeight(u1, v1) - nodeY;
			final double h2 = getHeight(u2, v2) - nodeY;
			final double centreY = y + (h1 + h2) / 2;
			final double slope = (h2 - h1) / length;
			model.rightRail.forEach(face -> face.draw(graphicsHolder, offset, corner -> {
				// The model's rail segment is 0.6 long; stretch it to the piece and centre it on the line
				final double t = corner[2] / 0.6;
				final double width = pointed ? Math.max(0.15, Math.min(1, t + 0.5)) : 1;
				return place(centreX, centreY, centreZ, dirX, dirZ, -dirZ, dirX, slope, new double[]{(corner[0] - RAIL_CENTRE) * width, corner[1] * heightScale, t * length}, 0);
			}, light));
		}

		/**
		 * The point machine stands beside the toe. As on a real flexible switch, two stretcher bars lie low in the cribs
		 * between the bearers and tie the two blades together, and a drive rod runs from the machine under the near stock
		 * rail to the first of them. All of them sit at the blades' real positions, so they move exactly with the blades.
		 */
		private void renderPointMachine(ClientWorld clientWorld) {
			final RailObjModel machine = RailObjModel.getWhole(POINT_MACHINE_MODEL);
			if (machine == null) {
				return;
			}
			final double machineY = getHeight(bladeTip + 0.3, 0);
			final BlockPos blockPos = Init.newBlockPos(machineX, machineY + 0.5, machineZ);
			final int light = LightmapTextureManager.pack(clientWorld.getLightLevel(LightType.getBlockMapped(), blockPos), clientWorld.getLightLevel(LightType.getSkyMapped(), blockPos));
			// Model +x points away from the track
			final double awayX = sx * machineSide;
			final double awayZ = sz * machineSide;

			// Every blade of the turnout: a stretcher bar ties them all, so they move as one (two on each side in a three-way turnout)
			final ObjectArrayList<double[]> blades = new ObjectArrayList<>();
			double firstHeel = Double.MAX_VALUE;
			for (int exit = 0; exit < setAmounts.length; exit++) {
				for (int side = -1; side <= 1; side += 2) {
					if (isBlade(exit, side)) {
						blades.add(new double[]{exit, side});
						firstHeel = Math.min(firstHeel, getHeel(exit, side));
					}
				}
			}
			final ObjectArrayList<double[]> boxes = new ObjectArrayList<>();
			if (!blades.isEmpty()) {
				final double machineAlong = bladeTip + 0.3;
				// Only in cribs where every blade is already there and still short of its heel
				final double first = getCrib(Math.max(machineAlong, bladeTip + 0.4));
				final double second = getCrib(first + 1.5);
				final double yOffset = models.get(mainExit).yOffset;
				for (final double crib : new double[]{first, second}) {
					if (crib <= bladeTip + 0.15 || crib >= firstHeel - 0.3 || crib != first && crib <= first) {
						continue;
					}
					// The blades furthest out on each side (towards the machine, and away from it)
					double nearMost = Double.NaN;
					double farMost = Double.NaN;
					for (final double[] blade : blades) {
						final double lateral = getBladeLateral((int) blade[0], blade[1], crib);
						if (Double.isNaN(nearMost) || (lateral - nearMost) * machineSide > 0) {
							nearMost = lateral;
						}
						if (Double.isNaN(farMost) || (farMost - lateral) * machineSide > 0) {
							farMost = lateral;
						}
					}
					final double y = getHeight(crib, 0) + yOffset;
					final double nearEnd = nearMost + machineSide * STRETCHER_OVERHANG;
					// Stretcher bar from just outside the blades on one side to just outside those on the other, below the rail foot
					boxes.add(new double[]{crib, nearEnd, farMost - machineSide * STRETCHER_OVERHANG, y + 0.035, y + 0.09, 0.035});
					if (crib == first) {
						// Drive rod: from the end of the stretcher out into the machine, a fixed length so it slides in and out of it
						final double machineLateral = machineSide * (RAIL_CENTRE + MACHINE_OFFSET + getMaxSpreadOnSide(machineSide, machineAlong));
						final double restingEnd = getLateral(mainExit, crib) + machineSide * (RAIL_CENTRE + STRETCHER_OVERHANG);
						final double length = Math.max(0.2, Math.abs(machineLateral - restingEnd));
						boxes.add(new double[]{crib, nearEnd, nearEnd + machineSide * length, y + 0.045, y + 0.08, 0.025});
					}
				}
			}

			MainRenderer.scheduleRender(machine.texture, false, QueuedRenderLayer.EXTERIOR, (graphicsHolder, offset) -> {
				machine.sleeper.forEach(face -> face.draw(graphicsHolder, offset, corner -> place(machineX, machineY, machineZ, fx, fz, awayX, awayZ, 0, new double[]{corner[0] * MACHINE_SCALE, corner[1] * MACHINE_SCALE, corner[2] * MACHINE_SCALE}, 0), light));
				boxes.forEach(box -> drawBox(graphicsHolder, offset, light, box[0] - box[5], box[0] + box[5], box[1], box[2], box[3], box[4]));
			});
		}

		/**
		 * The middle of the gap between two of the straight route's sleepers nearest to {@code along}
		 */
		private double getCrib(double along) {
			final ObjectArrayList<double[]> sleepers = centreLines.get(mainExit);
			double best = along;
			double bestDistance = Double.MAX_VALUE;
			for (int i = 1; i < sleepers.size(); i++) {
				final double crib = (sleepers.get(i - 1)[0] + sleepers.get(i)[0]) / 2;
				if (Math.abs(crib - along) < bestDistance) {
					bestDistance = Math.abs(crib - along);
					best = crib;
				}
			}
			return best;
		}

		/**
		 * A steel box square to the turnout, from along1 to along2 and lateral1 to lateral2, at absolute heights y1 to y2
		 */
		private void drawBox(GraphicsHolder graphicsHolder, Vector3d offset, int light, double along1, double along2, double lateral1, double lateral2, double y1, double y2) {
			final double[][] p = new double[8][];
			for (int i = 0; i < 8; i++) {
				final double along = (i & 1) == 0 ? along1 : along2;
				final double lateral = (i & 2) == 0 ? lateral1 : lateral2;
				p[i] = new double[]{nodeX + fx * along + sx * lateral, (i & 4) == 0 ? y1 : y2, nodeZ + fz * along + sz * lateral};
			}
			final int[][] faces = {{4, 5, 7, 6}, {0, 2, 3, 1}, {0, 1, 5, 4}, {2, 6, 7, 3}, {0, 4, 6, 2}, {1, 3, 7, 5}};
			for (final int[] face : faces) {
				RailObjModel.drawQuad(graphicsHolder, offset, p[face[0]], p[face[1]], p[face[2]], p[face[3]], ROD_U1, ROD_V1, ROD_U2, ROD_V2, light);
			}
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
