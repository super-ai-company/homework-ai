package com.homework.api.service;

import com.homework.api.common.ApiException;
import com.homework.api.common.Db;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 后台只看汇总和反馈涉及的那一道题，不提供翻看用户全部作业的入口。 */
@Service
public class Admin {
    private final Db db;
    private final Images images;

    public Admin(Db db, Images images) {
        this.db = db;
        this.images = images;
    }

    public Map<String, Object> overview(int days) {
        int d = Math.max(1, Math.min(90, days));
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("users", db.count("SELECT COUNT(*) FROM hw_user"));
        m.put("activeUsers", db.count("SELECT COUNT(DISTINCT user_id) FROM hw_homework WHERE submitted=1 AND created_at>=CURDATE()-INTERVAL ? DAY", d - 1));
        m.put("pages", db.one("SELECT COUNT(*) total,COALESCE(SUM(status='done'),0) done,COALESCE(SUM(status='failed'),0) failed,COALESCE(SUM(status IN ('pending','grading','explaining')),0) running "
                + "FROM hw_page WHERE status<>'uploaded' AND created_at>=CURDATE()-INTERVAL ? DAY", d - 1));
        m.put("items", db.one("SELECT COUNT(*) total,COALESCE(SUM(ai_verdict='wrong'),0) wrong,COALESCE(SUM(ai_verdict='unsure'),0) unsure,COALESCE(SUM(user_fixed AND ai_verdict<>'unsure' AND (verdict<>ai_verdict OR ai_student IS NOT NULL OR ai_answer IS NOT NULL)),0) fixed,COALESCE(SUM(ai_verdict='none'),0) added "
                + "FROM hw_item WHERE created_at>=CURDATE()-INTERVAL ? DAY", d - 1));
        m.put("mistakes", db.one("SELECT COUNT(*) total,COALESCE(SUM(mastered),0) mastered FROM hw_mistake WHERE created_at>=CURDATE()-INTERVAL ? DAY", d - 1));
        m.put("practices", db.one("SELECT COUNT(*) total,COALESCE(SUM(result=1),0) passed,COALESCE(SUM(result=0),0) missed FROM hw_practice WHERE created_at>=CURDATE()-INTERVAL ? DAY", d - 1));
        m.put("openFeedback", db.count("SELECT COUNT(*) FROM hw_feedback WHERE handled=0"));
        m.put("daily", db.list("SELECT DATE(p.created_at) day,COUNT(*) pages,COUNT(DISTINCT p.user_id) users,SUM(p.status='failed') failed FROM hw_page p WHERE p.status<>'uploaded' AND p.created_at>=CURDATE()-INTERVAL ? DAY GROUP BY DATE(p.created_at) ORDER BY day DESC", d - 1));
        m.put("ai", db.list("SELECT purpose,model,COUNT(*) calls,SUM(ok=0) failed,ROUND(AVG(IF(ok,ms,NULL))) avg_ms,MAX(ms) max_ms,SUM(prompt_tokens) tokens_in,SUM(completion_tokens) tokens_out "
                + "FROM hw_ai_call WHERE created_at>=CURDATE()-INTERVAL ? DAY GROUP BY purpose,model ORDER BY calls DESC", d - 1));
        m.put("looks", db.one("SELECT COUNT(*) total,COALESCE(SUM(recheck=3),0) done,COALESCE(SUM(recheck=4),0) failed,COALESCE(SUM(found>0),0) changed,COALESCE(SUM(found),0) found FROM hw_page WHERE recheck>0 AND created_at>=CURDATE()-INTERVAL ? DAY", d - 1));
        m.put("errors", db.list("SELECT error_code,COUNT(*) n FROM hw_page WHERE status='failed' AND created_at>=CURDATE()-INTERVAL ? DAY GROUP BY error_code ORDER BY n DESC", d - 1));
        return m;
    }

    public Map<String, Object> feedback(boolean handled, String kind, int page) {
        int off = Math.max(0, page - 1) * 20;
        String k = "verdict".equals(kind) || "suggest".equals(kind) ? kind : "%";
        List<Map<String, Object>> rows = db.list("SELECT f.*,i.stem,i.student,i.answer,i.no,i.x0,i.y0,i.x1,i.y1,p.image_key,p.width,p.height,h.grade,p.subject FROM hw_feedback f LEFT JOIN hw_item i ON i.id=f.item_id "
                + "LEFT JOIN hw_page p ON p.id=i.page_id LEFT JOIN hw_homework h ON h.id=i.homework_id WHERE f.handled=? AND f.kind LIKE ? ORDER BY f.id DESC LIMIT 20 OFFSET ?", handled, k, off);
        for (var r : rows) {
            if (r.get("imageKey") != null) images.putStrip(r);
        }
        return Map.of("list", rows, "total", db.count("SELECT COUNT(*) FROM hw_feedback WHERE handled=? AND kind LIKE ?", handled, k));
    }

    public void handle(long id, String note) {
        if (db.update("UPDATE hw_feedback SET handled=1,reply=? WHERE id=?", note == null ? "" : note.substring(0, Math.min(500, note.length())), id) == 0) throw ApiException.notFound("反馈不存在");
    }
}
