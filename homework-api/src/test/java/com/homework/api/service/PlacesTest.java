package com.homework.api.service;

import com.homework.api.ai.Grader;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class PlacesTest {
    private static Grader.Item it(String stem, String student, int... box) { return new Grader.Item(1, "1", stem, student, "", "correct", box, "", ""); }

    @Test
    void wholeHalfReportedAtWrongScaleIsCorrected() { // 12-25 评测里真出现过：横向整体缩成六成
        var first = List.of(it("化简", "a2+b2", 200, 505, 345, 535), it("因式分解", "(x-3)2", 200, 595, 350, 630), it("汽车", "20m/s", 195, 690, 660, 725), it("重力", "50", 190, 785, 585, 820));
        var half = List.of(it("化简", "a2+b2", 120, 505, 210, 535), it("因式分解", "(x-3)2", 120, 595, 210, 630), it("汽车", "20m/s", 120, 690, 390, 725), it("重力", "50", 120, 785, 350, 820), it("漏掉的", "", 150, 850, 240, 880));
        var fixed = Places.calibrate(half, first);
        for (int k = 0; k < 4; k++) assertTrue(Places.overlap(fixed.get(k).box(), first.get(k).box()) > .85, k + " " + java.util.Arrays.toString(fixed.get(k).box()));
        assertTrue(Math.abs(fixed.get(4).box()[0] - 247) < 12, "新看到的也一起校正 " + fixed.get(4).box()[0]);
    }

    @Test
    void oneOffBoxIsNotCalibratedAway() { // 只有一处对不上：是第一遍圈偏了，细看的位置照用
        var first = List.of(it("甲", "1", 100, 100, 200, 130), it("乙", "2", 100, 200, 200, 230), it("丙", "3", 100, 300, 200, 330));
        var half = List.of(it("甲", "1", 102, 100, 201, 130), it("乙", "2", 102, 200, 201, 230), it("丙", "3", 190, 300, 290, 330));
        assertSame(half, Places.calibrate(half, first));
    }

    @Test
    void middleBandReadTwiceCountsOnce() {
        assertEquals(1, Places.join(List.of(it("化简", "a2+b2", 200, 505, 345, 535)), List.of(it("化简", "a2+b2", 120, 505, 210, 535))).size(), "一半的框歪了，看题目也认得出");
        var row = List.of(it("加法表", "9", 200, 500, 260, 530), it("加法表", "9", 270, 500, 330, 530));
        assertEquals(2, Places.join(row, row).size(), "相邻两格写得一样，不能并掉");
        assertEquals(2, Places.join(row.subList(0, 1), row).size(), "上半只看到一格，另一格要留下");
        assertEquals(2, Places.join(List.of(it("填空", "", 200, 100, 260, 130)), List.of(it("填空", "", 230, 600, 290, 630))).size());
    }

    @Test
    void eachPlaceIsMatchedOnce() {
        var a = List.of(it("一行两空", "1", 100, 100, 240, 130), it("一行两空", "2", 260, 100, 400, 130));
        assertEquals(Map.of(0, 0), Places.pair(a, List.of(it("一行两空", "1 2", 100, 100, 400, 130))));
        assertEquals(Map.of(0, 0, 1, 1), Places.pair(a, List.of(it("一行两空", "1", 104, 101, 236, 131), it("一行两空", "2", 262, 99, 402, 131))));
        assertEquals(Map.of(), Places.pair(a, List.of(it("别的题", "1", 100, 300, 240, 330))));
    }

    @Test
    void knowsWhenTheRingIsOff() {
        assertTrue(Places.off(it("There ___", "is", 238, 340, 312, 368), it("There ___", "is", 245, 342, 270, 364)), "同样的字，框大了三倍");
        assertTrue(Places.off(it("甲", "1", 100, 100, 200, 130), it("甲", "1", 190, 100, 290, 130)));
        assertFalse(Places.off(it("一行两空", "1", 100, 100, 240, 130), it("一行两空", "1 2", 100, 100, 400, 130)), "一处分成两处，不是偏");
        assertFalse(Places.off(it("甲", "1", 100, 100, 200, 130), it("甲", "1", 108, 102, 206, 131)));
    }

    @Test
    void secondLookNeverBlamesOnOneVote() {
        assertEquals("correct", SecondLook.decide("correct", "wrong", "correct"));
        assertEquals("unsure", SecondLook.decide("correct", "wrong", "unsure"));
        assertEquals("wrong", SecondLook.decide("correct", "wrong", "wrong"));
        assertEquals("blank", SecondLook.decide("correct", "blank", "blank"));
        assertEquals("unsure", SecondLook.decide("wrong", "correct", "correct"));
        assertEquals("correct", SecondLook.decide("unsure", "correct", "correct"));
        assertEquals("unsure", SecondLook.decide("blank", "correct", "correct"));
        assertEquals("wrong", SecondLook.decide("", "wrong", "wrong"));
        assertEquals("unsure", SecondLook.decide("", "wrong", "correct"));
    }
}
