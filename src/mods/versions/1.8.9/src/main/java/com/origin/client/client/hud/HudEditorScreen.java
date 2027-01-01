package com.origin.client.client.hud;

import com.origin.client.client.gui.Gfx;
import com.origin.client.client.gui.OriginDeck;
import com.origin.client.client.gui.OriginModMenuScreen;
import com.origin.client.client.gui.OriginScreen;
import com.origin.client.client.gui.OriginUi;
import com.origin.client.client.gui.Pose;
import com.origin.client.client.mods.Mods;
import com.origin.client.client.theme.OriginTheme;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiScreen;
import org.lwjgl.input.Keyboard;

// The HUD editing workspace, directly over the LIVE game — no dim, no blur.
// Freeform drag, no snapping; thin center guides appear only while dragging.
// Each element shows a SQUARE outline on its backing bounds, boldened on
// hover/select, plus one small resize handle at its FREE corner (the corner
// diagonally opposite the screen corner it's anchored to). Resizing keeps that
// anchored corner fixed and expands away from it — the same way the element
// grows in-game, so what you see here matches what you get.
//
// quick=true IS the Right Shift screen: the editable surface plus the centre
// group from the 2026-10 redesign (design/menu-redesign, scene "rshift"): the
// real Origin mark, ORIGIN CLIENT, and [Waypoints] [MODS] [Cosmetics], drawn
// with OriginDeck so it matches the mod menu exactly.
//
// 1.8.9 port (from 1.16.5): built on OriginScreen, the GuiScreen that speaks
// the modern handler shapes (double GUI-px mouse from the LWJGL event,
// mouseDragged / Released / Scrolled, keyPressed), so the editing logic below
// is 1.16.5's. The HUD keeps drawing behind it (1.8.9 renders GuiIngame before
// the open screen). Key codes are LWJGL2 (Keyboard.KEY_*).
public class HudEditorScreen extends OriginScreen {
	private final boolean quick;
	// Where Esc lands: null = the game; the mod menu passes itself ("Edit HUD" /
	// "Edit position") so the player comes straight back to where they were.
	private final GuiScreen returnTo;
	private final java.util.List<OriginDeck.Hit> hits = new java.util.ArrayList<>();
	private float deckS = 1, deckOx, deckOy;
	// Drawn time since opening (ms): a slow first frame counts as one frame, so it can't swallow the fade.
	private double openMs = 0;
	private long lastFrameNanos = 0;
	// Right Shift still held from the press that opened the editor: OriginScreen turns key
	// repeat on, so the OS auto-repeat of that same hold arrives here as new presses and used
	// to close the editor again. Ignored until that hold is released (the mod menu's rule).
	private boolean rshiftHeldAtOpen = rshiftDownNow();

	private String draggingId = null;
	private double dragOffX, dragOffY, dragX, dragY;
	private boolean dragMoved;   // the mouse moved more than DRAG_DEADZONE since the grab
	private double dragW, dragH; // dragged element's size, for the edge clamp
	private String selectedId = null;
	private String hoveredId = null;

	// resize: fixed (anchored) corner stays put; scale grows from it. Resizing is
	// proportional to how far the cursor is from that corner RELATIVE to where it
	// was on grab (resizeGrabDist), so the element never jumps to the cursor and
	// diagonal drags scale smoothly. A small deadzone absorbs jitter.
	private String resizingId = null;
	private double resizeFixedX, resizeFixedY;
	private int resizeBaseW, resizeBaseH;
	private double resizeGrabDist, resizeStartScale;

	private static final int HANDLE_VIS = 5; // drawn square side (small, tucked into the corner)
	private static final int HANDLE_HIT = 6; // extra click tolerance around it
	private static final int XBTN = 10;      // the hover "turn off" X button, opposite the resize handle
	// Resize feel: cursor must move this far from the grab distance before the
	// element starts scaling (forgiving grab), per B2.
	private static final double RESIZE_DEADZONE = 3.0;
	// A press that moves the mouse less than this is a click, not a drag: it must not save a spot.
	private static final double DRAG_DEADZONE = 2.0;
	// Snap assist: an element center within this many px of a screen center line
	// snaps to it; dragging further than this pulls it back off (B1).
	private static final double SNAP = 6.0;

