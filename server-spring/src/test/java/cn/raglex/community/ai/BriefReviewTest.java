package cn.raglex.community.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class BriefReviewTest {
    private final ObjectMapper json = new ObjectMapper();
    private final DeepSeek model = mock(DeepSeek.class);

    @Test void keepsVerifiedWordingAndUsesExactSourceOnlyForTheUncertainPoint() throws Exception {
        var first = Map.<String,Object>of("quote","请携带身份证原件。","text","请带身份证原件。");
        var second = Map.<String,Object>of("quote","从东门进入。","text","从东门进去。");
        when(model.call(anyString(), any(), eq(false))).thenReturn(new DeepSeek.Result("received",json.readTree("""
            {"checks":[
              {"id":2,"time":"not_applicable","place":"uncertain","materials":"not_applicable","audience":"not_applicable","conditions":"not_applicable"},
              {"id":1,"time":"not_applicable","place":"not_applicable","materials":"consistent","audience":"not_applicable","conditions":"consistent"}]}
            """)));

        var reviewed = new BriefReview(model).check(List.of(first,second));
        assertEquals("verified",reviewed.get(0).get("review_status"));
        assertEquals(first.get("text"),reviewed.get(0).get("text"));
        assertEquals("not_applicable",((Map<?,?>)reviewed.get(0).get("checks")).get("time"));
        assertEquals("source_fallback",reviewed.get(1).get("review_status"));
        assertEquals(second.get("quote"),reviewed.get(1).get("text"));
        assertEquals(second.get("text"),reviewed.get(1).get("proposed_text"));
    }

    @Test void notApplicableCannotHideAnOriginalOrIntroducedFact() throws Exception {
        var omitted = Map.<String,Object>of("quote","从东门进入。","text","从入口进去。");
        var introduced = Map.<String,Object>of("quote","请到场登记。","text","请到场登记，要带工作证明。");
        when(model.call(anyString(), any(), eq(false))).thenReturn(new DeepSeek.Result("received",json.readTree("""
            {"checks":[
              {"id":1,"time":"not_applicable","place":"not_applicable","materials":"not_applicable","audience":"not_applicable","conditions":"consistent"},
              {"id":2,"time":"not_applicable","place":"not_applicable","materials":"not_applicable","audience":"not_applicable","conditions":"consistent"}]}
            """)));

        var reviewed = new BriefReview(model).check(List.of(omitted,introduced));
        assertEquals("source_fallback",reviewed.get(0).get("review_status"));
        assertEquals("source_fallback",reviewed.get(1).get("review_status"));
        assertEquals("uncertain",((Map<?,?>)reviewed.get(0).get("checks")).get("place"));
        assertEquals("uncertain",((Map<?,?>)reviewed.get(1).get("checks")).get("materials"));
    }

    @Test void keepsEquivalentSpokenDeadlineButRejectsChangedDirectionEvenIfModelApproves() throws Exception {
        var time = Map.<String,Object>of("quote","最晚请在上午10:30到场登记。","text","最晚上午10点半要到场登记。");
        var place = Map.<String,Object>of("quote","从东门进入，在入口左侧登记。","text","从东门进去，在入口右边登记。");
        when(model.call(anyString(), any(), eq(false))).thenReturn(new DeepSeek.Result("received",json.readTree("""
            {"checks":[
              {"id":1,"time":"consistent","place":"not_applicable","materials":"not_applicable","audience":"not_applicable","conditions":"consistent"},
              {"id":2,"time":"not_applicable","place":"consistent","materials":"not_applicable","audience":"not_applicable","conditions":"consistent"}]}
            """)));
        var reviewed = new BriefReview(model).check(List.of(time,place));
        assertEquals(time.get("text"),reviewed.get(0).get("text"));
        assertEquals("verified",reviewed.get(0).get("review_status"));
        assertEquals(place.get("quote"),reviewed.get(1).get("text"));
        assertEquals("source_fallback",reviewed.get(1).get("review_status"));
    }

    @Test void reviewerOutageAndInvalidDimensionResultUseExactSource() throws Exception {
        var point = Map.<String,Object>of("quote","请携带身份证原件。","text","请带身份证原件。");
        when(model.call(anyString(), any(), eq(false))).thenReturn(
            new DeepSeek.Result("model_unavailable",null),
            new DeepSeek.Result("received",json.readTree("{\"checks\":[{\"time\":true}]}")));
        var reviewer = new BriefReview(model);
        for (int i = 0; i < 2; i++) {
            var reviewed = reviewer.check(List.of(point)).get(0);
            assertEquals("source_fallback",reviewed.get("review_status"));
            assertEquals(point.get("quote"),reviewed.get("text"));
        }
    }
}
