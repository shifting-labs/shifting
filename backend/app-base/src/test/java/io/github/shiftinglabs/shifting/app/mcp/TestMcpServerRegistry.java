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
package io.github.shiftinglabs.shifting.app.mcp;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.codej.McpServer;
import io.github.shiftinglabs.shifting.app.slack.SlackTurns;
import io.github.shiftinglabs.shifting.core.domain.McpServerConfig;
import io.github.shiftinglabs.shifting.core.domain.McpServerConfig.Auth;
import io.github.shiftinglabs.shifting.core.domain.McpServerConfig.Transport;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.store.McpServerStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockMakers;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class TestMcpServerRegistry
{
    private final Store store = new Store();
    private final WorkspaceStore workspaces = mock(WorkspaceStore.class);
    private final McpServerRegistry registry = new McpServerRegistry(store, workspaces);

    TestMcpServerRegistry()
    {
        when(workspaces.findById(anyString())).thenReturn(Optional.of(mock(Workspace.class, withSettings().mockMaker(MockMakers.INLINE))));
    }

    @Test
    void definesEachServerAsAgentsDeclareItAndNeverShowsItsSecrets(@TempDir Path temporaryDirectory)
            throws IOException
    {
        registry.save(Optional.empty(), remote("Docs search", Auth.BEARER, Optional.empty()), Optional.of("bearer-secret"), Optional.empty());
        registry.save(Optional.empty(), remote("Tracker", Auth.OAUTH, Optional.of("client")), Optional.of("client-secret"), Optional.empty());
        registry.save(Optional.empty(), remote("Wiki", Auth.OAUTH, Optional.of("public-client")), Optional.empty(), Optional.empty());
        List<McpServerView> views = registry.save(Optional.empty(), local("Data catalog"), Optional.empty(), Optional.of(ImmutableMap.of("CATALOG_TOKEN", "env-secret")));

        assertThat(views).extracting(McpServerView::name).containsExactly("Data catalog", "Docs search", "Tracker", "Wiki");
        assertThat(views).extracting(McpServerView::hasToken).containsExactly(false, true, false, false);
        assertThat(views).extracting(McpServerView::hasClientSecret).containsExactly(false, false, true, false);
        assertThat(views).extracting(McpServerView::hasEnvironment).containsExactly(true, false, false, false);
        assertThat(views.toString()).doesNotContain("secret");
        assertThat(registry.definition(id("Docs search"))).isEqualTo(new McpServer.Remote("docs-search", URI.create("https://docs.example.com/mcp"),
                ImmutableMap.of("Authorization", "Bearer bearer-secret"), Optional.empty(), Optional.empty()));
        assertThat(registry.definition(id("Tracker"))).isEqualTo(new McpServer.Remote("tracker", URI.create("https://tracker.example.com/mcp"),
                ImmutableMap.of(), Optional.of("client"), Optional.of("client-secret"), Optional.of(5555), ImmutableList.of()));
        assertThat(((McpServer.Remote) registry.definition(id("Wiki"))).clientSecret()).isEmpty();
        assertThat(registry.definition(id("Data catalog"))).isEqualTo(new McpServer.Local("data-catalog", "/usr/local/bin/catalog", ImmutableList.of("--stdio"),
                ImmutableMap.of("CATALOG_TOKEN", "env-secret")));
        // One that looks for its program in the folder it starts in doesn't start in the checkout, whose files may be a stranger's.
        registry.save(Optional.empty(), new McpServerConfig("Browser", Transport.STDIO, "npx", ImmutableList.of("-y", "browser mcp"), Auth.NONE, Optional.empty(), Optional.empty(),
                true, ImmutableList.of()), Optional.empty(), Optional.empty());
        McpServer.Local browser = (McpServer.Local) registry.definition(id("Browser"));
        Path home = Files.createDirectories(temporaryDirectory.resolve("home")).toRealPath();
        Path bin = Files.createDirectories(temporaryDirectory.resolve("bin"));
        Files.writeString(bin.resolve("npx"), "#!/bin/sh\npwd\nprintf '%s\\n' \"$@\"\n");
        assertThat(bin.resolve("npx").toFile().setExecutable(true)).isTrue();
        ProcessBuilder started = new ProcessBuilder(ImmutableList.<String>builder().add(browser.command()).addAll(browser.arguments()).build()).directory(bin.toFile());
        started.environment().put("HOME", home.toString());
        started.environment().put("PATH", bin + ":/usr/bin:/bin");
        assertThat(new String(started.start().getInputStream().readAllBytes(), UTF_8).lines()).containsExactly(home.toString(), "-y", "browser mcp");
        // bundle reads the Gemfile where it starts, so it is started from home too; a server named by its own path still starts as it is.
        registry.save(Optional.empty(), new McpServerConfig("Gem", Transport.STDIO, "bundle", ImmutableList.of("exec", "mcp"), Auth.NONE, Optional.empty(), Optional.empty(),
                true, ImmutableList.of()), Optional.empty(), Optional.empty());
        assertThat(((McpServer.Local) registry.definition(id("Gem"))).command()).isEqualTo("/bin/sh");
        assertThat(((McpServer.Local) registry.definition(id("Data catalog"))).command()).isEqualTo("/usr/local/bin/catalog");
        // A secret belongs to a client, and a header token to its own sign-in.
        assertThatThrownBy(() -> registry.save(Optional.empty(), remote("Board", Auth.OAUTH, Optional.empty()), Optional.of("client-secret"), Optional.empty()))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("client ID");
        assertThatThrownBy(() -> registry.save(Optional.empty(), remote("Board", Auth.NONE, Optional.empty()), Optional.of("token"), Optional.empty()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void keepsSecretsAcrossEditsThatKeepTheirMeaning()
    {
        registry.save(Optional.empty(), remote("Docs", Auth.BEARER, Optional.empty()), Optional.of("bearer-secret"), Optional.empty());
        registry.save(Optional.empty(), local("Catalog"), Optional.empty(), Optional.of(ImmutableMap.of("TOKEN", "env-secret")));
        McpServerConfig moved = new McpServerConfig("Docs", Transport.HTTP, "https://moved.example.com/mcp", ImmutableList.of(), Auth.BEARER, Optional.empty(), Optional.empty(),
                true, ImmutableList.of());

        registry.save(Optional.of(id("Catalog")), new McpServerConfig("Catalog", Transport.STDIO, "/opt/catalog", ImmutableList.of(), Auth.NONE, Optional.empty(), Optional.empty(),
                true, ImmutableList.of()), Optional.empty(), Optional.empty());
        registry.save(Optional.of(id("Docs")), remote("Docs", Auth.BEARER, Optional.empty()), Optional.empty(), Optional.empty());
        assertThat(((McpServer.Local) registry.definition(id("Catalog"))).environment()).containsEntry("TOKEN", "env-secret");
        assertThat(((McpServer.Remote) registry.definition(id("Docs"))).headers()).containsEntry("Authorization", "Bearer bearer-secret");

        // A token is for one address; at a new one the user enters it again.
        registry.save(Optional.of(id("Docs")), moved, Optional.empty(), Optional.empty());
        assertThat(((McpServer.Remote) registry.definition(id("Docs"))).headers()).isEmpty();

        // A client secret stays while its client does, and goes with it.
        registry.save(Optional.empty(), remote("Tracker", Auth.OAUTH, Optional.of("client")), Optional.of("client-secret"), Optional.empty());
        registry.save(Optional.of(id("Tracker")), remote("Tracker", Auth.OAUTH, Optional.of("client")), Optional.empty(), Optional.empty());
        assertThat(((McpServer.Remote) registry.definition(id("Tracker"))).clientSecret()).contains("client-secret");
        registry.save(Optional.of(id("Tracker")), remote("Tracker", Auth.OAUTH, Optional.of("other-client")), Optional.empty(), Optional.empty());
        assertThat(((McpServer.Remote) registry.definition(id("Tracker"))).clientSecret()).isEmpty();
    }

    @Test
    void refusesNamesAgentsCannotTellApart()
    {
        registry.save(Optional.empty(), remote("Docs search", Auth.NONE, Optional.empty()), Optional.empty(), Optional.empty());

        assertThatThrownBy(() -> registry.save(Optional.empty(), remote("docs  SEARCH!", Auth.NONE, Optional.empty()), Optional.empty(), Optional.empty()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("already exists");
        assertThatThrownBy(() -> registry.save(Optional.empty(), remote("Shifting", Auth.NONE, Optional.empty()), Optional.empty(), Optional.empty()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(McpServerRegistry.slug("  Ünïcode / Docs  ")).isEqualTo("n-code-docs");
        assertThat(McpServerRegistry.slug("!!!")).isEqualTo("server");
        assertThat(McpServerRegistry.slug("x".repeat(60))).hasSize(48);
    }

    @Test
    void aTaskCannotWriteInSlackPastShifting()
    {
        String slack = registry.save(Optional.empty(), new McpServerConfig("Slack", Transport.HTTP, "https://mcp.slack.com/mcp", ImmutableList.of(), Auth.NONE, Optional.empty(),
                Optional.empty(), true, ImmutableList.of()), Optional.empty(), Optional.empty()).stream()
                .filter(server -> server.name().equals("Slack")).findFirst().orElseThrow().id();
        registry.save(Optional.empty(), granted("Everywhere", true, ImmutableList.of()), Optional.empty(), Optional.empty());

        assertThat(registry.sessionServers("repo", ImmutableList.of(slack, id("Everywhere")))).extracting(server -> ((McpServer.Remote) server).deniedTools())
                .satisfiesExactlyInAnyOrder(
                        denied -> assertThat(denied).contains("slack_send_message", "slack_schedule_message", "slack_complete_file_upload").noneMatch(SlackTurns::reads),
                        denied -> assertThat(denied).isEmpty());
        assertThat(((McpServer.Remote) registry.definition(slack)).deniedTools()).isEmpty();
    }

    @Test
    void givesATaskOnlyTheSelectedServersItsRepositoryMayUse()
    {
        registry.save(Optional.empty(), granted("Everywhere", true, ImmutableList.of()), Optional.empty(), Optional.empty());
        registry.save(Optional.empty(), granted("Here", false, ImmutableList.of("repo-a")), Optional.empty(), Optional.empty());
        List<String> both = ImmutableList.of(id("Everywhere"), id("Here"));

        assertThat(registry.sessionServers("repo-a", both)).extracting(McpServer::name).containsExactly("everywhere", "here");
        assertThat(registry.sessionServers("repo-b", both)).extracting(McpServer::name).containsExactly("everywhere");
        assertThat(registry.sessionServers("repo-a", ImmutableList.of(id("Here")))).extracting(McpServer::name).containsExactly("here");
        registry.checkSelection("repo-a", both);
        assertThatThrownBy(() -> registry.checkSelection("repo-b", both)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> registry.checkSelection("repo-a", ImmutableList.of("unknown"))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void dropsOAuthTokensAnEarlierVersionSavedButKeepsOtherSecrets()
    {
        store.save("old-oauth", remote("Old", Auth.OAUTH, Optional.empty()), true, Optional.of("{\"accessToken\":\"stale\"}"));
        store.save("bearer", remote("Bearer", Auth.BEARER, Optional.empty()), true, Optional.of("token"));
        store.save("confidential", remote("Confidential", Auth.OAUTH, Optional.of("client")), true, Optional.of("client-secret"));

        registry.dropSavedSignIns();

        assertThat(store.credential("old-oauth")).isEmpty();
        assertThat(store.credential("bearer")).contains("token");
        assertThat(store.credential("confidential")).contains("client-secret");
        assertThat(registry.remove("old-oauth")).extracting(McpServerView::name).containsExactly("Bearer", "Confidential");
    }

    @Test
    void numbersNamesAnEarlierVersionLetClash()
    {
        store.save("a", remote("Git Hub", Auth.BEARER, Optional.empty()), true, Optional.of("token"));
        store.save("b", remote("git-hub", Auth.NONE, Optional.empty()), true, Optional.empty());
        store.save("c", local("资料"), true, Optional.empty());
        store.save("d", local("工具"), true, Optional.empty());
        store.save("e", local("Shifting"), true, Optional.empty());
        store.save("f", remote("y".repeat(60), Auth.NONE, Optional.empty()), true, Optional.empty());
        store.save("g", remote("Y".repeat(70), Auth.NONE, Optional.empty()), true, Optional.empty());

        registry.numberClashingNames();

        assertThat(store.list()).extracting(row -> row.config().name())
                .containsExactly("Git Hub", "git-hub 2", "资料 2", "工具", "Shifting 2", "y".repeat(60), "Y".repeat(40) + " 2");
        assertThat(store.credential("a")).contains("token");
        assertThat(registry.sessionServers("repo", ImmutableList.of("a", "b", "c", "d", "e", "f", "g"))).extracting(McpServer::name).doesNotHaveDuplicates()
                .doesNotContain("shifting");
    }

    private String id(String name)
    {
        return registry.list(Optional.empty()).stream().filter(view -> view.name().equals(name)).findFirst().orElseThrow().id();
    }

    private static McpServerConfig remote(String name, Auth auth, Optional<String> clientId)
    {
        String host = McpServerRegistry.slug(name).replaceAll("-.*", "");
        return new McpServerConfig(name, Transport.HTTP, "https://" + host + ".example.com/mcp", ImmutableList.of(), auth, clientId,
                clientId.map(_ -> 5555), true, ImmutableList.of());
    }

    private static McpServerConfig local(String name)
    {
        return new McpServerConfig(name, Transport.STDIO, "/usr/local/bin/catalog", ImmutableList.of("--stdio"), Auth.NONE, Optional.empty(), Optional.empty(), true,
                ImmutableList.of());
    }

    private static McpServerConfig granted(String name, boolean all, List<String> workspaces)
    {
        return new McpServerConfig(name, Transport.HTTP, "https://" + name.toLowerCase() + ".example.com/mcp", ImmutableList.of(), Auth.NONE, Optional.empty(),
                Optional.empty(), all, workspaces);
    }

    private static final class Store
            implements McpServerStore
    {
        private final Map<String, Saved> rows = new LinkedHashMap<>();
        private final Map<String, String> credentials = new LinkedHashMap<>();

        @Override
        public synchronized List<Saved> list()
        {
            return ImmutableList.copyOf(rows.values());
        }

        @Override
        public synchronized Optional<String> credential(String id)
        {
            return Optional.ofNullable(credentials.get(id));
        }

        @Override
        public synchronized void save(String id, McpServerConfig config, boolean enabled, Optional<String> credential)
        {
            rows.put(id, new Saved(id, config, enabled, credential.isPresent()));
            credential.ifPresentOrElse(value -> credentials.put(id, value), () -> credentials.remove(id));
        }

        @Override
        public synchronized void delete(String id)
        {
            rows.remove(id);
            credentials.remove(id);
        }
    }
}
