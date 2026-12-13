package com.liu.liuchat.service;

import net.md_5.bungee.api.chat.ClickEvent;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class ChatRoomFallbackTest {

    @Test
    void clicksSuggestRepliesWithoutSending() {
        for (String click : java.util.List.of("", "/liuc chat Steve", "/liuchat chat Steve")) {
            var event = ChatPresentation.clickAction(click, click.isEmpty() ? "/liuc tell Steve " : "", "");
            assertEquals(ClickEvent.Action.SUGGEST_COMMAND, event.getAction());
            assertEquals("/liuc tell Steve ", event.getValue());
        }
        var custom = ChatPresentation.clickAction("/tpa Steve", "/liuc tell Steve ", "");
        assertEquals(ClickEvent.Action.RUN_COMMAND, custom.getAction());
        assertEquals("/tpa Steve", custom.getValue());
    }

    @Test
    void convertsLegacyPlayerClicks() {
        assertEquals("/liuc tell Steve ", ChatPresentation.replySuggest("/liuc chat Steve"));
        assertEquals("/liuc tell 小明 ", ChatPresentation.replySuggest("/liuchat chat 小明"));
    }

    @Test
    void doesNotRewriteWorldRoomOrOtherClicks() {
        assertNull(ChatPresentation.replySuggest("/liuc chat world"));
        assertNull(ChatPresentation.replySuggest("/liuc chat"));
        assertNull(ChatPresentation.replySuggest("/liuc chat "));
        assertNull(ChatPresentation.replySuggest("/tpa Steve"));
        assertNull(ChatPresentation.replySuggest(""));
        assertNull(ChatPresentation.replySuggest(null));
    }
}