	public HudEditorScreen() {
		this(false);
	}

	public HudEditorScreen(boolean quick) {
		this(quick, null);
	}

	public HudEditorScreen(boolean quick, GuiScreen returnTo) {
		super(quick ? "Origin" : "HUD Editor");
		this.quick = quick;
		this.returnTo = returnTo;
	}

	@Override
	public void onClose() {
		Minecraft.getMinecraft().displayGuiScreen(returnTo);
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}

	// Preview mode spans the whole screen lifetime — render, measure, AND
	// input hit-testing must all see the same (possibly sample-content) box,
	// otherwise elements like Potions resize against a different size than
	// they display. That mismatch was exactly the "can't resize potions" bug.
	@Override
	protected void init() {
		super.init();
		HudElements.editorPreview = true;
	}

	@Override
	public void removed() {
		HudElements.editorPreview = false;
		finishResize();   // closed mid-resize (Esc with the button held): keep what the player sees
		super.removed();
	}

	/** Ends a resize: the live scale goes to disk in ONE write (mouseDragged only updated it in memory). */
	private void finishResize() {
		if (resizingId == null) {
			return;
		}
		HudElements.Element e = byId(resizingId);
		resizingId = null;
		if (e != null) {
			e.pos().save(e.id());
		}
	}

	// Nothing in a world: the game stays perfectly visible. Outside one (only
	// the dev-shots harness gets here) paint the title backdrop instead of
	// leaving the last frame behind. (1.8.9: GuiScreen has no renderBackground
	// hook to override; render() calls this first.)
	private void renderBackdrop(Gfx g) {
		if (Minecraft.getMinecraft().theWorld == null) {
			com.origin.client.client.render.OriginScreenRenderer.renderTitleBackground(g);
		}
	}

	// The element is anchored to one screen corner; that corner stays fixed and
	// the box grows away from it. The resize handle therefore lives on the FREE
	// corner (diagonally opposite): freeLeft when right-anchored, freeTop when
	// bottom-anchored.
	private static boolean freeLeft(int anchor) {
		return anchor % 3 == 2;
	}

	private static boolean freeTop(int anchor) {
		return anchor / 3 == 2;
	}

	// The hover "turn off" X: sits INSIDE the box at the anchored corner (opposite
	// the resize handle) and its size scales with the BOX (smaller box → smaller X,
	// bigger box → bigger X). Shared by render + click so they always agree.
	private int xBtn(double boxMin) {
		return (int) Math.max(6, Math.min(18, Math.round(boxMin * 0.35)));
	}

	private int xBtnX(int anchor, int ox0, int ox1, int xs) {
		return freeLeft(anchor) ? ox1 - xs : ox0; // inside, at the anchored corner
	}

	private int xBtnY(int anchor, int oy0, int oy1, int xs) {
		return freeTop(anchor) ? oy1 - xs : oy0;
	}

