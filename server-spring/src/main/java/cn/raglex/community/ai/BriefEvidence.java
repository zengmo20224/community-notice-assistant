package cn.raglex.community.ai;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.*;
import java.util.regex.Pattern;
import static cn.raglex.community.ai.Evidence.*;

final class BriefEvidence {
    private static final Pattern REQUIRED = Pattern.compile(
        "[\\d０-９]|[一二三四五六七八九十两]+(?:点|时|天|日|月|楼|层|栋|号|元)|[勿禁仅须未无除不免若如但或]|另行|否则|只有|最晚|最迟|截至|截止|逾期|之前|之后|当天|次日|上午|下午|中午|今天|明天|本周|地点|地址|[东西南北]门|入口|请到|电话|携带|带上|需带|原件|复印件|身份证|户口簿|登记表|补领|缴费|免费|务必|暂停|取消|条件|年满|代办|代领|陪同|报名|资格|迁至|搬迁|变更|启用|关闭|封闭|绕行|避开|恢复|停水|停电|联系|预约|申请|办理|改走|疏散|撤离|报警|接种|接送|缴纳|排队");
    private static final Pattern ACTIONABLE = Pattern.compile(
        "[\\d０-９]|[一二三四五六七八九十两]+(?:点|时|天|日|月|楼|层|栋|号|元)|最晚|最迟|截至|截止|逾期|之前|之后|当天|次日|上午|下午|中午|今晚|明天|今天|本周|下周"
        +"|地点|地址|[东西南北正侧]门|从.+(?:进|入)|到.+(?:登记|报到|办理)|请到|电话|携带|带上|带好|需带|原件|复印件|身份证|户口簿|登记表|补领|缴费|免费"
        +"|必须|务必|仅限|只限|只有|不得|禁止|暂停|取消|除外|否则|条件|未满|年满|如果|如需|若|除非|一旦|如有|不能|不用|无需|只可|凭.+办理|代办|代领|陪同|行动不便|资格|面向|适用对象|常住居民|户籍|本人|医院|服务中心");
    private static final Pattern TIME_ROLE=Pattern.compile("最晚|最迟|截至|截止|最早");
    private static final Pattern ARRIVAL=Pattern.compile("到场|登记|报到|报个到|(?:赶|请|就)到");
    private static final Pattern COURTESY = Pattern.compile(
        "(?:亲爱的)?各位居民[：:](?:为[^。；！]+，)?[^。；！]*(?:已完成|已会同[^。；！]+完成)场地布置和人员安排。"
        +"|(?:现将|现把)[^。；！]{1,40}(?:通知|说明|告知)如下[^。；！]*。"
        +"|(?:请|烦请)[^。；！]{0,20}(?:相互转告|互相转告|协助转告|转发本通知|转发此通知)[^。；！]*。"
        +"|[^。；！]{0,30}(?:张贴本通知|张贴此通知|转发本通知)[^。；！]*。"
        +"|(?:感谢|谢谢)[^。；！]{0,30}(?:理解与配合|理解和配合|支持与配合|支持和配合)。"
        +"|(?:工作人员|志愿者)[^。；！]*将按现场登记顺序引导[^。；！]*保持通道畅通。"
        +"|[^。；！]{0,30}(?:放置|设置)指示牌[^。；！]*志愿者[^。；！]*引路。"
        +"|工作人员核对证件后当面交还[^。；！]*收好随身物品。");
    private static final Pattern DEADLINE = Pattern.compile("^([^，。；]{1,10}时间为\\d{4}年[^，。；]+)，(最晚请在[^，。；]+到场登记)。$");
    private static final Pattern CLOCK = Pattern.compile("(上午|中午|下午|晚上|凌晨|至)([01]?\\d|2[0-3])[:：]([0-5]\\d)(?![\\d:：])");
    private static final Pattern NORMAL_CLOCK = Pattern.compile("(?<![\\d:：])([01]?\\d|2[0-3])(?:[:：]([0-5]\\d)|点(?:(半)|([0-5]?\\d)分)?)");
    private static final Pattern ANCHORS = Pattern.compile("身份证原件|身份证复印件|身份证|户口簿|登记表|免费|东门|南门|西门|北门|登记台|(?:地点在|地点是)([^。，、；]+)");
    private static final Pattern ROUTE = Pattern.compile("[东南西北正侧后]门|([左右])(?:侧|手边|边)");
    private static final Pattern NUMERIC = Pattern.compile("\\d+:\\d+|[\\d０-９]+|[一二三四五六七八九十百千万两]+(?=元|人|户|天|日|月|年|时|点|号|次|份|件|岁)");
    private static final String[] MARKERS = {
        "不得|不能|不可|禁止|严禁|不允许|请勿|不要|不准","不必|无需|不用|免于",
        "取消|停止|暂停|撤销","除.+?外|但|例外|否则","二选一|任选|或",
        "且|以及|同时","仅|只限|只能","必须|务必|一定要|须","最晚|最迟|截至|截止",
        "最早|至少","[年月日号时点](?:之前|以前|前)","[年月日号时点](?:之后|以后|后)"
    };
    private static final String[][] PHRASES = {
        {"日前办理","日以前把手续办好"},{"请于","请在"},{"务必携带","一定要带"},
        {"请携带","请带"},{"无须携带","不用带"},{"不须携带","不用带"},{"不必携带","不用带"},{"须携带","必须带"},{"无需携带","不用带"},{"无需办理","不用办理"},
        {"不得","不能"},{"请前往","请到"},{"前往办理","去办理"},{"届时","到时"},
        {"如有疑问","有问题的话"},{"详见","请查看"},{"若遇","如果遇到"},{"如遇","如果遇到"},
        {"请勿","请不要"},{"予以延期","往后推迟"},{"体检地点在","体检请到"},{"体检时间为","体检是"},
        {"从东门进入","从东门进去"},{"入口左侧","入口左手边"},
        {"身份证复印件不能代替原件","身份证复印件不能当原件用"},
        {"体检登记表遗失的居民可在","体检登记表丢了，可以在"},
        {"行动不便的居民可由家属陪同到场","走路不方便，可以请家人陪着来"},
        {"体检须由居民本人参加","体检得本人参加"},{"等候区设有座椅","等候区有座位"},
        {"可向佩戴工作牌的志愿者示意","可以向戴工作牌的志愿者打个招呼"},
        {"家属也可协助长者找到相应窗口","家人也可以帮着找窗口"},
        {"年满","满"},{"本次免费体检面向","这次免费体检给"},{"须由本人参加","得本人参加"},
        {"迁至","搬到"},{"提前办理手续","提前把手续办好"},{"相关事宜","相关事项"},{"另行通知","另外通知"},{"请知悉","请留意"},{"遗失","丢失"}
    };
    private static final Map<String,String> REWRITES = Arrays.stream(PHRASES)
        .collect(java.util.stream.Collectors.toUnmodifiableMap(entry -> entry[0], entry -> entry[1]));
    private static final Pattern REWRITE_PATTERN = Pattern.compile(Arrays.stream(PHRASES).map(e -> Pattern.quote(e[0]))
        .collect(java.util.stream.Collectors.joining("|")));

