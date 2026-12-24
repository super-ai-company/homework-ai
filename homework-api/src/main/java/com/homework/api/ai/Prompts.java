package com.homework.api.ai;

import org.springframework.core.io.ClassPathResource;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public final class Prompts {
    public static final String VERSION = "v1";
    private static final String[] GRADES = {"", "小学一年级", "小学二年级", "小学三年级", "小学四年级", "小学五年级", "小学六年级", "初中一年级", "初中二年级", "初中三年级"};
    private static final Map<String, String> CACHE = new ConcurrentHashMap<>();

    private Prompts() {}

    public static String grade(int g) { return g >= 1 && g <= 9 ? GRADES[g] : "义务教育阶段"; }

    public static String render(String name, Map<String, String> vars) {
        String t = CACHE.computeIfAbsent(name, n -> {
            try (var in = new ClassPathResource("prompts/" + n + "." + VERSION + ".txt").getInputStream()) {
                return new String(in.readAllBytes(), StandardCharsets.UTF_8);
            } catch (java.io.IOException e) {
                throw new IllegalStateException("缺少提示词 " + n, e);
            }
        });
        for (var e : vars.entrySet()) t = t.replace("{{" + e.getKey() + "}}", e.getValue());
        return t;
    }
}
