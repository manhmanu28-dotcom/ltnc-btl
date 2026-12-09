package com.auction.client;

import com.auction.client.ui.AuctionTheme;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class AuctionThemeFontTest {

    private static final List<String> EXPECTED_FONTS = List.of(
            "BeVietnamPro-Regular.ttf",
            "BeVietnamPro-Bold.ttf",
            "BeVietnamPro-Italic.ttf",
            "BeVietnamPro-BoldItalic.ttf",
            "SpaceGrotesk-Regular.ttf",
            "SpaceGrotesk-Bold.ttf",
            "JetBrainsMono-Regular.ttf",
            "JetBrainsMono-Bold.ttf"
    );

    @Test
    void bundledFontResourcesExistWithValidTrueTypeHeaders() throws Exception {
        for (String fontFile : EXPECTED_FONTS) {
            String path = "/com/auction/client/fonts/" + fontFile;
            try (var stream = AuctionTheme.class.getResourceAsStream(path)) {
                assertNotNull(stream, "Missing bundled font: " + path);
                byte[] header = stream.readNBytes(4);
                assertArrayEquals(new byte[]{0x00, 0x01, 0x00, 0x00}, header,
                        "Invalid TTF header for: " + fontFile);
            }
        }
    }

    @Test
    void stylesheetUsesUnifiedTypographyHierarchy() throws Exception {
        AuctionTheme.loadBundledFonts();
        try (var cssStream = AuctionTheme.class.getResourceAsStream("/com/auction/client/auction.css")) {
            assertNotNull(cssStream, "Missing auction.css");
            String css = new String(cssStream.readAllBytes(), StandardCharsets.UTF_8);
            assertTrue(css.contains("-fx-font-family: \"Be Vietnam Pro\";"));
            assertTrue(css.contains("-fx-font-family: \"Space Grotesk\";"));
            assertTrue(css.contains("-fx-font-family: \"JetBrains Mono\";"));
            assertTrue(css.contains("-fx-font-smoothing-type: gray;"));
            assertFalse(css.contains("\"Segoe UI\""));
            assertFalse(css.contains("\"Consolas\""));
        }
    }
}
