package com.origin.client.client.gui;

import com.origin.client.client.OriginDevShots;
import com.origin.client.client.cosmetics.CapeTextures;
import com.origin.client.client.cosmetics.CosmeticCatalog;
import com.origin.client.client.cosmetics.CosmeticDef;
import com.origin.client.client.cosmetics.Cosmetics;
import com.origin.client.client.cosmetics.CosmeticsService;
import com.origin.client.client.cosmetics.CosmeticsService.Look;
import com.origin.client.client.cosmetics.MenuPlayerPreview;
import com.origin.client.client.cosmetics.ThemeColors;
import com.origin.client.client.mods.Mods;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.RenderHelper;
import net.minecraft.client.renderer.entity.RenderManager;
import net.minecraft.client.renderer.texture.TextureUtil;
import net.minecraft.util.ChatComponentText;
import net.minecraft.util.ResourceLocation;

import java.awt.image.BufferedImage;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static com.origin.client.client.gui.OriginDeck.*;

/**
 * Cosmetics: pick what you wear from your owned items: capes, wings and
 * backpacks, hats and masks, menu themes. The tabs, captions and thumbnails
 * all come from the catalog (cosmetics/CosmeticCatalog): a new item or kind
 * needs no change here. Built on
 * the shared OriginWindow frame (the redesigned mod menu's panel, header and
 * cards). A turning preview of your character fills the left card (drag to
 * spin); your items sit in a card grid on the right under type tabs.
 *
 * Picking (Will, 2026-10-18): click an item to wear it, click it again to take
 * it off; ONE "None" tile takes off everything worn on the character (the menu
 * theme keeps its own "Origin menu" default tile in the Themes tab). A cape and
 * a back item (wings, backpack) never go together: wearing one takes the other
 * off. Under the preview, up / down arrows move each worn item to suit your
 * skin (CosmeticsService.Adjust), and a head / face item's name opens sideways
 * and forward arrows too; a run of clicks is saved once, shortly after
 * the last one, and the preview follows every click straight away.
 *
 * Picking applies straight away on your side and saves to the
 * cosmetics service so other Origin players see it too (a theme is local: it
 * recolours your own menus, so this very screen repaints when you pick one).
 * Thumbnails are the real model (MenuPlayerPreview), the cape's own texture,
 * or the theme's preview picture. Opened from the mod
 * menu's Cosmetics tab and the title / pause buttons; Esc goes back there.
 *
 * The preview: in a world it is your real player (armour, held item, cape
 * physics); from the title screen there is no player entity, so
 * MenuPlayerPreview draws your skin + equipped cosmetics itself (Will,
 * 2026-10-12). Both turn the same way.
 *
 * 1.8.9: the deck's pose IS the GL matrix stack (physical px), so both
 * previews draw straight under it in physical px -- finer than whole GUI px.
 * The in-world player goes through {@link #drawEntity}, this screen's copy of
 * GuiInventory.drawEntityOnScreen with a yaw instead of a mouse position (the
 * vanilla routine can't take one), so no mixin is needed.
 */
public class CosmeticsScreen extends OriginWindow {

	// ---- layout (design px, inside OriginWindow's body rect) ----
	private static final float PREV_X = BODY_X, PREV_Y = BODY_Y, PREV_W = 264, PREV_H = BODY_H;
	private static final float LIST_X = PREV_X + PREV_W + M, LIST_W = W - M - LIST_X;
	private static final float TABS_H = 32;
	private static final float GRID_TOP = BODY_Y + TABS_H + 16, GRID_BOTTOM = BODY_Y + BODY_H;
	private static final int COLS = 4;
	private static final float GAP = 12, TILE_H = 164;
	private static final float TILE_W = (LIST_W - (COLS - 1) * GAP) / COLS;

	/** Degrees the preview turns per design px dragged. */
	private static final float DRAG_DEG_PER_PX = 0.8f;

	/**
	 * Dev shots only (ORIGIN_SHOTS set): the offline dev account owns nothing,
	 * so the harness's screenshots show every item, wearing a cape and a halo,
	 * to put the grid and the preview's cosmetics on camera. Never on in play.
	 */
	private static final boolean DEMO = OriginDevShots.enabled();
	private Look demoLook = null;

	/** Dev shots: the first catalog item of the cape, head and back slots, worn. */
	private Look demoLook() {
		if (demoLook == null) {
			Look l = Look.NONE;
			for (Cosmetics.Slot slot : new Cosmetics.Slot[] {Cosmetics.Slot.CAPE, Cosmetics.Slot.HEAD, Cosmetics.Slot.BACK}) {
				for (Cosmetics.Item it : Cosmetics.all()) {
					if (it.slot() == slot) {
						l = l.with(slot, it.id());
						break;
					}
				}
			}
			demoLook = l;
		}
		return demoLook;
	}

	private float yaw = 200;              // degrees; the preview starts showing the back
	private Double dragFrom = null;       // design px where a preview drag began
	private float dragYaw = 0;
	private long lastNanos = 0;
	private long idleUntil = 0;

	private volatile boolean saving = false;
	private volatile String message = null;
	private volatile boolean messageIsError = false;
	private volatile long messageAt = 0;

	public CosmeticsScreen(GuiScreen parent) {
		super(new ChatComponentText("Cosmetics"), parent);
	}

	@Override
	protected void init() {
		CosmeticsService.refreshMine();
	}

	@Override
	protected String heading() {
		return "Cosmetics";
	}

	@Override
	protected String subheading() {
		return "Choose what you wear. Other Origin players see it too.";
	}

	@Override
	protected String headingIcon() {
		return "@shirt";
	}

	@Override
	protected void drawHeaderActions(OriginDeck d, float right) {
		String label = "Open the store";
		float bw = buttonW(d, label, null);
		button(d, label, null, right - bw, 16, bw, 32, Style.PRIMARY, true,
				() -> openStore());
	}

