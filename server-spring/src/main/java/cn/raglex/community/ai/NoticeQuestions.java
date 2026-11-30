package cn.raglex.community.ai;

import cn.raglex.community.clarify.Clarifications;
import cn.raglex.community.notice.NoticeRules;
import cn.raglex.community.shared.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.core.type.TypeReference;
import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import static cn.raglex.community.ai.Evidence.*;
import static cn.raglex.community.ai.AiRoutes.*;
import static cn.raglex.community.ai.QuestionLanguage.*;

@Service
class NoticeQuestions {
    private static final Set<String> REISSUE_FIELDS=Set.of("materials","action","exception");
    private static final Pattern PHONE=Pattern.compile(
        "(?:咨询(?:电话|热线)?|联系电话|服务热线|办公电话)[：:]?[^。；！？\\d]{0,15}(0[0-9]{2,3}-[0-9]{7,8}|[0-9]{7,8}|1[3-9][0-9]{9}|400-?[0-9]{3}-?[0-9]{4}|123[0-9]{2}|95[0-9]{3})(?![0-9])");
    private static final Pattern PHONE_NUMBER=Pattern.compile("0[0-9]{2,3}-[0-9]{7,8}|[0-9]{7,8}|1[3-9][0-9]{9}|400-?[0-9]{3}-?[0-9]{4}|123[0-9]{2}|95[0-9]{3}");
    private final PublicSources sources;
    private final DeepSeek model;
    private final Limits limits;
    private final SpeechEvidence speech;
    private final Clarifications clarifications;
    private final ObjectMapper json;
    private final QuestionHistory history;
    private final String configuredPhone;
    private final int offset;
    private final StatusQuestions serviceStatus;
    private final ClarificationFollowups followups;

    NoticeQuestions(PublicSources sources,DeepSeek model,Limits limits,SpeechEvidence speech,
        Clarifications clarifications,ObjectMapper json,QuestionHistory history,StatusQuestions serviceStatus,
        @Value("${COMMUNITY_UTC_OFFSET:8}") int offset,@Value("${COMMUNITY_CONTACT_PHONE:}") String configuredPhone,Tokens tokens) {
        this.sources=sources; this.model=model; this.limits=limits; this.speech=speech;
        this.clarifications=clarifications; this.json=json; this.offset=offset; this.history=history; this.serviceStatus=serviceStatus;
        this.followups=new ClarificationFollowups(tokens,clarifications);
        this.configuredPhone=PHONE_NUMBER.matcher(configuredPhone.strip()).matches()?configuredPhone.strip():"";
    }

    Map<String,Object> answer(long id,JsonNode data,Long userId) {
        var notice=sources.notice(id);
        var docs=sources.documents(id);
        if(!sources.signature(id).equals(notice.get("sources_signature"))) throw stale();
        int version=(int)number(notice,"version");
        String signature=string(notice,"sources_signature");
        if(integer(data,"version","公告版本")!=version) throw new ApiError(409,"公告已更新，请刷新后再提问");
        String submitted=field(data,"sources_signature",64,"来源版本",false);
        if((!submitted.isEmpty() || docs.size()>1) && !signature.equals(submitted)) throw stale();
        String question=field(data,"question",500,"问题",false);
        String building=field(data,"building",40,"楼栋",false);
        String date=NoticeRules.targetDate(field(data,"target_date",10,"办理日期",false),offset);
        var base=Map.<String,Object>of("version",version,"sources_signature",signature,"target_date",date);
        if(Clarifications.hasPrivateText(question) || Clarifications.hasPrivateText(building))
            return merge(base,Map.of("status","redaction_required","message","请移除个人信息后再提问。"));
        if(personalStatus(question)) {
            if(!sources.signature(id).equals(signature)) throw stale();
            return merge(base,status("unanswered"),Map.of("personal_status",true),speech.message(id,version,signature,personalStatusRefusal(question)));
        }
        String token=field(data,"followup_token",2048,"追问凭证",false);
        String stamp=serviceStatus.stamp(id);
        var scope=new ClarificationFollowups.Scope(userId,id,version,signature,stamp,building,date);
        if(question.contains("今天") && !date.equals(NoticeRules.targetDate("",offset)))
            return merge(base,followup("other_date"));
        var override=serviceStatus.override(id,question,building,date,stamp);
        if(override==null && question.isEmpty()) return merge(base,NoticeRules.resolve(docs,building,date),Map.of("basis","staff_approved"));
        boolean needsContext=ClarificationFollowups.needsContext(question);
        var approved=override!=null || needsContext ? null :
            clarifications.match(id,json.convertValue(data,new TypeReference<Map<String,Object>>(){}),question);
        var turn=override==null && approved==null && !token.isEmpty() && !ClarificationFollowups.startsNewTopic(question)
            ?followups.answer(scope,token,question):null;
        Map<String,Object> result=override!=null?override:approved!=null?validateClarification(approved,id,version):
            turn!=null?validateClarification(turn.result(),id,version):
            needsContext?merge(status("needs_clarification"),Map.of(
                "message","请先说清楚是谁在办理、要办什么事。")):
            answerCurrent(notice,docs,signature,version,question,building,date);
        if(!sources.signature(id).equals(signature)) throw stale();
        serviceStatus.verify(id,stamp);
        var response=merge(base,result,Map.of("lifecycle_signature",stamp));
        if(!question.isEmpty() && !Clarifications.hasPrivateText(string(response,"answer")))
            history.record(userId,id,version,signature,question,building,date,response);
        if ("unanswered".equals(response.get("status"))) {
            var prompt = "这份通知没有写明这件事。您可以留言请社区核实。" ;
            return merge(response,speech.message(id,version,signature,prompt));
        }
        return merge(response,speech.fields(id,version,signature,response),followups.next(scope,response,turn!=null?turn.relationship():ClarificationFollowups.Relationship.UNSPECIFIED));
    }

