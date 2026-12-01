package com.simplify.ttess;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;

/**
 * Creates the T-TESS rubric and assessment tables on startup when they are missing.
 * Each statement in db/ttess-schema.sql starts with IF OBJECT_ID(...) IS NULL, so this is safe to run every time
 * and never touches existing data.
 */
@Component
public class TtessSchema implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(TtessSchema.class);
    private final JdbcTemplate jdbc;
    private final TtessRecordSync recordSync;

    public TtessSchema(JdbcTemplate jdbc, TtessRecordSync recordSync) {
        this.jdbc = jdbc;
        this.recordSync = recordSync;
    }

    @Override
    public void run(ApplicationArguments args) {
        try {
            String sql = new String(new ClassPathResource("db/ttess-schema.sql").getInputStream().readAllBytes(),
                    StandardCharsets.UTF_8);
            for (String stmt : sql.split(";")) {
                String s = stmt.replaceAll("(?m)^--.*$", "").trim();
                if (s.isEmpty()) continue;
                jdbc.execute(s);
            }
            log.info("T-TESS tables ready");
            int linked = recordSync.syncPending();
            if (linked > 0) log.info("Linked {} T-TESS form assessment(s) to teacher records", linked);
        } catch (Exception e) {
            log.warn("Could not create T-TESS tables: {}", e.getMessage());
        }
    }
}
