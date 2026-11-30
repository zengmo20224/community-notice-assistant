package cn.raglex.community.ai;

import cn.raglex.community.shared.ApiError;
import java.time.*;
import java.util.*;
import java.util.regex.*;

public final class QuestionLanguage {
    enum Intent {
        REISSUE("", "补领|补办|补发|丢了|遗失|丢失",
            "补领|补办|补发|遗失.{0,40}(?:领取|领到)|丢失.{0,40}(?:领取|领到)"),
        PROXY_FORM("", "代[为替]?(?:补领|补办|领(?:取)?)|(?:家属|家人|子女|女儿|儿子|代办人|替我|替他|替她|帮我|委托)[^。！？]{0,26}(?:补领|补办|领取|领)|(?:补领|领取|领)[^。！？]{0,22}(?:家属代|家人代|本人亲自)",
            "代[为替]?(?:补领|补办|领(?:取)?)|(?:家属|家人|子女|女儿|儿子|他人|代办人)(?:(?:可以|可|须|需|应|不得|不能|不可|凭[^，。；！？]{1,12}|持[^，。；！？]{1,12}|前往|到场|在[^，。；！？]{1,12}|协助))*\\s*(?:补领|补办|领取)|(?:仅限本人|本人(?:必须|务必|须|应|需)?亲自)(?:办理|到场|现场)?(?:补领|补办|领取)"),
        PROXY("", "代办|替我|替他|替她|帮我办|代报名|代替|家人.*办|家属.*办",
            "代办|代为办理|代替|替办|代报名|本人.*(?:到场|亲自|现场办理)"),
        MATERIALS("materials", "(?:需要|要)?带(?:什么|啥)|携带|材料|证件|身份证|要带|需要带",
            "携带|准备.+(?:原件|复印件|凭证|资料|证件)|无须带|无需带|须带|带上|备齐"),
        PLACE("place", "(?:在|去)?(?:哪里|哪儿|哪边)|在哪|去哪|地点|地址|怎么走",
            "(?:地点|地址)(?:\\s*[：:]\\s*|\\s*(?:暂定在|设在|设于|位于|为|在|是)\\s*)[^，,。；;！？!?]+"
            +"|(?:在|于|前往|请到|请前往|须到|需到|统一到)[^，,。；;！？!?]{0,35}"
            +"(?:中心|大厅|服务站|驿站|活动室|办公室|会议室|教室|礼堂|号楼|医院|卫生院|诊所|广场|公园|连廊|学校|操场|小区|通道|门口|入口|窗口|登记台|[东南西北]门(?:内|外)?|[0-9一二三四五六七八九十]+(?:层|楼|室)|[A-Za-z甲乙丙丁]厅)"
            +"\\s*(?:举行|举办|开展|进行|办理|参加|报到|签到|登记|领取|集合|(?=[，,。；;！？!?]|$))"
            +"|(?:从|由|经)\\s*(?:[东南西北正侧后]门|[^，,。；;！？!?]{1,18}(?:入口|大门))\\s*(?:进入|入场|入内)"),
        TIME("time", "哪天|几号|几点|什么时候|啥时候|时间|何时|多久|几时|到几点",
            "时间|日期|[0-9]{1,2}月[0-9]{1,2}[日号]|[0-9]{1,2}[:：][0-9]{2}|每天|每周"),
        AUDIENCE("", "谁能|谁可以|哪些人|对象|年龄|几岁|资格|多大",
            "面向|参加对象|适用对象|年满|周岁|年龄|限于|仅限"),
        FEE("", "多少钱|收费|价格|费用|免费|交钱",
            "免费|不收取|不收费|免收|(?:费用|收费|价格|缴费|收费标准).{0,16}(?:[0-9]+[.．]?[0-9]*元|人民币)"),
        REGISTRATION("", "怎么报名|报名方式|报名渠道|要报名|要预约|怎么预约", "报名|预约|登记");
        final String field;
        final Pattern asked;
        final Pattern evidence;
        Intent(String field,String asked,String evidence) {
            this.field=field; this.asked=Pattern.compile(asked); this.evidence=Pattern.compile(evidence);
        }
    }