    static String personalStatusRefusal(String question) {
        return "这份通知无法核实您的个人"+personalStatusSubject(question)
            +"。您可以找常用联系人帮忙，也可以请社区工作人员核实。";
    }

    private static Map<String,Object> validateClarification(Map<String,Object> approved,long id,int version) {
        String status=string(approved,"status");
        var refs=maps(approved.get("citations"));
        if("answered".equals(status) && (refs.isEmpty() || refs.stream().anyMatch(ref ->
            number(ref,"notice_id")!=id || number(ref,"version")!=version))) {
            return merge(status("needs_clarification"),Map.of(
                "message","这条澄清涉及其他公告原文，请打开关联通知核对，或请社区工作人员核实。"));
        }
        if("clarification_conflict".equals(status)) {
            var candidates=maps(approved.get("clarification_candidates")).stream()
                .filter(candidate -> !maps(candidate.get("citations")).isEmpty()
                    && maps(candidate.get("citations")).stream().allMatch(ref ->
                        number(ref,"notice_id")==id && number(ref,"version")==version))
                .toList();
            return merge(approved,Map.of("clarification_candidates",candidates));
        }
        return approved;
    }

    private Map<String,Object> answerCurrent(Map<String,Object> notice,List<Map<String,Object>> docs,String signature,int version,
                                             String question,String building,String date) {
        long id=number(notice,"id");
        var askedBuildings=buildings(DATE.matcher(question).replaceAll(" "));
        if(askedBuildings.size()>1) return followup("one_building");
        if(!askedBuildings.isEmpty() && !building.isEmpty() && !buildings(building).equals(askedBuildings))
            return followup("other_building");
        if(RELATIVE.matcher(question).find() || !askedDate(question,date).equals(date)) return followup("other_date");
        String effectiveBuilding=askedBuildings.isEmpty()?building:askedBuildings.iterator().next();

        // Corrections may require verification, but their text never leaves the current notice scope for this model call.
        var intents=intents(question);
        var scoped=scopeRules(docs,intents);
        var group=NoticeRules.resolve(scoped,effectiveBuilding,date);
        if(Boolean.TRUE.equals(group.get("correction_review_required")) && notice.get("parent_notice_id")==null)
            return merge(group,Map.of("basis","staff_approved"));
        var available=List.of(notice);
        var resolved=NoticeRules.resolve(List.of(scoped.getFirst()),effectiveBuilding,date);
        if(Set.of("unknown","select_building","conflict").contains(string(resolved,"status")))
            return merge(resolved,Map.of("basis","staff_approved"));
        if(docs.size()>1 && supersedesCurrent(notice,group,resolved,question))
            return followup("correction_review");
        var rows=maps(resolved.get("rows"));
        if(effectiveBuilding.isEmpty()&&!rows.isEmpty()) effectiveBuilding=string(rows.get(0),"building");
        var exact=GroundedAnswers.explicit(available,intents,effectiveBuilding,date,question);
        if(!exact.followup().isEmpty()) return followup(exact.followup());
        boolean formRule = formEvidenceRequired(intents);
        if(formRule && exact.citations().isEmpty()) return fallback(notice);
        var cached=history.cached(id,version,signature,question,building,date);
        var cachedRefs=cached==null ? List.<Map<String,Object>>of() : maps(cached.get("citations"));
        if(cached!=null && "answered".equals(cached.get("status")) && !cachedRefs.isEmpty()
            && cachedRefs.stream().allMatch(c -> number(c,"notice_id")==id && number(c,"version")==version)) {
            // Cached evidence is still useful, but re-render explicit answers from the current original.
            // This keeps historical records intact without replaying a stale, long presentation.
            if(intents.isEmpty()) {
                String priorText=cachedRefs.stream().map(ref -> string(ref,"text")).distinct().collect(Collectors.joining("\n"));
                if(priorText.equals(cached.get("answer"))) {
                    String concise=cachedRefs.stream().map(ref -> ConciseAnswers.general(string(ref,"text"))).distinct().collect(Collectors.joining("\n"));
                    return merge(cached,Map.of("answer",concise));
                }
                return cached;
            }
            if(!exact.citations().isEmpty() && cachedRefs.size()==exact.citations().size()
                && cachedRefs.stream().allMatch(ref -> exact.citations().stream().anyMatch(actual ->
                    sameParagraph(ref,actual) && string(ref,"text").equals(string(actual,"text")))))
                return merge(cached,answered(exact.answer(),exact.citations()));
        }
        if(model.configured()) limits.check("provider","all",30);
        var candidates=questionSources(available,rows);
        var result=model.callQuestion(DeepSeek.SYSTEM
            +"仅从当前公告选取明确且直接回答问题的连续原文。rules 表示当日且所选楼栋的已核准安排。"
            +"不要把知识、其他通知内容或推断引入答案。资料不足输出 answerable:false；"
            +"条件不明确输出 needs_clarification:true；其余输出 answerable:true 和 citations。",
            Map.of("documents",candidates,"question",question,"conditions",Map.of("target_date",date,"building",effectiveBuilding)));
        return verifyAnswer(result,candidates,available,exact,intents,notice,effectiveBuilding);
    }

