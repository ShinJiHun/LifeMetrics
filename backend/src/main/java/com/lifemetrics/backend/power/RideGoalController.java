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
    private final RideGoalAiService aiService;
    private final RideReviewAiService reviewService;

    /** 현재 상태 + 제안 + 저장된 목표 + 강도표 + 주간 구성 + 진행 상황 */
    @GetMapping
    public RideGoalService.View view(@RequestParam(defaultValue = "1") long userId) {
        return service.view(userId);
    }

    /** 과거 파워미터 라이딩 목록 (최신순) — 목표치와 하나씩 비교하는 패널용 */
    @GetMapping("/rides")
    public java.util.List<RideGoalService.PastRide> rides(@RequestParam(defaultValue = "1") long userId) {
        return service.pastRides(userId);
    }

    /** 과거 라이딩 1회를 목표치와 비교한 AI 분석 (호출 비용이 있어 버튼으로만, POST 라 관리자만) */
    @PostMapping("/rides/{activityId}/ai")
    public ResponseEntity<?> rideReview(@RequestParam(defaultValue = "1") long userId,
                                        @PathVariable long activityId,
                                        @RequestParam(defaultValue = "false") boolean fresh,
                                        @RequestBody RideReviewAiService.Targets targets) {
        try {
            RideReviewAiService.Review r = reviewService.review(userId, activityId, targets, fresh);
            if (r == null) {
                return ResponseEntity.status(503).body(Map.of("message", "AI 분석을 만들지 못했습니다. 잠시 후 다시 시도해 주세요."));
            }
            return ResponseEntity.ok(r);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("message", e.getMessage()));
        }
    }

    /** 초점·기간·주당 시간을 바꿨을 때 제안만 다시 계산 */
    @GetMapping("/suggestion")
    public RideGoalService.Suggestion suggestion(@RequestParam(defaultValue = "1") long userId,
                                                 @RequestParam(defaultValue = "FTP") String focus,
                                                 @RequestParam(defaultValue = "12") int weeks,
                                                 @RequestParam(defaultValue = "6") double weeklyHours) {
        return service.suggestion(userId, focus, weeks, weeklyHours);
    }

    /**
     * AI 추천 목표치. 호출 비용이 있어 버튼으로만 부른다. 저장은 하지 않는다(폼에 채우기만).
     * Body: { "focus": "FTP"|null, "weeks": 12|null, "weeklyHours": 6|null, "request": "3월 300km 브레베" }
     * null 이면 AI 가 정한다.
     */
    @PostMapping("/ai")
    public ResponseEntity<?> ai(@RequestParam(defaultValue = "1") long userId,
                                @RequestBody(required = false) RideGoalAiService.Request req) {
        RideGoalAiService.Recommendation r = aiService.recommend(userId,
                req == null ? new RideGoalAiService.Request(null, null, null, null) : req);
        if (r == null) {
            return ResponseEntity.status(503).body(Map.of("message", "AI 추천을 만들지 못했습니다. 잠시 후 다시 시도해 주세요."));
        }
        return ResponseEntity.ok(r);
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
