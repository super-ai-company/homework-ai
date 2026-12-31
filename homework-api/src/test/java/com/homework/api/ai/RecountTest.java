package com.homework.api.ai;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class RecountTest {
    private static Grader.Explain say(String stem, String student, String verdict, String answer) {
        return Grader.recount(new Grader.Item(1, "", stem, "", "", "wrong", new int[]{0, 0, 9, 9}, "", ""), new Grader.Explain(1, student, verdict, answer, "", "", "因为", "想", List.of("一")));
    }

    @Test
    void programHasTheLastWordOnPlainSums() {
        assertEquals("因为", say("52-28=", "34", "wrong", "24").cause());
        var slip = say("52-28=", "34", "wrong", "26");
        assertEquals("24", slip.answer());
        assertTrue(slip.cause().isEmpty() && slip.steps().isEmpty(), "照着错答案写的讲解不能要");
        assertEquals("correct", say("52-28=", "24", "wrong", "26").verdict(), "重新读到的字是对的，不能算错");
        assertEquals("unsure", say("52-28=", "34", "correct", "34").verdict());
        assertEquals("", say("52-28=", "", "blank", "").answer(), "没写的不补答案");
        assertEquals("乙", say("读题", "甲", "wrong", "乙").answer());
    }
}
