package cn.raglex.community.ai;

import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/** Whole-sentence spoken forms for reviewed resident briefings. Preserve unmatched wording verbatim. */
final class ResidentBriefReading {
    private static final Pattern GREETING_OR_SIGNOFF = Pattern.compile(
        "(?:(?:亲爱的|尊敬的|各位|广大)(?:社区)?居民(?:朋友们?|们)?|(?:现将|现就)(?:有关|相关|具体)事项(?:通知|公告)如下|"
        + "特此(?:通知|公告)|(?:如有不便[，,、])?敬请谅解(?:[，,、]感谢(?:您|大家|各位)的(?:支持与配合|理解与配合|支持和配合))?|"
        + "感谢(?:您|大家|各位)的(?:支持与配合|理解与配合|支持和配合))[：:。！!]*");
    private static final String PURPOSE = "(?:进一步)?(?:优化(?:群众)?办事环境|提升(?:政务)?服务(?:质量|效能)|提高办事效率|方便(?:居民|群众)办事)";
    private static final Pattern PURE_PREFACE = Pattern.compile(
        "为(?:了)?" + PURPOSE + "(?:[，,、]" + PURPOSE + ")*(?:[，,](?:现将|现就)(?:相关|有关)事项(?:通知|公告)如下)?[：:。！!]*");
    private static final Pattern LEADING_PREFACE = Pattern.compile(
        "^为(?:了)?" + PURPOSE + "(?:[，,、]" + PURPOSE + ")*[，,]");

    static boolean isPurePreface(String text) { return PURE_PREFACE.matcher(text).matches(); }

    static boolean containsResidentInformation(Map<String,Object> point) {
        String text = String.valueOf(point.getOrDefault("text", "")).strip();
        if ("staff_confirmed".equals(point.get("review_status"))) return !text.isEmpty();
        String quote=String.valueOf(point.getOrDefault("quote",text)).strip();
        if ((BriefEvidence.isInternalPreparation(quote) || GREETING_OR_SIGNOFF.matcher(quote).matches() || isPurePreface(quote))
            && (text.equals(quote) || "verified".equals(point.get("review_status"))))
            return false;
        return !text.isEmpty() && !GREETING_OR_SIGNOFF.matcher(text).matches() && !isPurePreface(text);
    }

    static Map<String,Object> firstListenPoint(Map<String,Object> point) {
        if ("source_fallback".equals(point.get("review_status"))) {
            String original = String.valueOf(point.get("text"));
            String spoken = SpokenSourceText.format(original);
            if (original.equals(spoken)) return point;
            var result = new java.util.LinkedHashMap<>(point);
            result.put("text",spoken);
            return Map.copyOf(result);
        }
        String line = String.valueOf(point.get("text"));
        var prefix = LEADING_PREFACE.matcher(line);
        if (!prefix.find() || prefix.end() == line.length()) return point;
        var result = new java.util.LinkedHashMap<>(point);
        result.put("text", line.substring(prefix.end()).stripLeading());
        return Map.copyOf(result);
    }

    // Only known equivalents are used; any unaccounted scope in a title must remain audible.
    static boolean includesTitleContext(String subject,String content) {
        if (content.contains(subject)) return true;
        if (subject.endsWith("计划停水")) {
            return containsScope(subject,"计划停水",content)
                && (content.contains("停水") || content.contains("暂停供水"));
        }
        if (subject.endsWith("便民卡办理地点更正")) {
            return containsScope(subject,"便民卡办理地点更正",content)
                && content.contains("便民卡办理地点") && content.matches("(?s).*(?:改为|改到|改去|变更|更正).*");
        }
        if (subject.endsWith("长者免费体检")) {
            return containsScope(subject,"长者免费体检",content) && content.contains("免费体检")
                && content.matches("(?s).*(?:长者|老人|老年人|年满[0-9一二三四五六七八九十百]+(?:周)?岁|满[0-9一二三四五六七八九十百]+(?:周)?岁).*");
        }
        return false;
    }

    private static boolean containsScope(String subject,String event,String content) {
        String scope=subject.substring(0,subject.length()-event.length()).strip();
        return scope.isEmpty() || content.contains(scope);
    }

    private static final String CLOCK = "(?:上午|下午|中午|晚上)?[0-9]{1,2}点(?:半|[0-9]{1,2}分)?";
    private static final Form AUDIENCE = form("这次免费体检，是给([\\p{IsHan}]{2,30}社区)年满([0-9]{1,3})周岁的常住居民参加的。",
        "$1的常住居民，满$2周岁可以参加免费体检。");
    private static final List<Form> FORMS = List.of(
        form("体检在([0-9]{4}年[0-9]{1,2}月[0-9]{1,2}日)，(星期[一二三四五六日天])。最晚("+CLOCK+")到场登记。整个时段是("+CLOCK+"到"+CLOCK+")。",
            "$1，$2，$4体检，最晚$3到场登记。"),
        form("地点在([\\p{IsHan}]{2,30}社区服务中心[一二三四五六七八九十0-9]+楼大厅)。请从([东西南北]门)进，到(入口[左右]侧登记台)报到。",
            "到$1，从$2进，到$3报到。"),
        form("请带上本人身份证原件，还有社区发的(体检登记表|报名表|申请表)。身份证复印件不能代替原件。",
            "带本人身份证原件和社区发的$1，身份证复印件不行。"),
        form("(体检登记表|报名表|申请表)要是丢了，可以在(现场登记台|社区服务中心)免费补领。",
            "$1丢了，可在$2免费补领。"),
        AUDIENCE,
        form("行动不便的居民，可以由家属陪同到场。体检必须由居民本人参加。",
            "行动不便可由家属陪同到场，体检必须本人参加。"));

    private ResidentBriefReading() {}

    static String text(Map<String,Object> point) {
        String original = (String) point.get("text");
        Form form = recognized(point);
        return form == null ? original : form.pattern().matcher(original).replaceFirst(form.replacement());
    }

    // Only reorder the complete set of independent, recognized facts. Keep every other sequence intact.
    static List<Map<String,Object>> order(List<Map<String,Object>> points) {
        if (points.size() != FORMS.size()) return points;
        var seen = new java.util.HashSet<Form>();
        var ordered = new java.util.ArrayList<Map<String,Object>>();
        for (var point : points) {
            Form form = recognized(point);
            if (form == null || !seen.add(form)) return points;
            if (form == AUDIENCE) ordered.add(0, point);
            else ordered.add(point);
        }
        return List.copyOf(ordered);
    }

    private static Form recognized(Map<String,Object> point) {
        String original = (String) point.get("text");
        if ("source_fallback".equals(point.get("review_status")) || original.equals(point.get("quote"))) return null;
        for (Form form : FORMS) {
            if (form.pattern().matcher(original).matches()) return form;
        }
        return null;
    }

    private record Form(Pattern pattern, String replacement) {}
    private static Form form(String expression, String replacement) {
        return new Form(Pattern.compile(expression), replacement);
    }
}
