package com.lifemetrics.backend.glossary;

import com.lifemetrics.backend.security.AdminWriteFilter;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/** 용어 퀴즈 (/guide/glossary-quiz). 풀이 기록은 관리자만 본다. */
@RestController
@RequestMapping("/api/glossary/quiz")
@RequiredArgsConstructor
public class GlossaryQuizController {

    private final GlossaryQuizService service;
    private final AdminWriteFilter adminWriteFilter;

    @GetMapping("/history")
    public ResponseEntity<?> history(HttpServletRequest request,
                                     @RequestParam(defaultValue = "1") long userId,
                                     @RequestParam(defaultValue = "120") int limit) {
        if (!adminWriteFilter.isAdmin(request)) return ResponseEntity.status(403).build();
        return ResponseEntity.ok(service.history(userId, limit));
    }

    /** 채점 + 저장 (POST 라 관리자만 — AdminWriteFilter) */
    @PostMapping("/grade")
    public ResponseEntity<?> grade(@RequestParam(defaultValue = "1") long userId,
                                   @RequestBody GlossaryQuizService.GradeRequest req) {
        try {
            GlossaryQuizService.Attempt a = service.grade(userId, req);
            if (a == null) {
                return ResponseEntity.status(503).body(Map.of("message", "채점하지 못했습니다. 잠시 후 다시 시도해 주세요."));
            }
            return ResponseEntity.ok(a);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("message", e.getMessage()));
        }
    }
}
