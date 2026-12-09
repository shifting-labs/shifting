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
package io.github.shiftinglabs.shifting.app.repository.github;

import com.google.common.base.Throwables;
import io.github.shiftinglabs.shifting.core.hosting.HostingFailure;
import org.slf4j.Logger;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.time.Instant;

public final class GitHubRateLimitException
        extends ResponseStatusException
{
    /** How one background refresh ended: a rate limit leaves the rest of the tick alone, a failure may be retried soon. */
    public enum Outcome
    {
        DONE, RATE_LIMITED, FAILED
    }

    private final Instant resetAt;

    public GitHubRateLimitException(String resource, long resetAtEpochSecond)
    {
        super(HttpStatus.TOO_MANY_REQUESTS, "GitHub " + resource + " API rate limit reached; retry after " + Instant.ofEpochSecond(resetAtEpochSecond));
        this.resetAt = Instant.ofEpochSecond(resetAtEpochSecond);
    }

    public Instant resetAt()
    {
        return resetAt;
    }

    public static boolean isRateLimit(Throwable failure)
    {
        return Throwables.getCausalChain(failure).stream()
                .anyMatch(cause -> cause instanceof ResponseStatusException response && response.getStatusCode().value() == 429
                        || cause instanceof HostingFailure hosting && hosting.kind() == HostingFailure.Kind.RATE_LIMITED);
    }

    /**
     * Runs one background refresh and logs one line about it, so the log shows every run, how long it took, and a stall
     * apart from a sleeping Mac. A rate limit waits for the next tick; any other failure is logged and skipped.
     */
    public static Outcome refreshQuietly(Logger log, String what, Runnable refresh)
    {
        long started = System.nanoTime();
        try {
            refresh.run();
            log.info("{} finished in {} ms", what, Duration.ofNanos(System.nanoTime() - started).toMillis());
            return Outcome.DONE;
        }
        catch (RuntimeException failure) {
            long took = Duration.ofNanos(System.nanoTime() - started).toMillis();
            if (isRateLimit(failure)) {
                log.info("{} waits for the rate limit after {} ms: {}", what, took, failure.getMessage());
                return Outcome.RATE_LIMITED;
            }
            log.warn("{} failed after {} ms: {}", what, took, describe(failure));
            return Outcome.FAILED;
        }
    }

    /** A failure's type and message with its root cause, since a network failure's own message often names nothing. */
    public static String describe(Throwable failure)
    {
        Throwable root = Throwables.getRootCause(failure);
        String own = failure.getClass().getSimpleName() + ": " + failure.getMessage();
        return root == failure ? own : own + " (caused by " + root.getClass().getSimpleName() + ": " + root.getMessage() + ")";
    }
}