	@Override
	public void render(Gfx g, int mouseX, int mouseY, float partialTick) {
		renderBackdrop(g);
		Minecraft mc = Minecraft.getMinecraft();
		long nanos = System.nanoTime();
		openMs += lastFrameNanos == 0 ? 16.7 : Math.min(50.0, (nanos - lastFrameNanos) / 1_000_000.0);
		lastFrameNanos = nanos;
		float in = (float) OriginTheme.easeOut(Math.min(1.0, openMs / 110.0));
		String hovered = null;

		for (int ei = 0; ei < HudElements.ALL.size(); ei++) {
			HudElements.Element e = HudElements.ALL.get(ei);
			// only enabled mods appear here; positions/settings persist in the
			// config regardless, so a disabled mod comes back exactly where it was
			if (!Mods.on(e.modId())) {
				continue;
			}
			HudPos pos = e.pos();
			int[] size = e.measure().apply(mc);
			if (size[0] <= 0 && size[1] <= 0) {
				// 0x0 = nothing to place right now (an off sub-feature, e.g. the
				// Saturation HUD or a non-separate Locator Bar): no box, no X button
				// -- the X would switch off the whole owning mod.
				continue;
			}
			double w = size[0] * pos.scale, h = size[1] * pos.scale;
			double x = e.id().equals(draggingId) ? dragX : pos.x(width, w);
			double y = e.id().equals(draggingId) ? dragY : pos.y(height, h);

			boolean hover = mouseX >= x - 4 && mouseX < x + w + 4 && mouseY >= y - 4 && mouseY < y + h + 4;
			if (hover) {
				hovered = e.id();
			}
			boolean active = hover || e.id().equals(selectedId) || e.id().equals(draggingId) || e.id().equals(resizingId);

			// One element's fills go out as one draw, like the in-game HUD (HudElements.renderAll): the
			// rounded backing alone is ~15 fills, and unbatched every fill was its own Tessellator draw plus
			// a dozen GL state calls. Same quads, same order (text/pose changes flush first). The minimap
			// flips raw GL state between its Gfx calls, so it stays unbatched.
			boolean batch = !"minimap".equals(e.modId());
			if (batch) {
				Gfx.batchBegin();
			}
			Pose p = g.pose();
			int depth = p.depth();
			try {
				HudElements.drawBacking(g, (int) x, (int) y, (int) w, (int) h, pos.bg);
				float hv = OriginUi.hover(hoverKey(ei, e), active);
				// The backing and the one-pixel selection edge share the same fast curve;
				// there is no delayed second outline or line through the element.
				if (hv > 0.001f) {
					int shade = ((int) Math.round(0x40 * hv) << 24) | 0x303030;
					g.fill((int) x - 4, (int) y - 4, (int) (x + w) + 4, (int) (y + h) + 4, shade);
				}

				// SQUARE outline on the backing bounds — thin (1px) always; hover
				// state is communicated by brightness, not thickness
				int edge = OriginTheme.lerpColor(OriginTheme.STROKE_STRONG, 0xF0FFFFFF, hv);
				squareOutline(g, (int) x - 4, (int) y - 4, (int) (x + w) + 4, (int) (y + h) + 4, 1, edge);

				p.pushPose();
				p.translate(x, y, 0);
				p.scale((float) pos.scale, (float) pos.scale, 1f);
				try {
					if (e.id().equals(ArmorSlotsHud.ID)) {
						ArmorSlotsHud.drawnAt(x, y, pos.scale, size[1]);
					}
					e.renderer().render(g, mc, size[0], size[1]);
				} catch (Throwable ignored) {
					// keep editing even if one element can't preview
				}
				HudElements.popTo(p, depth);   // also unwinds a push the element left behind when it threw

				// small resize handle tucked neatly into the FREE outline corner
				if (active) {
					int ox0 = (int) x - 4, oy0 = (int) y - 4, ox1 = (int) (x + w) + 4, oy1 = (int) (y + h) + 4;
					int hx0 = freeLeft(pos.anchor) ? ox0 : ox1 - HANDLE_VIS;
					int hy0 = freeTop(pos.anchor) ? oy0 : oy1 - HANDLE_VIS;
					boolean hh = mouseX >= hx0 - HANDLE_HIT && mouseX <= hx0 + HANDLE_VIS + HANDLE_HIT
							&& mouseY >= hy0 - HANDLE_HIT && mouseY <= hy0 + HANDLE_VIS + HANDLE_HIT;
					g.fill(hx0 - 1, hy0 - 1, hx0 + HANDLE_VIS + 1, hy0 + HANDLE_VIS + 1, 0xC0000000);
					g.fill(hx0, hy0, hx0 + HANDLE_VIS, hy0 + HANDLE_VIS, hh ? 0xFFFFFFFF : 0xF0F0F0F0);

					// X toggle in the corner OPPOSITE the resize handle (the anchored
					// corner). Placed just OUTSIDE the element's box so it never covers the
					// content/text, and scaled with the element so it grows/shrinks as you
					// resize. Clamped to stay on screen.
					int xs = xBtn(Math.min(w, h));
					int xbx = xBtnX(pos.anchor, ox0, ox1, xs);
					int xby = xBtnY(pos.anchor, oy0, oy1, xs);
					boolean xh = mouseX >= xbx && mouseX <= xbx + xs && mouseY >= xby && mouseY <= xby + xs;
					// Invisible until the element is hovered (we're inside `if (active)`);
					// a soft 60% red ✕ with NO box, firming to full red when pointed at.
					// Scaled to the box so it never crowds the letters. (1.8.9's
					// FontRenderer draws it from its unicode glyph pages.)
					int xcol = xh ? 0xFFF08A90 : 0x99F08A90;
					float gs = xs / (float) XBTN;
					Pose xp = g.pose();
					xp.pushPose();
					xp.translate(xbx + xs / 2f, xby + xs / 2f, 0);
					xp.scale(gs, gs, 1f);
					g.drawString(font, "✕", -font.getStringWidth("✕") / 2, -4, xcol, false);
					xp.popPose();
				}

				// center guides while dragging: they light up exactly when the element
				// is snapped to a center line (B1), so the guide doubles as snap feedback.
				if (e.id().equals(draggingId)) {
					double ccx = x + w / 2, ccy = y + h / 2;
					if (Math.abs(ccx - width / 2.0) <= SNAP) {
						g.fill(width / 2, 0, width / 2 + 1, height, 0x99FFFFFF);
					}
					if (Math.abs(ccy - height / 2.0) <= SNAP) {
						g.fill(0, height / 2, width, height / 2 + 1, 0x99FFFFFF);
					}
				}
			} finally {
				if (batch) {
					Gfx.batchEnd();
				}
			}
		}
		this.hoveredId = hovered;

		if (quick) {
			renderQuickGroup(g, mouseX, mouseY, in);
		}
	}

