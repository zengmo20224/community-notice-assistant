package cn.raglex.community.help;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import cn.raglex.community.contacts.ResidentContacts;
import cn.raglex.community.shared.ApiError;
import cn.raglex.community.shared.PublicSources;
import java.util.Map;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

class ResidentHelpTest {
    @Test
    void aRuleReplyIsPrivateUntilASeparateClarificationIsPublished() {
        try (var data = new SingleConnectionDataSource("jdbc:sqlite::memory:", "", "", true)) {
            new ResourceDatabasePopulator(new ClassPathResource("db/schema.sql"),
                new ClassPathResource("db/help-schema.sql")).execute(data);
            var db = new JdbcTemplate(data);
            var sources = mock(PublicSources.class);
            String context = "体检登记表遗失可在登记台补领。";
            var notice = Map.<String, Object>of("id",7,"title","社区体检","version",1,
                "sources_signature","fixture","paragraphs",List.of(Map.of("number",1,"text",context)));
            when(sources.notice(7)).thenReturn(notice);
            when(sources.documents(7)).thenReturn(List.of(notice));
            db.update("insert into users(id,username,email,password_hash,role,is_active,created_at) values(10,'staff','a@b','x','admin',1,'now')");
            db.update("insert into community_notices(id,owner_id,revision,draft_version,published_version,withdrawn) values(7,10,1,1,1,0)");
            db.update("""
                insert into community_notice_versions(notice_id,version,title,category,body,summary,explanation,rules,published_at)
                values(7,1,'社区体检','健康',?,'','','[]','2026-11-24')
                """, context);
            var clarifications = new cn.raglex.community.clarify.Clarifications(db, sources,
                new com.fasterxml.jackson.databind.ObjectMapper(), 8);
            var help = new ResidentHelp(db, sources, mock(ResidentContacts.class));
            var groups = new NoticeRuleGroups(db, sources, clarifications);
            String first = UUID.randomUUID().toString();
            String second = UUID.randomUUID().toString();
            String privateId = UUID.randomUUID().toString();
            String question = "家属能代领体检登记表吗？";
            String alias = "体检登记表丢了，可以让女儿替我补领吗？";
            String canonical = "体检登记表能由家属代领或补领吗？";
            help.submit(1, 7, new ResidentHelp.Submission(first, "staff", question, false, null, "notice_rule"));
            help.submit(2, 7, new ResidentHelp.Submission(second, "staff", alias, false, null, "notice_rule"));
            help.submit(3, 7, new ResidentHelp.Submission(privateId, "staff", "我报名成功了吗？", false, null));
            assertEquals(409, assertThrows(ApiError.class, () ->
                groups.create(10, List.of(first, privateId), canonical)).status());
            var group = groups.create(10, List.of(first, second), canonical);
            var id = (String) group.get("id");
            assertEquals("pending", group.get("state"));
            assertEquals(404, assertThrows(ApiError.class, () -> groups.reply(11, id, "请稍候")).status());
            assertEquals(409, assertThrows(ApiError.class, () -> groups.clarification(10, id)).status());
            String body = "符合条件的家属可到现场登记台代领或补领。";
            groups.reply(10, id, body);
            assertEquals(body, help.inbox(1).getFirst().get("reply"));
            assertEquals(body, help.inbox(2).getFirst().get("reply"));
            assertEquals(alias, help.inbox(2).getFirst().get("question"));
            assertNull(help.inbox(3).getFirst().get("reply"));
            assertNull(clarifications.match(7, Map.of(), question));
            var request = groups.clarification(10, id);
            long clarification = ((Number) request.get("id")).longValue();
            var draft = clarifications.draft(clarification, Map.of("expected_revision",request.get("revision"),
                "title","体检登记表补充说明","standard_question",canonical,"answer",body,"citations",
                List.of(Map.of("notice_id",7,"version",1,"paragraph",1,"text",context))));
            assertNull(clarifications.match(7, Map.of(), alias));
            var published = clarifications.publish(clarification, 10, Map.of("expected_revision",draft.get("revision")));
            assertEquals(body, clarifications.match(7, Map.of(), alias).get("answer"));
            assertEquals(published.get("href"), clarifications.published(7, clarification).get("href"));
            clarifications.withdraw(clarification, Map.of("expected_revision",published.get("revision")));
            assertNull(clarifications.match(7, Map.of(), alias));
        }
    }
    @Test
    void checksOnlyTheResidentsRegistrationAndKeepsResultPrivate() {
        try (var data = new SingleConnectionDataSource("jdbc:sqlite::memory:", "", "", true)) {
            new ResourceDatabasePopulator(new ClassPathResource("db/help-schema.sql")).execute(data);
            var db = new JdbcTemplate(data);
            var sources = mock(PublicSources.class);
            for (long notice : new long[]{7, 8, 9}) {
                when(sources.notice(notice)).thenReturn(Map.of("title", "体检", "version", 1, "sources_signature", "fixture"));
            }
            db.update("insert into community_exam_events(notice_id) values (7),(8)");
            db.update("""
                insert into community_exam_registrations(notice_id,resident_id,registered_at)
                values (7,2,'fixture'),(8,1,'fixture')
                """);
            var contacts = mock(ResidentContacts.class);
            when(contacts.primary(1)).thenReturn(new ResidentContacts.Contact(2, "家属"));
            var help = new ResidentHelp(db, sources, contacts);
            when(contacts.phone(1)).thenReturn("");
            assertEquals(true, help.options(1, 7).get("examRegistrationAvailable"));
            assertEquals(false, help.options(1, 9).get("examRegistrationAvailable"));
            String id = "86ab2a11-07eb-4cbe-91ab-5dde722c11af";
            String missing = "ea54ccc3-a9df-4c5b-8115-db8080e13144";
            assertEquals(400, assertThrows(ApiError.class, () -> help.submit(1, 9,
                new ResidentHelp.Submission(id, "staff", "", false, null, "exam_registration"))).status());
            assertEquals(400, assertThrows(ApiError.class, () -> help.submit(1, 8,
                new ResidentHelp.Submission(id, "family", "", false, 2L, "exam_registration"))).status());
            help.submit(1, 8, new ResidentHelp.Submission(id, "staff", "我报名成功了吗？", false, null));
            assertEquals(409, assertThrows(ApiError.class, () -> help.verifyRegistration(3, id)).status());
            help.claim(3, id);
            assertEquals("exam_registration", help.staff(3).get(0).get("purpose"));
            assertNull(help.staff(4).get(0).get("purpose"));
            assertEquals(409, assertThrows(ApiError.class, () -> help.verifyRegistration(4, id)).status());
            assertEquals(409, assertThrows(ApiError.class, () -> help.replyRegistration(3, id, null)).status());
            assertEquals(409, assertThrows(ApiError.class, () -> help.reply(3, id, "报名成功")).status());
            var found = help.verifyRegistration(3, id);
            assertEquals("registered", found.get("status"));
            String foundVersion = (String) found.get("verification_id");
            assertNull(help.inbox(1).get(0).get("reply"));
            assertEquals(409, assertThrows(ApiError.class, () -> help.replyRegistration(4, id, foundVersion)).status());
            assertEquals(409, assertThrows(ApiError.class, () -> help.replyRegistration(3, id, null)).status());
            help.replyRegistration(3, id, foundVersion);
            assertTrue(help.inbox(2).isEmpty());
            assertEquals(404, assertThrows(ApiError.class, () -> help.speechText(2, id)).status());
            assertEquals(404, assertThrows(ApiError.class, () -> help.heard(2, id)).status());
            assertTrue(help.speechText(1, id).contains("本次体检报名记录"));
            help.read(1, id);
            assertNull(help.inbox(1).get(0).get("heard_at"));
            help.heard(1, id);
            assertNotNull(help.inbox(1).get(0).get("heard_at"));

            help.submit(1, 7, new ResidentHelp.Submission(missing, "staff", "", false, null, "exam_registration"));
            help.claim(3, missing);
            var firstCheck = help.verifyRegistration(3, missing);
            assertEquals("no_record", firstCheck.get("status"));
            String staleVersion = (String) firstCheck.get("verification_id");
            db.update("insert into community_exam_registrations values (7,1,'later')");
            assertEquals(409, assertThrows(ApiError.class, () -> help.replyRegistration(3, missing, staleVersion)).status());
            var secondCheck = help.verifyRegistration(3, missing);
            assertEquals("registered", secondCheck.get("status"));
            assertNotEquals(staleVersion, secondCheck.get("verification_id"));
            assertEquals(409, assertThrows(ApiError.class, () -> help.replyRegistration(3, missing, staleVersion)).status());
            assertNull(help.inbox(1).stream().filter(row -> missing.equals(row.get("id"))).findFirst().orElseThrow().get("reply"));
            db.update("delete from community_exam_registrations where notice_id=7 and resident_id=1");
            var thirdCheck = help.verifyRegistration(3, missing);
            assertEquals("no_record", thirdCheck.get("status"));
            assertEquals(409, assertThrows(ApiError.class, () -> help.replyRegistration(3, missing, staleVersion)).status());
            help.replyRegistration(3, missing, (String) thirdCheck.get("verification_id"));
            var reply = (String) help.inbox(1).get(0).get("reply");
            assertTrue(reply.contains("进一步核实"));
            assertFalse(reply.contains("报名失败"));
        }
    }

