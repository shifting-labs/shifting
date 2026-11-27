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
package io.github.shiftinglabs.shifting.persistence.sqlite.store;

import io.github.shiftinglabs.shifting.agent.core.AgentConflictException;
import io.github.shiftinglabs.shifting.agent.core.AgentStorageException;
import io.github.shiftinglabs.shifting.core.review.ReviewConflictException;
import io.github.shiftinglabs.shifting.core.store.StorageException;
import org.springframework.dao.DataAccessException;

import java.util.Optional;
import java.util.function.BiFunction;
import java.util.function.Supplier;

final class SqliteStoreExceptions
{
    private SqliteStoreExceptions() {}

    /**
     * Runs one read and reports a persistence failure as the caller's own
     * storage exception, so a store method is the query plus the message it
     * fails with.
     */
    public static <T> T read(String message, Supplier<T> query, BiFunction<String, DataAccessException, RuntimeException> wrap)
    {
        try {
            return query.get();
        }
        catch (DataAccessException e) {
            throw wrap.apply(message, e);
        }
    }

    /**
     * A duplicate or dangling key means durable state disagrees with the caller:
     * a conflict. A CHECK or NOT NULL failure means the row itself does not fit
     * the schema, which the caller never caused, so the failure names SQLite's
     * reason instead of a conflict that does not exist.
     */
    public static RuntimeException mapConstraint(String message, DataAccessException failure)
    {
        return mapConstraint(message, failure, AgentConflictException::new, AgentStorageException::new);
    }

    public static RuntimeException mapReviewConstraint(String message, DataAccessException failure)
    {
        return mapConstraint(message, failure, ReviewConflictException::new, StorageException::new);
    }

    static RuntimeException mapConstraint(String message, DataAccessException failure,
            BiFunction<String, Throwable, RuntimeException> conflict, BiFunction<String, Throwable, RuntimeException> storage)
    {
        Optional<String> found = constraintDetail(failure);
        if (found.isEmpty()) {
            return storage.apply("Database write failed", failure);
        }
        String detail = found.orElseThrow();
        if (detail.contains("SQLITE_CONSTRAINT_CHECK") || detail.contains("SQLITE_CONSTRAINT_NOTNULL")) {
            return storage.apply("Database rejected the write: " + detail, failure);
        }
        return conflict.apply(message, failure);
    }

    private static Optional<String> constraintDetail(Throwable failure)
    {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause.getMessage() != null && cause.getMessage().contains("SQLITE_CONSTRAINT")) {
                return Optional.of(cause.getMessage());
            }
        }
        return Optional.empty();
    }
}
