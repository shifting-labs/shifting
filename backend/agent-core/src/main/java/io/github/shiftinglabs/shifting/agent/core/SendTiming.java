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
package io.github.shiftinglabs.shifting.agent.core;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The opt-in {@code send-timing} lines that time a Send's phases. Scripts compare them by this logger name and line format, so neither
 * changes; {@code "-"} stands for an id a phase does not have yet.
 */
public final class SendTiming
{
    private static final Logger log = LoggerFactory.getLogger("io.github.shiftinglabs.shifting.agent.SendTiming");

    private SendTiming() {}

    public static void mark(String phase, Object taskId, Object turnId)
    {
        log.debug("send-timing phase={} epochMs={} taskId={} turnId={}", phase, System.currentTimeMillis(), taskId, turnId);
    }

    public static void mark(String phase, Object taskId, Object turnId, String reviewId)
    {
        log.debug("send-timing phase={} epochMs={} taskId={} turnId={} reviewId={}", phase, System.currentTimeMillis(), taskId, turnId, reviewId);
    }
}