	// ---- what's on offer ----
	/** `slot` null = the one "None" tile (takes everything off); `id` null with THEME = the default menu colours. */
	// Java 8 has no records: a final value class with the same canonical
	// constructor, accessors and equals/hashCode the record had.
	private static final class Tile {
		private final Cosmetics.Slot slot;
		private final String id;
		private final String label;

		private Tile(Cosmetics.Slot slot, String id, String label) {
			this.slot = slot;
			this.id = id;
			this.label = label;
		}

		public Cosmetics.Slot slot() {
			return this.slot;
		}

		public String id() {
			return this.id;
		}

		public String label() {
			return this.label;
		}

		boolean none() {
			return slot == null;
		}

		@Override
		public boolean equals(Object obj) {
			if (this == obj) {
				return true;
			}
			if (!(obj instanceof Tile)) {
				return false;
			}
			Tile other = (Tile) obj;
			return java.util.Objects.equals(this.slot, other.slot)
					&& java.util.Objects.equals(this.id, other.id)
					&& java.util.Objects.equals(this.label, other.label);
		}

		@Override
		public int hashCode() {
			return java.util.Objects.hash(slot, id, label);
		}
	}

	/** The slots worn on the character (everything but the menu theme), top of the body down. */
	private static final Cosmetics.Slot[] BODY_SLOTS = {
			Cosmetics.Slot.HEAD, Cosmetics.Slot.FACE, Cosmetics.Slot.BACK, Cosmetics.Slot.CAPE };

	/** The type tabs across the top of the list; one is shown only if the catalog has items for it. */
	private enum Tab {
		ALL("All"),
		CAPES("Capes", Cosmetics.Slot.CAPE),
		BACK("Wings & backpacks", Cosmetics.Slot.BACK),
		HEAD("Hats & masks", Cosmetics.Slot.HEAD, Cosmetics.Slot.FACE),
		THEMES("Themes", Cosmetics.Slot.THEME);

		final String label;
		final Cosmetics.Slot[] slots;

		Tab(String label, Cosmetics.Slot... slots) {
			this.label = label;
			this.slots = slots;
		}

		boolean covers(Cosmetics.Slot slot) {
			if (this == ALL) {
				return true;
			}
			for (Cosmetics.Slot s : slots) {
				if (s == slot) {
					return true;
				}
			}
			return false;
		}
	}

	private Tab tab = Tab.ALL;

	private CosmeticsService.Status status() {
		return DEMO ? CosmeticsService.Status.READY : CosmeticsService.status();
	}

	private CosmeticsService.Mine mine() {
		if (DEMO) {
			List<String> all = new ArrayList<>();
			Cosmetics.all().forEach(i -> all.add(i.id()));
			return new CosmeticsService.Mine(all, demoLook());
		}
		return CosmeticsService.mine();
	}

	private Look wearing() {
		if (DEMO) {
			return demoLook();
		}
		java.util.UUID self = CosmeticsService.selfId();
		return self == null ? Look.NONE : CosmeticsService.lookOf(self);
	}

	/** Does the catalog have any item for this slot at all (whether or not you own one)? */
	private static boolean catalogHas(Cosmetics.Slot slot) {
		for (Cosmetics.Item it : Cosmetics.all()) {
			if (it.slot() == slot) {
				return true;
			}
		}
		return false;
	}

	private static boolean tabShown(Tab t) {
		if (t == Tab.ALL) {
			return true;
		}
		for (Cosmetics.Slot s : t.slots) {
			if (catalogHas(s)) {
				return true;
			}
		}
		return false;
	}

	/** Is anything worn on the character? */
	private static boolean wearsAnything(Look look) {
		for (Cosmetics.Slot slot : BODY_SLOTS) {
			if (look.get(slot) != null) {
				return true;
			}
		}
		return false;
	}

	/**
	 * What a tab lists: the "take it off" tile first (the one "None" for anything
	 * worn on the character; the default menu colours in the Themes tab), then
	 * your owned items for that tab, in shop order.
	 */
	private List<Tile> tilesFor(Tab tab, CosmeticsService.Mine mine) {
		List<Tile> out = new ArrayList<>();
		if (mine == null) {
			return out;
		}
		if (tab == Tab.THEMES) {
			out.add(new Tile(Cosmetics.Slot.THEME, null, "Origin menu"));
		} else {
			out.add(new Tile(null, null, "None"));
		}
		for (Cosmetics.Item item : Cosmetics.all()) {
			if (!mine.owned().contains(item.id()) || !tab.covers(item.slot())) {
				continue;
			}
			// The card's caption already says "Cape": "Orbit Cape" reads as "Orbit".
			out.add(new Tile(item.slot(), item.id(), "cape".equals(item.kind()) ? item.name().replace(" Cape", "") : item.name()));
		}
		return out;
	}

	// ---- drawing ----
	@Override
	protected void drawBody(OriginDeck d) {
		long now = System.nanoTime();
		float dt = lastNanos == 0 ? 0.016f : Math.min(0.05f, (now - lastNanos) / 1e9f);
		lastNanos = now;
		Look pending = pendingAdjust;
		if (pending != null && !saving && System.currentTimeMillis() >= adjustSaveAt) {
			pendingAdjust = null;
			save(pending);
		}
		if (dragFrom == null && System.currentTimeMillis() > idleUntil) {
			yaw += dt * 20;                      // slow showroom turn
		}

		drawPreview(d);

		CosmeticsService.Mine mine = mine();
		String blocker;
		switch (status()) {
			case OFF:
				blocker = "Cosmetics are coming soon.";
				break;
			case UNREACHABLE:
				blocker = "Couldn't reach Origin. Check your connection.";
				break;
			case READY:
				blocker = mine != null ? null
						: !DEMO && CosmeticsService.mineFailedRetrying() ? "Couldn't load your cosmetics. Trying again..."
						: "Loading your cosmetics...";
				break;
			default:
				blocker = "Loading your cosmetics...";   // STARTING
		}
		maxScroll = 0;
		if (blocker != null) {
			emptyState(d, blocker, null);
		} else if (mine.owned().isEmpty()) {
			emptyState(d, "You don't own any cosmetics yet.", "Capes, wings and hats are in the Origin Store. Menu themes come with Origin+.");
		} else {
			drawTabs(d, mine);
			drawGrid(d, mine, wearing());
		}
		drawToast(d);
	}

