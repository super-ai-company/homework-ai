package com.homework.api.web;

import com.homework.api.common.ApiResponse;
import com.homework.api.service.Admin;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.*;

import java.security.Principal;
import java.util.Map;

@RestController
@RequestMapping("/api/admin")
public class AdminController {
    record Handle(String note) {}
    private final Admin admin;

    public AdminController(Admin admin) { this.admin = admin; }

    @GetMapping("/auth/csrf") ApiResponse<?> csrf(CsrfToken t) { return ApiResponse.ok(Map.of("token", t.getToken())); }
    @GetMapping("/auth/me") ApiResponse<?> me(Principal p) { return ApiResponse.ok(Map.of("username", p.getName())); }
    @GetMapping("/overview") ApiResponse<?> overview(@RequestParam(defaultValue = "7") int days) { return ApiResponse.ok(admin.overview(days)); }
    @GetMapping("/feedback")
    ApiResponse<?> feedback(@RequestParam(defaultValue = "false") boolean handled, @RequestParam(defaultValue = "") String kind, @RequestParam(defaultValue = "1") int page) {
        return ApiResponse.ok(admin.feedback(handled, kind, page));
    }
    @PutMapping("/feedback/{id}") ApiResponse<?> handle(@PathVariable long id, @RequestBody Handle b) { admin.handle(id, b.note()); return ApiResponse.ok(Map.of()); }
}
