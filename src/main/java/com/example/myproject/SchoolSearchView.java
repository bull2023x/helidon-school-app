package com.example.myproject;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.helidon.webserver.http.HttpRouting;
import io.helidon.webserver.http.ServerRequest;
import io.helidon.webserver.http.ServerResponse;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

final class SchoolSearchView {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final int MAX_QUESTION = 240;
    private final Supplier<List<SchoolV2>> schools;
    private final Optional<SchoolSearchAi> ai;

    SchoolSearchView(Supplier<List<SchoolV2>> schools, Map<String, String> env) {
        this(schools, SchoolSearchAi.fromEnvironment(JSON, env));
    }

    SchoolSearchView(Supplier<List<SchoolV2>> schools, Optional<SchoolSearchAi> ai) {
        this.schools = schools;
        this.ai = ai;
    }

    void register(HttpRouting.Builder routing) {
        routing.post("/ai/recommend-schools", this::search);
        routing.get("/ai/test", (req, res) -> {
            sendJson(res, 200, Map.of("configured", ai.isPresent(), "answer", ai.isPresent()
                    ? "AIによる候補の並べ替えを利用できます。" : "掲載データからの学校検索を利用できます。"));
        });
        for (String file : List.of("search.js", "search.css")) {
            routing.get("/school-search/" + file, (req, res) -> {
                res.header("Content-Type", file.endsWith(".js") ? "text/javascript; charset=UTF-8" : "text/css; charset=UTF-8");
                res.header("Cache-Control", "no-cache");
                try (var input = SchoolSearchView.class.getResourceAsStream("/school-search/" + file)) {
                    if (input == null) res.status(404).send();
                    else res.send(input.readAllBytes());
                }
            });
        }
    }

    private void search(ServerRequest req, ServerResponse res) throws IOException {
        final JsonNode body;
        try {
            byte[] bytes = req.content().inputStream().readNBytes(2049);
            if (bytes.length > 2048) {
                sendJson(res, 400, Map.of("error", "希望する条件を240文字以内で入力してください。"));
                return;
            }
            body = JSON.readTree(bytes);
        } catch (IOException invalid) {
            sendJson(res, 400, Map.of("error", "検索条件を読み取れませんでした。"));
            return;
        }
        String question = body == null ? "" : body.path("question").asText("").strip();
        if (question.isBlank() || question.length() > MAX_QUESTION || !body.path("question").isTextual()) {
            sendJson(res, 400, Map.of("error", "希望する条件を240文字以内で入力してください。"));
            return;
        }
        boolean useAi = body.path("useAi").isBoolean() && body.path("useAi").booleanValue();
        SchoolSearch.Result search = SchoolSearch.find(schools.get(), question, AdmissionsPolicy.targetYear(), AdmissionResultsView.today());
        boolean canRank = useAi && search.candidates().size() >= 2;
        var ranked = canRank ? ai.flatMap(model -> model.rank(search)) : Optional.<List<SchoolSearch.Candidate>>empty();
        var candidates = ranked.orElse(search.candidates()).stream().limit(5).toList();
        String method = ranked.isPresent() ? "ai" : canRank ? "fallback" : "catalog";
        var result = candidates.stream().map(candidate -> Map.of(
                "id", candidate.id(), "name", candidate.name(), "official", candidate.official(),
                "category", Objects.toString(candidate.category(), ""),
                "verification", Objects.toString(candidate.verification(), ""), "evidence", candidate.evidence())).toList();
        String answer = candidates.isEmpty() ? "掲載データから条件に合う入試情報を確認できませんでした。"
                : candidates.stream().map(candidate -> candidate.name() + "（" + candidate.category() + "）"
                    + candidate.evidence().stream().findFirst().map(item -> "：" + item.text()).orElse(""))
                    .collect(java.util.stream.Collectors.joining("\n"));
        sendJson(res, 200, Map.of("year", search.year(), "criteria", search.criteria(), "method", method,
                "candidates", result, "answer", answer));
    }

    private static void sendJson(ServerResponse res, int status, Object value) throws IOException {
        res.status(status).header("Content-Type", "application/json; charset=UTF-8");
        res.header("Cache-Control", "no-store");
        res.send(JSON.writeValueAsBytes(value));
    }

    String render() {
        String aiOption = ai.isPresent() ? """
                <label class="school-search-option"><input type="checkbox" name="useAi"> AIで候補の順番を調整する</label>
                <p class="school-search-help">AIを選んだ場合、抽出した条件と掲載済みの入試情報をCloudflare Workers AIに送ります。入力文は送信しません。</p>
                """ : "";
        return """
                <section class="school-search" id="school-ai-search" aria-labelledby="school-search-title">
                  <h2 id="school-search-title">希望から学校を探す</h2>
                  <form id="school-search-form">
                    <label for="school-search-question">入試の希望条件</label>
                    <textarea id="school-search-question" name="question" rows="2" maxlength="240" required
                      aria-describedby="school-search-help" placeholder="例：2月の英語入試で英検2級の記載がある学校を探したい"></textarea>
                    <p id="school-search-help" class="school-search-help">入試区分、試験月、英語資格、面接の希望、学校名で探せます。氏名や連絡先は入力しないでください。</p>
                    __AI_OPTION__
                    <button type="submit">候補校を探す</button>
                  </form>
                  <p id="school-search-status" role="status"></p>
                  <div id="school-search-results"></div>
                </section>
                """.replace("__AI_OPTION__", aiOption);
    }
}
