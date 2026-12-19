package com.example.myproject;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import java.nio.file.Path;
import java.time.LocalDate;
import static org.junit.jupiter.api.Assertions.*;

class AdmissionResultsViewTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final LocalDate NOW = LocalDate.of(2026,12,11);
    private SchoolV2 school(int id) throws Exception {
        for (var row : JSON.readTree(Path.of("data/schools-v2.json").toFile()))
            if (row.path("id").asInt() == id) return JSON.treeToValue(row, SchoolV2.class);
        throw new IllegalArgumentException();
    }
    @Test void actualRatiosUseExamineesNotApplicantsAndKeepSexAndRoundsSeparate() throws Exception {
        var school = school(97);
        ((ObjectNode)school.admissionResults).set("entries",JSON.readTree("""
                [
                  {"roundLabel":"シンガポール現地入試 GLC","examDate":"2026-10-18","examEndDate":"2026-10-18","sex":"男子","examined":7,"passed":0,"sourcePage":1},
                  {"roundLabel":"シンガポール現地入試 GLC","examDate":"2026-10-18","examEndDate":"2026-10-18","sex":"女子","examined":9,"passed":1,"sourcePage":1},
                  {"roundLabel":"帰国生①","examDate":"2026-11-23","examEndDate":"2026-11-23","sex":"男子","examined":72,"passed":25,"sourcePage":3},
                  {"roundLabel":"帰国生①","examDate":"2026-11-23","examEndDate":"2026-11-23","sex":"女子","examined":72,"passed":31,"sourcePage":3}
                ]
                """));
        var entries = school.admissionResults.path("entries");
        assertEquals(4,entries.size());
        assertNull(AdmissionResultsView.ratio(entries.get(0)));
        assertEquals("9.00", AdmissionResultsView.ratio(entries.get(1)));
        assertEquals("2.88", AdmissionResultsView.ratio(entries.get(2)));
        String html = AdmissionResultsView.render(school,NOW);
        assertTrue(html.contains("終了済み。実質倍率は2.88倍でした。"));
        assertTrue(html.contains("受験者数：72人／合格者数：25人／合格率：34.7％"));
        assertTrue(html.contains("算出不可（合格者0人）"));
        assertTrue(html.contains("シンガポール現地入試 GLC 男子"));
        assertFalse(AdmissionResultsView.allEnded(school,NOW)); // December 16 is still upcoming.
    }
    @Test void endedAppearanceRequiresAllVerifiedListedDatesToBePast() throws Exception {
        assertTrue(AdmissionResultsView.allEnded(school(1),NOW));
        assertFalse(AdmissionResultsView.allEnded(school(5),NOW));
        assertFalse(AdmissionResultsView.allEnded(school(98),NOW));
        assertFalse(AdmissionResultsView.allEnded(school(17),NOW));
        assertFalse(AdmissionResultsView.allEnded(school(79),LocalDate.of(2026,12,3)));
        assertTrue(AdmissionResultsView.allEnded(school(79),LocalDate.of(2026,12,4)));
        assertTrue(AdmissionResultsView.render(school(7),NOW).contains("実質倍率は未確認です"));
    }
    @Test void noEntrantsOrMissingRatesNeverInventZeroRatioOrNaN() throws Exception {
        var zero=JSON.readTree("{\"examined\":0,\"passed\":0}");
        assertEquals(0,zero.path("examined").asInt());
        assertNull(AdmissionResultsView.ratio(zero));
        assertEquals("算出不可",AdmissionResultsView.rate(zero));
        var blank=JSON.readTree("{\"examined\":6,\"passed\":5,\"reportedPassRate\":null}");
        assertTrue(blank.path("reportedPassRate").isNull());
        assertEquals("83.3％",AdmissionResultsView.rate(blank));
    }
    @Test void supplementaryCapacityNeverOverridesSchoolOfficialEvidenceOrLeaksAcrossCohorts() throws Exception {
        assertTrue(AdmissionResultsView.supplementalCapacity(school(9)).contains("日能研資料による補完"));
        assertEquals(school(1).capacity,AdmissionResultsView.supplementalCapacity(school(1)));
        var next=AdmissionsPolicy.forYear(school(9),2028);
        assertNull(next.admissionResults);assertNull(next.referenceFacts);
        assertFalse(AdmissionResultsView.render(next,LocalDate.of(2027,4,1)).contains("受験者数："));
        var edited=JSON.treeToValue(JSON.valueToTree(school(97)),SchoolV2.class);
        edited.admissionResults=null;
        AdmissionsPolicy.inheritUnchangedProofs(edited,school(97));
        assertNotNull(edited.admissionResults);
    }
    @Test void resultCountsPersistAndTriggerNotificationsButReferenceTimestampsDoNot() throws Exception {
        var item=school(97);
        String before=WebPushStore.fingerprint(item);
        ((ObjectNode)item.admissionResults).put("verifiedAt","2026-12-12T01:00:00+09:00");
        assertEquals(before,WebPushStore.fingerprint(item));
        ((ObjectNode)item.admissionResults.path("entries").get(0)).put("passed", item.admissionResults.path("entries").get(0).path("passed").asInt()+1);
        assertNotEquals(before,WebPushStore.fingerprint(item));
    }
    @Test void schoolOfficialResultsOverrideOlderSecondaryResultsAndKeepSourceAndCohort() throws Exception {
        var item = school(34);
        var now = LocalDate.of(2026,12,19);
        String html = AdmissionResultsView.render(item,now);
        assertTrue(html.contains("学校公式・出典p.1"));
        assertTrue(html.contains("受験者数：117人／合格者数：52人／合格率：44.4％"));
        assertTrue(html.contains("実質倍率は2.25倍でした。"));
        assertTrue(html.contains("学校公表倍率：2.3倍"));
        assertTrue(html.contains("男女計（公式掲載）"));
        assertFalse(html.contains("日能研・出典"));
        var roundtrip = JSON.treeToValue(JSON.valueToTree(item),SchoolV2.class);
        assertNotNull(roundtrip.officialAdmissionResults);
        roundtrip.officialAdmissionResults = null;
        AdmissionsPolicy.inheritUnchangedProofs(roundtrip,item);
        assertNotNull(roundtrip.officialAdmissionResults);
        assertNull(AdmissionsPolicy.forYear(item,2028).officialAdmissionResults);
        assertFalse(AdmissionResultsView.render(item,LocalDate.of(2027,4,1)).contains("受験者数："));
        item.category = "英語受験";
        assertFalse(AdmissionResultsView.render(item,now).contains("受験者数："));
    }
    @Test void officialCountUpdatesNotifyButAnotherSourceCheckDoesNot() throws Exception {
        var item = school(32);
        String before = WebPushStore.fingerprint(item);
        ((ObjectNode)item.officialAdmissionResults).put("verifiedAt","2026-12-20T00:00:00+09:00");
        assertEquals(before,WebPushStore.fingerprint(item));
        ((ObjectNode)item.officialAdmissionResults.path("entries").get(0)).put("passed",54);
        assertNotEquals(before,WebPushStore.fingerprint(item));
    }
}
