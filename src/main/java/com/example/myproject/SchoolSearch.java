package com.example.myproject;

import java.net.URI;
import java.text.Normalizer;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

final class SchoolSearch {
    private static final Pattern MONTH = Pattern.compile("(?<![0-9])(1[0-2]|[1-9])月");
    private static final Pattern GRADE = Pattern.compile("英検(?:の)?\\s*(準?[1-5]級(?:プラス)?)");
    private static final Pattern ALL_GRADES = Pattern.compile("準?[1-5]級(?:プラス)?");
    private static final Pattern DATE = Pattern.compile("\\d{4}-\\d{2}-\\d{2}");
    private static final Pattern RETURNING = Pattern.compile("帰国(?:生|子女|入試|枠|受験|選抜)?|海外帰国");
    private static final Pattern ENGLISH = Pattern.compile("英語(?:入試|受験|選抜|資格入試|枠)");
    private static final Pattern NO_INTERVIEW = Pattern.compile("面接(?:は|が)?(?:なし|無し|不要|免除|ない)");
    private static final Pattern YES_INTERVIEW = Pattern.compile("面接(?:は|が)?(?:あり|有り|有|希望|必須)|本人面接|英語面接|保護者面接|面接のある");
    private static final Pattern QUALIFICATION = Pattern.compile("英検|toeic|toefl|ielts|cefr|英語資格");
    private static final int CANDIDATE_LIMIT = 8;

    private SchoolSearch() { }

