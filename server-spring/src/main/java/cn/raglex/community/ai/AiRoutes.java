package cn.raglex.community.ai;

import cn.raglex.community.notice.NoticeService;
import cn.raglex.community.shared.*;
import com.fasterxml.jackson.databind.*;
import jakarta.servlet.http.HttpServletRequest;
import java.util.*;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.context.request.async.WebAsyncTask;
import static cn.raglex.community.ai.Evidence.*;

@RestController
@RequestMapping("/api")
class AiRoutes {
    private final SeniorBriefs briefs;
    private final NoticeQuestions questions;
    private final HomeQuestions home;
    private final NoticeService notices;
    private final DeepSeek model;
    private final Limits limits;
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final TransactionTemplate tx;
    private final NoticeTexts texts;
    private final PublicSources sources;

    AiRoutes(SeniorBriefs briefs, NoticeQuestions questions, HomeQuestions home, NoticeService notices,
             DeepSeek model, Limits limits, JdbcTemplate db, ObjectMapper json, TransactionTemplate tx, NoticeTexts texts, PublicSources sources) {
        this.briefs=briefs; this.questions=questions; this.home=home; this.notices=notices; this.model=model;
        this.limits=limits; this.db=db; this.json=json; this.tx=tx; this.texts=texts; this.sources=sources;
    }

    @GetMapping("/notices/{id}/senior-brief")
    Map<String,Object> brief(@PathVariable long id) { return success(briefs.payload(id,false)); }

    @GetMapping("/staff/notices/{id}/senior-brief")
    Map<String,Object> staffBrief(@PathVariable long id) { return success(briefs.payload(id,true)); }

    @PostMapping("/staff/notices/{id}/senior-brief/retry")
    ResponseEntity<Map<String,Object>> retry(@PathVariable long id,@RequestBody JsonNode data,HttpServletRequest request) {
        briefs.retry(id,staff(request),body(data));
        return ResponseEntity.accepted().body(success(Map.of("id",id,"version",data.path("version").intValue(),"status","pending")));
    }

    @PostMapping("/staff/notices/{id}/senior-brief/approve")
    Map<String,Object> approve(@PathVariable long id,@RequestBody JsonNode data,HttpServletRequest request) {
        briefs.approve(id,staff(request),body(data));
        return success(briefs.payload(id,true));
    }

    @PutMapping("/staff/notices/{id}/senior-brief")
    Map<String,Object> edit(@PathVariable long id,@RequestBody JsonNode data,HttpServletRequest request) {
        briefs.edit(id,staff(request),body(data));
        return success(briefs.payload(id,true));
    }

    @PostMapping("/staff/notices/{id}/senior-brief/correction")
    Map<String,Object> correctBrief(@PathVariable long id,@RequestBody JsonNode data,HttpServletRequest request) {
        briefs.correct(id,staff(request),body(data));
        return success(Map.of("id",id,"status","published"));
    }

    @PostMapping("/notices/{id}/questions")
    WebAsyncTask<Map<String,Object>> questions(@PathVariable long id,@RequestBody JsonNode data,HttpServletRequest request) {
        limits.check("questions",request.getRemoteAddr(),15);
        var validated=body(data);
        Long userId=(Long)request.getAttribute("userId");
        var task=new WebAsyncTask<Map<String,Object>>(10_000L,() -> success(questions.answer(id,validated,userId)));
        task.onTimeout(() -> success(NoticeQuestions.merge(NoticeQuestions.status("model_unavailable"),Map.of(
            "version",validated.path("version").asInt(),"sources_signature",validated.path("sources_signature").asText()))));
        return task;
    }

    @PostMapping("/community-questions")
    WebAsyncTask<Map<String,Object>> home(@RequestBody JsonNode data,HttpServletRequest request) {
        limits.check("questions",request.getRemoteAddr(),15);
        var validated=body(data);
        var task=new WebAsyncTask<Map<String,Object>>(10_000L,() -> success(home.answer(validated)));
        task.onTimeout(() -> success(NoticeQuestions.status("model_unavailable")));
        return task;
    }

