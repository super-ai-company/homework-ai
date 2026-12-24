package com.homework.api;

import com.homework.api.ai.Arithmetic;
import com.homework.api.ai.Grader;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.*;

class GradingRulesTest {
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "36 + 47 =|83|true", "52－28＝|34|false", "1. 7 × 8 =|56|true", "(3) 6×9=( )|56|false", "①84÷4=|21|true",
            "2.5+1.5=|4|true", "1/2+1/3=|5/6|true", "(8+5)×2=|26|true", "8+5×2=|18|true", "7÷2=|3.5|true", "5+8|13|true", "3-5=|-2|true"})
    void recalculates(String stem, String student, boolean ok) { assertEquals(ok, Arithmetic.check(stem, student)); }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "小明有24颗糖，每人几颗？|6", "7÷2=|3……1", "( )+5=12|7", "2,4,6,8,( )|10", "36+47=|83个", "398+203≈|600", "5÷0=|0", "20|20", "1 2+3=|15"})
    void leavesUncertainToModel(String stem, String student) { assertNull(Arithmetic.check(stem, student)); }

    @Test
    void readsItemsWhileStillStreaming() {
        String full = "```json\n{\"photo\":\"ok\",\"subject\":\"数学\",\"title\":\"口算\",\"items\":[{\"no\":\"1\",\"stem\":\"3+4=\",\"student\":\"7\",\"verdict\":\"wrong\",\"box\":[1,2,30,40]},"
                + "{\"no\":\"2\",\"stem\":\"读 \\\"{\\\" 号]\",\"student\":\"a\",\"verdict\":\"correct\",\"box\":[1,2,30,40]},{\"bad\":1},{\"no\":\"3\",\"stem\":\"空\",\"student\":\"\",\"verdict\":\"blank\",\"box\":[1,2,30,40]}]}\n```";
        var got = new java.util.ArrayList<Grader.Item>();
        var heads = new java.util.ArrayList<Grader.Head>();
        var r = new Grader.ItemReader(new com.fasterxml.jackson.databind.ObjectMapper(), heads::add, got::add);
        int firstAt = 0;
        for (int i = 1; i <= full.length(); i++) {
            r.read(full.substring(0, i));
            if (firstAt == 0 && !got.isEmpty()) firstAt = i;
        }
        assertEquals("数学", heads.get(0).subject());
        assertEquals(1, heads.size());
        assertEquals(java.util.List.of("correct", "correct", "blank"), got.stream().map(Grader.Item::verdict).toList(), "第 1 题模型判错但算式是对的，以程序为准");
        assertEquals(java.util.List.of(1, 2, 3), got.stream().map(Grader.Item::seq).toList());
        assertTrue(firstAt < full.length() / 2);
    }

    @Test
    void disagreementBecomesUnsure() {
        assertEquals("wrong", Grader.merge("wrong", "wrong"));
        assertEquals("unsure", Grader.merge("wrong", "correct"));
        assertEquals("unsure", Grader.merge("wrong", "unsure"));
        assertEquals("correct", Grader.merge("unsure", "correct"));
        assertEquals("blank", Grader.merge("blank", "unsure"));
        assertEquals("unsure", Grader.merge("blank", "wrong"));
    }
}
