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
package io.github.shiftinglabs.shifting.persistence.sqlite.entity;

import io.github.shiftinglabs.shifting.core.domain.AreaNaming;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "area_naming")
public class AreaNamingEntity
{
    // The ISO day, so one naming a day replaces the last and the newest sorts last.
    @Id
    @Column(name = "naming_day")
    private String day;

    @Column(name = "naming", nullable = false, columnDefinition = "TEXT")
    @JdbcTypeCode(SqlTypes.JSON)
    private AreaNaming naming;

    public AreaNamingEntity() {}

    public static AreaNamingEntity of(AreaNaming naming)
    {
        AreaNamingEntity entity = new AreaNamingEntity();
        entity.day = naming.day().toString();
        entity.naming = naming;
        return entity;
    }

    public AreaNaming toDomain()
    {
        return naming;
    }
}
