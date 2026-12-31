package com.homework.api.service;

import org.junit.jupiter.api.Test;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ImagesTest {
    @Test
    void printedQuestionCoversHandwritingButKeepsTheQuestion() {
        var img = new BufferedImage(1000, 1400, BufferedImage.TYPE_INT_RGB);
        var g = img.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, 1000, 1400);
        g.setColor(Color.BLACK);
        g.fillRect(100, 140, 200, 28); // 印刷的题目
        g.setColor(Color.BLUE);
        g.fillRect(396, 276, 108, 48); // 手写，比框大一圈
        g.dispose();
        Images.blankOut(img, List.of(new int[]{400, 200, 500, 229}, new int[]{0, 990, 1000, 1000}));
        for (int x = 390; x < 510; x++) for (int y = 270; y < 330; y++) assertEquals(0xFFFFFF, img.getRGB(x, y) & 0xFFFFFF, x + "," + y);
        assertEquals(0, img.getRGB(150, 150) & 0xFFFFFF);
    }
}
