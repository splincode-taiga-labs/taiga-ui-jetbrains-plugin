package org.taigaui.designtokens.mcp;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Arrays;

public final class TaigaMcpLauncher {
    private TaigaMcpLauncher() {}

    public static void main(String[] args) throws IOException, InterruptedException {
        String[] endpoint = Files.readString(Path.of(args[0])).strip().split(" ");
        long pid = Long.parseLong(endpoint[0]);
        Instant started = Instant.parse(endpoint[1]);
        int port = Integer.parseInt(endpoint[2]);
        boolean running = ProcessHandle.of(pid)
                .filter(ProcessHandle::isAlive)
                .flatMap(process -> process.info().startInstant())
                .filter(started::equals)
                .isPresent();
        if (!running || port < 1 || port > 65535) {
            System.err.println("Open the matching WebStorm profile with MCP Server enabled, then retry.");
            System.exit(1);
        }

        ProcessBuilder runner = new ProcessBuilder(Arrays.copyOfRange(args, 1, args.length)).inheritIO();
        runner.environment().put("IJ_MCP_SERVER_PORT", Integer.toString(port));
        Process process = runner.start();
        Runtime.getRuntime().addShutdownHook(new Thread(process::destroy));
        System.exit(process.waitFor());
    }
}
