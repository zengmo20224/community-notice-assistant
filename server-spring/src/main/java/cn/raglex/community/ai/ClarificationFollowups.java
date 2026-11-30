package cn.raglex.community.ai;

import cn.raglex.community.clarify.Clarifications;
import cn.raglex.community.shared.ApiError;
import cn.raglex.community.shared.Tokens;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;
import static cn.raglex.community.ai.Evidence.*;

final class ClarificationFollowups {
    private static final String PURPOSE="community-clarification-followup-v1";
    // Recognize the whole policy so added exceptions or changed prerequisites do not inherit these answers.
    private static final String MATERIAL="((?:(?![和及或、除免无不只需须也再并]).){1,15})";
    private static final Pattern POLICY=Pattern.compile(
        "家属(?:必须|须|需要)?(?:带上|携带|带齐)居民(?:本人|自己)的"+MATERIAL
            +"(?:和|及|以及)(?:代领家属|代领人|家属)(?:本人|自己)的"+MATERIAL
            +"[，,](?:才能|才可(?:以)?|即可|就能)(?:代领|代为领取)(登记表|体检登记表)。"
            +"体检(?:当天|当日)(?:仍须|仍需|必须|还是要)(?:由)?居民本人(?:到场|到场(?:参加)?体检|参加体检)。");
    private static final Pattern DOCUMENT=Pattern.compile("[\\p{IsHan}\\p{IsLatin}0-9]{0,14}(?:单|书|证|原件|复印件|卡|簿|本|表)");
    private static final String PROXY="(?:我(?:的)?(?:家属|家人|女儿|儿子|孩子|老伴)|家属|家人|她|他)";
    private static final Pattern PICKUP=Pattern.compile(
        "(?:那|请问)?"+PROXY+"(?:能不能|可不可以|能|可以)(?:帮我|替我|代我)?(?:代领|领|领取|拿)(?:登记表|体检登记表|表)?(?:吗|么|不)?");
    private static final Pattern ID_CARD=Pattern.compile(
        "(?:那|所以|请问)?(?:她|他|家属|代领人|代领|我(?:的)?(?:女儿|儿子|孩子))(?:得|要|需要|应该|还要)?"
            +"(?:带|带上|携带)(?:谁|哪位|哪个人)的身份证(?:原件)?(?:呢|呀|啊|吗)?");
    private static final String EXAM_DAY="(?:体检当天|体检那天|做体检的时候)";
    private static final Pattern ATTENDANCE=Pattern.compile(
        "(?:那|所以|请问)?(?:我(?:本人)?"+EXAM_DAY+"|"+EXAM_DAY+"我(?:本人)?)(?:还|仍然?)?"
            +"(?:要不要|用不用|要|得|需要|必须)(?:自己|亲自|本人)?(?:去|到场|来)(?:吗|么|呢|呀|啊)?");
    private final Tokens tokens;
    private final Clarifications clarifications;

    ClarificationFollowups(Tokens tokens,Clarifications clarifications) {
        this.tokens=tokens;
        this.clarifications=clarifications;
    }

    record Scope(Long user,long notice,int version,String signature,String lifecycle,String building,String date) {
        Map<String,Object> payload() {
            return Map.of("user",user,"notice",notice,"version",version,"source",signature,"lifecycle",lifecycle,
                "building",building,"date",date);
        }
    }

    enum Relationship {
        UNSPECIFIED("代领人"), DAUGHTER("您女儿"), SON("您儿子"), CHILD("您孩子"), SPOUSE("您老伴");
        final String label;
        Relationship(String label) { this.label=label; }

        static Relationship from(String question,Relationship inherited) {
            if(question.contains("女儿")) return DAUGHTER;
            if(question.contains("儿子")) return SON;
            if(question.contains("孩子")) return CHILD;
            if(question.contains("老伴")) return SPOUSE;
            if(question.contains("家属") || question.contains("家人")
                || question.matches("^(?:那|所以|请问)?(?:代领人|代领).*")) return UNSPECIFIED;
            return inherited;
        }

        boolean conflicts(String question) {
            return question.contains("她") && this==SON || question.contains("他") && this==DAUGHTER;
        }
    }

    record Turn(Map<String,Object> result,Relationship relationship) {}

    record Policy(String residentMaterial,String proxyMaterial,String form) {
        static Policy from(String text) {
            var matcher=POLICY.matcher(text);
            if(!matcher.matches() || !DOCUMENT.matcher(matcher.group(1)).matches()
                || !DOCUMENT.matcher(matcher.group(2)).matches()) return null;
            return new Policy(matcher.group(1),matcher.group(2),matcher.group(3));
        }
    }

