
package com.example.demo.Scheduler;

import com.example.demo.service.GoldRateService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

@Component
@ConditionalOnProperty(name = "goldrate.refresh.enabled", havingValue = "true", matchIfMissing = true)
public class GoldRateScheduler {

    private static final Logger logger =
            LoggerFactory.getLogger(GoldRateScheduler.class);

    private final GoldRateService service;

    public GoldRateScheduler(GoldRateService service) {
        this.service = service;
    }

    // Runs every 3 hours in Indian Standard Time
    @Scheduled(cron = "0 0 */3 * * *", zone = "Asia/Kolkata")
    public void updateRate() {
        try {
            service.updateGoldRate();
            logger.info("Gold rate scheduler executed.");
        } catch (Exception e) {
            logger.warn("Gold rate update failed: {}", e.getClass().getSimpleName());
        }
    }
}
