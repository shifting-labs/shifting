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
import io.github.shiftinglabs.shifting.core.domain.McpServerConfig;
import io.github.shiftinglabs.shifting.core.domain.McpServerConfig.Auth;
import io.github.shiftinglabs.shifting.core.domain.McpServerConfig.Transport;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.store.McpServerStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatchers;
import org.mockito.MockMakers;

import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Supplier;

import static io.github.shiftinglabs.shifting.app.mcp.McpServerView.Status.AUTH_REQUIRED;
import static io.github.shiftinglabs.shifting.app.mcp.McpServerView.Status.CONNECTED;
import static io.github.shiftinglabs.shifting.app.mcp.McpServerView.Status.DISCONNECTED;
import static io.github.shiftinglabs.shifting.app.mcp.McpServerView.Status.ERROR;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class TestMcpServerRegistry
{
    private final McpServerStore store = mock(McpServerStore.class);
    private final WorkspaceStore workspaces = mock(WorkspaceStore.class);
    private final McpClientRuntime runtime = mock(McpClientRuntime.class);
    private final McpOAuth oauth = mock(McpOAuth.class);
    private final McpConnection connection = mock(McpConnection.class);
    private final AtomicBoolean open = new AtomicBoolean(true);
    private final McpServerRegistry registry = new McpServerRegistry(store, workspaces, runtime, oauth);

    TestMcpServerRegistry()
    {
        Workspace workspace = mock(Workspace.class, withSettings().mockMaker(MockMakers.INLINE));
        when(workspaces.findById("work")).thenReturn(Optional.of(workspace));
        when(runtime.connect(any(), anyString(), anyList(), anyMap(), ArgumentMatchers.<Supplier<Optional<String>>>any())).thenReturn(connection);
        when(connection.tools()).thenReturn(ImmutableList.of(new McpRemoteTool("search", "Search docs", "{\"type\":\"object\"}")));
        when(connection.call("search", "{}")).thenReturn("result");
        when(connection.isOpen()).thenAnswer(_ -> open.get());
    }

    @AfterEach
    void closeRegistry()
    {
        registry.close();
    }

    @Test
    void onlyPreviouslyConnectedServersReopenOnStartup()
    {
        when(store.list()).thenReturn(ImmutableList.of(new McpServerStore.Saved("first", config(true, ImmutableList.of()), true, false),
                new McpServerStore.Saved("second", config(true, ImmutableList.of()), false, false)));
        registry.restore();
        verify(connection, timeout(3000)).tools();
        assertThat(registry.list(Optional.empty())).filteredOn(row -> row.id().equals("second"))
                .singleElement().extracting(McpServerView::status).isEqualTo(DISCONNECTED);
        verify(runtime).connect(any(), anyString(), anyList(), anyMap(), ArgumentMatchers.<Supplier<Optional<String>>>any());
    }

    @Test
    void onlyConnectedAndSelectedToolsInTheRightRepositoryCanRun()
    {
        String id = registry.save(Optional.empty(), config(false, ImmutableList.of("work")), Optional.empty(), Optional.empty()).getFirst().id();
        List<String> selected = ImmutableList.of(id);
        assertThat(registry.tools("work", selected)).isEmpty();
        assertThat(registry.connect(id).getFirst().status()).isEqualTo(CONNECTED);
        assertThat(registry.list(Optional.of("other"))).isEmpty();
        assertThatThrownBy(() -> registry.checkSelection("other", selected)).isInstanceOf(IllegalArgumentException.class);
        registry.checkSelection("work", selected);
        McpToolOffer tool = registry.tools("work", selected).getFirst();
        assertThat(registry.tools("work", ImmutableList.of())).isEmpty();
        assertThat(registry.call("work", selected, id, "search", tool.revision(), "{}")).isEqualTo("result");
        assertThatThrownBy(() -> registry.call("other", selected, id, "search", tool.revision(), "{}")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> registry.call("work", ImmutableList.of(), id, "search", tool.revision(), "{}")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> registry.call("work", selected, id, "unknown", tool.revision(), "{}")).isInstanceOf(IllegalArgumentException.class);

        registry.save(Optional.of(id), config(false, ImmutableList.of()), Optional.empty(), Optional.empty());
        assertThat(registry.tools("work", selected)).isEmpty();
        registry.save(Optional.of(id), config(true, ImmutableList.of()), Optional.empty(), Optional.empty());
        assertThat(registry.tools("other", selected)).hasSize(1);
        assertThatThrownBy(() -> registry.call("work", selected, id, "search", tool.revision(), "{}")).isInstanceOf(IllegalArgumentException.class);
        McpToolOffer regranted = registry.tools("work", selected).getFirst();
        registry.disconnect(id, false);
        registry.connect(id);
        assertThatThrownBy(() -> registry.call("work", selected, id, "search", regranted.revision(), "{}")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aLostConnectionStopsOfferingToolsUntilRetried()
    {
        String id = registry.save(Optional.empty(), config(true, ImmutableList.of()), Optional.empty(), Optional.empty()).getFirst().id();
        List<String> selected = ImmutableList.of(id);
        registry.connect(id);
        McpToolOffer tool = registry.tools("work", selected).getFirst();
        when(connection.call("search", "{}")).thenThrow(new IllegalStateException("The MCP tool call failed"));
        assertThatThrownBy(() -> registry.call("work", selected, id, "search", tool.revision(), "{}")).hasMessage("The MCP tool call failed");
        assertThat(registry.tools("work", selected)).hasSize(1);

        doAnswer(_ -> {
            open.set(false);
            throw new IllegalStateException("The MCP tool call failed");
        }).when(connection).call("search", "{}");
        assertThatThrownBy(() -> registry.call("work", selected, id, "search", tool.revision(), "{}")).hasMessage("The connection to the MCP server was lost");
        assertThat(registry.tools("work", selected)).isEmpty();
        assertThat(registry.list(Optional.empty()).getFirst().status()).isEqualTo(ERROR);
        verify(connection, timeout(1000)).close();

        open.set(true);
        assertThat(registry.connect(id).getFirst().status()).isEqualTo(CONNECTED);
        // A server can also go away between calls.
        open.set(false);
        assertThat(registry.list(Optional.empty()).getFirst().status()).isEqualTo(ERROR);
    }

    @Test
    void aRejectedTokenIsRefreshedOnceBeforeAskingToSignIn()
    {
        McpServerConfig config = new McpServerConfig("Docs", Transport.HTTP, "https://example.test/mcp", ImmutableList.of(),
                Auth.OAUTH, Optional.empty(), Optional.empty(), true, ImmutableList.of());
        List<String> selected = ImmutableList.of("docs");
        when(store.list()).thenReturn(ImmutableList.of(new McpServerStore.Saved("docs", config, true, true)));
        when(store.credential("docs")).thenReturn(Optional.of("signed-in"));
        when(oauth.expire("signed-in")).thenReturn(Optional.of("expired"));
        when(runtime.connect(any(), anyString(), anyList(), anyMap(), ArgumentMatchers.<Supplier<Optional<String>>>any()))
                .thenThrow(new McpAuthenticationException("rejected")).thenReturn(connection);
        assertThat(registry.connect("docs").getFirst().status()).isEqualTo(CONNECTED);
        McpToolOffer tool = registry.tools("work", selected).getFirst();

        when(connection.call("search", "{}")).thenThrow(new McpAuthenticationException("rejected")).thenReturn("result");
        assertThat(registry.call("work", selected, "docs", "search", tool.revision(), "{}")).isEqualTo("result");
        verify(store, times(2)).save("docs", config, true, Optional.of("expired"));

        doThrow(new McpAuthenticationException("rejected")).when(connection).call("search", "{}");
        assertThatThrownBy(() -> registry.call("work", selected, "docs", "search", tool.revision(), "{}")).hasMessage("The MCP server requires authentication");
        verify(store, times(3)).save("docs", config, true, Optional.of("expired"));
        assertThat(registry.list(Optional.empty()).getFirst().status()).isEqualTo(AUTH_REQUIRED);
    }

    @Test
    void aLocalServerKeepsItsEnvironmentAcrossCommandEdits()
    {
        String saved = "{\"DB_PASSWORD\":\"secret\"}";
        Optional<Map<String, String>> environment = Optional.of(ImmutableMap.of("DB_PASSWORD", "secret"));
        String id = registry.save(Optional.empty(), config(true, ImmutableList.of()), Optional.empty(), environment).getFirst().id();
        verify(store).save(id, config(true, ImmutableList.of()), false, Optional.of(saved));
        when(store.credential(id)).thenReturn(Optional.of(saved));
        McpServerConfig edited = new McpServerConfig("Notes", Transport.STDIO, "notes-mcp", ImmutableList.of("--write"), Auth.NONE,
                Optional.empty(), Optional.empty(), true, ImmutableList.of());
        assertThat(registry.save(Optional.of(id), edited, Optional.empty(), Optional.empty()).getFirst().hasEnvironment()).isTrue();
        verify(store).save(id, edited, false, Optional.of(saved));
        registry.connect(id);
        verify(runtime).connect(any(), anyString(), anyList(), eq(ImmutableMap.of("DB_PASSWORD", "secret")), ArgumentMatchers.<Supplier<Optional<String>>>any());
    }

    @Test
    void aFinishedCallReturnsItsResultAfterAccessChanges()
    {
        String id = registry.save(Optional.empty(), config(true, ImmutableList.of()), Optional.empty(), Optional.empty()).getFirst().id();
        List<String> selected = ImmutableList.of(id);
        registry.connect(id);
        McpToolOffer tool = registry.tools("work", selected).getFirst();
        when(connection.call("search", "{}")).thenAnswer(_ -> {
            registry.save(Optional.of(id), config(false, ImmutableList.of("work")), Optional.empty(), Optional.empty());
            return "created";
        });
        assertThat(registry.call("work", selected, id, "search", tool.revision(), "{}")).isEqualTo("created");
        assertThatThrownBy(() -> registry.call("work", selected, id, "search", tool.revision(), "{}")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void editingEndpointRequiresFreshAuthenticationAndDeletingCancelsLateLogin()
    {
        McpServerConfig config = new McpServerConfig("Docs", Transport.HTTP, "https://example.test/mcp", ImmutableList.of(),
                Auth.OAUTH, Optional.of("client"), Optional.of(8765), true, ImmutableList.of());
        String id = registry.save(Optional.empty(), config, Optional.empty(), Optional.empty()).getFirst().id();
        McpOAuth.Login login = mock(McpOAuth.Login.class, withSettings().mockMaker(MockMakers.INLINE));
        when(login.authorizationUrl()).thenReturn(URI.create("https://example.test/authorize"));
        when(oauth.start(any(), any(), eq(Optional.of(8765)), any())).thenReturn(login);
        assertThat(registry.authenticate(id)).isEqualTo(login.authorizationUrl());
        ArgumentCaptor<Consumer<String>> callback = ArgumentCaptor.captor();
        verify(oauth).start(any(), any(), any(), callback.capture());
        registry.remove(id);
        assertThatThrownBy(() -> callback.getValue().accept("stale-token")).isInstanceOf(IllegalStateException.class);
        verify(store, never()).save(eq(id), any(), anyBoolean(), eq(Optional.of("stale-token")));
        assertThat(registry.list(Optional.empty())).isEmpty();

        McpServerConfig bearer = new McpServerConfig("Token service", Transport.HTTP, "https://one.test/mcp", ImmutableList.of(),
                Auth.BEARER, Optional.empty(), Optional.empty(), true, ImmutableList.of());
        id = registry.save(Optional.empty(), bearer, Optional.of("secret"), Optional.empty()).getFirst().id();
        when(store.credential(id)).thenReturn(Optional.of("secret"));
        McpServerConfig moved = new McpServerConfig("Token service", Transport.HTTP, "https://two.test/mcp", ImmutableList.of(),
                Auth.BEARER, Optional.empty(), Optional.empty(), true, ImmutableList.of());
        assertThat(registry.save(Optional.of(id), moved, Optional.empty(), Optional.empty()).getFirst().status()).isEqualTo(AUTH_REQUIRED);
        verify(store).save(id, moved, false, Optional.empty());
    }

    @Test
    void disconnectDuringDiscoveryDiscardsTheLateConnection()
            throws Exception
    {
        CountDownLatch began = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        when(connection.tools()).thenAnswer(_ -> {
            began.countDown();
            assertThat(release.await(3, TimeUnit.SECONDS)).isTrue();
            return ImmutableList.of();
        });
        String id = registry.save(Optional.empty(), config(true, ImmutableList.of()), Optional.empty(), Optional.empty()).getFirst().id();
        CompletableFuture<List<McpServerView>> connecting = CompletableFuture.supplyAsync(() -> registry.connect(id));
        assertThat(began.await(3, TimeUnit.SECONDS)).isTrue();
        try {
            assertThat(registry.disconnect(id, false).getFirst().status()).isEqualTo(DISCONNECTED);
        }
        finally {
            release.countDown();
        }
        assertThat(connecting.get(3, TimeUnit.SECONDS).getFirst().status()).isEqualTo(DISCONNECTED);
        verify(connection, timeout(1000)).close();
        verify(store, never()).save(eq(id), any(), eq(true), any());
    }

    private static McpServerConfig config(boolean allRepositories, List<String> ids)
    {
        return new McpServerConfig("Notes", Transport.STDIO, "notes-mcp", ImmutableList.of("--readonly"), Auth.NONE, Optional.empty(), Optional.empty(), allRepositories, ids);
    }
}
