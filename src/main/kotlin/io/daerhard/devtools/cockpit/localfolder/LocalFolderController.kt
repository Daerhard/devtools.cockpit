package io.daerhard.devtools.cockpit.localfolder

import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/api/local-folders")
class LocalFolderController(private val service: LocalFolderService) {

    @GetMapping
    fun list(): ResponseEntity<Map<String, Any>> =
        ResponseEntity.ok(mapOf("folders" to service.load()))

    @PostMapping
    fun add(@RequestBody body: Map<String, String>): ResponseEntity<Map<String, Any>> {
        val path = body["path"] ?: return ResponseEntity.badRequest().build()
        return ResponseEntity.ok(mapOf("folders" to service.add(path)))
    }

    @DeleteMapping("/{index}")
    fun remove(@PathVariable index: Int): ResponseEntity<Map<String, Any>> =
        ResponseEntity.ok(mapOf("folders" to service.remove(index)))
}
