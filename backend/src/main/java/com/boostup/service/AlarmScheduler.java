package com.boostup.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Runs the daily alarm check. The cron and the on/off switch come from application.properties. */
@Component
public class AlarmScheduler {

    private static final Logger logger = LoggerFactory.getLogger(AlarmScheduler.class);

    private final SprintAlarmService alarmService;
    private final boolean enabled;

    public AlarmScheduler(
            SprintAlarmService alarmService,
            @Value("${app.alarms.enabled:true}") boolean enabled
    ) {
        this.alarmService = alarmService;
        this.enabled = enabled;
    }

    @Scheduled(cron = "${app.alarms.cron:0 0 8 * * *}")
    public void runDailyCheck() {
        if (!enabled) {
            return;
        }
        try {
            alarmService.evaluateActiveSprints();
        } catch (Exception ex) {
            logger.error("Daily alarm check failed", ex);
        }
    }
}
