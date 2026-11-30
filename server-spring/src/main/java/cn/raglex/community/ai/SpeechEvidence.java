package cn.raglex.community.ai;

import cn.raglex.community.clarify.Clarifications;
import cn.raglex.community.lifecycle.ServiceLifecycle;
import cn.raglex.community.notice.NoticeRules;
import cn.raglex.community.shared.*;
import java.time.Duration;
import java.util.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import static cn.raglex.community.ai.Evidence.*;

@Service
public class SpeechEvidence {
    private static final String PURPOSE="community-verified-speech-v1";
    private final Tokens tokens;
    private final PublicSources sources;
    private final SeniorBriefs briefs;
    private final Clarifications clarifications;
    private ServiceLifecycle lifecycle;
    private int utcOffset = 8;

    public SpeechEvidence(Tokens tokens,PublicSources sources,SeniorBriefs briefs,Clarifications clarifications) {
        this.tokens=tokens; this.sources=sources; this.briefs=briefs; this.clarifications=clarifications;
    }

    @Autowired
    void lifecycle(ServiceLifecycle service,@Value("${COMMUNITY_UTC_OFFSET:8}") int offset) {
        this.lifecycle=service;
        this.utcOffset=offset;
    }

    public Map<String,Object> fields(long id,int version,String signature,Map<String,Object> response) {
        String answer=string(response,"answer");
        if (!"answered".equals(response.get("status")) || answer.isBlank() || answer.getBytes(java.nio.charset.StandardCharsets.UTF_8).length>10000
            || maps(response.get("citations")).isEmpty() || Clarifications.hasPrivateText(answer)) return Map.of();
        var payload=new LinkedHashMap<String,Object>(Map.of("answer",answer));
        if(response.get("clarification_id")!=null) payload.put("clarification_id",response.get("clarification_id"));
        if(Boolean.TRUE.equals(response.get("clarification_followup")) && response.get("clarification") instanceof Map<?,?> item)
            payload.put("clarification_revision",ClarificationFollowups.fingerprint(item));
        if(response.get("lifecycle_signature") instanceof String expected) {
            if(!expected.equals(signatureFor(id))) return Map.of();
            payload.put("lifecycle_signature",expected);
        }
        return Map.of("speech_token",sign(id,version,signature,payload));
    }

    public Map<String,Object> guideFields(long id,int version,String signature,String lifecycleSignature,
                                           String answer,List<Map<String,Object>> citations) {
        if(answer.isBlank() || citations.isEmpty() || Clarifications.hasPrivateText(answer)
            || !lifecycleSignature.equals(signatureFor(id))) return Map.of();
        return Map.of("speech_token",sign(id,version,signature,Map.of("answer",answer,
            "lifecycle_signature",lifecycleSignature,"approved_guide",true)));
    }

    Map<String,Object> message(long id,int version,String signature,String message) {
        return Map.of("message",message,"speech_notice_id",id,
            "speech_token",sign(id,version,signature,Map.of("answer",message)));
    }

    Map<String,Object> listing(List<Map<String,Object>> citations) {
        var refs=citations.stream().map(c -> Map.<String,Object>of("notice_id",c.get("notice_id"),
            "version",c.get("version"),"sources_signature",c.get("sources_signature"),
            "lifecycle_signature",signatureFor(number(c,"notice_id")),"speech_date",today())).toList();
        var first=refs.get(0);
        long id=number(first,"notice_id");
        return Map.of("speech_notice_id",id,"speech_token",sign(id,(int)number(first,"version"),
            string(first,"sources_signature"),Map.of("notice_list",refs)));
    }

    private String sign(long id,int version,String signature,Map<String,Object> extras) {
        var payload=new LinkedHashMap<>(extras);
        payload.put("notice_id",id);
        payload.put("version",version);
        payload.put("sources_signature",signature);
        payload.putIfAbsent("lifecycle_signature",signatureFor(id));
        payload.put("speech_date",today());
        return tokens.sign(PURPOSE,payload,Duration.ofMinutes(5));
    }

