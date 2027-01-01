package com.origin.client.client.cosmetics;

import com.origin.client.OriginClient;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.TextureUtil;
import net.minecraft.util.ResourceLocation;

import java.awt.image.BufferedImage;
import java.io.InputStream;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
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
 * 1.8.9: no NativeImage -- the sheet is read as a BufferedImage
 * (TextureUtil.readBufferedImage), each frame's pixels are copied out and
 * registered as a DynamicTexture with TextureManager.loadTexture. 1.8.9's cape
 * model is laid out for a 64x32 texture and its UVs are normalised, so any
 * scale of that layout maps 1:1.
 */
public final class CapeTextures {
	private CapeTextures() {
	}

	/** One loaded cape. `frames` are in order; all `w` x `h`. */
	// 1.8.9: Java 8 has no records, a final value class
	private static final class Loaded {
		final ResourceLocation[] frames;
		final int w, h, scale;
		final float fps;

		Loaded(ResourceLocation[] frames, int w, int h, int scale, float fps) {
			this.frames = frames;
			this.w = w;
			this.h = h;
			this.scale = scale;
			this.fps = fps;
		}

		static final Loaded NONE = new Loaded(new ResourceLocation[0], 0, 0, 1, 10f);
	}

	/**
	 * The outside face of a cape as a rectangle of one frame, for thumbnails:
	 * blit `tex` region (u, v, w, h) of a texW x texH texture.
	 */
	// 1.8.9: Java 8 has no records, a final value class with the record's accessors
	public static final class Face {
		private final ResourceLocation tex;
		private final int u, v, w, h, texW, texH;

		public Face(ResourceLocation tex, int u, int v, int w, int h, int texW, int texH) {
			this.tex = tex;
			this.u = u;
			this.v = v;
			this.w = w;
			this.h = h;
			this.texW = texW;
			this.texH = texH;
		}

		public ResourceLocation tex() {
			return tex;
		}

		public int u() {
			return u;
		}

		public int v() {
			return v;
		}

		public int w() {
			return w;
		}

		public int h() {
			return h;
		}

		public int texW() {
			return texW;
		}

		public int texH() {
			return texH;
		}
	}

	// Render thread only. NONE = tried and failed: never retried, so a missing or
	// wrong-sized texture costs one log line, not one per frame.
	private static final Map<String, Loaded> LOADED = new HashMap<>();

	/** The texture to draw right now for cape `id`, or null if there isn't one (or not yet: {@link #loading}). */
	public static ResourceLocation current(String id) {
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
		return (int) ((Minecraft.getSystemTime() * (double) l.fps / 1000.0) % l.frames.length);
	}