	/** A message centred in the list column: the shirt mark, a title and an optional line. */
	private void emptyState(OriginDeck d, String title, String line) {
		float cx = LIST_X + LIST_W / 2, cy = BODY_Y + BODY_H / 2 - 24;
		d.icon("@shirt", cx - 16, cy - 56, 32, MUTE);
		d.textCenter(title, cx, cy, 16, true, 0, TEXT);
		if (line != null) {
			float y = cy + 26;
			for (String l : d.wrap(line, LIST_W - 96, 13, false)) {
				d.textCenter(l, cx, y, 13, false, 0, DIM);
				y += 20;
			}
		}
	}

	private void drawTabs(OriginDeck d, CosmeticsService.Mine mine) {
		float x = LIST_X;
		if (!tabShown(tab)) {
			tab = Tab.ALL;   // the catalog changed under us
		}
		for (Tab t : Tab.values()) {
			if (!tabShown(t)) {
				continue;
			}
			String label = t.label.toUpperCase(Locale.ROOT);
			String count = t == Tab.ALL ? Integer.toString(mine.owned().size()) : null;
			float w = 24 + d.textW(label, 11, true, CAPS_TRACK) + (count == null ? 0 : 7 + d.textW(count, 11, true, 0));
			boolean on = tab == t;
			float hp = OriginUi.hover("cosmetics:tab:" + t.name(), d.over(x, BODY_Y, w, TABS_H));
			d.rect(x, BODY_Y, w, TABS_H, 6, on ? ACC_SOFT : lerp(0x0AFFFFFF, 0x14FFFFFF, hp));
			float lw = d.textMid(label, x + 12, BODY_Y + TABS_H / 2, 11, true, CAPS_TRACK, on ? ACC : lerp(DIM, TEXT, hp));
			if (count != null) {
				d.textMid(count, x + 12 + lw + 7, BODY_Y + TABS_H / 2, 11, true, 0, on ? mul(ACC, 0.8f) : MUTE);
			}
			d.hit(x, BODY_Y, w, TABS_H, () -> {
				tab = t;
				scroll = scrollTarget = 0;
			});
			x += w + 8;
		}
	}

	/** Four across, scrolling down; cards outside the grid are clipped. */
	private void drawGrid(OriginDeck d, CosmeticsService.Mine mine, Look look) {
		List<Tile> tiles = tilesFor(tab, mine);
		int rows = (tiles.size() + COLS - 1) / COLS;
		float contentH = rows == 0 ? 0 : rows * TILE_H + (rows - 1) * GAP + 24;
		maxScroll = Math.max(0, contentH - (GRID_BOTTOM - GRID_TOP));
		scrollTarget = Math.min(scrollTarget, maxScroll);
		scroll = Math.min(scroll, maxScroll);
		if (tiles.isEmpty()) {
			d.textCenter("Nothing here yet.", LIST_X + LIST_W / 2, GRID_TOP + 60, 14, false, 0, MUTE);
			return;
		}
		d.clip(LIST_X - 4, GRID_TOP - 4, LIST_W + 8, GRID_BOTTOM - GRID_TOP + 4);
		for (int i = 0; i < tiles.size(); i++) {
			float x = LIST_X + (i % COLS) * (TILE_W + GAP);
			float y = GRID_TOP + (i / COLS) * (TILE_H + GAP) - (float) scroll;
			if (y + TILE_H < GRID_TOP - 4 || y > GRID_BOTTOM) {
				continue;
			}
			drawTile(d, tiles.get(i), look, x, y);
		}
		d.unclip();
		if (tab == Tab.THEMES && !mine.plus()) {
			// Themes are Origin+ menu unlocks, never sold: a non-member sees only "None" here, so say why.
			d.textCenter("Menu themes come with Origin+.", LIST_X + LIST_W / 2, GRID_TOP + TILE_H + 44 - (float) scroll, 13, false, 0, DIM);
		}
		double op = Mods.metaNum("menuBgOpacity", 1.0);
		if (op > 0.02 && maxScroll > 0 && scroll < maxScroll - 1) {
			d.gradient(LIST_X - 4, GRID_BOTTOM - 40, LIST_W + 8, 40, mul(PANEL, 0), mul(PANEL, (float) op));
		}
		scrollbar(d, GRID_TOP, GRID_BOTTOM);
	}

	private void drawTile(OriginDeck d, Tile t, Look look, float x, float y) {
		boolean selected = t.none() ? !wearsAnything(look)
				: t.id() == null ? look.get(t.slot()) == null : t.id().equals(look.get(t.slot()));
		boolean hov = !saving && d.over(x, y, TILE_W, TILE_H);
		float hp = OriginUi.hover("cosmetics:tile:" + t.slot() + ":" + t.id(), hov);
		int fill = lerp(CARD, OriginDeck.CARD_H, hp);
		d.rect(x, y, TILE_W, TILE_H, 8, fill, selected ? mul(ACC, 0.85f) : lerp(LINE, 0x29F1E9D2, hp));
		if (!saving) {
			d.hit(x, y, TILE_W, TILE_H, () -> pick(t));
		}

		drawArt(d, t, x + TILE_W / 2, y + 62, fill);
		d.textCenter(d.fit(t.label(), TILE_W - 20, 13.5f, true, 0), x + TILE_W / 2, y + 126, 13.5f, true, 0,
				selected || hp > 0.5f ? TEXT : DIM);
		d.textCenter(caption(t), x + TILE_W / 2, y + 146, 10, true, 1.6f, MUTE);

		if (t.id() != null && Cosmetics.isPlusOnly(t.id())) {
			// members-only: the Origin mark in the corner (+ the caption below)
			d.logo(x + TILE_W - 18, y + 16, 16, 0.2f);
		}
		if (selected) {
			String badge = t.id() == null ? "ON" : "WORN";
			float bw = 12 + d.textW(badge, 10, true, 1.4f);
			d.rect(x + 8, y + 8, bw, 16, 4, ACC_SOFT);
			d.textMid(badge, x + 14, y + 16, 10, true, 1.4f, ACC);
		}
	}

