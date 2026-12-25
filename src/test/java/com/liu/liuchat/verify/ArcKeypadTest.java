package com.liu.liuchat.verify;

import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ArcKeypadTest {
    @Test void argsExposeLabelsAndPixelsButNeverTheAnswer() {
        var pad = new ArcKeypad("98762");
        var args = pad.arguments();
        assertEquals(18, args.size());
        for (int row = 0; row < ArcKeypad.ROWS; row++)
            assertTrue(args.get(row).matches("(?:(?:&f|&#17212F)■){23}"), "drawing consists only of colored glyphs");
        assertEquals(10, new HashSet<>(args.subList(ArcKeypad.ROWS, ArcKeypad.NONCE_ARG)).size());
        assertFalse(args.contains("98762"));
        assertEquals(pad.nonce().toString(), args.get(ArcKeypad.NONCE_ARG));
        assertNotEquals(pad.nonce(), new ArcKeypad("98762").nonce());
    }

    @Test void entryUsesShuffledSlotMappingAndIsBounded() {
        var pad = new ArcKeypad("22678");
        pad.press(-1);
        pad.press(10);
        assertEquals("○○○○○", pad.mask());
        for (int i = 0; i < 10; i++) pad.press(i);
        assertEquals(String.join("", pad.arguments().subList(ArcKeypad.ROWS, ArcKeypad.ROWS + 5)), pad.input());
        assertEquals("●●●●●", pad.mask());
        pad.erase();
        assertEquals("●●●●○", pad.mask());
        pad.reset();
        assertEquals("", pad.input());
    }

    private enum Button { LEFT, RIGHT, MIDDLE }
    @Test void acceptsBothMouseButtonsButNotPickBlock() {
        assertTrue(ArcMenuKeypad.isInputButton(Button.LEFT));
        assertTrue(ArcMenuKeypad.isInputButton(Button.RIGHT));
        assertFalse(ArcMenuKeypad.isInputButton(Button.MIDDLE));
    }

    @Test void scaleSettingClampsExtremesAndPreservesTheRestOfTheCanvas() {
        String yaml = "canvas:\n  width: 320\n  pixels-per-block: 50\n  distance: 3\n";
        assertEquals(yaml, ArcMenuKeypad.menuYamlAtScale(yaml, 50));
        assertEquals(yaml.replace("50", "44"), ArcMenuKeypad.menuYamlAtScale(yaml, -20));
        assertEquals(yaml.replace("50", "100"), ArcMenuKeypad.menuYamlAtScale(yaml, 500));
    }

    @Test void bundledMenuUsesBothClicksAndVanillaFont() throws Exception {
        try (var stream = getClass().getResourceAsStream("/arcmenu/chat-verify.yml")) {
            assertNotNull(stream);
            Map<?, ?> layout = new Yaml().load(new String(stream.readAllBytes(), StandardCharsets.UTF_8));
            Map<?, ?> front = (Map<?, ?>) layout.get("frontend");
            Map<?, ?> regions = (Map<?, ?>) layout.get("backend");
            assertEquals(14, regions.size());
            for (int i = 0; i < 10; i++) assertTrue(regions.containsKey("key-" + i));
            for (int i = 0; i < ArcKeypad.ROWS; i++)
                assertEquals("minecraft:default", ((Map<?, ?>) front.get("pixels-" + i)).get("font"));
            for (Object region : regions.values()) {
                Map<?, ?> actions = (Map<?, ?>) ((Map<?, ?>) region).get("actions");
                assertEquals("return", actions.get("left"));
                assertEquals("return", actions.get("right"));
                assertFalse(actions.containsKey("middle"));
            }
            assertEquals(50, ((Map<?, ?>) layout.get("canvas")).get("pixels-per-block"));
        }
    }
}
