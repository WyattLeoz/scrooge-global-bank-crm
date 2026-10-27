package com.scrooge.crm.engagementoutreach.support;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Builds the real HTTP fixture through its independent service POM. */
public final class ClientManagementFixtureBuild {
    private ClientManagementFixtureBuild() {}

    public static Process start(Path root, Path classpath, Path buildLog) throws IOException {
        var command = new ArrayList<String>();
        if (System.getProperty("os.name").toLowerCase(Locale.ROOT).contains("windows")) {
            command.addAll(List.of("cmd.exe", "/d", "/c", "mvn.cmd"));
        } else {
            command.add("mvn");
        }
        command.addAll(List.of("-q", "-f", root.resolve("services/client-management/pom.xml").toString(),
            "-DskipTests", "test-compile", "dependency:build-classpath", "-Dmdep.outputFile=" + classpath));
        return new ProcessBuilder(command).directory(root.toFile()).redirectErrorStream(true)
            .redirectOutput(buildLog.toFile()).start();
    }
}
