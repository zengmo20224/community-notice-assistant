package cn.raglex.community.ai;

import cn.raglex.community.shared.ApiError;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import org.springframework.context.ApplicationContext;

/** Local database operator command. Submits version-pinned drafts through the publication workflow. */
public final class LocalBriefCommand {
    private LocalBriefCommand() {}

    public static void run(ApplicationContext app, String[] args) throws Exception {
        if(args.length != 2) throw new IllegalArgumentException("请指定本次处理的通知版本清单");
        var rows = app.getBean(ObjectMapper.class).readTree(Path.of(args[1]).toFile());
        if(!rows.isArray()) throw new IllegalArgumentException("通知版本清单应为数组");
        var briefs = app.getBean(SeniorBriefs.class);
        var queued = new ArrayList<JsonNode>();
        for(var row : rows) {
            try {
                if(enqueue(briefs,row)) queued.add(row);
                else System.out.println("BRIEF "+row.path("id").asText()+" skipped");
            } catch(ApiError error) {
                if(error.status()!=404 && error.status()!=409) throw error;
                System.out.println("BRIEF "+row.path("id").asText()+" changed");
            }
        }
        Instant deadline = Instant.now().plusSeconds(600);
        while(!queued.isEmpty() && Instant.now().isBefore(deadline)) {
            Thread.sleep(1000);
            var iterator=queued.iterator();
            while(iterator.hasNext()) {
                var row=iterator.next();
                long id=row.get("id").longValue();
                try {
                    var current=briefs.payload(id,true);
                    if("pending".equals(current.get("status"))) continue;
                    System.out.println("BRIEF "+id+" "+current.get("status"));
                } catch(ApiError error) {
                    if(error.status()!=404) throw error;
                    System.out.println("BRIEF "+id+" withdrawn");
                }
                iterator.remove();
            }
        }
        if(!queued.isEmpty()) throw new IllegalStateException("部分简版仍在队列中，请查看本机审核台");
    }

    static boolean enqueue(SeniorBriefs briefs, JsonNode row) {
        if(!(row instanceof ObjectNode entry) || !entry.path("id").isIntegralNumber()
            || !entry.path("version").isIntegralNumber() || entry.path("sources_signature").asText().isBlank())
            throw new IllegalArgumentException("缺少通知编号、版本或原文标记");
        long id=entry.path("id").asLong();
        var resident=briefs.payload(id,false);
        String status=entry.path("status").asText();
        if(!("not_generated".equals(status) || "approved".equals(status))
            || !status.equals(resident.get("status"))
            || ((Number)resident.get("version")).longValue()!=entry.path("version").asLong()
            || !entry.path("sources_signature").asText().equals(resident.get("sources_signature"))) return false;
        var staff=briefs.payload(id,true);
        if(!status.equals(staff.get("status")) || !resident.get("version").equals(staff.get("version"))) return false;
        var request=entry.objectNode().put("version",entry.path("version").asInt());
        request.put("sources_signature",entry.path("sources_signature").asText());
        if("approved".equals(status)) {
            String attempt=entry.path("attempt").asText();
            if(attempt.isBlank() || !attempt.equals(staff.get("attempt"))) return false;
            request.put("regenerate",true).put("attempt",attempt);
        } else request.put("only_missing",true);
        briefs.retry(id,"local-database-operator",request);
        return true;
    }
}