    private static boolean formEvidenceRequired(List<Intent> intents) {
        return intents.contains(Intent.REISSUE) || intents.contains(Intent.PROXY_FORM);
    }

    static List<Map<String,Object>> scopeRules(List<Map<String,Object>> docs,List<Intent> intents) {
        boolean proxyForm = intents.contains(Intent.PROXY_FORM);
        if(!proxyForm && !intents.contains(Intent.REISSUE)) return docs;
        var fields=new HashSet<>(REISSUE_FIELDS);
        intents.forEach(intent -> fields.add(intent.field));
        var scoped=new ArrayList<Map<String,Object>>();
        for(var doc:docs) {
            var rules=maps(doc.get("rules"));
            var relevant=rules.stream().filter(rule -> fields.contains(string(rule,"field"))
                || Intent.REISSUE.evidence.matcher(string(rule,"value")).find()
                || (proxyForm ? !reissueDocuments(string(rule,"value")).isEmpty()
                    : string(rule,"value").contains("登记台"))).toList();
            if(scoped.isEmpty() || rules.isEmpty() || !relevant.isEmpty())
                scoped.add(merge(doc,Map.of("rules",relevant)));
        }
        return scoped;
    }

    private boolean supersedesCurrent(Map<String,Object> notice,Map<String,Object> group,Map<String,Object> current,String question) {
        var needed=intents(question).stream().map(intent -> intent.field).filter(field -> !field.isEmpty()).toList();
        if(Set.of("select_building","conflict","unknown").contains(string(group,"status"))) return true;
        for(var row:maps(group.get("rows"))) {
            if(!needed.isEmpty() && !needed.contains(string(row,"field"))) continue;
            var source=reference(row);
            if(number(source,"notice_id")!=number(notice,"id") &&
                (needed.isEmpty() || maps(current.get("rows")).stream().anyMatch(old -> old.get("field").equals(row.get("field")))))
                return true;
        }
        return false;
    }

