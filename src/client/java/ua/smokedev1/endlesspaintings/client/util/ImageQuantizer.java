package ua.smokedev1.endlesspaintings.client.util;

import org.jetbrains.annotations.Nullable;
import ua.smokedev1.endlesspaintings.data.PaintingData;
import ua.smokedev1.endlesspaintings.data.PaintingSize;
import ua.smokedev1.endlesspaintings.data.TracingTemplateData;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Client-side image resizer & Median-Cut / K-Means color quantizer for the Tracing Table.
 * Converts any local PNG/JPEG into a compact Paint-by-Numbers template (2..24 colors, <= 128x128).
 */
public final class ImageQuantizer {
	private static final int LINEN_BG = 0xFFE8DFCE;

	public record QuantizedResult(
			PaintingSize size,
			int width,
			int height,
			List<Integer> palette,
			byte[] zoneIndices
	) {
		public TracingTemplateData toTemplateData() {
			return TracingTemplateData.sanitized(
					(byte) size.ordinal(), width, height, palette, zoneIndices);
		}
	}

	private ImageQuantizer() {
	}

	public static PaintingSize pickBestSize(int srcW, int srcH) {
		if (srcW <= 0 || srcH <= 0) {
			return PaintingSize.S2X2;
		}
		double srcRatio = (double) srcW / (double) srcH;
		PaintingSize best = PaintingSize.S2X2;
		double bestErr = Double.MAX_VALUE;
		for (PaintingSize ps : PaintingSize.values()) {
			double candRatio = (double) ps.width() / (double) ps.height();
			double err = Math.abs(Math.log(srcRatio / candRatio));
			// Slightly prefer 2x2..4x4 medium/large canvases over tiny 1x1 when aspect is equal
			int area = ps.width() * ps.height();
			double areaBias = area < 4 ? 0.04 : (area > 9 ? 0.015 : 0.0);
			double score = err + areaBias;
			if (score < bestErr) {
				bestErr = score;
				best = ps;
			}
		}
		return best;
	}

	public static QuantizedResult quantize(
			BufferedImage src,
			PaintingSize size,
			boolean containFit,
			int maxColors,
			@Nullable List<Integer> fixedPalette
	) {
		int targetW = Math.max(PaintingData.MIN_CUSTOM_PIXELS, Math.min(PaintingData.MAX_CUSTOM_PIXELS, size.width() * 32));
		int targetH = Math.max(PaintingData.MIN_CUSTOM_PIXELS, Math.min(PaintingData.MAX_CUSTOM_PIXELS, size.height() * 32));
		int[] pixels = resizeToCanvas(src, targetW, targetH, containFit);

		if (fixedPalette != null && !fixedPalette.isEmpty()) {
			return mapToFixedPalette(size, targetW, targetH, pixels, fixedPalette);
		}

		int k = Math.max(TracingTemplateData.MIN_COLORS, Math.min(TracingTemplateData.MAX_COLORS, maxColors));
		List<Integer> palette = medianCutAndRefine(pixels, k);
		byte[] zones = new byte[pixels.length];
		for (int i = 0; i < pixels.length; i++) {
			zones[i] = (byte) nearestPaletteIndex(pixels[i], palette);
		}
		return new QuantizedResult(size, targetW, targetH, palette, zones);
	}

	private static int[] resizeToCanvas(BufferedImage src, int dstW, int dstH, boolean containFit) {
		BufferedImage out = new BufferedImage(dstW, dstH, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = out.createGraphics();
		g.setColor(new Color(LINEN_BG, false));
		g.fillRect(0, 0, dstW, dstH);
		g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
		g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);

		int sw = Math.max(1, src.getWidth());
		int sh = Math.max(1, src.getHeight());
		double scale = containFit
				? Math.min((double) dstW / sw, (double) dstH / sh)
				: Math.max((double) dstW / sw, (double) dstH / sh);
		int drawW = Math.max(1, (int) Math.round(sw * scale));
		int drawH = Math.max(1, (int) Math.round(sh * scale));
		int dx = (dstW - drawW) / 2;
		int dy = (dstH - drawH) / 2;
		g.drawImage(src, dx, dy, drawW, drawH, null);
		g.dispose();

		int[] argb = out.getRGB(0, 0, dstW, dstH, null, 0, dstW);
		for (int i = 0; i < argb.length; i++) {
			argb[i] = 0xFF000000 | (argb[i] & 0x00FFFFFF);
		}
		return argb;
	}

