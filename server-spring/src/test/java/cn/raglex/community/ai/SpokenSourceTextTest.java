package cn.raglex.community.ai;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SpokenSourceTextTest {
    @Test void readsStrictSameDayClockRangesWithoutChangingOtherText() {
        assertEquals("2026年11月26日上午10点到中午12点停水，请储水。",
            SpokenSourceText.format("2026年11月26日 10:00—12:00停水，请储水。"));
        assertEquals("活动时间：下午2点到下午4点；地点：社区图书室。",
            SpokenSourceText.format("活动时间：14:00—16:00；地点：社区图书室。"));
        assertEquals("上午9点5分到上午10点半；下午1点到下午3点15分",
            SpokenSourceText.format("9:05-10:30；13:00－15:15"));
    }

    @Test void leavesAmbiguousOrInvalidRangesUnchanged() {
        for (String text : new String[]{"23:00—01:00", "23:00—24:00", "9:00—9:00", "25:00—26:00",
            "14:61—16:00", "9:00—10:00:01", "下午2:00—4:00", "14:00—16:00 UTC", "14:00—16:00PM", "123:00—16:00"})
            assertEquals(text, SpokenSourceText.format(text));
    }

    @Test void neverModifiesUnrelatedNumbersAndIsIdempotent() {
        String source = "电话0755-12345678；14:00—16:00；3号楼；请提前10分钟。";
        String spoken = "电话0755-12345678；下午2点到下午4点；3号楼；请提前10分钟。";
        assertEquals(spoken, SpokenSourceText.format(source));
        assertEquals(spoken, SpokenSourceText.format(spoken));
    }
}
