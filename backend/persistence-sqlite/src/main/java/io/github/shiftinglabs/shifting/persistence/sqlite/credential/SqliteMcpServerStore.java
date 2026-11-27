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

import io.github.shiftinglabs.shifting.core.domain.McpServerConfig;
import io.github.shiftinglabs.shifting.core.store.McpServerStore;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.util.Objects.requireNonNull;

@Repository
public class SqliteMcpServerStore
        implements McpServerStore
{
    private final McpServerJpaRepository rows;
    private final CredentialCipher cipher;

    public SqliteMcpServerStore(McpServerJpaRepository rows, CredentialCipher cipher)
    {
        this.rows = requireNonNull(rows, "rows is null");
        this.cipher = requireNonNull(cipher, "cipher is null");
    }

    @Override
    @Transactional(readOnly = true)
    public List<Saved> list()
    {
        return rows.findAll().stream()
                .map(row -> new Saved(row.getId(), row.getConfig(), row.isEnabled(), row.getCiphertext() != null))
                .collect(toImmutableList());
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<String> credential(String id)
    {
        return rows.findById(id).map(McpServerEntity::getCiphertext).map(cipher::decrypt);
    }

    @Override
    @Transactional
    public void save(String id, McpServerConfig config, boolean enabled, Optional<String> credential)
    {
        rows.save(new McpServerEntity(id, config, enabled, credential.map(cipher::encrypt).orElse(null)));
    }

    @Override
    @Transactional
    public void delete(String id)
    {
        rows.deleteById(id);
    }
}
