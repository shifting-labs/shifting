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
package io.github.shiftinglabs.shifting.app.guide;

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.app.guide.GuideSources.Snapshot;
import io.github.shiftinglabs.shifting.app.service.hosting.HostingPullRequestService;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestRead;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestRefreshService;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestService;
import io.github.shiftinglabs.shifting.core.domain.DiffFile;
import io.github.shiftinglabs.shifting.core.hosting.HostingPullRequestSnapshot;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Optional;

import static io.github.shiftinglabs.shifting.app.guide.GuideFixtures.observed;
import static io.github.shiftinglabs.shifting.app.guide.GuideFixtures.stored;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class TestGuideSources
{
    private static final String HEAD = "a".repeat(40);
    private static final String BASE = "b".repeat(40);
    private static final String OTHER = "c".repeat(40);
    private static final PullRequestRead ROUTE = GuideFixtures.route(9);

    private final HostingPullRequestService hosting = mock(HostingPullRequestService.class);
    private final PullRequestService pullRequests = mock(PullRequestService.class);
    private final PullRequestRefreshService refresh = mock(PullRequestRefreshService.class);
    private final GuideSources sources = new GuideSources(hosting, pullRequests, refresh);

    @Test
    void checksLiveCoordinatesBeforeAndAfterTheTurn()
    {
        when(hosting.refresh(ROUTE.session(), 12, 7, false)).thenReturn(observed(OTHER, BASE), observed(HEAD, OTHER));
        assertThatThrownBy(() -> sources.read(ROUTE, HEAD)).isInstanceOf(ResponseStatusException.class).hasMessageContaining("409");
        assertThatThrownBy(() -> sources.checkHead(ROUTE, HEAD, Optional.of(BASE))).isInstanceOf(ResponseStatusException.class).hasMessageContaining("base changed");
        verifyNoInteractions(pullRequests, refresh);
    }

    @Test
    void hydratesTheChosenRequestAndRefusesUnvalidatedBytes()
    {
        HostingPullRequestSnapshot fresh = observed(HEAD, BASE);
        when(hosting.refresh(ROUTE.session(), 12, 7, false)).thenReturn(fresh);
        when(pullRequests.findStoredDetail(ROUTE)).thenReturn(Optional.of(stored(fresh)));
        when(pullRequests.getValidatedPullRequestDiffFiles(ROUTE, HEAD))
                .thenThrow(new ResponseStatusException(HttpStatus.CONFLICT))
                .thenReturn(ImmutableList.of(new DiffFile("limit.conf", "modified", 1, 1, "@@ -1 +1 @@\n-10\n+20")));
        Snapshot result = sources.read(ROUTE, HEAD);
        verify(refresh).refreshAllDetail(ROUTE);
        assertThat(result.base()).contains(BASE);
        assertThat(result.evidence()).extracting(GuideEvidence::excerpt).containsExactly("Raise the default", "20", "10");
        assertThat(result.gaps()).anyMatch(message -> message.contains("reports 2 changed files"));
    }

    @Test
    void detectsCacheMovementWhileReadingThePatch()
    {
        HostingPullRequestSnapshot fresh = observed(HEAD, BASE);
        when(hosting.refresh(ROUTE.session(), 12, 7, false)).thenReturn(fresh);
        when(pullRequests.findStoredDetail(ROUTE)).thenReturn(Optional.of(stored(fresh))).thenReturn(Optional.of(stored(observed(HEAD, OTHER))));
        when(pullRequests.getValidatedPullRequestDiffFiles(ROUTE, HEAD)).thenReturn(ImmutableList.of());
        assertThatThrownBy(() -> sources.read(ROUTE, HEAD)).isInstanceOf(ResponseStatusException.class).hasMessageContaining("stored patch");
    }

    @Test
    void anchorsTheTwoSidesOfThePatchSeparately()
    {
        String patch = "@@ -18,4 +27,3 @@\n context\n-old\n+new\n tail\n-removed\n@@ -55 +63,2 @@\n return\n+added\n\\ No newline at end of file";
        Snapshot result = collect("why\nhere", ImmutableList.of(new DiffFile("src/Main.java", "modified", 2, 2, patch)));
        assertThat(result.evidence()).extracting(GuideEvidence::id).doesNotHaveDuplicates();
        assertThat(result.evidence()).extracting(source -> source.kind() + "@" + source.startLine() + "-" + source.endLine() + " " + source.excerpt())
                .containsExactlyInAnyOrder("description@1-2 why\nhere", "code@27-29 context\nnew\ntail", "removed@19-19 old", "removed@21-21 removed", "code@63-64 return\nadded");
        assertThat(result.gaps()).isEmpty();
    }

    @Test
    void skipsUnavailableAndOverlongLinesWithoutChangingLineNumbers()
    {
        Snapshot result = collect(null, ImmutableList.of(new DiffFile("binary", "added", 0, 0, null),
                new DiffFile("src/test/Example.java", "added", 2, 0, "@@ -0,0 +1,2 @@\n+" + "x".repeat(3_000) + "\n+assertCorrect();")));
        assertThat(result.evidence()).containsExactly(new GuideEvidence("e1", "test-source", "src/test/Example.java", 2, 2, "assertCorrect();"));
        assertThat(result.gaps()).anyMatch(message -> message.contains("no usable text")).anyMatch(message -> message.contains("too long"));
    }

    @Test
    void samplesLargePatchesDeterministicallyAndPreservesTestsAndDocs()
    {
        ImmutableList.Builder<DiffFile> patches = ImmutableList.builder();
        for (int index = 0; index < 100; index++) {
            patches.add(new DiffFile("src/Item" + index + ".java", "added", 30, 0, "@@ -0,0 +1,30 @@\n" + ("+" + "x".repeat(50) + "\n").repeat(30)));
        }
        patches.add(new DiffFile("doc/Guide.md", "added", 1, 0, "@@ -0,0 +1 @@\n+New default"));
        patches.add(new DiffFile("src/test/Examples.java", "added", 1, 0, "@@ -0,0 +1 @@\n+assertThat(limit).isEqualTo(20);"));
        List<DiffFile> files = patches.build();
        Snapshot result = collect("Change the default", files);
        assertThat(collect("Change the default", files)).isEqualTo(result);
        assertThat(result.evidence()).extracting(GuideEvidence::kind).contains("doc", "code", "test-source");
        assertThat(result.evidence().stream().mapToInt(source -> source.excerpt().length()).sum()).isLessThan(65_000);
        assertThat(result.gaps()).anyMatch(message -> message.contains("samples"));
    }

    private static Snapshot collect(String description, List<DiffFile> files)
    {
        return GuideSources.collect("Limits", description, HEAD, Optional.of(BASE), files);
    }
}
