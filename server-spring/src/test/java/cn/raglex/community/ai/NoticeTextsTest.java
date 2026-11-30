package cn.raglex.community.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class NoticeTextsTest {
    @Test void generatesThreeSentencesOnlyFromFourVerifiedElements() throws Exception {
        var json=new ObjectMapper();
        var model=spy(new DeepSeek(json,new MockEnvironment()));
        var source=Map.<String,Object>of("id",6,"version",2,"title","健康体检","paragraphs",List.of(
            Map.of("number",1,"text","上午8点办理。"),
            Map.of("number",2,"text","地点为服务中心。"),
            Map.of("number",3,"text","年满65岁的居民可参加。"),
            Map.of("number",4,"text","请携带身份证原件。")));
        var output=json.readTree("""
            {"time":1,"place":2,"audience":3,"materials":4}
            """);
        doReturn(new DeepSeek.Result("received",output)).when(model).call(anyString(),any(),anyBoolean());
        var summary=model.summary(source);
        assertEquals("generated",summary.get("status"));
        assertEquals(3,summary.get("summary").toString().chars().filter(c -> c=='。').count());
        var mutable=(com.fasterxml.jackson.databind.node.ObjectNode)output;
        mutable.putNull("materials");
        assertEquals("invalid_evidence",model.summary(source).get("status"));
        mutable.put("materials",4);
        mutable.put("place",1);
        assertEquals("invalid_evidence",model.summary(source).get("status"));
    }

    @Test void selectsTheRequestedDateAndDoesNotDeclareUnrecognizedFieldsAbsent() throws Exception {
        var json=new ObjectMapper();
        var model=spy(new DeepSeek(json,new MockEnvironment()));
        var source=Map.<String,Object>of("id",1,"version",1,"paragraphs",List.of(
            Map.of("number",1,"text","11月25日开放登记。"),
            Map.of("number",2,"text","11月19日开放参观。"),
            Map.of("number",3,"text","最晚10:30到场。")));
        doReturn(new DeepSeek.Result("received",json.readTree("{\"time\":1,\"place\":null,\"audience\":null,\"materials\":null}")))
            .when(model).call(anyString(),any(),anyBoolean());
        String text=String.valueOf(model.summary(source).get("summary"));
        assertTrue(text.contains("11月25日") && text.contains("最晚10:30"));
        assertFalse(text.contains("11月19日"));
        assertTrue(text.contains("未自动识别，请核对原文"));
    }

    @Test void rendersRelativeDateButRetainsAbsoluteDateAndLeavesDistantDatesAlone() {
        String tomorrow=LocalDate.now(ZoneOffset.ofHours(8)).plusDays(1).toString();
        String distant="2011年2月3日";
        assertEquals("办理日期 "+tomorrow+"（明天），档案日期 "+distant,
            NoticeTexts.explainRelative("办理日期 "+tomorrow+"，档案日期 "+distant,8));
    }
}
