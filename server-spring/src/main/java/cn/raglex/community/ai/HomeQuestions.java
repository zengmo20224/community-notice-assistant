package cn.raglex.community.ai;

import cn.raglex.community.clarify.Clarifications;
import cn.raglex.community.notice.NoticeRules;
import cn.raglex.community.shared.*;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.Duration;
import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import static cn.raglex.community.ai.Evidence.*;
import static cn.raglex.community.ai.AiRoutes.field;
import static cn.raglex.community.ai.NoticeQuestions.*;
import static cn.raglex.community.ai.QuestionLanguage.*;
import static cn.raglex.community.ai.GroundedAnswers.*;

@Service
class HomeQuestions {
    private static final String PURPOSE="community-question-context-v1";
    private static final Pattern ANY=Pattern.compile("\\S");
    private final PublicSources sources;
    private final Tokens tokens;
    private final SpeechEvidence speech;
    private final Clarifications clarifications;
    private final DeepSeek model;
    private final Limits limits;
    private final int offset;
    private final StatusQuestions serviceStatus;

    HomeQuestions(PublicSources sources,Tokens tokens,SpeechEvidence speech,Clarifications clarifications,
        DeepSeek model,Limits limits,StatusQuestions serviceStatus,@Value("${COMMUNITY_UTC_OFFSET:8}") int offset) {
        this.sources=sources; this.tokens=tokens; this.speech=speech; this.clarifications=clarifications;
        this.model=model; this.limits=limits; this.offset=offset; this.serviceStatus=serviceStatus;
    }

    Map<String,Object> answer(JsonNode data) {
        String question=field(data,"question",500,"问题",true);
        if(Clarifications.hasPrivateText(question)) return merge(status("redaction_required"),Map.of("message","请移除个人信息后再提问。"));
        if(personalStatus(question)) return merge(status("unanswered"),Map.of("message",personalStatusRefusal(question),"personal_status",true));
        var previous=previous(field(data,"context_token",1024,"问答上下文",false));
        var intents=intents(question);
        var bases=sources.list().stream().filter(doc -> doc.get("parent_notice_id")==null).toList();
        if(intents.isEmpty() && LIST.matcher(question).find()) return listing(bases,question);
        var ordinal=ORDINAL.matcher(question);
        boolean picksOrdinal=ordinal.find();
        var selected=picksOrdinal ? ordinal(bases,previous,numeral(ordinal.group(1))) : select(bases,question,previous,!intents.isEmpty() || StatusQuestions.asksStatus(question));
        if(selected==null) return status("unanswered");
        return answerSelected(number(selected,"id"),question,intents,picksOrdinal,previous);
    }

