package cn.raglex.community.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class EvidenceTest {
    private final ObjectMapper json = new ObjectMapper();
    private final List<Map<String,Object>> sources = List.of(Map.of("id", 1, "version", 2, "title", "体检",
        "paragraphs", List.of(Map.of("number", 1, "text", "请带身份证原件。")), "rules", List.of()));

    @Test void acceptsExactQuotesAndRejectsWrongVersion() throws Exception {
        var citation = json.readTree("""
          [{"notice_id":1,"version":2,"paragraph":1,"text":"身份证原件"}]
          """);
        assertEquals("体检", Evidence.citations(citation, sources).get(0).get("title"));
        assertThrows(IllegalArgumentException.class, () -> Evidence.citations(json.readTree("""
          [{"notice_id":1,"version":1,"paragraph":1,"text":"身份证原件"}]
          """), sources));
    }

    @Test void cannotOmitRestrictionOrTurnItIntoPermission() throws Exception {
        var notice = Map.<String,Object>of("id", 1, "version", 2, "title", "体检",
            "paragraphs", List.of(Map.of("number", 1, "text", "不得代办。请于上午9:00到场。")));
        assertThrows(IllegalArgumentException.class, () -> BriefEvidence.verify(json.readTree("""
           [{"paragraph":1,"quote":"不得代办。","text":"可以代办。"}]
           """), notice, false));
        assertThrows(IllegalArgumentException.class, () -> BriefEvidence.verify(json.readTree("""
           [{"paragraph":1,"quote":"不得代办。","text":"不能代办。"}]
           """), notice, false));
    }

    @Test void realHealthNoticeKeepsDeadlineLocationAndMaterialsInSeniorWording() throws Exception {
        var source=java.nio.file.Path.of("..","docs","联调材料","长篇体检实测","正式通稿.txt");
        var body=java.nio.file.Files.readString(source).replaceFirst("^\uFEFF","");
        var paragraphs=new java.util.ArrayList<Map<String,Object>>();
        for(String line:body.split("\\R")) {
            if(!line.isBlank()) paragraphs.add(Map.of("number",paragraphs.size()+1,"text",line.strip()));
        }
        var document=Map.<String,Object>of("id",6,"version",2,"title","长者体检通知","paragraphs",paragraphs);
        var selected=json.createArrayNode();
        for(var sentence:BriefEvidence.sentences(document)) {
            if(!sentence.required()) continue;
            selected.addObject().put("paragraph",sentence.paragraph()).put("quote",sentence.quote())
                .put("text",BriefEvidence.spoken(sentence.quote()));
        }
        var points=BriefEvidence.verify(selected,document,false);
        assertTrue(Evidence.string(points.get(0),"text").startsWith("最晚请在上午10点半到场登记"));
        String spoken=points.stream().map(point -> Evidence.string(point,"text")).collect(java.util.stream.Collectors.joining("\n"));
        for(String detail:List.of("2026年12月8日","青禾里社区服务中心一楼大厅","东门","入口左手边",
            "本人身份证原件","体检登记表丢了","现场登记台免费补领","体检得本人参加")) {
            assertTrue(spoken.contains(detail),() -> "Missing "+detail);
        }
        for(String routine:List.of("相互转告","协助转告","感谢","同步张贴","工作人员")) {
            assertFalse(spoken.contains(routine),() -> "Unexpected "+routine);
        }
    }
    @Test void nonHealthNoticeKeepsServiceChangesAndSafetyActionsWithoutNumericMarkers() throws Exception {
        var notice=Map.<String,Object>of("id", 1, "version", 2, "title", "社区通知",
            "paragraphs", List.of(Map.of("number", 1, "text", "公共服务窗口迁至便民大厅。停车场封闭。居民请绕行。请联系值班人员。")));
        assertTrue(BriefEvidence.sentences(notice).stream().allMatch(BriefEvidence.Sentence::required));
        assertThrows(IllegalArgumentException.class, () -> BriefEvidence.verifySources(json.readTree("""
            [{"paragraph":1,"quote":"公共服务窗口迁至便民大厅。","text":"服务窗口搬到便民大厅。"}]
            """),notice));
        assertEquals("请到便民大厅咨询。", BriefEvidence.spoken("请前往便民大厅咨询。"));
        assertEquals("服务窗口搬到便民大厅。", BriefEvidence.spoken("服务窗口迁至便民大厅。"));
        assertEquals("请提前把手续办好。", BriefEvidence.spoken("请提前办理手续。"));
    }
    @Test void longNoticeDraftIncludesEveryRequiredSentence() throws Exception {
        String body=java.util.stream.IntStream.rangeClosed(1,15)
            .mapToObj(i -> i+"栋居民请到便民大厅办理。")
            .collect(java.util.stream.Collectors.joining());
        var doc=Map.<String,Object>of("id",1,"version",2,"title","办事通知",
            "paragraphs",List.of(Map.of("number",1,"text",body)));
        var draft=SeniorBriefs.completeSourceDraft(doc);
        assertEquals(15,draft.size());
        assertTrue(draft.stream().allMatch(p -> "source_fallback".equals(p.get("review_status"))));
        var raw=json.valueToTree(draft.stream().map(p -> Map.of("paragraph",1,"quote",p.get("quote"),"text",p.get("text"))).toList());
        assertEquals(15,BriefEvidence.verifySources(raw,doc).size());
        ((com.fasterxml.jackson.databind.node.ArrayNode)raw).remove(14);
        assertThrows(IllegalArgumentException.class,() -> BriefEvidence.verifySources(raw,doc));
    }
    @Test void spokenPreservesNegationAndFormalTitles() {
        assertEquals("不用带身份证。",BriefEvidence.spoken("无须携带身份证。"));
        assertEquals("不用带身份证。",BriefEvidence.spoken("不须携带身份证。"));
        assertEquals("不用带身份证。",BriefEvidence.spoken("不必携带身份证。"));
        String official="请携带《须携带身份证。业务指南》，或查看“遗失登记表”说明。";
        assertEquals(official,BriefEvidence.spoken(official));
        assertFalse(BriefEvidence.safeRewrite(official,"请携带《必须带身份证。业务指南》，或查看“遗失登记表”说明。"));
    }
}