	private static String caption(Tile t) {
		if (t.none()) {
			return "TAKE ALL OFF";
		}
		if (t.id() == null) {
			return "DEFAULT";
		}
		if (Cosmetics.isPlusOnly(t.id())) {
			return Cosmetics.Slot.THEME == t.slot() ? "ORIGIN+ THEME" : "ORIGIN+ MEMBERS";
		}
		Cosmetics.Item item = Cosmetics.get(t.id());
		String kind = item == null || item.kind() == null ? "" : item.kind();
		// 1.8.9: Java 8 has no switch expressions, a statement switch on the string
		switch (kind) {
			case "cape":
				return Cosmetics.isAnimated(t.id()) ? "ANIMATED CAPE" : "CAPE";
			case "pack":
				return "BACKPACK";
			case "theme":
				return "MENU THEME";
			default:
				return kind.toUpperCase(Locale.ROOT);
		}
	}

	/** A card's picture, centred on (cx, cy) design px. `bg` is the card's fill. */
	private void drawArt(OriginDeck d, Tile t, float cx, float cy, int bg) {
		if (t.id() == null) {
			d.icon("@close", cx - 14, cy - 14, 28, MUTE);
			return;
		}
		try {
			switch (t.slot()) {
				case CAPE:
					drawCapeArt(d, t, cx, cy);
					break;
				case THEME:
					drawThemeArt(d, t, cx, cy);
					break;
				default:
					if (!drawModelThumb(d, t, cx - TILE_W / 2 + 6, cy - 54, TILE_W - 12, 104)) {
						d.icon("@shirt", cx - 16, cy - 16, 32, MUTE);
					}
			}
		} catch (Throwable ex) {
			d.icon("@shirt", cx - 16, cy - 16, 32, MUTE);   // a picture must never break the screen
		}
	}

	/** The cape's outside face from its own texture. */
	private void drawCapeArt(OriginDeck d, Tile t, float cx, float cy) {
		CapeTextures.Face face = CapeTextures.face(t.id());
		if (face == null) {
			if (!CapeTextures.loading(t.id())) {
				d.icon("@shirt", cx - 16, cy - 16, 32, MUTE);
			}
			return;
		}
		// 42x67 design px (10:16), in physical px like everything the deck draws
		int x0 = Math.round(d.ox + (cx - 21) * d.s), y0 = Math.round(d.oy + (cy - 33.5f) * d.s);
		int w = Math.round(42 * d.s), h = Math.round(67 * d.s);
		Gfx.defaultBlend();
		GlStateManager.color(1f, 1f, 1f, d.alpha);   // fixed function: the GL colour tints the blit
		d.g.blit(face.tex(), x0, y0, w, h, face.u(), face.v(), face.w(), face.h(), face.texW(), face.texH());
		Gfx.resetColor();
	}

	/** Sizes of theme preview pictures (0,0 = unreadable), read once. */
	private static final Map<ResourceLocation, int[]> PICTURE_SIZE = new HashMap<>();

	// 1.8.9: no NativeImage; the picture is read once as a BufferedImage just for its size
	// (IResource isn't Closeable, its stream is; TextureUtil.readBufferedImage closes it).
	private static int[] pictureSize(ResourceLocation rl) {
		int[] size = PICTURE_SIZE.get(rl);
		if (size == null) {
			try {
				InputStream in = Minecraft.getMinecraft().getResourceManager().getResource(rl).getInputStream();
				BufferedImage img = TextureUtil.readBufferedImage(in);
				size = new int[] {img.getWidth(), img.getHeight()};
			} catch (Exception e) {
				size = new int[] {0, 0};
			}
			PICTURE_SIZE.put(rl, size);
		}
		return size;
	}

	/** A theme's preview picture (the mod menu in its palette), or three colour swatches if there isn't one. */
	private void drawThemeArt(OriginDeck d, Tile t, float cx, float cy) {
		float boxW = TILE_W - 28, boxH = 96;
		ResourceLocation rl = CosmeticCatalog.texture(t.id());
		int[] size = pictureSize(rl);
		if (size[0] > 0 && size[1] > 0) {
			float k = Math.min(boxW / size[0], boxH / size[1]);
			float w = size[0] * k, h = size[1] * k;
			int x0 = Math.round(d.ox + (cx - w / 2) * d.s), y0 = Math.round(d.oy + (cy - h / 2) * d.s);
			Gfx.defaultBlend();
			GlStateManager.color(1f, 1f, 1f, d.alpha);
			d.g.blit(rl, x0, y0, Math.round(w * d.s), Math.round(h * d.s), 0f, 0f, size[0], size[1], size[0], size[1]);
			Gfx.resetColor();
			return;
		}
		CosmeticDef def = CosmeticCatalog.def(t.id());
		if (def == null || def.theme == null) {
			d.icon("@shirt", cx - 16, cy - 16, 32, MUTE);
			return;
		}
		float w = Math.min(boxW, 150), h = 84, x = cx - w / 2, y = cy - h / 2;
		ThemeColors th = def.theme;
		d.rect(x, y, w, h, 8, th.deck("PANEL", PANEL), th.deck("LINE2", LINE2));
		d.rect(x + 10, y + 10, w - 20, 34, 6, th.deck("CARD", CARD));
		d.rect(x + 18, y + 22, 52, 10, 5, th.deck("TEXT", TEXT));
		d.rect(x + 10, y + 54, 56, 20, 6, th.deck("ACC", ACC));
		d.rect(x + 74, y + 54, 24, 20, 6, th.deck("ACC_D", ACC_D));
	}

