package gratis;

import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

class ServerOptionsTest {

    // One shard unless asked: more only pay off with many connections (Day 7's benchmark).
    @Test
    void withoutTheShardsOptionItRunsOneShard() throws Exception {
        int port;
        try (ServerSocket socket = new ServerSocket(0)) {
            port = socket.getLocalPort();
        }
        String java = ProcessHandle.current().info().command().orElse("java");
        Process process = new ProcessBuilder(java, "-cp", System.getProperty("java.class.path"), "Main", "--port",
                String.valueOf(port)).redirectErrorStream(true).start();
        try (BufferedReader out = new BufferedReader(
                new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
            String banner = assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
                String line;
                while ((line = out.readLine()) != null && !line.startsWith("Gratis listening")) {
                    // skip any JVM warnings
                }
                return line;
            });
            assertEquals("Gratis listening on port " + port + " with 1 shard", banner);
        } finally {
            process.destroy();
            process.waitFor();
        }
    }
}