	private static QuantizedResult mapToFixedPalette(PaintingSize size, int w, int h, int[] pixels, List<Integer> rawPal) {
		List<Integer> cleanPal = new ArrayList<>(TracingTemplateData.MAX_COLORS);
		for (Integer c : rawPal) {
			if (cleanPal.size() >= TracingTemplateData.MAX_COLORS) break;
			if (c != null) {
				int norm = 0xFF000000 | (c & 0x00FFFFFF);
				if (!cleanPal.contains(norm)) cleanPal.add(norm);
			}
		}
		if (cleanPal.size() < 2) {
			if (cleanPal.isEmpty()) cleanPal.add(0xFF202020);
			cleanPal.add(0xFFE8DFCE);
		}

		// Map each pixel to nearest color in cleanPal, then compact to actually used colors
		int[] rawIdx = new int[pixels.length];
		Map<Integer, Integer> usedRemap = new HashMap<>();
		List<Integer> usedPal = new ArrayList<>();
		byte[] zones = new byte[pixels.length];
		for (int i = 0; i < pixels.length; i++) {
			int idx = nearestPaletteIndex(pixels[i], cleanPal);
			rawIdx[i] = idx;
			Integer mapped = usedRemap.get(idx);
			if (mapped == null) {
				mapped = usedPal.size();
				usedRemap.put(idx, mapped);
				usedPal.add(cleanPal.get(idx));
			}
			zones[i] = (byte) (int) mapped;
		}
		if (usedPal.size() < 2) {
			int extra = cleanPal.get(0).equals(usedPal.get(0)) ? cleanPal.get(1) : cleanPal.get(0);
			usedPal.add(extra);
		}
		return new QuantizedResult(size, w, h, usedPal, zones);
	}

