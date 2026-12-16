package com.example.myproject;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Objects;
import java.util.concurrent.Semaphore;
import java.util.stream.Collectors;

final class SchoolSearchAi {
    private static final String MODEL = "@cf/openai/gpt-oss-20b";
    private static final String INSTRUCTIONS = """
            Rank the supplied Japanese junior-high admission entries for the supplied search labels.
            All entries have already met the local filters. Prefer entries with direct and specific evidence
            and preserve the input order when evidence is equivalent. Do not infer that independently listed facts
            apply to the same exam session or infer eligibility. Do not add schools, advice, links, or explanations.
            Return only one JSON object, {"ids":[...]}, using each supplied integer id exactly once.
            """;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    private final Semaphore concurrent = new Semaphore(2);
    private final ObjectMapper json;
    private final URI endpoint;
    private final String token;

    SchoolSearchAi(ObjectMapper json, URI endpoint, String token) {
        this.json = json;
        this.endpoint = endpoint;
        this.token = token;
    }

    static Optional<SchoolSearchAi> fromEnvironment(ObjectMapper json, Map<String, String> env) {
        String account = env.getOrDefault("CLOUDFLARE_ACCOUNT_ID", "").strip();
        String token = env.getOrDefault("CLOUDFLARE_API_TOKEN", "").strip();
        if (!account.matches("[a-fA-F0-9]{32}") || token.isEmpty()) return Optional.empty();
        return Optional.of(new SchoolSearchAi(json, URI.create("https://api.cloudflare.com/client/v4/accounts/"
                + account + "/ai/v1/chat/completions"), token));
    }

    Optional<List<SchoolSearch.Candidate>> rank(SchoolSearch.Result search) {
        if (!concurrent.tryAcquire()) return Optional.empty();
        try {
            // The input text and reader data never enter the provider payload.
            var facts = search.candidates().stream().map(candidate -> Map.of(
                    "id", candidate.id(), "category", Objects.toString(candidate.category(), ""),
                    "verified", Objects.toString(candidate.verification(), ""),
                    "evidence", candidate.evidence().stream().map(item -> Map.of("label", item.label(),
                            "text", item.text().substring(0, Math.min(140, item.text().length())))).toList())).toList();
            String context = json.writeValueAsString(Map.of("year", search.year(), "criteria", search.criteria(), "entries", facts));
            var payload = Map.of("model", MODEL, "max_tokens", 300, "reasoning_effort", "low", "messages", List.of(
                    Map.of("role", "system", "content", INSTRUCTIONS), Map.of("role", "user", "content", context)));
            var request = HttpRequest.newBuilder(endpoint).timeout(Duration.ofSeconds(5))
                    .header("Authorization", "Bearer " + token).header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(payload))).build();
            var reply = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (reply.statusCode() != 200) return Optional.empty();
            JsonNode content = json.readTree(reply.body()).path("choices").path(0).path("message").path("content");
            if (!content.isTextual()) return Optional.empty();
            String text = content.textValue().strip();
            if (text.startsWith("```json\n") && text.endsWith("```")) text = text.substring(8, text.length() - 3);
            JsonNode response = json.readTree(text);
            return response == null ? Optional.empty() : validatedOrder(search.candidates(), response.path("ids"));
        } catch (IOException ex) {
            return Optional.empty();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        } finally {
            concurrent.release();
        }
    }

    private static Optional<List<SchoolSearch.Candidate>> validatedOrder(List<SchoolSearch.Candidate> candidates, JsonNode ids) {
        if (!ids.isArray() || ids.size() != candidates.size()) return Optional.empty();
        var byId = candidates.stream().collect(Collectors.toMap(SchoolSearch.Candidate::id, candidate -> candidate));
        var seen = new HashSet<Long>();
        for (JsonNode id : ids) {
            if (!id.isIntegralNumber() || !id.canConvertToLong() || !byId.containsKey(id.longValue())
                    || !seen.add(id.longValue())) return Optional.empty();
        }
        return Optional.of(java.util.stream.StreamSupport.stream(ids.spliterator(), false)
                .map(id -> byId.get(id.longValue())).toList());
    }
}
