import com.origin.client.client.gui.Motion;
import com.origin.client.client.hud.TabColumns;
import com.origin.client.client.mods.BlurTrail;

/** gui/Motion (easing that doesn't depend on the frame rate, real-pixel snapping) and hud/TabColumns (the
 *  player list stays on screen), mods/BlurTrail (a blur trail lasts as long at any frame rate). Run by
 *  run.py, which passes the baked 60 FPS Blend of notches 1..10. */
public final class MotionTests {
	private static int failures;

	private static void check(boolean ok, String what) {
		if (!ok) {
			System.out.println("FAIL " + what);
			failures++;
		}
	}

	private static double after(int fps, int ms, double tau) {
		double v = 0;
		for (int i = 0; i < fps * ms / 1000; i++) {
			v = Motion.toward(v, 100, 1000.0 / fps, tau);
		}
		return v;
	}

	/** What is left of a white pixel on black after `seconds`, on an exact target or an 8-bit one
	 *  (motion_blur.fsh's own step, then the rounding the stored frame does). */
	private static double trail(int fps, double amount, double seconds, boolean eightBit) {
		double p = 1;
		float keep = BlurTrail.blend(1.0 / fps, amount);
		for (int i = 0; i < Math.round(fps * seconds); i++) {
			if (eightBit) {
				p -= Math.min(p, Math.max(p * (1 - keep), 1 / 255.0));
				p = Math.floor(p * 255 + 0.5) / 255;
			} else {
				p *= keep;
			}
		}
		return p;
	}

	private static void blurTrail(String[] baked) {
		int[] rates = {30, 60, 144, 240, 1000};
		for (int notch = 1; notch <= 10; notch++) {
			float at60 = BlurTrail.blend(1.0 / 60, notch);
			check(Math.abs(at60 - Double.parseDouble(baked[notch - 1])) < 0.006, "notch " + notch + " at 60 FPS keeps "
					+ at60 + ", its baked chain " + baked[notch - 1]);
			// 0.2 s holds a whole number of frames at every one of the rates but 144 (28.8), so that one is
			// held to its own frame count
			for (int fps : rates) {
				double frames = Math.round(fps * 0.2);
				double want = Math.exp(-(frames / fps) / (notch / 10.0 * 0.2));
				double got = trail(fps, notch, 0.2, false);
				check(Math.abs(got - want) < 1e-4, "notch " + notch + ", " + fps + " FPS leaves " + got + " after 0.2 s, wanted " + want);
				double real = trail(fps, notch, 0.2, true);
				if (fps <= 240) {
					check(Math.abs(real - want) < 0.02, "notch " + notch + ", " + fps + " FPS on 8 bits leaves " + real + ", wanted " + want);
				}
				check(trail(fps, notch, 3, true) == 0, "notch " + notch + ", " + fps + " FPS: a ghost is still there after 3 s");
			}
		}
		// the fixed 60 FPS blend, for the record: at 240 FPS the trail was gone four times as fast
		double fixed = Math.pow(BlurTrail.blend(1.0 / 60, 3), 240 * 0.06), now = trail(240, 3, 0.06, false);
		check(now > 0.35 && fixed < 0.03, "the fixed blend should differ: " + fixed + " against " + now);
		check(BlurTrail.seconds(0, 5) == 1.0 / 60, "the first frame counts as 60 FPS");
		check(BlurTrail.seconds(1, 5_000_000_001L) == BlurTrail.MAX_SECONDS, "a pause counts as 0.1 s");
		check(BlurTrail.seconds(10, 5) == 0, "time never runs backwards");
		check(BlurTrail.blend(0.01, 0) == 0, "strength 0 keeps nothing");
	}

	public static void main(String[] args) {
		blurTrail(args);
		for (double tau : new double[]{Motion.SCROLL_TAU_MS, 70}) {
			double at60 = after(60, 200, tau);
			for (int fps : new int[]{30, 120, 240, 1000}) {
				double v = after(fps, 200, tau);
				check(Math.abs(v - at60) < 1e-6, "tau " + tau + ": " + fps + " FPS is at " + v + ", 60 FPS at " + at60);
			}
		}
		// the old per-frame 0.3, for the record: the same 200 ms at 30 and 240 FPS
		check(Math.abs((1 - Math.pow(0.7, 6)) - (1 - Math.pow(0.7, 48))) > 0.1, "the old formula should differ");
		// 60 FPS keeps the speed it had (0.28-0.30 a frame)
		double perFrame = Motion.rate(1000.0 / 60, Motion.SCROLL_TAU_MS);
		check(perFrame > 0.27 && perFrame < 0.31, "60 FPS covers " + perFrame + " a frame");
		check(Motion.rate(0, 50) == 0 && Motion.rate(-5, 50) == 0, "no time passed = no movement");
		check(Motion.rate(16, 0) == 1, "no time constant = at once");
		double end = after(60, 2000, 50);
		check(end <= 100 && end > 99.99, "never overshoots, always arrives: " + end);

		for (double px : new double[]{1, 2, 3, 4, 3 * 0.8}) {
			for (double v = -5; v < 5; v += 0.013) {
				double s = Motion.snap(v, px);
				check(Math.abs(s * px - Math.round(s * px)) < 1e-4, v + " at " + px + " px is off the pixel grid: " + s);
				check(Math.abs(s - v) <= 0.5 / px + 1e-6, v + " at " + px + " px moved too far: " + s);
			}
			check(Motion.snap(7, 4) == 7f, "a whole position stays put");
		}
		check(Motion.snap(1.4, 0) == 1f, "no scale yet = whole pixels");

		// 80 players = 4 columns; head 10 + badge 0 + gap 6 + ping 13
		int others = 29;
		for (int sw : new int[]{320, 427, 455, 480, 640, 960}) {
			for (int cols = 1; cols <= 4; cols++) {
				for (int name = 10; name <= 200; name += 10) {
					int cell = TabColumns.cellWidth(sw, cols, name + others);
					check(cols * cell + (cols - 1) * 5 <= sw, sw + " wide, " + cols + " columns, name " + name + ": runs off screen");
					int room = TabColumns.nameRoom(sw, cols, name, others);
					check(room >= 0 && room <= name, "name room " + room + " for a " + name + " px name");
					if (cols * (name + others) <= sw - 50) {
						check(cell == name + others && room == name, "a list that fits must not change");
					}
				}
			}
		}
		check(!TabColumns.heartsFit(480, 4, 120, others + 90), "four columns have no room for hearts");
		check(TabColumns.heartsFit(480, 1, 120, others + 90), "one column does");
		check(TabColumns.heartsFit(480, 2, 40, others + 90), "short names beside hearts stay");

		System.out.println(failures == 0 ? "motion tests: PASS" : "motion tests: " + failures + " FAILED");
		System.exit(failures == 0 ? 0 : 1);
	}
}
