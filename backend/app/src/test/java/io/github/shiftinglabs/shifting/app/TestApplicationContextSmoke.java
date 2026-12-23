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
package io.github.shiftinglabs.shifting.app;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.app.agent.runtime.AgentServingGate;
import io.github.shiftinglabs.shifting.app.config.WriteVersion;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestExecutionListeners;
import org.springframework.test.context.support.DependencyInjectionTestExecutionListener;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Boots the entire Spring application context — every controller, every
 * service and every JPA repository, and asserts
 * that the bean graph wires up without errors. Catches DI / config
 * regressions that the slice-only {@code @WebMvcTest} suites miss
 * (missing constructor args, broken Qualifiers, or beans that fail their
 * own validation in @PostConstruct).
 *
 * <p>The test also verifies that startup recovery opened the agent-serving
 * gate before the context became ready.
 */
@SpringBootTest
@TestExecutionListeners(
        listeners = DependencyInjectionTestExecutionListener.class,
        mergeMode = TestExecutionListeners.MergeMode.REPLACE_DEFAULTS)
class TestApplicationContextSmoke
{
    private static final Set<String> SETTINGS = ImmutableSet.of("app_settings");

    @Autowired
    private AgentServingGate agentServingGate;

    @Autowired
    private WriteVersion writeVersion;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private EntityManager entityManager;

    @Test
    void contextLoads()
    {
        assertThat(agentServingGate.isReady()).isTrue();
    }

    @Test
    void writeVersionChangesOnlyAfterACommittedWrite()
    {
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        String before = writeVersion.currentWithout(SETTINGS);

        transaction.executeWithoutResult(ignored -> entityManager.createNativeQuery("SELECT COUNT(*) FROM app_settings").getSingleResult());
        assertThat(writeVersion.currentWithout(SETTINGS)).isEqualTo(before);
        transaction.executeWithoutResult(status -> {
            entityManager.createNativeQuery("DELETE FROM pull_requests WHERE 1 = 0").executeUpdate();
            status.setRollbackOnly();
        });
        assertThat(writeVersion.currentWithout(SETTINGS)).isEqualTo(before);
        // A reader names the busy tables it never shows.
        transaction.executeWithoutResult(ignored -> entityManager.createNativeQuery("DELETE FROM app_settings WHERE 1 = 0").executeUpdate());
        assertThat(writeVersion.currentWithout(SETTINGS)).isEqualTo(before);
        String timeline = writeVersion.current("pr_timeline");
        String pullRequests = writeVersion.current("pull_requests");
        transaction.executeWithoutResult(ignored -> entityManager.createNativeQuery("DELETE FROM pull_requests WHERE 1 = 0").executeUpdate());
        assertThat(writeVersion.currentWithout(SETTINGS)).isNotEqualTo(before);
        // Each table keeps its own version as well.
        assertThat(writeVersion.current("pull_requests")).isNotEqualTo(pullRequests);
        assertThat(writeVersion.current("pr_timeline")).isEqualTo(timeline);
        // A write that names no table moves every set of tables.
        String tables = writeVersion.current(ImmutableList.of("pull_requests", "pr_timeline"));
        transaction.executeWithoutResult(ignored -> entityManager.createNativeQuery("CREATE TEMP TABLE IF NOT EXISTS write_probe (id INTEGER)").executeUpdate());
        assertThat(writeVersion.current(ImmutableList.of("pull_requests", "pr_timeline"))).isNotEqualTo(tables);
    }
}
