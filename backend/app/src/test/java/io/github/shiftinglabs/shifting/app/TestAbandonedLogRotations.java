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

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;

class TestAbandonedLogRotations
{
    @Test
    void removesOnlyOldTemporaryFilesForThisLog(@TempDir Path directory)
            throws IOException
    {
        Instant now = Instant.parse("2026-06-12T12:00:00Z");
        Path active = Files.createFile(directory.resolve("backend.log"));
        Path stale = Files.createFile(directory.resolve("backend.log.2026-01-01.01234.tmp"));
        Path recent = Files.createFile(directory.resolve("backend.log.2026-06-12.05678.tmp"));
        Path archive = Files.createFile(directory.resolve("backend.log.2026-01-01.0.gz"));
        Path unrelated = Files.createFile(directory.resolve("other.log.2026-01-01.01234.tmp"));
        Path linked = Files.createSymbolicLink(directory.resolve("backend.log.2026-01-02.01234.tmp"), unrelated);
        Files.setLastModifiedTime(stale, FileTime.from(Instant.EPOCH));
        Files.setLastModifiedTime(archive, FileTime.from(Instant.EPOCH));
        Files.setLastModifiedTime(unrelated, FileTime.from(Instant.EPOCH));
        Files.setLastModifiedTime(recent, FileTime.from(now));

        new AbandonedLogRotations(active, Clock.fixed(now, ZoneOffset.UTC)).clean();

        assertThat(stale).doesNotExist();
        assertThat(active).exists();
        assertThat(recent).exists();
        assertThat(archive).exists();
        assertThat(unrelated).exists();
        assertThat(linked).isSymbolicLink();
    }
}
