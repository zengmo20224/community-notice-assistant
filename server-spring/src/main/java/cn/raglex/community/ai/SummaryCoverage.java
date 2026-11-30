package cn.raglex.community.ai;

import java.util.Map;
import java.util.List;
import java.util.LinkedHashSet;
import java.util.regex.Pattern;
import static cn.raglex.community.ai.Evidence.*;

final class SummaryCoverage {
    private static final Map<String,Pattern> MARKERS=Map.of(
        "time",Pattern.compile("[0-9]{1,2}月[0-9]{1,2}[日号]|[0-9]{4}-[0-9]{1,2}-[0-9]{1,2}|办理时间|活动时间|体检时间|报名时间|时间[为是：:]|办理日期|最晚|最迟|截止|(?:上午|下午|中午|晚上)[0-9一二三四五六七八九十]|(?:于|定于|安排在|截至).{0,12}[0-9]{1,2}月[0-9]{1,2}[日号]"),
        "place",QuestionLanguage.Intent.PLACE.evidence,
        "audience",Pattern.compile("面向|面向对象|参加对象|适用对象|受理对象|年满|周岁|本人(?:参加|到场|办理)|仅限.{0,20}(?:居民|住户|长者|老年人)|(?:居民|住户|长者|老年人).{0,8}(?:均可|方可|可参加|可办理)"),
        "materials",Pattern.compile("携带|补领|须用原件|复印件不能|随身.{0,5}带|材料[为是：:]|带上|备齐|无需.{0,8}(?:带|材料)|不用.{0,8}(?:带|材料)|须带|准备.{0,30}(?:原件|复印件|凭证|资料|证件)"));

    private static final Pattern SUPPLEMENT=Pattern.compile("最晚|最迟|截止|逾期|必须|须由|须在|不能|不得|仅限|除外|补领|补办|遗失|本人参加|复印件|不便|改为|变更");
    static boolean supplement(String text){return SUPPLEMENT.matcher(text).find();}

    private SummaryCoverage() {}

    static List<BriefEvidence.Sentence> supporting(Map<String,Object> source,String field) {
        var typedRules = new java.util.HashMap<Long,List<String>>();
        for (var rule : maps(source.get("rules"))) {
            if (field.equals(rule.get("field")) && !string(rule,"value").isBlank())
                typedRules.computeIfAbsent(number(rule,"paragraph"),k -> new java.util.ArrayList<>()).add(string(rule,"value"));
        }
        return BriefEvidence.sentences(source).stream()
            .filter(sentence -> MARKERS.get(field).matcher(sentence.quote()).find() || typedRules.getOrDefault(sentence.paragraph(),List.of()).stream().anyMatch(sentence.quote()::contains))
            .toList();
    }

}
