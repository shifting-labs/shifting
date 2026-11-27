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

import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TestWriteAuthorization
{
    @Test
    void onlyARefusalBeforeAnyAttemptProvesNothingWasSent()
    {
        AtomicBoolean allowed = new AtomicBoolean();
        WriteAuthorization authorization = new WriteAuthorization(() -> {
            if (!allowed.get()) {
                throw new IllegalStateException("Revoked");
            }
        });
        assertThatThrownBy(authorization::beforeWrite).isInstanceOf(WriteAuthorization.Refused.class);
        allowed.set(true);
        authorization.beforeWrite();
        allowed.set(false);
        assertThatThrownBy(authorization::beforeWrite).isInstanceOf(IllegalStateException.class).isNotInstanceOf(WriteAuthorization.Refused.class);
    }
}