    static Result find(List<SchoolV2> schools, String question, int year, LocalDate today) {
        String text = normalized(question);
        Criteria criteria = Criteria.parse(text);
        List<String> names = schools.stream().map(school -> nameMatch(text, school.schoolName))
                .filter(name -> !name.isEmpty()).distinct().toList();
        List<SchoolV2> named = schools.stream().filter(school -> {
            String name = nameMatch(text, school.schoolName);
            return !name.isEmpty() && names.stream().noneMatch(other -> other.length() > name.length() && other.contains(name));
        }).toList();
        boolean keyword = named.isEmpty() && !criteria.active();
        if (keyword && (text.length() > 32 || !text.matches("[\\p{L}\\p{N}ー・ ._-]+"))) {
            return new Result(year, List.of(), List.of());
        }
        List<String> labels = new ArrayList<>(criteria.labels());
        if (!named.isEmpty()) labels.add("学校名の指定");
        if (keyword) labels.add("掲載情報のキーワード");
        List<Candidate> candidates = (named.isEmpty() ? schools : named).stream()
                .map(school -> match(school, criteria, keyword ? text : "", year, today))
                .filter(candidate -> candidate != null)
                .sorted(Comparator.comparing(Candidate::firstUpcoming, Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparingLong(Candidate::id))
                .limit(CANDIDATE_LIMIT).toList();
        return new Result(year, List.copyOf(labels), candidates);
    }

    private static Candidate match(SchoolV2 school, Criteria c, String keyword, int year, LocalDate today) {
        String category = normalized(school.category);
        boolean returnee = RETURNING.matcher(category).find();
        boolean english = category.contains("英語");
        if ((c.returnee() || c.english()) && !(c.returnee() && returnee || c.english() && english)) return null;
        if (!keyword.isEmpty() && !normalized(school.schoolName).contains(keyword)
                && !category.contains(keyword) && !AdmissionsPolicy.FIELDS.stream()
                        .filter(field -> AdmissionsPolicy.verified(school, field, year))
                        .anyMatch(field -> normalized(fieldValue(school, field)).contains(keyword))) return null;

        List<Evidence> evidence = new ArrayList<>();
        LocalDate firstUpcoming = null;
        if (AdmissionsPolicy.verified(school, "examDates", year)) {
            var dates = DATE.matcher(school.examDates == null ? "" : school.examDates);
            boolean dateMatches = false;
            while (dates.find()) {
                LocalDate date;
                try {
                    date = LocalDate.parse(dates.group());
                } catch (java.time.DateTimeException invalid) {
                    continue;
                }
                if (!c.months().isEmpty() && !c.months().contains(date.getMonthValue())) continue;
                if (!date.isBefore(today) && (firstUpcoming == null || date.isBefore(firstUpcoming))) firstUpcoming = date;
                if (!c.upcoming() || !date.isBefore(today)) dateMatches = true;
            }
            if (dateMatches || c.months().isEmpty() && !c.upcoming()) {
                addEvidence(evidence, school, "examDates", "試験日", school.examDates);
            } else return null;
        } else if (!c.months().isEmpty() || c.upcoming()) return null;

        if (c.qualification()) {
            if (!AdmissionsPolicy.verified(school, "englishQualificationBenefit", year)) return null;
            String benefits = school.englishQualificationBenefit;
            String evidenceText = qualificationEvidence(benefits, c.grade(), c.qualificationNames());
            if (evidenceText.isBlank()) return null;
            addEvidence(evidence, school, "englishQualificationBenefit", "英語資格の記載", benefits);
        }
        if (c.interview() != Interview.ANY) {
            if (!AdmissionsPolicy.verified(school, "interview", year)) return null;
            String interview = normalized(school.interview);
            boolean no = NO_INTERVIEW.matcher(interview).find();
            boolean yes = YES_INTERVIEW.matcher(interview).find() || interview.startsWith("あり")
                    || interview.contains("面接。") || interview.contains("面接(英語");
            if (c.interview() == Interview.NO && (!no || yes) || c.interview() == Interview.YES && (!yes || no)) return null;
            addEvidence(evidence, school, "interview", "面接", school.interview);
        }
        if (AdmissionsPolicy.verified(school, "subjects", year)) {
            addEvidence(evidence, school, "subjects", "試験科目", school.subjects);
        }
        return new Candidate(school.id, school.schoolName, school.category, school.verificationStatusLabel,
                firstUpcoming, webUrl(school.infoLink), List.copyOf(evidence));
    }

    private static String fieldValue(SchoolV2 s, String field) {
        return switch (field) {
            case "examDates" -> s.examDates;
            case "subjects" -> s.subjects;
            case "alternateSubjects" -> s.alternateSubjects;
            case "interview" -> s.interview;
            case "englishQualificationBenefit" -> s.englishQualificationBenefit;
            case "capacity" -> s.capacity;
            case "notes" -> s.notes;
            default -> "";
        };
    }

    private static String qualificationEvidence(String benefits, String grade, Set<String> qualificationNames) {
        if (benefits == null) return "";
        List<String> matches = new ArrayList<>();
        for (String sentence : benefits.split("(?<=。)|\\R")) {
            String text = normalized(sentence);
            if (text.isBlank() || text.matches("(?s).*(未確認|記載なし|記載がない|優遇なし|制度なし|対象外).*")) continue;
            if (!qualificationNames.isEmpty() && qualificationNames.stream().noneMatch(text::contains)) continue;
            if (!grade.isEmpty()) {
                var grades = ALL_GRADES.matcher(text);
                boolean hasGrade = false;
                while (grades.find()) {
                    if (grades.group().equals(grade)) hasGrade = true;
                }
                if (!hasGrade) continue;
            }
            matches.add(sentence.strip());
        }
        return String.join(" ", matches);
    }

    private static void addEvidence(List<Evidence> evidence, SchoolV2 school, String field, String label, String value) {
        if (value == null || value.isBlank()) return;
        String source = webUrl(school.fieldVerification.get(field).path("sourceUrl").asText());
        if (!source.isEmpty()) evidence.add(new Evidence(label, value, source));
    }

    private static String nameMatch(String query, String name) {
        String full = normalized(name);
        if (full.isBlank()) return "";
        if (query.contains(full)) return full;
        String shortName = full.replaceFirst("(?:中学校|中等教育学校|中等部|中学部)(?:[ (].*)?$", "");
        return shortName.length() >= 2 && query.contains(shortName) ? shortName : "";
    }

    private static String normalized(String value) {
        return value == null ? "" : Normalizer.normalize(value, Normalizer.Form.NFKC).strip().toLowerCase(Locale.ROOT);
    }

    private static String webUrl(String value) {
        try {
            URI uri = URI.create(value == null ? "" : value);
            if (uri.getHost() != null && ("https".equals(uri.getScheme()) || "http".equals(uri.getScheme()))) return uri.toString();
        } catch (IllegalArgumentException ignored) { }
        return "";
    }

    record Evidence(String label, String text, String source) { }
    record Candidate(long id, String name, String category, String verification, LocalDate firstUpcoming,
                     String official, List<Evidence> evidence) { }
    record Result(int year, List<String> criteria, List<Candidate> candidates) { }
    private enum Interview { ANY, YES, NO }

    private record Criteria(boolean returnee, boolean english, Set<Integer> months, boolean upcoming,
                            boolean qualification, String grade, Set<String> qualificationNames, Interview interview) {
        static Criteria parse(String text) {
            Set<Integer> months = new LinkedHashSet<>();
            var month = MONTH.matcher(text);
            while (month.find()) months.add(Integer.parseInt(month.group(1)));
            var grade = GRADE.matcher(text);
            var qualificationNames = new LinkedHashSet<String>();
            for (String name : List.of("英検", "toefl", "toeic", "ielts", "cefr")) {
                if (text.contains(name)) qualificationNames.add(name);
            }
            return new Criteria(RETURNING.matcher(text).find(), ENGLISH.matcher(text).find(), months,
                    text.matches("(?s).*(今後|これから|未終了|まだ受け|終了前).*"),
                    QUALIFICATION.matcher(text).find(), grade.find() ? grade.group(1) : "", qualificationNames,
                    NO_INTERVIEW.matcher(text).find() ? Interview.NO : YES_INTERVIEW.matcher(text).find() ? Interview.YES : Interview.ANY);
        }

        boolean active() {
            return returnee || english || !months.isEmpty() || upcoming || qualification || interview != Interview.ANY;
        }

        List<String> labels() {
            List<String> labels = new ArrayList<>();
            if (returnee || english) labels.add(returnee && english ? "帰国入試または英語入試" : returnee ? "帰国入試" : "英語入試");
            if (!months.isEmpty()) labels.add(String.join("・", months.stream().map(month -> month + "月").toList()));
            if (upcoming) labels.add("試験日が当日以降");
            if (qualification) labels.add(grade.isEmpty() ? "英語資格の記載" : "英検" + grade + "の記載");
            if (interview != Interview.ANY) labels.add(interview == Interview.YES ? "面接ありの記載" : "面接なしの記載");
            return labels;
        }
    }
}
