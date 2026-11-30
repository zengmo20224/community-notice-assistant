package cn.raglex.community.ai;

import java.util.*;
import java.util.regex.Pattern;
import static cn.raglex.community.ai.Evidence.*;

/** Read-only extraction: only known structures, no unknown clauses silently discarded. */
final class RelocationIntroduction {
    private static final String HAN = "[\\p{IsHan}]{2,40}";
    private static final Pattern PRELUDE = Pattern.compile("(?:(为"+HAN+"(?:，"+HAN+")*)[，,])?("+HAN+"(?:工作站|服务中心|办事处))(?:(?:将)?搬迁至新址办公|办公地址搬迁)(?:[，,]现(?:就有关事项公告|将有关事项通知)如下[：:]|。)");
    private static final Pattern LOCATION = Pattern.compile("(?:[1-9][0-9]*[.、]\\s*)?("+HAN+")([0-9]+栋[0-9]+楼)[（(](?:含)?("+HAN+"(?:、"+HAN+")*)(?:；|，)业务(?:包含|包括)[：:]("+HAN+"(?:、"+HAN+")*)[）)]");
    private static final Pattern DATE = Pattern.compile("(?:新址启用时间|启用日期|启用时间)[：:]\\s*([0-9]{4}年[0-9]{1,2}月[0-9]{1,2}日)(?:（周[一二三四五六日]）)?。?");
    private static final Pattern HOURS = Pattern.compile("(?:办公时间[：:]\\s*)?(周[一二三四五六日]至周[一二三四五六日][0-9]{1,2}:[0-9]{2}-[0-9]{1,2}:[0-9]{2}；[0-9]{1,2}:[0-9]{2}-[0-9]{1,2}:[0-9]{2}（法定节假日除外）)。?");
    private static final Pattern PHONE = Pattern.compile("办公电话[：:]\\s*[0-9]{3,4}-[0-9]{7,8}（"+HAN+"）(?:、[0-9]{3,4}-[0-9]{7,8}（"+HAN+"）)*(?:，请(?:知悉|留意))?。?");
    private static final Pattern RESTRICTION = Pattern.compile("仅|只|限|不|暂停|停止|取消|除外|例外|否则|务必|必须|禁止|条件|须|需|若|如果|但|暂|仍|另|紧急|特殊");
    private static final Pattern GREETING = Pattern.compile("(?:亲爱的居民朋友们|各位居民|居民朋友们)[：:]");
    private static final Pattern CLOSING = Pattern.compile("(?:如有不便，敬请谅解，)?感谢您(?:的支持与配合|的理解与支持|的理解与配合)[！。]");
    private RelocationIntroduction() {}

    static List<Map<String,Object>> points(Map<String,Object> doc) {
        if (!string(doc,"title").contains("搬迁")) return List.of();
        var paragraphs=maps(doc.get("paragraphs"));
        if (paragraphs.size()<4 || paragraphs.size()>24) return List.of();
        var addresses=new ArrayList<SpokenRelocation.Desk>();
        Map<String,Object> date=null, hours=null, subject=null;
        String issuer="";
        boolean addressHeading=false, hoursHeading=false, phoneSeen=false;
        for (var part:paragraphs) {
            String line=string(part,"text");
            var prelude=PRELUDE.matcher(line);
            var location=LOCATION.matcher(line);
            var dateMatch=DATE.matcher(line);
            var hoursMatch=HOURS.matcher(line);
            if (prelude.matches() && subject==null && !RESTRICTION.matcher(line).find()) {
                if (prelude.group(1)!=null && !ResidentBriefReading.isPurePreface(prelude.group(1))) return List.of();
                issuer=prelude.group(2);
                subject=point(doc,part,issuer+"搬迁。");
            } else if (line.matches("办公新址[：:]|新办公地址[：:]") && !addressHeading) {
                addressHeading=true;
            } else if (location.matches() && !RESTRICTION.matcher(line).find()) {
                // Keep the exact address and the complete service group, without internal team names.
                addresses.add(new SpokenRelocation.Desk(location.group(1),location.group(2),location.group(4),point(doc,part,line)));
            } else if (dateMatch.matches() && date==null) {
                date=point(doc,part,dateMatch.group(1));
            } else if (line.matches("办公时间[：:]") && !hoursHeading) {
                hoursHeading=true;
            } else if (hoursMatch.matches() && hours==null) {
                hours=point(doc,part,SpokenRelocation.hours(hoursMatch.group(1)));
            } else if (PHONE.matcher(line).matches() && !phoneSeen && !RESTRICTION.matcher(line).find()) {
                phoneSeen=true;
            } else if (GREETING.matcher(line).matches() || CLOSING.matcher(line).matches()) {
                // Non-actionable greeting/closing only.
            } else if (!issuer.isEmpty() && line.equals(issuer)) {
                // Exact matching issuer stamp.
            } else if (part==paragraphs.get(paragraphs.size()-1) && line.matches("[0-9]{4}年[0-9]{1,2}月[0-9]{1,2}日")) {
                // Standalone date stamp, not the labelled effective date.
            } else return List.of();
        }
        if (subject==null || date==null || addresses.size()<2 || addresses.size()>5 || (hoursHeading && hours==null)) return List.of();
        return SpokenRelocation.assemble(issuer,subject,date,addresses,hours);
    }

    static boolean compatibleWithApproved(List<Map<String,Object>> extracted,List<Map<String,Object>> approved) {
        if (extracted.isEmpty()) return false;
        if (approved.stream().anyMatch(point -> !compatiblePoint(point))) return false;
        return extracted.stream().flatMap(point -> maps(point.get("citations")).stream())
            .allMatch(citation -> approved.stream().anyMatch(point -> maps(point.get("citations")).stream().anyMatch(
                source -> number(source,"paragraph")==number(citation,"paragraph") && string(source,"text").equals(string(citation,"text")))));
    }

    private static boolean compatiblePoint(Map<String,Object> point) {
        String status=string(point,"review_status");
        String quote=string(point,"quote"),text=string(point,"text");
        if ("staff_confirmed".equals(status)) return false;
        if ("verified".equals(status)) return BriefEvidence.safeRewrite(quote,text);
        if ("source_fallback".equals(status)) return quote.equals(text);
        return quote.equals(text) || BriefEvidence.spoken(quote).equals(text);
    }

    private static Map<String,Object> point(Map<String,Object> doc,Map<String,Object> part,String text) {
        String quote=string(part,"text");
        return Map.of("quote",quote,"text",text,"review_status","source_fallback",
            "citations",List.of(citation(doc,number(part,"number"),quote)));
    }
}