    record Sentence(long paragraph, String quote, String full, boolean required) {
        Map<String,Object> view() { return Map.of("paragraph",paragraph,"quote",quote,"required",required); }
    }

    static List<Sentence> sentences(Map<String,Object> document) {
        return maps(document.get("paragraphs")).stream().flatMap(part ->
            Arrays.stream(string(part,"text").split("(?<=[。！？])")).map(String::strip)
                .filter(text -> !text.isEmpty() && !nonActionableCourtesy(text))
                .distinct().map(text -> new Sentence(number(part,"number"),text,string(part,"text"),(REQUIRED.matcher(text).find() || ACTIONABLE.matcher(text).find()))))
            .toList();
    }

    static List<Map<String,Object>> verify(JsonNode raw, Map<String,Object> document, boolean freeRewrite) {
        return verify(raw,document,freeRewrite ? BriefEvidence::safeRewrite : BriefEvidence::controlled);
    }

    static List<Map<String,Object>> verifySources(JsonNode raw, Map<String,Object> document) {
        return verify(raw,document,(quote,text) -> true);
    }

    static List<Map<String,Object>> verifySources(JsonNode raw,Map<String,Object> document,List<Sentence> source) {
        return verify(raw,document,source,(quote,text) -> true);
    }

    static boolean safeRewrite(String quote, String text) {
        if (hasQuotedText(quote)) return quote.equals(text);
        return controlled(quote,text) || anchors(quote,text);
    }

