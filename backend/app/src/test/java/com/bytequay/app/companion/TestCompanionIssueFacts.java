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
package com.bytequay.app.companion;

import com.bytequay.app.companion.CompanionIssueFacts.Facts;
import com.bytequay.app.jira.JiraService;
import com.bytequay.core.domain.GoalItemKind;
import com.bytequay.core.domain.RepositoryIssue;
import com.bytequay.core.domain.WorkItem;
import com.bytequay.core.domain.WorkItemLink;
import com.bytequay.core.domain.Workspace;
import com.bytequay.core.store.RepositoryIssueStore;
import com.bytequay.core.store.WorkspaceStore;
import com.bytequay.integration.jira.JiraDtos;
import com.bytequay.integration.jira.JiraIssue;
import com.google.common.collect.ImmutableList;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Optional;

import static com.bytequay.app.companion.TestCompanionWorkItemReader.item;
import static com.bytequay.app.companion.TestCompanionWorkItemReader.link;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TestCompanionIssueFacts
{
    private static final Instant NOW = Instant.ofEpochMilli(2_000_000_000_000L);
    private final Workspace workspace = TestCompanionCatalogService.workspace("workspace", "Project");
    private final RepositoryIssueStore issues = mock(RepositoryIssueStore.class);
    private final JiraService jira = mock(JiraService.class);
    private final CompanionIssueFacts facts = new CompanionIssueFacts(mock(WorkspaceStore.class), issues, jira);

    @Test
    void namesAnIssueByItsStoredAuthorLabelsAndComments()
    {
        when(issues.find(any(), any(), eq(160))).thenReturn(Optional.of(new RepositoryIssue(70, 160, "Show a delivery date", "Body", "jules", "", "https://example.com/issue/160",
                ImmutableList.of("feature", " "), ImmutableList.of(), 3, NOW, NOW)));
        WorkItem work = item(WorkItem.State.PLANNED, "", ImmutableList.of(link(GoalItemKind.ISSUE, "example/project#160", "ISSUE:github.com:70")),
                ImmutableList.of(), ImmutableList.of());
        assertThat(facts.of(workspace, work)).isEqualTo(new Facts("github", Optional.of("#160"), Optional.of("jules"), ImmutableList.of("feature"), Optional.of(3)));

        when(issues.find(any(), any(), eq(160))).thenReturn(Optional.empty());
        assertThat(facts.of(workspace, work)).isEqualTo(new Facts("github", Optional.of("#160"), Optional.empty(), ImmutableList.of(), Optional.empty()));
    }

    @Test
    void namesATicketByItsKeyAndCachedLabelsAndLocalWorkByNothing()
    {
        JiraIssue ticket = new JiraIssue("connection", "cloud", "10042", "SHOP-219", "https://example.atlassian.net/browse/SHOP-219", "Localize the email", "Body",
                "Story", new JiraDtos.Status("3", "To do", "new"), Optional.empty(), ImmutableList.of("i18n"), Optional.empty(), Optional.empty(), false, false,
                NOW, Optional.empty(), Optional.empty(), ImmutableList.of(), false, Optional.empty(), Optional.empty());
        when(jira.cachedIssue("cloud", "10042")).thenReturn(Optional.of(ticket));
        WorkItem work = item(WorkItem.State.PLANNED, "", ImmutableList.of(link(GoalItemKind.JIRA, "SHOP-219", WorkItemLink.jiraIdentity("cloud", "10042"))),
                ImmutableList.of(), ImmutableList.of());
        assertThat(facts.of(workspace, work)).isEqualTo(new Facts("jira", Optional.of("SHOP-219"), Optional.empty(), ImmutableList.of("i18n"), Optional.empty()));

        WorkItem local = item(WorkItem.State.PLANNED, "", ImmutableList.of(), ImmutableList.of(), ImmutableList.of());
        assertThat(facts.of(workspace, local)).isEqualTo(new Facts("local", Optional.empty(), Optional.empty(), ImmutableList.of(), Optional.empty()));
    }
}
