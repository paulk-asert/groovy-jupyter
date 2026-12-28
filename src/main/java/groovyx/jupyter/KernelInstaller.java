/*
 *  Licensed to the Apache Software Foundation (ASF) under one
 *  or more contributor license agreements.  See the NOTICE file
 *  distributed with this work for additional information
 *  regarding copyright ownership.  The ASF licenses this file
 *  to you under the Apache License, Version 2.0 (the
 *  "License"); you may not use this file except in compliance
 *  with the License.  You may obtain a copy of the License at
 *
 *    http://www.apache.org/licenses/LICENSE-2.0
 *
 *  Unless required by applicable law or agreed to in writing,
 *  software distributed under the License is distributed on an
 *  "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 *  KIND, either express or implied.  See the License for the
 *  specific language governing permissions and limitations
 *  under the License.
 */
package groovyx.jupyter;

import com.google.gson.GsonBuilder;
import groovy.lang.GroovySystem;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;

/**
 * {@code GroovyKernelLauncher --install}: installs the kernel it's run from where Jupyter looks for the user's
 * kernels, to run on the JDK that ran it. It copies the jars it runs from, so the kernel doesn't need the unzipped
 * release, or the download cache of a tool such as JBang, to stay where it was.
 */
final class KernelInstaller {

    // as defaultJvmArgs in build.gradle, which says why
    static final List<String> DEFAULT_JVM_ARGS = List.of("--add-modules=ALL-SYSTEM", "--enable-native-access=ALL-UNNAMED");

    static final String USAGE = """
            Usage: GroovyKernelLauncher <connection_file>       runs a kernel, as Jupyter does
                   GroovyKernelLauncher --install [options]     installs this kernel for Jupyter

            Options:
              --name=NAME            what Jupyter and notebooks call the kernel (default: groovy)
              --display-name=TEXT    what the kernel picker shows (default: Groovy and its version)
              --java=PATH            the java command that runs the kernel (default: the one running this)
              --java-opt=FLAG        a JVM flag for the kernel, after the usual ones; repeat it for more
              --force                replaces a kernel that has the same name
            """;

    /** The pictures Jupyter shows for a kernel, by the names it looks for. */
    static final List<String> LOGOS = List.of("logo-svg.svg", "logo-64x64.png", "logo-32x32.png");

    private KernelInstaller() {
    }

    /** What went wrong, in words for the user. */
    static final class InstallException extends Exception {
        InstallException(String message) {
            super(message);
        }
    }

    /** Runs the command line, returning the exit code. */
    static int run(String[] args, PrintStream out, PrintStream err) {
        if (args.length > 0 && args[0].equals("--help")) {
            out.print(USAGE);
            return 0;
        }
        try {
            Path java = Path.of(System.getProperty("java.home"), "bin", isWindows() ? "java.exe" : "java");
            Path kernels = dataDir(System.getenv(), System.getProperty("os.name"), Path.of(System.getProperty("user.home")))
                    .resolve("kernels");
            Path dir = install(List.of(args), System.getProperty("java.class.path"), java, kernels);
            out.println("Installed the kernel '" + dir.getFileName() + "' in " + dir);
            return 0;
        } catch (InstallException e) {
            err.println(e.getMessage());
            return 2;
        } catch (IOException e) {
            err.println("Couldn't install the kernel: " + e);
            return 1;
        }
    }