    @Test
    void oldUnreadStaffReplyRemainsVisibleAboveNewerHelpRequests() {
        try (var data = new SingleConnectionDataSource("jdbc:sqlite::memory:", "", "", true)) {
            new ResourceDatabasePopulator(new ClassPathResource("db/help-schema.sql")).execute(data);
            var db = new JdbcTemplate(data);
            var sources = mock(PublicSources.class);
            when(sources.notice(7)).thenReturn(Map.of("title", "社区报名", "version", 1, "sources_signature", "fixture"));
            var help = new ResidentHelp(db, sources, mock(ResidentContacts.class));
            String id = java.util.UUID.randomUUID().toString();
            help.submit(1, 7, new ResidentHelp.Submission(id, "staff", "", false, null));
            db.update("update community_help set created_at='2020-01-01' where id=?", id);
            for (int i = 0; i < 100; i++) {
                help.submit(1, 7, new ResidentHelp.Submission(java.util.UUID.randomUUID().toString(),
                    "staff", "", false, null));
            }
            assertTrue(help.inbox(1).stream().noneMatch(row -> id.equals(row.get("id"))));
            help.claim(3, id);
            help.reply(3, id, "请到服务站。");
            assertEquals(1, help.unreadStaff(1));
            assertEquals(0, help.unreadStaff(2));
            assertEquals(id, help.inbox(1).get(0).get("id"));
            help.heard(1, id);
            help.heard(1, id);
            assertEquals(0, help.unreadStaff(1));
        }
    }