	/**
	 * The Right Shift centre group, in design px around the screen centre (the
	 * mock's 1080p numbers): the mark rises out from behind the wordmark on open.
	 */
	private void renderQuickGroup(Gfx g, int mouseX, int mouseY, float in) {
		// 1.8.9: no Window object -- framebuffer size via the Gfx helpers; the deck
		// gets the live double GUI-px mouse (finer than render's int coordinates)
		int winW = Gfx.windowWidth(), winH = Gfx.windowHeight();
		deckS = OriginDeck.scale(winW, winH, 920, 580);
		deckOx = winW / 2f;
		deckOy = winH / 2f;
		OriginDeck d = new OriginDeck(g, deckS, deckOx, deckOy, mouseGuiX(), mouseGuiY(), hits);
		d.alpha = in;
		// the wordmark sits straight on the game world (this screen never has a
		// panel), so it always gets the kit's see-through legibility; the buttons'
		// own opaque fills keep their labels as they were drawn
		d.seeThrough = true;

		float logoY = (float) OriginTheme.lerp(-40, -92, in);
		d.logo(0, logoY, 96, 0.2f);
		float ow = d.textW("ORIGIN", 22, true, 1f), gap = 8, cw = d.textW("CLIENT", 22, false, 1f);
		float wx = -(ow + gap + cw) / 2f;
		d.textMid("ORIGIN", wx, -19, 22, true, 1f, OriginDeck.TEXT);
		d.textMid("CLIENT", wx + ow + gap, -19, 22, false, 1f, OriginDeck.DIM);

		// Two icons either side of MODS so the group stays centred under the mark
		// (Friends joined 2026-10-12; Settings balances it on the left).
		quickButton(d, "@title-options", null, -182, 44, () -> Minecraft.getMinecraft().displayGuiScreen(
				new OriginModMenuScreen().settingsTab()));
		quickButton(d, "waypoints", null, -130, 44, () -> Minecraft.getMinecraft().displayGuiScreen(
				new com.origin.client.client.waypoints.WaypointScreen()));
		quickButton(d, null, "MODS", -78, 156, () -> Minecraft.getMinecraft().displayGuiScreen(new OriginModMenuScreen()));
		quickButton(d, "@shirt", null, 86, 44, () -> Minecraft.getMinecraft().displayGuiScreen(
				new com.origin.client.client.gui.CosmeticsScreen(this)));
		quickButton(d, "@user", null, 138, 44, () -> Minecraft.getMinecraft().displayGuiScreen(
				new com.origin.client.client.gui.FriendsScreen(this)));
		if (com.origin.client.client.social.SocialClient.attention() > 0) {
			d.circle(138 + 44 - 7, 17 + 7, 3.5f, OriginDeck.ACC);   // something waiting in Friends
		}
		d.end();
	}