    static final Pattern LIST=Pattern.compile("哪些|什么(?:活动|通知|公告)|列出|看看|有什么");
    static final Pattern ORDINAL=Pattern.compile("第([一二两三四五六七八1-8])(?:个|条|项|份|则)");
    static final Pattern RELATIVE=Pattern.compile("明天|后天|昨天|下周|下星期|下个月");
    static final Pattern DATE=Pattern.compile("(?<![0-9])([0-9]{4})(?:-|年)([0-9]{1,2})(?:-|月)([0-9]{1,2})(?:日|号)?(?![0-9])");
    private static final Pattern BUILDING=Pattern.compile("((?<![0-9０-９])[0-9]{1,4}|[零〇一二两三四五六七八九十百千]{1,7})\\s*号\\s*楼");
    private static final Pattern NOISE=Pattern.compile("【[^】]+】|关于|的?通知|公告|通告|安排|请问|我想问|我想知道|咱们|我们|那(?:么|这|它)?|社区|居民|免费|请|活动|办理|这次|本次|这个|有什么|要|呢|吗");
    private static final Pattern PERSONAL_SUBJECT=Pattern.compile("我|本人|家人|家属|家里|孩子|妈妈|爸爸|爷爷|奶奶|老人");
    private static final Pattern REGISTRATION_STATUS=Pattern.compile(
        "(?:报名|预约|登记|申请).{0,10}(?:成功|通过|审核|结果|完成|确认|没)|(?:报上名|约上|登记上|入选|录取)|"
        +"(?:已经|是否|有没有|没).{0,6}(?:报名|预约|登记)|(?:报名|预约|登记)(?:了|了吗|没有|了没|没有吗)?$");
    private static final Pattern ELIGIBILITY=Pattern.compile(
        "(?:符合|够不够|满足|有没有|是否有|有).{0,8}(?:资格|条件)|(?:能不能|能否|可以).{0,6}(?:参加|体检|报名|预约)");
    private static final Pattern PUBLIC_PROCEDURE=Pattern.compile("(?:怎样|如何|怎么|在哪|到哪)(?:查(?:看|询)?|确认|知道|判断|报名|预约|登记|申请)");
    private static final Pattern PERSONAL_LOOKUP=Pattern.compile("帮我查|查一下|我的.{0,8}(?:结果|进度|状态)");
    private static final Pattern IMPLICIT_PERSONAL_STATUS=Pattern.compile(
        "^(?:请问|那|所以)*(?:(?:报名|预约|登记)(?:成功|通过|确认|完成)|报上名|约上|登记上)(?:了)?(?:吗|没有|没|呢)$");
    private static final Pattern REISSUE_DOCUMENT=Pattern.compile(
        "身份证|户口簿|户口本|护照|学生证|工作证|驾驶证|医保卡|社保卡|银行卡|门禁卡|登记表|申请表|报名表|预约单|通知单|准考证|居住证");
    static final Pattern QUALIFIED=Pattern.compile("仅|只限|除外|例外|如需|如果|若|时须|时需|代办|暂停|取消|延期|无需|无须|不必|不须|不需|不用|免带|不得|不能|必须|须携带|任选|二选一|自愿|可携带|不|未|无|勿|另行|只有|方可|才可|停办|临时|待定|以.{1,20}为准");

    private QuestionLanguage() {}

    public static boolean personalStatus(String question) {
        String text=normalize(question);
        if(PUBLIC_PROCEDURE.matcher(text).find() && !PERSONAL_LOOKUP.matcher(text).find()) return false;
        boolean personal=PERSONAL_SUBJECT.matcher(text).find();
        return IMPLICIT_PERSONAL_STATUS.matcher(text).matches()
            || (personal || PERSONAL_LOOKUP.matcher(text).find()) && REGISTRATION_STATUS.matcher(text).find()
            || personal && ELIGIBILITY.matcher(text).find();
    }

