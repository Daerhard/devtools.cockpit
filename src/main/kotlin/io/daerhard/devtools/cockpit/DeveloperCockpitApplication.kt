package io.daerhard.devtools.cockpit

import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.context.properties.ConfigurationPropertiesScan
import org.springframework.boot.runApplication

@SpringBootApplication
@ConfigurationPropertiesScan
class DeveloperCockpitApplication

fun main(args: Array<String>) {
    runApplication<DeveloperCockpitApplication>(*args)
}
