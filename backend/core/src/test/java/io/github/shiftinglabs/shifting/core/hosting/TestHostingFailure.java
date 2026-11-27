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
package io.github.shiftinglabs.shifting.core.hosting;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import org.junit.jupiter.api.Test;

import java.net.http.HttpHeaders;
import java.time.Duration;

import static io.github.shiftinglabs.shifting.core.hosting.HostingFailure.retryAfter;
import static org.assertj.core.api.Assertions.assertThat;

class TestHostingFailure
{
    @Test
    void readsOnlyAWholeNonNegativeRetryAfterInSeconds()
    {
        assertThat(retryAfter(headers("17"))).contains(Duration.ofSeconds(17));
        assertThat(retryAfter(headers("0"))).contains(Duration.ZERO);
        assertThat(retryAfter(headers("-1"))).isEmpty();
        assertThat(retryAfter(headers("Wed, 21 Oct 2026 07:28:00 GMT"))).isEmpty();
        assertThat(retryAfter(HttpHeaders.of(ImmutableMap.of(), (name, value) -> true))).isEmpty();
    }

    private static HttpHeaders headers(String retryAfter)
    {
        return HttpHeaders.of(ImmutableMap.of("Retry-After", ImmutableList.of(retryAfter)), (name, value) -> true);
    }
}
