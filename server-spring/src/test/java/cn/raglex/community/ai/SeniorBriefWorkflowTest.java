package cn.raglex.community.ai;

import cn.raglex.community.shared.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.sqlite.SQLiteDataSource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SeniorBriefWorkflowTest {
    @Test void firstListenSkipsPoliteLinesButKeepsConditionsAndSourceLinks() {
        var byParagraph = java.util.List.of("各位居民朋友：", "为进一步提升服务质量，方便居民办事，现将有关事项通知如下：",
                "为低保家庭办理登记的居民，须先预约。", "办事地点在一楼；线下服务仅限上午。",
                "感谢您的支持与配合！", "如需协助，请拨打社区电话。");
        var points = java.util.stream.IntStream.range(0, byParagraph.size()).mapToObj(i ->
                Map.<String,Object>of("text",byParagraph.get(i), "citations",java.util.List.of(i + 1))).toList();
        assertEquals(java.util.List.of(points.get(2),points.get(3),points.get(5)), SeniorBriefs.introductoryPoints(points));
        assertEquals(6,points.size());
    }

    @Test void introductionKeepsAllCompleteReviewedFacts() {
        var facts=java.util.stream.Stream.of("周日上午登记。","到社区服务中心。","请带身份证原件。",
                "本通知面向本社区居民。","行动不便可以陪同，仍需本人到场。")
            .map(text -> Map.<String,Object>of("text",text)).toList();
        assertEquals(facts,SeniorBriefs.introductoryPoints(facts));
    }

    @Test void mixedPrefaceKeepsTheActualActionAndTheOriginalEvidence() {
        String sentence="为方便居民办事，社区服务中心周六只受理预约。";
        var evidence=Map.<String,Object>of("text",sentence,"quote",sentence,"citations",java.util.List.of(2));
        var resident=SeniorBriefs.introductoryPoints(java.util.List.of(evidence)).get(0);
        assertEquals("社区服务中心周六只受理预约。",resident.get("text"));
        assertEquals(sentence,resident.get("quote"));
        assertEquals(sentence,evidence.get("text"));
        String purposeIsACondition="为方便居民办事而增设的窗口，仅在周六开放。";
        assertEquals(purposeIsACondition, SeniorBriefs.introductoryPoints(java.util.List.of(
                Map.<String,Object>of("text",purposeIsACondition))).get(0).get("text"));
    }

    @Test void sixPublishedNoticeExamplesDoNotRepeatTopicsOrReadInternalLabels() {
        var briefs=new SeniorBriefs(null,null,null,null,null,null,null,null);
        var examples=java.util.List.of(
            new String[]{"【演示】便民卡分批办理通知","3号楼办理时间为2026年11月23日 09:00—11:30，地点为A厅。4号楼办理时间为2026年11月24日 09:00—11:30，地点为B厅。","便民卡分批办理通知。"},
            new String[]{"【演示】便民卡办理地点更正","自2026年11月23日起，3号楼便民卡办理地点由A厅改为C厅，其他安排不变。",""},
            new String[]{"【演示】计划停水通知","2号楼将于2026年11月26日 10:00—12:00暂停供水，请提前储水。",""},
            new String[]{"【演示】社区图书交换活动","社区图书交换活动于2026年11月28日 14:00—16:00在活动室举行。参加者可携带完好的书籍。",""},
            new String[]{"【历史公告联调】白石龙社区办公地址搬迁公告","白石龙社区工作站搬迁。2026年9月28日启用。",""},
            new String[]{"【演示】青禾里社区长者免费体检通知","青禾里社区的常住居民，满65周岁可以参加免费体检。",""});
        for (int i=0;i<examples.size();i++) {
            var row=examples.get(i);
            assertEquals(row[2]+row[1],briefs.introSpeech(Map.of("title",row[0]),
                java.util.List.of(Map.of("text",row[1])),i==4,false));
        }
        String shortBody="明天上午九点暂停供水。";
        assertEquals("3号楼计划停水通知。"+shortBody,briefs.introSpeech(Map.of("title","【演示】3号楼计划停水通知"),
            java.util.List.of(Map.of("text",shortBody)),false,false));
        assertEquals("青禾里社区长者免费体检通知。"+"满65周岁可以参加免费体检。",briefs.introSpeech(
            Map.of("title","【演示】青禾里社区长者免费体检通知"),java.util.List.of(Map.of("text","满65周岁可以参加免费体检。")),false,false));
    }
    @Test void titleOnlyTopicIsNotLostInFirstListen() {
        var briefs=new SeniorBriefs(null,null,null,null,null,null,null,null);
        var body=java.util.List.of(Map.<String,Object>of("text","明天上午九点，请提前做好准备。"));
        assertEquals("停水通知。明天上午九点，请提前做好准备。",
            briefs.introSpeech(Map.of("title","停水通知"),body,false,false));
        assertEquals("明天上午九点停水。",briefs.introSpeech(Map.of("title","停水通知"),
            java.util.List.of(Map.of("text","明天上午九点停水。")),false,false));
    }
    @Test void keepsApprovedPointsAndPlaybackUntilReplacementApproval() throws Exception {
        var sqlite=new SQLiteDataSource();
        sqlite.setUrl("jdbc:sqlite::memory:");
        try(var connection=new SingleConnectionDataSource(sqlite.getConnection(),true)) {
            new ResourceDatabasePopulator(new ClassPathResource("db/schema.sql"),
                new ClassPathResource("db/brief-review-schema.sql")).execute(connection);
            var db=new JdbcTemplate(connection);
            var json=new ObjectMapper();
            var tokens=new Tokens(json);
            var publicSources=new PublicSources(db,json);
            var limits=new Limits();
            var model=mock(DeepSeek.class);
            when(model.leaseSeconds()).thenReturn(120L);
            when(model.call(anyString(),any(),anyBoolean())).thenReturn(new DeepSeek.Result("model_unconfigured",null));
            when(model.summary(anyMap())).thenReturn(Map.of("status","model_unconfigured"));
            var briefs=new SeniorBriefs(db,json,publicSources,tokens,model,limits,
                new TransactionTemplate(new DataSourceTransactionManager(connection)),new NoticeTexts(db,model));
            var speech=new SpeechEvidence(tokens,publicSources,briefs,null);
            db.update("insert into users(id,username,email,password_hash,is_active,role) values(1,'admin','a@b','x',1,'admin')");
            String quote="请携带本人身份证原件。";
            long id=4;
            db.update("insert into community_notices(id,owner_id,revision,draft_version,published_version,withdrawn) values(4,1,2,1,1,0)");
            db.update("insert into community_notice_versions(notice_id,version,title,category,body,summary,explanation,rules,published_at) "
                +"values(4,1,'办理通知','社区服务',?,'','','[]','2026-10-20T00:00:00Z')",quote);
            db.update("insert into community_senior_briefs(notice_id,version,status,attempt) values(4,1,'pending',?)","displayedAttempt01234567890123");
            var texts=new NoticeTexts(db,model);
            when(model.summary(anyMap())).thenReturn(Map.of("status","generated","summary","适用对象：居民。"));
            assertEquals("generated",texts.backfill(publicSources.notice(id)).get("status"));
            assertEquals("already_present",texts.backfill(publicSources.notice(id)).get("status"));
            assertEquals("适用对象：居民。",publicSources.notice(id).get("summary"));
            assertEquals(1L,Evidence.number(publicSources.notice(id),"version"));
            assertEquals(quote,publicSources.notice(id).get("body"));
            assertEquals(2,db.queryForObject("select revision from community_notices where id=4",Integer.class));
            assertEquals("pending",briefs.payload(id,false).get("status"));
            briefs.processDue();
            var failed=briefs.payload(id,true);
            assertEquals("model_unconfigured",failed.get("status"));
            var sourceFallback=briefs.payload(id,false);
            assertEquals("source_fallback",sourceFallback.get("speech_mode"));
            assertEquals("source_extract",sourceFallback.get("intro_mode"));
            assertEquals(quote,sourceFallback.get("intro_text"));
            assertEquals(quote,speech.validate(id,(String)sourceFallback.get("intro_token")));
            assertFalse(speech.isApprovedBrief((String)sourceFallback.get("intro_token")));
            assertEquals(quote,speech.validate(id,(String)sourceFallback.get("speech_token")));
            assertFalse(sourceFallback.containsKey("brief_hash"));
            var edit=json.createObjectNode().put("version",1).put("attempt",(String)failed.get("attempt"));
            edit.putArray("points").addObject().put("paragraph",1).put("quote",quote).put("text",quote);
            briefs.edit(id,1,edit);
            var reviewed=briefs.payload(id,true);
            String oldAttempt=(String)reviewed.get("attempt");
            briefs.approve(id,1,json.createObjectNode().put("version",1).put("attempt",oldAttempt).put("verified",true));
            var old=briefs.payload(id,false);
            assertEquals(old.get("intro_text"),reviewed.get("preview_text"),"人工审核时可见核准后的实际首播稿");
            assertFalse(reviewed.containsKey("intro_token"),"草稿预览不签发公开朗读凭据");
            var queue=speech.approvedCurrentBrief(id,1);
            assertEquals(old.get("intro_text"),queue.get("speech_text"));
            assertEquals("approved",queue.get("intro_mode"));
            assertTrue(speech.confirmedBriefPlayback(id,(String)queue.get("speech_token")).intro());
            String oldToken=(String)old.get("speech_token");

            var retry=json.createObjectNode().put("version",1).put("attempt",oldAttempt).put("regenerate",true);
            briefs.retry(id,1,retry);
            assertThrows(ApiError.class,() -> briefs.retry(id,1,retry));
            assertEquals(old.get("points"),briefs.payload(id,false).get("points"));
            assertEquals(quote,speech.validate(id,oldToken));
            assertEquals(1,db.queryForObject("select count(*) from community_senior_brief_approvals",Integer.class));
            briefs.processDue();

            edit.put("attempt",(String)briefs.payload(id,true).get("attempt"));
            ((com.fasterxml.jackson.databind.node.ObjectNode)edit.withArray("points").get(0))
                .put("text","请带本人身份证原件。");
            briefs.edit(id,1,edit);
            var replacement=briefs.payload(id,true);
            String replacementAttempt=(String)replacement.get("attempt");
            var correction=json.createObjectNode().put("version",1).put("attempt",replacementAttempt)
                .put("prior_attempt",oldAttempt).put("what_was_wrong","原播报的材料要求说错了")
                .put("current_instruction","请带本人身份证原件。").put("source_paragraph",1);
            assertThrows(ApiError.class,() -> briefs.correct(id,1,correction));
            briefs.approve(id,1,json.createObjectNode().put("version",1)
                .put("attempt",replacementAttempt).put("verified",true));
            assertThrows(ApiError.class,() -> speech.validate(id,oldToken));
            assertEquals("请带本人身份证原件。",briefs.payload(id,false).get("speech_text"));
            assertEquals(replacementAttempt,briefs.payload(id,false).get("brief_hash"));
            assertEquals(0,db.queryForObject("select count(*) from community_brief_corrections",Integer.class));
            assertThrows(ApiError.class,() -> briefs.correct(id,1,correction.deepCopy().put("source_paragraph",2)));
            assertThrows(ApiError.class,() -> briefs.correct(id,1,correction.deepCopy().put("current_instruction","请带本人身份证复印件。")));
            briefs.correct(id,1,correction);
            assertEquals(oldAttempt,db.queryForObject("select prior_attempt from community_brief_corrections",String.class));
            assertEquals(1,db.queryForObject("select source_paragraph from community_brief_corrections",Integer.class));
            assertThrows(ApiError.class,() -> briefs.correct(id,1,correction));

            String longBody=java.util.stream.IntStream.rangeClosed(1,15)
                .mapToObj(i -> i+"栋居民请到便民大厅办理。")
                .collect(java.util.stream.Collectors.joining());
            db.update("insert into community_notices(id,owner_id,revision,draft_version,published_version,withdrawn) values(6,1,2,1,1,0)");
            db.update("insert into community_notice_versions(notice_id,version,title,category,body,summary,explanation,rules,published_at) "
                +"values(6,1,'大厅服务通知','社区服务',?,'已有摘要','','[]','2026-10-20T00:00:00Z')",longBody);
            db.update("insert into community_senior_briefs(notice_id,version,status,attempt) values(6,1,'pending',?)","01234567890123456789012345678901");
            var generationCalls=new java.util.concurrent.atomic.AtomicInteger();
            var reviewCalls=new java.util.concurrent.atomic.AtomicInteger();
            when(model.call(anyString(),any(),eq(false))).thenAnswer(invocation -> {
                var payload=json.valueToTree(invocation.getArgument(1));
                if (payload.has("candidates")) {
                    generationCalls.incrementAndGet();
                    assertTrue(payload.path("candidates").size()<=6);
                    var out=json.createObjectNode();
                    var generated=out.putArray("points");
                    for (var candidate:payload.path("candidates")) generated.addObject().put("paragraph",candidate.path("paragraph").asInt())
                        .put("quote",candidate.path("quote").asText()).put("text",candidate.path("quote").asText());
                    return new DeepSeek.Result("received",out);
                }
                reviewCalls.incrementAndGet();
                // A missing/truncated model check must not count as verified.
                return new DeepSeek.Result("received",json.createObjectNode().set("checks",json.createArrayNode()));
            });
            briefs.processDue();
            var longDraft=briefs.payload(6,true);
            assertEquals("pending_review",longDraft.get("status"));
            var longPoints=Evidence.maps(longDraft.get("points"));
            assertEquals(15,longPoints.size());
            assertTrue(longPoints.stream().allMatch(p -> "source_fallback".equals(p.get("review_status"))));
            assertEquals(3,generationCalls.get());
            assertEquals(3,reviewCalls.get());
            assertEquals("source_fallback",briefs.payload(6,false).get("speech_mode"));
        }
    }
}
