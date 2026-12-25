package com.liu.liuchat.verify;

import org.junit.jupiter.api.Test;

import static com.liu.liuchat.verify.MapChallenge.Result.*;
import static org.junit.jupiter.api.Assertions.*;

class MapChallengeTest {
    @Test void imageHasVanillaMapDimensionsAndExpires() {
        long now = 20_000L;
        var q = MapChallenge.create(now);
        assertTrue(q.answer().matches("[2-9]{5}"));
        assertEquals(128, q.image().getWidth());
        assertEquals(128, q.image().getHeight());
        assertNotEquals(q.image().getRGB(5, 5), q.image().getRGB(12, 12));
        var attempts = new MapChallenge.Attempts();
        assertEquals(CORRECT, attempts.check(q, q.answer(), now));
        assertEquals(EXPIRED, attempts.check(q, q.answer(), now + MapChallenge.TTL));
        assertEquals(EXPIRED, attempts.check(null, q.answer(), now));
    }

    @Test void verificationCoversPublicLocalChannelsButNotPrivateChannels() {
        checkScope(com.liu.liuchat.api.ChatChannel.Scope.GLOBAL, "", true);
        checkScope(com.liu.liuchat.api.ChatChannel.Scope.SERVER, "", true);
        checkScope(com.liu.liuchat.api.ChatChannel.Scope.WORLD, "", true);
        checkScope(com.liu.liuchat.api.ChatChannel.Scope.NEARBY, "", true);
        checkScope(com.liu.liuchat.api.ChatChannel.Scope.MEMBERS, "", false);
        checkScope(com.liu.liuchat.api.ChatChannel.Scope.SERVER, "liuchat.staff", false);
    }

    private static void checkScope(com.liu.liuchat.api.ChatChannel.Scope scope, String receive, boolean expected) {
        var channel = new com.liu.liuchat.api.ChatChannel("test", "Test", scope, "", receive, "", 100.0);
        assertEquals(expected, channel.isPublic());
    }

    @Test void switchingImagesDoesNotResetAttemptLimit() {
        long now = 100_000L;
        var attempts = new MapChallenge.Attempts();
        for (int i = 0; i < MapChallenge.MAX_ERRORS - 1; i++)
            assertEquals(WRONG, attempts.check(MapChallenge.create(now), "00000", now));
        var q = MapChallenge.create(now);
        assertEquals(COOLDOWN, attempts.check(q, "00000", now));
        assertEquals(COOLDOWN, attempts.check(q, q.answer(), now + MapChallenge.COOLDOWN - 1));
        assertEquals(CORRECT, attempts.check(q, q.answer(), now + MapChallenge.COOLDOWN));
    }
}
