package com.aub.smd;

import org.junit.jupiter.api.Test;
import org.springframework.modulith.core.ApplicationModules;

/** CLAUDE.md §4 rule 5: modules only use each other's public top-level API. */
class ModularityTests {

    @Test
    void verifiesModuleStructure() {
        ApplicationModules.of(SmdApplication.class).verify();
    }
}