	private void quickButton(OriginDeck d, String icon, String label, float x, float w, Runnable action) {
		float y = 17, h = 44;
		boolean hov = d.over(x, y, w, h);
		float hp = OriginUi.hover("rshift:" + (label != null ? label : icon), hov);
		d.rect(x, y, w, h, 7, OriginDeck.lerp(OriginDeck.withAlpha(OriginDeck.PANEL, 0xC7), OriginDeck.withAlpha(OriginDeck.CARD_H, 0xE6), hp), OriginDeck.lerp(0x1AFFFFFF, 0x38FFFFFF, hp));
		if (icon != null) {
			d.icon(icon, x + (w - 19) / 2f, y + (h - 19) / 2f, 19, OriginDeck.TEXT);
		} else {
			d.textCenter(label, x + w / 2f, y + h / 2f, 12.5f, true, 3f, OriginDeck.TEXT);
		}
		d.hit(x, y, w, h, action);
	}

	private static void squareOutline(Gfx g, int x0, int y0, int x1, int y1, int t, int color) {
		g.fill(x0, y0, x1, y0 + t, color);          // top
		g.fill(x0, y1 - t, x1, y1, color);          // bottom
		g.fill(x0, y0, x0 + t, y1, color);          // left
		g.fill(x1 - t, y0, x1, y1, color);          // right
	}

	@Override
	public boolean mouseClicked(double mx, double my, int button) {
		if (button != 0) {
			return super.mouseClicked(mx, my, button);
		}
		if (quick) {
			double gs = Gfx.guiScale();
			if (OriginDeck.click(hits, OriginDeck.toDesign(mx, gs, deckOx, deckS), OriginDeck.toDesign(my, gs, deckOy, deckS))) {
				return true;
			}
		}

		Minecraft mc = Minecraft.getMinecraft();
		for (int i = HudElements.ALL.size() - 1; i >= 0; i--) {
			HudElements.Element e = HudElements.ALL.get(i);
			if (!Mods.on(e.modId())) {
				continue;
			}
			HudPos pos = e.pos();
			int[] size = e.measure().apply(mc);
			if (size[0] <= 0 && size[1] <= 0) {
				// 0x0 = nothing to place right now (an off sub-feature, e.g. the
				// Saturation HUD or a non-separate Locator Bar): no box, no X button
				// -- the X would switch off the whole owning mod.
				continue;
			}
			double w = size[0] * pos.scale, h = size[1] * pos.scale;
			double x = pos.x(width, w), y = pos.y(height, h);
			int ox0 = (int) x - 4, oy0 = (int) y - 4, ox1 = (int) (x + w) + 4, oy1 = (int) (y + h) + 4;
			int hx0 = freeLeft(pos.anchor) ? ox0 : ox1 - HANDLE_VIS;
			int hy0 = freeTop(pos.anchor) ? oy0 : oy1 - HANDLE_VIS;
			// X toggle in the anchored corner (opposite the handle): turn the mod
			// off and drop it from the overlay. Tested before handle/body.
			int xs = xBtn(Math.min(w, h));
			int xbx = xBtnX(pos.anchor, ox0, ox1, xs);
			int xby = xBtnY(pos.anchor, oy0, oy1, xs);
			if (mx >= xbx && mx <= xbx + xs && my >= xby && my <= xby + xs) {
				Mods.setOn(e.modId(), false);
				if (e.id().equals(selectedId)) {
					selectedId = null;
				}
				return true;
			}
			// free-corner handle first, so it wins over the body
			if (mx >= hx0 - HANDLE_HIT && mx <= hx0 + HANDLE_VIS + HANDLE_HIT
					&& my >= hy0 - HANDLE_HIT && my <= hy0 + HANDLE_VIS + HANDLE_HIT) {
				selectedId = e.id();
				resizingId = e.id();
				// anchored (fixed) element corner = opposite the free corner
				// A centred axis (anchor column / row 1) keeps the box's CENTRE fixed
				// (HudPos re-centres it as it scales), so the centre is the reference
				// there; measuring from the edge made a centred piece drift off the cursor.
				// (A piece that grows right from the centre column pivots on its left edge.)
				resizeFixedX = HudLayout.pivotX(e.id(), pos.anchor, x, w);
				resizeFixedY = pos.anchor / 3 == 1 ? y + h / 2 : freeTop(pos.anchor) ? y + h : y;
				resizeBaseW = size[0];
				resizeBaseH = size[1];
				// Reference for proportional resizing: the element scales relative
				// to how far the cursor is from the fixed corner vs. at this grab,
				// so it never snaps to the cursor on the first move.
				resizeStartScale = pos.scale;
				resizeGrabDist = Math.max(1.0, Math.hypot(mx - resizeFixedX, my - resizeFixedY));
				return true;
			}
			if (mx >= x - 4 && mx < x + w + 4 && my >= y - 4 && my < y + h + 4) {
				selectedId = e.id();
				draggingId = e.id();
				dragOffX = mx - x;
				dragOffY = my - y;
				dragX = x;
				dragY = y;
				dragMoved = false;
				dragW = w;
				dragH = h;
				return true;
			}
		}
		selectedId = null;
		return super.mouseClicked(mx, my, button);
	}

