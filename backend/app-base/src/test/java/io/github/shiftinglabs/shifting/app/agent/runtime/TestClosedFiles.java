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
package io.github.shiftinglabs.shifting.app.agent.runtime;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class TestClosedFiles
{
    @Test
    void closesEverySignInAlsoOfAnAccountAddedLater(@TempDir Path data)
            throws IOException
    {
        ClosedFiles closed = new ClosedFiles(data.resolve("credentials.key").toString(), "jdbc:sqlite:" + data.resolve("shifting.db") + "?foreign_keys=ON");
        assertThat(closed.paths()).contains(data.resolve("credentials.key"), data.resolve("shifting.db-wal"), data.resolve("codex-home/auth.json"), data.resolve("claude-token"));
        Path account = Files.createDirectories(data.resolve("codex-home/accounts/11111111-1111-4111-8111-111111111111"));
        assertThat(closed.paths()).contains(account.resolve("auth.json")).doesNotContain(account);
        assertThat(closed.in(data).build().deniedReads()).containsAll(closed.paths());
    }
}