	/**
	 * A hat, mask, wing or backpack: the real model on your character, zoomed to
	 * the part it sits on, swaying a little. Drawn through MenuPlayerPreview with
	 * only this item worn. False if it couldn't be drawn (the caller shows an icon).
	 *
	 * 1.8.9: like the big preview, in physical px straight under the deck's pose
	 * (the GL matrix stack), so there is no GUI-px round trip.
	 */
	private boolean drawModelThumb(OriginDeck d, Tile t, float x, float y, float w, float h) {
		boolean back = t.slot() == Cosmetics.Slot.BACK;
		boolean face = t.slot() == Cosmetics.Slot.FACE;
		float blocks = back ? 1.7f : face ? 0.9f : 1.15f;   // how much of the world fits the tile's height
		float focus = back ? 1.15f : face ? 1.64f : 1.72f;  // height above the feet at the tile's centre, blocks
		float sway = (float) Math.sin(Minecraft.getSystemTime() / 1100.0) * 22f;
		float turn = (back ? 200f : 20f) + sway;           // the back for wings / packs, the front for the rest
		boolean drew;
		d.clip(x, y, w, h);
		try {
			float size = h * d.s / blocks;
			float px = d.ox + (x + w / 2) * d.s;
			float py = d.oy + (y + h / 2) * d.s + (focus - MenuPlayerPreview.HEIGHT / 2f) * size;
			drew = MenuPlayerPreview.renderThumb(px, py, size, turn, Look.NONE.with(t.slot(), t.id()));
		} catch (Throwable ex) {
			drew = false;
		} finally {
			// The model sits far forward in depth; wipe the depth it left in this tile
			// (the scissor bounds the clear) so the WORN tag drawn after it stays on top.
			org.lwjgl.opengl.GL11.glDepthMask(true);
			org.lwjgl.opengl.GL11.glClear(org.lwjgl.opengl.GL11.GL_DEPTH_BUFFER_BIT);
			d.unclip();
		}
		return drew;
	}

	// ---- moving worn items (up / down; head + face items every way) ----
	private static final float ADJ_ROW_H = 30, ADJ_BTN = 24;

	/** Design y where the position rows start (clicks below it are buttons, not a drag). */
	private float adjustTop = PREV_Y + PREV_H;
	/** Tweaks shown but not saved yet, and when to save them (a run of clicks saves once). */
	private volatile Look pendingAdjust = null;
	private long adjustSaveAt = 0;
	/** The head / face item whose sideways + forward rows are open (one at a time), or null. */
	private Cosmetics.Slot moving = null;

	/** The worn slots that get a row, top of the body down. */
	private List<Cosmetics.Slot> adjustableSlots(Look look) {
		List<Cosmetics.Slot> out = new ArrayList<>();
		if (status() != CosmeticsService.Status.READY || mine() == null) {
			return out;
		}
		for (Cosmetics.Slot slot : BODY_SLOTS) {
			if (look.get(slot) != null && Cosmetics.get(look.get(slot)) != null) {
				out.add(slot);
			}
		}
		return out;
	}

	private static String slotLabel(Cosmetics.Slot slot, String id) {
		Cosmetics.Item it = Cosmetics.get(id);
		String kind = it == null || it.kind() == null ? slot.key : it.kind();
		// 1.8.9: Java 8 has no switch expressions
		return "pack".equals(kind) ? "BACKPACK" : kind.toUpperCase(Locale.ROOT);
	}

	/** "+1.5", "0", "-2" (model px; one click = half a skin pixel). */
	private static String adjustText(float v) {
		if (v == 0f) {
			return "0";
		}
		String n = v == Math.round(v) ? Integer.toString(Math.round(Math.abs(v))) : Float.toString(Math.abs(v));
		return (v > 0 ? "+" : "-") + n;
	}

	/** "L1", "R1.5", "0": sideways, as the player sees their own back (+x = the player's left). */
	private static String sideText(float v) {
		return v == 0f ? "0" : (v > 0 ? "L" : "R") + adjustText(Math.abs(v)).substring(1);
	}

	/** Rows under the preview: one per worn item, plus sideways + forward for the head / face item opened. */
	private int adjustRowCount(List<Cosmetics.Slot> rows) {
		return rows.size() + (moving != null && rows.contains(moving) ? 2 : 0);
	}

	/**
	 * One row: the item's kind, then down / value / up, and a reset once it has moved.
	 * Head and face items' kind is a toggle that opens their sideways + forward rows.
	 */
	private void drawAdjustRow(OriginDeck d, final Cosmetics.Slot slot, Look look, float x, float y, float w) {
		float v = look.adjust(slot);
		float mid = y + ADJ_ROW_H / 2;
		String label = slotLabel(slot, look.get(slot));
		if (CosmeticsService.Adjust.movesFreely(slot)) {
			float lw = d.textW(label, 10.5f, true, CAPS_TRACK);
			final boolean open = moving == slot;
			float hp = OriginUi.hover("cosmetics:adj:more:" + slot, d.over(x - 4, mid - ADJ_BTN / 2, lw + 26, ADJ_BTN));
			d.textMid(label, x, mid, 10.5f, true, CAPS_TRACK, lerp(DIM, TEXT, hp));
			d.icon(open ? "@chev-down" : "@chev-right", x + lw + 6, mid - 6, 12, lerp(MUTE, TEXT, hp));
			d.hit(x - 4, mid - ADJ_BTN / 2, lw + 26, ADJ_BTN, () -> moving = open ? null : slot);
		} else {
			d.textMid(label, x, mid, 10.5f, true, CAPS_TRACK, DIM);
		}
		drawStepper(d, slot, CosmeticsService.Adjust.Axis.Y, v, adjustText(v), false, x, mid, w);
	}

