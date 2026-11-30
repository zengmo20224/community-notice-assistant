package cn.raglex.community.ai;

import java.util.*;
import java.util.regex.Pattern;
import static cn.raglex.community.ai.Evidence.*;

/** Assemble the first listen from verified fields; attach every paragraph needed to check each line. */
final class SpokenRelocation {
    private SpokenRelocation() {}
    record Desk(String site, String floor, String services, Map<String,Object> evidence) {}
    private static final Set<String> ROUTINE_SERVICES = Set.of(
        "便民政务","综合事务","民政","人民调解","二次装修报备","安全生产管理");
    private static final Pattern HOURS = Pattern.compile(
        "(周[一二三四五六日])至(周[一二三四五六日])(\\d{1,2}):(\\d{2})-(\\d{1,2}):(\\d{2})；"
        + "(\\d{1,2}):(\\d{2})-(\\d{1,2}):(\\d{2})（法定节假日除外）");

    static List<Map<String,Object>> assemble(String issuer, Map<String,Object> subject, Map<String,Object> date,
                                            List<Desk> desks, Map<String,Object> hours) {
        String site = desks.get(0).site();
        boolean sharedSite = desks.stream().allMatch(desk -> desk.site().equals(site));
        String move = sharedSite ? "搬到"+site+"。" : "按办的事分地点办公。";
        List<Map<String,Object>> sources = new ArrayList<>(maps(date.get("citations")));
        sources.addAll(maps(subject.get("citations")));
        for (Desk desk : desks) sources.addAll(maps(desk.evidence().get("citations")));
        var lead = new LinkedHashMap<>(date);
        lead.put("text",string(date,"text")+"起，"+issuer+move);
        lead.put("citations",List.copyOf(sources));
        List<Map<String,Object>> result = new ArrayList<>();
        result.add(Map.copyOf(lead));
        for (Desk desk : desks) {
            String place = (sharedSite ? "" : desk.site()) + desk.floor();
            var line = new LinkedHashMap<>(desk.evidence());
            line.put("text","办"+examples(desk.services())+"，去"+place+"。");
            result.add(Map.copyOf(line));
        }
        if (hours != null) result.add(hours);
        return List.copyOf(result);
    }

    private static String examples(String services) {
        boolean openList = services.endsWith("等");
        String names = openList ? services.substring(0,services.length()-1) : services;
        var items = List.of(names.split("、"));
        if (openList && items.size()>3 && ROUTINE_SERVICES.containsAll(items)) {
            return String.join("、",items.stream().filter(s -> !s.equals("综合事务") && !s.equals("便民政务"))
                .toList())+"这些事";
        }
        return names;
    }

    static String hours(String original) {
        var m = HOURS.matcher(original);
        if (!m.matches()) return "办公时间："+original+"。";
        var labels = new ArrayList<String>();
        String previous = "";
        for (int i=3; i<=9; i+=2) {
            int hour = Integer.parseInt(m.group(i)), minute = Integer.parseInt(m.group(i+1));
            if (hour>23 || minute>59) return "办公时间："+original+"。";
            String period = hour<12 ? "上午" : hour==12 ? "中午" : "下午";
            String prefix = i==3 || i==7 || !period.equals(previous) ? period : "";
            labels.add(prefix+(hour>12 ? hour-12 : hour)+"点"+(minute==0 ? "" : minute+"分"));
            previous=period;
        }
        return m.group(1)+"到"+m.group(2)+"，"+labels.get(0)+"到"+labels.get(1)+"，"
            +labels.get(2)+"到"+labels.get(3)+"。法定节假日除外。";
    }
}
