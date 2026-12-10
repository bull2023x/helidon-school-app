package com.example.myproject;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class FeedbackViewTest {
    @Test void unconfiguredOrInvalidKeysCannotEnableSendingOrInjectMarkup() {
        for (String key : new String[]{null, "", "<script>alert(1)</script>", "private-api-secret"}) {
            String html = FeedbackView.render(key);
            assertTrue(html.contains("<fieldset disabled>"));
            assertTrue(html.contains("準備中"));
            assertFalse(html.contains("<script>alert"));
            assertFalse(html.contains("private-api-secret"));
        }
    }
    @Test void configuredFormOnlyAsksForMessageAndProtectsTheRecipientAddress() {
        String html = FeedbackView.render("00000000-0000-4000-8000-000000000000");
        assertTrue(html.contains("管理者へのご要望やお気づきの点は、こちらに記入してください。"));
        assertTrue(html.contains("name=\"message\""));
        assertTrue(html.contains("data-captcha=\"true\""));
        assertTrue(html.contains("maxlength=\"3000\""));
        assertFalse(html.contains("<fieldset disabled>"));
        assertFalse(html.contains("type=\"email\""));
        assertFalse(html.contains("name=\"email\""));
        assertFalse(html.contains("@gmail.com"));
    }
}