    Map<String,Object> next(Scope scope,Map<String,Object> response,Relationship relationship) {
        if(scope.user()==null || !"answered".equals(response.get("status"))
            || !(response.get("clarification") instanceof Map<?,?> item)
            || Policy.from(Objects.toString(item.get("answer"),""))==null) return Map.of();
        return Map.of("followup_token",tokens.sign(PURPOSE,NoticeQuestions.merge(scope.payload(),Map.of(
            "clarification_id",item.get("id"),"revision",fingerprint(item),"relationship",relationship.name())),Duration.ofMinutes(10)));
    }

    Turn answer(Scope scope,String token,String rawQuestion) {
        var parsed=tokens.verify(PURPOSE,token);
        if(scope.user()==null || scope.payload().entrySet().stream()
            .anyMatch(entry -> !entry.getValue().toString().equals(string(parsed,entry.getKey())))) throw stale();
        long clarificationId=number(parsed,"clarification_id");
        var current=current(clarifications,scope.notice(),clarificationId,string(parsed,"revision"));
        if(number(current,"notice_id")!=scope.notice() || number(current,"version")!=scope.version()) throw stale();
        var policy=Policy.from(string(current,"answer"));
        if(policy==null) throw stale();

        String question=rawQuestion.strip().replaceAll("[？?。！!]+$","").replaceFirst("^(那|所以|请问)[，,]","$1");
        var inherited=Relationship.valueOf(string(parsed,"relationship"));
        var relationship=Relationship.from(question,inherited);
        if(relationship.conflicts(question)) return new Turn(NoticeQuestions.merge(NoticeQuestions.status("needs_clarification"),
            Map.of("message","请确认这次是哪位家属帮您代领。")),relationship);
        String answer=wording(question,policy,relationship);
        if(answer.isEmpty()) return new Turn(NoticeQuestions.status("unanswered"),relationship);
        return new Turn(Map.of("status","answered","answer",answer,"basis","staff_clarification","message","",
            "clarification_id",clarificationId,"clarification",current,"citations",current.get("citations"),
            "clarification_followup",true),relationship);
    }

    static boolean needsContext(String question) {
        return question.matches("^(?:那|所以|请问)?[，,]?(?:她|他)(?:本人)?(?:还|也|就|到底|先)?(?:要|得|需要|应该|能|可以|带|来|领).+$")
            || question.matches("^(?:那|所以|请问)?[，,]?(?:要|得|需要)?(?:带|携带)(?:谁|哪位|哪个人)的身份证.*");
    }

    static boolean startsNewTopic(String question) {
        return question.matches("^(?:请问)?[，,]?(?:老年人|居民)?体检(?:是)?(?:在(?:哪|什么地方)|地点|地址|几点|什么时候|哪天|咨询电话|在哪儿).*$");
    }

    private static String wording(String question,Policy policy,Relationship relationship) {
        String proxy=relationship.label;
        String ownDocument=proxy+"自己的"+policy.proxyMaterial();
        if(PICKUP.matcher(question).matches())
            return "可以。"+proxy+"带上您的"+policy.residentMaterial()+"和"+ownDocument+"，就能帮您领"+policy.form()+"。";
        if(ID_CARD.matcher(question).matches() && policy.proxyMaterial().startsWith("身份证"))
            return "要带"+ownDocument+"，还要带您的"+policy.residentMaterial()+"。";
        if(ATTENDANCE.matcher(question).matches())
            return "要去。"+policy.form()+"可以请家属代领，体检当天您本人必须到场。";
        return "";
    }
    static Map<String,Object> current(Clarifications clarifications,long notice,long clarification,String revision) {
        Map<String,Object> item;
        try { item=clarifications.published(notice,clarification); }
        catch(ApiError unavailable) { throw stale(); }
        if(!revision.equals(fingerprint(item))) throw stale();
        var matched=clarifications.match(notice,Map.of("building",string(item,"building"),
            "target_date",string(item,"target_date")),string(item,"standard_question"));
        if(matched==null || !"answered".equals(matched.get("status"))
            || number(matched,"clarification_id")!=clarification) throw stale();
        return item;
    }

    static String fingerprint(Map<?,?> item) {
        try {
            var sha=MessageDigest.getInstance("SHA-256");
            for(String field:new String[]{"answer","title","standard_question","building","target_date","published_at"}) {
                sha.update(Objects.toString(item.get(field),"").getBytes(StandardCharsets.UTF_8));
                sha.update((byte)0);
            }
            return HexFormat.of().formatHex(sha.digest());
        } catch(NoSuchAlgorithmException unavailable) { throw new IllegalStateException(unavailable); }
    }

    private static ApiError stale() { return new ApiError(409,"正式补充说明已更新，请重新提问"); }
}
