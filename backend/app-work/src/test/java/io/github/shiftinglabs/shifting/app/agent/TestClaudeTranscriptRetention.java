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
package io.github.shiftinglabs.shifting.app.agent;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

class TestClaudeTranscriptRetention
{
    @Test
    void protectsNestedActivityAndRemovesOnlyExpiredProjects(@TempDir Path home)
            throws IOException
    {
        Path projects = Files.createDirectories(home.resolve("projects"));
        Path resumed = Files.createDirectories(projects.resolve("resumed/thread/subagents")).resolve("child.jsonl");
        Path stale = Files.createDirectories(projects.resolve("expired/thread/subagents")).resolve("child.jsonl");
        Files.writeString(resumed, "started");
        Files.writeString(stale, "finished");
        Instant cutoff = Instant.now().minusSeconds(60);
        try (Stream<Path> entries = Files.walk(projects)) {
            for (Path entry : entries.toList()) {
                Files.setLastModifiedTime(entry, FileTime.from(cutoff.minusSeconds(60)));
            }
        }
        Files.writeString(resumed, "recent child output");

        ClaudeTranscriptRetention.pruneHome(home, cutoff);

        assertThat(resumed).hasContent("recent child output");
        assertThat(projects.resolve("expired")).doesNotExist();
    }

    @Test
    void keepsLinkedProjectsAndTargets(@TempDir Path root)
            throws IOException
    {
        Path home = root.resolve("profile");
        Path projects = Files.createDirectories(home.resolve("projects"));
        Path outside = Files.createDirectories(root.resolve("other"));
        Path evidence = Files.writeString(outside.resolve("child.jsonl"), "keep");
        Path link = Files.createSymbolicLink(projects.resolve("linked"), outside);
        Path project = Files.createDirectory(projects.resolve("real"));
        Path nested = Files.createSymbolicLink(project.resolve("subagent"), evidence);

        ClaudeTranscriptRetention.pruneHome(home, Instant.now().plusSeconds(60));

        assertThat(link).isSymbolicLink();
        assertThat(nested).isSymbolicLink();
        assertThat(evidence).hasContent("keep");
    }
}
