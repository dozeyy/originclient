package com.origin.client.client.social;

import com.origin.client.client.OriginFreelookState;
import com.origin.client.client.gui.Gfx;
import com.origin.client.client.gui.OriginColorPicker;
import com.origin.client.client.gui.OriginUi;
import com.origin.client.client.hud.HudElements;
import com.origin.client.client.gui.Pose;
import com.origin.client.client.mods.Mods;
import com.origin.client.client.render.OriginRenderTypes;
import com.origin.client.client.render.ThickLine;
import com.origin.client.client.social.SocialState.Member;
import com.origin.client.client.social.SocialState.Ping;
import com.origin.client.client.waypoints.WaypointHud;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.renderer.entity.RenderManager;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.util.MathHelper;
import net.minecraft.util.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The party in the world (docs/SOCIAL.md B, C, D, F):
 *  B  party members' nametags tinted ({@link #nametagTint}, read by
 *     NametagStyleMixin) and a marker over each one -- diamond, name, distance
 *     -- drawn as a HUD overlay projected from the world, so it shows through
 *     walls (the waypoint label technique, WaypointHud);
 *  C  the movable "Party" HUD element: name, health, distance, direction;
 *  D  party members as points for the minimap and the locator bar ({@link #mapPoints});
 *  F  pings: a gold beam in the world plus a marker, for 60 s.
 *
 * Every position comes from the party's own sync and is used only in a LAN
 * world the party shares (FairPlay.positionKey, Will's baseline: never on a
 * multiplayer server); a member whose player is loaded here is drawn at the
 * live entity instead (smooth, no 4 s steps). Off a LAN world the Party HUD
 * still lists names + online status.
 *
 * 1.8.9: the world pass is SocialHooks' RenderWorldLastEvent, where the GL
 * model-view is the camera and world coordinates are relative to
 * RenderManager.viewerPos; Social's world pass keeps WaypointHud's camera
 * captured (even with Waypoints off) for the markers' projection, as on
 * 1.16.5. Dimensions are Social.dim's id strings.
 */
public final class PartyWorld {
	private PartyWorld() {
	}

	public static final int PING_COLOR = 0xFFE9C46A;

	/** A party member placed in this world. `dim` null = elsewhere on this server. */
	// Java 8 has no records: a final value class with the record's constructor,
	// accessors and equals/hashCode.
	public static final class Mate {
		private final String uuid;
		private final String name;
		private final String dim;
		private final double x;
		private final double y;
		private final double z;
		private final float health;
		private final float maxHealth;
		private final boolean live;

		public Mate(String uuid, String name, String dim, double x, double y, double z, float health, float maxHealth, boolean live) {
			this.uuid = uuid;
			this.name = name;
			this.dim = dim;
			this.x = x;
			this.y = y;
			this.z = z;
			this.health = health;
			this.maxHealth = maxHealth;
			this.live = live;
		}

		public String uuid() {
			return this.uuid;
		}

		public String name() {
			return this.name;
		}

		public String dim() {
			return this.dim;
		}

		public double x() {
			return this.x;
		}

		public double y() {
			return this.y;
		}

		public double z() {
			return this.z;
		}

		public float health() {
			return this.health;
		}

		public float maxHealth() {
			return this.maxHealth;
		}

		public boolean live() {
			return this.live;
		}

		@Override
		public boolean equals(Object obj) {
			if (this == obj) {
				return true;
			}
			if (!(obj instanceof Mate)) {
				return false;
			}
			Mate other = (Mate) obj;
			return java.util.Objects.equals(this.uuid, other.uuid)
					&& java.util.Objects.equals(this.name, other.name)
					&& java.util.Objects.equals(this.dim, other.dim)
					&& Double.compare(this.x, other.x) == 0
					&& Double.compare(this.y, other.y) == 0
					&& Double.compare(this.z, other.z) == 0
					&& Float.compare(this.health, other.health) == 0
					&& Float.compare(this.maxHealth, other.maxHealth) == 0
					&& this.live == other.live;
		}

		@Override
		public int hashCode() {
			return java.util.Objects.hash(uuid, name, dim, x, y, z, health, maxHealth, live);
		}
	}

	/** Positions may be shown: in a party, in a LAN world (FairPlay). */
	public static boolean positionsHere(Minecraft mc) {
		if (!SocialClient.state().inParty()) {
			return false;
		}
		if (SocialClient.DEMO) {
			return mc.theWorld != null;
		}
		return FairPlay.positionKey(mc) != null;
	}

	/** Same LAN world? (`server` as the member / ping reported it.) */
	private static boolean sameKey(String key, String server) {
		return SocialClient.DEMO || (key != null && server != null && key.equals(Social.normalize(server)));
	}

	public static int color() {
		return 0xFF000000 | (Mods.color(Social.MOD, "partyColor") & 0xFFFFFF);
	}

	/** Every other party member on your server, with the best position we have: a visible one where they are
	 *  drawn this frame (their tick position moved the marker 20 times a second). */
	public static List<Mate> mates(Minecraft mc) {
		float partial = com.origin.client.client.hooks.WorldHooks.partialTicks();
		List<Mate> out = new ArrayList<>();
		SocialState s = SocialClient.state();
		if (s.party() == null || mc.theWorld == null || !positionsHere(mc)) {
			return out;
		}
		String self = s.me() != null ? s.me().uuid() : "";
		String key = FairPlay.positionKey(mc);
		String dim = Social.dim(mc);
		for (Member m : s.party().members()) {
			if (m.uuid().equals(self) || m.state() == null) {
				continue;
			}
			SocialState.MemberState st = m.state();
			if (!sameKey(key, st.server())) {
				continue;
			}
			EntityPlayer p = player(mc, m.uuid());
			if (p != null) {
				out.add(new Mate(m.uuid(), m.name(), dim, lerp(partial, p.prevPosX, p.posX), lerp(partial, p.prevPosY, p.posY),
						lerp(partial, p.prevPosZ, p.posZ), p.getHealth(), p.getMaxHealth(), true));
			} else {
				out.add(new Mate(m.uuid(), m.name(), st.dim(), st.x(), st.y(), st.z(), st.health(), st.maxHealth(), false));
			}
		}
		return out;
	}

	private static EntityPlayer player(Minecraft mc, String undashed) {
		java.util.UUID id = SocialClient.toUuid(undashed);
		return id == null || mc.theWorld == null ? null : mc.theWorld.getPlayerEntityByUUID(id);
	}

	private static double lerp(float t, double a, double b) {
		return a + (b - a) * t;
	}

	// ---- B: nametag tint ----

	/** The party colour for a party member's nametag, or null to leave it alone. */
	public static Integer nametagTint(Entity e) {
		if (!(e instanceof EntityPlayer) || !Social.on("highlightNames")) {
			return null;
		}
		Minecraft mc = Minecraft.getMinecraft();
		SocialState s = SocialClient.state();
		if (s.party() == null || e == mc.thePlayer || !positionsHere(mc)) {
			return null;
		}
		String id = e.getUniqueID().toString().replace("-", "");
		return s.party().member(id) != null ? color() : null;
	}

	// ---- B + F: the through-wall markers (HUD pass) ----

	/** Called from the HUD dispatcher after the elements, like the waypoint labels. */
	public static void renderMarkers(Gfx g) {
		Minecraft mc = Minecraft.getMinecraft();
		if (mc.thePlayer == null || mc.theWorld == null || !Mods.on(Social.MOD) || !positionsHere(mc)) {
			return;
		}
		FontRenderer font = mc.fontRendererObj;
		int sw = g.guiWidth(), sh = g.guiHeight();
		String dim = Social.dim(mc);
		Vec3 eye = eye(mc);
		if (Social.on("markers")) {
			int tint = color();
			for (Mate m : mates(mc)) {
				if (!dim.equals(m.dim())) {
					continue;
				}
				double dist = eye.distanceTo(new Vec3(m.x(), m.y() + 1.0, m.z()));
				if (dist < 4) {
					continue;   // the nametag is right there
				}
				float[] p = WaypointHud.project(m.x(), m.y() + 2.9, m.z(), sw, sh);
				if (p == null) {
					continue;
				}
				label(g, font, p[0], p[1], tint, m.name(), Math.round(dist) + "m", 255);
			}
		}
		if (Social.on("showPings")) {
			long now = System.currentTimeMillis();
			String server = FairPlay.positionKey(mc);
			for (Ping pg : SocialClient.pings()) {
				if (!samePlace(pg, server, dim)) {
					continue;
				}
				double dist = eye.distanceTo(new Vec3(pg.x() + 0.5, pg.y() + 0.5, pg.z() + 0.5));
				float[] p = WaypointHud.project(pg.x() + 0.5, pg.y() + 1.6, pg.z() + 0.5, sw, sh);
				if (p == null) {
					continue;
				}
				int alpha = (int) MathHelper.clamp_double((pg.localUntil() - now) / 5000.0 * 255, 40, 255);
				String what = pg.label() == null || pg.label().isEmpty() ? "Ping" : pg.label();
				label(g, font, p[0], p[1], PING_COLOR, what, pg.name() + " · " + Math.round(dist) + "m", alpha);
			}
		}
	}

	private static boolean samePlace(Ping pg, String server, String dim) {
		if (!dim.equals(pg.dim())) {
			return false;
		}
		return sameKey(server, pg.server());
	}

	private static void label(Gfx g, FontRenderer font, float x, float y, int color, String top, String bottom, int alpha) {
		g.pose().pushPose();
		try {
			g.pose().translate(x, y, 0);
			WaypointHud.marker(g, 0, 0, 5, color, alpha);
			int a = alpha << 24;
			int ty = 9;
			ty += WaypointHud.pillText(g, font, 0, ty, top, 1f, a | (color & 0xFFFFFF), (alpha * 0x60 / 255) << 24);
			WaypointHud.pillText(g, font, 0, ty, bottom, 0.75f, a | 0xE0E0E0, (alpha * 0x60 / 255) << 24);
		} finally {
			g.pose().popPose();
		}
	}

	// ---- F: ping beams (world pass, depth-tested like waypoint beams) ----

	/** 1.8.9: SocialHooks' RenderWorldLastEvent (camera matrix current, coords relative to viewerPos). */
	public static void renderWorld(float partialTicks) {
		Minecraft mc = Minecraft.getMinecraft();
		if (mc.theWorld == null || !Social.on("showPings") || !positionsHere(mc)) {
			return;
		}
		String dim = Social.dim(mc);
		String server = FairPlay.positionKey(mc);
		RenderManager rm = mc.getRenderManager();
		double camX = rm.viewerPosX, camY = rm.viewerPosY, camZ = rm.viewerPosZ;
		long now = System.currentTimeMillis();
		boolean any = false;
		for (Ping pg : SocialClient.pings()) {
			if (!samePlace(pg, server, dim)) {
				continue;
			}
			double x = pg.x() + 0.5 - camX, z = pg.z() + 0.5 - camZ;
			double half = Math.max(0.06, Math.sqrt(x * x + z * z) * 0.0014);
			float a = (float) MathHelper.clamp_double((pg.localUntil() - now) / 5000.0, 0.15, 0.85);
			ThickLine.vertical(OriginRenderTypes.begin(), x, z,
					pg.y() + 1 - camY, pg.y() + 64 - camY, half, 0.914f, 0.769f, 0.416f, a);
			any = true;
		}
		if (any) {
			OriginRenderTypes.draw();
		}
	}

	/** Where the camera looks from (the view entity's eyes; third person is close enough for distances). */
	private static Vec3 eye(Minecraft mc) {
		Entity view = mc.getRenderViewEntity() != null ? mc.getRenderViewEntity() : mc.thePlayer;
		return view.getPositionEyes(1f);
	}

	/** The camera's yaw: freelook's while it's held (1.16.5 read the Camera, which freelook turns). */
	private static float cameraYaw(Minecraft mc) {
		if (OriginFreelookState.active) {
			return OriginFreelookState.cameraYaw;
		}
		Entity view = mc.getRenderViewEntity() != null ? mc.getRenderViewEntity() : mc.thePlayer;
		return view.rotationYaw;
	}

	// ---- D: minimap + locator bar ----

	/** Party members in this dimension as {x, z} (for the minimap / locator bar). */
	public static List<double[]> mapPoints(Minecraft mc) {
		List<double[]> out = new ArrayList<>();
		if (mc.theWorld == null || !Social.on("mapMarkers")) {
			return out;
		}
		String dim = Social.dim(mc);
		for (Mate m : mates(mc)) {
			if (dim.equals(m.dim())) {
				out.add(new double[]{m.x(), m.z()});
			}
		}
		return out;
	}

	// ---- C: the Party HUD element ----

	private static final int LINE = 11, FACE = 8;
	private static final int HEALTH = 0xFFFF5555, DIMMED = 0xFFAAAAAA;

	// Java 8 has no records: a final value class with the record's constructor,
	// accessors and equals/hashCode.
	private static final class Row {
		private final String uuid;
		private final String name;
		private final String dist;
		private final double arrowDeg;
		private final String health;
		private final boolean far;

		private Row(String uuid, String name, String dist, double arrowDeg, String health, boolean far) {
			this.uuid = uuid;
			this.name = name;
			this.dist = dist;
			this.arrowDeg = arrowDeg;
			this.health = health;
			this.far = far;
		}

		public String uuid() {
			return this.uuid;
		}

		public String name() {
			return this.name;
		}

		public String dist() {
			return this.dist;
		}

		public double arrowDeg() {
			return this.arrowDeg;
		}

		public String health() {
			return this.health;
		}

		public boolean far() {
			return this.far;
		}

		@Override
		public boolean equals(Object obj) {
			if (this == obj) {
				return true;
			}
			if (!(obj instanceof Row)) {
				return false;
			}
			Row other = (Row) obj;
			return java.util.Objects.equals(this.uuid, other.uuid)
					&& java.util.Objects.equals(this.name, other.name)
					&& java.util.Objects.equals(this.dist, other.dist)
					&& Double.compare(this.arrowDeg, other.arrowDeg) == 0
					&& java.util.Objects.equals(this.health, other.health)
					&& this.far == other.far;
		}

		@Override
		public int hashCode() {
			return java.util.Objects.hash(uuid, name, dist, arrowDeg, health, far);
		}
	}

	/** In a party and in a world (or placing it in the HUD editor); off LAN worlds it lists names only. */
	private static boolean hudShown(Minecraft mc) {
		return Social.on("partyHud") && SocialClient.state().inParty() && (HudElements.editorPreview || mc.theWorld != null);
	}

	private static List<Row> rows(Minecraft mc) {
		List<Row> out = new ArrayList<>();
		if (!hudShown(mc) || mc.thePlayer == null) {
			return out;
		}
		String dim = mc.theWorld != null ? Social.dim(mc) : "";
		float yaw = cameraYaw(mc);
		SocialState s = SocialClient.state();
		String self = s.me() != null ? s.me().uuid() : "";
		List<Mate> mates = positionsHere(mc) ? mates(mc) : java.util.Collections.<Mate>emptyList();
		for (Member m : s.party().members()) {
			if (m.uuid().equals(self)) {
				continue;
			}
			Mate mate = null;
			for (Mate x : mates) {
				if (x.uuid().equals(m.uuid())) {
					mate = x;
				}
			}
			if (mate == null) {
				// off a LAN world this is all anyone gets: who's in the party and online
				String where = !m.online() ? "Offline" : positionsHere(mc) ? "Elsewhere" : "Online";
				out.add(new Row(m.uuid(), m.name(), where, Double.NaN, "", !m.online()));
			} else if (!dim.equals(mate.dim())) {
				out.add(new Row(m.uuid(), m.name(), dimName(mate.dim()), Double.NaN, hp(mate.health()), true));
			} else {
				float partial = com.origin.client.client.hooks.WorldHooks.partialTicks();
				double dx = mate.x() - lerp(partial, mc.thePlayer.prevPosX, mc.thePlayer.posX);
				double dz = mate.z() - lerp(partial, mc.thePlayer.prevPosZ, mc.thePlayer.posZ);
				double rel = MathHelper.wrapAngleTo180_double(Math.toDegrees(Math.atan2(-dx, dz)) - yaw);
				int dist = (int) Math.round(Math.sqrt(dx * dx + dz * dz + Math.pow(mate.y() - mc.thePlayer.posY, 2)));
				out.add(new Row(m.uuid(), m.name(), dist + "m", rel, hp(mate.health()), false));
			}
		}
		return out;
	}

	private static String hp(float health) {
		return health <= 0 ? "" : (int) Math.ceil(health) + "❤";
	}

	private static String dimName(String dim) {
		if (dim == null) {
			return "Elsewhere";
		}
		switch (dim) {
			case "minecraft:the_nether":
				return "Nether";
			case "minecraft:the_end":
				return "The End";
			case "minecraft:overworld":
				return "Overworld";
			default:
				String p = dim.substring(dim.indexOf(':') + 1).replace('_', ' ');
				return p.isEmpty() ? dim : p.substring(0, 1).toUpperCase(Locale.ROOT) + p.substring(1);
		}
	}

	private static final int ARROW_W = 9;

	private static int[] columns(Minecraft mc, List<Row> rows) {
		int name = 0, dist = 0, hp = 0;
		for (Row r : rows) {
			name = Math.max(name, mc.fontRendererObj.getStringWidth(r.name()));
			dist = Math.max(dist, mc.fontRendererObj.getStringWidth(r.dist()));
			hp = Math.max(hp, mc.fontRendererObj.getStringWidth(r.health()));
		}
		return new int[]{name, dist, hp};
	}

	public static int[] hudSize(Minecraft mc) {
		List<Row> rows = rows(mc);
		if (rows.isEmpty()) {
			return new int[]{0, 0};
		}
		int[] c = columns(mc, rows);
		int w = FACE + 3 + c[0] + 8 + ARROW_W + 2 + c[1] + (c[2] > 0 ? 6 + c[2] : 0);
		return new int[]{w, LINE + rows.size() * LINE - 2};
	}

	public static void hudRender(Gfx g, Minecraft mc, int w, int h) {
		List<Row> rows = rows(mc);
		if (rows.isEmpty()) {
			return;
		}
		String mod = Social.MOD;
		boolean bg = Mods.bool(mod, "showBackground"), border = Mods.bool(mod, "border");
		if (bg || border) {
			OriginUi.panel(g, -3, -3, w + 6, h + 6, 5, bg ? OriginColorPicker.liveColor(mod, "bgColor") : 0,
					border ? OriginColorPicker.liveColor(mod, "borderColor") : 0);
		}
		boolean shadow = Mods.bool(mod, "textShadow");
		int text = OriginColorPicker.liveColor(mod, "color");
		int tint = color();
		int[] c = columns(mc, rows);
		g.drawString(mc.fontRendererObj, "Party", 0, 0, tint, shadow);
		int y = LINE;
		for (Row r : rows) {
			int x = 0;
			SocialSkins.face(g, r.uuid(), x, y, FACE);
			x += FACE + 3;
			g.drawString(mc.fontRendererObj, r.name(), x, y, r.far() ? DIMMED : text, shadow);
			x += c[0] + 8;
			if (!Double.isNaN(r.arrowDeg())) {
				arrow(g, x + ARROW_W / 2f, y + 3.5f, (float) r.arrowDeg(), tint);
			}
			x += ARROW_W + 2;
			g.drawString(mc.fontRendererObj, r.dist(), x + c[1] - mc.fontRendererObj.getStringWidth(r.dist()), y, r.far() ? DIMMED : text, shadow);
			x += c[1];
			if (!r.health().isEmpty()) {
				g.drawString(mc.fontRendererObj, r.health(), w - mc.fontRendererObj.getStringWidth(r.health()), y, HEALTH, shadow);
			}
			y += LINE;
		}
	}

	/** A small arrow pointing where the mate is (0 = straight ahead, + = to the right). */
	private static void arrow(Gfx g, float cx, float cy, float deg, int color) {
		Pose pose = g.pose();
		pose.pushPose();
		pose.translate(cx, cy, 0);
		pose.mulPose(Pose.Axis.ZP.rotationDegrees(deg));   // 1.8.9: a GL rotation
		// head (rows of 1/3/5/7) over a 1-wide shaft, pointing up before the turn
		g.fill(0, -4, 1, -3, color);
		g.fill(-1, -3, 2, -2, color);
		g.fill(-2, -2, 3, -1, color);
		g.fill(-3, -1, 4, 0, color);
		g.fill(0, 0, 1, 4, color);
		pose.popPose();
	}
}
