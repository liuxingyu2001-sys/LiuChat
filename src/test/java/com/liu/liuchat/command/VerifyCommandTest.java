package com.liu.liuchat.command;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;
class VerifyCommandTest {
    @Test void completionOnlyShowsAuthorizedActionsAndNeverAnAnswer() {
        assertEquals(List.of("refresh"), VerifyCommand.firstArgument(true, false, ""));
        assertEquals(List.of("refresh", "reset"), VerifyCommand.firstArgument(true, true, "RE"));
        assertEquals(List.of("reset"), VerifyCommand.firstArgument(false, true, ""));
        assertTrue(VerifyCommand.firstArgument(false, false, "").isEmpty());
        assertTrue(VerifyCommand.firstArgument(true, true, "2").isEmpty());
    }
    @Test void parsesOnlyExactCanonicalUuidSyntax() {
        UUID id = UUID.randomUUID();
        assertEquals(id, VerifyCommand.tryUuid(id.toString()));
        assertNull(VerifyCommand.tryUuid("1-2-3-4-5"));
        assertNull(VerifyCommand.tryUuid("someone"));
    }
}