	/** An opened head / face item's sideways or forward row, indented under its own row. */
	private void drawAxisRow(OriginDeck d, Cosmetics.Slot slot, CosmeticsService.Adjust.Axis axis, Look look, float x,
			float y, float w) {
		float v = look.adjust(slot, axis);
		float mid = y + ADJ_ROW_H / 2;
		boolean side = axis == CosmeticsService.Adjust.Axis.X;
		d.textMid(side ? "SIDEWAYS" : "FORWARD", x + 14, mid, 9.5f, true, CAPS_TRACK, MUTE);
		// sideways: the left arrow moves it to the player's left (+x), as you see your own back in third person
		drawStepper(d, slot, axis, v, side ? sideText(v) : adjustText(v), side, x, mid, w);
	}

	/**
	 * Two buttons around the value at the row's right end, and a reset once moved: down / up
	 * chevrons (left one lowers), or, `sideways`, left / right chevrons (left one = the player's left, +).
	 */
	private void drawStepper(OriginDeck d, final Cosmetics.Slot slot, final CosmeticsService.Adjust.Axis axis,
			final float v, String text, boolean sideways, float x, float mid, float w) {
		float rightX = x + w - ADJ_BTN;
		float valW = 34;
		float leftX = rightX - valW - ADJ_BTN;
		final float step = sideways ? CosmeticsService.Adjust.STEP : -CosmeticsService.Adjust.STEP;   // what the LEFT button adds
		boolean canLeft = sideways ? v < CosmeticsService.Adjust.MAX : v > -CosmeticsService.Adjust.MAX;
		boolean canRight = sideways ? v > -CosmeticsService.Adjust.MAX : v < CosmeticsService.Adjust.MAX;
		String k = slot + ":" + axis;
		adjustButton(d, "cosmetics:adj:l:" + k, leftX, mid - ADJ_BTN / 2, sideways ? "@chev-left" : "@chev-down", false,
				canLeft, () -> nudge(slot, axis, v + step));
		d.textCenter(text, leftX + ADJ_BTN + valW / 2, mid + 4.5f, 12, true, 0, v == 0f ? MUTE : TEXT);
		adjustButton(d, "cosmetics:adj:r:" + k, rightX, mid - ADJ_BTN / 2, sideways ? "@chev-right" : "@chev-down", !sideways,
				canRight, () -> nudge(slot, axis, v - step));
		if (v != 0f) {
			float rx = leftX - 8 - ADJ_BTN;
			float hp = OriginUi.hover("cosmetics:adj:reset:" + k, d.over(rx, mid - ADJ_BTN / 2, ADJ_BTN, ADJ_BTN));
			d.icon("@reset", rx + 5, mid - 7, 14, lerp(MUTE, TEXT, hp));
			d.hit(rx, mid - ADJ_BTN / 2, ADJ_BTN, ADJ_BTN, () -> nudge(slot, axis, 0f));
		}
	}

	private void adjustButton(OriginDeck d, String key, float x, float y, String icon, boolean turn, boolean enabled,
			Runnable onClick) {
		float hp = OriginUi.hover(key, enabled && d.over(x, y, ADJ_BTN, ADJ_BTN));
		d.rect(x, y, ADJ_BTN, ADJ_BTN, 6, lerp(0x0AFFFFFF, 0x1AFFFFFF, hp), enabled ? LINE2 : LINE);
		int color = !enabled ? mul(MUTE, 0.5f) : lerp(DIM, TEXT, hp);
		float ix = x + 5, iy = y + 5, is = 14;
		if (turn) {
			// the atlas has no up chevron: the down one, turned half round its own centre.
			// 1.8.9: a turn, not 1.21.1's y flip -- a mirror reverses the quad's winding,
			// and the GUI's quads may be face-culled on the fixed-function path.
			Pose pose = d.g.pose();
			float pcx = d.ox + (ix + is / 2) * d.s, pcy = d.oy + (iy + is / 2) * d.s;
			pose.pushPose();
			try {
				pose.translate(pcx, pcy, 0);
				pose.mulPose(Pose.Axis.ZP.rotationDegrees(180f));
				pose.translate(-pcx, -pcy, 0);
				d.icon(icon, ix, iy, is, color);
			} finally {
				pose.popPose();
			}
		} else {
			d.icon(icon, ix, iy, is, color);
		}
		if (enabled) {
			d.hit(x, y, ADJ_BTN, ADJ_BTN, onClick);
		}
	}

	/** Moves `slot`'s item to `to` (model px) along `axis`: shown at once, saved after a short pause. */
	private void nudge(Cosmetics.Slot slot, CosmeticsService.Adjust.Axis axis, float to) {
		Look now = wearing();
		Look next = now.withAdjust(now.adjust().with(slot, axis, to));
		if (next.equals(now)) {
			return;
		}
		if (DEMO) {
			demoLook = next;
			return;
		}
		CosmeticsService.show(next);
		pendingAdjust = next;
		adjustSaveAt = System.currentTimeMillis() + 700;
	}

	@Override
	public void removed() {
		super.removed();
		Look pending = pendingAdjust;
		if (pending != null) {
			pendingAdjust = null;
			CosmeticsService.wear(pending);   // closed mid-run of clicks: still save it
		}
	}

