package com.origin.client.client.hud;

import net.minecraft.network.chat.TextComponent;

import com.mojang.blaze3d.systems.RenderSystem;

import com.origin.client.client.cosmetics.CosmeticsService;
import com.origin.client.client.cosmetics.PlusBadge;
import com.origin.client.client.mods.Mods;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import com.origin.client.client.gui.Gfx;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.ChatFormatting;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.level.GameType;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.scores.Objective;
import net.minecraft.world.scores.Scoreboard;
import net.minecraft.world.scores.criteria.ObjectiveCriteria;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The Tab Editor's player-list overlay — a full custom draw that REPLACES vanilla's
 * {@code PlayerTabOverlay.render} (cancelled from PlayerTabOverlayMixin). Drawing it
 * ourselves is what makes every option — heads on/off, ping bars vs number vs
 * hidden, per-element colours, header/footer disable+tint, highlight-own, move-self-
 * to-top, hide-NPCs — reliable without fragile mixins into vanilla's render internals.
 *
 * Layout mirrors vanilla: one column up to 20 players, then more columns; each row is
 * a translucent bar with an optional head, the display name, the server's tab-list
 * scoreboard objective (health hearts / a number), and a ping readout; a centered
 * header sits above and footer below. The objective is drawn in BOTH modes so the list
 * still shows the server's hearts/numbers when the Tab Editor mod is off.
 */
public final class OriginTabList {
	private OriginTabList() {
	}

	private static final int ROW_H = 9;

	/** The player list in vanilla's own tab order (PlayerTabOverlay.PLAYER_ORDERING:
	 *  non-spectators first, then team name, then name ignoring case), capped at 80
	 *  like vanilla. Before 1.19.3 PlayerTabOverlay has no getPlayerInfos() — it sorts
	 *  inline in render() — so the same list is built here. */
	public static List<PlayerInfo> vanillaPlayerList(Minecraft mc) {
		List<PlayerInfo> list = new ArrayList<PlayerInfo>();
		if (mc.player == null || mc.player.connection == null) {
			return list;
		}
		list.addAll(mc.player.connection.getOnlinePlayers());
		list.sort(new java.util.Comparator<PlayerInfo>() {
			@Override
			public int compare(PlayerInfo a, PlayerInfo b) {
				boolean sa = a.getGameMode() == net.minecraft.world.level.GameType.SPECTATOR;
				boolean sb = b.getGameMode() == net.minecraft.world.level.GameType.SPECTATOR;
				if (sa != sb) {
					return sa ? 1 : -1;
				}
				String ta = a.getTeam() != null ? a.getTeam().getName() : "";
				String tb = b.getTeam() != null ? b.getTeam().getName() : "";
				int c = ta.compareTo(tb);
				return c != 0 ? c : a.getProfile().getName().compareToIgnoreCase(b.getProfile().getName());
			}
		});
		return list.size() > 80 ? new ArrayList<PlayerInfo>(list.subList(0, 80)) : list;
	}
	// Pre-1.20.2 there is no GUI sprite atlas: the hearts live on the classic icons sheet.
	private static final ResourceLocation ICONS = new ResourceLocation("textures/gui/icons.png");

