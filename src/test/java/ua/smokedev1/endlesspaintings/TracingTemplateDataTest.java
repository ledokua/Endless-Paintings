package ua.smokedev1.endlesspaintings;

import org.junit.jupiter.api.Test;
import ua.smokedev1.endlesspaintings.config.ServerConfig;
import ua.smokedev1.endlesspaintings.data.PaintingSize;
import ua.smokedev1.endlesspaintings.data.TracingTemplateData;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TracingTemplateDataTest {

	@Test
	void sanitizesZonesAndDetectsBoundaries() {
		byte[] zones = new byte[]{
				0, 0, 1, 1,
				0, 0, 1, 1,
				2, 2, 2, 99,
				2, 2, 2, 2
		};
		TracingTemplateData data = TracingTemplateData.sanitized(
				(byte) PaintingSize.S1X1.ordinal(),
				4, 4,
				List.of(0x112233, 0x445566, 0x778899),
				zones
		);

		assertEquals(3, data.palette().size());
		assertEquals(0xFF112233, data.palette().get(0));
		// Out-of-range zone index 99 must clamp to maxIdx (2)
		assertEquals(2, data.zoneAt(3, 2));
		assertTrue(data.isZoneBoundary(1, 0));
		assertTrue(data.isZoneBoundary(2, 0));
		assertFalse(data.isZoneBoundary(0, 0));
	}

	@Test
	void serverConfigDefaultsMaxTracingFileMbToFive() {
		assertEquals(5, ServerConfig.defaults().maxTracingFileMb());
	}

	@Test
	void galleryPlaqueSanitizesDescriptionToThreeLinesAndStripsControlChars() {
		String raw = "Line 1\u00A7a\nLine 2\nLine 3\nLine 4\u0007";
		String clean = ua.smokedev1.endlesspaintings.block.GalleryPlaqueBlockEntity.sanitizeDescription(raw);
		assertEquals("Line 1a\nLine 2\nLine 3 Line 4", clean);
	}

	@Test
	void tracingTemplateDeflateCompressesAndDecompressesSafely() {
		byte[] zones = new byte[128 * 128];
		for (int y = 0; y < 128; y++) {
			for (int x = 0; x < 128; x++) {
				zones[y * 128 + x] = (byte) ((x / 16 + y / 16) % 12);
			}
		}
		byte[] compressed = TracingTemplateData.compressZones(zones);
		assertTrue(compressed.length < 1024, "Expected strong Deflate compression, got " + compressed.length);
		byte[] roundTrip = TracingTemplateData.decompressZones(compressed);
		assertEquals(zones.length, roundTrip.length);
		for (int i = 0; i < zones.length; i++) {
			assertEquals(zones[i], roundTrip[i]);
		}
	}
}
