package com.origin.client.client.hud;

/**
 * How wide the player list's columns may be: plain Java 8, no Minecraft, so every module carries the same
 * file and tools/motion-tests runs it. Vanilla's rule: all columns together take at most the screen less
 * 50 px. Without it four columns of long names ran off both sides of the screen.
 */
public final class TabColumns {
	private TabColumns() {
	}

	/** Below this a name is no use, so a server's ten-heart strip gives way to its number. */
	public static final int MIN_NAME = 60;

	/** A column's width: what its content wants, capped so `cols` columns fit. */
	public static int cellWidth(int screenWidth, int cols, int wanted) {
		return Math.min(wanted, Math.max(1, (screenWidth - 50) / Math.max(1, cols)));
	}

	/** Room for the name in a column whose other parts (head, badge, hearts, ping...) take `others`. */
	public static int nameRoom(int screenWidth, int cols, int maxName, int others) {
		return Math.max(0, cellWidth(screenWidth, cols, maxName + others) - others);
	}

	/** Whether the heart strip can stay: the longest name fits beside it, or at least MIN_NAME px of it. */
	public static boolean heartsFit(int screenWidth, int cols, int maxName, int others) {
		return nameRoom(screenWidth, cols, maxName, others) >= Math.min(maxName, MIN_NAME);
	}
}