    public Map<String,Object> approvedCurrentBrief(long id, int version) {
        if (!signatureFor(id).isEmpty()) return Map.of();
        var brief = briefs.payload(id, false);
        if (!"approved".equals(brief.get("status")) || number(brief, "version") != version)
            return Map.of();
        String signature = string(brief, "sources_signature");
        String attempt = string(brief, "brief_hash");
        boolean extracted = "source_extract".equals(brief.get("intro_mode"));
        String text = string(brief, "intro_text");
        if (signature.isBlank() || attempt.isBlank() || text.isBlank() || Clarifications.hasPrivateText(text))
            return Map.of();
        var proof = new LinkedHashMap<String,Object>(Map.of("brief_attempt", attempt, "lifecycle_signature", "", "intro", true));
        if (extracted) proof.put("source_extract", true);
        String token = sign(id, version, signature, proof);
        if (!text.equals(validate(id, token))) return Map.of();
        return Map.of("speech_text", text, "speech_token", token, "current_brief", true,
            "intro_mode", brief.get("intro_mode"), "intro_points", brief.get("intro_points"));
    }

    public boolean isApprovedBrief(String token) {
        var parsed=tokens.verify(PURPOSE,token);
        return !Boolean.TRUE.equals(parsed.get("source_extract"))
            && (parsed.containsKey("brief_attempt") || Boolean.TRUE.equals(parsed.get("approved_guide")));
    }

    public record BriefPlayback(long version, String attempt, boolean intro) {}

    public BriefPlayback confirmedBriefPlayback(long id, String token) {
        var parsed = tokens.verify(PURPOSE, token);
        if (number(parsed, "notice_id") != id || !parsed.containsKey("brief_attempt")
            && !Boolean.TRUE.equals(parsed.get("brief_fallback"))) {
            throw new ApiError(400, "本次语音不是该通知的适老简版");
        }
        return new BriefPlayback(number(parsed, "version"), string(parsed, "brief_attempt"),
            Boolean.TRUE.equals(parsed.get("intro")));
    }
    public String validate(long id,String token) {
        var parsed=tokens.verify(PURPOSE,token);
        var doc=current(id,parsed);
        if (Boolean.TRUE.equals(parsed.get("brief_fallback")))
            return briefs.fallbackSpeech(doc,Boolean.TRUE.equals(parsed.get("intro")));
        if(parsed.containsKey("brief_attempt")) {
            if (doc.get("parent_notice_id")==null && !maps(doc.get("corrections")).isEmpty())
                throw stale();
            if (Boolean.TRUE.equals(parsed.get("intro"))) return briefs.approvedIntro(id,number(doc,"version"),
                string(parsed,"brief_attempt"),string(doc,"title"));
            return briefs.approvedSpeech(id,number(doc,"version"),string(parsed,"brief_attempt"));
        }
        if(parsed.containsKey("notice_list")) {
            var titles=new ArrayList<String>();
            for(var ref:maps(parsed.get("notice_list"))) titles.add(string(current(number(ref,"notice_id"),ref),"title"));
            return listText(titles);
        }
        if(parsed.get("clarification_id") instanceof Number clarificationId) {
            if(parsed.get("clarification_revision") instanceof String revision) {
                ClarificationFollowups.current(clarifications,id,clarificationId.longValue(),revision);
                return string(parsed,"answer");
            }
            try {
                var item=clarifications.published(id,clarificationId.longValue());
                if(!Objects.equals(item.get("answer"),parsed.get("answer"))) throw stale();
            } catch(ApiError exception) {
                throw new ApiError(409,"澄清已失效，请重新提问");
            }
        }
        return string(parsed,"answer");
    }

    private Map<String,Object> current(long id,Map<String,Object> parsed) {
        Map<String,Object> doc;
        try { doc=sources.notice(id); }
        catch(ApiError unavailable) { throw stale(); }
        if(number(parsed,"notice_id")!=id || number(parsed,"version")!=number(doc,"version")
            || !Objects.equals(parsed.get("sources_signature"),doc.get("sources_signature"))) throw stale();
        if (!string(parsed,"lifecycle_signature").equals(signatureFor(id))
            || parsed.containsKey("speech_date") && !today().equals(parsed.get("speech_date"))) throw stale();
        return doc;
    }

    private String signatureFor(long id) { return lifecycle == null ? "" : lifecycle.lifecycleSignature(id); }

    private String today() { return NoticeRules.targetDate("",utcOffset); }

    static String listText(List<String> titles) {
        var lines=new ArrayList<String>();
        for(int i=0;i<titles.size();i++) lines.add((i+1)+". "+titles.get(i));
        return String.join("\n",lines);
    }

    private static ApiError stale() { return new ApiError(409,"公告或来源已更新，请刷新后重新提问"); }
}




