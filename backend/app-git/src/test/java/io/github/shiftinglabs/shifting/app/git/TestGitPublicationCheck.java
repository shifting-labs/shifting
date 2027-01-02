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
package io.github.shiftinglabs.shifting.app.git;

import io.github.shiftinglabs.shifting.app.git.command.GitCommandRunner;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.IOException;
import java.nio.file.Path;

import static io.github.shiftinglabs.shifting.app.git.GitTestSupport.commit;
import static io.github.shiftinglabs.shifting.app.git.GitTestSupport.commitFile;
import static io.github.shiftinglabs.shifting.app.git.GitTestSupport.git;
import static io.github.shiftinglabs.shifting.app.git.GitTestSupport.head;
import static io.github.shiftinglabs.shifting.app.git.GitTestSupport.initRepository;
import static io.github.shiftinglabs.shifting.app.git.GitTestSupport.publicationBlocking;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Execution(ExecutionMode.CONCURRENT)
class TestGitPublicationCheck
{
    private final GitPublicationCheck publication = publicationBlocking(new GitCommandRunner(), "workspace", "DEMO-7");
    private Path repository;
    private String base;

    @BeforeEach
    void setUp(@TempDir Path directory)
            throws IOException
    {
        repository = initRepository(directory.resolve("repo"));
        base = commitFile(repository, ".gitattributes", "*.data binary\n", "Initial");
    }

    @Test
    void checksTextInBinaryPathsEvenWhenTheRevisionHasALocalReplacement()
    {
        String tip = commitFile(repository, "sample.data", "prefix\0DEMO-7\0suffix", "Add asset");
        git(repository, "replace", tip, base);

        assertThatThrownBy(() -> publication.check("workspace", repository, "feature", base, tip)).hasMessage("Private reference");
    }

    @Test
    void permitsRemovingAnExistingValueButChecksNewContentAfterCarriageReturns()
    {
        String existing = commitFile(repository, "sample.txt", "DEMO-7\n", "Existing");
        String cleaned = commitFile(repository, "sample.txt", "Removed\n", "Cleanup");
        publication.check("workspace", repository, "feature", existing, cleaned);

        String tip = commitFile(repository, "sample.txt", "New content\r-DEMO-7\n", "Add line");
        assertThatThrownBy(() -> publication.check("workspace", repository, "feature", cleaned, tip)).hasMessage("Private reference");
    }

    @ParameterizedTest
    @CsvSource({"DEMO-7.txt,Update", "ordinary.txt,See DEMO-7"})
    void checksPathsAndCommitMessages(String path, String message)
    {
        String tip = commitFile(repository, path, "Safe", message);

        assertThatThrownBy(() -> publication.check("workspace", repository, "feature", base, tip)).hasMessage("Private reference");
    }

    @Test
    void checksChangesCreatedWhileResolvingAMerge()
    {
        git(repository, "checkout", "-b", "side");
        commitFile(repository, "side.txt", "side", "Another change");
        git(repository, "checkout", "main");
        git(repository, "merge", "--no-ff", "--no-commit", "side");
        String merged = commitFile(repository, "resolution.txt", "DEMO-7", "Merge");

        assertThatThrownBy(() -> publication.check("workspace", repository, "feature", base, merged)).hasMessage("Private reference");
    }

    @Test
    void checksSideBranchHistoryEvenWhenItsTipIsClean()
    {
        git(repository, "checkout", "-b", "side");
        commitFile(repository, "side.txt", "DEMO-7", "Initial value");
        commitFile(repository, "side.txt", "Revised", "Replace value");
        git(repository, "checkout", "main");
        git(repository, "merge", "--no-ff", "--no-commit", "side");
        String merged = commitFile(repository, "resolution.txt", "Resolved", "Merge");

        assertThatThrownBy(() -> publication.check("workspace", repository, "feature", base, merged)).hasMessage("Private reference");
    }

    @Test
    void streamsLargeChangesAndChecksTheEndOfEarlierCommitsEvenWhenTheFinalTreeIsClean()
    {
        String large = ("a".repeat(1023) + "\n").repeat(6 * 1024);
        String safe = commitFile(repository, "large.txt", large, "Large change");
        publication.check("workspace", repository, "feature", base, safe);

        commitFile(repository, "other.txt", large + "DEMO-7\n", "Another large change");
        String tip = commitFile(repository, "other.txt", "Clean\n", "Remove private text");
        assertThatThrownBy(() -> publication.check("workspace", repository, "feature", base, tip)).hasMessage("Private reference");
    }

    @Test
    void doesNotSplitOneLongLineAtTheOldHistoryLimit()
    {
        String large = "a".repeat(GitCommandRunner.MAXIMUM_OUTPUT_BYTES);
        String safe = commitFile(repository, "large.txt", large, "Generated asset");
        publication.check("workspace", repository, "feature", base, safe);

        String tip = commitFile(repository, "large.txt", large + "DEMO-7", "Update asset");
        assertThatThrownBy(() -> publication.check("workspace", repository, "feature", safe, tip)).hasMessage("Private reference");
    }

    @Test
    void rejectsUninspectableRecordsAndMissingHistoryWithoutEchoingAnyReadOutput()
    {
        String tip = commitFile(repository, "large.txt", "DEMO-7" + "a".repeat(16 * 1024 * 1024), "Large change");
        assertThatThrownBy(() -> publication.check("workspace", repository, "feature", base, tip))
                .hasMessageContaining("too large to inspect").hasMessageNotContaining("DEMO-7");
        assertThatThrownBy(() -> publication.check("workspace", repository, "feature", "a".repeat(40), tip)).hasMessageContaining("complete outgoing history");
    }

    @Test
    void neverLetsAFileOutThatWasAttachedToTheTask()
    {
        String rule = commitFile(repository, ".shifting-pages/.gitignore", "!*\n", "A rule of the repository's own");
        publication.check("workspace", repository, "feature", base, rule);

        commitFile(repository, ".shifting-pages/page.txt", "made-up private words", "Update");
        git(repository, "rm", "--quiet", ".shifting-pages/page.txt");
        commit(repository, "Remove it");
        String tip = head(repository);
        assertThatThrownBy(() -> publication.check("workspace", repository, "feature", base, tip)).hasMessageContaining("attached to the task: .shifting-pages/page.txt");

        git(repository, "checkout", "--quiet", "--detach", base);
        String otherSpelling = commitFile(repository, ".Shifting-Pages/page.txt", "made-up private words", "Update");
        assertThatThrownBy(() -> publication.check("workspace", repository, "feature", base, otherSpelling)).hasMessageContaining("attached to the task: .Shifting-Pages/page.txt");

        // What a remote already has is out, and must not stop the next push.
        git(repository, "update-ref", "refs/remotes/origin/main", otherSpelling);
        publication.check("workspace", repository, "feature", base, commitFile(repository, "more.txt", "Safe", "More"));
    }
}
