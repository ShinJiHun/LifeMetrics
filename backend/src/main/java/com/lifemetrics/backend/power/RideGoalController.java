package com.lifemetrics.backend.power;

import com.lifemetrics.backend.entity.RideTrainingGoal;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/** 라이딩 목표 (/plan/ride-goal). */
@RestController
@RequestMapping("/api/ride/goal")
@RequiredArgsConstructor
public class RideGoalController {

    private final RideGoalService service;

    /** 현재 상태 + 제안 + 저장된 목표 + 강도표 + 주간 구성 + 진행 상황 */
    @GetMapping
    public RideGoalService.View view(@RequestParam(defaultValue = "1") long userId) {
        return service.view(userId);
    }

    /** 초점·기간·주당 시간을 바꿨을 때 제안만 다시 계산 */
    @GetMapping("/suggestion")
    public RideGoalService.Suggestion suggestion(@RequestParam(defaultValue = "1") long userId,
                                                 @RequestParam(defaultValue = "FTP") String focus,
                                                 @RequestParam(defaultValue = "12") int weeks,
                                                 @RequestParam(defaultValue = "6") double weeklyHours) {
        return service.suggestion(userId, focus, weeks, weeklyHours);
    }

    @PostMapping
    public ResponseEntity<?> save(@RequestParam(defaultValue = "1") long userId,
                                  @RequestBody RideGoalService.SaveRequest req) {
        try {
            RideTrainingGoal g = service.save(userId, req);
            return ResponseEntity.ok(g);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("message", e.getMessage()));
        }
    }

    /** 지금 목표 내리기 (ARCHIVED) */
    @DeleteMapping
    public ResponseEntity<Void> archive(@RequestParam(defaultValue = "1") long userId) {
        service.archive(userId);
        return ResponseEntity.noContent().build();
    }
}
