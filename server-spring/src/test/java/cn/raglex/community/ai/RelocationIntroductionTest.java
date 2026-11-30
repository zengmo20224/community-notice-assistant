package cn.raglex.community.ai;

import cn.raglex.community.notice.NoticeRules;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RelocationIntroductionTest {
    private static final String BODY = """
        亲爱的居民朋友们：
        为优化群众办事环境，提升政务服务效能，民治街道白石龙社区工作站将搬迁至新址办公，现就有关事项公告如下：
        办公新址：
        1.龙誉花园5栋2楼（含社区居委会、综合协调办、党群中心组、处置组以及社区便民服务站；业务包含：便民政务、综合事务、民政、人民调解、二次装修报备、安全生产管理等）
        2.龙誉花园3栋1楼（社区网格组，业务包含：人口信息登记、出租屋管理等）
        新址启用时间：2026年9月28日（周一）
        办公时间：
        周一至周五9:00-12:00；14:00-18:00（法定节假日除外）
        办公电话：0755-23779843（办公室）、0755-21011345（窗口）、0755-21014565（处置组）、0755-23770670（网格组），请知悉。
        如有不便，敬请谅解，感谢您的支持与配合！
        民治街道白石龙社区工作站
        2026年9月23日
        """;
    static Map<String,Object> doc(String body) {
        return Map.of("id",5,"version",1,"title","社区办公地址搬迁公告","paragraphs",NoticeRules.paragraphs(body));
    }
    @Test void routesResidentsToTheRightPlaceAndRetainsHoursException() {
        var points = RelocationIntroduction.points(doc(BODY));
        assertEquals(4,points.size());
        assertEquals("2026年9月28日起，民治街道白石龙社区工作站搬到龙誉花园。",points.get(0).get("text"));
        assertEquals("办民政、人民调解、二次装修报备、安全生产管理这些事，去5栋2楼。",points.get(1).get("text"));
        assertEquals("办人口信息登记、出租屋管理，去3栋1楼。",points.get(2).get("text"));
        assertEquals("周一到周五，上午9点到中午12点，下午2点到6点。法定节假日除外。",points.get(3).get("text"));
        for(var p: points) assertEquals("source_fallback",p.get("review_status"));
        assertEquals(4L,Evidence.number(Evidence.maps(points.get(1).get("citations")).get(0),"paragraph"));
    }
    @Test void modelVerifiedSynonymsStillAllowSourceIntroductionButStaffCustomWordingWins() {
        var source=doc(BODY);
        var selected=BriefEvidence.sentences(source).stream().map(s -> {
            String text=s.quote();
            if (s.paragraph()==2) text="民治街道白石龙社区工作站要搬到新地方办公了，下面把有关事项告诉大家。";
            if (s.paragraph()==6) text="新地址从2026年9月28日星期一开始办公。";
            return Map.<String,Object>of("text",text,"quote",s.quote(),"review_status",text.equals(s.quote())?"source_fallback":"verified",
                "citations",java.util.List.of(Evidence.citation(source,s.paragraph(),s.full())));
        }).toList();
        var extracted=RelocationIntroduction.points(source);
        assertTrue(RelocationIntroduction.compatibleWithApproved(extracted,selected));
        var custom=new java.util.ArrayList<>(selected);
        int i=java.util.stream.IntStream.range(0,custom.size()).filter(j -> Evidence.string(custom.get(j),"text").contains("下面把")).findFirst().orElseThrow();
        var staff=new java.util.LinkedHashMap<>(custom.get(i));
        staff.put("review_status","staff_confirmed");
        custom.set(i,staff);
        assertFalse(RelocationIntroduction.compatibleWithApproved(extracted,custom));
        custom.remove(i);
        assertFalse(RelocationIntroduction.compatibleWithApproved(extracted,custom));
    }
    @Test void unknownConditionsAndAdditionalRequirementsKeepFullReading() {
        assertTrue(RelocationIntroduction.points(doc(BODY.replace("办公时间：","原址仍可办理紧急业务。\n办公时间："))).isEmpty());
        assertTrue(RelocationIntroduction.points(doc(BODY.replace("人口信息登记、出租屋管理等","人口信息登记、出租屋管理等（仅周一办理）"))).isEmpty());
        assertTrue(RelocationIntroduction.points(doc(BODY.replace("社区网格组","社区网格组（暂不办公）"))).isEmpty());
        assertTrue(RelocationIntroduction.points(doc(BODY.replace("提升政务服务效能","办事前先预约"))).isEmpty());
        assertFalse(RelocationIntroduction.points(doc(BODY.replace("请知悉。","请留意。"))).isEmpty());
    }
    @Test void anotherCommunityFormatIsNotHardcoded() {
        var changed = BODY.replace("白石龙","新城").replace("龙誉花园","幸福花园")
            .replace("亲爱的居民朋友们：\n","")
            .replace("为优化群众办事环境，提升政务服务效能，","")
            .replace("办公新址：","新办公地址：")
            .replaceAll("(?m)^办公电话：.*\\n","");
        assertTrue(RelocationIntroduction.points(doc(changed)).get(0).get("text").toString().contains("幸福花园"));
    }
    @Test void differentSitesKeepBothFullAddresses() {
        var split = BODY.replace("龙誉花园3栋","青禾花园3栋");
        var points = RelocationIntroduction.points(doc(split));
        assertFalse(points.get(0).get("text").toString().contains("搬到龙誉花园"));
        assertTrue(points.get(1).get("text").toString().contains("龙誉花园5栋2楼"));
        assertTrue(points.get(2).get("text").toString().contains("青禾花园3栋1楼"));
    }
}
