package cn.raglex.community.ai;

import cn.raglex.community.notice.NoticeRules;
import java.util.*;
import java.util.regex.Pattern;
import static cn.raglex.community.ai.Evidence.*;
import static cn.raglex.community.ai.QuestionLanguage.*;

final class GroundedAnswers {
    record Answer(String followup,String answer,List<Map<String,Object>> citations) {}
    private static final Answer UNKNOWN=new Answer("","",List.of());
    private static final Pattern SENTENCE=Pattern.compile("[^。！？!?\\r\\n]+[。！？!?]*");
    private static final Map<String,String> LABELS=Map.of("time","时间","place","地点","materials","材料");
    static final Map<String,String> FOLLOWUPS=Map.of(
        "select_building","请先选择楼栋，再查看适用的办理安排。",
        "conflict","现有办理安排有冲突，请查看原文或向社区工作人员核实。",
        "correction_review","这条通知有更正，请查看更正原文或向社区核实当前安排。",
        "mixed_paragraph","这段原文同时写了多个楼栋的安排，请查看原文或向社区工作人员核实。",
        "one_building","请先选择要查询的一个楼栋。",
        "reissue_document","请说明您想补领哪一种材料。",
        "other_date","请确认办理日期，再重新提问。",
        "other_building","请核对所选楼栋，再重新提问。");
    static final String REFUSAL="这份通知未说明这个问题，请查阅原文或向工作人员核实。";
    private GroundedAnswers() {}

    static Answer explicit(List<Map<String,Object>> documents,List<Intent> intents,String building,String day,String question) {
        if(intents.isEmpty()) return UNKNOWN;
        var fields=new HashSet<String>();
        for(var doc:documents) for(var rule:maps(doc.get("rules"))) fields.add(string(rule,"field"));
        var chosen=new HashMap<String,Map<String,Object>>();
        boolean scheduled=intents.stream().anyMatch(i -> fields.contains(i.field));
        if (documents.size()>1 || scheduled) {
            var resolved=NoticeRules.resolve(documents,building,day);
            if(Boolean.TRUE.equals(resolved.get("correction_review_required"))) return followup("correction_review");
            String status=string(resolved,"status");
            if(Set.of("select_building","conflict").contains(status)) return followup(status);
            if(!"matched".equals(status)) return UNKNOWN;
            for(var row:maps(resolved.get("rows"))) chosen.put(string(row,"field"),row);
        }
        var answers=new LinkedHashSet<String>();
        var citations=new LinkedHashSet<Map<String,Object>>();
        for(Intent intent:intents) {
            if(fields.contains(intent.field)) {
                var row=chosen.get(intent.field);
                if(row==null) return UNKNOWN;
                @SuppressWarnings("unchecked")
                var citation=(Map<String,Object>)row.get("citation");
                String quote=string(citation,"text");
                if("materials".equals(intent.field) || QUALIFIED.matcher(quote).find()) {
                    if(buildings(quote).size()>1) return followup("mixed_paragraph");
                    answers.add(ConciseAnswers.paragraph(quote,intent,intents));
                } else answers.add(string(row,"building")+"的"+LABELS.get(intent.field)+"为"+string(row,"value")+"。");
                citations.add(citation);
            } else if(documents.size()==1) {
                var found=original(documents,intent.evidence,building,12);
                if(found.isEmpty()) return UNKNOWN;
                String ambiguity=ambiguity(found,building);
                if(!ambiguity.isEmpty()) return followup(ambiguity);
                if(intent==Intent.REISSUE || intent==Intent.PROXY_FORM) {
                    var requested=reissueDocuments(question);
                    if(requested.size()!=1) return followup("reissue_document");
                    if(intent==Intent.REISSUE && !intents.contains(Intent.PROXY_FORM)) {
                        found=found.stream().flatMap(ref -> ConciseAnswers.replacementClauses(string(ref,"text"),requested).stream()
                            .map(clause -> NoticeQuestions.merge(ref,Map.of("text",clause)))).toList();
                    } else {
                        found=found.stream()
                        .flatMap(ref -> SENTENCE.matcher(string(ref,"text")).results()
                            .map(match -> match.group().strip())
                            .filter(sentence -> intent.evidence.matcher(sentence).find()
                                && reissueDocuments(sentence).equals(requested)
                                && (intent != Intent.PROXY_FORM || !intents.contains(Intent.REISSUE)
                                    || Intent.REISSUE.evidence.matcher(sentence).find()))
                            .map(sentence -> NoticeQuestions.merge(ref,Map.of("text",sentence))))
                        .toList();
                    }
                }
                if(found.isEmpty()) return UNKNOWN;
                found.stream().map(item -> string(item,"text"))
                    .map(text -> intent==Intent.REISSUE ? ConciseAnswers.replacement(text) : ConciseAnswers.paragraph(text,intent,intents))
                    .forEach(answers::add);
                citations.addAll(found);
            } else return UNKNOWN;
        }
        if(!scheduled) {
            String ambiguity=ambiguity(List.copyOf(citations),building);
            if(!ambiguity.isEmpty()) return followup(ambiguity);
        }
        return new Answer("",String.join("\n",answers),citations.stream().limit(12).toList());
    }

    static List<Map<String,Object>> original(List<Map<String,Object>> docs,Pattern evidence,String building,int limit) {
        var found=new ArrayList<Map<String,Object>>();
        for(var doc:docs) for(var paragraph:maps(doc.get("paragraphs"))) {
            String text=string(paragraph,"text");
            if(!evidence.matcher(text).find()) continue;
            var mentioned=buildings(text);
            if(building.isEmpty() || mentioned.isEmpty() || mentioned.contains(building)) {
                found.add(citation(doc,number(paragraph,"number"),text));
                if(found.size()==limit) return List.copyOf(found);
            }
        }
        return List.copyOf(found);
    }

    static String ambiguity(List<Map<String,Object>> citations,String building) {
        var all=new HashSet<String>();
        for(var citation:citations) {
            var names=buildings(string(citation,"text"));
            if(!building.isEmpty() && names.size()>1) return "mixed_paragraph";
            all.addAll(names);
        }
        return building.isEmpty() && all.size()>1 ? "select_building" : "";
    }

    static Answer followup(String value) { return new Answer(value,"",List.of()); }

    static List<Map<String,Object>> scope(List<Map<String,Object>> citations,long id,String signature) {
        return citations.stream().map(c -> {
            var scoped=new LinkedHashMap<>(c);
            scoped.put("base_notice_id",id);
            scoped.put("sources_signature",signature);
            return (Map<String,Object>)scoped;
        }).toList();
    }
}
