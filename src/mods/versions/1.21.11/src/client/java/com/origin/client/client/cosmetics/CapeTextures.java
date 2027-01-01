package com.origin.client.client.cosmetics;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.origin.client.OriginClient;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.util.Util;

import java.io.InputStream;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * Cape textures. Each cape is a PNG in Minecraft's cape layout (64x32 model
 * px) at the item's own scale, animated capes stacking their frames
 * vertically (FORMAT.md "Capes"). The scale, frame count and fps come from the
 * item's item.json ({@link CosmeticDef#cape}); nothing is read from the PNG's
 * size except to check it matches. Frames are cut into separate textures on
 * first use (off the render thread) and then just picked by the clock.
 *
 * PER-VERSION DELTA (1.21.11): Identifier (was ResourceLocation), Util lives
 * in net.minecraft.util, NativeImage reads/writes through getPixel/setPixel
 * (a straight copy, so the ARGB order doesn't matter), and DynamicTexture
 * takes a debug label first.
 */
public final class CapeTextures {
	private CapeTextures() {
	}

	/** One loaded cape. `frames` are in order; all `w` x `h`. */
	private record Loaded(Identifier[] frames, int w, int h, int scale, float fps) {
		static final Loaded NONE = new Loaded(new Identifier[0], 0, 0, 1, 10f);
	}

	/**
	 * The outside face of a cape as a rectangle of one frame, for thumbnails:
	 * blit `tex` region (u, v, w, h) of a texW x texH texture.
	 */
	public record Face(Identifier tex, int u, int v, int w, int h, int texW, int texH) {
	}

	// Render thread only. NONE = tried and failed: never retried, so a missing or
	// wrong-sized texture costs one log line, not one per frame.
	private static final Map<String, Loaded> LOADED = new HashMap<>();

	/** The texture to draw right now for cape `id`, or null if there isn't one (or not yet: {@link #loading}). */
	public static Identifier current(String id) {
		Loaded l = loaded(id);
		return l == null ? null : l.frames[frameIndex(l)];
	}

	/** The cape's outside face (vanilla layout: 10 x 16 px at 1,1), at the current frame; null if no cape. */
	public static Face face(String id) {
		Loaded l = loaded(id);
		if (l == null) {
			return null;
		}
		int s = l.scale;
		return new Face(l.frames[frameIndex(l)], s, s, 10 * s, 16 * s, l.w, l.h);
	}

	private static int frameIndex(Loaded l) {
		if (l.frames.length <= 1) {
			return 0;
		}
		return (int) ((Util.getMillis() * (double) l.fps / 1000.0) % l.frames.length);
	}

	private static Loaded loaded(String id) {
		if (id == null || !RenderSystem.isOnRenderThread()) {
			return null;
		}
		Loaded l = LOADED.get(id);
		if (l == null) {
			request(id);
			return null;
		}
		return l.frames.length == 0 ? null : l;
	}

	/**
	 * True while cape `id` is still being read: {@link #current} is null, but the cape is on its way. Draw no
	 * cape then, not the player's account cape, or the wrong one flashes up first.
	 */
	public static boolean loading(String id) {
		return id != null && LOADING.contains(id);
	}

	// ---- loading: cut on a worker, upload on the render thread ----
	// Reading the PNG and copying up to 16 frames out of it took 4-9 ms per animated cape on the render
	// thread: a hitch whenever one first came into view, ten of them on opening Cosmetics. The worker does
	// that part; the render thread only uploads, one cape per frame (packs/PackPreviews works the same way).

	/** A cape the worker is done with. `images` null = it couldn't be read. Whoever takes it owns the images. */
	private record Cut(String id, NativeImage[] images, int w, int h, int scale, float fps) {
		void close() {
			if (images != null) {
				for (NativeImage image : images) {
					if (image != null) {
						image.close();
					}
				}
			}
		}
	}

	// render thread only
	private static final Set<String> LOADING = new HashSet<>();
	private static final Set<String> RETRIED = new HashSet<>();
	// worker -> render thread
	private static final ConcurrentLinkedQueue<Cut> DONE = new ConcurrentLinkedQueue<>();
	private static final ThreadPoolExecutor WORKER = new ThreadPoolExecutor(1, 1, 30, TimeUnit.SECONDS,
			new LinkedBlockingQueue<>(), r -> {
				Thread t = new Thread(r, "origin-cape-loader");
				t.setDaemon(true);
				return t;
			});

	static {
		WORKER.allowCoreThreadTimeOut(true);
	}

	private static void request(String id) {
		if (LOADING.contains(id)) {
			return;
		}
		try {
			CosmeticDef def = CosmeticCatalog.def(id);
			if (def == null || def.cape == null) {
				// A catalog that isn't loaded yet (resources still reloading) must not be remembered as "no cape".
				if (CosmeticCatalog.item(id) != null) {
					LOADED.put(id, Loaded.NONE);
				}
				return;
			}
			int scale = def.cape.scale(), count = Math.max(1, def.cape.frames());
			float fps = def.cape.fps() > 0f ? def.cape.fps() : 10f;
			Optional<Resource> res = Minecraft.getInstance().getResourceManager().getResource(CosmeticCatalog.texture(id));
			if (res.isEmpty()) {
				OriginClient.LOGGER.warn("Origin cosmetics: no cape texture for {}", id);
				LOADED.put(id, Loaded.NONE);
				return;
			}
			LOADING.add(id);
			WORKER.execute(() -> DONE.add(cut(id, res.get(), scale, count, fps)));
		} catch (Throwable e) {
			LOADING.remove(id);
			LOADED.put(id, Loaded.NONE);
			OriginClient.LOGGER.warn("Origin cosmetics: couldn't load cape texture {}", id, e);
		}
	}

	/** Worker: the PNG cut into its frames. Never throws; on any failure every image is freed. */
	private static Cut cut(String id, Resource res, int scale, int count, float fps) {
		int w = 64 * scale, h = 32 * scale;
		NativeImage[] out = new NativeImage[count];
		Cut cut = new Cut(id, out, w, h, scale, fps);
		try (InputStream in = res.open(); NativeImage sheet = NativeImage.read(in)) {
			if (sheet.getWidth() == w && sheet.getHeight() >= h * count) {
				for (int f = 0; f < count; f++) {
					out[f] = new NativeImage(w, h, false);
					for (int y = 0; y < h; y++) {
						for (int x = 0; x < w; x++) {
							out[f].setPixel(x, y, sheet.getPixel(x, f * h + y));
						}
					}
				}
				return cut;
			}
			OriginClient.LOGGER.warn("Origin cosmetics: cape {} is {}x{} but item.json says {} frame(s) at scale {} ({}x{} each)",
					id, sheet.getWidth(), sheet.getHeight(), count, scale, w, h);
		} catch (Throwable e) {
			OriginClient.LOGGER.warn("Origin cosmetics: couldn't load cape texture {}", id, e);
		}
		cut.close();
		return new Cut(id, null, w, h, scale, fps);
	}

	/** Once a frame, before anything is drawn (GameRendererFrameMixin): uploads at most one finished cape. */
	public static void onFrame() {
		Cut cut = DONE.poll();
		if (cut == null) {
			return;
		}
		LOADING.remove(cut.id());
		if (cut.images() == null && RETRIED.add(cut.id())) {
			return;   // a resource reload can close the file under the worker: the next draw asks once more
		}
		LOADED.put(cut.id(), upload(cut));
	}

	private static Loaded upload(Cut cut) {
		if (cut.images() == null) {
			return Loaded.NONE;
		}
		try {
			Identifier[] out = new Identifier[cut.images().length];
			for (int f = 0; f < out.length; f++) {
				out[f] = Identifier.fromNamespaceAndPath("originclient", "cosmetics/cape/" + cut.id() + "/" + f);
				String label = "Origin cape " + cut.id() + " #" + f;
				DynamicTexture texture = new DynamicTexture(() -> label, cut.images()[f]);
				cut.images()[f] = null;   // the texture owns (and frees) the image now
				Minecraft.getInstance().getTextureManager().register(out[f], texture);
			}
			return new Loaded(out, cut.w(), cut.h(), cut.scale(), cut.fps());
		} catch (Throwable e) {
			cut.close();
			OriginClient.LOGGER.warn("Origin cosmetics: couldn't upload cape texture {}", cut.id(), e);
			return Loaded.NONE;
		}
	}
}