	@Override
	public boolean mouseDragged(double mx, double my, int button, double dx, double dy) {
		if (resizingId != null) {
			HudElements.Element e = byId(resizingId);
			if (e != null && resizeBaseW > 0 && resizeBaseH > 0) {
				// one HudPos instance: pos() loads a fresh object each call, so
				// setting scale and saving must use the SAME reference.
				HudPos pos = e.pos();
				// Distance from the anchored corner to the cursor. Growth direction
				// follows the handle: pulling the free corner AWAY from the anchor
				// (down+right on a bottom-right handle) grows; toward it shrinks —
				// same for all four corners since the handle is always opposite the
				// anchor. A deadzone makes the grab forgiving.
				double d = Math.hypot(mx - resizeFixedX, my - resizeFixedY);
				if (Math.abs(d - resizeGrabDist) < RESIZE_DEADZONE) {
					return true;
				}
				double raw = resizeStartScale * (d / resizeGrabDist);
				// cap so the growing edge can't leave the screen either
				// (a centred axis grows both ways, so it is capped by its nearer edge)
				double availW = HudLayout.roomX(e.id(), pos.anchor, resizeFixedX, width);
				double availH = pos.anchor / 3 == 1 ? 2 * Math.min(resizeFixedY, height - resizeFixedY)
						: freeTop(pos.anchor) ? resizeFixedY : (height - resizeFixedY);
				double maxS = Math.min(2.5, Math.min(availW / resizeBaseW, availH / resizeBaseH));
				pos.scale = Math.max(0.5, Math.min(maxS, raw));
				pos.saveLive(e.id());   // the disk write happens once, on release
			}
			return true;
		}
		if (draggingId != null) {
			if (!dragMoved) {
				double mvx = mx - dragOffX - dragX, mvy = my - dragOffY - dragY, moved = Math.hypot(mvx, mvy);
				if (moved < DRAG_DEADZONE) {
					return true;
				}
				dragMoved = true;
				// follow from the edge of the deadzone, so the piece doesn't jump by it
				dragOffX += mvx / moved * DRAG_DEADZONE;
				dragOffY += mvy / moved * DRAG_DEADZONE;
			}
			// locked fully on-screen: the whole element AND its 4px outline stay
			// inside the window — it hits the edge and stops, never slipping
			// partway off. (Elements may still overlap each other freely.)
			double maxX = Math.max(4, width - dragW - 4);
			// (the armor strip may touch the bottom: its place is level with the hotbar)
			double maxY = Math.max(4, height - dragH - (draggingId.equals(ArmorSlotsHud.ID) ? 0 : 4));
			dragX = Math.max(4, Math.min(maxX, mx - dragOffX));
			dragY = Math.max(4, Math.min(maxY, my - dragOffY));
			// Assistive snap-to-center: if the element's center is within SNAP of a
			// center line, pull it exactly onto the line. Because dragX/dragY track
			// the cursor, moving the cursor past SNAP naturally releases the snap —
			// the guide is helpful, never a trap.
			double ccx = dragX + dragW / 2.0;
			double ccy = dragY + dragH / 2.0;
			if (Math.abs(ccx - width / 2.0) <= SNAP) {
				dragX = width / 2.0 - dragW / 2.0;
			}
			if (Math.abs(ccy - height / 2.0) <= SNAP) {
				dragY = height / 2.0 - dragH / 2.0;
			}
			return true;
		}
		return super.mouseDragged(mx, my, button, dx, dy);
	}

