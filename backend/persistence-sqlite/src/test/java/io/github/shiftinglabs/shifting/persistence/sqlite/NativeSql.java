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
package io.github.shiftinglabs.shifting.persistence.sqlite;

import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;

import java.util.List;

/**
 * SQL that JPA cannot express, for tests only: schema and query-plan reads, columns no entity maps, and stored text before
 * conversion. Everything else reads and writes through entities and JPQL. Ordinal {@code ?} parameters bind in order.
 */
public final class NativeSql
{
    private NativeSql() {}

    public static int update(EntityManager entities, String sql, Object... parameters)
    {
        return bind(entities.createNativeQuery(sql), parameters).executeUpdate();
    }

    @SuppressWarnings("unchecked")
    public static <T> List<T> list(EntityManager entities, String sql, Class<T> type, Object... parameters)
    {
        return bind(entities.createNativeQuery(sql, type), parameters).getResultList();
    }

    private static Query bind(Query query, Object... parameters)
    {
        for (int index = 0; index < parameters.length; index++) {
            query.setParameter(index + 1, parameters[index]);
        }
        return query;
    }
}
