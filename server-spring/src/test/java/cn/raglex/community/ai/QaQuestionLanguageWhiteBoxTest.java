package cn.raglex.community.ai;

import cn.raglex.community.shared.ApiError;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static cn.raglex.community.ai.QuestionLanguage.*;
import static org.junit.jupiter.api.Assertions.*;

/** White-box checks of how resident questions are classified and parsed. */
class QaQuestionLanguageWhiteBoxTest {
    private static List<String> names(List<Intent> intents) {
        return intents.stream().map(Enum::name).toList();
    }

    @Test void recognisesTheArrangementTopics() {
        assertEquals(List.of("PLACE"), names(intents("在哪里体检？")));
        assertEquals(List.of("MATERIALS"), names(intents("体检要带什么？")));
        assertEquals(List.of("TIME"), names(intents("最迟几点要到场登记？")));
        assertEquals(List.of("PROXY"), names(intents("可以让家人代办吗？")));
        assertEquals(List.of("AUDIENCE"), names(intents("谁能参加？")));
        assertEquals(List.of("FEE"), names(intents("要多少钱？")));
        assertEquals(List.of("REGISTRATION"), names(intents("怎么报名？")));
        assertEquals(List.of("PLACE", "TIME"), names(intents("几点到哪里集合？")));
        assertEquals(List.of(), names(intents("下雨的话体检会延期到哪一天？")));
        assertEquals(List.of(), names(intents("")));
        assertEquals(List.of("PLACE"), names(intents("  在哪里\n体检？  ")), "surrounding whitespace must not matter");
    }

    @Test void replacementQuestionsKeepTheRemedyAndDropTheVenue() {
        assertEquals(List.of("PROXY_FORM"), names(intents("女儿代领登记表")));
        assertEquals(List.of("PROXY_FORM"), names(intents("我女儿能替我领体检登记表吗")));
        assertEquals(List.of("REISSUE"), names(intents("登记表丢了在哪里补领？")));
        assertEquals(List.of("REISSUE", "MATERIALS"), names(intents("身份证丢了在哪里补领？")), "the document named is also a material");
        assertEquals(List.of("REISSUE", "MATERIALS"), names(intents("补领登记表要带什么？")));
        assertEquals(Set.of("登记表"), reissueDocuments("登记表丢了在哪里补领？"));
        assertEquals(Set.of("身份证", "户口簿"), reissueDocuments("身份证或户口簿"));
        assertEquals(Set.of(), reissueDocuments("材料丢了"));
    }

    @Test void personalStatusQuestionsAreToldApartFromPublicProcedures() {
        assertTrue(personalStatus("我报名成功了吗？"));
        assertTrue(personalStatus("我符合参加条件吗？"));
        assertTrue(personalStatus("帮我查一下报名结果"));
        assertFalse(personalStatus("怎么查报名结果？"));
        assertFalse(personalStatus("报名什么时候开始？"));
        assertFalse(personalStatus("家人能代办吗？"));
        assertTrue(registrationStatus("我报名成功了吗？"));
        assertFalse(registrationStatus("怎么查报名结果？"));
    }

    @Test void buildingNamesAreReadFromArabicAndChineseNumerals() {
        assertEquals(List.of("3号楼", "4号楼"), List.copyOf(buildings("3号楼和4号楼")));
        assertEquals(Set.of("3号楼"), buildings("三号楼"));
        assertEquals(Set.of("10号楼"), buildings("十号楼"));
        assertEquals(Set.of("12号楼"), buildings("十二号楼"));
        assertEquals(Set.of("2号楼"), buildings("两号楼"));
        assertEquals(Set.of("21号楼"), buildings("二十一号楼"));
        assertEquals(Set.of("103号楼"), buildings("103号楼"));
        assertEquals(Set.of("13号楼"), buildings("13号楼"), "no partial match inside a longer number");
        assertEquals(Set.of(), buildings("3号定点"));
        assertEquals(Set.of(), buildings("３号楼"), "full-width digits are not recognised");
    }

    @Test void numeralsCoverZeroUnitsAndCompoundNumbers() {
        assertEquals(123, numeral("123"));
        assertEquals(0, numeral("零"));
        assertEquals(10, numeral("十"));
        assertEquals(15, numeral("十五"));
        assertEquals(21, numeral("二十一"));
        assertEquals(103, numeral("一百零三"));
        assertEquals(200, numeral("两百"));
        assertEquals(120, numeral("一百二十"));
    }

    @Test void explicitDatesAreParsedButBareMonthAndDayFallBackToTheSelectedDate() {
        assertEquals("2026-12-08", askedDate("2026年12月8日几点开始？", "2026-12-01"));
        assertEquals("2026-12-08", askedDate("2026-12-08体检", "2026-12-01"));
        assertEquals("2026-12-01", askedDate("12月8日", "2026-12-01"), "a date without a year is not guessed");
        assertEquals("2026-12-01", askedDate("明天几点？", "2026-12-01"));
        assertEquals(400, assertThrows(ApiError.class, () -> askedDate("2026-02-30体检", "2026-12-01")).status());
    }

    @Test void normalisationDropsPunctuationAndFoldCase() {
        assertEquals("你好world123", normalize("你好，World！123"));
        assertEquals("带什么", term("请问社区通知要带什么"));
    }
}
