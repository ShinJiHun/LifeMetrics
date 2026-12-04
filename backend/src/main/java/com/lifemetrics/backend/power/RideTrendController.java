package com.lifemetrics.backend.power;

import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 동계 훈련 추이: GET /api/ride/trend?days=365 */
@RestController
@RequestMapping("/api/ride/trend")
@RequiredArgsConstructor
public class RideTrendController {

    private final RideTrendService service;

    @GetMapping
    public RideTrendService.Trend trend(@RequestParam(defaultValue = "1") long userId,
                                        @RequestParam(defaultValue = "365") int days) {
        return service.trend(userId, Math.max(7, Math.min(days, 730)));
    }
}
