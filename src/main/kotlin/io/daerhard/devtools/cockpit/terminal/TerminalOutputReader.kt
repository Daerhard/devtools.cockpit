package io.daerhard.devtools.cockpit.terminal

import io.github.oshai.kotlinlogging.KotlinLogging
import java.io.InputStream
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean

private val logger = KotlinLogging.logger {}

class TerminalOutputReader(
    private val inputStream: InputStream,
    private val sessionId: String
) : Runnable {

    private val buffer = ConcurrentLinkedQueue<ByteArray>()
    private val running = AtomicBoolean(true)

    override fun run() {
        val bytes = ByteArray(4096)
        try {
            while (running.get()) {
                val read = inputStream.read(bytes)
                if (read == -1) break
                if (read > 0) {
                    buffer.add(bytes.copyOf(read))
                }
            }
        } catch (e: Exception) {
            if (running.get()) {
                logger.error(e) { "Error reading terminal output for session $sessionId" }
            }
        }
    }

    fun drainBuffer(): ByteArray {
        val chunks = mutableListOf<ByteArray>()
        var total = 0
        while (buffer.isNotEmpty()) {
            val chunk = buffer.poll() ?: break
            chunks.add(chunk)
            total += chunk.size
        }
        if (chunks.isEmpty()) return ByteArray(0)
        val result = ByteArray(total)
        var offset = 0
        for (chunk in chunks) {
            chunk.copyInto(result, offset)
            offset += chunk.size
        }
        return result
    }

    fun stop() {
        running.set(false)
        try { inputStream.close() } catch (_: Exception) {}
    }
}
