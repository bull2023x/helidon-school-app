package com.example.myproject;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/** Published result groups must not be pooled across rounds, sexes, courses or venues. */
final class AdmissionResultsView {
    private static final Pattern DATE = Pattern.compile("(?<!\\d)(20\\d{2})[-/](\\d{2})[-/](\\d{2})(?!\\d)");
    private AdmissionResultsView() { }
    static LocalDate today() { return LocalDate.now(ZoneId.of("Asia/Tokyo")); }
    private static String h(String value) {
        return value == null ? "" : value.replace("&", "&amp;").replace("<", "&lt;")
                .replace(">", "&gt;").replace("\"", "&quot;");
    }
    static boolean returnee(SchoolV2 school) { return school.category != null && school.category.contains("帰国"); }
    static boolean allEnded(SchoolV2 school, LocalDate now) {
        if (!returnee(school) || !AdmissionsPolicy.verified(school, "examDates", AdmissionsPolicy.targetYear(now))
                || school.examDates == null || school.examDates.contains("未確認")) return false;
        var match = DATE.matcher(school.examDates);
        boolean found = false;
        while (match.find()) {
            try {
                LocalDate date = LocalDate.of(Integer.parseInt(match.group(1)), Integer.parseInt(match.group(2)), Integer.parseInt(match.group(3)));
                if (!date.isBefore(now)) return false;
                found = true;
            } catch (RuntimeException invalid) { return false; }
        }
        return found;
    }
    private static String sourceUrl(int year) { return "https://www.nichinoken.co.jp/np5/nnk/ngs/pdf/" + year + "kekka.pdf"; }
    static boolean valid(SchoolV2 school, LocalDate now) {
        return returnee(school) && school.admissionResults != null
                && school.admissionResults.path("admissionYear").asInt() == AdmissionsPolicy.targetYear(now)
                && sourceUrl(AdmissionsPolicy.targetYear(now)).equals(school.admissionResults.path("sourceUrl").asText());
    }
    static String ratio(JsonNode entry) {
        if (!entry.path("examined").isIntegralNumber() || !entry.path("passed").isIntegralNumber()) return null;
        int examined = entry.path("examined").asInt(), passed = entry.path("passed").asInt();
        if (examined < 0 || passed <= 0 || passed > examined) return null;
        return BigDecimal.valueOf(examined).divide(BigDecimal.valueOf(passed), 2, RoundingMode.HALF_UP).toPlainString();
    }
    static String rate(JsonNode entry) {
        if (!entry.path("examined").isIntegralNumber() || !entry.path("passed").isIntegralNumber()) return "未確認";
        int examined = entry.path("examined").asInt(), passed = entry.path("passed").asInt();
        if (examined <= 0 || passed < 0 || passed > examined) return "算出不可";
        // Derived consistently from the published counts, including where the PDF rate is blank.
        return BigDecimal.valueOf(passed * 100L).divide(BigDecimal.valueOf(examined), 1, RoundingMode.HALF_UP) + "％";
    }
    static String supplementalCapacity(SchoolV2 school) {
        if (AdmissionsPolicy.verified(school, "capacity", AdmissionsPolicy.targetYear())) return h(school.capacity);
        JsonNode reference = school.referenceFacts;
        if (reference == null || reference.path("admissionYear").asInt() != AdmissionsPolicy.targetYear()
                || !reference.path("sourceUrl").asText().equals(sourceUrl(AdmissionsPolicy.targetYear()))
                || reference.path("capacity").asText().isBlank()) return h(school.capacity);
        return h(reference.path("capacity").asText())
                + "<div class=\"reference-note\">日能研資料による補完。学校公式資料は未確認。</div>";
    }
    static String render(SchoolV2 school, LocalDate now) {
        if (!returnee(school)) return "<span class=\"review-note\">帰国入試結果の対象外</span>";
        if (!valid(school, now) || !school.admissionResults.path("entries").isArray()) {
            return allEnded(school, now)
                    ? "<p class=\"result-ended\">終了済み。実質倍率は未確認です。</p><span class=\"review-note\">日能研資料に該当する回の結果掲載なし。</span>"
                    : "<span class=\"review-note\">日能研資料に該当する回の結果掲載なし。</span>";
        }
        JsonNode publication = school.admissionResults;
        StringBuilder out = new StringBuilder();
        if (allEnded(school, now)) out.append("<div class=\"ended-schedule\">掲載日程は終了済み</div>");
        else out.append("<div class=\"review-note\">終了した回の結果</div>");
        String note = publication.path("note").asText("");
        if (!note.isBlank()) out.append("<p class=\"reference-note\">").append(h(note)).append("</p>");
        List<JsonNode> entries = new ArrayList<>();
        publication.path("entries").forEach(entries::add);
        boolean compact = entries.size() > 2;
        if (compact) out.append("<details class=\"result-details\"><summary>終了済み・").append(entries.size()).append("区分の倍率・人数を見る</summary>");
        for (JsonNode entry : entries) {
            boolean ended;
            try { ended = LocalDate.parse(entry.path("examEndDate").asText()).isBefore(now); }
            catch (RuntimeException invalid) { continue; }
            String number = ratio(entry);
            out.append("<section class=\"result-round").append(ended ? " result-round-ended" : "").append("\">")
                    .append("<strong>").append(h(entry.path("roundLabel").asText())).append(" ")
                    .append(h(entry.path("sex").asText())).append("</strong><div>")
                    .append(h(entry.path("examDate").asText())).append("</div>");
            if (ended) {
                out.append("<p class=\"result-ended\">終了済み。");
                if (number != null) out.append("実質倍率は").append(number).append("倍でした。");
                else if (entry.path("passed").isIntegralNumber() && entry.path("passed").asInt() == 0)
                    out.append("実質倍率は算出不可（合格者0人）です。");
                else out.append("実質倍率は未確認です。");
                out.append("</p>");
            }
            out.append("<div>受験者数：").append(h(entry.path("examined").asText("未確認")))
                    .append("人／合格者数：").append(h(entry.path("passed").asText("未確認")))
                    .append("人／合格率：").append(rate(entry)).append("</div>")
                    .append("<a target=\"_blank\" rel=\"noopener noreferrer\" href=\"")
                    .append(h(publication.path("sourceUrl").asText())).append("#page=")
                    .append(entry.path("sourcePage").asInt()).append("\">日能研・出典p.")
                    .append(entry.path("sourcePage").asInt()).append("</a></section>");
        }
        if (compact) out.append("</details>");
        return out.append("<div class=\"review-note\">資料更新：").append(h(publication.path("sourceUpdatedAt").asText()))
                .append("。実質倍率＝受験者数÷合格者数。合格率＝合格者数÷受験者数×100（小数1桁）。</div>").toString();
    }
}
