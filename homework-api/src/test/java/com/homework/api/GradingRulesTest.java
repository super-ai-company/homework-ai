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

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "5×12=60  60-18=32（个）|true", "5×12=60  60－18＝42（个）|false", "24×4=96（颗）|false", "(8+5)×2=26（厘米）|false", "(8+5)×2=25厘米|true", "(8+5)×2=25 厘米|true", "144÷2=72 km/h=20 m/s|false", "= -9 - 8 = -17|false",
            "3x-6=2x+5 x=11|false", "7÷2=3……1|false", "7÷2=3...1|false", "3÷2=1 1/2|false", "3²+4²=25|false", "√16+2=6|false", "5×12=60-18=42|true", "20%×50=10|false", "1/2+1/3=5/6|false", "10÷4=2.5(米)|false", "G=mg=5×10=50 kg|false", "x=2|false", "更上一层楼|false"})
    void spotsBrokenEquations(String work, boolean slip) { assertEquals(slip, Arithmetic.slip(work)); }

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
    void stopsReadingWhenPhotoIsSideways() {
        var got = new java.util.ArrayList<Grader.Item>();
        var r = new Grader.ItemReader(new com.fasterxml.jackson.databind.ObjectMapper(), h -> h.rotate() == 0, got::add);
        assertFalse(r.read("{\"photo\":\"ok\",\"rotate\":90,\"essay\":false,\"items\":[{\"stem\":\"1+1=\",\"student\":\"2\",\"verdict\":\"correct\",\"box\":[1,2,30,40]}"));
        assertTrue(got.isEmpty());
    }

    @Test
    void essayKeepsOnlyRealCorrections() {
        var got = new java.util.ArrayList<Grader.Item>();
        new Grader.ItemReader(new com.fasterxml.jackson.databind.ObjectMapper(), h -> h.essay(), got::add).read("{\"essay\":true,\"items\":[{\"kind\":\"essay\",\"stem\":\"错别字\",\"student\":\"座火车\",\"answer\":\"坐火车\",\"verdict\":\"wrong\",\"box\":[1,2,30,40]},"
                + "{\"kind\":\"essay\",\"stem\":\"病句\",\"student\":\"很好\",\"answer\":\"很好\",\"verdict\":\"wrong\",\"box\":[1,2,30,40]},{\"kind\":\"essay\",\"stem\":\"用词\",\"student\":\"a\",\"answer\":\"b\",\"verdict\":\"unsure\",\"box\":[1,2,30,40]}]}");
        assertEquals(java.util.List.of("座火车"), got.stream().map(Grader.Item::student).toList());
    }

    @Test
    void paperStripKeepsFixedShapeAndShowsTheAnswer() {
        // 竖拍、横拍、贴边、多行解答：宽高比都一样，作答处都在截图里
        int[][] cases = {{350, 210, 400, 235, 1500, 2000}, {5, 2, 60, 20, 1500, 2000}, {900, 980, 995, 999, 1500, 2000}, {100, 400, 700, 470, 2000, 1500}, {120, 500, 560, 590, 1500, 2000}, {120, 500, 560, 602, 1500, 2000}, {80, 300, 900, 470, 1500, 2000}};
        for (int[] c : cases) for (String stem : new String[]{"52-28=", "商店有5箱苹果，每箱12个，卖出18个，还剩多少个？列式计算。"}) {
            var s = com.homework.api.service.Images.Strip.fit(stem, c[0], c[1], c[2], c[3], c[4], c[5], 0.26);
            assertEquals(0.26, s.ratio(c[4], c[5]), 0.01);
            assertTrue(s.x0() >= 0 && s.y0() >= 0 && s.x1() <= 1000 && s.y1() <= 1000, s.toString());
            assertTrue(s.x0() <= c[0] && s.x1() >= c[2] && s.y0() <= c[1] && s.y1() >= c[3], s + " 没包住 " + java.util.Arrays.toString(c));
        }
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