    private static List<Map<String,Object>> verify(JsonNode raw, Map<String,Object> document,
        java.util.function.BiPredicate<String,String> acceptable) {
        return verify(raw,document,sentences(document),acceptable);
    }

    private static List<Map<String,Object>> verify(JsonNode raw, Map<String,Object> document,List<Sentence> source,
        java.util.function.BiPredicate<String,String> acceptable) {
        if (!raw.isArray() || raw.isEmpty() || raw.size() > Math.max(12,source.size())) throw new IllegalArgumentException();
        var selected = new LinkedHashMap<Sentence,String>();
        for (var item : raw) {
            var paragraph = item.path("paragraph");
            var text = item.path("text");
            var quote = item.has("quote") ? item.path("quote") : text;
            if (!paragraph.isIntegralNumber() || !paragraph.canConvertToInt() || !quote.isTextual() ||
                !text.isTextual() || text.asText().isBlank() || text.asText().length() > 500 && !text.asText().equals(quote.asText()))
                throw new IllegalArgumentException();
            var sentence = source.stream().filter(s -> s.paragraph() == paragraph.intValue() &&
                s.quote().equals(quote.asText())).findFirst().orElseThrow(IllegalArgumentException::new);
            if (selected.putIfAbsent(sentence,text.asText()) != null ||
                !acceptable.test(sentence.quote(),text.asText())) throw new IllegalArgumentException();
        }
        if (source.stream().anyMatch(s -> s.required() && !selected.containsKey(s))) throw new IllegalArgumentException();
        boolean deadline = selected.keySet().stream().anyMatch(s -> DEADLINE.matcher(s.quote()).matches());
        var ordered = source.stream().filter(selected::containsKey);
        if (deadline) ordered = ordered.sorted(Comparator.comparingInt(s -> priority(s.quote())));
        return ordered.map(sentence -> Map.<String,Object>of("text",selected.get(sentence),"quote",sentence.quote(),
            "citations",List.of(citation(document,sentence.paragraph(),sentence.full())))).toList();
    }

    static boolean nonActionableCourtesy(String text) {
        return isInternalPreparation(text) || (COURTESY.matcher(text).matches() && !ACTIONABLE.matcher(text).find());
    }
    static boolean isInternalPreparation(String text) {
        // The institutional name itself is not an instruction. Only recognize the complete preparation clause.
        return text.matches("(?:(?:亲爱的)?各位居民[：:])?(?:为方便辖区长者就近参加健康体检[，,])?[^。；！]+(?:已完成|已会同[^。；！]+完成)场地布置和人员安排。")
            && !REQUIRED.matcher(text).find() && !ACTIONABLE.matcher(text.replace("服务中心", "").replace("医院", "")).find()
            && !text.matches(".*(?:请|提醒|建议|需要|要求|居民应|先行|先到|提前|可在|可以|登记|排队|报名|准备|参加者).*");
    }
    static boolean hasQuotedText(String text) {
        return text.chars().anyMatch(ch -> "《》〈〉“”‘’「」『』\"'".indexOf(ch) >= 0);
    }
    static String spoken(String quote) {
        if (hasQuotedText(quote)) return quote;
        var deadline = DEADLINE.matcher(quote);
        boolean hasDeadline = deadline.matches();
        String text = hasDeadline ? deadline.group(2) + "。" + deadline.group(1) + "。" : quote;
        text = REWRITE_PATTERN.matcher(text).replaceAll(m -> java.util.regex.Matcher.quoteReplacement(REWRITES.get(m.group())));
        if (hasDeadline || text.matches(".*(?:时间|到场|登记|时至).*")) {
            text = CLOCK.matcher(text).replaceAll(m -> m.group(1) + Integer.parseInt(m.group(2)) + "点"
                + switch (m.group(3)) { case "00" -> ""; case "30" -> "半"; default -> Integer.parseInt(m.group(3)) + "分"; });
        }
        return text;
    }

