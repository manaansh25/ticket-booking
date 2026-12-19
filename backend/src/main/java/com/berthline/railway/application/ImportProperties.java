package com.berthline.railway.application;

import java.nio.file.Path;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Settings under {@code berthline.import}.
 *
 * @param datameetDir     folder holding stations.json, trains.json and schedules.json
 * @param verifyChecksums refuse files that differ from the pinned dataset version (off only in tests)
 */
@ConfigurationProperties("berthline.import")
public record ImportProperties(String datameetDir, boolean verifyChecksums) {

    // Bound as text: Spring converts Path settings like resource locations, which rejects "../".
    public Path datameetPath() {
        return Path.of(datameetDir).toAbsolutePath().normalize();
    }
}
