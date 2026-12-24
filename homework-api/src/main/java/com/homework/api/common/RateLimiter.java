package com.homework.api.common;

import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;

/** 轻量内存失败计数限流（单实例试点足够；多实例部署请换 Redis）。 */
@Component
public class RateLimiter {
    private record Bucket(int count, long windowStart) {}

    private final ConcurrentHashMap<String, Bucket> buckets = new ConcurrentHashMap<>();

    /** 已达上限则返回 true（应拒绝）。 */
    public boolean blocked(String key, int max, Duration window) {
        Bucket b = buckets.get(key);
        if (b == null) return false;
        if (System.currentTimeMillis() - b.windowStart > window.toMillis()) {
            buckets.remove(key);
            return false;
        }
        return b.count >= max;
    }

    public void fail(String key, Duration window) {
        long now = System.currentTimeMillis();
        buckets.merge(key, new Bucket(1, now), (o, n) -> now - o.windowStart > window.toMillis() ? n : new Bucket(o.count + 1, o.windowStart));
        if (buckets.size() > 10_000) buckets.entrySet().removeIf(e -> now - e.getValue().windowStart > window.toMillis());
    }

    public void reset(String key) {
        buckets.remove(key);
    }
}
