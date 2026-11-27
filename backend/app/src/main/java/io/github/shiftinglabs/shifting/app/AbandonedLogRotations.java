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

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.util.Objects.requireNonNull;

@Component
@ConditionalOnProperty(name = "logging.file.name")
final class AbandonedLogRotations
{
    private static final Logger log = LoggerFactory.getLogger(AbandonedLogRotations.class);
    private final Path activeLog;
    private final Clock clock;

    AbandonedLogRotations(@Value("${logging.file.name}") Path activeLog, Clock clock)
    {
        this.activeLog = requireNonNull(activeLog, "activeLog is null").toAbsolutePath();
        this.clock = requireNonNull(clock, "clock is null");
    }

    @EventListener(ApplicationReadyEvent.class)
    public void clean()
    {
        // Logback's archive history overlooks the temporary file when compression is interrupted.
        Pattern rotated = Pattern.compile(Pattern.quote(activeLog.getFileName().toString()) + "\\.\\d{4}-\\d{2}-\\d{2}\\.\\d+\\.tmp");
        Instant cutoff = clock.instant().minus(Duration.ofDays(7));
        try (Stream<Path> entries = Files.list(activeLog.getParent())) {
            entries.filter(path -> rotated.matcher(path.getFileName().toString()).matches()).forEach(path -> {
                try {
                    if (Files.isRegularFile(path, NOFOLLOW_LINKS) && Files.getLastModifiedTime(path, NOFOLLOW_LINKS).toInstant().isBefore(cutoff)) {
                        Files.deleteIfExists(path);
                    }
                }
                catch (IOException failure) {
                    log.warn("Could not remove interrupted log rotation {}", path, failure);
                }
            });
        }
        catch (IOException | UncheckedIOException failure) {
            log.warn("Could not check for interrupted log rotations", failure);
        }
    }
}
