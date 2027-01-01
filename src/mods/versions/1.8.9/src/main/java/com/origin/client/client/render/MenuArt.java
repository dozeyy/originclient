package com.origin.client.client.render;

import com.origin.client.client.gui.ModIcons;
import com.origin.client.client.gui.OriginTtfFont;
import com.origin.client.client.gui.OriginUi;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.FileNotFoundException;
import java.io.InputStream;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.FutureTask;

/**
 * Loads the Origin menus' own art during the loading screen, as the newer versions' OriginAssets does.
 * Before, all of it was decoded and uploaded in the first frame of the first Origin menu the player opened.
 *
 * <ul>
 *   <li>{@link #decode}: from the @Mod constructor, one background thread reads the PNGs, the icon atlas
 *       and the two Inter faces while Forge and Minecraft load on the main thread.</li>
 *   <li>{@link #upload}: at post-init, still under the loading screen, the main thread only hands the
 *       finished pixels to the graphics card, through each loader's own "load once" method.</li>
 * </ul>
 *
 * <p>Fail-soft: a loader that asks before its image is ready waits for that one image or reads it itself,
 * and anything that fails here is simply loaded on demand as before.
 */
public final class MenuArt {
	private MenuArt() {
	}

	private static final String UI = "/assets/originclient/textures/ui/";
	private static final String[] PATHS = {
			UI + "button_fill.png", UI + "button_border.png", UI + "switch_track.png", UI + "switch_knob.png",
			UI + "radial_glow.png", OriginUi.LOGO_PATH, UI + "star.png", UI + "mod_icons_px.png",
			UI + "grain.png", UI + "vignette.png",
	};
	private static final Map<String, FutureTask<BufferedImage>> IMAGES = new ConcurrentHashMap<>();

	/** Starts the background reads. No OpenGL there, and nothing of Minecraft's that could start any. */
	public static void decode() {
		for (String p : PATHS) {
			IMAGES.put(p, new FutureTask<>(() -> read(p)));
		}
		Thread t = new Thread(() -> {
			try {
				ModIcons.decode();   // the biggest first
				OriginTtfFont.ready();
				for (String p : PATHS) {
					FutureTask<BufferedImage> f = IMAGES.get(p);
					if (f != null) {
						f.run();
					}
				}
			} catch (Throwable e) {
				com.origin.client.OriginClient.LOGGER.warn("Origin menu art: early load stopped; the menus load it when they open", e);
			}
		}, "origin-menu-art");
		t.setDaemon(true);
		t.start();
	}

	/** Main thread, loading screen up: everything the menus draw with goes to the graphics card now. */
	public static void upload() {
		OriginUi.ready();
		ModIcons.preload();
		OriginScreenRenderer.preloadMenuArt();
		IMAGES.clear();
	}

	/** The early-read image at this path, handed over once; null = not one of them, read it yourself. */
	public static BufferedImage take(String path) {
		FutureTask<BufferedImage> f = IMAGES.remove(path);
		if (f == null) {
			return null;
		}
		try {
			f.run();   // does nothing if the background thread has it, done or under way
			return f.get();
		} catch (Exception e) {
			return null;
		}
	}

	/** Plain ImageIO, not TextureUtil: that class uploads a texture when it is first loaded. */
	public static BufferedImage read(String path) throws java.io.IOException {
		try (InputStream in = MenuArt.class.getResourceAsStream(path)) {
			if (in == null) {
				throw new FileNotFoundException(path);
			}
			return ImageIO.read(in);
		}
	}
}