    private Map<String,Object> answerSelected(long id,String question,List<Intent> intents,boolean picksOrdinal,Map<String,Object> previous) {
        var notice=sources.notice(id);
        var docs=sources.documents(id);
        if(!sources.signature(id).equals(notice.get("sources_signature"))) throw stale();
        int version=(int)number(notice,"version");
        String signature=string(notice,"sources_signature");
        boolean sameNotice=previous.get("id") instanceof Number old && old.longValue()==id;
        boolean current=sameNotice && signature.equals(previous.get("sources_signature"));
        var names=buildings(DATE.matcher(question).replaceAll(" "));
        String building=names.size()==1 ? names.iterator().next():current?string(previous,"building"):"";
        String today=NoticeRules.targetDate("",offset);
        String dateCondition=askedDate(question,question.contains("今天")?today:current?string(previous,"target_date"):"");
        String day=dateCondition.isEmpty()?today:dateCondition;
        var context=context(id,version,signature,building,dateCondition,previous);
        if(names.size()>1) return followup(id,version,signature,"one_building",context);
        if(RELATIVE.matcher(question).find()) return followup(id,version,signature,"other_date",context);
        String stamp=serviceStatus.stamp(id);
        var override=serviceStatus.override(id,question,building,day,stamp);
        if(override!=null) return respond(id,version,signature,context,override,stamp);
        var approved=clarifications.match(id,Map.of("version",version,"sources_signature",signature,
            "building",building,"target_date",dateCondition),question);
        if(approved!=null) {
            var response=new LinkedHashMap<>(approved);
            response.put("citations",scope(maps(approved.get("citations")),id,signature));
            return respond(id,version,signature,context,response,stamp);
        }
        var exact=explicit(intents.contains(Intent.PROXY_FORM) ? scopeRules(docs,intents) : docs,intents,building,day,question);
        if(!exact.followup().isEmpty()) return followup(id,version,signature,exact.followup(),context);
        var citations=exact.citations();
        String answer=exact.answer();
        boolean plain=docs.size()==1 && maps(docs.get(0).get("rules")).isEmpty();
        if(citations.isEmpty() && intents.isEmpty() && plain) {
            if(picksOrdinal) citations=original(docs,ANY,building,3);
            else if(model.configured()) {
                var extract=extract(docs,question);
                if(!sources.signature(id).equals(signature)) throw stale();
                if(!"answered".equals(extract.get("status")) && !"unanswered".equals(extract.get("status"))) return merge(extract,context);
                citations=maps(extract.get("citations"));
            }
            String ambiguity=ambiguity(citations,building);
            if(!ambiguity.isEmpty()) return followup(id,version,signature,ambiguity,context);
        }
        if(citations.isEmpty()) return merge(status("unanswered"),context,speech.message(id,version,signature,REFUSAL));
        if(answer.isEmpty())
            answer=citations.stream().map(c -> ConciseAnswers.general(string(c,"text"))).distinct().collect(Collectors.joining("\n"));
        return respond(id,version,signature,context,Map.of("status","answered","answer",answer,
            "citations",scope(citations,id,signature),"message",""),stamp);
    }

    private Map<String,Object> respond(long id,int version,String signature,Map<String,Object> context,Map<String,Object> result,String stamp) {
        serviceStatus.verify(id,stamp);
        result=merge(result,Map.of("lifecycle_signature",stamp));
        if(!sources.signature(id).equals(signature)) throw stale();
        var spoken=speech.fields(id,version,signature,result);
        return merge(status(string(result,"status")),context,result,spoken,spoken.isEmpty()?Map.of():Map.of("speech_notice_id",id));
    }

    private Map<String,Object> extract(List<Map<String,Object>> docs,String question) {
        var document=docs.get(0);
        var selected=new ArrayList<Map<String,Object>>();
        int chars=0;
        for(var paragraph:maps(document.get("paragraphs"))) {
            chars+=string(paragraph,"text").length()+100;
            if(chars>32000) break;
            selected.add(paragraph);
        }
        if(selected.isEmpty()) return status("context_too_large");
        var limited=List.of(merge(document,Map.of("paragraphs",selected)));
        limits.check("provider","all",30);
        var result=model.callQuestion(DeepSeek.SYSTEM+"只选原文明确回答问题的段落，不能扩写。资料不够时 answerable:false。"
            +"输出 answerable:true 和 citations。",Map.of("documents",limited,"question",question));
        if(!"received".equals(result.status())) return status(result.status());
        var output=result.output();
        if(!output.path("answerable").isBoolean() || !output.path("answerable").asBoolean()) return status("unanswered");
        try {
            var verified=citations(output.path("citations"),limited).stream().map(c -> {
                String exact=selected.stream().filter(part -> number(part,"number")==number(c,"paragraph"))
                    .map(part -> string(part,"text")).findFirst().orElseThrow();
                return merge(c,Map.of("text",exact));
            }).distinct().toList();
            return merge(status("answered"),Map.of("citations",verified));
        } catch(IllegalArgumentException invalid) { return status("invalid_evidence"); }
    }

