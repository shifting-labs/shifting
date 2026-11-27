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
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "mcp_server")
@Getter(AccessLevel.PACKAGE)
class McpServerEntity
{
    @Id
    private String id;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "TEXT")
    private McpServerConfig config;

    private boolean enabled;

    @Column(columnDefinition = "TEXT")
    private String ciphertext;

    protected McpServerEntity() {}

    McpServerEntity(String id, McpServerConfig config, boolean enabled, String ciphertext)
    {
        this.id = id;
        this.config = config;
        this.enabled = enabled;
        this.ciphertext = ciphertext;
    }
}
