package com.berthline;

import org.junit.jupiter.api.Test;
import org.springframework.modulith.core.ApplicationModules;

/**
 * Fails the build if one module reaches into another module's internals
 * or if modules form a dependency cycle. Pure static analysis, no Spring context.
 */
class ModularityTests {

    @Test
    void moduleBoundariesAreRespected() {
        ApplicationModules.of(BerthlineApplication.class).verify();
    }
}
