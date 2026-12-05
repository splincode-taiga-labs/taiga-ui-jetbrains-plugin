package org.taigaui.designtokens.mcp;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public final class TaigaMcpLauncherTest {
    @Rule
    public TemporaryFolder temporary = new TemporaryFolder();

    @Test
    public void reusesTheSameCommandWhenThePortChanges() throws Exception {
        Path endpoint = temporary.newFile().toPath();
        String[] command = launchCommand(endpoint);
        Instant started = ProcessHandle.current().info().startInstant().orElseThrow();

        Files.writeString(endpoint, ProcessHandle.current().pid() + " " + started + " 64342");
        assertEquals("64342|/workspace/my app", run(command, 0));

        Files.writeString(endpoint, ProcessHandle.current().pid() + " " + started + " 64343");
        assertEquals("64343|/workspace/my app", run(command, 0));
    }

    @Test
    public void rejectsAnEndpointFromADifferentProcessLifetime() throws Exception {
        Path endpoint = temporary.newFile().toPath();
        Files.writeString(endpoint, ProcessHandle.current().pid() + " " + Instant.EPOCH + " 64342");

        assertTrue(run(launchCommand(endpoint), 1).contains("Open the matching WebStorm profile"));
    }

    private String[] launchCommand(Path endpoint) throws IOException {
        Path java = Path.of(System.getProperty("java.home"), "bin", "java");
        Path classes = temporary.newFolder().toPath();
        copyClass(TaigaMcpLauncher.class, classes);
        copyClass(EchoEnvironment.class, classes);
        return new String[]{java.toString(), "-cp", classes.toString(), TaigaMcpLauncher.class.getName(),
                endpoint.toString(), java.toString(), "-cp", classes.toString(), EchoEnvironment.class.getName()};
    }

    private static void copyClass(Class<?> type, Path classes) throws IOException {
        String resource = type.getName().replace('.', '/') + ".class";
        Path target = classes.resolve(resource);
        Files.createDirectories(target.getParent());
        try (var input = Objects.requireNonNull(type.getResourceAsStream("/" + resource))) {
            Files.copy(input, target);
        }
    }

    private static String run(String[] command, int exitCode) throws Exception {
        ProcessBuilder builder = new ProcessBuilder(command);
        builder.environment().put("IJ_MCP_SERVER_PORT", "7777");
        builder.environment().put("IJ_MCP_SERVER_PROJECT_PATH", "/workspace/my app");
        Process process = builder.start();
        try {
            assertTrue(process.waitFor(15, TimeUnit.SECONDS));
            assertEquals(exitCode, process.exitValue());
            var output = exitCode == 0 ? process.getInputStream() : process.getErrorStream();
            return new String(output.readAllBytes()).strip();
        } finally {
            process.destroyForcibly();
        }
    }

    public static final class EchoEnvironment {
        public static void main(String[] args) {
            System.out.println(System.getenv("IJ_MCP_SERVER_PORT") + "|" + System.getenv("IJ_MCP_SERVER_PROJECT_PATH"));
        }
    }
}
