package cn.raglex.community.ai;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Deterministic pronunciation of complete, increasing, same-day clock ranges. */
final class SpokenSourceText {
    private static final Pattern RANGE = Pattern.compile(
        "(?<![\\dA-Za-z])(?<!\\d[:：])(?:(?<=日)[ \\t]+)?([01]?\\d|2[0-3]):([0-5]\\d)[ \\t]*[-－—–][ \\t]*([01]?\\d|2[0-3]):([0-5]\\d)(?![\\d:：A-Za-z])");
    private static final Pattern QUALIFIED_START = Pattern.compile("(?:上午|下午|中午|凌晨|晚上|早上|傍晚|次日|翌日|AM|PM)\\s*$", Pattern.CASE_INSENSITIVE);
    private static final Pattern QUALIFIED_END = Pattern.compile("^\\s*(?:AM|PM|UTC|GMT|次日|翌日|北京时间以外)", Pattern.CASE_INSENSITIVE);
    private SpokenSourceText() {}

    static String format(String source) {
        return RANGE.matcher(source).replaceAll(match -> {
            int start = minutes(match.group(1),match.group(2));
            int end = minutes(match.group(3),match.group(4));
            if (end <= start || QUALIFIED_START.matcher(source.substring(0,match.start())).find() ||
                QUALIFIED_END.matcher(source.substring(match.end())).find())
                return Matcher.quoteReplacement(match.group());
            return Matcher.quoteReplacement(clock(start)+"到"+clock(end));
        });
    }

    private static int minutes(String hour,String minute) {
        return Integer.parseInt(hour)*60+Integer.parseInt(minute);
    }

    private static String clock(int total) {
        int hour=total/60, minute=total%60;
        String period=hour<6?"凌晨":hour<12?"上午":hour==12?"中午":hour<18?"下午":"晚上";
        int spokenHour=hour==0||hour==12?12:hour%12;
        return period+spokenHour+"点"+(minute==0?"":minute==30?"半":minute+"分");
    }
}