	/**
	 * @param customize when false (Tab Editor mod OFF) the list renders in a plain,
	 *                  vanilla-like default — heads on, ping bars, standard background,
	 *                  no filters/reorder/recolour — so the tab still works and looks
	 *                  normal without the mod. When true, every option is applied.
	 */
	public static void render(Gfx g, int screenWidth, List<PlayerInfo> allInfos,
							  Component header, Component footer, boolean customize) {
		Minecraft mc = Minecraft.getInstance();
		Font font = mc.font;
		UUID self = mc.player != null ? mc.player.getUUID() : null;

		// The server's tab-list objective (health hearts or a number beside each name).
		// Read straight from the scoreboard so it shows in both plain and custom modes.
		Scoreboard scoreboard = mc.level != null ? mc.level.getScoreboard() : null;
		Objective objective = scoreboard != null ? scoreboard.getDisplayObjective(0) /* 1.16.5: slot 0 = player list (no named constant yet) */ : null;
		boolean hearts = objective != null && objective.getRenderType() == ObjectiveCriteria.RenderType.HEARTS;

		// Options only apply when customizing; otherwise use vanilla-like defaults.
		boolean heads = !customize || Mods.bool("tablist", "displayHeads");
		// Live health hearts, read off each player's entity (see drawHealth), and the
		// combat highlight fed by CombatTracker.
		boolean showHealth = customize && Mods.bool("tablist", "showHealth");
		boolean combatOn = customize && Mods.bool("tablist", "combatHighlight");
		long combatMs = (long) (Mods.num("tablist", "combatSeconds") * 1000.0);
		int combatCol = Mods.color("tablist", "combatColor");
		boolean hidePing = customize && Mods.bool("tablist", "hidePing");
		boolean pingNum = customize && Mods.bool("tablist", "pingAsNumber");
		boolean highlightSelf = customize && Mods.bool("tablist", "highlightSelf");
		boolean disableHeader = customize && Mods.bool("tablist", "disableHeader");
		boolean disableFooter = customize && Mods.bool("tablist", "disableFooter");
		// Our live hearts supersede the server's tab objective when that objective is
		// itself HEARTS — same information, and two heart strips per row is noise.
		if (showHealth && hearts) {
			objective = null;
			hearts = false;
		}
		int bg = customize ? Mods.color("tablist", "backgroundColor") : 0x66000000;
		int headerCol = customize ? Mods.color("tablist", "headerColor") : 0xFFFFFFFF;
		int footerCol = customize ? Mods.color("tablist", "footerColor") : 0xFFFFFFFF;

		// filter + reorder (customize only)
		List<PlayerInfo> list = new ArrayList<>(allInfos);
		// Only on online-mode servers (your own UUID is version 4): on offline-mode servers every real
		// player has a version-3 UUID, so this filter used to empty the whole list.
		if (customize && Mods.bool("tablist", "hideNpcs") && self != null && self.version() == 4) {
			// Real Mojang accounts use version-4 UUIDs; offline/NPC entities (Citizens
			// etc.) use version-2/3 offline UUIDs — a reliable "fake player" tell.
			list.removeIf(p -> p.getProfile().getId().version() != 4);
		}
		if (customize && Mods.bool("tablist", "moveSelfTop") && self != null) {
			final UUID me = self;
			list.sort((a, b) -> Boolean.compare(
					b.getProfile().getId().equals(me), a.getProfile().getId().equals(me)));
		}
		// Whoever you're fighting rides at the very top, most recently hit first. This
		// runs AFTER move-self-to-top so a live fight always outranks it, and List.sort
		// is stable, so everyone outside the combat window keeps the order above.
		if (combatOn) {
			list.sort((a, b) -> Long.compare(
					CombatTracker.lastHit(b.getProfile().getId(), combatMs),
					CombatTracker.lastHit(a.getProfile().getId(), combatMs)));
		}

		int n = Math.min(80, list.size());
		if (n == 0) {
			return;
		}

		int headW = heads ? ROW_H : 0;

		// Origin+ members get the Origin mark in a narrow column left of the name; the
		// column only exists while someone listed is a member, so a normal list is unchanged.
		boolean[] plus = new boolean[n];
		boolean anyPlus = false;
		for (int i = 0; i < n; i++) {
			plus[i] = CosmeticsService.usesOrigin(list.get(i).getProfile().getId());
			anyPlus |= plus[i];
		}
		int badgeW = anyPlus ? 9 : 0;

		Component[] names = new Component[n];
		int[] scores = objective != null ? new int[n] : null;
		int maxName = 0;
		int scoreW = 0;
		for (int i = 0; i < n; i++) {
			names[i] = displayName(list.get(i));
			maxName = Math.max(maxName, font.width(names[i]));
			if (objective != null) {
				scores[i] = scoreboard.getOrCreatePlayerScore(list.get(i).getProfile().getName(), objective).getScore();
				if (!hearts) {
					scoreW = Math.max(scoreW, font.width(Integer.toString(scores[i])));
				}
			}
		}
		if (objective != null) {
			scoreW = hearts ? 82 : scoreW + 8; // hearts row up to ~10 wide; number + gap
		}

		int pingW = hidePing ? 0 : (pingNum ? font.width("999ms") : 11);
		int healthW = showHealth ? font.width("20") + 4 : 0; // widest number + a hair of gap
		// columns: <=20 per column, then widen
		int rows = n, cols = 1;
		while (rows > 20) {
			cols++;
			rows = (n + cols - 1) / cols;
		}
		// Like vanilla, all columns together fit the screen (TabColumns); a name too long for its share is cut.
		int others = headW + badgeW + 6 + healthW + pingW;
		if (hearts && !TabColumns.heartsFit(screenWidth, cols, maxName, others + scoreW)) {
			hearts = false;   // no room for ten hearts beside the names: the number instead
			scoreW = 0;
			for (int score : scores) {
				scoreW = Math.max(scoreW, font.width(Integer.toString(score)) + 8);
			}
		}
		int cellW = TabColumns.cellWidth(screenWidth, cols, others + maxName + scoreW);
		int nameW = TabColumns.nameRoom(screenWidth, cols, maxName, others + scoreW);
		int gap = 5;
		int totalW = cols * cellW + (cols - 1) * gap;
		int cx = screenWidth / 2;
		int left = cx - totalW / 2;
		int y = 10;

		// header
		if (header != null && !disableHeader) {
			y = drawCentered(g, font, header, cx, y, headerCol, screenWidth) + 1;
		}
		int listTop = y;

		for (int i = 0; i < n; i++) {
			int col = i / rows, row = i % rows;
			int x = left + col * (cellW + gap);
			int ry = listTop + row * ROW_H;
			PlayerInfo info = list.get(i);

			g.fill(x - 1, ry - 1, x + cellW + 1, ry + 8, bg);

			int px = x;
			if (heads) {
				// Pre-1.19: no PlayerFaceRenderer — face (8,8) + hat (40,8) straight
				// from the 64x64 skin, like this era's own PlayerTabOverlay.
				ResourceLocation skin = info.getSkinLocation();
				g.blit(skin, px, ry, 8, 8, 8f, 8f, 8, 8, 64, 64);
				RenderSystem.enableBlend();
				g.blit(skin, px, ry, 8, 8, 40f, 8f, 8, 8, 64, 64);
				RenderSystem.disableBlend();
				px += ROW_H;
			}
			if (badgeW > 0) {
				if (plus[i]) {
					PlusBadge.gui(g, px, ry, 7);
				}
				px += badgeW;
			}
			boolean isSelf = self != null && info.getProfile().getId().equals(self);
			boolean fighting = combatOn
					&& CombatTracker.lastHit(info.getProfile().getId(), combatMs) > 0L;
			int nameCol = fighting ? combatCol
					: (isSelf && highlightSelf) ? Mods.color("tablist", "selfColor") : 0xFFFFFFFF;
			// like vanilla: names with a shadow; spectators dimmed and in italics
			boolean spectator = info.getGameMode() == GameType.SPECTATOR;
			Component name = spectator ? names[i].copy().withStyle(ChatFormatting.ITALIC) : names[i];
			if (spectator) {
				nameCol = (nameCol & 0x00FFFFFF) | 0x90000000;
			}
			if (font.width(name) > nameW) {
				g.drawString(font, shorten(font, name, nameW), px, ry, nameCol, true);
			} else {
				g.drawString(font, name, px, ry, nameCol, true);
			}

			// Live health readout, packed tight against the objective/ping column.
			if (showHealth) {
				drawHealth(g, font, mc, info.getProfile().getId(), x + cellW - pingW - scoreW - 2, ry);
			}

			// objective (server hearts / number), right-aligned just left of the ping.
			if (objective != null) {
				int scoreRight = x + cellW - pingW - 2;
				if (hearts) {
					drawHearts(g, scoreRight, ry, scores[i]);
				} else {
					String s = Integer.toString(scores[i]);
					g.drawString(font, s, scoreRight - font.width(s), ry, 0xFFFFFF55, false);
				}
			}

			if (!hidePing) {
				int ping = info.getLatency();
				if (pingNum) {
					String s = ping < 0 ? "?" : ping + "ms";
					g.drawString(font, s, x + cellW - font.width(s), ry, pingColor(ping), false);
				} else {
					drawPingBars(g, x + cellW - 10, ry, ping);
				}
			}
		}

		if (footer != null && !disableFooter) {
			int fy = listTop + rows * ROW_H + 1;
			drawCentered(g, font, footer, cx, fy, footerCol, screenWidth);
		}
	}

