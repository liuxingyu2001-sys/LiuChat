package com.liu.liuchat.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 没有 ArcMenu 聊天菜单时，聊天消息上「点名字进房间」的点击必须降级成预填私聊命令，
 * 否则玩家点名字只会收到一句“聊天菜单不可用”，等同于点了没反应。
 */
class ChatRoomFallbackTest {

    @Test
    void fallsBackToPrefilledTellWithoutChatRoom() {
        assertEquals("/liuc tell Steve ", ChatPresentation.replySuggest("/liuc chat Steve", false));
        assertEquals("/liuc tell 小明 ", ChatPresentation.replySuggest("/liuchat chat 小明", false));
    }

    @Test
    void keepsOriginalCommandWhenChatRoomAvailable() {
        assertNull(ChatPresentation.replySuggest("/liuc chat Steve", true));
    }

    @Test
    void doesNotRewriteWorldRoomOrOtherClicks() {
        assertNull(ChatPresentation.replySuggest("/liuc chat world", false));
        assertNull(ChatPresentation.replySuggest("/liuc chat", false));
        assertNull(ChatPresentation.replySuggest("/liuc chat ", false));
        assertNull(ChatPresentation.replySuggest("/tpa Steve", false));
        assertNull(ChatPresentation.replySuggest("", false));
        assertNull(ChatPresentation.replySuggest(null, false));
    }
}
