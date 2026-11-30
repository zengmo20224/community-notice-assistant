package cn.raglex.community.ai;

import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.regex.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import static cn.raglex.community.ai.Evidence.*;

@Service
public class NoticeTexts {
    private final JdbcTemplate db;
    private final DeepSeek model;

    NoticeTexts(JdbcTemplate db,DeepSeek model) { this.db=db; this.model=model; }

    void publishAutomatically(Map<String,Object> doc) {
        var source=publicSource(doc);
        if(string(doc,"summary").isBlank()) writeSummary(doc,model.summary(source));
    }

    Map<String,Object> backfill(Map<String,Object> doc) {
        if(!string(doc,"summary").isBlank())
            return Map.of("status","already_present","summary",string(doc,"summary"),"version",number(doc,"version"));
        var generated=model.summary(publicSource(doc));
        if(!"generated".equals(generated.get("status"))) return generated;
        if(!writeSummary(doc,generated))
            throw new cn.raglex.community.shared.ApiError(409,"公告版本或摘要已更新，请刷新");
        var response=new LinkedHashMap<>(generated);
        response.put("version",number(doc,"version"));
        return response;
    }

    private boolean writeSummary(Map<String,Object> doc,Map<String,Object> generated) {
        if(!"generated".equals(generated.get("status"))) return false;
        String value=string(generated,"summary");
        if(value.isBlank()) return false;
        return db.update("UPDATE community_notice_versions SET summary=? WHERE notice_id=? AND version=? AND trim(coalesce(summary,''))='' AND EXISTS (SELECT 1 FROM community_notices n LEFT JOIN community_notices p ON p.id=n.parent_notice_id "
            +"WHERE n.id=community_notice_versions.notice_id AND n.published_version=community_notice_versions.version "
            +"AND n.withdrawn=0 AND (n.parent_notice_id IS NULL OR (p.withdrawn=0 AND "
            +"p.published_version=community_notice_versions.parent_version)))",
            value,number(doc,"id"),number(doc,"version"))==1;
    }

    static Map<String,Object> publicSource(Map<String,Object> draft) {
        var source=new LinkedHashMap<>(draft);
        source.keySet().retainAll(Set.of("id","version","title","category","audience","topic",
            "published_at","parent_notice_id","parent_version","paragraphs","rules","summary"));
        return source;
    }

    public static String explainRelative(String explanation,int offset) {
        LocalDate now=LocalDate.now(ZoneOffset.ofHours(offset));
        return QuestionLanguage.DATE.matcher(explanation).replaceAll(match -> {
            String absolute=match.group();
            LocalDate date;
            try {
                date=LocalDate.of(Integer.parseInt(match.group(1)),Integer.parseInt(match.group(2)),
                    Integer.parseInt(match.group(3)));
            } catch(DateTimeException invalid) { return Matcher.quoteReplacement(absolute); }
            long gap=ChronoUnit.DAYS.between(now,date);
            String relative=gap==0?"今天":gap==1?"明天":gap==2?"后天":gap==-1?"昨天":"";
            return Matcher.quoteReplacement(relative.isEmpty()?absolute:absolute+"（"+relative+"）");
        });
    }
}
