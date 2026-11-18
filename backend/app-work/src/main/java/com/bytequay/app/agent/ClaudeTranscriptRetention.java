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
package com.bytequay.app.agent;

import com.bytequay.app.agent.runtime.AgentProperties;
import com.bytequay.app.agent.runtime.LaneAgents;
import com.bytequay.app.service.settings.ClaudeAccounts;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.DirectoryNotEmptyException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.stream.Stream;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.util.Objects.requireNonNull;

@Component
@ConditionalOnProperty(name = "bytequay.agent.claude-enabled", havingValue = "true")
final class ClaudeTranscriptRetention
{
    private static final Logger log = LoggerFactory.getLogger(ClaudeTranscriptRetention.class);

    private final Path home;
    private final ClaudeAccounts accounts;
    private final Duration retention;
    private final Clock clock;

    ClaudeTranscriptRetention(AgentProperties properties, ClaudeAccounts accounts, @Value("${bytequay.agent.session-retention-days:30}") int days, Clock clock)
    {
        this.home = properties.claudeHome();
        this.accounts = requireNonNull(accounts, "accounts is null");
        this.retention = LaneAgents.sessions(days);
        this.clock = requireNonNull(clock, "clock is null");
    }

    @Scheduled(initialDelayString = "PT2M", fixedDelayString = "PT6H")
    public void sweep()
    {
        if (!Files.isDirectory(home, NOFOLLOW_LINKS)) {
            return;
        }
        Instant cutoff = clock.instant().minus(retention);
        pruneHome(home, cutoff);
        Path named = home.resolve("accounts");
        if (Files.isDirectory(named, NOFOLLOW_LINKS)) {
            accounts.list().forEach(account -> pruneHome(named.resolve(account.id()), cutoff));
        }
    }

    static void pruneHome(Path home, Instant cutoff)
    {
        Path projects = home.resolve("projects");
        if (!Files.isDirectory(home, NOFOLLOW_LINKS) || !Files.isDirectory(projects, NOFOLLOW_LINKS)) {
            return;
        }
        try (Stream<Path> children = Files.list(projects.toRealPath())) {
            children.filter(project -> Files.isDirectory(project, NOFOLLOW_LINKS)).forEach(project -> {
                try {
                    pruneProject(project, cutoff);
                }
                catch (IOException | UncheckedIOException failure) {
                    log.warn("Could not check a Claude transcript directory for expiration", failure);
                }
            });
        }
        catch (IOException | UncheckedIOException failure) {
            log.warn("Could not list Claude transcript directories for expiration", failure);
        }
    }

    private static void pruneProject(Path project, Instant cutoff)
            throws IOException
    {
        // A resumed subagent updates its file without touching the parent directory's modification time.
        List<Path> entries = new ArrayList<>();
        try (Stream<Path> tree = Files.walk(project)) {
            for (Iterator<Path> paths = tree.iterator(); paths.hasNext(); ) {
                Path entry = paths.next();
                BasicFileAttributes attrs = Files.readAttributes(entry, BasicFileAttributes.class, NOFOLLOW_LINKS);
                if (!(attrs.isDirectory() || attrs.isRegularFile()) || !attrs.lastModifiedTime().toInstant().isBefore(cutoff)) {
                    return;
                }
                entries.add(entry);
            }
        }

        // Only remove entries we inspected. A new file keeps its directory even if it arrived after the age check.
        for (Path entry : entries.reversed()) {
            if (!entry.toRealPath().equals(entry)) {
                return;
            }
            BasicFileAttributes attrs = Files.readAttributes(entry, BasicFileAttributes.class, NOFOLLOW_LINKS);
            if (!attrs.isDirectory() && (!attrs.isRegularFile() || !attrs.lastModifiedTime().toInstant().isBefore(cutoff))) {
                return;
            }
            try {
                Files.delete(entry);
            }
            catch (DirectoryNotEmptyException changed) {
                return;
            }
        }
    }
}