    static Path install(List<String> args, String classPath, Path java, Path kernels) throws InstallException, IOException {
        String name = "groovy";
        String displayName = "Groovy " + GroovySystem.getVersion();
        String javaCommand = java.toString();
        List<String> jvmArgs = new ArrayList<>(DEFAULT_JVM_ARGS);
        boolean install = false;
        boolean force = false;
        for (int i = 0; i < args.size(); i++) {
            String option = args.get(i);
            String value = null;
            int equals = option.indexOf('=');
            if (equals > 0) {
                value = option.substring(equals + 1);
                option = option.substring(0, equals);
            }
            boolean flag = option.equals("--install") || option.equals("--force");
            if (flag && value != null) {
                throw new InstallException(option + " takes no value");
            }
            if (!flag && List.of("--name", "--display-name", "--java", "--java-opt").contains(option)) {
                if (value == null && i + 1 < args.size()) {
                    value = args.get(++i); // --name groovy25, as well as --name=groovy25
                }
                if (value == null || value.isBlank()) {
                    throw new InstallException(option + " needs a value");
                }
            }
            switch (option) {
                case "--install" -> install = true;
                case "--force" -> force = true;
                case "--name" -> name = value;
                case "--display-name" -> displayName = value;
                case "--java" -> javaCommand = value;
                case "--java-opt" -> jvmArgs.add(value);
                default -> throw new InstallException("Unknown option: " + option + "\n\n" + USAGE);
            }
        }
        if (!install) {
            throw new InstallException("These options go with --install\n\n" + USAGE);
        }
        // Jupyter's own rule, except that it lets a name start with punctuation, as .. does
        if (!name.matches("[A-Za-z0-9][A-Za-z0-9._-]*")) {
            throw new InstallException("The name can have only letters, digits, '.', '_' and '-' in it, and starts with a letter or digit: " + name);
        }
        // a path, rather than a command to look up on the PATH: a mistyped one would only show as a kernel that won't start
        if (javaCommand.contains("/") || javaCommand.contains(File.separator)) {
            Path path = Path.of(javaCommand).toAbsolutePath();
            if (!Files.isRegularFile(path)) {
                throw new InstallException("No java command at " + path);
            }
            javaCommand = path.toString(); // links stay, as SDKMAN's current is one
        }

        Path target = kernels.resolve(name);
        boolean replace = Files.exists(target, LinkOption.NOFOLLOW_LINKS);
        if (replace && !force) {
            throw new InstallException("There's already a kernel called '" + name + "' in " + target
                    + "\nAdd --force to replace it, or --name to give this one another name");
        }
        List<Path> jars = jars(classPath);

        // put together beside its final place, so that a failure leaves any earlier kernel as it was
        Files.createDirectories(kernels);
        Path work = Files.createTempDirectory(kernels, ".installing-");
        try {
            Path staged = Files.createDirectory(work.resolve("new"));
            Path lib = Files.createDirectory(staged.resolve("lib"));
            for (Path jar : jars) {
                Files.copy(jar, lib.resolve(jar.getFileName()));
            }
            List<String> argv = new ArrayList<>(List.of(javaCommand));
            argv.addAll(jvmArgs);
            argv.addAll(List.of("-cp", "{resource_dir}/lib/*", GroovyKernelLauncher.class.getName(), "{connection_file}"));
            Map<String, Object> spec = new LinkedHashMap<>();
            spec.put("argv", argv);
            spec.put("display_name", displayName);
            spec.put("language", "groovy");
            spec.put("interrupt_mode", "message");
            spec.put("env", Map.of());
            spec.put("metadata", Map.of("debugger", true)); // for JupyterLab's Variables panel
            Files.writeString(staged.resolve("kernel.json"),
                    new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(spec) + "\n");
            for (String logo : LOGOS) {
                try (InputStream in = KernelInstaller.class.getResourceAsStream("logo/" + logo)) {
                    Files.copy(in, staged.resolve(logo));
                }
            }
            Path old = work.resolve("old");
            if (replace) {
                Files.move(target, old, StandardCopyOption.ATOMIC_MOVE);
            }
            try {
                Files.move(staged, target, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException e) {
                if (replace) {
                    Files.move(old, target, StandardCopyOption.ATOMIC_MOVE);
                }
                throw e;
            }
        } finally {
            delete(work);
        }
        return target;
    }

    private static List<Path> jars(String classPath) throws InstallException {
        List<Path> jars = new ArrayList<>();
        Map<String, Path> names = new LinkedHashMap<>();
        for (String entry : classPath.split(File.pathSeparator)) {
            Path jar = Path.of(entry).toAbsolutePath().normalize();
            if (!Files.isRegularFile(jar)) {
                throw new InstallException("Can only install from jars, and this isn't one: " + jar);
            }
            Path same = names.putIfAbsent(jar.getFileName().toString(), jar);
            if (same == null) {
                jars.add(jar);
            } else if (!same.equals(jar)) {
                throw new InstallException("Two jars have the same name: " + same + " and " + jar);
            }
        }
        return jars;
    }

    /** Where Jupyter keeps the user's kernels and more, as {@code jupyter --data-dir} says. */
    static Path dataDir(Map<String, String> env, String osName, Path home) {
        String set = env.get("JUPYTER_DATA_DIR");
        if (set != null && !set.isBlank()) {
            return Path.of(set);
        }
        String os = osName.toLowerCase(Locale.ROOT);
        if (os.contains("mac")) {
            return home.resolve("Library").resolve("Jupyter");
        }
        if (os.contains("win")) {
            String appData = env.get("APPDATA");
            return (appData == null || appData.isBlank() ? home.resolve("AppData").resolve("Roaming") : Path.of(appData))
                    .resolve("jupyter");
        }
        String xdg = env.get("XDG_DATA_HOME");
        return (xdg == null || xdg.isBlank() ? home.resolve(".local").resolve("share") : Path.of(xdg)).resolve("jupyter");
    }

    private static boolean isWindows() {
        return System.getProperty("os.name").toLowerCase(Locale.ROOT).contains("win");
    }

    private static void delete(Path dir) {
        try (Stream<Path> files = Files.walk(dir)) { // doesn't follow links
            for (Path file : files.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(file);
            }
        } catch (IOException e) {
            System.err.println("Couldn't delete all of " + dir + ", which is no longer needed: " + e);
        }
    }
}