    @Test
    void separatesRecipientsAndRequiresClaimReplyAndCompletion() {
        try (var data = new SingleConnectionDataSource("jdbc:sqlite::memory:", "", "", true)) {
            new ResourceDatabasePopulator(new ClassPathResource("db/help-schema.sql")).execute(data);
            var db = new JdbcTemplate(data);
            var sources = mock(PublicSources.class);
            when(sources.notice(7)).thenReturn(Map.of("title", "社区报名", "version", 1, "sources_signature", "fixture"));
            var contacts = mock(ResidentContacts.class);
            when(contacts.phone(1)).thenReturn("13800000000");
            var help = new ResidentHelp(db, sources, contacts);
            String id = "86ab2a11-07eb-4cbe-91ab-5dde722c11af";
            var input = new ResidentHelp.Submission(id, "staff", "我报名成功了吗？", false, null);
            help.submit(1, 7, input);
            help.submit(1, 7, input);
            assertEquals(1, help.staff(3).size());
            assertEquals("我报名成功了吗？", help.staff(3).get(0).get("question"));
            assertEquals("pending", help.inbox(1).get(0).get("state"));
            assertNull(help.staff(3).get(0).get("callback_phone"));
            assertTrue(help.inbox(2).isEmpty());
            assertEquals(409, assertThrows(ApiError.class, () -> help.complete(3, id)).status());
            help.claim(3, id);
            assertEquals(409, assertThrows(ApiError.class, () -> help.claim(4, id)).status());
            assertEquals(409, assertThrows(ApiError.class, () -> help.contact(3, id)).status());
            help.reply(3, id, "工作人员可以帮您核实报名结果。");
            help.complete(3, id);
            assertEquals("关于公告：社区报名。你问的是：我报名成功了吗？社区回复：工作人员可以帮您核实报名结果。", help.speechText(1, id));
            assertEquals(404, assertThrows(ApiError.class, () -> help.speechText(2, id)).status());
            assertEquals("completed", help.inbox(1).get(0).get("state"));
            help.read(1, id);
            assertNotNull(help.inbox(1).get(0).get("read_at"));
        }
    }

