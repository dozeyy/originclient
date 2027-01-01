package com.origin.client.client.gui;

import javax.imageio.spi.IIORegistry;

/**
 * Lets ImageIO read WebP (Modrinth's covers and icons), once for the pack hub and the shader browser.
 *
 * <p>Setting it up loads ImageIO's whole plugin registry and the decoder's classes. That used to happen on
 * the render thread, in the first frame of the first screen that shows previews (a good part of the pack
 * hub's first open, sweep 2026-12-31). Now a worker does it during the loading screen
 * (OriginAssets.register) and each decode thread asks again first: if it isn't done yet that THREAD waits,
 * and the row shows its placeholder as it does for any image still on its way. Never call it from the
 * render thread.
 */
public final class WebPImages {
	private WebPImages() {
	}

	private static boolean done = false;

	public static synchronized void install() {
		if (done) {
			return;
		}
		done = true;
		try {
			IIORegistry.getDefaultInstance().registerServiceProvider(
					new com.twelvemonkeys.imageio.plugins.webp.WebPImageReaderSpi());
		} catch (Throwable t) {
			com.origin.client.OriginClient.LOGGER.warn("WebP preview decoder unavailable; previews fall back", t);
		}
	}
}
