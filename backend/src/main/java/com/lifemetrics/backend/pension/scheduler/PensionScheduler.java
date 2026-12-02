package com.lifemetrics.backend.pension.scheduler;

import com.lifemetrics.backend.pension.service.PensionSyncService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

// 개발 서버 등에서 app.scheduling.enabled=false 로 끄면 자동 동기화가 돌지 않는다(기본 true).
@Slf4j
@ConditionalOnProperty(name = "app.scheduling.enabled", havingValue = "true", matchIfMissing = true)
@Component
public class PensionScheduler {

    @Autowired
    private PensionSyncService pensionSyncService;

    /**
     * 연금복권 매주 금요일 20시에 자동 동기화
     * (연금복권 추첨은 목요일 19:05) + 월요일 09시에 한 번 더(금요일에 실패했을 때 메우기, 빈 회차가 없으면 요청하지 않음)
     */
    @Scheduled(cron = "0 0 20 ? * FRI", zone = "Asia/Seoul")
    @Scheduled(cron = "0 0 9 ? * MON", zone = "Asia/Seoul")
    public void schedulePensionSync() {
        log.info("🎰 Starting scheduled pension lottery sync...");
        PensionSyncService.SyncResult result = pensionSyncService.syncAll();
        if (!result.stillMissing().isEmpty()) {
            log.warn("⚠️ Pension lottery sync left missing rounds: {}", result.stillMissing());
        }
        log.info("✅ Pension lottery sync scheduled task completed");
    }
}