    private static boolean controlled(String quote, String text) {
        if (hasQuotedText(quote)) return quote.equals(text);
        if (quote.equals(text) || spoken(quote).equals(text)) return true;
        var substitutions = REWRITE_PATTERN.matcher(quote);
        var expression = new StringBuilder();
        int start = 0;
        while (substitutions.find()) {
            String origin = substitutions.group();
            expression.append(Pattern.quote(quote.substring(start,substitutions.start())))
                .append("(?:").append(Pattern.quote(origin)).append("|").append(Pattern.quote(REWRITES.get(origin))).append(")");
            start = substitutions.end();
        }
        return Pattern.matches(expression.append(Pattern.quote(quote.substring(start))).toString(), text);
    }

    private static boolean anchors(String quote, String text) {
        if (!numbers(quote).equals(numbers(text)) || !roles(quote).equals(roles(text)) || !route(quote).equals(route(text))) return false;
        if (ANCHORS.matcher(quote).results().anyMatch(m -> !text.contains(m.group(1) == null ? m.group() : m.group(1))))
            return false;
        return Arrays.stream(MARKERS).map(Pattern::compile)
            .allMatch(marker -> marker.matcher(quote).results().count() == marker.matcher(text).results().count());
    }

    private static List<String> route(String text) {
        return ROUTE.matcher(text).results().map(match -> Objects.requireNonNullElse(match.group(1),match.group())).toList();
    }

    private static List<String> roles(String text) {
        var roles=new ArrayList<String>();
        for(var clause:text.split("[，,。；;！？]")) {
            var markers=TIME_ROLE.matcher(clause);
            while(markers.find()) {
                var later=NORMAL_CLOCK.matcher(clause).region(markers.end(),clause.length());
                var earlier=NORMAL_CLOCK.matcher(clause).region(0,markers.start());
                String clock=later.find()?later.group():"";
                if(clock.isEmpty()) while(earlier.find()) clock=earlier.group();
                String when=markers.group().equals("最早")?"earliest":"latest";
                String subject=ARRIVAL.matcher(clause).find()?"arrival":"other";
                roles.add(when+":"+subject+":"+numbers(clock));
            }
        }
        return roles.stream().sorted().toList();
    }

    private static List<String> numbers(String text) {
        String canonical = NORMAL_CLOCK.matcher(text).replaceAll(m -> {
            int minute = m.group(3) != null ? 30 : Integer.parseInt(Objects.toString(m.group(2),Objects.toString(m.group(4),"0")));
            return Integer.parseInt(m.group(1)) + ":" + minute;
        });
        return NUMERIC.matcher(canonical).results().map(java.util.regex.MatchResult::group).sorted().toList();
    }

    private static int priority(String quote) {
        if (DEADLINE.matcher(quote).matches()) return 0;
        if (quote.matches("^(?:(?:办理|活动|体检)?地点).*")) return 1;
        if (quote.matches("^(?:请|务必|须)携带.*")) return 2;
        if (quote.matches(".*遗失.*补领.*")) return 3;
        return 4;
    }
}
