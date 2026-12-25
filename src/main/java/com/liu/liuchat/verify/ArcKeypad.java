package com.liu.liuchat.verify;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

/** Keypad input and drawing primitives; only public key labels and painted pixels leave this object. */
final class ArcKeypad {
    static final int ROWS = 7;
    static final int NONCE_ARG = ROWS + 10;
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String[] GLYPHS = {
            "111101101101111", "010110010010111", "111001111100111", "111001111001111",
            "101101111001001", "111100111001111", "111100111101111", "111001010010010",
            "111101111101111", "111101111001111"
    };

    private final UUID nonce = UUID.randomUUID();
    private final List<Integer> keys = new ArrayList<>(IntStream.range(0, 10).boxed().toList());
    private final List<String> arguments;
    private final StringBuilder entry = new StringBuilder(5);

    ArcKeypad(String answer) {
        Collections.shuffle(keys, RANDOM);
        int[] offset = new int[answer.length()];
        for (int i = 0; i < offset.length; i++) offset[i] = RANDOM.nextInt(2);
        List<String> args = new ArrayList<>(NONCE_ARG + 1);
        for (int row = 0; row < ROWS; row++) {
            StringBuilder pixels = new StringBuilder();
            for (int i = 0; i < answer.length(); i++) {
                int local = row - offset[i];
                String glyph = GLYPHS[answer.charAt(i) - '0'];
                for (int col = 0; col < 3; col++) {
                    boolean lit = local >= 0 && local < 5 && glyph.charAt(local * 3 + col) == '1';
                    pixels.append(lit ? "&f" : "&#17212F").append('■');
                }
                if (i < answer.length() - 1) pixels.append("&#17212F■&#17212F■");
            }
            args.add(pixels.toString());
        }
        keys.forEach(digit -> args.add(Integer.toString(digit)));
        args.add(nonce.toString());
        arguments = List.copyOf(args);
    }

    UUID nonce() { return nonce; }
    List<String> arguments() { return arguments; }
    void press(int slot) {
        if (slot >= 0 && slot < keys.size() && entry.length() < 5) entry.append(keys.get(slot));
    }
    void erase() {
        if (!entry.isEmpty()) entry.setLength(entry.length() - 1);
    }
    String mask() { return "●".repeat(entry.length()) + "○".repeat(5 - entry.length()); }
    String input() { return entry.toString(); }
    void reset() { entry.setLength(0); }
}
