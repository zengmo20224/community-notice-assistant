package cn.raglex.community.notice;

import java.util.*;
import java.text.Normalizer;
import java.util.regex.Pattern;
import static cn.raglex.community.notice.NoticeRules.*;

public final class ApprovedGuideRules {
    private static final String NUMBER = "[0-9零〇一二两三四五六七八九十百千]+";
    private static final Pattern BUILDING_MENTION = Pattern.compile("(?<![A-Za-z0-9零〇一二两三四五六七八九十百千])("
        + NUMBER + ")\\s*(?:号\\s*楼|栋楼?|幢)");
    private static final Pattern BUILDING_MARKER = Pattern.compile("楼|栋|幢");
    private static final Pattern POSTING_LOCATION = Pattern.compile("在居民楼公告栏(?:同步|统一)?张贴");
    private static final Pattern VENUE_FLOOR = Pattern.compile("(?:服务中心|社区中心|服务站|活动中心)\\s*"
        + NUMBER + "\\s*楼(?=\\s*(?:大厅|大堂|服务台|服务窗口|会议室|走廊))");
    private static final Pattern BUILDING_RANGE = Pattern.compile(NUMBER + "\\s*(?:(?:号(?:\\s*楼)?|栋楼?|幢)\\s*)?"
        + "(?:至|到|[-–—~～、/及和与,，])\\s*" + NUMBER + "\\s*(?:号\\s*楼|栋楼?|幢)");
    private static final Pattern CHINESE_NUMBER = Pattern.compile(
        "(?:[一二三四五六七八九]千)?(?:[一二三四五六七八九]百)?(?:[一二三四五六七八九]?十)?[一二三四五六七八九]?");
    private static final String CHINESE_DIGITS = "零一二三四五六七八九";
    private static final Pattern UNSAFE_SCOPE = Pattern.compile("另行通知|以.{0,16}通知为准|不同楼栋|按楼栋|各自|分别|其他楼栋|其余楼栋|分批|暂停|取消|改期|延期");
    private static final Pattern EXCLUDED_SCOPE = Pattern.compile(
        "除[^。！？；]{0,40}(?:外|之外)|(?:以外|之外|除外|不包括|不包含|不含|不在.{0,8}范围|排除|不适用|不面向|不受理|不得参加|不能参加|不参加)"
            + "|(?:其他|其余|剩余|非本)[^，。！？；]{0,12}(?:楼|栋|幢|居民|住户|长者)");
    private static final Pattern AUDIENCE_SCOPE = Pattern.compile(
        "仅|只(?:限|面向|针对|接受|供|对|办理|安排)|适用(?:于|范围|对象)|面向|办理(?:对象|范围)|服务(?:对象|范围)"
            + "|参加(?:对象|人员)|受理范围|(?:以下|如下|指定)楼栋");
    private static final Map<String, Pattern> EVIDENCE = Map.of(
        "time", Pattern.compile("时间[为是：:]|[0-9]{1,2}[:：][0-9]{2}|[0-9]{1,2}月[0-9]{1,2}日"),
        "place", Pattern.compile("地点[在为是：:]|从[东西南北正侧]门|(?:请|须|可|改)?到[^，。；]{1,35}(?:门|厅|中心|室|台)(?:办理|登记|报到|进入|入内|[。，；]|$)"),
        "materials", Pattern.compile("(?:携带|带上|带好|需带|必带|请带|无须带|免带).{0,36}(?:身份证|户口簿|登记表|复印件|原件|申请表|证明|证件|材料)|(?:登记表|申请表).{0,12}(?:遗失|丢失|补领)"),
        "action", Pattern.compile("(?:面向|适用(?:于|对象)|办理对象|服务对象)[^。！？；]{0,35}年满"),
        "exception", Pattern.compile("须由.{0,10}本人|(?:不便|困难).{0,18}(?:陪同|协助)|仅限|不得.{0,10}代办"));

    private ApprovedGuideRules() {}

    static List<Map<String, Object>> enrich(List<Map<String, Object>> documents, List<Map<String, Object>> approved) {
        return enrich(documents, approved, List.of());
    }

    /** Projects independently approved general clauses onto explicitly requested buildings. */
    public static List<Map<String, Object>> enrich(List<Map<String, Object>> documents, List<Map<String, Object>> approved,
                                             Collection<?> additionalBuildings) {
        if (approved.isEmpty() || reviewRequired(documents)) return documents;
        var base = documents.get(0);
        var audience = noticeAudience(base);
        var known = new TreeSet<>(BUILDING_ORDER);
        known.addAll(orderedBuildings(documents));
        additionalBuildings.stream().map(NoticeRules::buildingName).filter(name -> !name.isEmpty()).forEach(known::add);
        var candidates = verifiedParagraphs(base, approved).stream()
            .map(part -> new Candidate(part, scope((String) part.get("text"))))
            .filter(candidate -> candidate.scope() != null).toList();
        candidates.forEach(candidate -> known.addAll(candidate.scope()));
        var original = rows(base, "rules");
        var rules = new ArrayList<>(original);
        for (var candidate : candidates) {
            var part = candidate.paragraph();
            String text = (String) part.get("text");
            var scope = candidate.scope();
            if (scope.size() > 1 || UNSAFE_SCOPE.matcher(text).find() || EXCLUDED_SCOPE.matcher(text).find()) continue;
            var matches = FIELDS.stream().filter(EVIDENCE::containsKey).filter(field -> EVIDENCE.get(field).matcher(text).find()).toList();
            if (matches.size() != 1) continue;
            String field = matches.get(0);
            for (String building : scope.isEmpty() ? known : scope) {
                if (audience != null && !audience.contains(building)) continue;
                if (original.stream().anyMatch(rule -> building.equals(rule.get("building")) && field.equals(rule.get("field")))) continue;
                rules.add(fields("building", building, "field", field, "value", text, "paragraph", part.get("number"),
                    "effective_from", "", "general_evidence", scope.isEmpty() && audience == null,
                    "playback_value", approvedPlayback(base, part, approved, field)));
            }
        }
        var enriched = new LinkedHashMap<>(base);
        enriched.put("rules", rules);
        var out = new ArrayList<>(documents);
        out.set(0, enriched);
        return List.copyOf(out);
    }

