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

import io.github.shiftinglabs.shifting.persistence.sqlite.NativeSql;
import io.github.shiftinglabs.shifting.persistence.sqlite.entity.WorkspaceEntity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.type.descriptor.jdbc.TimestampJdbcType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static com.google.common.util.concurrent.Uninterruptibles.awaitUninterruptibly;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Read-only transactions read beside the one write connection, and cannot write. */
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class TestSqliteReadPool
        extends AbstractTestSqliteStore
{
    @Autowired
    private EntityManager entities;

    @Autowired
    private PlatformTransactionManager transactions;

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    @DynamicPropertySource
    static void configureDatabase(DynamicPropertyRegistry registry)
    {
        registerSqliteProperties(registry, newDatabaseUrl("shifting-read-pool-") + "?journal_mode=WAL&busy_timeout=30000", "create-drop");
    }

    @BeforeEach
    void createProbe()
    {
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            NativeSql.update(entities, "CREATE TABLE IF NOT EXISTS read_pool_probe (id INTEGER)");
            NativeSql.update(entities, "DELETE FROM read_pool_probe");
        });
    }

    @Test
    void readsWhileTheWriterHoldsItsConnection()
            throws Exception
    {
        TransactionTemplate write = new TransactionTemplate(transactions);
        TransactionTemplate read = new TransactionTemplate(transactions);
        read.setReadOnly(true);
        CountDownLatch writing = new CountDownLatch(1);
        CountDownLatch finish = new CountDownLatch(1);
        ExecutorService writer = Executors.newSingleThreadExecutor();
        try {
            Future<?> written = writer.submit(() -> write.executeWithoutResult(status -> {
                NativeSql.update(entities, "INSERT INTO read_pool_probe VALUES (1)");
                writing.countDown();
                // Holds the one write connection until the read below has answered.
                awaitUninterruptibly(finish);
            }));
            assertThat(writing.await(10, SECONDS)).isTrue();
            // On the write connection alone, this read would wait for the writer to finish, which waits for this read.
            Long seen = CompletableFuture.supplyAsync(() -> read.execute(status -> probeRows())).get(10, SECONDS);
            assertThat(seen).isZero();
            finish.countDown();
            written.get(10, SECONDS);
        }
        finally {
            finish.countDown();
            writer.shutdownNow();
        }
        assertThat(probeRows()).isEqualTo(1);
    }

    @Test
    void readsInstantsWithoutASharedCalendar()
    {
        // Hibernate's default UTC Instant type shares one static Calendar that sqlite-jdbc mutates, so parallel readers swapped timestamps.
        assertThat(entityManagerFactory.unwrap(SessionFactoryImplementor.class)
                .getMappingMetamodel()
                .getEntityDescriptor(WorkspaceEntity.class)
                .findAttributeMapping("createdAt")
                .getSingleJdbcMapping()
                .getJdbcType())
                .isExactlyInstanceOf(TimestampJdbcType.class);
    }

    @Test
    void refusesAWriteInAReadOnlyTransaction()
    {
        TransactionTemplate read = new TransactionTemplate(transactions);
        read.setReadOnly(true);
        assertThatThrownBy(() -> read.executeWithoutResult(status -> NativeSql.update(entities, "INSERT INTO read_pool_probe VALUES (2)")))
                .hasMessageContaining("readonly");
        assertThat(probeRows()).isZero();
    }

    private long probeRows()
    {
        return NativeSql.list(entities, "SELECT count(*) FROM read_pool_probe", Long.class).getFirst();
    }
}