	// Cut names, kept while the list is open (80 of them were cut again every frame). The key is
	// the whole styled name, so a new rank or colour is a new entry; emptied when the list closes
	// and when names keep changing (an animated server list).
	private static final class CutKey {
		private final Component name;
		private final int width;

		CutKey(Component name, int width) {
			this.name = name;
			this.width = width;
		}

		@Override
		public boolean equals(Object o) {
			return o instanceof CutKey && ((CutKey) o).width == width && ((CutKey) o).name.equals(name);
		}

		@Override
		public int hashCode() {
			return 31 * name.hashCode() + width;
		}
	}

	private static final Component ELLIPSIS = new TextComponent("...");   // CommonComponents has it from 1.19
	private static final int MAX_CUT = 256;
	private static final Map<CutKey, FormattedCharSequence> CUT = new HashMap<>();

	/** The list is not on screen (GuiHudMixin, every frame): forget the cut names. */
	public static void closed() {
		if (!CUT.isEmpty()) {
			CUT.clear();
		}
	}

	/** The start of a name that is too wide for its column, its colours kept, ending in "...". */
	private static FormattedCharSequence shorten(Font font, Component name, int width) {
		CutKey key = new CutKey(name, width);
		FormattedCharSequence made = CUT.get(key);
		if (made == null) {
			if (CUT.size() >= MAX_CUT) {
				CUT.clear();
			}
			made = cut(font, name, width);
			CUT.put(key, made);
		}
		return made;
	}

	private static FormattedCharSequence cut(Font font, Component name, int width) {
		FormattedText cut = font.substrByWidth(name, Math.max(0, width - font.width(ELLIPSIS)));
		return Language.getInstance().getVisualOrder(FormattedText.composite(cut, ELLIPSIS));
	}

