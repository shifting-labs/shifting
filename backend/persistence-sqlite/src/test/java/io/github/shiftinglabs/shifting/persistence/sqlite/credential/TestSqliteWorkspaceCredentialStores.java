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
package io.github.shiftinglabs.shifting.persistence.sqlite.credential;

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.core.domain.McpServerConfig;
import io.github.shiftinglabs.shifting.core.domain.ModelApiKey;
import io.github.shiftinglabs.shifting.core.store.JiraConnectionStore;
import io.github.shiftinglabs.shifting.core.store.McpServerStore;
import io.github.shiftinglabs.shifting.persistence.sqlite.store.AbstractTestTransactionalSqliteStore;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TestSqliteWorkspaceCredentialStores
        extends AbstractTestTransactionalSqliteStore
{
    @Autowired
    private SqliteModelApiKeyStore apiKeys;

    @Autowired
    private SqliteJiraConnectionStore jiraConnections;

    @Autowired
    private JiraConnectionJpaRepository jiraConnectionRows;

    @Autowired
    private McpServerStore mcpServers;

    @Autowired
    private McpServerJpaRepository mcpServerRows;

    @Autowired
    private EntityManager entityManager;

    @Test
    void mcpCredentialsAreEncryptedAndRemovedWithTheServer()
    {
        McpServerConfig config = new McpServerConfig("Docs", McpServerConfig.Transport.HTTP, "https://example.test/mcp", ImmutableList.of(),
                McpServerConfig.Auth.OAUTH, Optional.of("desktop"), Optional.of(8765), false, ImmutableList.of("repo"));
        mcpServers.save("docs", config, true, Optional.of("example-refresh-token"));
        mcpServerRows.flush();
        entityManager.clear();
        assertThat(mcpServers.list()).containsExactly(new McpServerStore.Saved("docs", config, true, true));
        assertThat(mcpServerRows.findById("docs").orElseThrow().getCiphertext()).doesNotContain("example-refresh-token");
        assertThat(mcpServers.credential("docs")).contains("example-refresh-token");
        mcpServers.save("docs", config, false, Optional.empty());
        assertThat(mcpServers.credential("docs")).isEmpty();
        mcpServers.delete("docs");
        assertThat(mcpServers.list()).isEmpty();
    }

    @Test
    void personalJiraTokenUsesEncryptedStorageWithoutChangingExistingColumns()
    {
        JiraConnectionStore.Connection connection = new JiraConnectionStore.Connection("personal-jira", "https://example.atlassian.net", "jira-personal-secret", "{}");
        jiraConnections.save(connection);
        jiraConnectionRows.flush();
        entityManager.clear();
        assertThat(jiraConnections.find(connection.id())).contains(connection);
        JiraConnectionEntity row = jiraConnectionRows.findById(connection.id()).orElseThrow();
        assertThat(row.getBrokerUrl()).isEqualTo(connection.authUrl());
        assertThat(row.getCiphertext()).doesNotContain("jira-personal-secret");
        assertThat(row.getStateJson()).doesNotContain("jira-personal-secret");
        assertThat(connection.toString()).doesNotContain("jira-personal-secret");
        JiraConnectionStore.Connection updated = new JiraConnectionStore.Connection(connection.id(), connection.authUrl(), "rotated-secret", "{\"connected\":true}");
        jiraConnections.save(updated);
        jiraConnectionRows.flush();
        entityManager.clear();
        assertThat(jiraConnections.find(connection.id())).contains(updated);
        assertThat(jiraConnectionRows.count()).isEqualTo(1);
        jiraConnections.delete(connection.id());
        assertThat(jiraConnections.find(connection.id())).isEmpty();
    }

    @Test
    void apiKeysListWithoutSecretsAndRejectDuplicates()
    {
        Instant createdAt = Instant.parse("2026-08-23T10:00:00Z");
        ModelApiKey key = new ModelApiKey("personal-deepseek", "DeepSeek", "sk-se••••••cret", createdAt);
        apiKeys.save(key, "sk-secret");

        assertThat(apiKeys.findAll()).containsExactly(key);
        assertThat(apiKeys.findById(key.id())).contains(key);
        assertThat(apiKeys.findSecretById(key.id())).contains("sk-secret");
        assertThatThrownBy(() -> apiKeys.save(new ModelApiKey("personal-deepseek", "DeepSeek", "sk-ot••••••ther", createdAt), "sk-other"))
                .isInstanceOf(IllegalArgumentException.class);

        apiKeys.delete("personal-deepseek");
        assertThat(apiKeys.findAll()).isEmpty();
        assertThat(apiKeys.findById(key.id())).isEmpty();
        assertThat(apiKeys.findSecretById(key.id())).isEmpty();

        ModelApiKey replacement = new ModelApiKey("personal-deepseek", "DeepSeek", "sk-ot••••••ther", createdAt);
        apiKeys.save(replacement, "sk-other");
        assertThat(replacement.id()).isNotEqualTo(key.id());
        assertThat(apiKeys.findSecretById(key.id())).isEmpty();
        assertThat(apiKeys.findSecretById(replacement.id())).contains("sk-other");
    }
}