	private static Loaded loaded(String id) {
		// 1.8.9: the render thread is the client thread (no RenderSystem.isOnRenderThread)
		if (id == null || !Minecraft.getMinecraft().isCallingFromMinecraftThread()) {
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
	// Reading the PNG and copying up to 16 frames out of it took several ms per animated cape on the render
	// thread: a hitch whenever one first came into view, ten of them on opening Cosmetics. The worker does
	// that part; the render thread only uploads, one cape per frame.

	/** A cape the worker is done with: each frame's ARGB pixels. `frames` null = it couldn't be read. */
	private static final class Cut {
		final String id;
		final int[][] frames;
		final int w, h, scale;
		final float fps;

		Cut(String id, int[][] frames, int w, int h, int scale, float fps) {
			this.id = id;
			this.frames = frames;
			this.w = w;
			this.h = h;
			this.scale = scale;
			this.fps = fps;
		}
	}

	// render thread only
	private static final Set<String> LOADING = new HashSet<>();
	private static final Set<String> RETRIED = new HashSet<>();
	// worker -> render thread
	private static final ConcurrentLinkedQueue<Cut> DONE = new ConcurrentLinkedQueue<>();
	private static final ThreadPoolExecutor WORKER = new ThreadPoolExecutor(1, 1, 30, TimeUnit.SECONDS,
			new LinkedBlockingQueue<Runnable>(), r -> {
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
		InputStream opened = null;
		try {
			CosmeticDef def = CosmeticCatalog.def(id);
			if (def == null || def.cape == null) {
				// A catalog that isn't loaded yet (resources still reloading) must not be remembered as "no cape".
				if (CosmeticCatalog.item(id) != null) {
					LOADED.put(id, Loaded.NONE);
				}
				return;
			}
			final int scale = def.cape.scale(), count = Math.max(1, def.cape.frames());
			final float fps = def.cape.fps() > 0f ? def.cape.fps() : 10f;
			// 1.8.9: getResource throws (FileNotFoundException) for a missing file, and its
			// stream is already open: only finding the file happens here, not reading it.
			opened = Minecraft.getMinecraft().getResourceManager().getResource(CosmeticCatalog.texture(id)).getInputStream();
			final InputStream in = opened;
			LOADING.add(id);
			WORKER.execute(() -> DONE.add(cut(id, in, scale, count, fps)));
		} catch (java.io.FileNotFoundException e) {
			LOADED.put(id, Loaded.NONE);
			OriginClient.LOGGER.warn("Origin cosmetics: no cape texture for " + id);
		} catch (Throwable e) {
			LOADING.remove(id);
			LOADED.put(id, Loaded.NONE);
			closeQuietly(opened);
			OriginClient.LOGGER.warn("Origin cosmetics: couldn't load cape texture " + id, e);
		}
	}

	private static void closeQuietly(InputStream in) {
		try {
			if (in != null) {
				in.close();
			}
		} catch (Throwable ignored) {
			// nothing left to do with it
		}
	}

	/** Worker: the PNG cut into its frames. Never throws; no GL here. */
	private static Cut cut(String id, InputStream in, int scale, int count, float fps) {
		int w = 64 * scale, h = 32 * scale;
		try {
			BufferedImage sheet = TextureUtil.readBufferedImage(in);
			if (sheet.getWidth() == w && sheet.getHeight() >= h * count) {
				int[][] out = new int[count][];
				for (int f = 0; f < count; f++) {
					out[f] = sheet.getRGB(0, f * h, w, h, null, 0, w);
				}
				return new Cut(id, out, w, h, scale, fps);
			}
			OriginClient.LOGGER.warn("Origin cosmetics: cape " + id + " is " + sheet.getWidth() + "x" + sheet.getHeight()
					+ " but item.json says " + count + " frame(s) at scale " + scale + " (" + w + "x" + h + " each)");
		} catch (Throwable e) {
			OriginClient.LOGGER.warn("Origin cosmetics: couldn't load cape texture " + id, e);
		} finally {
			closeQuietly(in);
		}
		return new Cut(id, null, w, h, scale, fps);
	}

	/** Once a frame, before anything is drawn (HudHooks.onRenderTick): uploads at most one finished cape. */
	public static void onFrame() {
		Cut cut = DONE.poll();
		if (cut == null) {
			return;
		}
		LOADING.remove(cut.id);
		if (cut.frames == null && RETRIED.add(cut.id)) {
			return;   // a resource reload can close the file under the worker: the next draw asks once more
		}
		LOADED.put(cut.id, upload(cut));
	}

	private static Loaded upload(Cut cut) {
		if (cut.frames == null) {
			return Loaded.NONE;
		}
		try {
			ResourceLocation[] out = new ResourceLocation[cut.frames.length];
			for (int f = 0; f < out.length; f++) {
				out[f] = new ResourceLocation("originclient", "cosmetics/cape/" + cut.id + "/" + f);
				DynamicTexture texture = new DynamicTexture(cut.w, cut.h);
				// OptiFine's shaders make this array longer than the picture, so copy the picture's own length
				System.arraycopy(cut.frames[f], 0, texture.getTextureData(), 0, cut.w * cut.h);
				texture.updateDynamicTexture();
				Minecraft.getMinecraft().getTextureManager().loadTexture(out[f], texture);
			}
			return new Loaded(out, cut.w, cut.h, cut.scale, cut.fps);
		} catch (Throwable e) {
			OriginClient.LOGGER.warn("Origin cosmetics: couldn't upload cape texture " + cut.id, e);
			return Loaded.NONE;
		}
	}
}