	private static List<Integer> medianCutAndRefine(int[] pixels, int targetK) {
		// Deduplicate sample colors slightly for speed on 128x128 (16k pixels is already very fast)
		List<int[]> buckets = new ArrayList<>();
		buckets.add(pixels.clone());

		while (buckets.size() < targetK) {
			int bestIdx = -1;
			int bestRange = -1;
			int bestChannel = 0;
			for (int i = 0; i < buckets.size(); i++) {
				int[] b = buckets.get(i);
				if (b.length < 2) continue;
				int[] minMax = channelRanges(b);
				int rRange = minMax[1] - minMax[0];
				int gRange = minMax[3] - minMax[2];
				int bRange = minMax[5] - minMax[4];
				int maxR = Math.max(rRange, Math.max(gRange, bRange));
				if (maxR > bestRange) {
					bestRange = maxR;
					bestIdx = i;
					bestChannel = (rRange >= gRange && rRange >= bRange) ? 0 : (gRange >= bRange ? 1 : 2);
				}
			}
			if (bestIdx < 0 || bestRange <= 2) break;

			int[] toSplit = buckets.remove(bestIdx);
			final int ch = bestChannel;
			Integer[] boxed = new Integer[toSplit.length];
			for (int i = 0; i < toSplit.length; i++) boxed[i] = toSplit[i];
			java.util.Arrays.sort(boxed, Comparator.comparingInt(c -> channelOf(c, ch)));
			int mid = boxed.length / 2;
			int[] left = new int[mid];
			int[] right = new int[boxed.length - mid];
			for (int i = 0; i < mid; i++) left[i] = boxed[i];
			for (int i = mid; i < boxed.length; i++) right[i - mid] = boxed[i];
			buckets.add(left);
			buckets.add(right);
		}

		List<Integer> centroids = new ArrayList<>(buckets.size());
		for (int[] b : buckets) {
			centroids.add(averageColor(b));
		}

		// 2 fast K-Means refinement passes for crisp zone boundaries
		for (int pass = 0; pass < 2; pass++) {
			long[] sumR = new long[centroids.size()];
			long[] sumG = new long[centroids.size()];
			long[] sumB = new long[centroids.size()];
			int[] counts = new int[centroids.size()];
			for (int px : pixels) {
				int idx = nearestPaletteIndex(px, centroids);
				sumR[idx] += (px >> 16) & 0xFF;
				sumG[idx] += (px >> 8) & 0xFF;
				sumB[idx] += px & 0xFF;
				counts[idx]++;
			}
			for (int i = 0; i < centroids.size(); i++) {
				if (counts[i] > 0) {
					int r = (int) (sumR[i] / counts[i]);
					int g = (int) (sumG[i] / counts[i]);
					int b = (int) (sumB[i] / counts[i]);
					centroids.set(i, 0xFF000000 | (r << 16) | (g << 8) | b);
				}
			}
		}

		// Deduplicate identical centroids and guarantee >= 2 colors
		List<Integer> unique = new ArrayList<>(centroids.size());
		for (int c : centroids) {
			if (!unique.contains(c)) unique.add(c);
		}
		if (unique.size() < 2) {
			if (unique.isEmpty()) unique.add(0xFF202020);
			unique.add(unique.get(0) == 0xFFE8DFCE ? 0xFF202020 : 0xFFE8DFCE);
		}
		return unique;
	}

	private static int[] channelRanges(int[] arr) {
		int minR = 255, maxR = 0, minG = 255, maxG = 0, minB = 255, maxB = 0;
		for (int c : arr) {
			int r = (c >> 16) & 0xFF;
			int g = (c >> 8) & 0xFF;
			int b = c & 0xFF;
			if (r < minR) minR = r;
			if (r > maxR) maxR = r;
			if (g < minG) minG = g;
			if (g > maxG) maxG = g;
			if (b < minB) minB = b;
			if (b > maxB) maxB = b;
		}
		return new int[]{minR, maxR, minG, maxG, minB, maxB};
	}

	private static int channelOf(int rgb, int ch) {
		return switch (ch) {
			case 0 -> (rgb >> 16) & 0xFF;
			case 1 -> (rgb >> 8) & 0xFF;
			default -> rgb & 0xFF;
		};
	}

	private static int averageColor(int[] arr) {
		long r = 0, g = 0, b = 0;
		for (int c : arr) {
			r += (c >> 16) & 0xFF;
			g += (c >> 8) & 0xFF;
			b += c & 0xFF;
		}
		int n = Math.max(1, arr.length);
		return 0xFF000000 | ((int) (r / n) << 16) | ((int) (g / n) << 8) | (int) (b / n);
	}

	public static int nearestPaletteIndex(int rgb, List<Integer> palette) {
		int r1 = (rgb >> 16) & 0xFF;
		int g1 = (rgb >> 8) & 0xFF;
		int b1 = rgb & 0xFF;
		int best = 0;
		long bestDist = Long.MAX_VALUE;
		for (int i = 0; i < palette.size(); i++) {
			int c = palette.get(i);
			int dr = r1 - ((c >> 16) & 0xFF);
			int dg = g1 - ((c >> 8) & 0xFF);
			int db = b1 - (c & 0xFF);
			long dist = 2L * dr * dr + 4L * dg * dg + 3L * db * db;
			if (dist < bestDist) {
				bestDist = dist;
				best = i;
			}
		}
		return best;
	}
}
