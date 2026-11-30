package cn.raglex.community.clarify;

import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/**
 * White-box checks of the server-side personal-information detector.
 * The web app and the mini program carry a copy of the same rules; keep the three in step.
 */
class QaPrivateTextWhiteBoxTest {
    private static final List<String> MUST_FLAG = List.of(
        "我的手机是13800138000", "138 0013 8000 可以吗", "138-0013-8000", "+8613800138000", "8613800138000",
        "身份证440301199001011234", "证件110101900101123", "座机0755-12345678", "0755 12345678",
        "邮箱zhangsan@example.com", "姓名：张三", "微信号：abc123", "住址：幸福小区3栋", "手机号:13900139000",
        "我叫张三，想问体检", "我是李四，想问体检", "本人叫王五", "我住3号楼2单元502室", "12号楼301户");
    private static final List<String> MUST_KEEP = List.of(
        "体检要带什么材料？", "3号楼几点办理？", "办理时间是什么时候？", "身份证复印件能代替原件吗？",
        "联系电话是必须填的吗", "登记表丢了在哪里补领？", "在社区服务中心一楼大厅办理吗？");
    private static final List<String> KNOWN_GAPS = List.of(
        "座机075512345678", "(0755)12345678", "卡号6222021234567890123", "我叫张", "我叫欧阳修文杰",
        "我住幸福小区5栋301", "加我微信abc123", "生日1990年1月1日");

    @Test void phoneNumbersIdNumbersEmailsLabelsNamesAndRoomsAreFlagged() {
        for (String sample : MUST_FLAG) assertTrue(Clarifications.hasPrivateText(sample), sample);
        assertTrue(Clarifications.hasPrivateText("电话１３８００１３８０００"), "full-width digits are normalised first");
        assertTrue(Clarifications.hasPrivateText("姓名：[已隐藏] 手机13800138000"), "a redacted label does not hide the phone number");
    }

    @Test void ordinaryQuestionsAboutArrangementsAreNotFlagged() {
        for (String sample : MUST_KEEP) assertFalse(Clarifications.hasPrivateText(sample), sample);
        assertFalse(Clarifications.hasPrivateText("姓名：[已隐藏]"), "an already redacted value is accepted");
        assertFalse(Clarifications.hasPrivateText("姓名：【已脱敏】"), "an already redacted value is accepted");
        assertFalse(Clarifications.hasPrivateText(""), "empty text");
    }

    @Test void alreadyRedactedPlaceholdersDoNotTriggerOnTheMarkerItself() {
        // The placeholder the clients insert must not itself be mistaken for personal information.
        assertFalse(Clarifications.hasPrivateText("我想问[已隐藏]能不能代办"), "the marker is not a name");
        assertFalse(Clarifications.hasPrivateText("住在[已隐藏]，请问几点办理"));
    }

    @Test void knownGapsOfTheRegularExpressionApproach() {
        // Characterisation of the current rules. If the patterns are improved, update this list.
        for (String sample : KNOWN_GAPS) assertFalse(Clarifications.hasPrivateText(sample), sample);
    }
}