    public static boolean registrationStatus(String question) {
        String text = normalize(question);
        return personalStatus(question) && REGISTRATION_STATUS.matcher(text).find()
            && !ELIGIBILITY.matcher(text).find();
    }

    static Set<String> reissueDocuments(String text) {
        var documents=new LinkedHashSet<String>();
        REISSUE_DOCUMENT.matcher(text).results().forEach(match -> documents.add(match.group()));
        return documents;
    }

    static String personalStatusSubject(String question) {
        String text=normalize(question);
        if(ELIGIBILITY.matcher(text).find()) return "参加资格";
        if(text.contains("预约") || text.contains("约上")) return "预约结果";
        if(text.contains("报名") || text.contains("报上名")) return "报名结果";
        return "办理情况";
    }

    static List<Intent> intents(String question) {
        var matched=Arrays.stream(Intent.values()).filter(intent -> intent.asked.matcher(question).find()).toList();
        if (matched.contains(Intent.PROXY_FORM) && !reissueDocuments(question).isEmpty())
            return matched.stream().filter(intent -> intent != Intent.PROXY && intent != Intent.PLACE).toList();
        matched = matched.stream().filter(intent -> intent != Intent.PROXY_FORM).toList();
        // A place asked in the context of replacing a lost form is not the event venue.
        if(matched.contains(Intent.REISSUE)) return matched.stream().filter(intent -> intent!=Intent.PLACE).toList();
        return matched;
    }

    static String normalize(String text) { return text.replaceAll("[^\\p{IsHan}A-Za-z0-9]","").toLowerCase(Locale.ROOT); }
    static String term(String text) { return normalize(NOISE.matcher(text).replaceAll("")); }

    static String topic(String question) {
        String stripped=BUILDING.matcher(RELATIVE.matcher(DATE.matcher(question).replaceAll("")).replaceAll("")).replaceAll("");
        for (Intent intent:Intent.values()) stripped=intent.asked.matcher(stripped).replaceAll("");
        return term(stripped.replaceAll("今天|还能去|要不要去|还要去|能去|还办|暂停|恢复|取消|改期|女儿|儿子|家人|家属|能不能|能否|可以|怎么|结束|开始|参加|举行|进行",""))
            .replaceAll("^(?:的|就|去|能|还)+|(?:去|办|可|的|需|能|时)+$","");
    }

    static Set<String> buildings(String text) {
        var result=new LinkedHashSet<String>();
        BUILDING.matcher(text).results().forEach(match -> result.add(numeral(match.group(1))+"号楼"));
        return result;
    }

    static int numeral(String text) {
        if(text.matches("[0-9]+")) return Integer.parseInt(text);
        if(text.chars().noneMatch(c -> "十百千".indexOf(c)>=0)) {
            int result=0;
            for(char c:text.toCharArray()) result=result*10+digit(c);
            return result;
        }
        int result=0, value=0;
        for(char c:text.toCharArray()) {
            int unit="十百千".indexOf(c);
            if(unit<0) value=digit(c);
            else { result+=(value==0?1:value)*switch(unit) { case 0 -> 10; case 1 -> 100; default -> 1000; }; value=0; }
        }
        return result+value;
    }

    private static int digit(char c) { return c=='〇'?0:c=='两'?2:"零一二三四五六七八九".indexOf(c); }

    static String askedDate(String question,String fallback) {
        var match=DATE.matcher(question);
        if(!match.find()) return fallback;
        try { return LocalDate.of(Integer.parseInt(match.group(1)),Integer.parseInt(match.group(2)),Integer.parseInt(match.group(3))).toString(); }
        catch(DateTimeException invalid) { throw new ApiError(400,"请核对办理日期"); }
    }
}
