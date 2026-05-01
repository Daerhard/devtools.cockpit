package io.daerhard.devtools.cockpit.config

import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.context.event.ApplicationReadyEvent
import org.springframework.context.event.EventListener
import org.springframework.stereotype.Component

private val logger = KotlinLogging.logger {}

@Component
class BrowserLauncher(
    @Value("\${server.port:8090}") private val port: Int
) {

    @EventListener(ApplicationReadyEvent::class)
    fun openBrowser() {
        val url = "http://localhost:$port"
        logger.info { "Developer Cockpit ready at $url" }

        try {
            val os = System.getProperty("os.name").lowercase()
            val command = when {
                os.contains("mac") -> arrayOf("open", url)
                os.contains("win") -> arrayOf("cmd", "/c", "start", url)
                else -> arrayOf("xdg-open", url)
            }
            Runtime.getRuntime().exec(command)
            logger.info { "Browser opened at $url" }
        } catch (e: Exception) {
            logger.info { "Could not open browser automatically. Open $url manually." }
        }
    }
}
