package cn.raglex.community.ai;

import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ResidentBriefReadingTest {
    @Test void shortensReviewedPhrasesWithoutChangingNamesTimesOrRequirements() {
        var samples = Map.of(
            "体检在2027年9月1日，星期三。最晚上午10点半到场登记。整个时段是上午8点半到11点。",
            "2027年9月1日，星期三，上午8点半到11点体检，最晚上午10点半到场登记。",
            "地点在新港社区服务中心一楼大厅。请从西门进，到入口右侧登记台报到。",
            "到新港社区服务中心一楼大厅，从西门进，到入口右侧登记台报到。",
            "请带上本人身份证原件，还有社区发的体检登记表。身份证复印件不能代替原件。",
            "带本人身份证原件和社区发的体检登记表，身份证复印件不行。",
            "体检登记表要是丢了，可以在现场登记台免费补领。","体检登记表丢了，可在现场登记台免费补领。",
            "这次免费体检，是给新港社区年满70周岁的常住居民参加的。","新港社区的常住居民，满70周岁可以参加免费体检。",
            "行动不便的居民，可以由家属陪同到场。体检必须由居民本人参加。","行动不便可由家属陪同到场，体检必须本人参加。");
        samples.forEach((before,after) -> assertEquals(after, ResidentBriefReading.text(Map.of("text", before))));
        var points = samples.keySet().stream().map(s -> Map.<String,Object>of("text",s)).toList();
        assertTrue(ResidentBriefReading.order(points).get(0).get("text").toString().startsWith("这次免费体检"));
        var withExtraCondition = new java.util.ArrayList<>(points);
        withExtraCondition.add(0, Map.of("text","只有收到预约短信的居民才能参加。"));
        assertEquals(withExtraCondition,ResidentBriefReading.order(withExtraCondition));
    }

    @Test void verifiedInternalOrganizationIntroIsNotResidentInstruction() {
        String routine="各位居民：为方便辖区长者就近参加健康体检，青禾里社区居民委员会已会同社区卫生服务中心完成场地布置和人员安排。";
        var point=Map.<String,Object>of("text",routine,"quote",routine,"review_status","source_fallback");
        assertTrue(BriefEvidence.nonActionableCourtesy(routine));
        assertFalse(ResidentBriefReading.containsResidentInformation(point));
        assertFalse(ResidentBriefReading.containsResidentInformation(Map.of("text","给您带来不便，请多谅解，谢谢您的支持和配合！",
            "quote","如有不便，敬请谅解，感谢您的支持与配合！","review_status","verified")));
        var condition="各位居民：请先报名，青禾里社区居民委员会已会同社区卫生服务中心完成场地布置和人员安排。";
        assertFalse(BriefEvidence.nonActionableCourtesy(condition));
        assertTrue(ResidentBriefReading.containsResidentInformation(Map.of("text",condition,"quote",condition,"review_status","source_fallback")));
        assertTrue(ResidentBriefReading.containsResidentInformation(Map.of("text",routine+"请本人到场。","quote",routine,"review_status","staff_confirmed")));
    }
    @Test void retainsOriginalFallbackAndUnrecognizedConditions() {
        String text = "体检登记表要是丢了，可以在现场登记台免费补领。";
        assertEquals(text, ResidentBriefReading.text(Map.of("text",text,"review_status","source_fallback")));
        for (String qualified : new String[]{text+"限本人办理。", "非本社区居民不得免费补领。", "地点在请从东门进书店。周日不开门。"}) {
            assertEquals(qualified, ResidentBriefReading.text(Map.of("text",qualified)));
        }
    }
    @Test void fallbackFirstListenRetainsSourceEvidenceWhileFormattingClock() {
        String source="活动时间：14:00—16:00；地点：图书室。";
        var citations=java.util.List.of(Map.of("paragraph",1,"text",source));
        var point=Map.<String,Object>of("text",source,"quote",source,"review_status","source_fallback","citations",citations);
        var intro=ResidentBriefReading.firstListenPoint(point);
        assertEquals("活动时间：下午2点到下午4点；地点：图书室。",intro.get("text"));
        assertEquals(source,intro.get("quote"));
        assertEquals(citations,intro.get("citations"));
        assertEquals("source_fallback",intro.get("review_status"));
        assertEquals(source,point.get("text"));
    }
}
