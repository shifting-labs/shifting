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
package io.github.shiftinglabs.shifting.app.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "shifting.scheduling.enabled", havingValue = "true", matchIfMissing = true)
class SchedulingConfig
{
    @Bean
    ThreadPoolTaskScheduler taskScheduler()
    {
        return scheduler("background-sync-", 1);
    }

    @Bean
    ThreadPoolTaskScheduler repositorySyncScheduler()
    {
        return scheduler("repository-sync-", 1);
    }

    /** Commit history only runs Git, so a long pull-request warm pass must not hold back a new workspace's Commits tab. */
    @Bean
    ThreadPoolTaskScheduler commitHistoryScheduler()
    {
        return scheduler("commit-history-", 1);
    }

    /** Git and network operations must not delay local execution reconciliation and timeouts. */
    @Bean
    ThreadPoolTaskScheduler workflowScheduler()
    {
        return scheduler("workflow-monitor-", 1);
    }

    /**
     * Daily ledger passes and model calls can take minutes. A thread for each keeps them off the workflow monitors and from waiting on one
     * another, and a fixed-delay job never runs twice at once.
     */
    @Bean
    ThreadPoolTaskScheduler backgroundJobScheduler()
    {
        return scheduler("background-job-", 4);
    }

    /** CI checks download logs and push independently of other workflow monitoring. */
    @Bean
    ThreadPoolTaskScheduler ciAutofixScheduler()
    {
        return scheduler("ci-autofix-", 1);
    }

    /** Slow repository and detail scans must not occupy the notification polling thread. */
    @Bean
    ThreadPoolTaskScheduler attentionScheduler()
    {
        return scheduler("attention-sync-", 1);
    }

    private static ThreadPoolTaskScheduler scheduler(String threadNamePrefix, int poolSize)
    {
        ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(poolSize);
        scheduler.setThreadNamePrefix(threadNamePrefix);
        return scheduler;
    }
}
