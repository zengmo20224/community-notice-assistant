package cn.raglex.community.listening;

import cn.raglex.community.ai.SpeechEvidence;
import cn.raglex.community.ai.SeniorBriefs;
import cn.raglex.community.shared.Limits;
import cn.raglex.community.contacts.ResidentContacts;
import cn.raglex.community.lifecycle.ServiceLifecycle;
import cn.raglex.community.notice.NoticeController;
import cn.raglex.community.shared.ApiError;
import cn.raglex.community.shared.PublicSources;
import cn.raglex.community.shared.Tokens;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ListeningQueueTest {
    private SingleConnectionDataSource data;
    private JdbcTemplate db;
    private ListeningQueue queue;
    private ResidentContacts contacts;
    private ServiceLifecycle lifecycle;
    private NoticeController notices;
    private SpeechEvidence voice;

    @BeforeEach
    void open() {
        data = new SingleConnectionDataSource("jdbc:sqlite::memory:", "", "", true);
        new ResourceDatabasePopulator(new ClassPathResource("db/schema.sql"),
            new ClassPathResource("db/listening-schema.sql"), new ClassPathResource("db/brief-review-schema.sql")).execute(data);
        db = new JdbcTemplate(data);
        db.update("""
            insert into users(id,username,email,password_hash,role,is_active) values
              (1,'elder','elder@mail.test','x','user',true),
              (2,'family','family@mail.test','x','user',true),
              (3,'stranger','stranger@mail.test','x','user',true)
            """);
        var json = new ObjectMapper();
        var sources = new PublicSources(db, json);
        contacts = mock(ResidentContacts.class);
        when(contacts.building(1)).thenReturn("3号楼");
        when(contacts.isSenior(1)).thenReturn(true);
        doThrow(new ApiError(403,"未绑定")).when(contacts).requireAccess(3L, 1L);
        lifecycle = mock(ServiceLifecycle.class);
        notices = mock(NoticeController.class);
        voice = mock(SpeechEvidence.class);
        var evidence = new ListeningEvidence(lifecycle, notices, voice, sources, 8);
        queue = new ListeningQueue(new ListeningRepository(db, json), evidence, contacts, new Tokens(json), 8);
    }

    @AfterEach
    void close() { data.destroy(); }

    @Test
    void firstListenToAnUnscopedRevisionCanUseItsApprovedBriefWithExplicitOptIn() {
        publish(7, null, 1, "[]");
        publish(7, null, 2, "[]");
        when(lifecycle.noticeIdsWithEvents()).thenReturn(java.util.Set.of());
        when(lifecycle.lifecycleSignature(7)).thenReturn("");
        when(notices.listeningGuide(eq(7L), anyMap(), anySet())).thenReturn(Map.of("data",
            Map.of("rows", List.of(), "conflicts", List.of())));
        when(voice.approvedCurrentBrief(7L, 2)).thenReturn(Map.of("speech_text", "请携带身份证。", "speech_token", "approved-proof", "current_brief", true));
        var item = first(null, "");
        assertEquals("version", item.get("kind"));
        assertEquals("current_arrangement", item.get("speech_mode"));
        String token = item.get("token").toString();

        assertNotEquals("approved-proof", queue.correctionSpeech(token).get("speech_token"));
        verify(voice, never()).approvedCurrentBrief(anyLong(), anyInt());
        var proof = queue.correctionSpeech(token, true);
        assertEquals("approved-proof", proof.get("speech_token"));
        assertEquals("请携带身份证。", proof.get("speech_text"));
        assertEquals(true, proof.get("current_brief"));

        when(notices.listeningGuide(eq(7L), anyMap(), anySet())).thenReturn(Map.of("data",
            Map.of("correction_review_required", true, "rows", List.of(), "conflicts", List.of())));
        assertNotEquals("approved-proof", queue.correctionSpeech(token, true).get("speech_token"));
        verify(voice, times(1)).approvedCurrentBrief(7L, 2);
    }

    @Test
    void revisedBriefProofIsBoundToThePublicVersionAndCurrentApproval() throws Exception {
        publish(7, null, 1, "[]");
        publish(7, null, 2, "[]");
        var json = new ObjectMapper();
        var sources = new PublicSources(db, json);
        var tokens = new Tokens(json);
        var briefs = new SeniorBriefs(db, json, sources, tokens, null, new Limits(), null, null);
        var speech = new SpeechEvidence(tokens, sources, briefs, null);
        assertTrue(speech.approvedCurrentBrief(7, 2).isEmpty());
        db.update("""
                insert into community_senior_briefs(notice_id,version,status,attempt,points,approved_by)
                values(7,2,'approved','reviewed-attempt',?,1)
                """, json.writeValueAsString(List.of(Map.of("text", "通知测试。"))));
        assertTrue(speech.approvedCurrentBrief(7, 1).isEmpty());
        var result = speech.approvedCurrentBrief(7, 2);
        String token = result.get("speech_token").toString();
        assertEquals("通知测试。", speech.validate(7, token));
        assertEquals("reviewed-attempt", speech.confirmedBriefPlayback(7, token).attempt());
        when(notices.listeningGuide(eq(7L), anyMap(), anySet())).thenReturn(Map.of("data",
            Map.of("rows", List.of(), "conflicts", List.of())));
        var listening = new ListeningEvidence(lifecycle, notices, speech, sources, 8);
        var realQueue = new ListeningQueue(new ListeningRepository(db, json), listening, contacts, tokens, 8);
        var start = realQueue.startBrief(null, 7, "", token);
        var guestStarts = java.util.Set.of(start.get("playback_key").toString(), start.get("version_playback_key").toString());
        var interrupted = realQueue.queue(null, "", false, java.util.Set.of(), guestStarts, false).getFirst();
        assertEquals("current_arrangement", interrupted.get("speech_mode"));
        assertFalse(interrupted.get("version_receipt_key").toString().isBlank());
        var retry = realQueue.correctionSpeech(interrupted.get("token").toString(), true);
        assertEquals("通知测试。", speech.validate(7, retry.get("speech_token").toString()));
        db.update("update community_senior_briefs set attempt='replacement' where notice_id=7 and version=2");
        assertEquals(409, assertThrows(ApiError.class, () -> speech.validate(7, token)).status());
    }

    @Test
    void scopedActualCorrectionComesFirstAndStaleVersionCannotComplete() {
        publish(7, null, 1, "[{\"building\":\"3号楼\"},{\"building\":\"4号楼\"}]");
        publish(8, 7L, 1, "[{\"building\":\"3号楼\"}]");
        assertEquals("correction", first(1L, "").get("kind"));
        assertEquals(8L, first(1L, "").get("event_notice_id"));
        assertEquals("general", first(1L, "4号楼").get("kind"));
        var unknown = first(null, "");
        assertTrue(unknown.get("scope_notice").toString().contains("本条涉及3号楼"));
        var heard = first(1L, "");
        complete(heard);
        complete(heard);
        assertTrue(queue.queue(1L, "", false).isEmpty());
        publish(7, null, 2, "[]");
        var replacement = first(1L, "");
        assertEquals("version", replacement.get("kind"));
        assertEquals(7L, replacement.get("event_notice_id"));
        assertEquals(409, assertThrows(ApiError.class, () -> complete(heard)).status());
        assertEquals(replacement.get("item_id"), first(1L, "").get("item_id"));
        db.update("update community_notices set withdrawn=true where id=7");
        assertTrue(queue.queue(1L, "", false).isEmpty());
    }

    @Test
    void familyRecommendationsArePrivateFifoAndCanBeSentAgainAfterCompletion() {
        publish(7, null, 1, "[]");
        publish(9, null, 1, "[]");
        String original = "a1111111-1111-1111-1111-111111111111";
        String duplicate = "b1111111-1111-1111-1111-111111111111";
        String repeat = "c1111111-1111-1111-1111-111111111111";
        Object first = queue.recommend(2, 1, 7, original).get("recommendation_id");
        assertEquals(first, queue.recommend(2, 1, 7, duplicate).get("recommendation_id"));
        assertEquals(403, assertThrows(ApiError.class, () -> queue.recommend(3, 1, 7, original)).status());
        queue.recommend(2, 1, 9, repeat);
        var preRepeat = first(1L, "");
        assertEquals("family", preRepeat.get("kind"));
        assertEquals(7L, preRepeat.get("notice_id"));
        complete(preRepeat);
        assertEquals(first, queue.recommend(2, 1, 7, original).get("recommendation_id"));
        assertEquals(9L, first(1L, "").get("notice_id"));
        var newer = queue.recommend(2, 1, 7, "d1111111-1111-1111-1111-111111111111").get("recommendation_id");
        assertNotEquals(first, newer);
        complete(preRepeat);
        var entries = queue.queue(1L, "", false);
        assertEquals(List.of(9L, 7L), entries.stream().map(item -> (Long) item.get("notice_id")).toList());
        assertEquals(newer, entries.get(1).get("family_pending_id"));
    }

    @Test
    void activeStatusChangesReceiptAndPreventsReadingOutdatedCorrectionDirections() {
        publish(7, null, 1, "[{\"building\":\"3号楼\"},{\"building\":\"4号楼\"}]");
        publish(8, 7L, 1, "[{\"building\":\"3号楼\"}]");
        complete(first(1L, ""));
        var citation = Map.<String,Object>of("notice_id", 8, "paragraph", 1, "text", "3号楼事项暂停办理");
        var restriction = Map.<String,Object>of("id", 3L, "building", "3号楼", "item", "资格复核",
            "status", "paused", "message", "3号楼资格复核暂停办理。", "citation", citation);
        when(lifecycle.noticeIdsWithEvents()).thenReturn(java.util.Set.of(7L));
        when(lifecycle.snapshot(eq(7L), anyString(), eq(""))).thenAnswer(call -> Map.of(
            "results", "4号楼".equals(call.getArgument(1)) ? List.of() : List.of(restriction)));
        var changed = first(1L, "");
        var speech = queue.correctionSpeech(changed.get("token").toString());
        assertTrue(speech.get("speech_text").toString().contains("暂停办理"));
        assertEquals(List.of(citation), speech.get("citations"));
        assertEquals("general", first(1L, "4号楼").get("kind"));
        verifyNoInteractions(notices);
    }

    @Test
    void hearingOneBuildingDoesNotConsumeOtherBuildingsOrIndependentCorrections() {
        publish(7, null, 1, "[{\"building\":\"3号楼\"},{\"building\":\"4号楼\"}]");
        publish(8, 7L, 1, "[{\"building\":\"3号楼\"},{\"building\":\"4号楼\"}]");
        var third = first(1L, "3号楼");
        var fourth = first(1L, "4号楼");
        assertNotEquals(third.get("receipt_key"), fourth.get("receipt_key"));
        complete(third);
        assertEquals(fourth.get("item_id"), first(1L, "4号楼").get("item_id"));
        assertEquals("heard", queue.progress(2,1,7).get("status"));
        publish(9, 7L, 1, "[{\"building\":\"3号楼\"}]");
        assertEquals("unheard", queue.progress(2,1,7).get("status"));
        assertEquals(9L, first(1L, "3号楼").get("event_notice_id"));
        assertEquals(403, assertThrows(ApiError.class, () -> queue.progress(3,1,7)).status());
    }

    @Test
    void anUnrelatedCorrectionDoesNotInvalidateCompletionOfTheSameFamilyReminder() {
        publish(7, null, 1, "[]");
        queue.recommend(2, 1, 7, "a1111111-1111-1111-1111-111111111111");
        var recommendation = first(1L, "");
        publish(8, 7L, 1, "[{\"building\":\"4号楼\"}]");
        complete(recommendation);
        assertEquals("heard", queue.progress(2,1,7).get("status"));
        assertTrue(queue.queue(1L, "", false).isEmpty());
    }

    @Test
    void originalExpiryAlsoClosesCorrectionPeriodWithoutHidingOriginalSources() {
        publish(7, null, 1, "[]");
        publish(8, 7L, 1, "[{\"building\":\"3号楼\"}]");
        var current = first(1L, "");
        var expired = java.time.LocalDate.now(java.time.ZoneOffset.ofHours(8)).minusDays(1);
        queue.save(7, 1, new ListeningOrder.Policy(false, false, null, expired), 2);
        queue.save(8, 1, new ListeningOrder.Policy(true, false, null, expired.plusDays(7)), 2);
        assertTrue(queue.queue(1L, "", false).isEmpty());
        assertEquals(expired, queue.period(8).get("expires_on"));
        assertEquals(true, queue.period(8).get("ended"));
        assertEquals("unavailable", queue.progress(2,1,7).get("status"));
        assertEquals(409, assertThrows(ApiError.class, () -> queue.correctionSpeech(current.get("token").toString())).status());
    }

    @Test
    void startedVersionGetsChangesWhileFirstPlayGetsFullArrangement() {
        publish(7, null, 1, "[{\"building\":\"3号楼\"},{\"building\":\"4号楼\"}]");
        var original = first(1L, "");
        queue.start(1L, original.get("token").toString(), original.get("item_id").toString());
        publish(8, 7L, 1, "[{\"building\":\"3号楼\"}]");
        assertEquals("changes", first(1L, "").get("speech_mode"));
        assertEquals("current_arrangement", first(null, "3号楼").get("speech_mode"));
        assertEquals("normal", first(1L, "4号楼").get("speech_mode"));
    }

    @Test
    void consecutiveCorrectionsShareOneCompletionAndInvalidateThePreviousSelection() {
        publish(7, null, 1, "[{\"building\":\"3号楼\"}]");
        publish(8, 7L, 1, "[{\"building\":\"3号楼\"}]");
        var obsolete = first(1L, "");
        publish(9, 7L, 1, "[{\"building\":\"3号楼\"}]");
        assertEquals(409, assertThrows(ApiError.class, () -> complete(obsolete)).status());
        complete(first(1L, ""));
        assertTrue(queue.queue(1L, "", false).isEmpty());
    }
    @Test
    void partialPlaybackReturnsChangesFirstAndThenCurrentArrangement() {
        publish(7, null, 1, "[{\"building\":\"3号楼\"}]");
        var original = first(1L, "");
        queue.start(1, original.get("token").toString(), original.get("item_id").toString());
        publish(8, 7L, 1, "[{\"building\":\"3号楼\"}]");
        var correction = first(1L, "");
        assertEquals("changes", correction.get("speech_mode"));
        assertEquals("", correction.get("version_receipt_key"));
        complete(correction);
        var resume = first(1L, "");
        assertEquals("arrangement_resume", resume.get("kind"));
        assertEquals("current_arrangement", resume.get("speech_mode"));
        complete(resume);
        assertTrue(queue.queue(1L, "", false).isEmpty());
    }

    @Test
    void repeatListenersOnlyHearActiveRowsFromChangesTheyHaveNotCompleted() {
        publish(7, null, 1, "[{\"building\":\"3号楼\"}]");
        complete(first(1L, ""));
        publish(8, 7L, 1, "[{\"building\":\"3号楼\"}]");
        complete(first(1L, ""));
        publish(9, 7L, 1, "[{\"building\":\"3号楼\"}]");
        var material = Map.of("notice_id", 7, "paragraph", 1, "text", "带身份证");
        var entrance = Map.of("notice_id", 8, "paragraph", 1, "text", "北门");
        var time = Map.of("notice_id", 9, "paragraph", 1, "text", "10点开始");
        when(notices.listeningGuide(eq(7L), anyMap(), eq(java.util.Set.of(8L, 9L)))).thenReturn(Map.of("data",
            Map.of("rows", List.of(Map.of("display_value", "带身份证。保持通道畅通。", "playback_value", "带身份证", "citation", material),
                Map.of("display_value", "北门", "citation", entrance),
                Map.of("display_value", "10点开始", "citation", time)))));
        var reminder = first(1L, "");
        var repeat = queue.correctionSpeech(reminder.get("token").toString());
        assertTrue(repeat.get("speech_text").toString().contains("10点开始"));
        assertFalse(repeat.get("speech_text").toString().contains("北门"));
        assertFalse(repeat.get("speech_text").toString().contains("身份证"));
        var firstTime = queue.correctionSpeech(first(null, "3号楼").get("token").toString());
        assertTrue(firstTime.get("speech_text").toString().contains("北门"));
        assertTrue(firstTime.get("speech_text").toString().contains("身份证"));
        assertFalse(firstTime.get("speech_text").toString().contains("保持通道畅通"));
        assertEquals(2, firstTime.get("speech_text").toString().split("3号楼", -1).length);
    }
    @Test
    void exactApprovedAttemptGetsScopedRecallWithTheSupportingParagraph() {
        publish(7, null, 1, "[]");
        db.update("update community_notice_versions set body=? where notice_id=7",
            "核证测试。\n最晚请在上午10:30到场登记。");
        String prior = "a".repeat(32);
        String replacement = "b".repeat(32);
        when(voice.confirmedBriefPlayback(7L, "played")).thenReturn(new SpeechEvidence.BriefPlayback(1L, prior, true));
        var guest = queue.startBrief(null, 7, "3号楼", "played");
        queue.startBrief(1L, 7, "3号楼", "played");
        assertFalse(guest.containsKey("item"));
        db.update("insert into community_senior_briefs(notice_id,version,status,attempt) values(7,1,'approved',?)", replacement);
        db.update("""
            insert into community_brief_corrections(notice_id,version,prior_attempt,replacement_attempt,
              what_was_wrong,current_instruction,source_paragraph,created_at,staff_id)
            values (7,1,?,?,'此前误播11点。','最晚请在上午10:30到场登记。',2,?,2)
            """, prior, replacement, Instant.now().toString());
        var recall = first(1L, "");
        assertEquals("brief_recall", recall.get("speech_mode"));
        var proof = queue.correctionSpeech(recall.get("token").toString());
        assertTrue(proof.get("speech_text").toString().contains("此前误播11点。最晚请在上午10:30"));
        assertEquals(2, ((Map<?,?>) ((List<?>) proof.get("citations")).getFirst()).get("paragraph"));
        var starts = java.util.Set.of(guest.get("playback_key").toString(), guest.get("version_playback_key").toString());
        assertEquals("brief_recall", queue.queue(null, "3号楼", false, java.util.Set.of(), starts, false)
            .getFirst().get("speech_mode"));
        assertEquals("normal", queue.queue(null, "4号楼", false, java.util.Set.of(), starts, false)
            .getFirst().get("speech_mode"));
        complete(recall);
        assertEquals("normal", first(1L, "").get("speech_mode"));
    }

    @Test
    void aWithdrawnCorrectionReplaysOnlyTheApplicableRestoredField() {
        publish(7, null, 1, "[{\"building\":\"3号楼\",\"field\":\"place\"}]");
        publish(8, 7L, 1, "[{\"building\":\"3号楼\",\"field\":\"place\"}]");
        complete(first(1L, ""));
        db.update("update community_notices set withdrawn=true where id=8");
        var entrance = Map.of("notice_id", 7, "paragraph", 1, "text", "东门");
        var materials = Map.of("notice_id", 7, "paragraph", 2, "text", "带身份证");
        when(notices.listeningGuide(eq(7L), anyMap(), eq(java.util.Set.of()))).thenReturn(Map.of("data",
            Map.of("rows", List.of(Map.of("field", "place", "display_value", "东门", "citation", entrance),
                Map.of("field", "materials", "display_value", "带身份证", "citation", materials)))));
        var restored = first(1L, "");
        assertEquals("changes", restored.get("speech_mode"));
        var spoken = queue.correctionSpeech(restored.get("token").toString()).get("speech_text").toString();
        assertTrue(spoken.contains("东门"));
        assertFalse(spoken.contains("身份证"));
        complete(restored);
        assertTrue(queue.queue(1L, "", false).isEmpty());
    }
    @Test
    void aCompletedOldVersionDoesNotHideAnInterruptedNewVersion() {
        String buildings = "[{\"building\":\"3号楼\"}]";
        publish(7, null, 1, buildings);
        complete(first(1L, ""));
        publish(7, null, 2, buildings);
        var v2 = first(1L, "");
        queue.start(1, v2.get("token").toString(), v2.get("item_id").toString());
        publish(7, null, 3, buildings);
        var v3 = first(1L, "");
        assertEquals("changes", v3.get("speech_mode"));
        assertEquals("", v3.get("version_receipt_key"));
        complete(v3);
        assertEquals("unheard", queue.progress(2, 1, 7).get("status"));
        complete(first(1L, ""));
        assertEquals("heard", queue.progress(2, 1, 7).get("status"));
    }

    @Test
    void completionInAnotherBuildingDoesNotFinishAPartialPlayback() {
        publish(7, null, 1, "[]");
        var third = first(1L, "3号楼");
        queue.start(1, third.get("token").toString(), third.get("item_id").toString());
        publish(8, 7L, 1, "[{\"building\":\"3号楼\"}]");
        complete(first(1L, "4号楼"));
        var correction = first(1L, "3号楼");
        assertEquals("", correction.get("version_receipt_key"));
        complete(correction);
        assertEquals("arrangement_resume", first(1L, "3号楼").get("kind"));
        assertTrue(queue.queue(1L, "4号楼", false).isEmpty());
    }

    @Test
    void aRevisedOriginalOnlyReadsChangedStructuredFieldsForPreviousListeners() {
        publish(7, null, 1, """
            [{"building":"3号楼","field":"time","value":"10点","paragraph":1},
             {"building":"3号楼","field":"place","value":"东门","paragraph":2},
             {"building":"3号楼","field":"materials","value":"身份证","paragraph":3}]
            """);
        db.update("update community_notice_versions set body=? where notice_id=7", "10点。\n东门。\n身份证。");
        complete(first(1L, ""));
        publish(7, null, 2, "[{\"building\":\"3号楼\"}]");
        var time = Map.of("notice_id", 7, "paragraph", 1, "text", "10点。");
        var place = Map.of("notice_id", 7, "paragraph", 2, "text", "北门。");
        var material = Map.of("notice_id", 7, "paragraph", 3, "text", "身份证。");
        when(notices.listeningGuide(eq(7L), anyMap(), eq(java.util.Set.of()))).thenReturn(Map.of("data",
            Map.of("rows", List.of(rule("time", "10点", time), rule("place", "北门", place),
                rule("materials", "身份证", material)))));
        var updated = first(1L, "");
        String speech = queue.correctionSpeech(updated.get("token").toString()).get("speech_text").toString();
        assertTrue(speech.contains("北门"));
        assertFalse(speech.contains("东门") || speech.contains("身份证") || speech.contains("10点"));
    }

    @Test
    void restoringAnEntranceStillSpeaksItWhenItMatchesTheHistoricalBaseVersion() {
        String scope = """
            [{"building":"3号楼","field":"place","value":"东门","paragraph":1}]
            """;
        publish(7, null, 1, scope);
        db.update("update community_notice_versions set body='东门。' where notice_id=7 and version=1");
        complete(first(1L, ""));
        publish(7, null, 2, scope);
        publish(8, 7L, 1, "[{\"building\":\"3号楼\",\"field\":\"place\"}]");
        db.update("update community_notice_versions set parent_version=2 where notice_id=8");
        complete(first(1L, ""));
        db.update("update community_notices set withdrawn=true where id=8");
        var entrance = Map.of("notice_id", 7, "paragraph", 1, "text", "东门。");
        when(notices.listeningGuide(eq(7L), anyMap(), eq(java.util.Set.of()))).thenReturn(Map.of("data",
            Map.of("rows", List.of(rule("place", "东门", entrance)))));
        var restoration = first(1L, "");
        assertEquals("correction_restored", restoration.get("kind"));
        assertTrue(queue.correctionSpeech(restoration.get("token").toString()).get("speech_text").toString().contains("东门"));
    }
    private static Map<String,Object> rule(String field, String value, Map<String,?> citation) {
        return Map.of("field", field, "value", value, "display_value", value, "effective_from", "", "citation", citation);
    }
    private Map<String,Object> first(Long user, String building) {
        return queue.queue(user, building, false).getFirst();
    }

    private void complete(Map<String,Object> item) {
        queue.complete(1, (String) item.get("token"), (String) item.get("item_id"));
    }

    private void publish(long id, Long parent, int version, String rules) {
        var params = new ArrayList<Object>();
        if (version == 1) {
            db.update("""
                insert into community_notices(id,owner_id,revision,draft_version,published_version,withdrawn,parent_notice_id)
                values(?,1,1,1,1,false,?)
                """, id, parent);
        } else {
            db.update("update community_notices set draft_version=?,published_version=? where id=?", version, version, id);
        }
        db.update("""
            insert into community_notice_versions(notice_id,version,title,category,body,summary,explanation,rules,parent_version,published_at)
            values(?,?,'测试通知','便民','通知测试','','',?,?,?)
            """, id, version, rules, parent == null ? null : 1, Instant.now().minusSeconds(1).toString());
    }
}