    @Test
    void familyDeliveryStaysWithConfirmedRecipientAndNeverAppearsInStaffQueue() {
        try (var data = new SingleConnectionDataSource("jdbc:sqlite::memory:", "", "", true)) {
            new ResourceDatabasePopulator(new ClassPathResource("db/help-schema.sql")).execute(data);
            var sources = mock(PublicSources.class);
            when(sources.notice(7)).thenReturn(Map.of("title", "社区报名", "version", 1, "sources_signature", "fixture"));
            var contacts = mock(ResidentContacts.class);
            when(contacts.primary(1)).thenReturn(new ResidentContacts.Contact(2, "家属"));
            var help = new ResidentHelp(new JdbcTemplate(data), sources, contacts);
            String id = "86ab2a11-07eb-4cbe-91ab-5dde722c11af";
            assertEquals(409, assertThrows(ApiError.class, () -> help.submit(1, 7,
                new ResidentHelp.Submission(id, "family", "", false, 9L))).status());
            help.submit(1, 7, new ResidentHelp.Submission(id, "family", "帮我看看", false, 2L));
            assertEquals("sent", help.inbox(1).get(0).get("direction"));
            assertNull(help.inbox(1).get(0).get("read_at"));
            assertEquals("received", help.inbox(2).get(0).get("direction"));
            assertTrue(help.inbox(9).isEmpty());
            assertTrue(help.staff(3).isEmpty());
            assertEquals(409, assertThrows(ApiError.class, () -> help.claim(3, id)).status());
            assertEquals(404, assertThrows(ApiError.class, () -> help.read(9, id)).status());
            help.read(2, id);
            assertNotNull(help.inbox(1).get(0).get("read_at"));

            String staffId = "ea54ccc3-a9df-4c5b-8115-db8080e13144";
            when(contacts.phone(1)).thenReturn("13800000000");
            help.submit(1, 7, new ResidentHelp.Submission(staffId, "staff", "请回电 13800000000", true, null));
            assertNull(help.staff(3).get(0).get("callback_phone"));
            help.claim(3, staffId);
            assertEquals("13800000000", help.staff(3).get(0).get("callback_phone"));
            assertNull(help.staff(4).get(0).get("callback_phone"));
            help.contact(3, staffId);
            help.reply(3, staffId, "请查阅办事材料表。");
            assertTrue(help.speechText(1, staffId).contains("原问题涉及个人信息"));
            assertFalse(help.speechText(1, staffId).contains("13800000000"));
            help.complete(3, staffId);
            assertNull(help.staff(3).get(0).get("callback_phone"));
        }
    }

    @Test
    void reusableTextRejectsPersonalDataAndFaqFollowsCurrentPublicSources() {
        try (var data = new SingleConnectionDataSource("jdbc:sqlite::memory:", "", "", true)) {
            new ResourceDatabasePopulator(new ClassPathResource("db/help-schema.sql")).execute(data);
            var sources = mock(PublicSources.class);
            when(sources.notice(7)).thenReturn(Map.of("version", 1, "sources_signature", "initial"));
            var text = new HelpText(new JdbcTemplate(data), sources);
            assertEquals(400, assertThrows(ApiError.class, () -> text.saveTemplate(3, "电话 13800000000")).status());
            text.saveTemplate(3, "请到现场办理。");
            assertTrue(text.templates(4).isEmpty());
            String id = (String) text.templates(3).get(0).get("id");
            text.deleteTemplate(4, id);
            assertEquals(1, text.templates(3).size());
            assertEquals(409, assertThrows(ApiError.class,
                () -> text.publish(3, 7, 1, "stale", "在哪里报名？", "请到服务站。")).status());
            text.publish(3, 7, 1, "initial", "在哪里报名？", "请到服务站。");
            assertEquals(1, text.faq(7).size());
            when(sources.notice(7)).thenReturn(Map.of("version", 1, "sources_signature", "corrected"));
            assertTrue(text.faq(7).isEmpty());
            when(sources.notice(7)).thenThrow(new ApiError(404, "公告已撤下"));
            assertEquals(404, assertThrows(ApiError.class, () -> text.faq(7)).status());
        }
    }
}


