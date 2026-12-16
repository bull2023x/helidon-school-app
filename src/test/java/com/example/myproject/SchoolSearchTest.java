package com.example.myproject;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class SchoolSearchTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final int YEAR = 2027;
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 16);

    @Test
    void usesCurrentOfficialEvidenceWithoutConfusingEikenGrades() throws Exception {
        var data = catalog();
        var result = SchoolSearch.find(data, "2月の英語入試で英検2級の記載がある学校", YEAR, TODAY);
        assertEquals(List.of("英語入試", "2月", "英検2級の記載"), result.criteria());
        assertFalse(result.candidates().isEmpty());
        assertTrue(result.candidates().stream().allMatch(school -> school.category().contains("英語")
                && school.evidence().stream().anyMatch(fact -> fact.label().equals("英語資格の記載") && !fact.source().isEmpty())));
        assertTrue(result.candidates().stream().noneMatch(school -> school.id() == 8));
    }

    @Test
    void aLongerSchoolNameDoesNotMatchTheDifferentShorterSchool() throws Exception {
        var result = SchoolSearch.find(catalog(), "佼成学園女子中学校の帰国入試を知りたい", YEAR, TODAY);
        assertFalse(result.candidates().isEmpty());
        assertTrue(result.candidates().stream().allMatch(school -> school.name().equals("佼成学園女子中学校")));
    }

    @Test
    void upcomingFilterUsesTheSameMonthAndDoesNotInventNextYear() throws Exception {
        var result = SchoolSearch.find(catalog(), "これから受けられる2月の英語入試", YEAR, LocalDate.of(2027, 2, 3));
        assertFalse(result.candidates().isEmpty());
        assertTrue(result.candidates().stream().allMatch(school -> school.firstUpcoming().getMonthValue() == 2
                && !school.firstUpcoming().isBefore(LocalDate.of(2027, 2, 3))));
    }

    private static List<SchoolV2> catalog() throws Exception {
        try (var input = SchoolSearchTest.class.getResourceAsStream("/data/schools-v2.json")) {
            return Arrays.stream(JSON.readValue(input, SchoolV2[].class))
                    .map(row -> AdmissionsPolicy.forYear(row, YEAR)).toList();
        }
    }
}
