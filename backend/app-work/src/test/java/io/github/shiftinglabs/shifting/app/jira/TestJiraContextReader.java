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
package io.github.shiftinglabs.shifting.app.jira;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.codej.Tool;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.core.domain.AssistantAsk;
import io.github.shiftinglabs.shifting.integration.jira.JiraClient;
import io.github.shiftinglabs.shifting.integration.jira.JiraConnections;
import io.github.shiftinglabs.shifting.integration.jira.JiraDtos;
import io.github.shiftinglabs.shifting.integration.jira.JiraIssue;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class TestJiraContextReader
{
    private static final String SITE = "https://example.atlassian.net";
    private static final JiraDtos.Attachment LOG = new JiraDtos.Attachment("7", "sample.log", "text/plain", 1);
    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
    private final JiraConnections connections = mock(JiraConnections.class);
    private final JiraClient client = mock(JiraClient.class);
    private final JiraService jira = mock(JiraService.class);
    private final JiraAttachmentReader attachments = mock(JiraAttachmentReader.class);
    private final JiraContextReader reader = new JiraContextReader(connections, client, jira, attachments, mapper);
    private final Runnable requireCurrent = mock(Runnable.class);
    private final List<String> progress = new ArrayList<>();
    private final List<Tool> tools = newTurn();

    private List<Tool> newTurn()
    {
        return reader.tools("account", "cloud", "100", AgentLaneId.CLAUDE_CLI, Optional.of("model"), Optional.of("workspace"), requireCurrent, progress::add);
    }

    @Test
    void browserResolutionRequiresOneConnectedAccountOnTheExactSite()
    {
        String url = SITE + "/browse/DEMO-1";
        when(connections.list()).thenReturn(ImmutableList.of(connection("account"), connection("second")));
        assertThat(reader.resolve(url, "account", "cloud")).isEmpty();
        when(connections.list()).thenReturn(ImmutableList.of(connection("account")));
        assertThat(reader.resolve(SITE + ".invalid/browse/DEMO-1", "account", "cloud")).isEmpty();
        assertThat(reader.resolve(url, "another", "cloud")).isEmpty();
        assertThat(reader.resolve(url, "account", "another")).isEmpty();
        assertThat(reader.resolve(SITE + "/search?query=DEMO-1", "account", "cloud")).isEmpty();
        verifyNoInteractions(client);

        when(client.refreshIssueByKey("account", "cloud", "DEMO-1")).thenReturn(issue("100", "DEMO-1", "body"), issue("200", "DEMO-2", "other"))
                .thenThrow(new ResponseStatusException(HttpStatus.FORBIDDEN));
        assertThat(reader.resolve(SITE + "/browse/demo-1?focusedCommentId=3", "account", "cloud")).contains(new AssistantAsk.JiraTicket("account", "cloud", "100", "DEMO-1"));
        assertThat(reader.resolve(url, "account", "cloud")).isEmpty();
        assertThat(reader.resolve(url, "account", "cloud")).isEmpty();
    }

    @Test
    void readsFullDescriptionAndFieldsInPartsWithoutGrantingWriteTools()
            throws Exception
    {
        assertThat(tools).extracting(Tool::name).containsExactlyInAnyOrder("read_work_item", "read_work_item_comments", "read_work_item_attachment");
        assertThat(tools).noneMatch(Tool::subagents);
        String body = "line\n".repeat(6000) + "end";
        JiraIssue issue = issue("100", "DEMO-1", body);
        var field = new JiraDtos.FieldValue("customfield_1", "Environment", "local");
        when(client.ticketContent("account", "cloud", "100")).thenReturn(new JiraDtos.TicketContent(issue, ImmutableList.of(field), ImmutableList.of(), ImmutableList.of(LOG)));

        Tool tool = tool("read_work_item");
        JsonNode first = mapper.readTree(tool.call("{}"));
        String next = mapper.createObjectNode().put("offset", first.required("nextOffset").intValue()).toString();
        JsonNode second = mapper.readTree(tool.call(next));
        assertThat(second.path("nextOffset").isNull()).isTrue();
        JsonNode ticket = mapper.readTree(first.required("part").asText() + second.required("part").asText());
        assertThat(ticket.path("description").asText()).isEqualTo(body);
        assertThat(ticket.path("fields").path(0).path("value").asText()).isEqualTo("local");
        assertThat(ticket.path("attachments").path(0).path("id").asText()).isEqualTo("7");
        assertThat(progress).hasSize(2);
    }

    @Test
    void onlyDirectReferencesOfTheBoundTicketCanBeRead()
            throws Exception
    {
        JiraIssue root = issue("100", "DEMO-1", "See DEMO-2");
        JiraIssue linked = issue("200", "DEMO-2", "See DEMO-3");
        when(client.ticketContent("account", "cloud", "100")).thenReturn(content(root));
        when(jira.linkedTickets(root, ImmutableList.of())).thenReturn(ImmutableList.of(new JiraService.LinkedTicket("DEMO-2", "mentioned in description")));
        when(client.refreshIssueByKey("account", "cloud", "DEMO-2")).thenReturn(linked);
        when(client.ticketContent("account", "cloud", "200")).thenReturn(content(linked));

        Tool tool = tool("read_work_item");
        assertThat(mapper.readTree(tool.call("{}")).path("related").path(0).path("key").asText()).isEqualTo("DEMO-2");
        JsonNode related = mapper.readTree(tool.call("{\"relatedKey\":\"DEMO-2\"}"));
        assertThat(related.path("description").asText()).isEqualTo("See DEMO-3");
        assertThat(related.has("related")).isFalse();
        assertThat(tool.call("{\"relatedKey\":\"DEMO-3\"}")).contains("direct reference");
        verify(client, never()).refreshIssueByKey("account", "cloud", "DEMO-3");
    }

    @Test
    void returnsFullRepliesAndResumesAtTheCommentOffset()
            throws Exception
    {
        var author = new JiraDtos.Person("author", "Sam", Optional.empty());
        var reply = new JiraDtos.Comment("2", Optional.of("1"), author, "reply".repeat(1000), "created", "updated", false, Optional.empty());
        var parent = new JiraDtos.Comment("1", Optional.empty(), author, "parent", "created", "updated", false, Optional.empty());
        when(client.comments("account", "cloud", "100", 0)).thenReturn(new JiraDtos.CommentPage(ImmutableList.of(reply), Optional.of(1), 2));
        when(client.comments("account", "cloud", "100", 1)).thenReturn(new JiraDtos.CommentPage(ImmutableList.of(parent), Optional.empty(), 2));

        Tool comments = tool("read_work_item_comments");
        JsonNode first = mapper.readTree(comments.call("{}"));
        assertThat(first.path("comments").path(0).path("parentId").asText()).isEqualTo("1");
        assertThat(first.path("comments").path(0).path("body").asText()).isEqualTo(reply.body());
        assertThat(first.path("nextStartAt").intValue()).isEqualTo(1);
        JsonNode last = mapper.readTree(comments.call("{\"startAt\":1}"));
        assertThat(last.path("comments").path(0).path("id").asText()).isEqualTo("1");
        assertThat(last.path("nextStartAt").isNull()).isTrue();
    }

    @Test
    void inspectsOnlyTicketFileIdsOnTheChosenModel()
            throws Exception
    {
        Tool tool = tool("read_work_item_attachment");
        assertThat(tool.call("{\"attachmentId\":\"https://example.invalid/file\"}")).contains("attachment ID");
        verifyNoInteractions(client, attachments);
        var file = new JiraDtos.AttachmentContent(LOG, new byte[] {1});
        when(client.attachment("account", "cloud", "100", "7")).thenReturn(file);
        when(attachments.read(file, AgentLaneId.CLAUDE_CLI, Optional.of("model"), Optional.of("workspace"))).thenReturn("log text");
        assertThat(tool.call("{\"attachmentId\":\"7\"}")).isEqualTo("log text");
        assertThat(progress).containsExactly("Inspected sample.log");
    }

    @Test
    void continuationsReuseTheFileWithinOneTurnAndRecheckTicketAccess()
            throws Exception
    {
        String log = "1234567890".repeat(5000);
        var file = new JiraDtos.AttachmentContent(LOG, new byte[] {1});
        when(client.attachment("account", "cloud", "100", "7")).thenReturn(file);
        when(attachments.read(file, AgentLaneId.CLAUDE_CLI, Optional.of("model"), Optional.of("workspace"))).thenReturn(log);
        when(client.requireAttachment("account", "cloud", "100", "7")).thenReturn(LOG, LOG)
                .thenThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "Access revoked"));

        Tool tool = tool("read_work_item_attachment");
        StringBuilder result = new StringBuilder();
        var request = mapper.createObjectNode().put("attachmentId", "7");
        JsonNode page;
        do {
            page = mapper.readTree(tool.call(request.toString()));
            result.append(page.required("part").asText());
            request.set("offset", page.required("nextOffset"));
        }
        while (!page.path("nextOffset").isNull());
        assertThat(result.toString()).isEqualTo(log);
        verify(client).attachment("account", "cloud", "100", "7");
        verify(attachments).read(file, AgentLaneId.CLAUDE_CLI, Optional.of("model"), Optional.of("workspace"));
        assertThat(tool.call(request.put("offset", 24_000).toString())).contains("Access revoked");

        Tool nextTurn = newTurn().stream().filter(value -> value.name().equals(tool.name())).findFirst().orElseThrow();
        nextTurn.call(request.toString());
        verify(client, times(2)).attachment("account", "cloud", "100", "7");
    }

    @Test
    void revocationDuringDownloadPreventsInspectionAndFurtherReads()
            throws Exception
    {
        when(client.attachment("account", "cloud", "100", "7")).thenReturn(new JiraDtos.AttachmentContent(LOG, new byte[] {1}));
        doNothing().doThrow(new IllegalStateException("unlinked")).when(requireCurrent).run();

        assertThat(tool("read_work_item_attachment").call("{\"attachmentId\":\"7\"}")).contains("unlinked");
        assertThat(tool("read_work_item").call("{}")).contains("unlinked");
        verify(client, never()).ticketContent(anyString(), anyString(), anyString());
        verifyNoInteractions(attachments);
        assertThat(progress).isEmpty();
    }

    private Tool tool(String name)
    {
        return tools.stream().filter(tool -> tool.name().equals(name)).findFirst().orElseThrow();
    }

    private static JiraDtos.Connection connection(String id)
    {
        return new JiraDtos.Connection(id, "connected", ImmutableList.of(new JiraDtos.Site("cloud", "Example", SITE)), Optional.empty(), Optional.empty(), Optional.empty(),
                Optional.empty(), Optional.empty(), "oauth", Optional.empty());
    }

    private static JiraIssue issue(String id, String key, String body)
    {
        return new JiraIssue("account", "cloud", id, key, SITE + "/browse/" + key, "Title", body, "Story", new JiraDtos.Status("1", "Open", "new"),
                Optional.empty(), ImmutableList.of(), Optional.empty(), Optional.empty(), false, false, Instant.EPOCH, Optional.empty(), Optional.empty(),
                ImmutableList.of(), false, Optional.empty(), Optional.empty());
    }

    private static JiraDtos.TicketContent content(JiraIssue issue)
    {
        return new JiraDtos.TicketContent(issue, ImmutableList.of(), ImmutableList.of(), ImmutableList.of());
    }
}