	/** Your character, turning slowly (drag to spin). */
	private void drawPreview(OriginDeck d) {
		float x = PREV_X, y = PREV_Y, w = PREV_W, h = PREV_H;
		Look worn = wearing();
		List<Cosmetics.Slot> rows = adjustableSlots(worn);
		float rowsH = rows.isEmpty() ? 0 : adjustRowCount(rows) * ADJ_ROW_H + 10;
		boolean hov = d.over(x, y, w, h) || dragFrom != null;
		d.rect(x, y, w, h, 8, CARD, hov ? 0x29F1E9D2 : LINE);
		net.minecraft.util.Session user = Minecraft.getMinecraft().getSession();
		if (user != null && user.getUsername() != null) {
			d.textCenter(d.fit(user.getUsername(), w - 40, 15, true, 0), x + w / 2, y + 36, 15, true, 0, TEXT);
		}
		// "drag to spin" hint along the bottom
		String hint = "DRAG TO SPIN";
		float hw = d.textW(hint, 10, true, 1.6f);
		float hx = x + (w - hw) / 2, hy = y + h - 28;
		d.icon("@chev-left", hx - 20, hy - 6, 12, MUTE);
		d.textMid(hint, hx, hy, 10, true, 1.6f, MUTE);
		d.icon("@chev-right", hx + hw + 8, hy - 6, 12, MUTE);

		// position rows between the player and the hint, one per worn item
		adjustTop = rows.isEmpty() ? y + h + 4 : y + h - 44 - rowsH;   // no rows: the whole card drags (click limit is adjustTop - 4)
		if (!rows.isEmpty()) {
			d.rect(x + 16, adjustTop - 2, w - 32, 1, 0, LINE);
			float ry = adjustTop + 4;
			for (Cosmetics.Slot slot : rows) {
				drawAdjustRow(d, slot, worn, x + 20, ry, w - 40);
				ry += ADJ_ROW_H;
				if (slot == moving) {
					drawAxisRow(d, slot, CosmeticsService.Adjust.Axis.X, worn, x + 20, ry, w - 40);
					drawAxisRow(d, slot, CosmeticsService.Adjust.Axis.Z, worn, x + 20, ry + ADJ_ROW_H, w - 40);
					ry += 2 * ADJ_ROW_H;
				}
			}
		}

		// the player: feet a little above the hint (and the rows), ~half the card tall,
		// so a halo (it rises ~1.4x the body height off the floor) stays clear of the name
		float cx = x + w / 2;
		float feet = y + h - 76 - rowsH;
		float tall = Math.min(Math.min(w * 0.9f, h * 0.5f), (feet - (y + 64)) / 1.4f);
		float cy = feet - tall / 2;
		d.rect(cx - 52, feet - 4, 104, 10, 5, mul(0xFF000000, 0.35f));   // floor shadow
		OriginUi.softGlow(d.g, d.ox + cx * d.s, d.oy + cy * d.s, 340 * d.s, mul(0xFFFFFFFF, 0.06f * d.alpha));

		boolean drew;
		d.clip(x + 1, y + 1, w - 2, h - 2);
		try {
			// 1.8.9: in physical px, under the deck's own pose (the GL matrix
			// stack), in front of the panel.
			float px = d.ox + cx * d.s, py = d.oy + cy * d.s;
			float size = tall * d.s / MenuPlayerPreview.HEIGHT;
			EntityPlayerSP player = Minecraft.getMinecraft().thePlayer;
			drew = player != null ? drawWorldPlayer(player, px, py, size)
					: MenuPlayerPreview.render(px, py, size, yaw, worn);
		} catch (Throwable t) {
			drew = false;
		} finally {
			d.unclip();
		}
		if (!drew) {
			d.textCenter("Join a world to", cx, cy - 10, 13, false, 0, MUTE);
			d.textCenter("see your preview", cx, cy + 10, 13, false, 0, MUTE);
		}
	}

	/**
	 * In a world: your real player (armour, held item, cape physics), through
	 * {@link #drawEntity}. Vanilla draws at the FEET, so the centre point moves
	 * down half the height. 1.8.9's body yaw 0 faces the viewer (1.16.5's
	 * renderEntityInInventory adds 180 itself), so `yaw` goes on as is.
	 */
	private boolean drawWorldPlayer(EntityPlayerSP player, float x, float y, float size) {
		float scale = Math.max(1f, size * MenuPlayerPreview.HEIGHT / player.height);
		float feetY = y + player.height * scale / 2f;
		drawEntity(x, feetY, scale, yaw, player, framePartialTick);
		return true;
	}

	/**
	 * 1.8.9: GuiInventory.drawEntityOnScreen step for step, with the body turned
	 * to `yaw` and the head level instead of following the mouse; the camera
	 * tilt is vanilla's for the mouse at y = -14.31 (atan(-14.31 / 40) * 20 =
	 * -6.9 deg, 1.21.1's rotateX(-0.12)). The entity's real rotations are saved
	 * and restored around the draw, so the player's actual facing is never
	 * touched. Float position / scale: the deck's pose is physical px.
	 */
	private static void drawEntity(float x, float feetY, float scale, float yaw, EntityPlayerSP ent, float partial) {
		// the deck's 2D draws may leave depth testing off; a model needs it for its
		// own overlapping parts (the GUI's depth was cleared before the screen drew)
		boolean depth = org.lwjgl.opengl.GL11.glIsEnabled(org.lwjgl.opengl.GL11.GL_DEPTH_TEST);
		GlStateManager.enableDepth();
		GlStateManager.depthMask(true);
		GlStateManager.enableColorMaterial();
		GlStateManager.pushMatrix();
		float body = ent.renderYawOffset, prevBody = ent.prevRenderYawOffset, rot = ent.rotationYaw,
				prevRot = ent.prevRotationYaw, pitch = ent.rotationPitch, prevPitch = ent.prevRotationPitch,
				head = ent.rotationYawHead, prevHead = ent.prevRotationYawHead;
		try {
			// in front of the panel whatever the size (the model reaches ~0.6 block toward the viewer)
			GlStateManager.translate(x, feetY, 50.0F + scale);
			GlStateManager.scale(-scale, scale, scale);
			GlStateManager.rotate(180.0F, 0.0F, 0.0F, 1.0F);
			GlStateManager.rotate(135.0F, 0.0F, 1.0F, 0.0F);
			RenderHelper.enableStandardItemLighting();
			GlStateManager.rotate(-135.0F, 0.0F, 1.0F, 0.0F);
			GlStateManager.rotate(-((float) Math.atan(-14.31f / 40.0F)) * 20.0F, 1.0F, 0.0F, 0.0F);
			ent.renderYawOffset = ent.prevRenderYawOffset = yaw;
			ent.rotationYaw = ent.prevRotationYaw = yaw;
			ent.rotationPitch = ent.prevRotationPitch = 0f;
			ent.rotationYawHead = ent.prevRotationYawHead = yaw;
			RenderManager rm = Minecraft.getMinecraft().getRenderManager();
			rm.setPlayerViewY(180.0F);
			rm.setRenderShadow(false);
			// the real partial tick: with a fixed 1.0 the cape sway and animated
			// cosmetics (ageInTicks) stepped at 20 Hz -- the choppy preview
			rm.renderEntityWithPosYaw(ent, 0.0D, 0.0D, 0.0D, 0.0F, partial);
			rm.setRenderShadow(true);
		} finally {
			ent.renderYawOffset = body;
			ent.prevRenderYawOffset = prevBody;
			ent.rotationYaw = rot;
			ent.prevRotationYaw = prevRot;
			ent.rotationPitch = pitch;
			ent.prevRotationPitch = prevPitch;
			ent.rotationYawHead = head;
			ent.prevRotationYawHead = prevHead;
			GlStateManager.popMatrix();
			RenderHelper.disableStandardItemLighting();
			GlStateManager.disableRescaleNormal();
			GlStateManager.setActiveTexture(OpenGlHelper.lightmapTexUnit);
			GlStateManager.disableTexture2D();
			GlStateManager.setActiveTexture(OpenGlHelper.defaultTexUnit);
			if (!depth) {
				GlStateManager.disableDepth();
			}
		}
	}