    private record Candidate(Map<String, Object> paragraph, Set<String> scope) {}

    private static Set<String> noticeAudience(Map<String, Object> base) {
        Set<String> audience = null;
        for (var paragraph : rows(base, "paragraphs")) {
            for (String sentence : paragraph.get("text").toString().split("[。！？；]")) {
                if (EXCLUDED_SCOPE.matcher(sentence).find()) return Set.of();
                if (!AUDIENCE_SCOPE.matcher(sentence).find() || !BUILDING_MARKER.matcher(sentence).find()) continue;
                var buildings = scope(sentence);
                if (buildings == null || buildings.size() != 1) return Set.of();
                if (audience != null && !audience.equals(buildings)) return Set.of();
                audience = buildings;
            }
        }
        return audience;
    }

    private static Set<String> scope(String text) {
        String normalized = Normalizer.normalize(text, Normalizer.Form.NFKC);
        var mentions = BUILDING_MENTION.matcher(normalized);
        String remainder = VENUE_FLOOR.matcher(mentions.replaceAll("")).replaceAll("");
        remainder = POSTING_LOCATION.matcher(remainder).replaceAll("");
        if (BUILDING_RANGE.matcher(normalized).find() || BUILDING_MARKER.matcher(remainder).find()) return null;
        Set<String> buildings = new LinkedHashSet<>();
        mentions.reset();
        while (mentions.find()) {
            String number = buildingNumber(mentions.group(1));
            if (number.isEmpty()) return null;
            buildings.add(number + "号楼");
        }
        return buildings;
    }

    private static String buildingNumber(String number) {
        if (number.matches("[0-9]{1,4}")) return number;
        String han = number.replace('两', '二').replace('〇', '零');
        var parts = han.split("零", -1);
        if (Arrays.stream(parts).anyMatch(part -> part.isEmpty() || !CHINESE_NUMBER.matcher(part).matches())) return "";
        String compact = han.replace("零", "");
        if (!CHINESE_NUMBER.matcher(compact).matches()) return "";
        int result = 0;
        int digit = 0;
        int lastUnit = 10000;
        for (char character : compact.toCharArray()) {
            int next = CHINESE_DIGITS.indexOf(character);
            if (next >= 0) {
                digit = next;
                continue;
            }
            int unit = switch (character) { case '千' -> 1000; case '百' -> 100; default -> 10; };
            if (digit == 0 && (unit != 10 || result != 0)) return "";
            result += (digit == 0 ? 1 : digit) * unit;
            digit = 0;
            lastUnit = unit;
        }
        if (digit != 0 && lastUnit > 10 && lastUnit != 10000 && parts.length == 1) return "";
        return Integer.toString(result + digit);
    }

    private static String approvedPlayback(Map<String,Object> base, Map<String,Object> paragraph,
                                           List<Map<String,Object>> approved, String field) {
        var relevant = EVIDENCE.get(field);
        var lines = new LinkedHashSet<String>();
        for (var point : approved) {
            if (!(point.get("quote") instanceof String quote) || !relevant.matcher(quote).find()
                || !(point.get("text") instanceof String text) || text.isBlank()) continue;
            if (rows(point, "citations").stream().anyMatch(citation ->
                Objects.toString(base.get("id"), "").equals(Objects.toString(citation.get("notice_id"), ""))
                && Objects.toString(base.get("version"), "").equals(Objects.toString(citation.get("version"), ""))
                && Objects.equals(citation.get("paragraph"), paragraph.get("number"))
                && Objects.equals(citation.get("text"), paragraph.get("text")))) {
                lines.add(text.replaceFirst("[。！？]+$", ""));
            }
        }
        return String.join("。", lines);
    }
    private static List<Map<String, Object>> verifiedParagraphs(Map<String, Object> base, List<Map<String, Object>> approved) {
        var verifiedNumbers = new HashSet<Integer>();
        for (var point : approved) {
            for (var citation : rows(point, "citations")) {
                if (!Objects.toString(base.get("id"), "").equals(Objects.toString(citation.get("notice_id"), ""))
                    || !Objects.toString(base.get("version"), "").equals(Objects.toString(citation.get("version"), ""))) continue;
                if (citation.get("paragraph") instanceof Number number && point.get("quote") instanceof String quote && !quote.isBlank()
                    && rows(base, "paragraphs").stream().anyMatch(part -> Integer.valueOf(number.intValue()).equals(part.get("number"))
                        && Objects.equals(citation.get("text"), part.get("text")) && part.get("text").toString().contains(quote))) {
                    verifiedNumbers.add(number.intValue());
                }
            }
        }
        return rows(base, "paragraphs").stream().filter(part -> verifiedNumbers.contains(part.get("number"))).toList();
    }
}



