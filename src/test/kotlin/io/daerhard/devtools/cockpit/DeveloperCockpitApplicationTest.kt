package io.daerhard.devtools.cockpit

import org.junit.jupiter.api.Test
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.TestPropertySource

@SpringBootTest
@TestPropertySource(properties = [
    "cockpit.state-dir=/tmp/cockpit-test",
    "cockpit.claude.work-dir=/tmp/cockpit-test/workspace"
])
class DeveloperCockpitApplicationTest {

    @Test
    fun contextLoads() {
    }
}
