package com.hethongdata.taichinh.scheduler;

import java.time.temporal.ChronoUnit;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.convert.DurationStyle;
import org.springframework.core.env.Environment;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

@Service
public class SchedulerControls {
    private static final Logger LOG = LoggerFactory.getLogger(SchedulerControls.class);
    private static final String KEY = "financial:schedulers:enabled";
    static final String INGESTION_DELAY = "${financial.ingestion.scheduler.poll-interval:60000}";
    static final String MACRO_DELAY = "${financial.macro.scheduler.poll-interval:60000}";
    static final String VALIDATION_DELAY = "${financial.validation.scheduler.poll-interval:60000}";
    static final String RECONCILIATION_DELAY = "${financial.security-job-reconciliation.scheduler.poll-interval:86400000}";
    static final String LLM_DELAY = "${financial.llm.scheduler.delay-ms:300000}";
    static final String RECOVERY_DELAY = "${financial.news-recovery.scheduler.delay-ms:300000}";

    public enum Group {
        INGESTION("ingestion", INGESTION_DELAY),
        MACRO("macro", MACRO_DELAY),
        VALIDATION("validation", VALIDATION_DELAY),
        RECONCILIATION("security-job-reconciliation", RECONCILIATION_DELAY),
        LLM("llm", LLM_DELAY),
        RECOVERY("news-recovery", RECOVERY_DELAY);

        private final String code;
        private final String delay;

        Group(String code, String delay) {
            this.code = code;
            this.delay = delay;
        }

        public String code() {
            return code;
        }
    }

    private final StringRedisTemplate redis;
    private final Environment environment;

    public SchedulerControls(StringRedisTemplate redis, Environment environment) {
        this.redis = redis;
        this.environment = environment;
    }

    public Map<String, String> overrides() {
        return redis.<String, String>opsForHash().entries(KEY);
    }

    public boolean enabled(Group group, String override) {
        return override == null
                ? environment.getProperty("financial." + group.code + ".scheduler.enabled", Boolean.class, false)
                : Boolean.parseBoolean(override);
    }

    public boolean enabled(Group group) {
        try {
            return enabled(group, redis.<String, String>opsForHash().get(KEY, group.code));
        } catch (DataAccessException error) {
            LOG.warn("Skipped scheduler {} because its Redis configuration could not be read", group.code);
            return false;
        }
    }

    public long intervalMs(Group group) {
        return DurationStyle.detectAndParse(environment.resolveRequiredPlaceholders(group.delay), ChronoUnit.MILLIS)
                .toMillis();
    }

    public void setEnabled(Group group, boolean enabled) {
        redis.<String, String>opsForHash().put(KEY, group.code, Boolean.toString(enabled));
    }
}
