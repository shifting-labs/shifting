/*
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.shiftinglabs.shifting.app;

import io.github.shiftinglabs.shifting.app.workspace.WorkspaceRootMove;
import io.github.shiftinglabs.shifting.persistence.sqlite.config.SqlitePersistenceConfiguration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Import;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static java.nio.file.StandardCopyOption.COPY_ATTRIBUTES;

@SpringBootApplication
@Import(SqlitePersistenceConfiguration.class)
public final class ShiftingApplication
{
    private static final Logger log = LoggerFactory.getLogger(ShiftingApplication.class);

    private ShiftingApplication() {}

    public static void main(String[] args)
            throws IOException, InterruptedException
    {
        LauncherExitWatch.watchLauncher();
        // Create the app data directory before Spring Boot initialises SQLite; shifting.data-dir reads the same variable.
        Path dbDir = Optional.ofNullable(System.getenv("SHIFTING_DATA_DIR")).map(Path::of)
                .orElseGet(() -> Path.of(System.getProperty("user.home"), "Library", "Application Support", "Shifting"));
        Files.createDirectories(dbDir);
        log.debug("Database directory ready: {}", dbDir);
        // The previous backend drains requests for at most spring.lifecycle.timeout-per-shutdown-phase after a quit.
        if (!DataDirectoryLock.acquire(dbDir, Duration.ofSeconds(20))) {
            System.exit(1);
            return;
        }
        if (Boolean.getBoolean("shifting.dev.reset-data")) {
            backUpDatabases(dbDir);
        }
        SpringApplication application = new SpringApplication(ShiftingApplication.class);
        // Runs once the properties resolve and before any bean exists, so nothing has a workspace open while it moves.
        application.addListeners(new WorkspaceRootMove());
        application.run(args);
    }

    static void backUpDatabases(Path directory)
            throws IOException
    {
        List<Path> files = new ArrayList<>();
        try (var databases = Files.newDirectoryStream(directory, "shifting-*.db*")) {
            databases.forEach(files::add);
        }
        if (files.isEmpty()) {
            return;
        }
        Path backup = Files.createTempDirectory(directory, "database-backup-");
        // Keep a complete copy before unlinking any file, including SQLite's WAL.
        for (Path file : files) {
            Files.copy(file, backup.resolve(file.getFileName()), COPY_ATTRIBUTES);
        }
        List<Path> removed = new ArrayList<>();
        try {
            for (Path file : files) {
                Files.delete(file);
                removed.add(file);
            }
        }
        catch (IOException failure) {
            IOException resetFailure = new IOException("Database reset failed; a complete backup is in " + backup, failure);
            for (Path file : removed) {
                try {
                    Files.copy(backup.resolve(file.getFileName()), file, COPY_ATTRIBUTES);
                }
                catch (IOException restoreFailure) {
                    resetFailure.addSuppressed(restoreFailure);
                }
            }
            throw resetFailure;
        }
        log.info("Runtime database backed up to {}", backup);
    }
}