	private static Component displayName(PlayerInfo info) {
		Component c = info.getTabListDisplayName();
		// Hypixel mod: guild-tag removal + level / Bed Wars stats (no-op elsewhere).
		return com.origin.client.client.mods.Hypixel.decorateTabName(info,
				c != null ? c : new TextComponent(info.getProfile().getName()));
	}

	/**
	 * A player's real health as a bare 0-20 number, right-aligned to end at
	 * {@code rightX} so the column stays as narrow as possible — a wide tab list on a
	 * full server costs screen, so this readout is digits only, sat right next to ping.
	 *
	 * Health is synced entity data, so the client already knows it for every player
	 * whose entity it is tracking — no server support needed. Players outside tracking
	 * range have no entity at all, and their health is genuinely unknown: those get a
	 * dim "?" instead of a misleading number. Ceil so one sliver of health still reads
	 * as 1, matching the vanilla HUD.
	 */
	private static void drawHealth(Gfx g, Font font, Minecraft mc, UUID id, int rightX, int y) {
		Player p = mc.level != null ? mc.level.getPlayerByUUID(id) : null;
		if (p == null) {
			g.drawString(font, "?", rightX - font.width("?"), y, 0x55FFFFFF, false);
			return;
		}
		// Clamped to the 0-20 scale: attribute-buffed servers can push a player past 20,
		// and the point of this readout is "how many of the usual 20 are left".
		String s = Integer.toString(Math.min(20, Math.max(0, (int) Math.ceil(p.getHealth()))));
		g.drawString(font, s, rightX - font.width(s), y, 0xFFFFFFFF, false);
	}

	/** Health hearts for the server's tab objective (score = health), right-aligned so
	 *  the row ends at `rightX`. Mirrors the HUD look: a container outline per heart with
	 *  a full/half heart on top, up to 10. */
	private static void drawHearts(Gfx g, int rightX, int y, int score) {
		int hp = Math.max(0, score);
		int full = Math.min(10, hp / 2);
		boolean half = (hp % 2 != 0) && full < 10;
		int shown = full + (half ? 1 : 0);
		if (shown == 0) {
			return;
		}
		int sx = rightX - shown * 8;
		for (int i = 0; i < full; i++) {
			drawHeartCell(g, sx + i * 8, y, 2);
		}
		if (half) {
			drawHeartCell(g, sx + full * 8, y, 1);
		}
	}

	/** One 9x9 heart: the container outline, plus a full (fill 2) or half (fill 1)
	 *  heart on top; fill 0 leaves it empty. The single place this file touches the
	 *  sprite blit API, which is what changes between 1.21.x families. */
	private static void drawHeartCell(Gfx g, int x, int y, int fill) {
		g.blit(ICONS, x, y, 16, 0, 9, 9);
		if (fill >= 2) {
			g.blit(ICONS, x, y, 52, 0, 9, 9);
		} else if (fill == 1) {
			g.blit(ICONS, x, y, 61, 0, 9, 9);
		}
	}

	/** Draws the header / footer centered on `cx`, like vanilla: the server's own
	 *  colours and formatting kept, wrapped to the screen width less 50 px (newlines
	 *  included), with a shadow. The colour picker tints the parts the server left
	 *  uncoloured. Returns the y below the last line. */
	private static int drawCentered(Gfx g, Font font, Component text, int cx, int y, int color, int screenWidth) {
		for (FormattedCharSequence line : font.split(text, Math.max(50, screenWidth - 50))) {
			g.drawString(font, line, cx - font.width(line) / 2, y, color, true);
			y += ROW_H;
		}
		return y;
	}

	private static int pingColor(int ping) {
		if (ping < 0) {
			return 0xFFAAAAAA;
		}
		if (ping < 150) {
			return 0xFF44DD44;
		}
		if (ping < 300) {
			return 0xFF9BDD44;
		}
		if (ping < 600) {
			return 0xFFDDDD44;
		}
		if (ping < 1000) {
			return 0xFFDD9B44;
		}
		return 0xFFDD4444;
	}

	/** Five signal bars, filled by ping level — a self-drawn stand-in for vanilla's
	 *  connection sprite (avoids depending on private sprite ids). */
	private static void drawPingBars(Gfx g, int x, int y, int ping) {
		int level = ping < 0 ? 0 : ping < 150 ? 5 : ping < 300 ? 4 : ping < 600 ? 3 : ping < 1000 ? 2 : 1;
		for (int b = 0; b < 5; b++) {
			int h = 2 + b;
			int bx = x + b * 2;
			int col = b < level ? 0xFFFFFFFF : 0x55FFFFFF;
			g.fill(bx, y + 7 - h, bx + 1, y + 7, col);
		}
	}
}
