package com.example.myproject;

import io.helidon.webserver.http.HttpRouting;

/** Web3Forms accepts browser submissions directly; no message is stored by this app. */
final class FeedbackView {
    private FeedbackView() { }

    static void register(HttpRouting.Builder routing) {
        for (String file : new String[]{"feedback.js", "feedback.css"}) {
            routing.get("/feedback/" + file, (req, res) -> {
                res.header("Content-Type", file.endsWith(".js")
                        ? "text/javascript; charset=UTF-8" : "text/css; charset=UTF-8");
                res.header("Cache-Control", "no-cache");
                try (var input = FeedbackView.class.getResourceAsStream("/feedback/" + file)) {
                    if (input == null) res.status(404).send();
                    else res.send(input.readAllBytes());
                }
            });
        }
    }

    static String render(String configuredKey) {
        // It is a public form identifier, not a login/API secret. Never expose arbitrary env text.
        String key = configuredKey == null ? "" : configuredKey.strip();
        boolean enabled = key.matches("(?i)[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
        return """
                <section class="feedback-box" aria-label="管理者へのご要望">
                  <form id="feedbackForm" action="https://api.web3forms.com/submit" method="POST">
                    <label for="feedbackMessage">管理者へのご要望やお気づきの点は、こちらに記入してください。</label>
                    <p id="feedbackHelp">メールアドレス・氏名の入力は不要です。個人情報は記載しないでください。返信はできません。本文はWeb3Formsを経由して管理者へメールで届きます。</p>
                    <input type="hidden" name="access_key" value="__KEY__">
                    <input type="hidden" name="subject" value="学校情報ライブラリ：ご要望・お気づきの点">
                    <input type="hidden" name="from_name" value="学校情報ライブラリ">
                    <input type="checkbox" name="botcheck" tabindex="-1" aria-hidden="true" hidden>
                    <fieldset __DISABLED__>
                      <textarea id="feedbackMessage" name="message" rows="2" maxlength="3000" required aria-describedby="feedbackHelp" placeholder="例：ID＝77の試験日について確認してほしいです。"></textarea>
                      __CAPTCHA__
                      <button id="feedbackSubmit" type="submit" disabled>送信</button>
                    </fieldset>
                    <p id="feedbackStatus" role="status" aria-live="polite">__STATUS__</p>
                    <noscript>送信にはJavaScriptを有効にしてください。</noscript>
                  </form>
                </section>
                """.replace("__KEY__", enabled ? key : "")
                .replace("__DISABLED__", enabled ? "" : "disabled")
                .replace("__CAPTCHA__", enabled ? "<div class=\"h-captcha\" data-captcha=\"true\" data-lang=\"ja\"></div>" : "")
                .replace("__STATUS__", enabled ? "" : "現在、送信フォームを準備中です。設定完了後にご利用いただけます。");
    }
}
