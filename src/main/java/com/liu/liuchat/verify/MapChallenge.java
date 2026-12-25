package com.liu.liuchat.verify;

import java.awt.*;
import java.awt.image.BufferedImage;
import java.security.SecureRandom;

/** The answer is never put in an item name, lore, or an outbound text component. */
final class MapChallenge {
    private static final SecureRandom RANDOM = new SecureRandom();
    static final long TTL = 90_000;
    static final long COOLDOWN = 30_000;
    static final int MAX_ERRORS = 5;

    enum Result { CORRECT, WRONG, COOLDOWN, EXPIRED }
    record Question(String answer, BufferedImage image, long expires) { }
    static final class Attempts {
        private int errors;
        private long blockedUntil;

        boolean blocked(long now) { return now < blockedUntil; }

        Result check(Question question, String input, long now) {
            if (blocked(now)) return Result.COOLDOWN;
            if (question == null || now >= question.expires()) return Result.EXPIRED;
            if (question.answer().equals(input)) {
                errors = 0;
                return Result.CORRECT;
            }
            if (++errors < MAX_ERRORS) return Result.WRONG;
            errors = 0;
            blockedUntil = now + COOLDOWN;
            return Result.COOLDOWN;
        }
    }

    static Question create(long now) {
        StringBuilder code = new StringBuilder(5);
        for (int i = 0; i < 5; i++) code.append(2 + RANDOM.nextInt(8));
        String answer = code.toString();
        BufferedImage image = new BufferedImage(128, 128, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        try {
            g.setColor(new Color(242, 234, 205));
            g.fillRect(0, 0, 128, 128);
            g.setColor(new Color(64, 84, 73));
            g.drawRect(5, 5, 117, 117);
            g.setFont(new Font(Font.MONOSPACED, Font.BOLD, 13));
            g.drawString("CHAT VERIFY", 22, 34);
            g.setFont(new Font(Font.MONOSPACED, Font.BOLD, 28));
            for (int i = 0; i < answer.length(); i++) {
                Graphics2D digit = (Graphics2D) g.create();
                try {
                    digit.translate(14 + i * 21, 77 + RANDOM.nextInt(9) - 4);
                    digit.rotate((RANDOM.nextDouble() - .5) * .50);
                    digit.setColor(new Color(27, 39, 35));
                    digit.drawString(answer.substring(i, i + 1), 0, 0);
                } finally {
                    digit.dispose();
                }
            }
            g.setColor(new Color(177, 163, 129));
            for (int i = 0; i < 100; i++)
                g.fillRect(9 + RANDOM.nextInt(110), 45 + RANDOM.nextInt(45), 1, 1);
            g.setColor(new Color(64, 84, 73));
            g.setFont(new Font(Font.MONOSPACED, Font.BOLD, 12));
            g.drawString("/liuc verify", 17, 107);
        } finally {
            g.dispose();
        }
        return new Question(answer, image, now + TTL);
    }
}