    private Map<String,Object> verifyAnswer(DeepSeek.Result result,List<Map<String,Object>> modelSources,List<Map<String,Object>> originals,
                                           GroundedAnswers.Answer exact,List<Intent> intents,Map<String,Object> notice,String building) {
        if(!"received".equals(result.status())) return status(result.status());
        var output=result.output();
        if(output.path("needs_clarification").isBoolean() && output.path("needs_clarification").asBoolean()) return status("needs_clarification");
        if(output.path("answerable").isBoolean() && !output.path("answerable").asBoolean()) return fallback(notice);
        try {
            if(!output.path("answerable").isBoolean()) throw new IllegalArgumentException();
            var references=citations(output.path("citations"),modelSources);
            if(!intents.isEmpty()) {
                if(exact.citations().isEmpty()) return fallback(notice);
                if(references.stream().noneMatch(ref -> exact.citations().stream().anyMatch(actual -> sameParagraph(ref,actual)
                    && (!formEvidenceRequired(intents) || overlappingQuotes(ref,actual)))))
                    return status("invalid_evidence");
                return answered(exact.answer(),exact.citations());
            }
            var verified=references.stream().map(ref -> wholeParagraph(ref,originals)).distinct().toList();
            String ambiguity=GroundedAnswers.ambiguity(verified,building);
            if(!ambiguity.isEmpty()) return followup(ambiguity);
            String text=verified.stream().map(ref -> ConciseAnswers.general(string(ref,"text"))).distinct().collect(Collectors.joining("\n"));
            return answered(text,verified);
        } catch(IllegalArgumentException invalid) { return status("invalid_evidence"); }
    }

    private Map<String,Object> wholeParagraph(Map<String,Object> reference,List<Map<String,Object>> documents) {
        for(var document:documents) {
            if(number(document,"id")!=number(reference,"notice_id") || number(document,"version")!=number(reference,"version")) continue;
            for(var paragraph:maps(document.get("paragraphs"))) {
                if(number(paragraph,"number")==number(reference,"paragraph"))
                    return merge(reference,Map.of("text",string(paragraph,"text")));
            }
        }
        throw new IllegalArgumentException();
    }

    private boolean sameParagraph(Map<String,Object> a,Map<String,Object> b) {
        return number(a,"notice_id")==number(b,"notice_id") && number(a,"version")==number(b,"version")
            && number(a,"paragraph")==number(b,"paragraph");
    }

    private boolean overlappingQuotes(Map<String,Object> a,Map<String,Object> b) {
        String first=string(a,"text");
        String second=string(b,"text");
        return first.contains(second) || second.contains(first);
    }

    private Map<String,Object> fallback(Map<String,Object> notice) {
        var matcher=PHONE.matcher(string(notice,"body"));
        String phone=matcher.find()?matcher.group(1):configuredPhone;
        String message=phone.isEmpty()?GroundedAnswers.REFUSAL:
            "这份通知未说明这个问题，请拨打社区咨询电话 "+phone+" 核实。";
        return merge(status("unanswered"),Map.of("message",message,"contact_phone",phone));
    }

    private static Map<String,Object> answered(String answer,List<Map<String,Object>> references) {
        return Map.of("status","answered","answer",answer,"citations",references,"message","");
    }

    private static Map<String,Object> followup(String code) {
        return merge(status("needs_clarification"),Map.of("message",GroundedAnswers.FOLLOWUPS.get(code)));
    }

    @SuppressWarnings("unchecked")
    private static Map<String,Object> reference(Map<String,Object> row) { return (Map<String,Object>)row.get("citation"); }

    static List<Map<String,Object>> questionSources(List<Map<String,Object>> docs,List<Map<String,Object>> rows) {
        var filtered=new ArrayList<Map<String,Object>>();
        for(var doc:docs) {
            var ruled=new HashSet<Long>();
            for(var rule:maps(doc.get("rules"))) ruled.add(number(rule,"paragraph"));
            var selected=new ArrayList<Map<String,Object>>();
            for(var row:rows) {
                var ref=reference(row);
                if(number(ref,"notice_id")==number(doc,"id") && number(ref,"version")==number(doc,"version")) {
                    selected.add(Map.of("field",row.get("field"),"value",row.get("value"),
                        "building",row.get("building"),"paragraph",ref.get("paragraph")));
                }
            }
            var paragraphs=new ArrayList<Map<String,Object>>();
            for(var paragraph:maps(doc.get("paragraphs"))) if(!ruled.contains(number(paragraph,"number"))) paragraphs.add(paragraph);
            for(var rule:selected) paragraphs.add(Map.of("number",rule.get("paragraph"),"text",rule.get("value")));
            filtered.add(Map.of("id",doc.get("id"),"version",doc.get("version"),"title",doc.get("title"),
                "paragraphs",paragraphs,"rules",selected));
        }
        return List.copyOf(filtered);
    }

    static Map<String,Object> status(String status) {
        return Map.of("status",status,"citations",List.of(),"message",DeepSeek.MESSAGES.getOrDefault(status,""));
    }

    @SafeVarargs static Map<String,Object> merge(Map<String,Object>... maps) {
        var result=new LinkedHashMap<String,Object>();
        for(var map:maps) result.putAll(map);
        return result;
    }

    private static ApiError stale() { return new ApiError(409,"公告或补充说明已更新，请刷新后再提问"); }
}
