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
package io.github.shiftinglabs.shifting.app.context;

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.app.git.command.GitCommandRunner;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceRepositoryContext;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.OptionalLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

class TestContextSpecSource
{
    private static final String PROTOCOL = "https://github.com/other/project/blob/master/PROTOCOL.md";

    @TempDir
    private Path repository;

    private final GitCommandRunner git = new GitCommandRunner();

    @Test
    void listsThePagesADirectorysCodeLinksMostCitedFirstAndLeavesOutWhatNeverIsASpec()
            throws IOException
    {
        command("init", "-q");
        Path plugin = Files.createDirectories(repository.resolve("plugin/storage/src"));
        Files.writeString(plugin.resolve("Checkpoints.java"), """
                // Licensed under http://www.apache.org/licenses/LICENSE-2.0
                // %1$s#action-reconciliation
                // %1$s#add-file-and-remove-file.
                // See https://github.com/owner/repository/issues/12011 and https://github.com/other/project
                // Port of https://github.com/other/project/blob/f5ebfbb/engine/src/main/scala/Checkpoints.scala#L40
                // Deletion vector ids are Z85 encoded: https://rfc.example.test/spec/32/
                // Discussed in https://example.slack.com/archives/C00000000/p1000000000000000 and https://issues.example.test/browse/PROJ-1246
                """.formatted(PROTOCOL));
        Files.writeString(plugin.resolve("Features.java"), "// " + PROTOCOL + "#table-features\n// https://guide.format.test/latest/batch.html\n");
        // Build files name XML namespaces and schemas; a home page states no rules. Whether a page is a spec is for the check to read.
        Files.writeString(plugin.getParent().resolve("pom.xml"),
                "<project xmlns=\"http://maven.apache.org/POM/4.0.0\" xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\"/>\n");
        Files.writeString(plugin.getParent().resolve("README.md"), "See https://format.test/ and https://app.vendor.test/trial\n");
        Files.writeString(repository.resolve("README.md"), PROTOCOL + "#outside-the-directory\n");
        command("add", ".");
        command("-c", "user.name=Test", "-c", "user.email=test@example.com", "commit", "-qm", "Fixture");
        ContextBaseline baseline = new ContextBaseline("main", command("rev-parse", "HEAD").strip());

        assertThat(ContextSpecSource.scan(git, workspace(), baseline, "plugin/storage/"))
                .extracting(ContextSpecSource::url, ContextSpecSource::kind, ContextSpecSource::links, ContextSpecSource::sections)
                .containsExactly(
                        tuple(PROTOCOL, ContextSpecSource.Kind.PAGE, 3, ImmutableList.of("action-reconciliation", "add-file-and-remove-file", "table-features")),
                        tuple("https://app.vendor.test/trial", ContextSpecSource.Kind.PAGE, 1, ImmutableList.of()),
                        tuple("https://example.slack.com/archives/C00000000/p1000000000000000", ContextSpecSource.Kind.PAGE, 1, ImmutableList.of()),
                        tuple("https://guide.format.test/latest/batch.html", ContextSpecSource.Kind.PAGE, 1, ImmutableList.of()),
                        tuple("https://issues.example.test/browse/PROJ-1246", ContextSpecSource.Kind.PAGE, 1, ImmutableList.of()),
                        tuple("https://rfc.example.test/spec/32/", ContextSpecSource.Kind.PAGE, 1, ImmutableList.of()),
                        tuple("https://github.com/other/project/blob/f5ebfbb/engine/src/main/scala/Checkpoints.scala", ContextSpecSource.Kind.REFERENCE_CODE, 1,
                                ImmutableList.of("L40")));
        assertThatThrownBy(() -> ContextSpecSource.scan(git, workspace(), baseline, "plugin/missing/"))
                .hasMessage("plugin/missing/ is not a directory on main at " + baseline.sha().substring(0, 12));
        assertThatThrownBy(() -> ContextSpecSource.scan(git, workspace(), baseline, "plugin/storage/src/Features.java/"))
                .hasMessageContaining("is not a directory on main");
    }

    private WorkspaceRepositoryContext workspace()
    {
        return new WorkspaceRepositoryContext("workspace", repository, 1, RepoRef.of("fork", "repository"), OptionalLong.of(7), RepoRef.of("owner", "repository"),
                "upstream", "origin", "main", ImmutableList.of());
    }

    private String command(String... arguments)
    {
        GitCommandRunner.Result result = git.run(repository, arguments);
        assertThat(result.successful()).as("%s: %s", String.join(" ", arguments), result.output()).isTrue();
        return result.output();
    }
}