	@Override
	public boolean mouseReleased(double mx, double my, int button) {
		if (resizingId != null) {
			finishResize();
			return true;
		}
		if (draggingId != null) {
			HudElements.Element e = byId(draggingId);
			if (e != null && dragMoved) {   // a click that didn't move it is no new spot: saving one pins a default
				Minecraft mc = Minecraft.getMinecraft();
				HudPos pos = e.pos();
				int[] size = e.measure().apply(mc);
				pos.setFromAbsolute(dragX, dragY, width, height, size[0] * pos.scale, size[1] * pos.scale);
				pos.save(e.id());
			}
			draggingId = null;
			return true;
		}
		return super.mouseReleased(mx, my, button);
	}

	@Override
	public boolean mouseScrolled(double mx, double my, double sy) {
		String target = hoveredId != null ? hoveredId : selectedId;
		if (target != null) {
			HudElements.Element e = byId(target);
			if (e != null) {
				HudPos pos = e.pos();
				double maxS = 2.5;
				int[] size = e.measure().apply(Minecraft.getMinecraft());
				if (HudLayout.growsRight(target, pos.anchor) && size[0] > 0) {
					// past the right edge it would slide left, the armor strip over the hotbar
					maxS = Math.min(maxS, (width - pos.x(width, size[0] * pos.scale)) / size[0]);
				}
				pos.scale = Math.max(0.5, Math.min(maxS, pos.scale + sy * 0.05));
				pos.save(e.id());   // every notch is a settings change: on disk now (DECISIONS 2026-10-18)
				return true;
			}
		}
		return super.mouseScrolled(mx, my, sy);
	}

	@Override
	public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
		// LWJGL2 codes; anything unhandled falls to the bridge, which sends Esc to onClose()
		if (com.origin.client.client.OriginClientMod.isModMenuKey(keyCode)) {
			if (!rshiftHeldAtOpen && !Keyboard.isRepeatEvent()) {
				onClose();
			}
			return true;
		}
		if (keyCode == Keyboard.KEY_R && hoveredId != null) {
			com.origin.client.client.mods.ModsConfigAccess.resetHud(hoveredId);
			return true;
		}
		return super.keyPressed(keyCode, scanCode, modifiers);
	}

	private static boolean rshiftDownNow() {
		try {
			return com.origin.client.client.OriginClientMod.modMenuKeyDown();
		} catch (Throwable t) {
			return false;
		}
	}

	// 1.8.9: keyTyped only sees key-downs, so the release that ends the opening hold is read here.
	@Override
	public void handleKeyboardInput() throws java.io.IOException {
		super.handleKeyboardInput();
		if (com.origin.client.client.OriginClientMod.isModMenuKey(Keyboard.getEventKey()) && !Keyboard.getEventKeyState()) {
			rshiftHeldAtOpen = false;
		}
	}

	// "hud:<id>" per element, built once: the per-frame concatenation was garbage on every frame.
	private static String[] hoverKeys = new String[0];

	private static String hoverKey(int index, HudElements.Element e) {
		if (index >= hoverKeys.length) {
			hoverKeys = java.util.Arrays.copyOf(hoverKeys, HudElements.ALL.size());
		}
		String k = hoverKeys[index];
		if (k == null) {
			k = "hud:" + e.id();
			hoverKeys[index] = k;
		}
		return k;
	}

	private static HudElements.Element byId(String id) {
		for (HudElements.Element e : HudElements.ALL) {
			if (e.id().equals(id)) {
				return e;
			}
		}
		return null;
	}


}