    private Map<String,Object> listing(List<Map<String,Object>> rows,String question) {
        String query=normalize(question.replaceAll("社区|最近|当前|现有|有哪些|哪些|有什么|什么|列出|看看|发布了|请问|通知|公告|安排|活动",""));
        var list=new ArrayList<Map<String,Object>>();
        var titles=new ArrayList<String>();
        var ids=new ArrayList<Long>();
        for(var row:rows) {
            if(!query.isEmpty() && score(row,query,true)==0) continue;
            long id=number(row,"id");
            var notice=sources.notice(id);
            var citation=original(List.of(notice),ANY,"",1);
            if(citation.isEmpty()) continue;
            list.add(scope(citation,id,string(notice,"sources_signature")).get(0));
            titles.add(string(notice,"title"));
            ids.add(id);
            if(list.size()==8) break;
        }
        if(list.isEmpty()) return status("unanswered");
        String answer=SpeechEvidence.listText(titles);
        String token=tokens.sign(PURPOSE,Map.of("candidates",ids),Duration.ofHours(1));
        return merge(status("answered"),Map.of("answer",answer,"citations",list,"context_token",token),
            Clarifications.hasPrivateText(answer)?Map.of():speech.listing(list));
    }

    private Map<String,Object> select(List<Map<String,Object>> rows,String question,Map<String,Object> previous,boolean hasIntent) {
        String query=topic(question);
        int maximum=rows.stream().mapToInt(row -> score(row,query,false)).max().orElse(0);
        var matches=rows.stream().filter(row -> maximum>0 && score(row,query,false)==maximum).toList();
        if(matches.size()==1) return matches.get(0);
        if(query.isEmpty() && previous.get("id") instanceof Number id) {
            var prior=rows.stream().filter(doc -> number(doc,"id")==id.longValue()).findFirst();
            if(prior.isPresent()) return prior.get();
        }
        if(matches.isEmpty() && query.length()>=2) {
            var inBody=rows.stream().filter(row -> normalize(string(sources.notice(number(row,"id")),"body")).contains(query)).limit(2).toList();
            if(inBody.size()==1) return inBody.get(0);
        }
        return rows.size()==1 && hasIntent && query.isEmpty() ? rows.get(0) : null;
    }

    private static int score(Map<String,Object> row,String query,boolean listing) {
        if(query.length()<2) return 0;
        var terms=new ArrayList<>(List.of(term(string(row,"title")),term(string(row,"topic"))));
        if(listing) terms.addAll(List.of(normalize(string(row,"title")),normalize(string(row,"category")),
            normalize(string(row,"topic")),normalize(string(row,"audience"))));
        return terms.stream().mapToInt(label -> label.equals(query)?2:label.contains(query)?1:0).max().orElse(0);
    }

    private static Map<String,Object> ordinal(List<Map<String,Object>> rows,Map<String,Object> previous,int ordinal) {
        if(!(previous.get("candidates") instanceof List<?> ids) || ordinal<1 || ordinal>ids.size()) return null;
        long id=((Number)ids.get(ordinal-1)).longValue();
        return rows.stream().filter(row -> number(row,"id")==id).findFirst().orElse(null);
    }

    private Map<String,Object> previous(String token) {
        if(token.isEmpty()) return Map.of();
        try { return tokens.verify(PURPOSE,token); }
        catch(ApiError invalid) { throw new ApiError(409,"问答上下文已失效，请重新输入通知主题"); }
    }

    private Map<String,Object> context(long id,int version,String signature,String building,String day,Map<String,Object> previous) {
        return Map.of("context_token",tokens.sign(PURPOSE,Map.of("id",id,"version",version,"sources_signature",signature,
            "building",building,"target_date",day,"candidates",previous.getOrDefault("candidates",List.of())),Duration.ofHours(1)));
    }

    private Map<String,Object> followup(long id,int version,String signature,String key,Map<String,Object> context) {
        return merge(status("needs_clarification"),context,speech.message(id,version,signature,FOLLOWUPS.get(key)));
    }

    private static ApiError stale() { return new ApiError(409,"公告或来源已更新，请刷新后重新提问"); }
}