    @PostMapping("/staff/notices/{id}/interpret")
    Map<String,Object> interpret(@PathVariable long id,@RequestBody JsonNode data,HttpServletRequest request) {
        return draftText(id,data,request,false);
    }

    @PostMapping("/staff/notices/{id}/summarize")
    Map<String,Object> summarize(@PathVariable long id,@RequestBody JsonNode data,HttpServletRequest request) {
        return draftText(id,data,request,true);
    }

    @PostMapping("/staff/notices/{id}/summary/backfill")
    Map<String,Object> backfillSummary(@PathVariable long id,@RequestBody JsonNode data,HttpServletRequest request) {
        limits.check("summarize",String.valueOf(staff(request)),10);
        long version=integer(body(data),"version","公告版本");
        var doc=sources.notice(id);
        if(number(doc,"version")!=version) throw new ApiError(409,"公告版本已更新，请刷新");
        var result=texts.backfill(doc);
        if(result.containsKey("summary")) return success(result);
        return success(NoticeQuestions.merge(result,Map.of("version",version,"message",
            DeepSeek.MESSAGES.getOrDefault(result.get("status"),"原文信息不足，请核对通知。"))));
    }

    private Map<String,Object> draftText(long id,JsonNode data,HttpServletRequest request,boolean summary) {
        limits.check(summary?"summarize":"interpret",String.valueOf(staff(request)),10);
        long expected=integer(body(data),"expected_revision","草稿版本");
        var draft=notices.draft(id);
        long version=number(draft,"version");
        if(number(draft,"revision")!=expected ||
            (draft.get("published_version") instanceof Number current && current.longValue()==version))
            throw new ApiError(409,"请先保存当前草稿，再生成解读");
        var source=NoticeTexts.publicSource(draft);
        var result=summary?model.summary(source):model.interpretation(source);
        var response=new LinkedHashMap<>(result);
        if (!"generated".equals(result.get("status"))) {
            if(number(notices.draft(id),"revision")!=expected) throw staleDraft();
            response.put("message",DeepSeek.MESSAGES.getOrDefault(result.get("status"),""));
            response.put("revision",expected);
            return success(response);
        }
        tx.executeWithoutResult(status -> {
            if(db.update("UPDATE community_notices SET revision=revision+1 WHERE id=? AND revision=? AND draft_version=? "
                +"AND (published_version IS NULL OR published_version<>draft_version)",id,expected,version)!=1)
                throw staleDraft();
            try {
                if(summary) {
                    if(db.update("UPDATE community_notice_versions SET summary=? WHERE notice_id=? AND version=?",
                        result.get("summary"),id,version)!=1) throw staleDraft();
                    return;
                }
                if(db.update("UPDATE community_notice_versions SET preview=? WHERE notice_id=? AND version=?",
                    json.writeValueAsString(result),id,version)!=1) throw staleDraft();
            } catch (com.fasterxml.jackson.core.JsonProcessingException invalid) { throw new IllegalStateException(invalid); }
        });
        response.put("revision",expected+1);
        return success(response);
    }

    static JsonNode body(JsonNode data) {
        if(data==null || !data.isObject()) throw new ApiError(400,"请求应为 JSON 对象");
        return data;
    }

    static long integer(JsonNode data,String key,String label) {
        var node=data.path(key);
        if(!node.isIntegralNumber() || !node.canConvertToInt() || node.intValue()<1) throw new ApiError(400,label+"应为正整数");
        return node.longValue();
    }

    static String field(JsonNode data,String key,int limit,String label,boolean required) {
        var node=data.path(key);
        if(!node.isMissingNode() && !node.isTextual()) throw new ApiError(400,label+"应为文本");
        String text=node.asText("").strip();
        if(text.indexOf(0)>=0 || text.codePointCount(0,text.length())>limit || (required && text.isEmpty())) throw new ApiError(400,"请核对"+label);
        return text;
    }

    private static Map<String,Object> success(Object data) { return Map.of("success",true,"data",data); }
    private static Object staff(HttpServletRequest request) { return request.getAttribute("staffId"); }
    private static ApiError staleDraft() { return new ApiError(409,"草稿在生成期间已更新，请重新生成"); }
}