	/** 1.8.9: no Util.getPlatform(); the OS browser via AWT, else LWJGL's opener. */
	private static void openStore() {
		try {
			java.awt.Desktop.getDesktop().browse(new java.net.URI(Cosmetics.STORE_URL));
		} catch (Throwable t) {
			try {
				org.lwjgl.Sys.openURL(Cosmetics.STORE_URL);
			} catch (Throwable ignored) {
				// no browser: nothing to do
			}
		}
	}

	/** "Saving..." while a pick is in flight, then the result for a few seconds. */
	private void drawToast(OriginDeck d) {
		String text;
		float a;
		if (saving) {
			text = "Saving...";
			a = 1f;
		} else {
			String m = message;
			long age = System.currentTimeMillis() - messageAt;
			long life = messageIsError ? 5000 : 3200;
			if (m == null || age >= life) {
				return;
			}
			text = m;
			a = age > life - 300 ? (life - age) / 300f : 1f;
		}
		boolean error = !saving && messageIsError;
		float base = d.alpha;
		d.alpha = base * a;
		boolean icon = !saving;
		float tw = d.textW(text, 13, false, 0);
		float w = 14 + (icon ? 22 : 0) + tw + 16;
		float x = LIST_X + (LIST_W - w) / 2, y = H - M - 36 - 8;
		d.rect(x, y, w, 36, 8, 0xFA181D1A, error ? mul(RED, 0.5f) : LINE2);
		float tx = x + 14;
		if (icon) {
			d.icon(error ? "@close" : "@check", tx, y + 11, 14, error ? RED : ACC);
			tx += 22;
		}
		d.textMid(text, tx, y + 18, 13, false, 0, TEXT);
		d.alpha = base;
	}

	// ---- input ----
	@Override
	public boolean mouseClicked(double mx, double my, int button) {
		float x = dX(mx), y = dY(my);
		if (button == 0 && x >= PREV_X && x < PREV_X + PREV_W && y >= PREV_Y && y < adjustTop - 4) {
			dragFrom = (double) x;
			dragYaw = yaw;
			return true;
		}
		return super.mouseClicked(mx, my, button);
	}

	@Override
	public boolean mouseDragged(double mx, double my, int button, double dx, double dy) {
		if (dragFrom != null) {
			// Will (2026-10-12): the turn follows the opposite way to the first build.
			yaw = dragYaw - (float) (dX(mx) - dragFrom) * DRAG_DEG_PER_PX;
			return true;
		}
		return super.mouseDragged(mx, my, button, dx, dy);
	}

	@Override
	public boolean mouseReleased(double mx, double my, int button) {
		if (dragFrom != null) {
			dragFrom = null;
			idleUntil = System.currentTimeMillis() + 2500;
			return true;
		}
		return super.mouseReleased(mx, my, button);
	}

	/**
	 * Click = wear it; click what you already wear = take it off; "None" = take
	 * off everything on the character. A cape and an item that hides it (wings)
	 * replace each other; a backpack and a cape are worn together.
	 */
	private void pick(Tile t) {
		if (saving) {
			return;
		}
		Look now = wearing();
		Look next;
		if (t.none()) {
			next = now.bare();
		} else if (t.id() == null || t.id().equals(now.get(t.slot()))) {
			next = now.with(t.slot(), null);
		} else {
			next = now.with(t.slot(), t.id());
			// Only an item that hides the cape (wings) and a cape replace each other. A backpack
			// wears WITH a cape: the cape hangs further back (capeOffset), as in the store (COSM-1).
			if (t.slot() == Cosmetics.Slot.CAPE) {
				for (Cosmetics.Slot s : Cosmetics.Slot.values()) {
					Cosmetics.Item worn = s == Cosmetics.Slot.CAPE ? null : Cosmetics.get(next.get(s));
					if (worn != null && worn.hidesCape()) {
						next = next.with(s, null);
					}
				}
			} else {
				Cosmetics.Item it = Cosmetics.get(t.id());
				if (it != null && it.hidesCape()) {
					next = next.with(Cosmetics.Slot.CAPE, null);
				}
			}
		}
		if (next.equals(now)) {
			return;
		}
		if (DEMO) {
			demoLook = next;
			showMessage(null);
			return;
		}
		pendingAdjust = null;   // this save carries any height tweaks too
		save(next);
	}

	private void save(Look next) {
		saving = true;
		message = null;
		CosmeticsService.wear(next).thenAccept(error -> {
			saving = false;
			showMessage(error);
		});
	}

	private void showMessage(String error) {
		messageIsError = error != null;
		message = error != null ? error : "Saved. Other Origin players will see it within a few minutes.";
		messageAt = System.currentTimeMillis();
	}
}
